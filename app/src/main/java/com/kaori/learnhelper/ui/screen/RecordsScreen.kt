package com.kaori.learnhelper.ui.screen

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kaori.learnhelper.data.AppRepository
import com.kaori.learnhelper.data.ImportExportManager
import com.kaori.learnhelper.data.Question
import com.kaori.learnhelper.data.QuizMode
import com.kaori.learnhelper.data.QuizSummaryItem
import com.kaori.learnhelper.data.SessionWithProgress
import com.kaori.learnhelper.data.db.FlashcardEntity
import com.kaori.learnhelper.data.db.QuestionNoteEntity
import com.kaori.learnhelper.ui.components.AppTopBar
import com.kaori.learnhelper.ui.components.EmptyState
import com.kaori.learnhelper.ui.components.SearchField
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val RECORD_TABS = listOf("错题", "收藏", "笔记", "闪卡", "答题历史", "刷题/考试", "AI 对话")

@Composable
fun RecordsScreen(
    repo: AppRepository,
    refreshKey: Int,
    onOpenAiChat: (Long) -> Unit,
    onOpenResult: (Long) -> Unit,
    onResumeSession: (String) -> Unit,
    onStartQuestions: (List<Question>, String) -> Unit,
    onStartFlashcardReview: (String?) -> Unit,
    onRefreshGlobal: () -> Unit
) {
    var tab by remember { mutableStateOf(0) }
    Scaffold(topBar = { AppTopBar("记录") }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                RECORD_TABS.forEachIndexed { index, title ->
                    FilterChip(selected = tab == index, onClick = { tab = index }, label = { Text(title) })
                }
            }
            when (tab) {
                0 -> WrongBookPanel(
                    repo = repo,
                    refreshKey = refreshKey,
                    onOpenAiChat = onOpenAiChat,
                    onStartReview = { onStartQuestions(it, QuizMode.WRONG_REVIEW) },
                    onDataChanged = onRefreshGlobal
                )
                1 -> BookmarksPanel(repo, refreshKey, onOpenAiChat, onStartQuestions, onRefreshGlobal)
                2 -> NotesPanel(repo, refreshKey, onOpenAiChat, onRefreshGlobal)
                3 -> FlashcardsPanel(repo, refreshKey, onStartFlashcardReview, onRefreshGlobal)
                4 -> AttemptHistoryPanel(repo, refreshKey, onOpenAiChat)
                5 -> SessionsAndSummariesPanel(repo, refreshKey, onResumeSession, onOpenResult, onRefreshGlobal)
                6 -> AiChatHistoryPanel(repo, refreshKey, onOpenAiChat, onRefreshGlobal)
            }
        }
    }
}

