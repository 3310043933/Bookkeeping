package com.example.foodledger.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import com.example.foodledger.data.LedgerEntry
import com.example.foodledger.data.monthlyWeeklyStatistics
import com.example.foodledger.data.RecurringRule
import com.example.foodledger.recognition.ModelProvider
import com.example.foodledger.recognition.RecognitionResult
import com.example.foodledger.recognition.FoodRecognitionService
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*

private val categories = listOf("餐饮", "水果", "零食", "饮品", "买菜", "其他")

private fun matchesRecordPeriod(timestamp: Long, period: String): Boolean {
    if (period == "ALL") return true
    val now = Calendar.getInstance()
    val date = Calendar.getInstance().apply { timeInMillis = timestamp }
    return now.get(Calendar.YEAR) == date.get(Calendar.YEAR) &&
        (period != "MONTH" || now.get(Calendar.MONTH) == date.get(Calendar.MONTH))
}

private fun LedgerEntry.matchesSearch(query: String): Boolean {
    val keywords = query.trim().lowercase(Locale.getDefault()).split(Regex("\\s+")).filter(String::isNotBlank)
    if (keywords.isEmpty()) return true
    val date = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(transactionDate))
    val typeText = if (transactionType == "INCOME") "收入" else "支出 消费"
    val searchable = listOf(
        meal, note, primaryCategory, secondaryCategory, category,
        amount.toString(), "%.2f".format(Locale.US, amount), date, typeText
    ).joinToString(" ").lowercase(Locale.getDefault())
    return keywords.all(searchable::contains)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FoodLedgerApp(vm: LedgerViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val filterPrefs = remember { context.getSharedPreferences("ui_filters", android.content.Context.MODE_PRIVATE) }
    var showAdd by remember { mutableStateOf(false) }
    var editingEntry by remember { mutableStateOf<LedgerEntry?>(null) }
    var tab by remember { mutableIntStateOf(0) }
    var sortByEventDate by remember { mutableStateOf(filterPrefs.getBoolean("records_sort_event_date", false)) }
    var categoryFilter by remember { mutableStateOf(filterPrefs.getString("records_category", null)) }
    var searchQuery by remember { mutableStateOf(filterPrefs.getString("records_search_query", "").orEmpty()) }
    var recordType by remember { mutableStateOf(filterPrefs.getString("records_type", "ALL").orEmpty()) }
    var recordPeriod by remember { mutableStateOf(filterPrefs.getString("records_period", "ALL").orEmpty()) }
    var showRecordFilters by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    var showBackgroundJobs by remember { mutableStateOf(false) }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val todayStart = remember { startOfToday() }
    val activeEntries = state.entries.filter { it.deletedAt == 0L }
    val todayEntries = activeEntries.filter { it.transactionDate >= todayStart && it.transactionDate < todayStart + 86_400_000L }
    val todayTotal = todayEntries.filter { it.transactionType == "EXPENSE" }.sumOf { it.amount }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(Modifier.fillMaxWidth(.9f)) {
                AppDrawer(
                    state = state,
                    onSelect = vm::selectProvider,
                    onSaveKey = vm::saveProviderKey,
                    onSavePrompt = vm::saveRecognitionPrompt,
                    onClearLogs = vm::clearRequestLogs,
                    onAddCategory = vm::addCategory,
                    onDeletePrimary = vm::deletePrimaryCategory,
                    onDeleteSecondary = vm::deleteSecondaryCategory
                    ,onRestore = vm::restore
                    ,onPermanentlyDelete = vm::permanentlyDelete
                    ,onAddRecurringRule = vm::addRecurringRule
                    ,onToggleRecurringRule = vm::toggleRecurringRule
                    ,onDeleteRecurringRule = vm::deleteRecurringRule
                    ,onExportBackup = vm::exportBackup
                    ,onImportBackup = vm::restoreBackup
                )
            }
        }
    ) {
        Scaffold(
            topBar = {
                CenterAlignedTopAppBar(
                    title = { Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Default.AutoAwesome, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(8.dp)); Text("简记账", fontWeight = FontWeight.Bold) } },
                    navigationIcon = {
                        IconButton(onClick = { scope.launch { drawerState.open() } }) {
                            Icon(Icons.Default.Menu, "模型设置")
                        }
                    },
                    colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = MaterialTheme.colorScheme.background.copy(alpha = .96f))
                )
            },
            bottomBar = {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 6.dp) {
                    NavigationBarItem(tab == 0, { tab = 0 }, { Icon(Icons.Default.Home, null) }, label = { Text("今天") })
                NavigationBarItem(tab == 1, { tab = 1 }, { Icon(Icons.Default.ReceiptLong, null) }, label = { Text("全部") })
                NavigationBarItem(tab == 2, { tab = 2 }, { Icon(Icons.Default.BarChart, null) }, label = { Text("统计") })
                }
            },
            floatingActionButton = {
                if (tab == 1) SmallFloatingActionButton(onClick = { showAdd = true }) { Icon(Icons.Default.Add, "记一笔") }
                else ExtendedFloatingActionButton(onClick = { showAdd = true }, icon = { Icon(Icons.Default.Add, "记一笔") }, text = { Text("记一笔", fontWeight = FontWeight.SemiBold) })
            }
        ) { padding ->
            Box(Modifier.padding(padding).fillMaxSize()) {
                Column(Modifier.fillMaxSize()) {
                    if (tab == 0) SummaryCard(todayTotal, todayEntries.size)
                    val sortedEntries = if (sortByEventDate) activeEntries.sortedWith(
                        compareByDescending<LedgerEntry> { eventDateKey(it.transactionDate) }
                            .thenByDescending { it.createdAt }
                    ) else activeEntries.sortedByDescending { it.createdAt }
                    val shown = if (tab == 0) todayEntries else sortedEntries.filter {
                        (categoryFilter == null || it.primaryCategory == categoryFilter) && it.matchesSearch(searchQuery) &&
                            (recordType == "ALL" || it.transactionType == recordType) && matchesRecordPeriod(it.transactionDate, recordPeriod)
                    }
                    if (tab == 1) Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                        val filtered = categoryFilter != null || recordType != "ALL" || recordPeriod != "ALL" || searchQuery.isNotBlank()
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("全部记录", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text(if (filtered) "匹配 ${shown.size} 笔" else "共 ${shown.size} 笔", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                            }
                            IconButton(onClick = { showRecordFilters = true }) {
                                BadgedBox(badge = {
                                    if (searchQuery.isNotBlank() || categoryFilter != null || recordType != "ALL" || recordPeriod != "ALL") Badge()
                                }) { Icon(Icons.Default.Search, "搜索与分类筛选") }
                            }
                            Spacer(Modifier.width(2.dp))
                            AssistChip(onClick = { sortByEventDate = !sortByEventDate; filterPrefs.edit().putBoolean("records_sort_event_date", sortByEventDate).apply() }, label = { Text(if (sortByEventDate) "按事件日期" else "按添加时间") }, leadingIcon = { Icon(Icons.Default.Sort, null, Modifier.size(18.dp)) })
                        }
                        if (filtered) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                listOfNotNull(searchQuery.takeIf { it.isNotBlank() }?.let { "关键词：$it" }, categoryFilter, when(recordType) { "INCOME" -> "收入"; "EXPENSE" -> "支出"; else -> null }, when(recordPeriod) { "MONTH" -> "本月"; "YEAR" -> "今年"; else -> null }).joinToString(" · "),
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).clickable { showRecordFilters = true }
                            )
                            TextButton(onClick = {
                                searchQuery = ""; categoryFilter = null; recordType = "ALL"; recordPeriod = "ALL"
                                filterPrefs.edit().remove("records_search_query").remove("records_category").remove("records_type").remove("records_period").apply()
                            }, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("重置", style = MaterialTheme.typography.labelMedium) }
                        }
                        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = .45f), modifier = Modifier.fillMaxWidth()) {
                            val income = shown.filter { it.transactionType == "INCOME" }.sumOf { it.amount }
                            val expense = shown.filter { it.transactionType != "INCOME" }.sumOf { it.amount }
                            Row(Modifier.padding(horizontal = 10.dp, vertical = 7.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                listOf("收入" to income, "支出" to expense, "结余" to income - expense).forEach { (label, amount) ->
                                    Column { Text(label, style = MaterialTheme.typography.labelSmall); Text("¥%.2f".format(amount), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold) }
                                }
                            }
                        }
                    }
                    AnimatedContent(
                        targetState = tab,
                        modifier = Modifier.weight(1f),
                        transitionSpec = { (fadeIn(tween(220)) + slideInHorizontally { it / 10 }).togetherWith(fadeOut(tween(150)) + slideOutHorizontally { -it / 10 }) },
                        label = "主页切换"
                    ) { selectedTab ->
                        if(selectedTab==2) StatisticsView(activeEntries, Modifier.fillMaxSize()) else EntryList(shown, vm::delete, { entry -> editingEntry=entry; vm.setImages(entry.imageUris.map(Uri::parse)); showAdd=true }, Modifier.fillMaxSize(), groupByEventDate = selectedTab == 1 && sortByEventDate, emptyTitle = if(selectedTab == 1) "没有找到记录" else "今天还没有记录", emptyHint = if(selectedTab == 1) "试试更短的关键词，或重置筛选条件" else "点右下角开始记一笔", compact = selectedTab == 1)
                    }
                }
                BackgroundRecognitionQueue(state.backgroundJobs, { showBackgroundJobs = true }, Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = 12.dp))
            }
        }
    }

    if (state.backupBusy) AlertDialog(
        onDismissRequest = {},
        title = { Text("正在处理备份") },
        text = { Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(24.dp)); Spacer(Modifier.width(12.dp)); Text("正在处理账目和图片，请稍候…") } },
        confirmButton = {}
    )
    if (showRecordFilters) AlertDialog(
        onDismissRequest = { showRecordFilters = false },
        title = { Text("搜索记录") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it; filterPrefs.edit().putString("records_search_query", it).apply() },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("关键词") },
                    placeholder = { Text("名称、备注、金额或日期") },
                    leadingIcon = { Icon(Icons.Default.Search, null) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) IconButton(onClick = {
                            searchQuery = ""; filterPrefs.edit().remove("records_search_query").apply()
                        }) { Icon(Icons.Default.Close, "清空关键词") }
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { keyboard?.hide(); showRecordFilters = false }),
                    shape = RoundedCornerShape(16.dp)
                )
                Spacer(Modifier.height(12.dp))
                Text("收支类型", fontWeight = FontWeight.Bold)
                listOf("ALL" to "全部收支", "EXPENSE" to "支出", "INCOME" to "收入").forEach { (value, label) ->
                    FilterChip(selected = recordType == value, onClick = { recordType = value; filterPrefs.edit().putString("records_type", value).apply() }, label = { Text(label) })
                }
                Text("事件日期", fontWeight = FontWeight.Bold)
                listOf("ALL" to "全部时间", "MONTH" to "本月", "YEAR" to "今年").forEach { (value, label) ->
                    FilterChip(selected = recordPeriod == value, onClick = { recordPeriod = value; filterPrefs.edit().putString("records_period", value).apply() }, label = { Text(label) })
                }
                Text("一级分类", fontWeight = FontWeight.Bold)
                FilterChip(selected = categoryFilter == null, onClick = { categoryFilter = null; filterPrefs.edit().remove("records_category").apply() }, label = { Text("全部分类") })
                (state.categories.keys + activeEntries.map { it.primaryCategory }).distinct().forEach { category ->
                    FilterChip(selected = categoryFilter == category, onClick = { categoryFilter = category; filterPrefs.edit().putString("records_category", category).apply() }, label = { Text(category) })
                }
            }
        },
        confirmButton = { TextButton(onClick = { keyboard?.hide(); showRecordFilters = false }) { Text("查看结果") } },
        dismissButton = { TextButton(onClick = {
            searchQuery = ""; categoryFilter = null; recordType = "ALL"; recordPeriod = "ALL"
            filterPrefs.edit().remove("records_search_query").remove("records_category").remove("records_type").remove("records_period").apply()
        }) { Text("重置") } }
    )
    if (showBackgroundJobs) BackgroundJobsDialog(state.backgroundJobs, vm::retryBackgroundJob, vm::removeBackgroundJob) { showBackgroundJobs = false }

    if (showAdd) {
        AddEntrySheet(
            state = state,
            existing = editingEntry,
            onDismiss = { showAdd = false; editingEntry=null; vm.setImages(emptyList()); vm.consumeRecognition() },
            onImages = vm::setImages,
            onRemoveImage = vm::removeImage,
            onRecognize = { vm.recognizeImages() },
            onBackgroundRecognize = { type -> vm.enqueueBackgroundRecognition(type); editingEntry = null; showAdd = false },
            onSelectRecognized = vm::selectRecognizedResult,
            onSaveRecognized = { results, type -> vm.saveRecognizedResults(results, type); vm.consumeRecognition(); editingEntry=null; showAdd=false },
            onSave = { meal, amount, date, primary, secondary, type, note ->
                vm.saveEntry(editingEntry, meal, amount, date, primary, secondary, type, note)
                vm.consumeRecognition()
                editingEntry=null
                showAdd = false
            }
        )
    }
}

