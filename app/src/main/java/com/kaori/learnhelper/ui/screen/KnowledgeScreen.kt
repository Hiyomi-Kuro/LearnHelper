package com.kaori.learnhelper.ui.screen

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kaori.learnhelper.data.AppRepository
import com.kaori.learnhelper.data.AiTaskConfig
import com.kaori.learnhelper.data.Question
import com.kaori.learnhelper.data.db.KnowledgePointEntity
import com.kaori.learnhelper.ui.components.AppTopBar
import com.kaori.learnhelper.ui.components.EmptyState
import com.kaori.learnhelper.ui.components.SearchField
import kotlinx.coroutines.launch

@Composable
fun KnowledgeScreen(
    repo: AppRepository,
    onBack: () -> Unit,
    onOpenAiChat: (Long) -> Unit,
    onRefreshGlobal: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var points by remember { mutableStateOf<List<KnowledgePointEntity>>(emptyList()) }
    var linked by remember { mutableStateOf<Map<String, List<Question>>>(emptyMap()) }
    var allQuestions by remember { mutableStateOf<List<Question>>(emptyList()) }
    var selected by remember { mutableStateOf<KnowledgePointEntity?>(null) }
    var editPoint by remember { mutableStateOf<KnowledgePointEntity?>(null) }
    var showEdit by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var parentId by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(refresh, query) {
        allQuestions = repo.loadAllQuestions()
        points = repo.searchKnowledgePoints(query)
        linked = points.associate { p ->
            p.id to allQuestions.filter { q -> q.knowledgePoints.contains(p.name) }
        }
    }

    Scaffold(topBar = { AppTopBar("知识点", onBack = onBack, actions = {
        TextButton(onClick = {
            editPoint = null; name = ""; description = ""; parentId = ""; showEdit = true
        }) { Text("新建") }
    }) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SearchField(query, { query = it }, "搜索知识点")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        scope.launch {
                            val config = repo.prefs.getConfigForTask("extract_tags")
                            if (config == null || config.apiKey.isBlank()) {
                                status = "请先配置大模型与 API Key"
                            } else {
                                val targets = allQuestions.filter { it.knowledgePoints.isEmpty() }.take(50)
                                if (targets.isEmpty()) {
                                    status = "所有题目都已有知识点（或题库为空）"
                                } else {
                                    val task = repo.aiTaskManager.createTask(
                                        "提取知识点", "extract_tags", targets,
                                        AiTaskConfig(modelConfigId = config.id, concurrency = 2, intervalMs = 500)
                                    )
                                    repo.aiTaskManager.startTask(task.id)
                                    status = "已在 AI 批量任务中心创建「提取知识点」任务（${targets.size} 题），应用结果后知识点会自动关联"
                                }
                            }
                        }
                    }, modifier = Modifier.weight(1f)) { Text("AI 批量提取/关联知识点") }
                }
                status?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary) }
            }
            if (points.isEmpty()) EmptyState("暂无知识点", "可在题目编辑器中填写知识点，或使用 AI 批量提取")
            else LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(points, key = { it.id }) { p ->
                    val qs = linked[p.id].orEmpty()
                    Card(onClick = { selected = p }, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(p.name, fontWeight = FontWeight.Bold)
                                    if (!p.description.isNullOrBlank()) Text(p.description, style = MaterialTheme.typography.bodySmall)
                                    Text("关联题目 ${qs.size} 题 · 题目掌握率 ${if (qs.isEmpty()) "—" else "%.0f%%".format(qs.count { !it.explanation.isNullOrBlank() } * 100f / qs.size)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                TextButton(onClick = { editPoint = p; name = p.name; description = p.description.orEmpty(); parentId = p.parentId.orEmpty(); showEdit = true }) { Text("编辑") }
                                TextButton(onClick = {
                                    scope.launch { repo.deleteKnowledgePoint(p.id); refresh++; onRefreshGlobal() }
                                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
                            }
                        }
                    }
                }
            }
        }
    }

    selected?.let { p ->
        val qs = linked[p.id].orEmpty()
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text("知识点 · ${p.name}") },
            text = {
                Column(Modifier.height(380.dp).verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    KnowledgeGraph(p, qs.take(20), Modifier.fillMaxWidth().height(160.dp))
                    if (qs.isEmpty()) Text("暂无关联题目", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    qs.forEachIndexed { i, q ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(8.dp)) {
                                Text("${i + 1}. ${q.question}", maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                                Text("答案：${q.answer}", style = MaterialTheme.typography.labelSmall)
                                TextButton(onClick = { onOpenAiChat(q.dbId) }) { Text("问 AI") }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { selected = null }) { Text("关闭") } }
        )
    }
    if (showEdit) {
        AlertDialog(
            onDismissRequest = { showEdit = false },
            title = { Text(if (editPoint == null) "新建知识点" else "编辑知识点") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text("名称") }, singleLine = true)
                    OutlinedTextField(description, { description = it }, label = { Text("描述") }, minLines = 2)
                    OutlinedTextField(parentId, { parentId = it }, label = { Text("父知识点 ID（可选）") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (name.isBlank()) return@TextButton
                    scope.launch {
                        repo.saveKnowledgePoint(name, parentId.ifBlank { null }, description.ifBlank { null }, editPoint?.id)
                        showEdit = false; refresh++; onRefreshGlobal()
                    }
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { showEdit = false }) { Text("取消") } }
        )
    }
}

@Composable
private fun KnowledgeGraph(point: KnowledgePointEntity, questions: List<Question>, modifier: Modifier = Modifier) {
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val textColor = MaterialTheme.colorScheme.onSurface
    Canvas(modifier) {
        val center = Offset(size.width / 2, size.height / 2)
        val radius = size.minDimension / 2.6f
        drawCircle(color = primary, radius = radius * 0.32f, center = center)
        questions.forEachIndexed { i, _ ->
            val angle = (2 * Math.PI * i / questions.size.coerceAtLeast(1)).toFloat()
            val pos = Offset(center.x + radius * kotlin.math.cos(angle), center.y + radius * kotlin.math.sin(angle))
            drawLine(color = primary.copy(alpha = 0.5f), start = center, end = pos, strokeWidth = 3f)
            drawCircle(color = secondary, radius = radius * 0.14f, center = pos)
        }
    }
}
