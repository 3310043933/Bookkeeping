package com.example.foodledger.ui

import android.content.Context
import com.example.foodledger.recognition.ModelProvider
import org.json.JSONArray
import org.json.JSONObject

class BackgroundJobRepository(context: Context) {
    private val prefs = context.getSharedPreferences("background_jobs", Context.MODE_PRIVATE)

    fun load(): List<BackgroundRecognitionJob> {
        val array = runCatching { JSONArray(prefs.getString("jobs", "[]")) }.getOrElse { return emptyList() }
        return (0 until array.length()).mapNotNull { index -> runCatching {
            val item = array.getJSONObject(index)
            val images = item.getJSONArray("images")
            BackgroundRecognitionJob(
                id = item.getString("id"), imageUris = List(images.length()) { images.getString(it) },
                transactionType = item.getString("type"), provider = ModelProvider.valueOf(item.getString("provider")),
                status = BackgroundJobStatus.valueOf(item.getString("status")),
                message = item.getString("message"), resultCount = item.optInt("count")
            )
        }.getOrNull() }
    }

    fun save(jobs: List<BackgroundRecognitionJob>) {
        val array = JSONArray()
        jobs.forEach { job -> array.put(JSONObject().put("id", job.id).put("images", JSONArray(job.imageUris))
            .put("type", job.transactionType).put("provider", job.provider.name).put("status", job.status.name)
            .put("message", job.message).put("count", job.resultCount)) }
        check(prefs.edit().putString("jobs", array.toString()).commit()) { "无法保存后台任务" }
    }
}
