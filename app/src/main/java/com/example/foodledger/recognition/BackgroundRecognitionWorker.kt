package com.example.foodledger.recognition

import android.content.Context
import android.net.Uri
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.WorkerParameters
import com.example.foodledger.data.CategoryRepository
import com.example.foodledger.data.LedgerEntry
import com.example.foodledger.data.LedgerRepository
import java.text.SimpleDateFormat
import java.util.Locale
import kotlinx.coroutines.CancellationException

class BackgroundRecognitionWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val imageUris = inputData.getStringArray(KEY_IMAGES)?.toList().orEmpty()
        val transactionType = inputData.getString(KEY_TRANSACTION_TYPE) ?: "EXPENSE"
        val provider = runCatching { ModelProvider.valueOf(inputData.getString(KEY_PROVIDER).orEmpty()) }.getOrDefault(ModelProvider.OPENAI)
        if (imageUris.isEmpty()) return Result.success(errorData("没有可识别的图片"))
        val repository = LedgerRepository(applicationContext)
        val saved = repository.load().count { it.sourceTaskId == id.toString() }
        if (saved > 0) return Result.success(Data.Builder().putInt(KEY_RESULT_COUNT, saved).build())

        val settings = ModelSettingsRepository(applicationContext)
        val categories = CategoryRepository(applicationContext).load()
        val prompt = settings.recognitionPrompt()
        val started = System.currentTimeMillis()
        return runCatching {
            val results = FoodRecognitionService(applicationContext).recognize(
                imageUris.map(Uri::parse), provider, settings.getKey(provider), prompt, categories
            )
            require(results.isNotEmpty()) { "模型没有返回有效记录" }
            val formatter = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA)
            val now = System.currentTimeMillis()
            val added = results.mapIndexed { index, item ->
                LedgerEntry(
                    id = now + index, createdAt = now + index,
                    transactionDate = runCatching { formatter.parse(item.date)?.time }.getOrNull() ?: now,
                    meal = item.title, amount = item.amount,
                    category = item.secondaryCategory, primaryCategory = item.primaryCategory,
                    secondaryCategory = item.secondaryCategory, transactionType = transactionType,
                    note = item.description, imageUris = imageUris, sourceTaskId = id.toString()
                )
            }
            repository.save(added + repository.load(), durable = true)
            val first = results.first()
            RequestLogRepository(applicationContext).add(ModelRequestLog(
                id = started, timestamp = started, provider = provider.displayName,
                model = provider.modelName, imageCount = imageUris.size,
                prompt = FoodRecognitionService.buildPrompt(prompt, categories), response = first.rawResponse,
                error = "", durationMs = System.currentTimeMillis() - started
            ))
            Result.success(Data.Builder().putInt(KEY_RESULT_COUNT, results.size).build())
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            val message = error.message ?: "识别失败，请检查网络和 Key"
            RequestLogRepository(applicationContext).add(ModelRequestLog(
                id = started, timestamp = started, provider = provider.displayName,
                model = provider.modelName, imageCount = imageUris.size,
                prompt = FoodRecognitionService.buildPrompt(prompt, categories), response = "",
                error = message, durationMs = System.currentTimeMillis() - started
            ))
            // A model error finishes this item without cancelling the rest of the serial queue.
            Result.success(errorData(message))
        }
    }

    private fun errorData(message: String) = Data.Builder().putString(KEY_ERROR, message).build()

    companion object {
        const val UNIQUE_QUEUE = "ledger_background_recognition_queue"
        const val KEY_IMAGES = "images"
        const val KEY_TRANSACTION_TYPE = "transaction_type"
        const val KEY_PROVIDER = "provider"
        const val KEY_RESULT_COUNT = "result_count"
        const val KEY_ERROR = "error"
    }
}