@Composable
private fun BackgroundRecognitionQueue(
    jobs: List<BackgroundRecognitionJob>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(jobs.isNotEmpty(), modifier = modifier, enter = fadeIn() + slideInHorizontally { -it }, exit = fadeOut() + slideOutHorizontally { -it }) {
        Surface(onClick = onClick, shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface.copy(alpha=.98f), shadowElevation = 7.dp) {
            Row(Modifier.padding(horizontal = 11.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (jobs.any { it.status == BackgroundJobStatus.RUNNING }) CircularProgressIndicator(Modifier.size(17.dp), strokeWidth = 2.dp)
                else Icon(Icons.Default.CloudQueue, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(7.dp)); Text("识别队列", style = MaterialTheme.typography.labelMedium); Spacer(Modifier.width(7.dp)); Badge { Text(jobs.size.toString()) }
            }
        }
    }
}

@Composable
private fun BackgroundJobsDialog(jobs: List<BackgroundRecognitionJob>, onRetry: (String)->Unit, onRemove: (String)->Unit, onDismiss:()->Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest=onDismiss,properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false)) {
        Surface(Modifier.fillMaxSize()) { Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.padding(8.dp),verticalAlignment=Alignment.CenterVertically){IconButton(onDismiss){Icon(Icons.Default.ArrowBack,"返回")};Text("后台识别队列",style=MaterialTheme.typography.headlineSmall);Spacer(Modifier.weight(1f));Badge{Text(jobs.size.toString())}}
            if(jobs.isEmpty()) Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){Text("暂无后台任务",color=MaterialTheme.colorScheme.secondary)}
            else LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){items(jobs,key={it.id}){job->
                Card(colors=CardDefaults.cardColors(containerColor=when(job.status){BackgroundJobStatus.FAILED->MaterialTheme.colorScheme.errorContainer;BackgroundJobStatus.SUCCESS->Color(0xFFE1F3DF);else->MaterialTheme.colorScheme.primaryContainer.copy(alpha=.5f)})){Row(Modifier.fillMaxWidth().padding(14.dp),verticalAlignment=Alignment.CenterVertically){
                    when(job.status){BackgroundJobStatus.RUNNING->CircularProgressIndicator(Modifier.size(22.dp),strokeWidth=2.dp);BackgroundJobStatus.QUEUED->Icon(Icons.Default.Schedule,null);BackgroundJobStatus.SUCCESS->Icon(Icons.Default.CheckCircle,null,tint=Color(0xFF2E7D32));BackgroundJobStatus.FAILED->Icon(Icons.Default.Error,null,tint=MaterialTheme.colorScheme.error)}
                    Spacer(Modifier.width(12.dp));Column(Modifier.weight(1f)){Text(job.provider.displayName,fontWeight=FontWeight.SemiBold);Text("${job.imageUris.size} 张图片 · ${job.message}",style=MaterialTheme.typography.bodySmall)}
                    if(job.status==BackgroundJobStatus.FAILED)TextButton({onRetry(job.id)}){Text("重试")};if(job.status==BackgroundJobStatus.SUCCESS || job.status==BackgroundJobStatus.FAILED)IconButton({onRemove(job.id)}){Icon(Icons.Default.DeleteOutline,"删除任务记录")}
                }}}
            }}
        }}
    }

@Composable
private fun AppDrawer(
    state: LedgerUiState,
    onSelect: (ModelProvider) -> Unit,
    onSaveKey: (ModelProvider, String) -> Unit,
    onSavePrompt: (String) -> Unit,
    onClearLogs: () -> Unit,
    onAddCategory: (String,String) -> Unit,
    onDeletePrimary: (String) -> Unit,
    onDeleteSecondary: (String,String) -> Unit,
    onRestore: (Long) -> Unit,
    onPermanentlyDelete: (Long) -> Unit,
    onAddRecurringRule: (String, Double, String, String, String, String, Int) -> Unit,
    onToggleRecurringRule: (Long, Boolean) -> Unit,
    onDeleteRecurringRule: (Long) -> Unit,
    onExportBackup: (Uri) -> Unit,
    onImportBackup: (Uri) -> Unit
) {
    var section by remember { mutableIntStateOf(-1) }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
      if(section==-1){
        Box(Modifier.fillMaxWidth().background(Brush.horizontalGradient(listOf(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.surface))).padding(22.dp)) {
            Column { Icon(Icons.Default.Tune, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.height(10.dp)); Text("简记账设置", style = MaterialTheme.typography.headlineSmall); Text("模型、分类与数据管理", color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.bodySmall) }
        }
        Spacer(Modifier.height(8.dp))
        NavigationDrawerItem(
            label = { Text("模型 Key 设置") }, selected = section == 0,
            onClick = { section = 0 }, icon = { Icon(Icons.Default.Key, null) }, modifier = Modifier.padding(horizontal = 12.dp)
        )
        NavigationDrawerItem(
            label = { Text("模型请求记录") }, selected = section == 1,
            onClick = { section = 1 }, icon = { Icon(Icons.Default.History, null) }, modifier = Modifier.padding(horizontal = 12.dp)
        )
        NavigationDrawerItem(
            label = { Text("分类管理") }, selected = section == 3,
            onClick = { section = 3 }, icon = { Icon(Icons.Default.Category, null) }, modifier = Modifier.padding(horizontal = 12.dp)
        )
        NavigationDrawerItem(
            label = { Text("识别指令设置") }, selected = section == 2,
            onClick = { section = 2 }, icon = { Icon(Icons.Default.EditNote, null) }, modifier = Modifier.padding(horizontal = 12.dp)
        )
        NavigationDrawerItem(
            label = { Text("自动记账") }, selected = section == 5,
            onClick = { section = 5 }, icon = { Icon(Icons.Default.EventRepeat, null) }, modifier = Modifier.padding(horizontal = 12.dp)
        )
        NavigationDrawerItem(
            label = { Text("备份与恢复") }, selected = section == 6,
            onClick = { section = 6 }, icon = { Icon(Icons.Default.Backup, null) }, modifier = Modifier.padding(horizontal = 12.dp)
        )
        NavigationDrawerItem(
            label = { Text("回收站") }, selected = section == 4,
            onClick = { section = 4 }, icon = { BadgedBox(badge = { if (state.entries.any { it.deletedAt > 0L }) Badge { Text(state.entries.count { it.deletedAt > 0L }.toString()) } }) { Icon(Icons.Default.DeleteOutline, null) } }, modifier = Modifier.padding(horizontal = 12.dp)
        )
      } else {
        Row(verticalAlignment=Alignment.CenterVertically,modifier=Modifier.padding(8.dp)){IconButton({section=-1}){Icon(Icons.Default.ArrowBack,"返回设置菜单")};Text(when(section){0->"模型 Key 设置";1->"模型请求记录";2->"识别指令设置";3->"分类管理";4->"回收站";6->"备份与恢复";else->"自动记账"},style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)}
        HorizontalDivider()
        Box(Modifier.weight(1f)) {
            when (section) {
                0 -> KeySettingsContent(state, onSelect, onSaveKey)
                1 -> RequestLogsContent(state, onClearLogs)
                2 -> PromptSettingsContent(state.recognitionPrompt, state.categories, onSavePrompt)
                3 -> CategorySettingsContent(state, onAddCategory, onDeletePrimary, onDeleteSecondary)
                4 -> RecycleBinContent(state.entries.filter { it.deletedAt > 0L }, onRestore, onPermanentlyDelete)
                6 -> BackupContent(state, onExportBackup, onImportBackup)
                else -> RecurringRulesContent(state, onAddRecurringRule, onToggleRecurringRule, onDeleteRecurringRule)
            }
        }
      }
    }
}

