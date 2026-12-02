package com.example.foodledger.data

import android.content.Context
import android.net.Uri
import com.example.foodledger.recognition.ModelSettingsRepository
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class BackupExportResult(val entryCount: Int, val imageCount: Int, val missingImageCount: Int, val affectedEntryCount: Int)

/** Portable backup: no API keys, request logs, or device-specific WorkManager tasks. */
class BackupManager(private val context: Context) {
    companion object { val dataLock = Any() }
    private fun prefs(name: String) = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    fun recoverInterruptedRestore() = synchronized(dataLock) {
        val raw = prefs("backup_journal").getString("previous", null) ?: return@synchronized
        val previous = JSONArray(raw)
        for (i in 0 until previous.length()) {
            val item = previous.getJSONObject(i)
            val editor = prefs(item.getString("prefs")).edit()
            if (item.isNull("value")) editor.remove(item.getString("key"))
            else editor.putString(item.getString("key"), item.getString("value"))
            check(editor.commit()) { "恢复中断后的数据回滚失败" }
        }
        check(prefs("backup_journal").edit().clear().commit())
    }

    fun export(destination: Uri): BackupExportResult = synchronized(dataLock) {
        val entries = JSONArray(prefs("food_ledger").getString("entries", "[]"))
        val categories = JSONObject().apply { CategoryRepository(context).load().forEach { (name, values) -> put(name, JSONArray(values)) } }
        val rules = JSONArray(prefs("recurring_rules").getString("rules", "[]"))
        val images = linkedMapOf<String, String>()
        for (i in 0 until entries.length()) {
            val photos = entries.getJSONObject(i).optJSONArray("imageUris") ?: JSONArray()
            for (j in 0 until photos.length()) images.getOrPut(photos.getString(j)) { "images/${UUID.randomUUID()}.bin" }
        }
        require(images.size < 20000) { "备份图片数量超过当前支持范围" }
        val staging = File(context.cacheDir, "backup-images-${UUID.randomUUID()}").apply { check(mkdirs()) { "无法创建备份缓存，请检查存储空间" } }
        val archive = File.createTempFile("ledger-backup-", ".zip", context.cacheDir)
        try {
            val available = linkedMapOf<String, String>()
            val missing = linkedSetOf<String>()
            var imageBytes = 0L
            images.forEach { (source, name) ->
                val target = File(staging, name.substringAfter('/'))
                if (stageImage(source, target, 1024L * 1024 * 1024 - imageBytes)) {
                    available[source] = name
                    imageBytes += target.length()
                } else {
                    target.delete()
                    missing += source
                }
            }
            val missingEntries = linkedMapOf<String, MutableList<Long>>()
            var affectedEntryCount = 0
            for (i in 0 until entries.length()) {
                val item = entries.getJSONObject(i)
                val photos = item.optJSONArray("imageUris") ?: JSONArray()
                val kept = JSONArray()
                val lost = JSONArray()
                for (j in 0 until photos.length()) {
                    val source = photos.getString(j)
                    if (source in missing) {
                        lost.put(source)
                        missingEntries.getOrPut(source) { mutableListOf() }.add(item.getLong("id"))
                    } else kept.put(source)
                }
                item.put("imageUris", kept)
                if (lost.length() > 0) { item.put("missingImageUris", lost); affectedEntryCount++ }
            }
            val missingImages = JSONArray()
            missing.forEach { source -> missingImages.put(JSONObject().put("sourceUri", source)
                .put("entryIds", JSONArray(missingEntries[source].orEmpty().distinct()))
                .put("reason", "原图已失效、丢失或无读取权限")) }
            val manifest = JSONObject().put("format", "simple-ledger-backup").put("version", 1)
                .put("createdAt", System.currentTimeMillis()).put("entries", entries).put("categories", categories)
                .put("rules", rules).put("prompt", ModelSettingsRepository(context).recognitionPrompt())
                .put("images", JSONObject(available as Map<*, *>)).put("missingImages", missingImages)
            val manifestBytes = manifest.toString().toByteArray(Charsets.UTF_8)
            require(manifestBytes.size <= 32 * 1024 * 1024) { "备份数据量超过当前支持范围" }
            require(imageBytes + manifestBytes.size <= 1024L * 1024 * 1024) { "备份原始数据超过 1GB" }
            ZipOutputStream(archive.outputStream().buffered()).use { zip ->
                zip.putNextEntry(ZipEntry("manifest.json"))
                zip.write(manifestBytes); zip.closeEntry()
                available.values.forEach { name ->
                    zip.putNextEntry(ZipEntry(name))
                    File(staging, name.substringAfter('/')).inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
            val output = context.contentResolver.openOutputStream(destination, "wt") ?: error("无法写入备份文件")
            output.use { target -> archive.inputStream().use { it.copyTo(target) } }
            BackupExportResult(entries.length(), available.size, missing.size, affectedEntryCount)
        } finally { archive.delete(); staging.deleteRecursively() }
    }

    private class UnreadableImage(cause: Throwable) : IOException(cause)

    /** Only source-read failures are skipped. Cache/destination write failures still fail export. */
    private fun stageImage(source: String, target: File, budget: Long): Boolean {
        val input = try { context.contentResolver.openInputStream(Uri.parse(source)) }
            catch (_: IOException) { return false }
            catch (_: SecurityException) { return false }
            catch (_: IllegalArgumentException) { return false }
            ?: return false
        try {
            target.outputStream().use { output ->
                val buffer = ByteArray(8192)
                var bytes = 0L
                while (true) {
                    val size = try { input.read(buffer) }
                        catch (error: IOException) { throw UnreadableImage(error) }
                        catch (error: SecurityException) { throw UnreadableImage(error) }
                    if (size < 0) break
                    bytes += size
                    require(bytes <= budget) { "备份原始数据超过 1GB" }
                    output.write(buffer, 0, size)
                }
            }
            return target.length() > 0
        } catch (_: UnreadableImage) {
            return false
        } finally { runCatching { input.close() } }
    }

    fun restore(source: Uri): Int = synchronized(dataLock) {
        val staging = File(context.cacheDir, "restore-${UUID.randomUUID()}").apply { check(mkdirs()) }
        val moved = mutableListOf<File>()
        var committed = false
        try {
            var bytes = 0L
            var files = 0
            val names = mutableSetOf<String>()
            val input = context.contentResolver.openInputStream(source) ?: error("无法打开备份文件")
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    require(++files <= 20000) { "备份文件过多" }
                    require(!entry.isDirectory && (entry.name == "manifest.json" || entry.name.matches(Regex("images/[a-zA-Z0-9-]+\\.bin")))) { "备份包含不支持的文件" }
                    require(names.add(entry.name)) { "备份包含重复文件" }
                    val file = File(staging, entry.name)
                    file.parentFile?.mkdirs()
                    file.outputStream().use { out ->
                        val buffer = ByteArray(8192)
                        var fileBytes = 0L
                        while (true) {
                            val size = zip.read(buffer)
                            if (size < 0) break
                            bytes += size; fileBytes += size
                            require(bytes <= 1024L * 1024 * 1024) { "备份解压后超过 1GB" }
                            require(entry.name != "manifest.json" || fileBytes <= 32L * 1024 * 1024) { "备份清单过大" }
                            out.write(buffer, 0, size)
                        }
                    }
                    zip.closeEntry()
                }
            }
            val manifestFile = File(staging, "manifest.json")
            require(manifestFile.exists()) { "不是简记账备份文件" }
            val manifest = JSONObject(manifestFile.readText())
            require(manifest.getString("format") == "simple-ledger-backup" && manifest.getInt("version") == 1) { "不支持此备份版本" }
            val entries = manifest.getJSONArray("entries")
            val rules = manifest.getJSONArray("rules")
            val categories = manifest.getJSONObject("categories")
            val images = manifest.getJSONObject("images")
            val prompt = manifest.getString("prompt")
            validate(entries, rules, categories)
            val remapped = mutableMapOf<String, String>()
            images.keys().forEach { original ->
                val name = images.getString(original)
                require(name.matches(Regex("images/[a-zA-Z0-9-]+\\.bin")) && File(staging, name).isFile) { "备份图片缺失" }
                val directory = File(context.filesDir, "ledger_images").apply { mkdirs() }
                val target = File(directory, "restored-${UUID.randomUUID()}.jpg")
                moved += target
                File(staging, name).copyTo(target)
                remapped[original] = Uri.fromFile(target).toString()
            }
            for (i in 0 until entries.length()) {
                val item = entries.getJSONObject(i)
                val photos = item.optJSONArray("imageUris") ?: JSONArray()
                val rewritten = JSONArray()
                for (j in 0 until photos.length()) rewritten.put(remapped[photos.getString(j)] ?: error("备份图片关联不完整"))
                item.put("imageUris", rewritten)
            }
            val changes = listOf(
                Triple("food_ledger", "entries", entries.toString()),
                Triple("categories", "data", categories.toString()),
                Triple("recurring_rules", "rules", rules.toString()),
                Triple("model_settings", "recognition_prompt", prompt)
            )
            val previous = changes.map { (name, key, _) -> prefs(name).getString(key, null) }
            val journal = JSONArray()
            changes.forEachIndexed { index, (name, key, _) -> journal.put(JSONObject().put("prefs", name).put("key", key).put("value", previous[index] ?: JSONObject.NULL)) }
            check(prefs("backup_journal").edit().putString("previous", journal.toString()).commit()) { "无法创建恢复保护记录" }
            try {
                changes.forEach { (name, key, value) -> check(prefs(name).edit().putString(key, value).commit()) { "恢复保存失败" } }
                check(prefs("backup_journal").edit().clear().commit()) { "恢复提交失败" }
            } catch (error: Exception) {
                recoverInterruptedRestore()
                throw error
            }
            committed = true
            entries.length()
        } finally {
            if (!committed) moved.forEach { it.delete() }
            staging.deleteRecursively()
        }
    }