@Composable
private fun BookmarksPanel(
    repo: AppRepository,
    refreshKey: Int,
    onOpenAiChat: (Long) -> Unit,
    onStartQuestions: (List<Question>, String) -> Unit,
    onRefreshGlobal: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var groups by remember { mutableStateOf(listOf("默认分组")) }
    var group by remember { mutableStateOf<String?>(null) }
    var questions by remember { mutableStateOf<List<Question>>(emptyList()) }
    var search by remember { mutableStateOf("") }
    var moveTarget by remember { mutableStateOf<Question?>(null) }
    var newGroup by remember { mutableStateOf("") }
    val context = LocalContext.current
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            runCatching {
                val bytes = repo.importExportManager.exportBytes(questions, ImportExportManager.Format.JSON)
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("无法写入")
            }.onSuccess { Toast.makeText(context, "收藏题已导出", Toast.LENGTH_SHORT).show() }
        }
    }
    LaunchedEffect(refreshKey, group) {
        groups = repo.getBookmarkGroups()
        questions = repo.getBookmarkedQuestions(group)
    }
    val filtered = questions.filter { search.isBlank() || it.question.contains(search, true) || it.displayTag.contains(search, true) }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SearchField(search, { search = it }, "搜索收藏题目")
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = group == null, onClick = { group = null }, label = { Text("全部") })
                groups.forEach { g ->
                    FilterChip(selected = group == g, onClick = { group = g }, label = { Text(g) })
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(
                    onClick = { onStartQuestions(filtered, QuizMode.BOOKMARK) },
                    enabled = filtered.isNotEmpty(),
                    modifier = Modifier.weight(1f)
                ) { Text("刷收藏题 (${filtered.size})") }
                OutlinedButton(onClick = { exportLauncher.launch("收藏题.json") }, enabled = filtered.isNotEmpty()) { Text("导出") }
            }
        }
        if (filtered.isEmpty()) EmptyState("暂无收藏", "刷题或题库详情中可收藏题目")
        else LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(filtered, key = { it.dbId }) { q ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text(q.title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Text(q.question, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("答案：${q.answer}", style = MaterialTheme.typography.bodySmall)
                        Row {
                            TextButton(onClick = { onOpenAiChat(q.dbId) }) { Text("问 AI") }
                            TextButton(onClick = { moveTarget = q; newGroup = "" }) { Text("移动分组") }
                            TextButton(onClick = {
                                scope.launch { repo.toggleBookmark(q.dbId); questions = repo.getBookmarkedQuestions(group); onRefreshGlobal() }
                            }) { Text("取消收藏", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }
        }
    }
    moveTarget?.let { q ->
        AlertDialog(
            onDismissRequest = { moveTarget = null },
            title = { Text("移动到分组") },
            text = {
                Column {
                    groups.forEach { g ->
                        TextButton(onClick = {
                            scope.launch {
                                repo.setBookmarkGroup(q.dbId, g)
                                moveTarget = null
                                questions = repo.getBookmarkedQuestions(group)
                                groups = repo.getBookmarkGroups()
                            }
                        }, modifier = Modifier.fillMaxWidth()) { Text(g) }
                    }
                    OutlinedTextField(value = newGroup, onValueChange = { newGroup = it }, label = { Text("新分组名称") }, singleLine = true)
                    TextButton(onClick = {
                        val name = newGroup.trim()
                        if (name.isNotBlank()) {
                            scope.launch {
                                repo.setBookmarkGroup(q.dbId, name)
                                moveTarget = null
                                groups = repo.getBookmarkGroups()
                                questions = repo.getBookmarkedQuestions(group)
                            }
                        }
                    }) { Text("移动到新分组") }
                }
            },
            confirmButton = { TextButton(onClick = { moveTarget = null }) { Text("关闭") } }
        )
    }
}

@Composable
private fun NotesPanel(
    repo: AppRepository,
    refreshKey: Int,
    onOpenAiChat: (Long) -> Unit,
    onRefreshGlobal: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var notes by remember { mutableStateOf<List<QuestionNoteEntity>>(emptyList()) }
    var search by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<QuestionNoteEntity?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var title by remember { mutableStateOf("") }
    var content by remember { mutableStateOf("") }
    var questionIdText by remember { mutableStateOf("") }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
        if (uri != null) scope.launch {
            runCatching {
                val md = buildString {
                    append("# 个人笔记导出\n\n")
                    notes.forEach { n ->
                        append("## ${n.title.ifBlank { "未命名笔记" }}\n\n${n.content}\n\n")
                    }
                }
                context.contentResolver.openOutputStream(uri)?.use { it.write(md.toByteArray()) } ?: error("无法写入")
            }.onSuccess { Toast.makeText(context, "笔记已导出", Toast.LENGTH_SHORT).show() }
        }
    }
    LaunchedEffect(refreshKey, search) {
        notes = if (search.isBlank()) repo.getNotes() else repo.getNotes(query = search)
    }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SearchField(search, { search = it }, "搜索笔记标题和内容")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(onClick = {
                    editing = null; title = ""; content = ""; questionIdText = ""; showEditor = true
                }, modifier = Modifier.weight(1f)) { Text("新建笔记") }
                OutlinedButton(onClick = { exportLauncher.launch("个人笔记.md") }, enabled = notes.isNotEmpty()) { Text("导出 Markdown") }
            }
        }
        if (notes.isEmpty()) EmptyState("暂无笔记", "支持 Markdown，可关联题目和知识点")
        else LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(notes, key = { it.id }) { note ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text(note.title.ifBlank { "未命名笔记" }, fontWeight = FontWeight.Bold)
                        Text(note.content, maxLines = 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                        Text(formatRecordTime(note.updatedAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row {
                            if (note.questionId != null) TextButton(onClick = { onOpenAiChat(note.questionId) }) { Text("问 AI") }
                            TextButton(onClick = {
                                editing = note; title = note.title; content = note.content
                                questionIdText = note.questionId?.toString().orEmpty(); showEditor = true
                            }) { Text("编辑") }
                            TextButton(onClick = {
                                scope.launch { repo.deleteNote(note.id); notes = repo.getNotes(query = search); onRefreshGlobal() }
                            }) { Text("删除", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }
        }
    }
    if (showEditor) {
        AlertDialog(
            onDismissRequest = { showEditor = false },
            title = { Text(if (editing == null) "新建笔记" else "编辑笔记") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("标题") }, singleLine = true)
                    OutlinedTextField(value = questionIdText, onValueChange = { questionIdText = it.filter(Char::isDigit) }, label = { Text("关联题目 ID（可选）") }, singleLine = true)
                    OutlinedTextField(value = content, onValueChange = { content = it }, label = { Text("内容（Markdown）") }, minLines = 6, maxLines = 12)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (content.isBlank()) return@TextButton
                    scope.launch {
                        val base = editing
                        repo.saveNote(
                            QuestionNoteEntity(
                                id = base?.id ?: 0L,
                                questionId = questionIdText.toLongOrNull(),
                                title = title.trim(),
                                content = content,
                                createdAt = base?.createdAt ?: System.currentTimeMillis()
                            )
                        )
                        showEditor = false
                        notes = repo.getNotes(query = search)
                        onRefreshGlobal()
                    }
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { showEditor = false }) { Text("取消") } }
        )
    }
}

