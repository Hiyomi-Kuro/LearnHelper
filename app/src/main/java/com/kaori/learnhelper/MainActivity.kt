package com.kaori.learnhelper

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.zIndex
import com.kaori.learnhelper.data.BankManager
import com.kaori.learnhelper.data.ChatStorage
import com.kaori.learnhelper.data.PreferenceManager
import com.kaori.learnhelper.data.Question
import com.kaori.learnhelper.data.QuestionBank
import com.kaori.learnhelper.data.QuizResult
import com.kaori.learnhelper.data.RelatedDataCount
import com.kaori.learnhelper.network.QwenApi
import com.kaori.learnhelper.ui.screen.AiChatScreen
import com.kaori.learnhelper.ui.screen.BankDetailScreen
import com.kaori.learnhelper.ui.screen.BankManagerScreen
import com.kaori.learnhelper.ui.screen.QuestionEditScreen
import com.kaori.learnhelper.ui.screen.QuizResultScreen
import com.kaori.learnhelper.ui.screen.QuizScreen
import com.kaori.learnhelper.ui.screen.SettingsScreen
import com.kaori.learnhelper.data.SummaryManager
import com.kaori.learnhelper.ui.screen.SummaryScreen
import com.kaori.learnhelper.ui.theme.LearnHelperTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            LearnHelperTheme {
                LearnHelperApp()
            }
        }
    }
}

enum class AppTab(
    val label: String,
    val icon: ImageVector
) {
    QUIZ("刷题", Icons.Default.Edit),
    SUMMARY("总结", Icons.Default.Star),
    SETTINGS("设置", Icons.Default.Settings)
}

