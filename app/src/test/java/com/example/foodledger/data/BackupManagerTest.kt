package com.example.foodledger.data

import android.content.Context
import android.content.ContentResolver
import android.content.SharedPreferences
import android.net.Uri
import com.example.foodledger.recognition.ModelProvider
import com.example.foodledger.ui.BackgroundJobRepository
import com.example.foodledger.ui.BackgroundRecognitionJob
import com.example.foodledger.ui.BackgroundJobStatus
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito.*
import org.mockito.MockedStatic
import java.io.File
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import java.util.zip.ZipEntry

class BackupManagerTest {
    private lateinit var root: File
    private lateinit var context: Context
    private lateinit var resolver: ContentResolver
    private lateinit var uriStatic: MockedStatic<Uri>
    private val values = mutableMapOf<String, MutableMap<String, Any?>>()

    @Before fun setup() {
        root = Files.createTempDirectory("ledger-backup-test").toFile()
        context = mock(Context::class.java)
        resolver = mock(ContentResolver::class.java)
        `when`(context.filesDir).thenReturn(File(root, "files").apply { mkdirs() })
        `when`(context.cacheDir).thenReturn(File(root, "cache").apply { mkdirs() })
        `when`(context.contentResolver).thenReturn(resolver)
        `when`(context.getSharedPreferences(anyString(), anyInt())).thenAnswer { call -> memoryPrefs(call.getArgument(0)) }
        uriStatic = mockStatic(Uri::class.java)
        uriStatic.`when`<Uri> { Uri.parse(anyString()) }.thenAnswer { call -> uri(call.getArgument(0)) }
        uriStatic.`when`<Uri> { Uri.fromFile(any(File::class.java)) }.thenAnswer { call -> uri(call.getArgument<File>(0).toURI().toString()) }
        `when`(resolver.openInputStream(any(Uri::class.java))).thenAnswer { call -> File(java.net.URI(call.getArgument<Uri>(0).toString())).inputStream() }
        `when`(resolver.openOutputStream(any(Uri::class.java), anyString())).thenAnswer { call -> File(java.net.URI(call.getArgument<Uri>(0).toString())).outputStream() }
    }

    @After fun cleanup() { uriStatic.close(); root.deleteRecursively() }