@Composable
private fun FlashcardsPanel(
    repo: AppRepository,
    refreshKey: Int,
    onStartFlashcardReview: (String?) -> Unit,
    onRefreshGlobal: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var cards by remember { mutableStateOf<List<FlashcardEntity>>(emptyList()) }
    var search by remember { mutableStateOf("") }
    var showEditor by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<FlashcardEntity?>(null) }
    var front by remember { mutableStateOf("") }
    var back by remember { mutableStateOf("") }
    var group by remember { mutableStateOf("默认分组") }
    val dueCount = cards.count { it.dueAt <= System.currentTimeMillis() }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) scope.launch {
            runCatching {
                val qs = cards.mapIndexed { i, c ->
                    Question(tag = c.groupId, number = i + 1, question = c.front, options = mapOf("A" to c.back), answer = "A", type = "short")
                }
                val bytes = repo.importExportManager.exportBytes(qs, ImportExportManager.Format.APKG)
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("无法写入")
            }.onSuccess { Toast.makeText(context, "Anki APKG 已导出", Toast.LENGTH_SHORT).show() }
                .onFailure { Toast.makeText(context, "导出失败: ${it.message}", Toast.LENGTH_LONG).show() }
        }
    }
    val importApkgLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            runCatching {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("无法读取")
                val preview = repo.importExportManager.preview("import.apkg", bytes, ImportExportManager.Format.APKG)
                val imported = preview.questions.map { q ->
                    FlashcardEntity(
                        id = java.util.UUID.randomUUID().toString(),
                        groupId = "Anki 导入",
                        front = q.question,
                        back = q.answer,
                        dueAt = System.currentTimeMillis()
                    )
                }
                if (imported.isEmpty()) error("APKG 中没有可导入的卡片")
                repo.saveFlashcards(imported)
                cards = repo.getFlashcards()
                Toast.makeText(context, "已导入 ${imported.size} 张闪卡", Toast.LENGTH_SHORT).show()
                onRefreshGlobal()
            }.onFailure { Toast.makeText(context, "导入失败: ${it.message}", Toast.LENGTH_LONG).show() }
        }
    }
    LaunchedEffect(refreshKey, search) {
        cards = if (search.isBlank()) repo.getFlashcards() else repo.database().flashcardDao().search(search)
    }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SearchField(search, { search = it }, "搜索闪卡")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(onClick = { onStartFlashcardReview(null) }, enabled = cards.isNotEmpty(), modifier = Modifier.weight(1f)) {
                    Text("复习闪卡（到期 $dueCount）")
                }
                OutlinedButton(onClick = { editing = null; front = ""; back = ""; group = "默认分组"; showEditor = true }) { Text("新建") }
                OutlinedButton(onClick = { importApkgLauncher.launch(arrayOf("*/*")) }) { Text("导入 APKG") }
                OutlinedButton(onClick = { exportLauncher.launch("LearnHelper闪卡.apkg") }, enabled = cards.isNotEmpty()) { Text("导出 APKG") }
            }
        }
        if (cards.isEmpty()) EmptyState("暂无闪卡", "可手动创建，或从题目/AI 答疑生成")
        else LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(cards, key = { it.id }) { card ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text(card.front, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(card.back, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                        Text(
                            "${card.groupId} · 复习 ${card.reps} 次 · 到期 ${formatRecordTime(card.dueAt)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row {
                            TextButton(onClick = { editing = card; front = card.front; back = card.back; group = card.groupId; showEditor = true }) { Text("编辑") }
                            TextButton(onClick = {
                                scope.launch { repo.deleteFlashcard(card.id); cards = repo.getFlashcards(); onRefreshGlobal() }
                            }) { Text("删除", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }
        }
    }
    if (showEditor) {
        AlertDialog(
            onDismissRequest = { showEditor = false },
            title = { Text(if (editing == null) "新建闪卡" else "编辑闪卡") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = group, onValueChange = { group = it }, label = { Text("分组") }, singleLine = true)
                    OutlinedTextField(value = front, onValueChange = { front = it }, label = { Text("正面（Markdown）") }, minLines = 3)
                    OutlinedTextField(value = back, onValueChange = { back = it }, label = { Text("背面（Markdown）") }, minLines = 3)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (front.isBlank() || back.isBlank()) return@TextButton
                    scope.launch {
                        val base = editing
                        repo.saveFlashcard(
                            FlashcardEntity(
                                id = base?.id ?: java.util.UUID.randomUUID().toString(),
                                groupId = group.trim().ifBlank { "默认分组" },
                                questionId = base?.questionId,
                                questionUuid = base?.questionUuid,
                                front = front,
                                back = back,
                                dueAt = base?.dueAt ?: System.currentTimeMillis(),
                                stability = base?.stability ?: 0f,
                                difficulty = base?.difficulty ?: 0f,
                                elapsedDays = base?.elapsedDays ?: 0f,
                                scheduledDays = base?.scheduledDays ?: 0f,
                                reps = base?.reps ?: 0,
                                lapses = base?.lapses ?: 0,
                                state = base?.state ?: 0,
                                lastReviewAt = base?.lastReviewAt,
                                lastRating = base?.lastRating,
                                createdAt = base?.createdAt ?: System.currentTimeMillis()
                            )
                        )
                        showEditor = false
                        cards = repo.getFlashcards()
                        onRefreshGlobal()
                    }
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { showEditor = false }) { Text("取消") } }
        )
    }
}

