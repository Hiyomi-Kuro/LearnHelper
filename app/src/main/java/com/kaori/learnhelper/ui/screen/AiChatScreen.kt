package com.kaori.learnhelper.ui.screen

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kaori.learnhelper.data.AppRepository
import com.kaori.learnhelper.data.ChatMessage
import com.kaori.learnhelper.data.LlmConfig
import com.kaori.learnhelper.data.Question
import com.kaori.learnhelper.data.db.FlashcardEntity
import com.kaori.learnhelper.data.db.QuestionNoteEntity
import com.kaori.learnhelper.network.QwenApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiChatScreen(
    repo: AppRepository,
    qwenApi: QwenApi,
    questionDbId: Long,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var question by remember { mutableStateOf<Question?>(null) }
    var messages by remember { mutableStateOf<List<ChatMessage>>(emptyList()) }
    var branchId by rememberSaveable { mutableStateOf("main") }
    var branches by remember { mutableStateOf(listOf("main")) }
    var inputText by rememberSaveable { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    var streamingContent by remember { mutableStateOf("") }
    var extraConfig by remember { mutableStateOf<LlmConfig?>(null) }
    var extraStreaming by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var configs by remember { mutableStateOf(repo.prefs.getLlmConfigs()) }
    var activeConfigId by remember { mutableStateOf(repo.prefs.activeLlmConfigId) }
    var showModelMenu by remember { mutableStateOf(false) }
    var showCompareMenu by remember { mutableStateOf(false) }
    var showQuestionExpanded by remember { mutableStateOf(false) }
    var editingMessageIndex by remember { mutableStateOf<Int?>(null) }
    var editingText by remember { mutableStateOf("") }
    var showBranchDialog by remember { mutableStateOf(false) }
    var streamJob by remember { mutableStateOf<Job?>(null) }
    val scrollState = rememberScrollState()
    val isNearBottom by remember {
        derivedStateOf {
            val max = scrollState.maxValue
            max == 0 || scrollState.value >= max - 200
        }
    }

    val activeConfig = configs.find { it.id == activeConfigId }
        ?: configs.find { it.id == repo.prefs.activeLlmConfigId }
        ?: configs.firstOrNull()

    suspend fun loadBranch(branch: String) {
        val q = repo.getQuestion(questionDbId)
        question = q
        messages = repo.getChatMessages(questionDbId, branch)
        val allBranches = repo.database().chatMessageDao().getAllByQuestion(questionDbId).map { it.branchId }.distinct()
        branches = (listOf("main") + allBranches).distinct()
    }

    LaunchedEffect(questionDbId, branchId) {
        loadBranch(branchId)
    }

    fun systemMessage(): ChatMessage {
        val q = question ?: return ChatMessage("system", repo.prefs.chatSystemPrompt)
        return ChatMessage("system", buildString {
            append(repo.prefs.chatSystemPrompt).append("\n\n")
            append("题目：${q.question}\n")
            append("选项：\n")
            q.options.entries.sortedBy { it.key }.forEach { (k, v) -> append("$k. $v\n") }
            append("正确答案：${q.answer}\n")
            if (!q.explanationText.isNullOrBlank()) append("参考解析：${q.explanationText}")
        })
    }

    fun sendMessage(userTextOverride: String? = null) {
        val text = (userTextOverride ?: inputText).trim()
        if (text.isBlank() || isLoading) return
        if (activeConfig == null || activeConfig.apiKey.isBlank()) {
            errorMessage = "请先在设置中配置大模型与 API Key"
            return
        }
        val userMsg = ChatMessage("user", text, modelConfigId = activeConfig.id, modelName = activeConfig.name.ifBlank { activeConfig.apiModel })
        val newMessages = messages + userMsg
        messages = newMessages
        inputText = ""
        isLoading = true
        streamingContent = ""
        extraStreaming = ""
        errorMessage = null
        scope.launch { repo.saveChatMessages(questionDbId, newMessages, branchId) }

        streamJob = scope.launch {
            try {
                val apiMessages = listOf(systemMessage()) + newMessages
                val sb = StringBuilder()
                val extraSb = StringBuilder()
                coroutineScope {
                    val primary = async {
                        qwenApi.chatStream(
                            apiMessages, activeConfig, repo.prefs.chatPromptParams,
                            sessionId = "ses_lh_q_${questionDbId}_$branchId"
                        ).collect { delta ->
                            sb.append(delta)
                            streamingContent = sb.toString()
                        }
                    }
                    val secondary = extraConfig?.takeIf { it.apiKey.isNotBlank() && it.id != activeConfig.id }?.let { cfg ->
                        async {
                            qwenApi.chatStream(
                                apiMessages, cfg, repo.prefs.chatPromptParams,
                                sessionId = "ses_lh_q_${questionDbId}_${branchId}_cmp_${cfg.id}"
                            ).collect { delta ->
                                extraSb.append(delta)
                                extraStreaming = extraSb.toString()
                            }
                        }
                    }
                    primary.await()
                    secondary?.await()
                }
                qwenApi.lastUsage?.let { repo.prefs.addTokenUsage(activeConfig, it, "chat") }
                var finalMessages = messages + ChatMessage(
                    "assistant", sb.toString(),
                    modelConfigId = activeConfig.id,
                    modelName = activeConfig.name.ifBlank { activeConfig.apiModel }
                )
                extraConfig?.let { cfg ->
                    if (extraSb.isNotEmpty()) {
                        finalMessages = finalMessages + ChatMessage(
                            "assistant", extraSb.toString(),
                            modelConfigId = cfg.id,
                            modelName = cfg.name.ifBlank { cfg.apiModel }
                        )
                    }
                }
                messages = finalMessages
                repo.saveChatMessages(questionDbId, finalMessages, branchId)
                streamingContent = ""
                extraStreaming = ""
            } catch (e: Exception) {
                errorMessage = e.message ?: "请求失败"
                streamingContent = ""
                extraStreaming = ""
            } finally {
                isLoading = false
            }
        }
    }

    fun regenerate() {
        val lastUserIndex = messages.indexOfLast { it.role == "user" }
        if (lastUserIndex < 0 || isLoading) return
        val truncated = messages.take(lastUserIndex + 1)
        messages = truncated
        scope.launch { repo.saveChatMessages(questionDbId, truncated, branchId) }
        sendMessage(truncated.last().content)
    }

    fun stopGeneration() {
        streamJob?.cancel()
        streamJob = null
        isLoading = false
        if (streamingContent.isNotBlank()) {
            val msg = ChatMessage(
                "assistant", streamingContent,
                modelConfigId = activeConfig?.id,
                modelName = activeConfig?.name?.ifBlank { activeConfig.apiModel }
            )
            val updated = messages + msg
            messages = updated
            scope.launch { repo.saveChatMessages(questionDbId, updated, branchId) }
        }
        streamingContent = ""
        extraStreaming = ""
    }

    fun createBranchFromLast() {
        val lastIdx = messages.indexOfLast { it.role == "user" }
        if (lastIdx < 0) return
        val newBranch = "b_" + UUID.randomUUID().toString().take(8)
        val lastText = messages[lastIdx].content
        val base = messages.take(lastIdx).map { it.copy(branchId = newBranch) }
        branchId = newBranch
        messages = base
        branches = (branches + newBranch).distinct()
        scope.launch {
            repo.saveChatMessages(questionDbId, base, newBranch)
            streamingContent = ""
            sendMessage(lastText)
        }
    }

    BackHandler { onBack() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("AI 答疑", maxLines = 1)
                        Text(
                            "模型：${activeConfig?.name?.ifBlank { activeConfig.apiModel } ?: "未配置"} · 分支：$branchId" +
                                (extraConfig?.let { " · 对照：${it.name.ifBlank { it.apiModel }}" } ?: ""),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "返回") }
                },
                actions = {
                    TextButton(onClick = { showBranchDialog = true }) { Text("分支") }
                    TextButton(onClick = { showModelMenu = true }) {
                        Text("模型")
                        DropdownMenu(expanded = showModelMenu, onDismissRequest = { showModelMenu = false }) {
                            configs.forEach { cfg ->
                                DropdownMenuItem(
                                    text = { Text(cfg.name.ifBlank { cfg.apiModel } + if (cfg.id == activeConfig?.id) " ✓" else "") },
                                    onClick = {
                                        showModelMenu = false
                                        activeConfigId = cfg.id
                                        repo.prefs.activeLlmConfigId = cfg.id
                                    }
                                )
                            }
                        }
                    }
                    TextButton(onClick = { showCompareMenu = true }) { Text("对照") }
                    DropdownMenu(expanded = showCompareMenu, onDismissRequest = { showCompareMenu = false }) {
                        DropdownMenuItem(text = { Text("关闭对照") }, onClick = { showCompareMenu = false; extraConfig = null })
                        configs.forEach { cfg ->
                            DropdownMenuItem(
                                text = { Text("对照：${cfg.name.ifBlank { cfg.apiModel }}") },
                                onClick = { showCompareMenu = false; extraConfig = cfg }
                            )
                        }
                    }
                }
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp, modifier = Modifier.imePadding()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = inputText,
                        onValueChange = { inputText = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("输入你的问题...") },
                        maxLines = 4,
                        shape = MaterialTheme.shapes.large
                    )
                    Spacer(Modifier.width(8.dp))
                    if (isLoading) {
                        IconButton(onClick = { stopGeneration() }) {
                            Icon(Icons.Default.Close, "停止生成", tint = MaterialTheme.colorScheme.error)
                        }
                    } else {
                        IconButton(onClick = { sendMessage() }, enabled = inputText.isNotBlank()) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "发送")
                        }
                    }
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(scrollState).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            question?.let { q ->
                Card(
                    onClick = { showQuestionExpanded = !showQuestionExpanded },
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(q.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            q.question,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = if (showQuestionExpanded) Int.MAX_VALUE else 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (showQuestionExpanded) {
                            Spacer(Modifier.height(6.dp))
                            q.options.entries.sortedBy { it.key }.forEach { (k, v) ->
                                val correct = k in q.correctAnswerSet
                                Text("$k. $v", color = if (correct) Color(0xFF2E7D32) else MaterialTheme.colorScheme.onSecondaryContainer, fontWeight = if (correct) FontWeight.Bold else FontWeight.Normal)
                            }
                            Spacer(Modifier.height(4.dp))
                            Text("答案：${q.answer}", fontWeight = FontWeight.Bold, color = Color(0xFF2E7D32))
                            if (!q.explanationText.isNullOrBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text("解析：${q.explanationText}", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
            if (!isLoading && messages.isEmpty()) {
                Text("快捷提问", style = MaterialTheme.typography.labelMedium)
                val quickActions = listOf(
                    "这道题为什么选${question?.answer.orEmpty()}?",
                    "请通俗易懂地分析这道题",
                    "请逐项分析每个选项",
                    "请用苏格拉底式提问引导我思考",
                    "请生成记忆口诀",
                    "请分析我可能的错因",
                    "请生成相关相似题并举一反三",
                    "请把这道题生成复习闪卡"
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    quickActions.forEach { action ->
                        AssistChip(onClick = { sendMessage(action) }, label = { Text(action) })
                    }
                }
            }
            messages.forEachIndexed { index, message ->
                ChatBubble(
                    message = message,
                    isStreaming = false,
                    onCopy = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("AI 回答", message.content))
                        Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
                    },
                    onShare = { shareText(context, message.content) },
                    onSetExplanation = if (message.role == "assistant" && question != null) {
                        { scope.launch { repo.saveCustomExplanation(questionDbId, message.content); Toast.makeText(context, "已保存为独立 AI 解析", Toast.LENGTH_SHORT).show() } }
                    } else null,
                    onSaveNote = if (message.role == "assistant" && question != null) {
                        {
                            scope.launch {
                                repo.saveNote(QuestionNoteEntity(questionId = questionDbId, title = "AI 答疑笔记", content = message.content))
                                Toast.makeText(context, "已保存为个人笔记", Toast.LENGTH_SHORT).show()
                            }
                        }
                    } else null,
                    onSaveFlashcard = if (message.role == "assistant" && question != null) {
                        {
                            scope.launch {
                                val q = question!!
                                repo.saveFlashcard(FlashcardEntity(
                                    id = UUID.randomUUID().toString(),
                                    groupId = "AI 答疑",
                                    questionId = q.dbId,
                                    questionUuid = q.uuid,
                                    front = q.question.take(300),
                                    back = message.content
                                ))
                                Toast.makeText(context, "已生成闪卡", Toast.LENGTH_SHORT).show()
                            }
                        }
                    } else null,
                    onEdit = if (message.role == "user") {
                        { editingMessageIndex = index; editingText = message.content }
                    } else null
                )
            }
            if (isLoading && extraConfig != null) {
                Text("多模型对照：${extraConfig?.name?.ifBlank { extraConfig?.apiModel }}", style = MaterialTheme.typography.labelSmall)
                if (extraStreaming.isNotEmpty()) {
                    ChatBubble(ChatMessage("assistant", extraStreaming, modelName = extraConfig?.name), isStreaming = true)
                }
            }
            if (streamingContent.isNotEmpty()) {
                ChatBubble(ChatMessage("assistant", streamingContent), isStreaming = true)
            }
            if (isLoading && streamingContent.isEmpty() && extraStreaming.isEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("AI 正在思考...", style = MaterialTheme.typography.bodySmall)
                }
            }
            if (messages.isNotEmpty() && !isLoading) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { regenerate() }) { Text("重新生成") }
                    OutlinedButton(onClick = { createBranchFromLast() }) { Text("由此创建分支") }
                }
            }
            if (errorMessage != null) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text(errorMessage ?: "", color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodySmall)
                        Row {
                            TextButton(onClick = {
                                val last = messages.lastOrNull { it.role == "user" }
                                if (last != null) sendMessage(last.content) else errorMessage = null
                            }) { Text("重试") }
                            TextButton(onClick = { errorMessage = null }) { Text("关闭") }
                        }
                    }
                }
            }
        }
    }

    LaunchedEffect(messages.size) { scrollState.scrollTo(scrollState.maxValue) }
    LaunchedEffect(streamingContent) { if (isLoading && isNearBottom) scrollState.scrollTo(scrollState.maxValue) }
    LaunchedEffect(extraStreaming) { if (isLoading && isNearBottom) scrollState.scrollTo(scrollState.maxValue) }

    editingMessageIndex?.let { index ->
        AlertDialog(
            onDismissRequest = { editingMessageIndex = null },
            title = { Text("编辑提问并创建分支") },
            text = {
                OutlinedTextField(value = editingText, onValueChange = { editingText = it }, modifier = Modifier.fillMaxWidth(), minLines = 3)
            },
            confirmButton = {
                TextButton(onClick = {
                    val idx = editingMessageIndex ?: return@TextButton
                    val newBranch = "b_" + UUID.randomUUID().toString().take(8)
                    val edited = messages.take(idx).map { it.copy(branchId = newBranch) } +
                        ChatMessage("user", editingText.trim(), branchId = newBranch, modelConfigId = activeConfig?.id)
                    messages = edited
                    branchId = newBranch
                    editingMessageIndex = null
                    scope.launch {
                        repo.saveChatMessages(questionDbId, edited, newBranch)
                        loadBranch(newBranch)
                    }
                }) { Text("保存并继续") }
            },
            dismissButton = { TextButton(onClick = { editingMessageIndex = null }) { Text("取消") } }
        )
    }
    if (showBranchDialog) {
        AlertDialog(
            onDismissRequest = { showBranchDialog = false },
            title = { Text("对话分支") },
            text = {
                Column {
                    branches.forEach { b ->
                        TextButton(onClick = { showBranchDialog = false; branchId = b }, modifier = Modifier.fillMaxWidth()) {
                            Text(b + if (b == branchId) "（当前）" else "")
                        }
                    }
                    TextButton(onClick = {
                        val newBranch = "b_" + UUID.randomUUID().toString().take(8)
                        branches = branches + newBranch
                        branchId = newBranch
                        messages = emptyList()
                        showBranchDialog = false
                    }) { Text("+ 新建空分支") }
                }
            },
            confirmButton = { TextButton(onClick = { showBranchDialog = false }) { Text("关闭") } }
        )
    }
}

