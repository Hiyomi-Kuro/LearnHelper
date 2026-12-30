package com.kaori.learnhelper.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kaori.learnhelper.data.AppRepository
import com.kaori.learnhelper.data.QualityReport
import com.kaori.learnhelper.data.Question
import com.kaori.learnhelper.ui.components.AppTopBar
import com.kaori.learnhelper.ui.components.EmptyState
import com.kaori.learnhelper.ui.components.LoadingState
import kotlinx.coroutines.launch

@Composable
fun QualityScreen(
    repo: AppRepository,
    onBack: () -> Unit,
    onEditQuestion: (String, Long) -> Unit,
    onRefreshGlobal: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var report by remember { mutableStateOf<QualityReport?>(null) }
    var tab by remember { mutableStateOf(0) }
    var mergeGroup by remember { mutableStateOf<List<Question>?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(refresh) {
        loading = true
        report = repo.runQualityCheck()
        loading = false
    }

    Scaffold(topBar = { AppTopBar("题库质量检查", onBack = onBack, actions = {
        TextButton(onClick = { refresh++ }) { Text("重新检查") }
    }) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            message?.let { Text(it, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(12.dp)) }
            if (loading) LoadingState("正在检查全部题目...")
            else {
                val r = report ?: return@Column
                Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = tab == 0, onClick = { tab = 0 }, label = { Text("问题 (${r.issues.size})") })
                    FilterChip(selected = tab == 1, onClick = { tab = 1 }, label = { Text("完全重复 (${r.duplicateGroups.size}组)") })
                    FilterChip(selected = tab == 2, onClick = { tab = 2 }, label = { Text("疑似重复 (${r.similarGroups.size})") })
                }
                Text("共检查 ${r.totalQuestions} 题 · 缺解析 ${r.missingExplanationCount} 题 · 仅本地检测，不上传题库", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 12.dp))
                when (tab) {
                    0 -> {
                        if (r.issues.isEmpty()) EmptyState("未发现格式问题")
                        else LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(r.issues.take(500), key = { it.questionId ?: it.hashCode() }) { issue ->
                                Card(Modifier.fillMaxWidth()) {
                                    Column(Modifier.padding(10.dp)) {
                                        Text(issue.questionTitle.ifBlank { "题目 #${issue.questionId}" }, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall)
                                        Text("${issue.type}: ${issue.message}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                                        if (issue.bankId != null && issue.questionId != null) {
                                            Row {
                                                TextButton(onClick = { onEditQuestion(issue.bankId, issue.questionId) }) { Text("定位编辑") }
                                                TextButton(onClick = {
                                                    scope.launch {
                                                        repo.deleteQuestion(issue.questionId, permanent = false)
                                                        message = "已移入回收站"
                                                        refresh++; onRefreshGlobal()
                                                    }
                                                }) { Text("移入回收站", color = MaterialTheme.colorScheme.error) }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    1 -> {
                        if (r.duplicateGroups.isEmpty()) EmptyState("未发现完全重复题目")
                        else LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(r.duplicateGroups, key = { it.first().dbId }) { group ->
                                Card(Modifier.fillMaxWidth()) {
                                    Column(Modifier.padding(10.dp)) {
                                        Text("重复组：${group.size} 题", fontWeight = FontWeight.Bold)
                                        group.take(3).forEach { q -> Text("${q.title}: ${q.question}", maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall) }
                                        Row {
                                            TextButton(onClick = { group.getOrNull(0)?.let { onEditQuestion(it.bankId ?: "", it.dbId) } }) { Text("查看") }
                                            Button(onClick = { mergeGroup = group }) { Text("合并重复题") }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    else -> {
                        if (r.similarGroups.isEmpty()) EmptyState("未发现高相似度题目")
                        else LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(r.similarGroups, key = { "${it.first.dbId}_${it.second.dbId}" }) { pair ->
                                Card(Modifier.fillMaxWidth()) {
                                    Column(Modifier.padding(10.dp)) {
                                        Text("疑似重复（相似度 ≥ 92%）", fontWeight = FontWeight.Bold)
                                        Text("A ${pair.first.title}: ${pair.first.question}", maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                                        Text("B ${pair.second.title}: ${pair.second.question}", maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                                        Row {
                                            TextButton(onClick = { pair.first.bankId?.let { onEditQuestion(it, pair.first.dbId) } }) { Text("编辑 A") }
                                            TextButton(onClick = { pair.second.bankId?.let { onEditQuestion(it, pair.second.dbId) } }) { Text("编辑 B") }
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

    mergeGroup?.let { group ->
        AlertDialog(
            onDismissRequest = { mergeGroup = null },
            title = { Text("合并重复题目") },
            text = {
                Column {
                    Text("将保留第一题，把其余 ${group.size - 1} 题的答题记录、错题、收藏、对话合并到保留题，并删除重复题。继续？")
                    group.forEachIndexed { i, q -> Text("${i + 1}. ${q.title}: ${q.question.take(60)}", style = MaterialTheme.typography.labelSmall) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        val keep = group.first()
                        repo.mergeDuplicateQuestions(keep.dbId, group.drop(1).map { it.dbId })
                        mergeGroup = null
                        message = "已合并到「${keep.title}」"
                        refresh++; onRefreshGlobal()
                    }
                }) { Text("确认合并") }
            },
            dismissButton = { TextButton(onClick = { mergeGroup = null }) { Text("取消") } }
        )
    }
}
