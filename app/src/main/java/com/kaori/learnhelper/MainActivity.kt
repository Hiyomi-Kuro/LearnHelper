package com.kaori.learnhelper

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kaori.learnhelper.data.AppGraph
import com.kaori.learnhelper.data.AppRepository
import com.kaori.learnhelper.data.ImportExportManager
import com.kaori.learnhelper.data.Question
import com.kaori.learnhelper.data.QuizConfig
import com.kaori.learnhelper.data.QuizFilter
import com.kaori.learnhelper.data.QuizMode
import com.kaori.learnhelper.ui.LearnViewModel
import com.kaori.learnhelper.ui.QuizKeyBridge
import com.kaori.learnhelper.ui.components.EmptyState
import com.kaori.learnhelper.ui.components.LoadingState
import com.kaori.learnhelper.ui.screen.AiChatScreen
import com.kaori.learnhelper.ui.screen.AiTasksScreen
import com.kaori.learnhelper.ui.screen.BackupScreen
import com.kaori.learnhelper.ui.screen.BankDetailScreen
import com.kaori.learnhelper.ui.screen.BankManagerScreen
import com.kaori.learnhelper.ui.screen.FlashcardReviewScreen
import com.kaori.learnhelper.ui.screen.HomeScreen
import com.kaori.learnhelper.ui.screen.ImportScreen
import com.kaori.learnhelper.ui.screen.KnowledgeScreen
import com.kaori.learnhelper.ui.screen.QualityScreen
import com.kaori.learnhelper.ui.screen.QuestionEditScreen
import com.kaori.learnhelper.ui.screen.QuizResultScreen
import com.kaori.learnhelper.ui.screen.QuizScreen
import com.kaori.learnhelper.ui.screen.RecordsScreen
import com.kaori.learnhelper.ui.screen.ReviewScreen
import com.kaori.learnhelper.ui.screen.SettingsScreen
import com.kaori.learnhelper.ui.screen.StatsScreen
import com.kaori.learnhelper.ui.screen.TrashScreen
import com.kaori.learnhelper.ui.theme.LearnHelperTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var pendingAction = mutableStateOf<String?>(null)
    private var sharedText = mutableStateOf<String?>(null)
    private var sharedUri = mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIntent(intent)
        setContent {
            val vm: LearnViewModel = viewModel()
            val state by vm.uiState.collectAsStateWithLifecycle()
            val prefs = vm.repo.prefs
            var themeTick by remember { mutableIntStateOf(0) }
            val darkTheme = when (prefs.themeMode) {
                "dark" -> true
                "light" -> false
                else -> androidx.compose.foundation.isSystemInDarkTheme()
            }
            themeTick // read to trigger recomposition on theme change
            LearnHelperTheme(darkTheme = darkTheme, dynamicColor = prefs.dynamicColor) {
                LearnHelperApp(vm, state, pendingAction.value, sharedText.value, sharedUri.value,
                    onConsumeAction = { pendingAction.value = null },
                    onConsumeShare = { sharedText.value = null; sharedUri.value = null },
                    onThemeChanged = { themeTick++ }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val type = intent.type.orEmpty()
                if (type.startsWith("text/")) {
                    sharedText.value = intent.getStringExtra(Intent.EXTRA_TEXT)
                } else {
                    @Suppress("DEPRECATION")
                    val uri = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                    sharedUri.value = uri
                    if (uri == null) sharedText.value = intent.getStringExtra(Intent.EXTRA_TEXT)
                }
            }
            Intent.ACTION_VIEW -> sharedUri.value = intent.data
            "com.kaori.learnhelper.action.CONTINUE_QUIZ",
            "com.kaori.learnhelper.action.OPEN_WRONG",
            "com.kaori.learnhelper.action.OPEN_REVIEW",
            "com.kaori.learnhelper.action.START_MOCK_EXAM" -> pendingAction.value = intent.action
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (QuizKeyBridge.active) {
            val prefs = AppGraph.repository(this).prefs
            val volumeEnabled = prefs.volumeKeysNav
            when (keyCode) {
                KeyEvent.KEYCODE_VOLUME_DOWN -> if (volumeEnabled) { QuizKeyBridge.onNext?.invoke(); return true }
                KeyEvent.KEYCODE_VOLUME_UP -> if (volumeEnabled) { QuizKeyBridge.onPrev?.invoke(); return true }
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_PAGE_UP -> { QuizKeyBridge.onPrev?.invoke(); return true }
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_DPAD_DOWN -> { QuizKeyBridge.onNext?.invoke(); return true }
                KeyEvent.KEYCODE_DPAD_UP -> { QuizKeyBridge.onPrev?.invoke(); return true }
            }
        }
        return super.onKeyDown(keyCode, event)
    }
}