@Composable
private fun ChatBubble(
    message: ChatMessage,
    isStreaming: Boolean,
    onCopy: (() -> Unit)? = null,
    onShare: (() -> Unit)? = null,
    onSetExplanation: (() -> Unit)? = null,
    onSaveNote: (() -> Unit)? = null,
    onSaveFlashcard: (() -> Unit)? = null,
    onEdit: (() -> Unit)? = null
) {
    val isUser = message.role == "user"
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        Text(
            if (isUser) "你" else "AI" + (message.modelName?.let { " · $it" } ?: ""),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
        )
        Card(
            colors = CardDefaults.cardColors(
                containerColor = if (isUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
            ),
            modifier = Modifier.widthIn(max = 340.dp)
        ) {
            Column(Modifier.padding(12.dp)) {
                if (isUser) {
                    Text(message.content, style = MaterialTheme.typography.bodyMedium)
                    if (onEdit != null) TextButton(onClick = onEdit) { Text("编辑") }
                } else if (isStreaming) {
                    StreamingMarkdownText(text = message.content, style = MaterialTheme.typography.bodyMedium)
                } else {
                    MarkdownText(text = message.content, style = MaterialTheme.typography.bodyMedium)
                    if (onCopy != null || onShare != null || onSetExplanation != null || onSaveNote != null || onSaveFlashcard != null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            if (onCopy != null) TextButton(onClick = onCopy, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) { Text("复制", style = MaterialTheme.typography.labelSmall) }
                            if (onShare != null) TextButton(onClick = onShare, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) { Text("分享", style = MaterialTheme.typography.labelSmall) }
                            if (onSetExplanation != null) TextButton(onClick = onSetExplanation, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) { Text("设为解析", style = MaterialTheme.typography.labelSmall) }
                            if (onSaveNote != null) TextButton(onClick = onSaveNote, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) { Text("存笔记", style = MaterialTheme.typography.labelSmall) }
                            if (onSaveFlashcard != null) TextButton(onClick = onSaveFlashcard, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) { Text("存闪卡", style = MaterialTheme.typography.labelSmall) }
                        }
                    }
                }
            }
        }
    }
}

private fun shareText(context: Context, text: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    context.startActivity(Intent.createChooser(intent, "分享 AI 回答"))
}