@Composable
private fun BackupContent(state: LedgerUiState, onExport: (Uri) -> Unit, onImport: (Uri) -> Unit) {
    var pendingRestore by remember { mutableStateOf<Uri?>(null) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri -> uri?.let(onExport) }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> pendingRestore = uri }
    val canOperate = !state.backupBusy && !state.recognizing && state.backgroundJobs.none { it.status == BackgroundJobStatus.QUEUED || it.status == BackgroundJobStatus.RUNNING }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("给账本留一份副本", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text("包含全部账目（含回收站）、原始图片、一级/二级分类、自动记账规则和识别指令。备份不包含 API Key、模型请求日志和本机后台任务。")
        Text("当前共 ${state.entries.size} 笔记录、${state.entries.flatMap { it.imageUris }.distinct().size} 个图片关联", color = MaterialTheme.colorScheme.secondary)
        Text("历史图片若已失效，会保留全部账目、备份可读取的图片，并在结果中提示缺失数量。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
        Button(onClick = { export.launch("简记账备份-${SimpleDateFormat("yyyy-MM-dd-HHmmss", Locale.CHINA).format(Date())}.zip") }, enabled = canOperate, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.UploadFile, null); Spacer(Modifier.width(8.dp)); Text("导出备份")
        }
        OutlinedButton(onClick = { import.launch(arrayOf("application/zip", "application/octet-stream", "application/x-zip-compressed")) }, enabled = canOperate, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.Restore, null); Spacer(Modifier.width(8.dp)); Text("从文件恢复")
        }
        Text("恢复将替换当前账目、分类、自动记账规则及识别指令，保留本机 API Key。建议先导出当前备份。文件内包含账目与图片，请妥善保存。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
        if (!canOperate && !state.backupBusy) Text("请等待前台或后台识别任务完成后操作。", color = MaterialTheme.colorScheme.primary)
        if (state.backupMessage.isNotBlank()) Text(state.backupMessage, fontWeight = FontWeight.SemiBold)
    }
    pendingRestore?.let { uri -> AlertDialog(
        onDismissRequest = { pendingRestore = null }, title = { Text("恢复并替换当前账本？") },
        text = { Text("备份校验通过后将覆盖当前数据，不会合并。现有 API Key 不受影响。请确认已备份当前账本。") },
        confirmButton = { TextButton(onClick = { pendingRestore = null; onImport(uri) }) { Text("确认恢复") } },
        dismissButton = { TextButton(onClick = { pendingRestore = null }) { Text("取消") } }
    ) }
}

@Composable
private fun RecurringRulesContent(
    state: LedgerUiState,
    onAdd: (String, Double, String, String, String, String, Int) -> Unit,
    onToggle: (Long, Boolean) -> Unit,
    onDelete: (Long) -> Unit
) {
    var title by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    var type by remember { mutableStateOf("EXPENSE") }
    var schedule by remember { mutableStateOf("MONTHLY") }
    var dayText by remember { mutableStateOf("5") }
    var primary by remember(state.categories) { mutableStateOf(state.categories.keys.firstOrNull().orEmpty()) }
    var secondary by remember(primary, state.categories) { mutableStateOf(state.categories[primary]?.firstOrNull().orEmpty()) }
    var error by remember { mutableStateOf("") }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha=.45f))) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("新建自动记账规则", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { FilterChip(type=="EXPENSE", {type="EXPENSE"}, {Text("消费 -")}); FilterChip(type=="INCOME", {type="INCOME"}, {Text("收入 +")}) }
                    OutlinedTextField(title, { title=it; error="" }, Modifier.fillMaxWidth(), label={Text(if(type=="INCOME") "收入名称" else "消费名称")}, singleLine=true)
                    OutlinedTextField(amount, { amount=it.filter { ch -> ch.isDigit() || ch=='.' }; error="" }, Modifier.fillMaxWidth(), label={Text("固定金额")}, prefix={Text("¥ ")}, singleLine=true)
                    Text("执行频率", style=MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        listOf("DAILY" to "每天", "WEEKDAYS" to "工作日", "MONTHLY" to "每月").forEach { (value,label) -> FilterChip(schedule==value,{schedule=value},{Text(label)}) }
                    }
                    AnimatedVisibility(schedule=="MONTHLY") { OutlinedTextField(dayText,{dayText=it.filter(Char::isDigit).take(2)},Modifier.fillMaxWidth(),label={Text("每月几号（1-31）")},singleLine=true) }
                    Text("一级分类", style=MaterialTheme.typography.labelLarge)
                    LazyRow(horizontalArrangement=Arrangement.spacedBy(6.dp)){items(state.categories.keys.toList()){item->FilterChip(primary==item,{primary=item;secondary=state.categories[item]?.firstOrNull().orEmpty()},{Text(item)})}}
                    Text("二级分类", style=MaterialTheme.typography.labelLarge)
                    LazyRow(horizontalArrangement=Arrangement.spacedBy(6.dp)){items(state.categories[primary].orEmpty()){item->FilterChip(secondary==item,{secondary=item},{Text(item)})}}
                    if(error.isNotBlank()) Text(error,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
                    Button({
                        val value=amount.toDoubleOrNull();val day=dayText.toIntOrNull()
                        when { title.isBlank()->error="请填写名称";value==null||value<0->error="请输入正确金额";schedule=="MONTHLY"&&(day==null||day !in 1..31)->error="日期请输入1到31";else->{onAdd(title,value,type,primary,secondary,schedule,day?:1);title="";amount="";error=""} }
                    },Modifier.fillMaxWidth()){Icon(Icons.Default.Add,null);Spacer(Modifier.width(6.dp));Text("添加自动记账")}
                }
            }
        }
        item { Text("已有规则", style=MaterialTheme.typography.titleMedium) }
        if(state.recurringRules.isEmpty()) item { Text("暂无自动记账规则",color=MaterialTheme.colorScheme.secondary) }
        items(state.recurringRules,key={it.id}) { rule -> RecurringRuleCard(rule,onToggle,onDelete) }
        item { Text("系统每天在后台检查一次；如受省电策略延迟，下一次打开应用时会自动补记且不会重复。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.secondary) }
    }
}

