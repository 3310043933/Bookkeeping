package com.example.foodledger.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.foodledger.data.LedgerEntry
import com.example.foodledger.data.LedgerRepository
import com.example.foodledger.data.CategoryRepository
import com.example.foodledger.recognition.FoodRecognitionService
import com.example.foodledger.recognition.ModelProvider
import com.example.foodledger.recognition.ModelRequestLog
import com.example.foodledger.recognition.ModelSettingsRepository
import com.example.foodledger.recognition.RequestLogRepository
import com.example.foodledger.recognition.RecognitionResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

data class LedgerUiState(
    val entries: List<LedgerEntry> = emptyList(),
    val selectedImages: List<Uri> = emptyList(),
    val recognizing: Boolean = false,
    val recognitionError: String = "",
    val recognizedMeal: String = "",
    val recognizedPrimaryCategory: String = "",
    val recognizedCategory: String = "餐饮",
    val recognizedAmount: String = "",
    val recognizedDate: String = "",
    val recognizedNote: String = "",
    val recognizedResults: List<RecognitionResult> = emptyList(),
    val selectedProvider: ModelProvider = ModelProvider.OPENAI,
    val providerKeys: Map<ModelProvider, String> = emptyMap(),
    val recognitionPrompt: String = ModelSettingsRepository.DEFAULT_PROMPT,
    val requestLogs: List<ModelRequestLog> = emptyList(),
    val categories: Map<String, List<String>> = emptyMap()
)

class LedgerViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application
    private val repository = LedgerRepository(application)
    private val categoryRepository = CategoryRepository(application)
    private val settings = ModelSettingsRepository(application)
    private val requestLogRepository = RequestLogRepository(application)
    private val recognition = FoodRecognitionService(application)
    private val imageDirectory = File(application.filesDir, "ledger_images").apply { mkdirs() }
    private val initialEntries = migrateEntryImages(repository.load())
    private val _state = MutableStateFlow(LedgerUiState(
        entries = initialEntries,
        selectedProvider = settings.selectedProvider(),
        providerKeys = ModelProvider.entries.associateWith(settings::getKey),
        recognitionPrompt = settings.recognitionPrompt(),
        requestLogs = requestLogRepository.load(), categories = categoryRepository.load()
    ))
    val state: StateFlow<LedgerUiState> = _state.asStateFlow()

    fun setImages(images: List<Uri>) {
        _state.value = _state.value.copy(selectedImages = images.map(::persistImage).distinct())
    }

    fun removeImage(uri: Uri) {
        _state.value = _state.value.copy(selectedImages = _state.value.selectedImages - uri)
    }

    fun recognizeImages(autoSave: Boolean = false, transactionType: String = "EXPENSE") {
        val images = _state.value.selectedImages
        if (images.isEmpty() || _state.value.recognizing) return
        viewModelScope.launch {
            _state.value = _state.value.copy(recognizing = true, recognitionError = "")
            val started = System.currentTimeMillis()
            val provider = _state.value.selectedProvider
            val prompt = _state.value.recognitionPrompt
            runCatching {
                recognition.recognize(images, provider, _state.value.providerKeys[provider].orEmpty(), prompt, _state.value.categories)
            }.onSuccess { results ->
                val result = results.firstOrNull() ?: error("模型没有返回有效记录")
                _state.value = _state.value.copy(
                    recognizing = false,
                    recognizedMeal = result.title,
                    recognizedPrimaryCategory = result.primaryCategory,
                    recognizedCategory = result.secondaryCategory,
                    recognizedAmount = if (result.amount > 0) result.amount.toString() else "",
                    recognizedDate = result.date,
                    recognizedNote = result.description,
                    recognizedResults = results,
                    requestLogs = requestLogRepository.add(ModelRequestLog(
                        id = started, timestamp = started, provider = provider.displayName,
                        model = provider.modelName, imageCount = images.size, prompt = FoodRecognitionService.buildPrompt(prompt, _state.value.categories),
                        response = result.rawResponse, error = "", durationMs = System.currentTimeMillis() - started
                    ))
                )
                if (autoSave) {
                    saveRecognizedResults(results, transactionType)
                    consumeRecognition()
                }
            }.onFailure { error ->
                _state.value = _state.value.copy(
                    recognizing = false,
                    recognitionError = error.message ?: "识别失败，请检查网络和 Key",
                    requestLogs = requestLogRepository.add(ModelRequestLog(
                        id = started, timestamp = started, provider = provider.displayName,
                        model = provider.modelName, imageCount = images.size, prompt = FoodRecognitionService.buildPrompt(prompt, _state.value.categories),
                        response = "", error = error.message ?: "未知错误", durationMs = System.currentTimeMillis() - started
                    ))
                )
            }
        }
    }

    fun selectProvider(provider: ModelProvider) {
        settings.select(provider)
        _state.value = _state.value.copy(selectedProvider = provider)
    }

    fun saveProviderKey(provider: ModelProvider, key: String) {
        settings.saveKey(provider, key)
        _state.value = _state.value.copy(providerKeys = _state.value.providerKeys + (provider to key.trim()))
    }

    fun saveRecognitionPrompt(prompt: String) {
        settings.saveRecognitionPrompt(prompt)
        _state.value = _state.value.copy(recognitionPrompt = prompt)
    }

    fun clearRequestLogs() {
        requestLogRepository.clear()
        _state.value = _state.value.copy(requestLogs = emptyList())
    }

    fun consumeRecognition() {
        _state.value = _state.value.copy(
            recognizedMeal = "",
            recognizedPrimaryCategory = "",
            recognizedCategory = "餐饮",
            recognizedAmount = "",
            recognizedDate = "",
            recognizedNote = "",
            recognizedResults = emptyList(),
            recognitionError = ""
        )
    }

    fun selectRecognizedResult(result: RecognitionResult) {
        _state.value = _state.value.copy(
            recognizedMeal = result.title,
            recognizedPrimaryCategory = result.primaryCategory,
            recognizedCategory = result.secondaryCategory,
            recognizedAmount = if (result.amount > 0) result.amount.toString() else "",
            recognizedDate = result.date,
            recognizedNote = result.description
        )
    }

    fun saveRecognizedResults(results: List<RecognitionResult>, type: String) {
        val current = _state.value
        if (results.isEmpty()) return
        val now = System.currentTimeMillis()
        val formatter = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.CHINA)
        val images = current.selectedImages.map(Uri::toString)
        val added = results.mapIndexed { index, result ->
            LedgerEntry(
                id = now + index, createdAt = now + index,
                transactionDate = runCatching { formatter.parse(result.date)?.time }.getOrNull() ?: now,
                meal = result.title, amount = result.amount,
                category = result.secondaryCategory, primaryCategory = result.primaryCategory,
                secondaryCategory = result.secondaryCategory, transactionType = type,
                note = result.description, imageUris = images
            )
        }
        val updated = added + current.entries
        repository.save(updated)
        _state.value = current.copy(entries = updated, selectedImages = emptyList(), recognizedResults = emptyList())
    }

    fun saveEntry(existing: LedgerEntry?, meal: String, amount: Double, date: String, primary: String, secondary: String, type: String, note: String) {
        val parsedDate=runCatching{java.text.SimpleDateFormat("yyyy-MM-dd",java.util.Locale.CHINA).parse(date)?.time}.getOrNull() ?: System.currentTimeMillis()
        val entry = LedgerEntry(
            id = existing?.id ?: System.currentTimeMillis(), createdAt = existing?.createdAt ?: System.currentTimeMillis(),
            transactionDate = parsedDate,
            meal = meal.trim(),
            amount = amount,
            category = secondary, primaryCategory = primary, secondaryCategory = secondary, transactionType = type,
            note = note.trim(),
            imageUris = _state.value.selectedImages.map(Uri::toString)
        )
        val updated = if(existing==null) listOf(entry)+_state.value.entries else _state.value.entries.map{if(it.id==existing.id)entry else it}
        repository.save(updated)
        _state.value = _state.value.copy(entries = updated, selectedImages = emptyList())
    }

    fun addCategory(primary: String, secondary: String) { if(primary.isBlank()||secondary.isBlank())return; val m=_state.value.categories.toMutableMap(); m[primary]=(m[primary].orEmpty()+secondary).distinct(); categoryRepository.save(m); _state.value=_state.value.copy(categories=m) }
    fun deletePrimaryCategory(primary: String) { val m=_state.value.categories.toMutableMap(); m.remove(primary); categoryRepository.save(m); _state.value=_state.value.copy(categories=m) }
    fun deleteSecondaryCategory(primary: String, secondary: String) { val m=_state.value.categories.toMutableMap(); m[primary]=m[primary].orEmpty().filterNot{it==secondary}; categoryRepository.save(m); _state.value=_state.value.copy(categories=m) }

    fun delete(id: Long) {
        val updated = _state.value.entries.map { if (it.id == id) it.copy(deletedAt = System.currentTimeMillis()) else it }
        repository.save(updated)
        _state.value = _state.value.copy(entries = updated)
    }

    fun restore(id: Long) {
        val updated = _state.value.entries.map { if (it.id == id) it.copy(deletedAt = 0L) else it }
        repository.save(updated)
        _state.value = _state.value.copy(entries = updated)
    }

    fun permanentlyDelete(id: Long) {
        val removed = _state.value.entries.firstOrNull { it.id == id }
        val updated = _state.value.entries.filterNot { it.id == id }
        repository.save(updated)
        _state.value = _state.value.copy(entries = updated)
        val stillUsed = updated.flatMap { it.imageUris }.toSet()
        removed?.imageUris?.filterNot { it in stillUsed }?.forEach(::deleteInternalImage)
    }

    private fun persistImage(uri: Uri): Uri {
        if (uri.scheme == "file" && uri.path?.let { File(it).absolutePath.startsWith(imageDirectory.absolutePath) } == true) return uri
        return runCatching {
            val extension = when (app.contentResolver.getType(uri)) {
                "image/png" -> ".png"
                "image/webp" -> ".webp"
                else -> ".jpg"
            }
            val target = File(imageDirectory, "${UUID.randomUUID()}$extension")
            app.contentResolver.openInputStream(uri).use { input ->
                requireNotNull(input) { "无法读取图片" }
                target.outputStream().use { output -> input.copyTo(output) }
            }
            Uri.fromFile(target)
        }.getOrElse { uri }
    }

    private fun migrateEntryImages(entries: List<LedgerEntry>): List<LedgerEntry> {
        val migratedCache = mutableMapOf<String, String>()
        val migrated = entries.map { entry ->
            entry.copy(imageUris = entry.imageUris.map { source -> migratedCache.getOrPut(source) { persistImage(Uri.parse(source)).toString() } })
        }
        if (migrated != entries) repository.save(migrated)
        return migrated
    }

    private fun deleteInternalImage(value: String) {
        runCatching {
            val uri = Uri.parse(value)
            val file = uri.path?.let(::File) ?: return
            if (uri.scheme == "file" && file.absolutePath.startsWith(imageDirectory.absolutePath)) file.delete()
        }
    }
}