@Composable
private fun AttemptHistoryPanel(
    repo: AppRepository,
    refreshKey: Int,
    onOpenAiChat: (Long) -> Unit
) {
    var history by remember { mutableStateOf<List<com.kaori.learnhelper.data.QuestionHistoryItem>>(emptyList()) }
    LaunchedEffect(refreshKey) {
        history = repo.getGlobalAttemptHistory(limit = 500)
    }
    if (history.isEmpty()) EmptyState("暂无答题记录", "作答后会在这里显示完整历史")
    else LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(history, key = { it.attempt.id }) { item ->
            val q = item.question
            val a = item.attempt
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (a.correct) "正确" else "错误",
                            color = if (a.correct) Color(0xFF2E7D32) else Color(0xFFC62828),
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.labelMedium
                        )
                        Spacer(Modifier.weight(1f))
                        Text(formatRecordTime(a.createdAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(q?.question ?: "题目 #${a.questionId}", maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("你的答案：${a.userAnswer.ifBlank { "未作答" }} · 正确答案：${q?.answer.orEmpty()} · 用时 ${a.elapsedMs / 1000} 秒", style = MaterialTheme.typography.bodySmall)
                    if (q != null) TextButton(onClick = { onOpenAiChat(q.dbId) }) { Text("问 AI") }
                }
            }
        }
    }
}