@Composable
private fun RecurringRuleCard(rule: RecurringRule, onToggle: (Long, Boolean) -> Unit, onDelete: (Long) -> Unit) {
    val frequency = when(rule.schedule){"DAILY"->"每天";"WEEKDAYS"->"工作日";else->"每月${rule.dayOfMonth}号"}
    Card(colors=CardDefaults.cardColors(containerColor=if(rule.enabled) MaterialTheme.colorScheme.surfaceVariant.copy(alpha=.55f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha=.25f))){
        Row(Modifier.fillMaxWidth().padding(12.dp),verticalAlignment=Alignment.CenterVertically){
            Box(Modifier.size(42.dp).background(MaterialTheme.colorScheme.primaryContainer,RoundedCornerShape(13.dp)),contentAlignment=Alignment.Center){Icon(Icons.Default.EventRepeat,null,tint=MaterialTheme.colorScheme.primary)}
            Spacer(Modifier.width(10.dp));Column(Modifier.weight(1f)){Text(rule.title,fontWeight=FontWeight.SemiBold);Text("$frequency · ${rule.primaryCategory}/${rule.secondaryCategory}",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.secondary);Text("${if(rule.transactionType=="INCOME") "+" else "-"}¥%.2f".format(rule.amount),fontWeight=FontWeight.Bold,color=if(rule.transactionType=="INCOME") Color(0xFF2E7D32) else MaterialTheme.colorScheme.primary)}
            Switch(rule.enabled,{onToggle(rule.id,it)});IconButton({onDelete(rule.id)}){Icon(Icons.Default.DeleteOutline,"删除规则",tint=MaterialTheme.colorScheme.error)}
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RecycleBinContent(entries: List<LedgerEntry>, onRestore: (Long) -> Unit, onPermanentlyDelete: (Long) -> Unit) {
    var pendingDelete by remember { mutableStateOf<LedgerEntry?>(null) }
    if (entries.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("回收站为空", color = MaterialTheme.colorScheme.secondary) }
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Text("向右滑动可恢复记录", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary) }
        items(entries.sortedByDescending { it.deletedAt }, key = { it.id }) { entry ->
            val dismiss = rememberSwipeToDismissBoxState(confirmValueChange = {
                if (it == SwipeToDismissBoxValue.StartToEnd) { onRestore(entry.id); true } else false
            })
            SwipeToDismissBox(
                state = dismiss,
                enableDismissFromEndToStart = false,
                backgroundContent = { Box(Modifier.fillMaxSize().background(Color(0xFF2E7D32), RoundedCornerShape(12.dp)).padding(16.dp), contentAlignment = Alignment.CenterStart) { Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Default.Restore, "恢复", tint = Color.White); Spacer(Modifier.width(6.dp)); Text("恢复", color = Color.White) } } }
            ) {
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(entry.meal, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${entry.primaryCategory} / ${entry.secondaryCategory} · ¥%.2f".format(entry.amount), style = MaterialTheme.typography.bodySmall)
                            Text("删除于 ${formatTime(entry.deletedAt)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                        }
                        IconButton({ pendingDelete = entry }) { Icon(Icons.Default.DeleteForever, "永久删除", tint = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        }
    }
    pendingDelete?.let { entry ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("永久删除？") },
            text = { Text("“${entry.meal}”永久删除后无法恢复。") },
            confirmButton = { TextButton({ onPermanentlyDelete(entry.id); pendingDelete = null }) { Text("永久删除", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton({ pendingDelete = null }) { Text("取消") } }
        )
    }
}

@Composable private fun CategorySettingsContent(state: LedgerUiState,onAdd:(String,String)->Unit,onDeletePrimary:(String)->Unit,onDeleteSecondary:(String,String)->Unit){
 var p by remember{mutableStateOf("")};var s by remember{mutableStateOf("")}
 var pendingPrimary by remember{mutableStateOf<String?>(null)};var pendingSecondary by remember{mutableStateOf<Pair<String,String>?>(null)}
 LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
  item{Text("一级 / 二级分类",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold)}
  items(state.categories.entries.toList()){e->Card{Column(Modifier.padding(12.dp)){Row(verticalAlignment=Alignment.CenterVertically){Text(e.key,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f));IconButton({pendingPrimary=e.key}){Icon(Icons.Default.Delete,"删除一级分类",tint=MaterialTheme.colorScheme.error)}};e.value.forEach{sub->Row(verticalAlignment=Alignment.CenterVertically){Text(sub,modifier=Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium);IconButton({pendingSecondary=e.key to sub},Modifier.size(36.dp)){Icon(Icons.Default.Close,"删除二级分类",Modifier.size(18.dp))}}}}}}
  item{OutlinedTextField(p,{p=it},Modifier.fillMaxWidth(),label={Text("一级类别")});OutlinedTextField(s,{s=it},Modifier.fillMaxWidth(),label={Text("二级类别")});Button({onAdd(p,s);s=""},Modifier.fillMaxWidth()){Text("添加分类")}}
 }
 pendingPrimary?.let{name->AlertDialog(onDismissRequest={pendingPrimary=null},title={Text("删除一级分类？")},text={Text("“$name”及其全部二级分类都会被删除，已有账目不会被删除。")},confirmButton={TextButton({onDeletePrimary(name);pendingPrimary=null}){Text("删除",color=MaterialTheme.colorScheme.error)}},dismissButton={TextButton({pendingPrimary=null}){Text("取消")}})}
 pendingSecondary?.let{pair->AlertDialog(onDismissRequest={pendingSecondary=null},title={Text("删除二级分类？")},text={Text("确定删除“${pair.second}”吗？已有账目不会被删除。")},confirmButton={TextButton({onDeleteSecondary(pair.first,pair.second);pendingSecondary=null}){Text("删除",color=MaterialTheme.colorScheme.error)}},dismissButton={TextButton({pendingSecondary=null}){Text("取消")}})}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StatisticsView(entries: List<LedgerEntry>, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("ui_filters", android.content.Context.MODE_PRIVATE) }
    var range by remember { mutableIntStateOf(prefs.getInt("stats_range", 1).coerceIn(1, 2)) }
    var includeIncome by remember { mutableStateOf(prefs.getBoolean("stats_income", true)) }
    var includeExpense by remember { mutableStateOf(prefs.getBoolean("stats_expense", true)) }
    var periodOffset by remember { mutableIntStateOf(if (prefs.getInt("stats_range", 1) == 0) 0 else prefs.getInt("stats_period_offset", 0)) }
    LaunchedEffect(Unit) {
        prefs.edit().putInt("stats_range", range).putInt("stats_period_offset", periodOffset).apply()
    }
    val bounds = remember(range, periodOffset) { statisticsBounds(range, periodOffset) }
    val displayedPeriod = remember(bounds) { Calendar.getInstance().apply { timeInMillis = bounds.first } }
    val calendarYear = displayedPeriod.get(Calendar.YEAR)
    val calendarMonth = displayedPeriod.get(Calendar.MONTH)
    var expandedWeek by remember(bounds, includeIncome, includeExpense) { mutableStateOf<Long?>(null) }
    val selectedEntries = entries.filter { (includeIncome && it.transactionType == "INCOME") || (includeExpense && it.transactionType == "EXPENSE") }
    val list = selectedEntries.filter { it.transactionDate in bounds.first until bounds.second }
    val expense = list.filter { it.transactionType == "EXPENSE" }.sumOf { it.amount }
    val income = list.filter { it.transactionType == "INCOME" }.sumOf { it.amount }

    LazyColumn(modifier, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 100.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(includeIncome, { if (includeExpense || !includeIncome) { includeIncome = !includeIncome; prefs.edit().putBoolean("stats_income", includeIncome).apply() } }, { Text("收入") }, leadingIcon = { if(includeIncome) Icon(Icons.Default.Check,null,Modifier.size(17.dp)) }, modifier=Modifier.weight(1f))
                FilterChip(includeExpense, { if (includeIncome || !includeExpense) { includeExpense = !includeExpense; prefs.edit().putBoolean("stats_expense", includeExpense).apply() } }, { Text("支出") }, leadingIcon = { if(includeExpense) Icon(Icons.Default.Check,null,Modifier.size(17.dp)) }, modifier=Modifier.weight(1f))
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("月", "年").forEachIndexed { position, label ->
                    val index = position + 1
                    FilterChip(range == index, { range = index; periodOffset = 0; prefs.edit().putInt("stats_range", index).putInt("stats_period_offset", 0).apply() }, { Text(label) }, modifier = Modifier.weight(1f))
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton({ periodOffset--; prefs.edit().putInt("stats_period_offset", periodOffset).apply() }) { Icon(Icons.Default.ChevronLeft, "上一周期") }
                Text(statisticsPeriodTitle(range, periodOffset), Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center, fontWeight = FontWeight.SemiBold)
                TextButton({ periodOffset = 0; prefs.edit().putInt("stats_period_offset", 0).apply() }) { Text("本期") }
                IconButton({ periodOffset++; prefs.edit().putInt("stats_period_offset", periodOffset).apply() }) { Icon(Icons.Default.ChevronRight, "下一周期") }
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = .48f))) {
                Column(Modifier.fillMaxWidth().padding(20.dp)) {
                    Text("本期结余", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary)
                    Spacer(Modifier.height(6.dp))
                    Text("¥%,.2f".format(income - expense), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(18.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .6f))
                    Spacer(Modifier.height(14.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        StatisticAmount("收入", "+¥%,.2f".format(income), Color(0xFF2E7D32))
                        StatisticAmount("支出", "-¥%,.2f".format(expense), MaterialTheme.colorScheme.primary)
                        StatisticAmount("记录", "${list.size} 笔", MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        }
        if (range == 1) item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), elevation = CardDefaults.cardElevation(2.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("收支趋势", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(16.dp))
                    SpendingCalendar(
                            entries = list,
                            year = calendarYear,
                            month = calendarMonth
                        )
                }
            }
        }
        if (range == 2) {
            item {
                Text(if (includeIncome && includeExpense) "月度周收支" else if (includeIncome) "月度周收入" else "月度周消费", style = MaterialTheme.typography.titleMedium)
                Text("左侧为所属周合计；周一决定月份，月初非周一的日期归上月。跨年周仅计算本年部分。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
            }
            val months = monthlyWeeklyStatistics(list, calendarYear).filter { it.year == calendarYear || it.entryCount > 0 }
            items(months, key = { "month-weeks-${it.year}-${it.month}" }) { month ->
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .35f),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(Modifier.fillMaxWidth().padding(10.dp).animateContentSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(Modifier.weight(.9f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text(if (month.year == calendarYear) "${month.month}月" else "${month.year}年12月", fontWeight = FontWeight.Bold)
                                Text(if (month.year == calendarYear) "所属周合计" else "跨年周 · 本年部分", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                                if (includeIncome) {
                                    Text("收入", style = MaterialTheme.typography.labelSmall)
                                    Text("+¥%.2f".format(month.income), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = Color(0xFF2E7D32))
                                }
                                if (includeExpense) {
                                    Text("支出", style = MaterialTheme.typography.labelSmall)
                                    Text("-¥%.2f".format(month.expense), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                                }
                                Text("${month.entryCount} 笔", style = MaterialTheme.typography.labelSmall)
                            }
                            Column(Modifier.weight(2f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                month.weeks.chunked(2).forEach { row ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        row.forEach { week ->
                                            val selected = expandedWeek == week.startMillis
                                            Surface(
                                                onClick = { expandedWeek = if (selected) null else week.startMillis },
                                                modifier = Modifier.weight(1f),
                                                shape = RoundedCornerShape(10.dp),
                                                color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                                                border = if (selected) androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null
                                            ) {
                                                Column(Modifier.padding(7.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                                    Text("第 ${week.number} 周", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                                                    val formatter = SimpleDateFormat("MM-dd", Locale.CHINA)
                                                    Text("${formatter.format(Date(week.startMillis))}\n至 ${formatter.format(Date(week.endExclusive - 1))}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                                                    if (includeIncome) Text("+¥%.2f".format(week.income), style = MaterialTheme.typography.labelMedium, color = Color(0xFF2E7D32))
                                                    if (includeExpense) Text("-¥%.2f".format(week.expense), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                                }
                                            }
                                        }
                                        if (row.size == 1) Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                        val selectedWeek = month.weeks.firstOrNull { it.startMillis == expandedWeek }
                        if (selectedWeek != null) {
                            HorizontalDivider()
                            Text("第 ${selectedWeek.number} 周 · ${selectedWeek.entries.size} 笔明细", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                            if (selectedWeek.entries.isEmpty()) Text("本周暂无符合条件的记录", style = MaterialTheme.typography.bodySmall)
                            selectedWeek.entries.sortedWith(compareByDescending<LedgerEntry> { it.transactionDate }.thenByDescending { it.createdAt }).forEach { entry ->
                                Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(entry.meal, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                                        Spacer(Modifier.width(8.dp))
                                        Text("${if (entry.transactionType == "INCOME") "+" else "-"}¥%.2f".format(entry.amount))
                                    }
                                    Text("${SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date(entry.transactionDate))} · ${entry.primaryCategory} / ${entry.secondaryCategory}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
                                    if (entry.note.isNotBlank()) Text(entry.note, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }
        }
        val categoryTotals = list.groupBy { it.primaryCategory }.mapValues { it.value.sumOf { e -> e.amount } }.entries.sortedByDescending { it.value }
        item { Text("分类支出", style = MaterialTheme.typography.titleMedium) }
        if (categoryTotals.isNotEmpty()) item { CategoryPieChart(categoryTotals.map { it.key to it.value }) }
        if (categoryTotals.isEmpty()) item { Text("当前周期暂无记录", color = MaterialTheme.colorScheme.secondary) }
        items(categoryTotals) { item ->
            Surface(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .45f), shape = RoundedCornerShape(14.dp)) {
                ListItem(headlineContent = { Text(item.key) }, trailingContent = { Text("¥%.2f".format(item.value), fontWeight = FontWeight.SemiBold) }, colors = ListItemDefaults.colors(containerColor = Color.Transparent))
            }
        }
    }
}

@Composable
private fun CategoryPieChart(values: List<Pair<String, Double>>) {
    val colors = listOf(Color(0xFFE15F35), Color(0xFF5B8FF9), Color(0xFF61B15A), Color(0xFFF6BD16), Color(0xFF9270CA), Color(0xFF78D3F8), Color(0xFF9661BC), Color(0xFFF6903D))
    val total = values.sumOf { it.second }.takeIf { it > 0 } ?: 1.0
    var selectedIndex by remember(values) { mutableStateOf<Int?>(null) }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha=.35f))) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(150.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    var start = -90f
                    values.forEachIndexed { index, item ->
                        val sweep = (item.second / total * 360.0).toFloat()
                        drawArc(colors[index % colors.size], start, sweep, useCenter = false, style = Stroke(width = size.minDimension * .22f))
                        start += sweep
                    }
                }
                val selected = selectedIndex?.let(values::getOrNull)
                Column(horizontalAlignment = Alignment.CenterHorizontally) { Text(selected?.first ?: "总计", style = MaterialTheme.typography.labelSmall, maxLines=1); Text("¥%.2f".format(selected?.second ?: total), fontWeight = FontWeight.Bold) }
            }
            Spacer(Modifier.width(26.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                values.take(6).forEachIndexed { index, item ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(7.dp)).clickable { selectedIndex = if(selectedIndex==index) null else index }.background(if(selectedIndex==index) colors[index%colors.size].copy(alpha=.12f) else Color.Transparent).padding(horizontal=4.dp,vertical=2.dp),verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(9.dp).background(colors[index % colors.size], CircleShape)); Spacer(Modifier.width(7.dp)); Text(item.first, Modifier.weight(1f), maxLines=1, overflow=TextOverflow.Ellipsis, style=MaterialTheme.typography.bodySmall); Text("%.0f%%".format(item.second / total * 100), style=MaterialTheme.typography.labelSmall) }
                }
            }
        }
    }
}

@Composable
private fun StatisticAmount(label: String, value: String, color: Color) {
    Column { Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary); Spacer(Modifier.height(4.dp)); Text(value, fontWeight = FontWeight.Bold, color = color) }
}

@Composable
private fun SpendingBarChart(entries: List<LedgerEntry>, range: Int, periodOffset: Int) {
    val buckets = remember(entries, range, periodOffset) { spendingBuckets(entries, range, periodOffset) }
    val max = buckets.maxOfOrNull { it.second }?.takeIf { it > 0 } ?: 1.0
    Column {
        Row(Modifier.fillMaxWidth().height(190.dp), horizontalArrangement = Arrangement.spacedBy(if (buckets.size > 20) 2.dp else 6.dp), verticalAlignment = Alignment.Bottom) {
            buckets.forEachIndexed { index, bucket ->
                Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                        Box(Modifier.fillMaxWidth(if (buckets.size > 20) .7f else .58f).fillMaxHeight((bucket.second / max).toFloat().coerceIn(.025f, 1f)).background(Brush.verticalGradient(listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer)), RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp)))
                    }
                    Spacer(Modifier.height(5.dp))
                    val showLabel = buckets.size <= 12 || index % 5 == 0 || index == buckets.lastIndex
                    Text(if (showLabel) bucket.first else "", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text("最高 ¥%.2f · 共 ¥%.2f".format(max, buckets.sumOf { it.second }), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
    }
}

@Composable
private fun BalanceLineChart(entries: List<LedgerEntry>, range: Int) {
    val buckets = remember(entries, range) { balanceBuckets(entries, range) }
    val values = buckets.map { it.second }
    val minimum = minOf(0.0, values.minOrNull() ?: 0.0)
    val maximum = maxOf(0.0, values.maxOrNull() ?: 0.0)
    val span = (maximum - minimum).takeIf { it > 0 } ?: 1.0
    val lineColor = MaterialTheme.colorScheme.primary
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    Column {
        Canvas(Modifier.fillMaxWidth().height(190.dp)) {
            val left = 8.dp.toPx(); val right = size.width - 8.dp.toPx()
            val top = 10.dp.toPx(); val bottom = size.height - 10.dp.toPx()
            val zeroY = bottom - ((0.0 - minimum) / span).toFloat() * (bottom - top)
            drawLine(gridColor, androidx.compose.ui.geometry.Offset(left, zeroY), androidx.compose.ui.geometry.Offset(right, zeroY), strokeWidth = 1.dp.toPx())
            if (values.isNotEmpty()) {
                val path = Path()
                values.forEachIndexed { index, value ->
                    val x = if (values.size == 1) left else left + (right - left) * index / (values.size - 1)
                    val y = bottom - ((value - minimum) / span).toFloat() * (bottom - top)
                    if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(path, lineColor, style = Stroke(width = 3.dp.toPx()))
                values.forEachIndexed { index, value ->
                    val x = if (values.size == 1) left else left + (right - left) * index / (values.size - 1)
                    val y = bottom - ((value - minimum) / span).toFloat() * (bottom - top)
                    drawCircle(lineColor, 3.dp.toPx(), androidx.compose.ui.geometry.Offset(x, y))
                }
            }
        }
        if (buckets.isNotEmpty()) Row(Modifier.fillMaxWidth()) {
            Text(buckets.first().first, style = MaterialTheme.typography.labelSmall)
            Text(buckets[buckets.lastIndex / 2].first, Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center, style = MaterialTheme.typography.labelSmall)
            Text(buckets.last().first, style = MaterialTheme.typography.labelSmall)
        }
        Spacer(Modifier.height(8.dp))
        Text("当前总结余 ¥%.2f · 最高 ¥%.2f · 最低 ¥%.2f".format(values.lastOrNull() ?: 0.0, maximum, minimum), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
    }
}

@Composable
private fun SpendingCalendar(entries: List<LedgerEntry>, year: Int, month: Int) {
    val calendar = remember(year, month) { Calendar.getInstance().apply { set(year, month, 1, 0, 0, 0); set(Calendar.MILLISECOND, 0) } }
    val days = calendar.getActualMaximum(Calendar.DAY_OF_MONTH)
    val offset = (calendar.get(Calendar.DAY_OF_WEEK) + 5) % 7
    var selectedDay by remember(year, month) { mutableStateOf<Int?>(null) }
    val values = remember(entries, year, month) {
        (1..days).associateWith { day ->
            entries.filter { entry ->
                Calendar.getInstance().apply { timeInMillis = entry.transactionDate }.let {
                    it.get(Calendar.YEAR) == year && it.get(Calendar.MONTH) == month && it.get(Calendar.DAY_OF_MONTH) == day
                }
            }.sumOf { it.amount }
        }
    }
    val max = values.values.maxOrNull()?.takeIf { it > 0 } ?: 1.0
    Column {
        Row(Modifier.fillMaxWidth()) { listOf("一", "二", "三", "四", "五", "六", "日").forEach { Text(it, Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary) } }
        Spacer(Modifier.height(6.dp))
        val cells = List(offset) { 0 } + (1..days).toList()
        cells.chunked(7).forEach { week ->
            Row(Modifier.fillMaxWidth()) {
                (week + List(7 - week.size) { 0 }).forEach { day ->
                    val amount = values[day] ?: 0.0
                    val alpha = if (amount == 0.0) .04f else (.14f + .72f * (amount / max).toFloat()).coerceAtMost(.86f)
                    Surface(
                        modifier = Modifier.weight(1f).padding(3.dp).aspectRatio(1f).clickable(enabled = day > 0) { selectedDay = day },
                        color = if (day == 0) Color.Transparent else MaterialTheme.colorScheme.primary.copy(alpha = alpha),
                        shape = RoundedCornerShape(10.dp),
                        border = if (day > 0 && selectedDay == day) androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null
                    ) { Box(contentAlignment = Alignment.Center) {
                        if (day > 0) Column(horizontalAlignment = Alignment.CenterHorizontally) { Text(day.toString(), style = MaterialTheme.typography.bodySmall); if (amount > 0) Text("%.0f".format(amount), style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                    } }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) { Text("少", style = MaterialTheme.typography.labelSmall); Spacer(Modifier.width(6.dp)); repeat(4) { index -> Box(Modifier.padding(2.dp).size(18.dp).background(MaterialTheme.colorScheme.primary.copy(alpha = .15f + index * .2f), RoundedCornerShape(5.dp))) }; Spacer(Modifier.width(4.dp)); Text("多", style = MaterialTheme.typography.labelSmall) }
        Spacer(Modifier.height(14.dp))
        val day = selectedDay
        if (day == null) Text("点击日期查看当天明细", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
        else {
            val dayStart = (calendar.clone() as Calendar).apply { set(Calendar.DAY_OF_MONTH, day) }.timeInMillis
            val dayEntries = entries.filter { eventDateKey(it.transactionDate) == dayStart }.sortedByDescending { it.createdAt }
            HorizontalDivider()
            Spacer(Modifier.height(12.dp))
            Text("%04d-%02d-%02d · %d 笔".format(year, month + 1, day, dayEntries.size), fontWeight = FontWeight.Bold)
            val dayIncome = dayEntries.filter { it.transactionType == "INCOME" }.sumOf { it.amount }
            val dayExpense = dayEntries.filter { it.transactionType != "INCOME" }.sumOf { it.amount }
            Text("收入 ¥%.2f · 支出 ¥%.2f".format(dayIncome, dayExpense), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
            if (dayEntries.isEmpty()) Text("当天没有符合收支选项的记录", Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.secondary)
            dayEntries.forEach { entry ->
                Spacer(Modifier.height(8.dp))
                Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .35f)) {
                    Column(Modifier.fillMaxWidth().padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(entry.meal, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.width(8.dp))
                            Text("${if (entry.transactionType == "INCOME") "+" else "-"}¥%.2f".format(entry.amount), color = if (entry.transactionType == "INCOME") Color(0xFF2E7D32) else MaterialTheme.colorScheme.primary)
                        }
                        Text("${entry.primaryCategory} / ${entry.secondaryCategory}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
                        if (entry.note.isNotBlank()) Text(entry.note, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

private fun periodAnchor(range: Int, periodOffset: Int): Calendar = Calendar.getInstance().apply {
    when (range) { 0 -> add(Calendar.DAY_OF_MONTH, periodOffset * 7); 1 -> add(Calendar.MONTH, periodOffset); else -> add(Calendar.YEAR, periodOffset) }
}

private fun statisticsBounds(range: Int, periodOffset: Int): Pair<Long, Long> {
    val start = periodAnchor(range, periodOffset).apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
    when (range) { 0 -> start.add(Calendar.DAY_OF_MONTH, -6); 1 -> start.set(Calendar.DAY_OF_MONTH, 1); else -> { start.set(Calendar.MONTH, 0); start.set(Calendar.DAY_OF_MONTH, 1) } }
    val end = (start.clone() as Calendar).apply { when (range) { 0 -> add(Calendar.DAY_OF_MONTH, 7); 1 -> add(Calendar.MONTH, 1); else -> add(Calendar.YEAR, 1) } }
    return start.timeInMillis to end.timeInMillis
}

private fun statisticsPeriodTitle(range: Int, periodOffset: Int): String {
    val anchor = periodAnchor(range, periodOffset)
    return when (range) {
        0 -> { val end = anchor.clone() as Calendar; val start = anchor.clone() as Calendar; start.add(Calendar.DAY_OF_MONTH, -6); "%02d-%02d 至 %02d-%02d".format(start.get(Calendar.MONTH)+1, start.get(Calendar.DAY_OF_MONTH), end.get(Calendar.MONTH)+1, end.get(Calendar.DAY_OF_MONTH)) }
        1 -> "${anchor.get(Calendar.YEAR)}年${anchor.get(Calendar.MONTH)+1}月"
        else -> "${anchor.get(Calendar.YEAR)}年"
    }
}

private fun spendingBuckets(entries: List<LedgerEntry>, range: Int, periodOffset: Int): List<Pair<String, Double>> {
    val expenses = entries
    val anchor = periodAnchor(range, periodOffset)
    return when (range) {
        0 -> (6 downTo 0).map { ago -> (anchor.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, -ago) }.let { cal -> val day = cal.get(Calendar.DAY_OF_YEAR); val year = cal.get(Calendar.YEAR); "${cal.get(Calendar.MONTH)+1}/${cal.get(Calendar.DAY_OF_MONTH)}" to expenses.filter { e -> Calendar.getInstance().apply { timeInMillis=e.transactionDate }.let { it.get(Calendar.YEAR)==year && it.get(Calendar.DAY_OF_YEAR)==day } }.sumOf { it.amount } } }
        1 -> (1..anchor.getActualMaximum(Calendar.DAY_OF_MONTH)).map { day -> day.toString() to expenses.filter { e -> Calendar.getInstance().apply { timeInMillis=e.transactionDate }.let { it.get(Calendar.YEAR)==anchor.get(Calendar.YEAR) && it.get(Calendar.MONTH)==anchor.get(Calendar.MONTH) && it.get(Calendar.DAY_OF_MONTH)==day } }.sumOf { it.amount } }
        else -> anchor.get(Calendar.YEAR).let { year -> (0..11).map { month -> "${month+1}月" to expenses.filter { e -> Calendar.getInstance().apply { timeInMillis=e.transactionDate }.let { it.get(Calendar.YEAR)==year && it.get(Calendar.MONTH)==month } }.sumOf { it.amount } } }
    }
}

private fun balanceBuckets(entries: List<LedgerEntry>, range: Int): List<Pair<String, Double>> {
    if (entries.isEmpty()) return emptyList()
    val now = Calendar.getInstance()
    val periods: List<Pair<String, Pair<Int, Int>>> = when (range) {
        0 -> (1..now.getActualMaximum(Calendar.DAY_OF_MONTH)).map { it.toString() to (now.get(Calendar.YEAR) to (now.get(Calendar.MONTH) * 100 + it)) }
        1 -> (0..11).map { "${it + 1}月" to (now.get(Calendar.YEAR) to it) }
        else -> {
            val dates = entries.map { Calendar.getInstance().apply { timeInMillis = it.transactionDate } }
            val first = dates.minByOrNull { it.timeInMillis } ?: now
            val result = mutableListOf<Pair<String, Pair<Int, Int>>>()
            var year = first.get(Calendar.YEAR); var month = first.get(Calendar.MONTH)
            val endYear = now.get(Calendar.YEAR); val endMonth = now.get(Calendar.MONTH)
            while (year < endYear || (year == endYear && month <= endMonth)) { result += "%d-%02d".format(year, month + 1) to (year to month); month++; if (month == 12) { month = 0; year++ } }
            result
        }
    }
    var balance = 0.0
    return periods.map { (label, key) ->
        val amount = entries.filter { entry -> Calendar.getInstance().apply { timeInMillis = entry.transactionDate }.let { cal ->
            if (range == 0) cal.get(Calendar.YEAR) == key.first && cal.get(Calendar.MONTH) == key.second / 100 && cal.get(Calendar.DAY_OF_MONTH) == key.second % 100
            else cal.get(Calendar.YEAR) == key.first && cal.get(Calendar.MONTH) == key.second
        }}.sumOf { if (it.transactionType == "INCOME") it.amount else -it.amount }
        balance += amount
        label to balance
    }
}

@Composable
private fun KeySettingsContent(
    state: LedgerUiState,
    onSelect: (ModelProvider) -> Unit,
    onSaveKey: (ModelProvider, String) -> Unit
) {
    val uriHandler = LocalUriHandler.current
    var visibleKeys by remember { mutableStateOf(emptySet<ModelProvider>()) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Key, null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(10.dp))
            Column {
                Text("智能识别设置", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("选择模型并填写 API Key", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
            }
        }
        HorizontalDivider()
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(ModelProvider.entries, key = { it.name }) { provider ->
                val selected = state.selectedProvider == provider
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .45f)
                    )
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected, { onSelect(provider) })
                            Column(Modifier.weight(1f)) {
                                Text(provider.displayName, fontWeight = FontWeight.SemiBold)
                                Text(provider.modelName, style = MaterialTheme.typography.labelSmall)
                            }
                            TextButton(onClick = { uriHandler.openUri(provider.keyUrl) }) {
                                Text("获取 Key")
                                Icon(Icons.Default.OpenInNew, null, Modifier.size(16.dp))
                            }
                        }
                        OutlinedTextField(
                            value = state.providerKeys[provider].orEmpty(),
                            onValueChange = { onSaveKey(provider, it) },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("API Key") },
                            placeholder = { Text("粘贴 ${provider.displayName} Key") },
                            singleLine = true,
                            visualTransformation = if (provider in visibleKeys) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                IconButton(onClick = {
                                    visibleKeys = if (provider in visibleKeys) visibleKeys - provider else visibleKeys + provider
                                }) {
                                    Icon(if (provider in visibleKeys) Icons.Default.VisibilityOff else Icons.Default.Visibility, "显示或隐藏 Key")
                                }
                            }
                        )
                    }
                }
            }
            item {
                Text(
                    "Key 使用 Android Keystore 加密后仅保存在本机。识别时图片会发送给当前选中的模型厂商。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.padding(4.dp)
                )
            }
        }
    }
}

@Composable
private fun RequestLogsContent(state: LedgerUiState, onClearLogs: () -> Unit) {
    var expandedId by remember { mutableStateOf<Long?>(null) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("最近 50 条请求", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onClearLogs, enabled = state.requestLogs.isNotEmpty()) { Text("清空") }
        }
        if (state.requestLogs.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("暂无请求记录") }
        } else LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(state.requestLogs, key = { it.id }) { log ->
                Card(onClick = { expandedId = if (expandedId == log.id) null else log.id }) {
                    Column(Modifier.padding(12.dp)) {
                        Row(Modifier.fillMaxWidth()) {
                            Text(log.provider, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            Text(if (log.error.isBlank()) "成功" else "失败", color = if (log.error.isBlank()) Color(0xFF2E7D32) else MaterialTheme.colorScheme.error)
                        }
                        Text("${formatTime(log.timestamp)} · ${log.imageCount} 张 · ${log.durationMs} ms", style = MaterialTheme.typography.bodySmall)
                        if (expandedId == log.id) {
                            HorizontalDivider(Modifier.padding(vertical = 8.dp))
                            Text("模型：${log.model}", style = MaterialTheme.typography.bodySmall)
                            Text("请求指令：\n${log.prompt}", style = MaterialTheme.typography.bodySmall)
                            Text(if (log.error.isBlank()) "原始响应：\n${log.response}" else "错误：\n${log.error}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PromptSettingsContent(prompt: String, categoryTree: Map<String, List<String>>, onSavePrompt: (String) -> Unit) {
    var draft by remember(prompt) { mutableStateOf(prompt) }
    val actualPrompt = remember(draft, categoryTree) { FoodRecognitionService.buildPrompt(draft, categoryTree) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("让模型做什么", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text("JSON 字段格式由应用固定附加，这里只需描述识别规则。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(draft, { draft = it }, Modifier.fillMaxWidth(), label = { Text("自定义识别指令") }, minLines = 6)
        Spacer(Modifier.height(12.dp))
        Button(onClick = { onSavePrompt(draft) }, modifier = Modifier.fillMaxWidth()) { Text("保存识别指令") }
        Spacer(Modifier.height(20.dp))
        Text("实际发送的完整指令", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text("包含当前分类树和固定 JSON 数组格式，会随上面的内容实时更新。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(actualPrompt, {}, Modifier.fillMaxWidth(), readOnly = true, minLines = 10)
    }
}

@Composable
private fun SummaryCard(total: Double, count: Int) {
    Surface(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp).fillMaxWidth().shadow(10.dp, RoundedCornerShape(24.dp), ambientColor = MaterialTheme.colorScheme.primary.copy(alpha=.12f), spotColor = MaterialTheme.colorScheme.primary.copy(alpha=.18f)),
        shape = RoundedCornerShape(24.dp), color = Color.Transparent
    ) {
        Row(Modifier.background(Brush.linearGradient(listOf(Color(0xFFFFD7C6), Color(0xFFFFEEE7)))).padding(horizontal = 22.dp, vertical = 24.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Default.Today, null, Modifier.size(17.dp), tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(6.dp)); Text("今日消费", color = MaterialTheme.colorScheme.secondary) }
                Spacer(Modifier.height(7.dp))
                AnimatedContent(total, label = "金额变化") { value -> Text("¥ %.2f".format(value), style = MaterialTheme.typography.headlineMedium, color = Color(0xFF4A1608)) }
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("今日记录", color = MaterialTheme.colorScheme.secondary)
                Spacer(Modifier.height(7.dp))
                AnimatedContent(count, label = "笔数变化") { value -> Text("$value 笔", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EntryList(entries: List<LedgerEntry>, onDelete: (Long) -> Unit, onEdit: (LedgerEntry) -> Unit, modifier: Modifier = Modifier, groupByEventDate: Boolean = false, emptyTitle: String = "今天还没有记录", emptyHint: String = "点右下角开始记一笔", compact: Boolean = false) {
    if (entries.isEmpty()) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(88.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape), contentAlignment = Alignment.Center) { Icon(Icons.Default.ReceiptLong, null, Modifier.size(42.dp), tint = MaterialTheme.colorScheme.primary) }
                Spacer(Modifier.height(12.dp))
                Text(emptyTitle, style = MaterialTheme.typography.titleMedium)
                Text(emptyHint, color = MaterialTheme.colorScheme.secondary)
            }
        }
        return
    }
    LazyColumn(
        modifier,
        contentPadding = PaddingValues(start = if (compact) 12.dp else 16.dp, end = if (compact) 12.dp else 16.dp, top = if (compact) 6.dp else 12.dp, bottom = if (compact) 76.dp else 100.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 16.dp)
    ) {
        if (groupByEventDate) {
            val groups = entries.groupBy { eventDateKey(it.transactionDate) }.toList()
            items(groups, key = { it.first }) { (dateKey, dayEntries) ->
                val dayExpense = dayEntries.filter { it.transactionType == "EXPENSE" }.sumOf { it.amount }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .32f),
                    shape = RoundedCornerShape(if (compact) 16.dp else 22.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(Modifier.padding(if (compact) 6.dp else 12.dp), verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 10.dp)) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(formatGroupDate(dateKey), style = if (compact) MaterialTheme.typography.labelLarge else MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                            Spacer(Modifier.width(if (compact) 6.dp else 10.dp))
                            Text("共消费 ¥%.2f".format(dayExpense), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.weight(1f))
                            Text("${dayEntries.size} 笔", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
                        }
                        dayEntries.forEach { entry ->
                            key(entry.id) { DismissibleEntry(entry, onDelete, onEdit, compact) }
                        }
                    }
                }
            }
        } else items(entries, key = { it.id }) { entry ->
            DismissibleEntry(entry, onDelete, onEdit, compact)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DismissibleEntry(entry: LedgerEntry, onDelete: (Long) -> Unit, onEdit: (LedgerEntry) -> Unit, compact: Boolean = false) {
    val currentOnDelete by rememberUpdatedState(onDelete)
    val dismiss = rememberSwipeToDismissBoxState(
        confirmValueChange = { it != SwipeToDismissBoxValue.StartToEnd }
    )
    LaunchedEffect(dismiss.currentValue) {
        if (dismiss.currentValue == SwipeToDismissBoxValue.EndToStart) {
            currentOnDelete(entry.id)
        }
    }
    SwipeToDismissBox(
        state = dismiss,
        enableDismissFromStartToEnd = false,
        backgroundContent = { Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.error, RoundedCornerShape(if (compact) 12.dp else 20.dp)).padding(if (compact) 10.dp else 16.dp), contentAlignment = Alignment.CenterEnd) { Icon(Icons.Default.Delete, "删除", tint = Color.White) } }
    ) { EntryCard(entry, onEdit, compact) }
}

private fun eventDateKey(timeMillis: Long): Long = Calendar.getInstance().apply {
    timeInMillis = timeMillis
    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
}.timeInMillis

private fun formatGroupDate(timeMillis: Long): String = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date(timeMillis))

@Composable
private fun EntryCard(entry: LedgerEntry, onEdit: (LedgerEntry) -> Unit, compact: Boolean = false) {
    val cardColor = if (entry.transactionType == "INCOME") Color(0xFFF0F8EE) else Color(0xFFFFF1EB)
    val cardBorder = if (entry.transactionType == "INCOME") Color(0xFFD6EAD2) else Color(0xFFF4DCD2)
    Card(
        onClick={onEdit(entry)},
        modifier=Modifier.fillMaxWidth().animateContentSize(),
        shape = RoundedCornerShape(if (compact) 12.dp else 20.dp),
        colors = CardDefaults.cardColors(containerColor = cardColor),
        border = androidx.compose.foundation.BorderStroke(1.dp, cardBorder),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Row(Modifier.padding(horizontal = if (compact) 10.dp else 14.dp, vertical = if (compact) 8.dp else 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(if (compact) 32.dp else 48.dp).background(if(entry.transactionType=="INCOME") Color(0xFFE1F3DF) else MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(if (compact) 10.dp else 15.dp)), contentAlignment = Alignment.Center) {
                Icon(if(entry.transactionType=="INCOME") Icons.Default.SouthWest else Icons.Default.RestaurantMenu, null, modifier = Modifier.size(if (compact) 18.dp else 24.dp), tint = if(entry.transactionType=="INCOME") Color(0xFF2E7D32) else MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.width(if (compact) 8.dp else 12.dp))
            Column(Modifier.weight(1f)) {
                Text(entry.meal, style = if (compact) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${entry.primaryCategory} / ${entry.secondaryCategory} · ${formatDate(entry.transactionDate)}" + if (compact && entry.imageUris.isNotEmpty()) " · ${entry.imageUris.size} 图" else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary, maxLines = if (compact) 1 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
                if (entry.note.isNotBlank()) Text(entry.note, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                if (!compact && entry.imageUris.isNotEmpty()) Text("${entry.imageUris.size} 张图片", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
            Surface(color = if(entry.transactionType=="INCOME") Color(0xFFE1F3DF) else MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(if (compact) 8.dp else 10.dp)) { Text("${if(entry.transactionType=="INCOME") "+" else "-"}¥ %.2f".format(entry.amount), Modifier.padding(horizontal=if (compact) 6.dp else 9.dp,vertical=if (compact) 4.dp else 6.dp), style = if (compact) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold, color=if(entry.transactionType=="INCOME") Color(0xFF2E7D32) else MaterialTheme.colorScheme.primary) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun AddEntrySheet(
    state: LedgerUiState,
    existing: LedgerEntry?,
    onDismiss: () -> Unit,
    onImages: (List<Uri>) -> Unit,
    onRemoveImage: (Uri) -> Unit,
    onRecognize: () -> Unit,
    onBackgroundRecognize: (String) -> Unit,
    onSelectRecognized: (RecognitionResult) -> Unit,
    onSaveRecognized: (List<RecognitionResult>, String) -> Unit,
    onSave: (String, Double, String, String, String, String, String) -> Unit
) {
    val context = LocalContext.current
    var meal by remember(existing) { mutableStateOf(existing?.meal.orEmpty()) }
    var amount by remember(existing) { mutableStateOf(existing?.amount?.toString().orEmpty()) }
    var date by remember(existing) { mutableStateOf(SimpleDateFormat("yyyy-MM-dd",Locale.CHINA).format(Date(existing?.transactionDate ?: System.currentTimeMillis()))) }
    var primary by remember(existing) { mutableStateOf(existing?.primaryCategory ?: state.categories.keys.firstOrNull().orEmpty()) }
    var secondary by remember(existing, primary) { mutableStateOf(existing?.secondaryCategory ?: state.categories[primary]?.firstOrNull().orEmpty()) }
    var type by remember(existing) { mutableStateOf(existing?.transactionType ?: "EXPENSE") }
    var note by remember(existing) { mutableStateOf(existing?.note.orEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }
    var previewUri by remember { mutableStateOf<Uri?>(null) }
    var selectedResultIndexes by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var showDatePicker by remember { mutableStateOf(false) }
    val datePickerState = rememberDatePickerState(initialSelectedDateMillis = existing?.transactionDate ?: System.currentTimeMillis())

    LaunchedEffect(state.recognizedResults) {
        selectedResultIndexes = state.recognizedResults.indices.toSet()
    }

    LaunchedEffect(state.recognizedMeal) {
        if (state.recognizedMeal.isNotBlank()) {
            meal = state.recognizedMeal
            primary = state.recognizedPrimaryCategory
            secondary = state.recognizedCategory
            if (state.recognizedAmount.isNotBlank()) amount = state.recognizedAmount
            if (state.recognizedDate.isNotBlank()) date = state.recognizedDate
            note = state.recognizedNote
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(12)) { uris ->
        uris.forEach { uri ->
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
        if (uris.isNotEmpty()) onImages((state.selectedImages + uris).distinct().take(12))
    }

    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
      Surface(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxWidth().navigationBarsPadding(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item { Row(verticalAlignment=Alignment.CenterVertically){IconButton(onDismiss){Icon(Icons.Default.ArrowBack,"返回")};Text(if(existing==null) "记一笔" else "修改记录", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)} }
            item { Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) { FilterChip(type=="EXPENSE",{type="EXPENSE"},{Text("消费 -")}); FilterChip(type=="INCOME",{type="INCOME"},{Text("收入 +")}) } }
            item {
                OutlinedTextField(meal, { meal = it; error = null }, Modifier.fillMaxWidth(), label = { Text(if (type == "INCOME") "收入来源" else "消费了什么") }, singleLine = true)
            }
            item {
                OutlinedTextField(
                    amount, { amount = it.filter { ch -> ch.isDigit() || ch == '.' }; error = null },
                    Modifier.fillMaxWidth(), label = { Text(if (type == "INCOME") "收入金额" else "消费金额") }, prefix = { Text("¥ ") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                )
            }
            item {
                OutlinedTextField(
                    value = date,
                    onValueChange = {},
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("日期") },
                    readOnly = true,
                    singleLine = true,
                    trailingIcon = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = {
                                date = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date())
                                val utcDateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).apply { timeZone = TimeZone.getTimeZone("UTC") }
                                utcDateFormat.parse(date)?.time?.let {
                                    datePickerState.selectedDateMillis = it
                                    datePickerState.displayedMonthMillis = it
                                }
                                error = null
                            }) { Text("今天") }
                            IconButton({ showDatePicker = true }) { Icon(Icons.Default.CalendarMonth, "选择日期") }
                        }
                    }
                )
            }
            item {
                Text("一级分类", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    state.categories.keys.forEach { item -> FilterChip(primary == item, { primary=item; secondary=state.categories[item]?.firstOrNull().orEmpty() }, { Text(item) }) }
                }
                Text("二级分类", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) { state.categories[primary].orEmpty().forEach { item -> FilterChip(secondary==item,{secondary=item},{Text(item)}) } }
            }
            item {
                OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), label = { Text("备注（可选）") }, minLines = 2)
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(
                        onClick = {
                            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        }
                    ) {
                        Icon(Icons.Default.AddPhotoAlternate, null)
                        Spacer(Modifier.width(6.dp))
                        Text("批量选择图片")
                    }
                    if (state.selectedImages.isNotEmpty()) {
                        Spacer(Modifier.width(10.dp))
                        Text("最多 12 张", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                    }
                }
            }
            if (state.selectedImages.isNotEmpty()) {
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(state.selectedImages, key = { it.toString() }) { uri ->
                            Box {
                                AsyncImage(uri, "点击放大图片", Modifier.size(86.dp).clip(RoundedCornerShape(12.dp)).clickable { previewUri = uri }, contentScale = ContentScale.Crop)
                                IconButton(
                                    onClick = { onRemoveImage(uri) },
                                    modifier = Modifier.align(Alignment.TopEnd).size(28.dp).background(Color.Black.copy(alpha = .55f), CircleShape)
                                ) { Icon(Icons.Default.Close, "移除", tint = Color.White, modifier = Modifier.size(16.dp)) }
                            }
                        }
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = onRecognize, enabled = !state.recognizing, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) {
                            if (state.recognizing) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                            else Icon(Icons.Default.AutoAwesome, null)
                            Spacer(Modifier.width(6.dp))
                            Text(if (state.recognizing) "识别中…" else "${state.selectedProvider.displayName} 识别", maxLines = 1)
                        }
                        FilledTonalButton(onClick = { onBackgroundRecognize(type) }, enabled = !state.recognizing, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) {
                            Icon(Icons.Default.CloudUpload, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("后台识别\n自动保存", maxLines = 2)
                        }
                    }
                }
            }
            if (state.recognitionError.isNotBlank()) {
                item { Text(state.recognitionError, color = MaterialTheme.colorScheme.error) }
            }
            if (state.recognizedResults.size > 1) {
                item {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("识别到 ${state.recognizedResults.size} 条", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        TextButton(onClick = {
                            selectedResultIndexes = if (selectedResultIndexes.size == state.recognizedResults.size) emptySet() else state.recognizedResults.indices.toSet()
                        }) { Text(if (selectedResultIndexes.size == state.recognizedResults.size) "全部取消" else "全部选择") }
                    }
                }
                item {
                    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp), border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Spacer(Modifier.width(40.dp)); Text("商品 / 分类", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium); Text("日期", Modifier.width(82.dp), style = MaterialTheme.typography.labelMedium); Text("金额", Modifier.width(68.dp), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                itemsIndexed(state.recognizedResults) { index, result ->
                    val checked = index in selectedResultIndexes
                    Surface(
                        Modifier.fillMaxWidth().clickable { onSelectRecognized(result) },
                        color = if (checked) MaterialTheme.colorScheme.primaryContainer.copy(alpha = .45f) else MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(8.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Row(Modifier.fillMaxWidth().padding(vertical = 5.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked, { isChecked -> selectedResultIndexes = if (isChecked) selectedResultIndexes + index else selectedResultIndexes - index })
                            Column(Modifier.weight(1f)) {
                                Text(result.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                Text("${result.primaryCategory} / ${result.secondaryCategory}", maxLines = 1, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                            }
                            Text(result.date.ifBlank { "--" }, Modifier.width(82.dp), maxLines = 1, style = MaterialTheme.typography.bodySmall)
                            Text("¥%.2f".format(result.amount), Modifier.width(68.dp), maxLines = 1, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                item {
                    Button(
                        onClick = { onSaveRecognized(state.recognizedResults.filterIndexed { index, _ -> index in selectedResultIndexes }, type) },
                        enabled = selectedResultIndexes.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth().height(52.dp)
                    ) { Text("保存已选择的 ${selectedResultIndexes.size} 条") }
                }
            }
            error?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.error) } }
            if (state.recognizedResults.size <= 1) item {
                Button(
                    onClick = {
                        val value = amount.toDoubleOrNull()
                        when {
                            meal.isBlank() -> error = if (type == "INCOME") "请填写收入来源" else "请填写消费了什么"
                            value == null || value < 0 -> error = "请输入正确金额"
                            else -> onSave(meal, value, date, primary, secondary, type, note)
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(52.dp)
                ) { Text("保存记录") }
            }
        }
      }
    }
    if (showDatePicker) {
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    datePickerState.selectedDateMillis?.let { date = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date(it)) }
                    showDatePicker = false
                }) { Text("确定") }
            },
            dismissButton = { TextButton({ showDatePicker = false }) { Text("取消") } }
        ) { DatePicker(state = datePickerState, title = { Text("选择记账日期", Modifier.padding(24.dp, 16.dp)) }) }
    }
    previewUri?.let { uri ->
        androidx.compose.ui.window.Dialog(onDismissRequest = { previewUri = null }, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                AsyncImage(uri, "图片预览", Modifier.fillMaxSize().clickable { previewUri = null }, contentScale = ContentScale.Fit)
                IconButton({ previewUri = null }, Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(12.dp).background(Color.Black.copy(alpha=.5f), CircleShape)) {
                    Icon(Icons.Default.Close, "关闭预览", tint = Color.White)
                }
            }
        }
    }
}

private fun startOfToday(): Long = Calendar.getInstance().apply {
    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
}.timeInMillis

private fun formatTime(time: Long): String = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(time))
private fun formatDate(time: Long): String = SimpleDateFormat("MM-dd", Locale.CHINA).format(Date(time))
