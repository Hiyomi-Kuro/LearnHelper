package com.kaori.learnhelper.ui.screen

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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kaori.learnhelper.data.AiBatchManager
import com.kaori.learnhelper.data.AiTaskConfig
import com.kaori.learnhelper.data.AppRepository
import com.kaori.learnhelper.data.Question
import com.kaori.learnhelper.data.AiTaskDraft
import com.kaori.learnhelper.data.db.AiTaskEntity
import com.kaori.learnhelper.data.db.AiTaskItemEntity
import com.kaori.learnhelper.ui.components.AppCard
import com.kaori.learnhelper.ui.components.AppTopBar
import com.kaori.learnhelper.ui.components.EmptyState
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AiTasksScreen(
    repo: AppRepository,
    onBack: () -> Unit,
    onRefreshGlobal: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var tasks by remember { mutableStateOf<List<AiTaskEntity>>(emptyList()) }
    var detailTaskId by remember { mutableStateOf<String?>(null) }
    var detailItems by remember { mutableStateOf<List<AiTaskDraft>>(emptyList()) }
    var showCreate by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var banks by remember { mutableStateOf<List<com.kaori.learnhelper.data.QuestionBank>>(emptyList()) }
    var configs by remember { mutableStateOf(repo.prefs.getLlmConfigs()) }

    suspend fun reload() {
        tasks = repo.getAiTasks()
        banks = repo.getBanks()
        configs = repo.prefs.getLlmConfigs()
        detailTaskId?.let { id ->
            val items = repo.getAiTaskItems(id)
            val qMap: Map<Long, Question> = repo.loadQuestionsByIds(items.mapNotNull { it.questionId }.distinct()).associateBy { it.dbId }
            detailItems = items.map { item -> AiTaskDraft(item, item.questionId?.let { qid -> qMap[qid] }) }
        }
    }
    LaunchedEffect(refresh) { reload() }

    Scaffold(
        topBar = {
            AppTopBar(
                if (detailTaskId == null) "AI 批量任务中心" else "任务详情",
                onBack = { if (detailTaskId != null) { detailTaskId = null; detailItems = emptyList() } else onBack() },
                actions = {
                    if (detailTaskId == null) TextButton(onClick = { showCreate = true }) { Text("新建任务") }
                }
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(12.dp)) }
            if (detailTaskId == null) {
                if (tasks.isEmpty()) EmptyState("暂无批量任务", "可按题库或筛选条件批量生成解析、检查答案、提取标签、生成闪卡等")
                else LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(tasks, key = { it.id }) { task ->
                        Card(onClick = { detailTaskId = task.id; scope.launch { reload() } }, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(task.name, fontWeight = FontWeight.Bold)
                                        Text("${AiBatchManager.typeLabel(task.type)} · ${task.status}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Text("${task.completedItems + task.failedItems + task.skippedItems}/${task.totalItems}", fontWeight = FontWeight.Bold)
                                }
                                LinearProgressIndicator(
                                    progress = { if (task.totalItems == 0) 0f else (task.completedItems + task.failedItems + task.skippedItems).toFloat() / task.totalItems },
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                                )
                                Text("完成 ${task.completedItems} · 失败 ${task.failedItems} · 跳过 ${task.skippedItems} · Tokens ${task.inputTokens + task.outputTokens}" + (if (task.costUsd > 0) " · 费用 $${"%.4f".format(task.costUsd)}" else ""), style = MaterialTheme.typography.labelSmall)
                                if (!task.errorMessage.isNullOrBlank()) Text(task.errorMessage, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    when (task.status) {
                                        "pending", "paused" -> TextButton(onClick = {
                                            scope.launch { repo.aiTaskManager.startTask(task.id); refresh++ }
                                        }) { Text(if (task.status == "paused") "继续" else "开始") }
                                        "running" -> TextButton(onClick = {
                                            scope.launch { repo.aiTaskManager.pauseTask(task.id); refresh++ }
                                        }) { Text("暂停") }
                                    }
                                    if (task.failedItems > 0) TextButton(onClick = {
                                        scope.launch { repo.aiTaskManager.retryFailed(task.id); refresh++ }
                                    }) { Text("仅重试失败") }
                                    if (task.status == "running" || task.status == "pending" || task.status == "paused") {
                                        TextButton(onClick = {
                                            scope.launch { repo.aiTaskManager.cancelTask(task.id); refresh++ }
                                        }) { Text("取消") }
                                    }
                                    TextButton(onClick = {
                                        scope.launch {
                                            if (task.status == "running") repo.aiTaskManager.cancelTask(task.id)
                                            repo.deleteAiTask(task.id); refresh++
                                        }
                                    }) { Text("删除", color = MaterialTheme.colorScheme.error) }
                                }
                            }
                        }
                    }
                }
            } else {
                val task = tasks.find { it.id == detailTaskId }
                if (task != null) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("${task.name} · ${AiBatchManager.typeLabel(task.type)} · ${task.status}", fontWeight = FontWeight.Bold)
                        Text(
                            "进度 ${task.completedItems}/${task.totalItems} · 失败 ${task.failedItems} · 跳过 ${task.skippedItems} · 并发 ${task.concurrency} · 间隔 ${task.intervalMs}ms · 超时 ${task.timeoutMs}ms",
                            style = MaterialTheme.typography.labelSmall
                        )
                        Text("Tokens ${task.inputTokens}/${task.outputTokens} · 费用 $${"%.4f".format(task.costUsd)}" + (task.maxCostUsd?.let { " / 限制 $$it" } ?: ""), style = MaterialTheme.typography.labelSmall)
                        LinearProgressIndicator(progress = { if (task.totalItems == 0) 0f else (task.completedItems + task.failedItems + task.skippedItems).toFloat() / task.totalItems }, modifier = Modifier.fillMaxWidth())
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (task.status == "running") TextButton(onClick = { scope.launch { repo.aiTaskManager.pauseTask(task.id); reload() } }) { Text("暂停") }
                            if (task.status == "paused" || task.status == "pending") TextButton(onClick = { scope.launch { repo.aiTaskManager.startTask(task.id); reload() } }) { Text("继续") }
                            if (task.failedItems > 0) TextButton(onClick = { scope.launch { repo.aiTaskManager.retryFailed(task.id); reload() } }) { Text("重试失败项") }
                        }
                    }
                    LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(detailItems, key = { it.item.id }) { draft ->
                            val item = draft.item
                            Card(Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(12.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text("#${item.itemIndex + 1} ${item.status}", fontWeight = FontWeight.Bold, color = when (item.status) {
                                            "done" -> Color(0xFF2E7D32)
                                            "failed" -> Color(0xFFC62828)
                                            "applied" -> MaterialTheme.colorScheme.primary
                                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                                        })
                                        Spacer(Modifier.weight(1f))
                                        Text("尝试 ${item.attempts} 次", style = MaterialTheme.typography.labelSmall)
                                    }
                                    draft.question?.let { q ->
                                        Text(q.question, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                                    }
                                    if (!item.error.isNullOrBlank()) Text("错误：${item.error}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
                                    val resultText = item.draftJson ?: item.resultJson
                                    if (!resultText.isNullOrBlank()) {
                                        OutlinedTextField(
                                            value = resultText.take(1200),
                                            onValueChange = {},
                                            readOnly = true,
                                            label = { Text("结果草稿（预览）") },
                                            maxLines = 10,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                    if (item.status == "done") {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Button(onClick = {
                                                scope.launch {
                                                    val msg = repo.aiTaskManager.applyItem(item.id, true, task.configJson.takeIf { it.contains("targetBankId") }?.let { null })
                                                    error = msg
                                                    reload(); onRefreshGlobal()
                                                }
                                            }) { Text("确认应用") }
                                            OutlinedButton(onClick = {
                                                scope.launch { error = repo.aiTaskManager.applyItem(item.id, false); reload() }
                                            }) { Text("忽略") }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreate) {
        CreateAiTaskDialog(
            repo = repo,
            banks = banks,
            configs = configs,
            onDismiss = { showCreate = false },
            onCreated = {
                showCreate = false; refresh++; onRefreshGlobal()
            }
        )
    }
}

@Composable
private fun CreateAiTaskDialog(
    repo: AppRepository,
    banks: List<com.kaori.learnhelper.data.QuestionBank>,
    configs: List<com.kaori.learnhelper.data.LlmConfig>,
    onDismiss: () -> Unit,
    onCreated: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var type by remember { mutableStateOf("explain") }
    var bankId by remember { mutableStateOf<String?>(null) }
    var limit by remember { mutableStateOf("20") }
    var onlyWrong by remember { mutableStateOf(false) }
    var modelId by remember { mutableStateOf<String?>(null) }
    var prompt by remember { mutableStateOf("") }
    var concurrency by remember { mutableStateOf("2") }
    var interval by remember { mutableStateOf("500") }
    var timeout by remember { mutableStateOf("90") }
    var maxCost by remember { mutableStateOf("") }
    var structured by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新建 AI 批量任务") },
        text = {
            Column(Modifier.height(460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("任务名称") }, singleLine = true)
                Text("任务类型", fontWeight = FontWeight.Bold)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    AiBatchManager.TASK_TYPES.forEach { (t, label) ->
                        FilterChip(selected = type == t, onClick = { type = t }, label = { Text(label) })
                    }
                }
                Text("题目范围", fontWeight = FontWeight.Bold)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterChip(selected = bankId == null, onClick = { bankId = null }, label = { Text("全部题库") })
                    banks.take(60).forEach { b ->
                        FilterChip(selected = bankId == b.id, onClick = { bankId = b.id }, label = { Text(b.name.take(12)) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(limit, { limit = it.filter(Char::isDigit) }, label = { Text("最多题目数") }, singleLine = true, modifier = Modifier.weight(1f))
                    Column {
                        Text("仅错题", style = MaterialTheme.typography.labelSmall)
                        Switch(checked = onlyWrong, onCheckedChange = { onlyWrong = it })
                    }
                }
                Text("使用模型", fontWeight = FontWeight.Bold)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterChip(selected = modelId == null, onClick = { modelId = null }, label = { Text("任务默认") })
                    configs.forEach { c ->
                        FilterChip(selected = modelId == c.id, onClick = { modelId = c.id }, label = { Text(c.name.ifBlank { c.apiModel }) })
                    }
                }
                OutlinedTextField(prompt, { prompt = it }, label = { Text("自定义提示词（可选）") }, minLines = 2)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(concurrency, { concurrency = it.filter(Char::isDigit) }, label = { Text("并发") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(interval, { interval = it.filter(Char::isDigit) }, label = { Text("间隔ms") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(timeout, { timeout = it.filter(Char::isDigit) }, label = { Text("超时s") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                OutlinedTextField(maxCost, { maxCost = it }, label = { Text("费用上限 USD（可选）") }, singleLine = true)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = structured, onCheckedChange = { structured = it })
                    Text("模型支持时使用结构化 JSON 输出", style = MaterialTheme.typography.bodySmall)
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(enabled = !busy, onClick = {
                scope.launch {
                    busy = true; error = null
                    try {
                        val all = repo.loadAllQuestions()
                        val wrongIds = if (onlyWrong) repo.database().wrongAnswerDao().getActive().map { it.questionId }.toSet() else emptySet()
                        val selected = all.filter { q ->
                            (bankId == null || q.bankId == bankId) && (!onlyWrong || q.dbId in wrongIds)
                        }.take((limit.toIntOrNull() ?: 20).coerceIn(1, 500))
                        if (selected.isEmpty()) error("没有符合条件的题目")
                        else {
                            val config = AiTaskConfig(
                                modelConfigId = modelId,
                                promptTemplate = prompt,
                                concurrency = concurrency.toIntOrNull() ?: 2,
                                intervalMs = interval.toLongOrNull() ?: 500L,
                                timeoutMs = (timeout.toLongOrNull() ?: 90L) * 1000L,
                                maxCostUsd = maxCost.toDoubleOrNull(),
                                useStructuredOutput = structured
                            )
                            val task = repo.aiTaskManager.createTask(name, type, selected, config)
                            repo.aiTaskManager.startTask(task.id)
                            onCreated()
                        }
                    } catch (e: Exception) {
                        error = e.message
                    }
                    busy = false
                }
            }) { Text(if (busy) "创建中..." else "创建并启动") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}
