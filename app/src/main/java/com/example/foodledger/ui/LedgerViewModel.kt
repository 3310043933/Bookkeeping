package com.example.foodledger.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Observer
import androidx.lifecycle.viewModelScope
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.example.foodledger.data.LedgerEntry
import com.example.foodledger.data.LedgerRepository
import com.example.foodledger.data.CategoryRepository
import com.example.foodledger.data.RecurringRule
import com.example.foodledger.data.RecurringRuleEngine
import com.example.foodledger.data.RecurringRuleRepository
import com.example.foodledger.recognition.FoodRecognitionService
import com.example.foodledger.recognition.BackgroundRecognitionWorker
import com.example.foodledger.recognition.ModelProvider
import com.example.foodledger.recognition.ModelRequestLog
import com.example.foodledger.recognition.ModelSettingsRepository
import com.example.foodledger.recognition.RequestLogRepository
import com.example.foodledger.recognition.RecognitionResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.example.foodledger.data.BackupManager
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
    val categories: Map<String, List<String>> = emptyMap(),
    val backgroundJobs: List<BackgroundRecognitionJob> = emptyList(),
    val recurringRules: List<RecurringRule> = emptyList(),
    val backupBusy: Boolean = false,
    val backupMessage: String = ""
)

enum class BackgroundJobStatus { QUEUED, RUNNING, SUCCESS, FAILED }

data class BackgroundRecognitionJob(
    val id: String = UUID.randomUUID().toString(),
    val imageUris: List<String>,
    val transactionType: String,
    val provider: ModelProvider,
    val status: BackgroundJobStatus = BackgroundJobStatus.QUEUED,
    val message: String = "等待识别",
    val resultCount: Int = 0
)

class LedgerViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application
    private val repository = LedgerRepository(application)
    private val categoryRepository = CategoryRepository(application)
    private val settings = ModelSettingsRepository(application)
    private val requestLogRepository = RequestLogRepository(application)
    private val recognition = FoodRecognitionService(application)
    private val recurringRuleRepository = RecurringRuleRepository(application)
    private val recurringRuleEngine = RecurringRuleEngine(application)
    private val imageDirectory = File(application.filesDir, "ledger_images").apply { mkdirs() }
    private val jobRepository = BackgroundJobRepository(application)
    private val initialEntries = run { BackupManager(application).recoverInterruptedRestore(); recurringRuleEngine.applyDueRules(); migrateEntryImages(repository.load()) }
    private val _state = MutableStateFlow(LedgerUiState(
        entries = initialEntries,
        selectedProvider = settings.selectedProvider(),
        providerKeys = ModelProvider.entries.associateWith(settings::getKey),
        recognitionPrompt = settings.recognitionPrompt(),
        requestLogs = requestLogRepository.load(), categories = categoryRepository.load(), recurringRules = recurringRuleRepository.load(),
        backgroundJobs = jobRepository.load()
    ))
    val state: StateFlow<LedgerUiState> = _state.asStateFlow()
    private val workManager = WorkManager.getInstance(application)
    private val workObservers = mutableMapOf<String, Pair<androidx.lifecycle.LiveData<WorkInfo?>, Observer<WorkInfo?>>>()

    init {
        _state.value.backgroundJobs.filter { it.status == BackgroundJobStatus.QUEUED || it.status == BackgroundJobStatus.RUNNING }
            .forEach { observeBackgroundWork(it.id, restoring = true) }
    }

    fun exportBackup(uri: Uri) = runBackupOperation {
        val result = BackupManager(app).export(uri)
        if (result.missingImageCount == 0) "备份成功：${result.entryCount} 笔记录、${result.imageCount} 张图片"
        else "账目备份已完成：${result.entryCount} 笔记录、${result.imageCount} 张可用图片。\n注意：${result.missingImageCount} 张原图已失效或无权限（涉及 ${result.affectedEntryCount} 笔记录），未包含在备份中；缺失信息已记录在备份清单。原账目未修改。"
    }

    fun restoreBackup(uri: Uri) = runBackupOperation {
        val count = BackupManager(app).restore(uri)
        "恢复成功：$count 笔记录"
    }

    private fun runBackupOperation(operation: () -> String) {
        if (_state.value.backupBusy) return
        if (_state.value.recognizing || _state.value.backgroundJobs.any { it.status == BackgroundJobStatus.QUEUED || it.status == BackgroundJobStatus.RUNNING }) {
            _state.value = _state.value.copy(backupMessage = "请等待识别任务完成后再备份或恢复")
            return
        }
        _state.value = _state.value.copy(backupBusy = true, backupMessage = "")
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching(operation) }
            _state.value = _state.value.copy(
                backupBusy = false, backupMessage = result.getOrElse { "操作失败：${it.message}" },
                entries = repository.load(), categories = categoryRepository.load(), recurringRules = recurringRuleRepository.load(),
                recognitionPrompt = settings.recognitionPrompt()
            )
        }
    }

    fun setImages(images: List<Uri>) {
        _state.value = _state.value.copy(selectedImages = images.map(::persistImage).distinct())
    }

    fun removeImage(uri: Uri) {
        _state.value = _state.value.copy(selectedImages = _state.value.selectedImages - uri)
    }

    fun recognizeImages(autoSave: Boolean = false, transactionType: String = "EXPENSE") {
        val images = _state.value.selectedImages
        if (images.isEmpty() || _state.value.recognizing || _state.value.backupBusy) return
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

    fun enqueueBackgroundRecognition(transactionType: String) {
        val current = _state.value
        if (current.selectedImages.isEmpty() || current.backupBusy) return
        val request = OneTimeWorkRequestBuilder<BackgroundRecognitionWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInputData(workDataOf(
                BackgroundRecognitionWorker.KEY_IMAGES to current.selectedImages.map(Uri::toString).toTypedArray(),
                BackgroundRecognitionWorker.KEY_TRANSACTION_TYPE to transactionType,
                BackgroundRecognitionWorker.KEY_PROVIDER to current.selectedProvider.name
            )).build()
        val job = BackgroundRecognitionJob(
            id = request.id.toString(),
            imageUris = current.selectedImages.map(Uri::toString),
            transactionType = transactionType,
            provider = current.selectedProvider
        )
        val jobs = current.backgroundJobs + job
        jobRepository.save(jobs)
        _state.value = current.copy(selectedImages = emptyList(), backgroundJobs = jobs)
        workManager.enqueueUniqueWork(BackgroundRecognitionWorker.UNIQUE_QUEUE, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        observeBackgroundWork(request.id.toString())
    }

    fun retryBackgroundJob(id: String) {
        if (_state.value.backupBusy) return
        val failed = _state.value.backgroundJobs.firstOrNull { it.id == id && it.status == BackgroundJobStatus.FAILED } ?: return
        val saved = repository.load().filter { it.sourceTaskId == id }
        if (saved.isNotEmpty()) {
            _state.value = _state.value.copy(entries = repository.load())
            updateBackgroundJob(id) { it.copy(status = BackgroundJobStatus.SUCCESS, message = "已自动保存 ${saved.size} 条", resultCount = saved.size) }
            return
        }
        val selected = _state.value.selectedProvider
        _state.value = _state.value.copy(selectedImages = failed.imageUris.map(Uri::parse), selectedProvider = failed.provider)
        enqueueBackgroundRecognition(failed.transactionType)
        _state.value = _state.value.copy(selectedProvider = selected)
        removeBackgroundJob(id)
    }

    fun removeBackgroundJob(id: String) {
        val jobs = _state.value.backgroundJobs.filterNot { it.id == id && (it.status == BackgroundJobStatus.SUCCESS || it.status == BackgroundJobStatus.FAILED) }
        jobRepository.save(jobs)
        _state.value = _state.value.copy(backgroundJobs = jobs)
    }

    private fun observeBackgroundWork(id: String, restoring: Boolean = false) {
        val uuid = runCatching { UUID.fromString(id) }.getOrNull() ?: return
        val liveData = workManager.getWorkInfoByIdLiveData(uuid)
        lateinit var observer: Observer<WorkInfo?>
        observer = Observer { info ->
            if (info == null && restoring) {
                val saved = repository.load().count { it.sourceTaskId == id }
                updateBackgroundJob(id) {
                    if (saved > 0) it.copy(status = BackgroundJobStatus.SUCCESS, message = "已自动保存 $saved 条", resultCount = saved)
                    else it.copy(status = BackgroundJobStatus.FAILED, message = "系统中未找到任务，请重新请求")
                }
                liveData.removeObserver(observer)
                workObservers.remove(id)
            }
            if (info != null) {
                when (info.state) {
                    WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> updateBackgroundJob(id) { it.copy(status = BackgroundJobStatus.QUEUED, message = "等待网络或前序任务") }
                    WorkInfo.State.RUNNING -> updateBackgroundJob(id) { it.copy(status = BackgroundJobStatus.RUNNING, message = "后台识别中，可切换应用") }
                    WorkInfo.State.SUCCEEDED -> {
                        val count = info.outputData.getInt(BackgroundRecognitionWorker.KEY_RESULT_COUNT, 0)
                        val error = info.outputData.getString(BackgroundRecognitionWorker.KEY_ERROR)
                        _state.value = _state.value.copy(entries = migrateEntryImages(repository.load()), requestLogs = requestLogRepository.load())
                        updateBackgroundJob(id) {
                            if (error != null) it.copy(status = BackgroundJobStatus.FAILED, message = error)
                            else it.copy(status = BackgroundJobStatus.SUCCESS, message = "已自动保存 $count 条", resultCount = count)
                        }
                    }
                    WorkInfo.State.FAILED, WorkInfo.State.CANCELLED -> {
                        val message = info.outputData.getString(BackgroundRecognitionWorker.KEY_ERROR) ?: "后台识别失败，可点击重试"
                        _state.value = _state.value.copy(requestLogs = requestLogRepository.load())
                        updateBackgroundJob(id) { it.copy(status = BackgroundJobStatus.FAILED, message = message) }
                    }
                }
                if (info.state.isFinished) { liveData.removeObserver(observer); workObservers.remove(id) }
            }
        }
        workObservers[id] = liveData to observer
        liveData.observeForever(observer)
    }

    private fun updateBackgroundJob(id: String, update: (BackgroundRecognitionJob) -> BackgroundRecognitionJob) {
        val jobs = _state.value.backgroundJobs.map { if (it.id == id) update(it) else it }
        jobRepository.save(jobs)
        _state.value = _state.value.copy(backgroundJobs = jobs)
    }

    override fun onCleared() {
        workObservers.values.forEach { (data, observer) -> data.removeObserver(observer) }
        workObservers.clear()
        super.onCleared()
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
        saveRecognizedResultsWithImages(results, type, _state.value.selectedImages.map(Uri::toString), clearSelection = true)
    }

    private fun saveRecognizedResultsWithImages(results: List<RecognitionResult>, type: String, images: List<String>, clearSelection: Boolean) {
        if (results.isEmpty()) return
        val current = _state.value
        val now = System.currentTimeMillis()
        val formatter = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.CHINA)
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
        _state.value = current.copy(entries = updated, selectedImages = if (clearSelection) emptyList() else current.selectedImages, recognizedResults = if (clearSelection) emptyList() else current.recognizedResults)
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

    fun addRecurringRule(title: String, amount: Double, type: String, primary: String, secondary: String, schedule: String, dayOfMonth: Int) {
        if (title.isBlank() || amount < 0) return
        val yesterday = java.util.Calendar.getInstance().apply { add(java.util.Calendar.DAY_OF_MONTH, -1) }
        val rule = RecurringRule(
            title = title.trim(), amount = amount, transactionType = type,
            primaryCategory = primary, secondaryCategory = secondary,
            schedule = schedule, dayOfMonth = dayOfMonth.coerceIn(1, 31),
            lastProcessedDate = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.CHINA).format(yesterday.time)
        )
        val updated = _state.value.recurringRules + rule
        recurringRuleRepository.save(updated)
        _state.value = _state.value.copy(recurringRules = updated)
        refreshRecurringEntries()
    }

    fun toggleRecurringRule(id: Long, enabled: Boolean) {
        val updated = _state.value.recurringRules.map { if (it.id == id) it.copy(enabled = enabled) else it }
        recurringRuleRepository.save(updated)
        _state.value = _state.value.copy(recurringRules = updated)
    }

    fun deleteRecurringRule(id: Long) {
        val updated = _state.value.recurringRules.filterNot { it.id == id }
        recurringRuleRepository.save(updated)
        _state.value = _state.value.copy(recurringRules = updated)
    }

    private fun refreshRecurringEntries() {
        recurringRuleEngine.applyDueRules()
        _state.value = _state.value.copy(entries = migrateEntryImages(repository.load()), recurringRules = recurringRuleRepository.load())
    }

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
        val stillUsed = (updated.flatMap { it.imageUris } + _state.value.backgroundJobs.flatMap { it.imageUris }).toSet()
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