    private fun validate(entries: JSONArray, rules: JSONArray, categories: JSONObject) {
        val ids = mutableSetOf<Long>()
        for (i in 0 until entries.length()) {
            val e = entries.getJSONObject(i)
            require(ids.add(e.getLong("id"))) { "备份记录编号重复" }
            e.getLong("createdAt"); e.getLong("transactionDate"); e.getString("meal"); e.getString("category")
            e.getString("primaryCategory"); e.getString("secondaryCategory"); e.getString("note")
            require(e.getDouble("amount").isFinite() && e.getDouble("amount") >= 0) { "备份金额无效" }
            require(e.getString("transactionType") in listOf("INCOME", "EXPENSE")) { "备份收支类型无效" }
        }
        categories.keys().forEach { key -> val values = categories.getJSONArray(key); for (i in 0 until values.length()) values.getString(i) }
        ids.clear()
        for (i in 0 until rules.length()) {
            val r = rules.getJSONObject(i)
            require(ids.add(r.getLong("id"))) { "自动记账编号重复" }
            r.getString("title"); r.getString("primaryCategory"); r.getString("secondaryCategory"); r.getString("lastProcessedDate")
            require(r.getDouble("amount").isFinite() && r.getDouble("amount") >= 0) { "自动记账金额无效" }
            require(r.getString("transactionType") in listOf("INCOME", "EXPENSE"))
            require(r.getString("schedule") in listOf("DAILY", "WEEKDAYS", "MONTHLY"))
            require(r.getInt("dayOfMonth") in 1..31)
        }
    }
}