@Composable
private fun SessionsAndSummariesPanel(
    repo: AppRepository,
    refreshKey: Int,
    onResumeSession: (String) -> Unit,
    onOpenResult: (Long) -> Unit,
    onRefreshGlobal: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var sessions by remember { mutableStateOf<List<SessionWithProgress>>(emptyList()) }
    var history by remember { mutableStateOf<List<com.kaori.learnhelper.data.db.QuizSessionEntity>>(emptyList()) }
    var summaries by remember { mutableStateOf<List<QuizSummaryItem>>(emptyList()) }
    var modeFilter by remember { mutableStateOf("all") }
    LaunchedEffect(refreshKey) {
        sessions = repo.getUnfinishedSessions()
        history = repo.getSessionHistory().filter { it.status == "finished" || it.status == "paused" }
        summaries = repo.getSummaries()
    }
    LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (sessions.isNotEmpty()) {
            item { Text("未完成会话", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary) }
            items(sessions, key = { "s_${it.session.id}" }) { s ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text(s.session.name, fontWeight = FontWeight.Bold)
                        Text("${QuizMode.label(s.session.mode)} · ${s.answered}/${s.total} · 正确 ${s.correct}", style = MaterialTheme.typography.bodySmall)
                        Row {
                            Button(onClick = { onResumeSession(s.session.id) }) { Text("继续") }
                            TextButton(onClick = {
                                scope.launch { repo.deleteSession(s.session.id); sessions = repo.getUnfinishedSessions(); onRefreshGlobal() }
                            }) { Text("删除", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }
        }
        item {
            Text("刷题记录与考试历史", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = modeFilter == "all", onClick = { modeFilter = "all" }, label = { Text("全部") })
                FilterChip(selected = modeFilter == "exam", onClick = { modeFilter = "exam" }, label = { Text("考试") })
                FilterChip(selected = modeFilter == "practice", onClick = { modeFilter = "practice" }, label = { Text("刷题") })
            }
        }
        val filteredSummaries = summaries.filter { s ->
            when (modeFilter) {
                "exam" -> s.examMode
                "practice" -> !s.examMode
                else -> true
            }
        }
        if (filteredSummaries.isEmpty()) item { Text("暂无记录", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(filteredSummaries, key = { "sum_${it.id}" }) { s ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text(formatRecordTime(s.timestamp), fontWeight = FontWeight.Bold)
                    Text("共 ${s.totalCount} 题 · 对 ${s.correctCount} · 错 ${s.wrongCount} · 正确率 ${"%.0f".format(s.accuracy * 100)}%", style = MaterialTheme.typography.bodySmall)
                    Row {
                        TextButton(onClick = { onOpenResult(s.id) }) { Text("查看详情") }
                        TextButton(onClick = {
                            scope.launch { repo.deleteSummary(s.id); summaries = repo.getSummaries(); onRefreshGlobal() }
                        }) { Text("删除", color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        }
        if (history.isNotEmpty()) {
            item { Text("历史会话", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary) }
            items(history, key = { "h_${it.id}" }) { sess ->
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(sess.name, fontWeight = FontWeight.Bold)
                            Text(
                                "${QuizMode.label(sess.mode)} · ${if (sess.isExam) "考试" else "刷题"} · ${formatRecordTime(sess.updatedAt)} · " +
                                    (sess.score?.let { "得分 %.1f/%.1f".format(it, sess.maxScore ?: 0f) } ?: "状态 ${sess.status}"),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        TextButton(onClick = {
                            scope.launch { repo.deleteSession(sess.id); history = repo.getSessionHistory(); onRefreshGlobal() }
                        }) { Text("删除", color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        }
    }
}

@Composable
private fun AiChatHistoryPanel(
    repo: AppRepository,
    refreshKey: Int,
    onOpenAiChat: (Long) -> Unit,
    onRefreshGlobal: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var questionIds by remember { mutableStateOf<List<Long>>(emptyList()) }
    var questionMap by remember { mutableStateOf<Map<Long, Question>>(emptyMap()) }
    var lastMessages by remember { mutableStateOf<Map<Long, String>>(emptyMap()) }
    var counts by remember { mutableStateOf<Map<Long, Int>>(emptyMap()) }
    LaunchedEffect(refreshKey) {
        questionIds = repo.getChatQuestionIds()
        val qs = repo.loadQuestionsByIds(questionIds)
        questionMap = qs.associateBy { it.dbId }
        lastMessages = questionIds.associateWith { repo.getChatLastMessage(it)?.content?.take(80).orEmpty() }
        counts = questionIds.associateWith { repo.getChatMessageCount(it) }
    }
    if (questionIds.isEmpty()) EmptyState("暂无 AI 对话", "在刷题或错题本中点击问 AI 开始对话")
    else LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(questionIds, key = { it }) { qid ->
            val q = questionMap[qid]
            Card(onClick = { onOpenAiChat(qid) }, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(q?.title ?: "题目 #$qid", fontWeight = FontWeight.Bold)
                        Text(q?.question ?: "", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                        Text("${counts[qid] ?: 0} 条消息 · ${lastMessages[qid].orEmpty()}", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = {
                        scope.launch { repo.deleteChatMessages(qid); questionIds = repo.getChatQuestionIds(); onRefreshGlobal() }
                    }) { Text("删除", color = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }
}

private fun formatRecordTime(timestamp: Long): String =
    if (timestamp <= 0L) "—" else SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(timestamp))