    private fun uri(text: String): Uri = mock(Uri::class.java).also { `when`(it.toString()).thenReturn(text) }
    private fun prefs(name: String) = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    private fun memoryPrefs(name: String): SharedPreferences {
        val data = values.getOrPut(name) { mutableMapOf() }
        return Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences::class.java)) { _, method, args ->
            when (method.name) {
                "getString", "getInt", "getLong", "getBoolean", "getFloat" -> data[args!![0]] ?: args[1]
                "getAll" -> data.toMap()
                "contains" -> data.containsKey(args!![0])
                "edit" -> {
                    val changes = mutableMapOf<String, Any?>()
                    var clear = false
                    lateinit var editor: SharedPreferences.Editor
                    editor = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences.Editor::class.java)) { _, operation, arguments ->
                        when {
                            operation.name.startsWith("put") -> { changes[arguments!![0] as String] = arguments[1]; editor }
                            operation.name == "remove" -> { changes[arguments!![0] as String] = null; editor }
                            operation.name == "clear" -> { clear = true; editor }
                            operation.name == "apply" || operation.name == "commit" -> {
                                if (clear) data.clear()
                                changes.forEach { (key, value) -> if (value == null) data.remove(key) else data[key] = value }
                                if (operation.name == "commit") true else null
                            }
                            else -> null
                        }
                    } as SharedPreferences.Editor
                    editor
                }
                else -> null
            }
        } as SharedPreferences
    }

    @Test fun backupRoundTripIncludesDeletedEntriesImagesRulesAndPromptButNotKeys() {
        val photo = File(root, "photo.png").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val record = LedgerEntry(id = 1, createdAt = 2, transactionDate = 3, meal = "午餐", amount = 12.5,
            category = "外卖", primaryCategory = "餐饮", secondaryCategory = "外卖", note = "备注", deletedAt = 4,
            imageUris = listOf(photo.toURI().toString()))
        LedgerRepository(context).save(listOf(record))
        CategoryRepository(context).save(mapOf("餐饮" to listOf("外卖")))
        prefs("model_settings").edit().putString("recognition_prompt", "自定义指令").putString("key_OPENAI", "secret-do-not-export").commit()
        val rule = RecurringRule(id = 8, title = "房租", amount = 100.0, transactionType = "EXPENSE", primaryCategory = "居住", secondaryCategory = "房租", schedule = "MONTHLY", dayOfMonth = 5, enabled = false, lastProcessedDate = "2026-11-25")
        RecurringRuleRepository(context).save(listOf(rule))
        val archive = File(root, "backup.zip")
        val manager = BackupManager(context)
        assertEquals(1 to 1, manager.export(uri(archive.toURI().toString())))
        ZipInputStream(archive.inputStream()).use { zip ->
            assertEquals("manifest.json", zip.nextEntry.name)
            assertFalse(zip.readBytes().toString(Charsets.UTF_8).contains("secret-do-not-export"))
        }
        photo.delete()
        LedgerRepository(context).save(emptyList())
        CategoryRepository(context).save(emptyMap())
        RecurringRuleRepository(context).save(emptyList())
        prefs("model_settings").edit().putString("recognition_prompt", "other").commit()
        assertEquals(1, manager.restore(uri(archive.toURI().toString())))
        val restored = LedgerRepository(context).load().single()
        assertEquals(record.copy(imageUris = restored.imageUris), restored)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), File(java.net.URI(restored.imageUris.single())).readBytes())
        assertEquals(listOf(rule), RecurringRuleRepository(context).load())
        assertEquals(mapOf("餐饮" to listOf("外卖")), CategoryRepository(context).load())
        assertEquals("自定义指令", prefs("model_settings").getString("recognition_prompt", null))
        assertEquals("secret-do-not-export", prefs("model_settings").getString("key_OPENAI", null))
    }

    @Test fun invalidArchiveDoesNotOverwriteExistingRecords() {
        val original = "existing-data"
        prefs("food_ledger").edit().putString("entries", original).commit()
        val archive = File(root, "bad.zip")
        ZipOutputStream(archive.outputStream()).use { zip -> zip.putNextEntry(ZipEntry("../outside")); zip.write(byteArrayOf(1)); zip.closeEntry() }
        assertTrue(runCatching { BackupManager(context).restore(uri(archive.toURI().toString())) }.isFailure)
        assertEquals(original, prefs("food_ledger").getString("entries", null))
        assertFalse(File(root, "outside").exists())
    }

    @Test fun interruptedRestoreRollsBackBeforeLoadingLedger() {
        prefs("food_ledger").edit().putString("entries", "partial").commit()
        val previous = "[{\"prefs\":\"food_ledger\",\"key\":\"entries\",\"value\":\"[]\"}]"
        prefs("backup_journal").edit().putString("previous", previous).commit()
        BackupManager(context).recoverInterruptedRestore()
        assertEquals("[]", prefs("food_ledger").getString("entries", null))
        assertNull(prefs("backup_journal").getString("previous", null))
    }

    @Test fun missingImageRejectsRestoreWithoutReplacingLedger() {
        val photo = File(root, "photo.jpg").apply { writeBytes(byteArrayOf(7, 8)) }
        val record = LedgerEntry(id = 1, meal = "原有账目", amount = 2.0, category = "其他", note = "", imageUris = listOf(photo.toURI().toString()))
        LedgerRepository(context).save(listOf(record))
        val archive = File(root, "complete.zip")
        BackupManager(context).export(uri(archive.toURI().toString()))
        val incomplete = File(root, "incomplete.zip")
        ZipInputStream(archive.inputStream()).use { zip ->
            zip.nextEntry
            val manifest = zip.readBytes()
            ZipOutputStream(incomplete.outputStream()).use { out -> out.putNextEntry(ZipEntry("manifest.json")); out.write(manifest); out.closeEntry() }
        }
        assertTrue(runCatching { BackupManager(context).restore(uri(incomplete.toURI().toString())) }.isFailure)
        assertEquals(listOf(record), LedgerRepository(context).load())
    }

    @Test fun emptyLedgerBackupIsValid() {
        val archive = File(root, "empty.zip")
        val manager = BackupManager(context)
        assertEquals(0 to 0, manager.export(uri(archive.toURI().toString())))
        assertEquals(0, manager.restore(uri(archive.toURI().toString())))
        assertTrue(LedgerRepository(context).load().isEmpty())
    }

    @Test fun savedTaskIdentitySurvivesDurableWrite() {
        val record = LedgerEntry(id = 20, meal = "已识别", amount = 5.0, category = "其他", note = "", sourceTaskId = "task-123")
        LedgerRepository(context).save(listOf(record), durable = true)
        assertEquals("task-123", LedgerRepository(context).load().single().sourceTaskId)
    }

    @Test fun jobsSurviveRepositoryRecreationAndRemoval() {
        val jobs = BackgroundJobStatus.entries.map { status -> BackgroundRecognitionJob(imageUris = listOf("file:///photo.jpg"), transactionType = "INCOME", provider = ModelProvider.DEEPSEEK, status = status, message = "状态 $status", resultCount = 2) }
        BackgroundJobRepository(context).save(jobs)
        assertEquals(jobs, BackgroundJobRepository(context).load())
        BackgroundJobRepository(context).save(jobs.drop(1))
        assertEquals(jobs.drop(1), BackgroundJobRepository(context).load())
    }
}