enum class AppTab(val label: String, val icon: ImageVector) {
    HOME("学习", Icons.Default.Home),
    BANKS("题库", Icons.Default.List),
    RECORDS("记录", Icons.Default.Edit),
    STATS("统计", Icons.Default.Star),
    SETTINGS("设置", Icons.Default.Settings)
}

sealed class Overlay {
    data class Quiz(val sessionId: String) : Overlay()
    data class BankDetail(val bankId: String) : Overlay()
    data class QuestionEdit(val bankId: String, val questionId: Long?, val returnTo: Overlay? = null) : Overlay()
    data class AiChat(val questionDbId: Long) : Overlay()
    data class Result(val summaryId: Long) : Overlay()
    data class Import(val uri: Uri? = null, val text: String? = null) : Overlay()
    data class FlashcardReview(val group: String? = null) : Overlay()
    data object AiTasks : Overlay()
    data object Backup : Overlay()
    data object Knowledge : Overlay()
    data object Review : Overlay()
    data object Quality : Overlay()
    data object Trash : Overlay()
}

@Composable
fun LearnHelperApp(
    vm: LearnViewModel,
    state: com.kaori.learnhelper.ui.AppUiState,
    pendingAction: String?,
    sharedText: String?,
    sharedUri: Uri?,
    onConsumeAction: () -> Unit,
    onConsumeShare: () -> Unit,
    onThemeChanged: () -> Unit
) {
    val context = LocalContext.current
    val repo = vm.repo
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var currentTab by remember { mutableStateOf(AppTab.HOME) }
    var overlay by remember { mutableStateOf<Overlay?>(null) }
    var selectedBankId by rememberSaveable { mutableStateOf<String?>(null) }
    val configuration = LocalConfiguration.current
    val twoPaneBanks = configuration.screenWidthDp >= 720 && repo.prefs.tabletTwoPane

    fun toast(message: String) = Toast.makeText(context, message, Toast.LENGTH_SHORT).show()

    fun startConfig(config: QuizConfig) {
        scope.launch {
            try {
                val questions = repo.selectQuestions(config)
                if (questions.isEmpty()) {
                    toast("没有符合条件的题目")
                } else {
                    val session = repo.createSession(QuizMode.label(config.mode), config, questions)
                    if (session != null) {
                        overlay = Overlay.Quiz(session.session.id)
                    }
                }
            } catch (e: Exception) {
                toast(e.message ?: "创建会话失败")
                vm.refresh()
            }
        }
    }

    fun startQuestions(questions: List<Question>, mode: String) {
        if (questions.isEmpty()) { toast("没有可刷的题目"); return }
        scope.launch {
            val config = QuizConfig(mode = mode, strategy = "sequential", filter = QuizFilter(limit = questions.size))
            val session = repo.createSession(QuizMode.label(mode), config, questions)
            if (session != null) overlay = Overlay.Quiz(session.session.id)
        }
    }

    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) toast("未授予通知权限，提醒将不会显示")
    }
    val storageLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (repo.externalSync.hasStorageAccess()) {
            repo.externalSync.start()
            vm.refresh()
        } else {
            toast("未授予共享目录访问权限")
        }
    }
    fun requestStorage() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            repo.externalSync.start()
            return
        }
        val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}"))
        runCatching { storageLauncher.launch(intent) }
            .onFailure { storageLauncher.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
    }

    fun openExternalAi(question: Question, userAnswer: String) {
        val text = buildString {
            append("请帮我分析这道题：\n\n${question.title}\n${question.question}\n\n")
            question.options.entries.sortedBy { it.key }.forEach { (k, v) -> append("$k. $v\n") }
            append("\n我的答案：$userAnswer\n正确答案：${question.answer}\n")
            if (!question.explanationText.isNullOrBlank()) append("\n原始解析：\n${question.explanationText}\n")
        }
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("LearnHelper 题目", text))
        val url = repo.prefs.externalAiUrl.trim()
        if (url.isNotBlank()) {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                .onFailure { toast("无法打开外部链接，题目已复制到剪贴板") }
            return
        }
        val pkg = repo.prefs.externalAiPackage.trim().ifBlank { "com.openai.chatgpt" }
        val intent = context.packageManager.getLaunchIntentForPackage(pkg)
        if (intent != null) {
            context.startActivity(intent)
            toast("题目信息已复制到剪贴板")
        } else {
            toast("未检测到外部 AI 应用，题目已复制到剪贴板")
        }
    }

    DisposableEffect(repo) {
        val remove = repo.externalSync.addListener { vm.refresh() }
        repo.externalSync.start()
        onDispose {
            remove()
            repo.externalSync.stop()
        }
    }

    // Handle shortcut/widget actions.
    LaunchedEffect(pendingAction, state.loading, state.unfinishedSessions) {
        if (pendingAction == null || state.loading) return@LaunchedEffect
        when (pendingAction) {
            "com.kaori.learnhelper.action.CONTINUE_QUIZ" -> {
                val unfinished = state.unfinishedSessions.firstOrNull()
                if (unfinished != null) overlay = Overlay.Quiz(unfinished.session.id)
                else startConfig(QuizConfig(mode = QuizMode.SEQUENTIAL))
            }
            "com.kaori.learnhelper.action.OPEN_WRONG" -> currentTab = AppTab.RECORDS
            "com.kaori.learnhelper.action.OPEN_REVIEW" -> overlay = Overlay.Review
            "com.kaori.learnhelper.action.START_MOCK_EXAM" -> startConfig(
                QuizConfig(
                    mode = QuizMode.MOCK_EXAM, isExam = true, durationLimitSec = 3600,
                    passingScore = 60f, strategy = "random",
                    filter = QuizFilter(limit = 50)
                )
            )
        }
        onConsumeAction()
    }
    LaunchedEffect(sharedText, sharedUri) {
        if (sharedText != null || sharedUri != null) {
            overlay = Overlay.Import(sharedUri, sharedText)
            onConsumeShare()
        }
    }

    if (state.loading) {
        LoadingState("正在加载本地题库...")
        return
    }

    Box(Modifier.fillMaxSize()) {
        NavigationSuiteScaffold(
            navigationSuiteItems = {
                AppTab.entries.forEach { tab ->
                    item(
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label) },
                        selected = currentTab == tab,
                        onClick = { currentTab = tab }
                    )
                }
            }
        ) {
            Box(Modifier.fillMaxSize()) {
                when (currentTab) {
                    AppTab.HOME -> HomeScreen(
                        vm = vm,
                        state = state,
                        onStartConfig = { startConfig(it) },
                        onResumeSession = { overlay = Overlay.Quiz(it) },
                        onOpenReview = { overlay = Overlay.Review },
                        onStartReview = { startConfig(it) }
                    )
                    AppTab.BANKS -> {
                        if (twoPaneBanks) {
                            Row(Modifier.fillMaxSize()) {
                                Box(Modifier.weight(0.45f)) {
                                    BankManagerScreen(
                                        vm = vm,
                                        state = state,
                                        onOpenBankDetail = { selectedBankId = it },
                                        onOpenImport = { overlay = Overlay.Import() },
                                        onOpenTrash = { overlay = Overlay.Trash },
                                        onOpenQuality = { overlay = Overlay.Quality },
                                        onRequestStorageAccess = { requestStorage() },
                                        onRefreshGlobal = { vm.refresh() }
                                    )
                                }
                                Box(Modifier.weight(0.55f)) {
                                    val bankId = selectedBankId ?: state.banks.firstOrNull()?.id
                                    if (bankId != null) {
                                        BankDetailScreen(
                                            repo = repo,
                                            bankId = bankId,
                                            onBack = { selectedBankId = null },
                                            onEditQuestion = { bid, qid -> overlay = Overlay.QuestionEdit(bid, qid, null) },
                                            onRefreshGlobal = { vm.refresh() }
                                        )
                                    } else {
                                        EmptyState("请选择题库")
                                    }
                                }
                            }
                        } else {
                            BankManagerScreen(
                                vm = vm,
                                state = state,
                                onOpenBankDetail = { overlay = Overlay.BankDetail(it) },
                                onOpenImport = { overlay = Overlay.Import() },
                                onOpenTrash = { overlay = Overlay.Trash },
                                onOpenQuality = { overlay = Overlay.Quality },
                                onRequestStorageAccess = { requestStorage() },
                                onRefreshGlobal = { vm.refresh() }
                            )
                        }
                    }
                    AppTab.RECORDS -> RecordsScreen(
                        repo = repo,
                        refreshKey = state.refreshKey,
                        onOpenAiChat = { overlay = Overlay.AiChat(it) },
                        onOpenResult = { overlay = Overlay.Result(it) },
                        onResumeSession = { overlay = Overlay.Quiz(it) },
                        onStartQuestions = { qs, mode -> startQuestions(qs, mode) },
                        onStartFlashcardReview = { overlay = Overlay.FlashcardReview(it) },
                        onRefreshGlobal = { vm.refresh() }
                    )
                    AppTab.STATS -> StatsScreen(vm, state) { vm.refresh() }
                    AppTab.SETTINGS -> SettingsScreen(
                        vm = vm,
                        state = state,
                        onOpenBackup = { overlay = Overlay.Backup },
                        onOpenAiTasks = { overlay = Overlay.AiTasks },
                        onOpenKnowledge = { overlay = Overlay.Knowledge },
                        onOpenImport = { overlay = Overlay.Import() },
                        onRequestNotificationPermission = {
                            if (Build.VERSION.SDK_INT >= 33) notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        },
                        onRequestStorageAccess = { requestStorage() },
                        onThemeChanged = onThemeChanged
                    )
                }
            }
        }

        // Overlays
        when (val ov = overlay) {
            null -> Unit
            is Overlay.Quiz -> Surface(Modifier.fillMaxSize()) {
                QuizScreen(
                    repo = repo,
                    sessionId = ov.sessionId,
                    onExit = { overlay = null; vm.refresh() },
                    onFinished = { result ->
                        vm.refresh()
                        overlay = Overlay.Result(result.summaryId)
                    },
                    onOpenAiChat = { q -> overlay = Overlay.AiChat(q.dbId) },
                    onOpenExternalAi = { q, ans -> openExternalAi(q, ans) },
                    onEditQuestion = { q -> q.bankId?.let { overlay = Overlay.QuestionEdit(it, q.dbId, Overlay.Quiz(ov.sessionId)) } },
                    onSessionReplaced = { newId -> overlay = Overlay.Quiz(newId) },
                    onRefreshGlobal = { vm.refresh() }
                )
            }
            is Overlay.BankDetail -> Surface(Modifier.fillMaxSize()) {
                BankDetailScreen(
                    repo = repo,
                    bankId = ov.bankId,
                    onBack = { overlay = null; vm.refresh() },
                    onEditQuestion = { bankId, qid -> overlay = Overlay.QuestionEdit(bankId, qid, Overlay.BankDetail(bankId)) },
                    onRefreshGlobal = { vm.refresh() }
                )
            }
            is Overlay.QuestionEdit -> Surface(Modifier.fillMaxSize()) {
                QuestionEditHost(
                    repo = repo,
                    bankId = ov.bankId,
                    questionId = ov.questionId,
                    onBack = { overlay = ov.returnTo ?: if (ov.questionId != null) Overlay.BankDetail(ov.bankId) else null; vm.refresh() },
                    onSaved = { overlay = ov.returnTo ?: if (ov.questionId != null) Overlay.BankDetail(ov.bankId) else null; vm.refresh() }
                )
            }
            is Overlay.AiChat -> Surface(Modifier.fillMaxSize()) {
                AiChatScreen(
                    repo = repo,
                    qwenApi = vm.qwenApi,
                    questionDbId = ov.questionDbId,
                    onBack = { overlay = null; vm.refresh() }
                )
            }
            is Overlay.Result -> Surface(Modifier.fillMaxSize()) {
                QuizResultScreen(
                    repo = repo,
                    qwenApi = vm.qwenApi,
                    summaryId = ov.summaryId,
                    onBack = { overlay = null; vm.refresh() },
                    onPracticeWrong = { qs -> startQuestions(qs, QuizMode.WRONG_REVIEW) },
                    onRefreshGlobal = { vm.refresh() }
                )
            }
            is Overlay.Import -> Surface(Modifier.fillMaxSize()) {
                ImportScreen(
                    repo = repo,
                    state = state,
                    initialUri = ov.uri,
                    initialText = ov.text,
                    onBack = { overlay = null; vm.refresh() },
                    onRefreshGlobal = { vm.refresh() }
                )
            }
            is Overlay.FlashcardReview -> Surface(Modifier.fillMaxSize()) {
                FlashcardReviewScreen(
                    repo = repo,
                    groupId = ov.group,
                    onBack = { overlay = null },
                    onRefreshGlobal = { vm.refresh() }
                )
            }
            Overlay.AiTasks -> Surface(Modifier.fillMaxSize()) {
                AiTasksScreen(repo = repo, onBack = { overlay = null; vm.refresh() }, onRefreshGlobal = { vm.refresh() })
            }
            Overlay.Backup -> Surface(Modifier.fillMaxSize()) {
                BackupScreen(repo = repo, onBack = { overlay = null }, onRefreshGlobal = { vm.refresh() })
            }
            Overlay.Knowledge -> Surface(Modifier.fillMaxSize()) {
                KnowledgeScreen(repo = repo, onBack = { overlay = null }, onOpenAiChat = { overlay = Overlay.AiChat(it) }, onRefreshGlobal = { vm.refresh() })
            }
            Overlay.Review -> Surface(Modifier.fillMaxSize()) {
                ReviewScreen(repo = repo, onBack = { overlay = null }, onRefreshGlobal = { vm.refresh() }, onOpenAiChat = { overlay = Overlay.AiChat(it) })
            }
            Overlay.Quality -> Surface(Modifier.fillMaxSize()) {
                QualityScreen(repo = repo, onBack = { overlay = null; vm.refresh() }, onEditQuestion = { bankId, qid -> overlay = Overlay.QuestionEdit(bankId, qid, Overlay.Quality) }, onRefreshGlobal = { vm.refresh() })
            }
            Overlay.Trash -> Surface(Modifier.fillMaxSize()) {
                TrashScreen(repo = repo, onBack = { overlay = null; vm.refresh() }, onRefreshGlobal = { vm.refresh() })
            }
        }
    }
}

@Composable
private fun QuestionEditHost(
    repo: AppRepository,
    bankId: String,
    questionId: Long?,
    onBack: () -> Unit,
    onSaved: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var question by remember(questionId) { mutableStateOf<Question?>(null) }
    var loaded by remember(questionId) { mutableStateOf(questionId == null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(questionId) {
        if (questionId != null) {
            runCatching { repo.getQuestion(questionId) }
                .onSuccess { question = it; loaded = true }
                .onFailure { error = it.message; loaded = true }
        }
    }
    if (!loaded) LoadingState("加载题目...")
    else if (error != null) {
        Box(Modifier.fillMaxSize().padding(32.dp)) { Text("加载失败：$error") }
    } else {
        QuestionEditScreen(
            question = question,
            onSave = { updated ->
                scope.launch {
                    try {
                        repo.saveQuestion(bankId, updated)
                        onSaved()
                    } catch (e: Exception) {
                        Toast.makeText(context, "保存失败: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            },
            onBack = onBack
        )
    }
}