@Composable
fun LearnHelperApp() {
    val context = LocalContext.current
    val prefManager = remember { PreferenceManager(context) }
    val chatStorage = remember { ChatStorage(context) }
    val bankManager = remember { BankManager(context) }
    val qwenApi = remember { QwenApi() }
    val summaryManager = remember { SummaryManager(context) }

    var activeBankId by rememberSaveable { mutableStateOf(bankManager.activeBankId) }
    var questions by remember { mutableStateOf(bankManager.loadActiveQuestions()) }
    var allQuestions by remember { mutableStateOf(bankManager.loadAllQuestions()) }
    var banks by remember { mutableStateOf(bankManager.getBanks()) }
    var externalSyncRevision by remember { mutableIntStateOf(0) }

    var currentTab by rememberSaveable { mutableStateOf(AppTab.QUIZ) }

    // Overlay screens
    var showAiChat by rememberSaveable { mutableStateOf(false) }
    var aiChatQuestionDbId by rememberSaveable { mutableStateOf(0L) }
    var showWrongReview by rememberSaveable { mutableStateOf(false) }
    var wrongReviewQuestions by remember { mutableStateOf<List<Question>>(emptyList()) }
    var showQuizResult by rememberSaveable { mutableStateOf(false) }
    var quizResult by remember { mutableStateOf<QuizResult?>(null) }
    var showBankManager by rememberSaveable { mutableStateOf(false) }
    var showStorageAccessDialog by rememberSaveable {
        mutableStateOf(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !bankManager.hasSharedStorageAccess())
    }

    // Edit / Delete state
    var showEditScreen by rememberSaveable { mutableStateOf(false) }
    var editingQuestion by remember { mutableStateOf<Question?>(null) }
    var editingBankId by rememberSaveable { mutableStateOf("") }
    var showDeleteDialog by remember { mutableStateOf<Question?>(null) }
    var deleteRelatedData by remember { mutableStateOf<RelatedDataCount?>(null) }

    // Bank detail state
    var showBankDetail by rememberSaveable { mutableStateOf(false) }
    var detailBank by remember { mutableStateOf<QuestionBank?>(null) }

    fun reloadQuestions() {
        val all = bankManager.loadAllQuestions()
        allQuestions = all
        questions = if (activeBankId == BankManager.MIXED_ID) all else bankManager.loadQuestions(activeBankId)
        banks = bankManager.getBanks()
    }

    val storageAccessLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (bankManager.hasSharedStorageAccess()) {
            showStorageAccessDialog = false
            bankManager.startExternalSync()
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            showStorageAccessDialog = true
        }
    }

    fun requestSharedStorageAccess() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            bankManager.startExternalSync()
            return
        }
        showStorageAccessDialog = false
        val appSettingsIntent = Intent(
            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
            Uri.parse("package:${context.packageName}")
        )
        runCatching { storageAccessLauncher.launch(appSettingsIntent) }
            .onFailure {
                storageAccessLauncher.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
    }

    DisposableEffect(bankManager) {
        val removeSyncListener = bankManager.addExternalSyncListener {
            val all = bankManager.loadAllQuestions()
            allQuestions = all
            questions = if (activeBankId == BankManager.MIXED_ID) all else bankManager.loadQuestions(activeBankId)
            banks = bankManager.getBanks()
            externalSyncRevision++
        }
        bankManager.startExternalSync()
        onDispose {
            removeSyncListener()
            bankManager.stopExternalSync()
        }
    }

    val openAiChat: (Question) -> Unit = { question ->
        aiChatQuestionDbId = question.dbId
        showAiChat = true
    }

    val onBankChanged: (String) -> Unit = { bankId ->
        activeBankId = bankId
        bankManager.activeBankId = bankId
        val all = if (bankId == BankManager.MIXED_ID) allQuestions else bankManager.loadAllQuestions()
        allQuestions = all
        questions = if (bankId == BankManager.MIXED_ID) all else bankManager.loadQuestions(bankId)
        banks = bankManager.getBanks()
    }

    val onEditQuestion: (Question) -> Unit = { question ->
        editingQuestion = question
        editingBankId = bankManager.findBankIdForQuestion(question.dbId) ?: activeBankId
        showEditScreen = true
    }

    val onDeleteQuestion: (Question) -> Unit = { question ->
        deleteRelatedData = bankManager.getRelatedDataCount(question.dbId)
        showDeleteDialog = question
    }

    // Edit/add from bank detail (uses specific bankId, not active)
    val onEditQuestionInBank: (String, Question) -> Unit = { bankId, question ->
        editingQuestion = question
        editingBankId = bankId
        showEditScreen = true
    }

    val onAddQuestionToBank: (String) -> Unit = { bankId ->
        editingQuestion = null
        editingBankId = bankId
        showEditScreen = true
    }

    Box(modifier = Modifier.fillMaxSize()) {
        NavigationSuiteScaffold(
            navigationSuiteItems = {
                AppTab.entries.forEach { tab ->
                    item(
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label) },
                        selected = tab == currentTab,
                        onClick = { currentTab = tab }
                    )
                }
            }
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                Box(modifier = Modifier.fillMaxSize().tabVisibility(currentTab == AppTab.QUIZ)) {
                    QuizScreen(
                        questions = questions,
                        prefManager = prefManager,
                        onOpenAiChat = openAiChat,
                        onFinish = { result ->
                            quizResult = result
                            showQuizResult = true
                        },
                        onEditQuestion = onEditQuestion,
                        onDeleteQuestion = onDeleteQuestion,
                        banks = banks,
                        activeBankId = activeBankId,
                        onSwitchBank = onBankChanged
                    )
                }

                Box(modifier = Modifier.fillMaxSize().tabVisibility(currentTab == AppTab.SUMMARY)) {
                    SummaryScreen(
                        allQuestions = allQuestions,
                        prefManager = prefManager,
                        chatStorage = chatStorage,
                        summaryManager = summaryManager,
                        qwenApi = qwenApi,
                        isActive = currentTab == AppTab.SUMMARY,
                        onOpenAiChat = openAiChat,
                        onStartReview = { wrongQuestions ->
                            wrongReviewQuestions = wrongQuestions
                            showWrongReview = true
                        },
                        onEditQuestion = onEditQuestion,
                        onDeleteQuestion = onDeleteQuestion
                    )
                }

                Box(modifier = Modifier.fillMaxSize().tabVisibility(currentTab == AppTab.SETTINGS)) {
                    SettingsScreen(
                        prefManager = prefManager,
                        totalQuestions = questions.size,
                        onOpenBankManager = { showBankManager = true }
                    )
                }
            }
        }

        // Wrong review overlay
        if (showWrongReview) {
            Surface(modifier = Modifier.fillMaxSize()) {
                QuizScreen(
                    questions = wrongReviewQuestions,
                    prefManager = prefManager,
                    isReviewMode = true,
                    onOpenAiChat = openAiChat,
                    onBack = { showWrongReview = false },
                    onFinish = { result ->
                        quizResult = result
                        showQuizResult = true
                        showWrongReview = false
                    },
                    onEditQuestion = onEditQuestion,
                    onDeleteQuestion = onDeleteQuestion
                )
            }
        }

        // Quiz result overlay
        if (showQuizResult && quizResult != null) {
            Surface(modifier = Modifier.fillMaxSize()) {
                QuizResultScreen(
                    result = quizResult!!,
                    qwenApi = qwenApi,
                    prefManager = prefManager,
                    summaryManager = summaryManager,
                    onBack = { showQuizResult = false },
                    onOpenAiChat = openAiChat
                )
            }
        }

        // Bank manager overlay
        if (showBankManager) {
            Surface(modifier = Modifier.fillMaxSize()) {
                BankManagerScreen(
                    bankManager = bankManager,
                    externalSyncRevision = externalSyncRevision,
                    onRequestStorageAccess = { requestSharedStorageAccess() },
                    onBack = {
                        showBankManager = false
                        reloadQuestions()
                    },
                    onBankChanged = onBankChanged,
                    onOpenBankDetail = { bank ->
                        detailBank = bank
                        showBankDetail = true
                    }
                )
            }
        }

        // Bank detail overlay
        if (showBankDetail && detailBank != null) {
            Surface(modifier = Modifier.fillMaxSize()) {
                BankDetailScreen(
                    bank = detailBank!!,
                    bankManager = bankManager,
                    onBack = {
                        showBankDetail = false
                        reloadQuestions()
                    },
                    onEditQuestion = { question ->
                        onEditQuestionInBank(detailBank!!.id, question)
                    },
                    onAddQuestion = onAddQuestionToBank
                )
            }
        }

        // Question edit overlay (edit existing or add new)
        if (showEditScreen) {
            Surface(modifier = Modifier.fillMaxSize()) {
                QuestionEditScreen(
                    question = editingQuestion,
                    onSave = { updated ->
                        val targetBankId = editingBankId.ifBlank { activeBankId }
                        if (editingQuestion != null) {
                            bankManager.updateQuestion(targetBankId, updated)
                        } else {
                            bankManager.addQuestion(targetBankId, updated)
                        }
                        reloadQuestions()
                        showEditScreen = false
                        editingQuestion = null
                    },
                    onBack = {
                        showEditScreen = false
                        editingQuestion = null
                    }
                )
            }
        }

        // AI chat overlay (on top of everything)
        if (showAiChat && aiChatQuestionDbId != 0L) {
            val question = allQuestions.find { it.dbId == aiChatQuestionDbId }
            if (question != null) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    AiChatScreen(
                        question = question,
                        qwenApi = qwenApi,
                        chatStorage = chatStorage,
                        prefManager = prefManager,
                        onBack = { showAiChat = false }
                    )
                }
            }
        }
    }

    if (
        showStorageAccessDialog &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
        !bankManager.hasSharedStorageAccess()
    ) {
        AlertDialog(
            onDismissRequest = { showStorageAccessDialog = false },
            title = { Text("允许共享题库目录") },
            text = {
                Text(
                    "为了让内置题库、导入题库以及其他应用放入 ${BankManager.SHARED_DIRECTORY_PATH} 的 JSON " +
                        "实时双向同步，Android 需要允许 LearnHelper 访问所有文件。应用只会把该权限用于共享题库目录。"
                )
            },
            confirmButton = {
                TextButton(onClick = { requestSharedStorageAccess() }) { Text("去授权") }
            },
            dismissButton = {
                TextButton(onClick = { showStorageAccessDialog = false }) { Text("暂不") }
            }
        )
    }

    // Delete confirmation dialog with related data info
    showDeleteDialog?.let { question ->
        val related = deleteRelatedData
        val relatedInfo = if (related != null && related.hasAny) {
            val parts = mutableListOf<String>()
            if (related.chatCount > 0) parts.add("${related.chatCount} 条对话记录")
            if (related.wrongCount > 0) parts.add("错题标记")
            if (related.explanationCount > 0) parts.add("AI 解析")
            "\n\n该题目有 ${parts.joinToString("、")}，删除后将一并清除。"
        } else ""

        AlertDialog(
            onDismissRequest = { showDeleteDialog = null; deleteRelatedData = null },
            title = { Text("删除题目") },
            text = { Text("确定删除\"${question.title}\"?\n\n${question.question.take(50)}...$relatedInfo") },
            confirmButton = {
                TextButton(onClick = {
                    bankManager.deleteQuestion(question.dbId)
                    reloadQuestions()
                    showDeleteDialog = null
                    deleteRelatedData = null
                }) {
                    Text("删除", color = androidx.compose.material3.MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = null; deleteRelatedData = null }) { Text("取消") }
            }
        )
    }
}

private fun Modifier.tabVisibility(visible: Boolean): Modifier {
    return if (visible) {
        this.zIndex(1f)
    } else {
        this.zIndex(0f).alpha(0f)
    }
}
