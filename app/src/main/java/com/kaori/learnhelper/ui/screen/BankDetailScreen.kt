package com.kaori.learnhelper.ui.screen

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.kaori.learnhelper.data.ConflictItem
import com.kaori.learnhelper.data.Question
import com.kaori.learnhelper.data.QuestionBank
import com.kaori.learnhelper.data.QuestionHistoryItem
import com.kaori.learnhelper.data.QuestionType
import com.kaori.learnhelper.ui.components.AppTopBar
import com.kaori.learnhelper.ui.components.EmptyState
import com.kaori.learnhelper.ui.components.SearchField
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun BankDetailScreen(
    repo: AppRepository,
    bankId: String,
    onBack: () -> Unit,
    onEditQuestion: (String, Long?) -> Unit,
    onRefreshGlobal: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var bank by remember { mutableStateOf<QuestionBank?>(null) }
    var search by remember { mutableStateOf("") }
    var debouncedSearch by remember { mutableStateOf("") }
    var questions by remember { mutableStateOf<List<Question>>(emptyList()) }
    var totalCount by remember { mutableIntStateOf(0) }
    var page by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var selectionMode by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var expandedId by remember { mutableStateOf<Long?>(null) }
    var showArchived by remember { mutableStateOf(false) }
    var conflicts by remember { mutableStateOf<List<ConflictItem>>(emptyList()) }
    var conflictDetail by remember { mutableStateOf<ConflictItem?>(null) }
    var deleteConfirm by remember { mutableStateOf<Question?>(null) }
    var historyQuestion by remember { mutableStateOf<Question?>(null) }
    var history by remember { mutableStateOf<List<QuestionHistoryItem>>(emptyList()) }
    var batchDialog by remember { mutableStateOf<String?>(null) }
    var batchInput by remember { mutableStateOf("") }
    var otherBanks by remember { mutableStateOf<List<QuestionBank>>(emptyList()) }
    var targetBankForBatch by remember { mutableStateOf<String?>(null) }
    val pageSize = 100

    suspend fun reload() {
        bank = repo.getBank(bankId)
        if (search.isBlank()) {
            val all = repo.loadQuestions(bankId, includeArchived = showArchived)
            totalCount = all.size
            questions = all.take((page + 1) * pageSize)
        } else {
            val found = repo.searchQuestions(bankId, debouncedSearch)
            totalCount = found.size
            questions = found.take((page + 1) * pageSize)
        }
        conflicts = repo.getConflicts(bankId)
        otherBanks = repo.getBanks().filter { it.id != bankId && !it.isBuiltin }
    }
    LaunchedEffect(bankId, page, showArchived) { reload() }
    LaunchedEffect(search) {
        delay(300)
        debouncedSearch = search
        page = 0
        reload()
    }

    BackHandler { onBack() }

    Scaffold(
        topBar = {
            AppTopBar(
                title = bank?.name ?: "题库详情",
                subtitle = "${bank?.questionCount ?: totalCount} 题" + if (selected.isNotEmpty()) " · 已选 ${selected.size}" else "",
                onBack = onBack,
                actions = {
                    TextButton(onClick = { selectionMode = !selectionMode; selected = emptySet() }) {
                        Text(if (selectionMode) "完成" else "批量")
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { onEditQuestion(bankId, null) }) { Text("＋") }
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SearchField(search, { search = it }, "搜索题干、答案、解析、标签")
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = !showArchived, onClick = { showArchived = false; page = 0 }, label = { Text("有效题目") })
                    FilterChip(selected = showArchived, onClick = { showArchived = true; page = 0 }, label = { Text("含归档") })
                    if (conflicts.isNotEmpty()) FilterChip(selected = false, onClick = { conflictDetail = conflicts.first() }, label = { Text("待处理冲突 ${conflicts.size}") })
                }
                if (selectionMode) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { selected = if (selected.size == questions.size) emptySet() else questions.map { it.dbId }.toSet() }) {
                            Text(if (selected.size == questions.size) "取消全选" else "全选本页")
                        }
                        TextButton(onClick = { batchInput = ""; batchDialog = "tags" }, enabled = selected.isNotEmpty()) { Text("批量标签") }
                        TextButton(onClick = { batchDialog = "type" }, enabled = selected.isNotEmpty()) { Text("批量题型") }
                        TextButton(onClick = { batchDialog = "difficulty" }, enabled = selected.isNotEmpty()) { Text("批量难度") }
                        TextButton(onClick = { batchDialog = "knowledge" }, enabled = selected.isNotEmpty()) { Text("批量知识点") }
                        TextButton(onClick = { batchDialog = "move" }, enabled = selected.isNotEmpty()) { Text("移动") }
                        TextButton(onClick = { batchDialog = "copy" }, enabled = selected.isNotEmpty()) { Text("复制") }
                        TextButton(onClick = { batchDialog = "bookmark" }, enabled = selected.isNotEmpty()) { Text("收藏") }
                        TextButton(onClick = { batchDialog = "wrong" }, enabled = selected.isNotEmpty()) { Text("加入错题") }
                        TextButton(onClick = { batchDialog = "delete" }, enabled = selected.isNotEmpty()) { Text("删除", color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
            if (loading && questions.isEmpty()) EmptyState("加载中...")
            else if (questions.isEmpty()) EmptyState(if (search.isBlank()) "题库为空" else "没有匹配的题目", "可新增题目或调整搜索条件")
            else LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(questions, key = { it.dbId }) { q ->
                    val selectedThis = q.dbId in selected
                    val expanded = expandedId == q.dbId || selectionMode
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (selectionMode) {
                                    Checkbox(checked = selectedThis, onCheckedChange = { checked ->
                                        selected = if (checked) selected + q.dbId else selected - q.dbId
                                    })
                                }
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (q.displayTag.isNotBlank()) Text(q.displayTag, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                        Text(" #${q.number} · ${q.typeLabel}" + if (q.isArchived) " · 已归档" else "", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        if (q.conflictUpstreamJson != null) Text(" · 有更新冲突", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                                    }
                                    Text(q.question, maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                    Text("答案：${q.answer}" + (if (q.difficulty != 3) " · 难度 ${q.difficulty}" else ""), style = MaterialTheme.typography.labelSmall, color = Color(0xFF2E7D32))
                                }
                                if (!selectionMode) {
                                    TextButton(onClick = { expandedId = if (expandedId == q.dbId) null else q.dbId }) { Text(if (expanded) "收起" else "展开") }
                                    TextButton(onClick = { onEditQuestion(bankId, q.dbId) }) { Text("编辑") }
                                }
                            }
                            if (expanded) {
                                q.options.entries.sortedBy { it.key }.forEach { (k, v) ->
                                    Text("$k. $v", style = MaterialTheme.typography.bodySmall)
                                }
                                if (!q.explanation.isNullOrBlank()) {
                                    Spacer(Modifier.height(4.dp))
                                    Text("解析：${q.explanation}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (q.tags.isNotEmpty() || q.knowledgePoints.isNotEmpty()) {
                                    Text("标签：${q.allTags.joinToString("、")}  知识点：${q.knowledgePoints.joinToString("、")}", style = MaterialTheme.typography.labelSmall)
                                }
                                if (!selectionMode) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        TextButton(onClick = {
                                            historyQuestion = q
                                            scope.launch { history = repo.getQuestionHistory(q.dbId).map { QuestionHistoryItem(it, q) } }
                                        }) { Text("答题历史") }
                                        TextButton(onClick = {
                                            scope.launch { repo.toggleBookmark(q.dbId); onRefreshGlobal() }
                                        }) { Text("收藏/取消") }
                                        TextButton(onClick = {
                                            scope.launch { repo.addWrongManual(q.dbId); onRefreshGlobal() }
                                        }) { Text("加入错题") }
                                        TextButton(onClick = { deleteConfirm = q }) { Text("删除", color = MaterialTheme.colorScheme.error) }
                                    }
                                }
                            }
                        }
                    }
                }
                if (questions.size < totalCount) {
                    item {
                        OutlinedButton(onClick = { page++ }, modifier = Modifier.fillMaxWidth()) {
                            Text("加载更多（已显示 ${questions.size}/$totalCount）")
                        }
                    }
                }
            }
        }
    }

    conflictDetail?.let { c ->
        AlertDialog(
            onDismissRequest = { conflictDetail = null },
            title = { Text("上游题库更新冲突") },
            text = {
                Column(Modifier.height(360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("本地版本（已修改）", fontWeight = FontWeight.Bold)
                    Text("题干：${c.question.question}\n选项：${c.question.options}\n答案：${c.question.answer}\n解析：${c.question.explanation.orEmpty()}", style = MaterialTheme.typography.bodySmall)
                    Text("上游版本", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
                    Text("题干：${c.upstream.question}\n选项：${c.upstream.options}\n答案：${c.upstream.answer}\n解析：${c.upstream.explanation.orEmpty()}", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        repo.resolveConflictAcceptUpstream(c.question.dbId)
                        conflictDetail = conflicts.drop(1).firstOrNull()
                        reload(); onRefreshGlobal()
                    }
                }) { Text("采用上游") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        scope.launch {
                            repo.resolveConflictKeepLocal(c.question.dbId)
                            conflictDetail = conflicts.drop(1).firstOrNull()
                            reload(); onRefreshGlobal()
                        }
                    }) { Text("保留本地") }
                    TextButton(onClick = { conflictDetail = null }) { Text("关闭") }
                }
            }
        )
    }
    deleteConfirm?.let { q ->
        AlertDialog(
            onDismissRequest = { deleteConfirm = null },
            title = { Text("删除题目") },
            text = { Text("将题目移入回收站，可在回收站恢复。关联的学习记录会保留。") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch { repo.deleteQuestion(q.dbId, permanent = false); deleteConfirm = null; reload(); onRefreshGlobal() }
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleteConfirm = null }) { Text("取消") } }
        )
    }
    historyQuestion?.let { q ->
        AlertDialog(
            onDismissRequest = { historyQuestion = null },
            title = { Text("答题历史 · ${q.title}") },
            text = {
                Column(Modifier.height(320.dp).verticalScroll(rememberScrollState())) {
                    if (history.isEmpty()) Text("暂无答题记录")
                    history.forEach { item ->
                        val a = item.attempt
                        Column(Modifier.padding(vertical = 4.dp)) {
                            Text("${if (a.correct) "正确" else "错误"} · ${a.userAnswer} · ${a.elapsedMs / 1000}秒 · ${SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(a.createdAt))}", style = MaterialTheme.typography.bodySmall, color = if (a.correct) Color(0xFF2E7D32) else Color(0xFFC62828))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { historyQuestion = null }) { Text("关闭") } }
        )
    }
    batchDialog?.let { action ->
        AlertDialog(
            onDismissRequest = { batchDialog = null },
            title = {
                Text(when (action) {
                    "tags" -> "批量添加标签"
                    "knowledge" -> "批量添加知识点"
                    "type" -> "批量修改题型"
                    "difficulty" -> "批量修改难度"
                    "move" -> "移动到题库"
                    "copy" -> "复制到题库"
                    "bookmark" -> "批量收藏"
                    "wrong" -> "加入错题本"
                    "delete" -> "批量删除"
                    else -> action
                })
            },
            text = {
                Column(Modifier.height(300.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    when (action) {
                        "tags", "knowledge" -> OutlinedTextField(batchInput, { batchInput = it }, label = { Text("逗号分隔，如 内科,循环系统") })
                        "type" -> QuestionType.all.forEach { t ->
                            TextButton(onClick = {
                                scope.launch {
                                    val ids = selected.toList()
                                    repo.updateQuestions(ids) { it.copy(type = t) }
                                    batchDialog = null; selected = emptySet(); reload(); onRefreshGlobal()
                                }
                            }) { Text(QuestionType.label(t)) }
                        }
                        "difficulty" -> (1..5).forEach { d ->
                            TextButton(onClick = {
                                scope.launch {
                                    val ids = selected.toList()
                                    repo.updateQuestions(ids) { it.copy(difficulty = d) }
                                    batchDialog = null; selected = emptySet(); reload(); onRefreshGlobal()
                                }
                            }) { Text("难度 $d") }
                        }
                        "move", "copy" -> {
                            if (otherBanks.isEmpty()) Text("没有其他自建题库")
                            otherBanks.forEach { b ->
                                TextButton(onClick = {
                                    scope.launch {
                                        if (action == "move") {
                                            selected.forEach { id -> repo.moveQuestion(id, b.id) }
                                        } else {
                                            selected.forEach { id -> repo.copyQuestion(id, b.id) }
                                        }
                                        batchDialog = null; selected = emptySet(); reload(); onRefreshGlobal()
                                    }
                                }) { Text(b.name) }
                            }
                        }
                        "bookmark" -> Button(onClick = {
                            scope.launch {
                                selected.forEach { repo.toggleBookmark(it) }
                                batchDialog = null; selected = emptySet(); onRefreshGlobal()
                            }
                        }) { Text("确认收藏所选") }
                        "wrong" -> Button(onClick = {
                            scope.launch {
                                selected.forEach { repo.addWrongManual(it) }
                                batchDialog = null; selected = emptySet(); onRefreshGlobal()
                            }
                        }) { Text("确认加入错题本") }
                        "delete" -> Button(onClick = {
                            scope.launch {
                                selected.forEach { repo.deleteQuestion(it, permanent = false) }
                                batchDialog = null; selected = emptySet(); reload(); onRefreshGlobal()
                            }
                        }) { Text("确认删除所选", color = MaterialTheme.colorScheme.error) }
                    }
                    if (action == "tags" || action == "knowledge") {
                        Button(onClick = {
                            val values = batchInput.split(Regex("[,，;；\\n]+")).map { it.trim() }.filter { it.isNotBlank() }
                            if (values.isEmpty()) return@Button
                            scope.launch {
                                repo.updateQuestions(selected.toList()) { q ->
                                    if (action == "tags") q.copy(tags = (q.tags + values).distinct()) else q.copy(knowledgePoints = (q.knowledgePoints + values).distinct())
                                }
                                batchDialog = null; selected = emptySet(); reload(); onRefreshGlobal()
                            }
                        }) { Text("应用到 ${selected.size} 题") }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { batchDialog = null }) { Text("关闭") } }
        )
    }
}
