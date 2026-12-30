package com.kaori.learnhelper.ui.screen

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import com.kaori.learnhelper.data.WrongQuestionItem
import com.kaori.learnhelper.ui.components.SearchField
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val ERROR_TAGS = listOf("知识不足", "概念混淆", "审题失误", "猜测", "其他")

@Composable
fun WrongBookPanel(
    repo: AppRepository,
    refreshKey: Int,
    onOpenAiChat: (Long) -> Unit,
    onStartReview: (List<Question>) -> Unit,
    onDataChanged: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var includeArchived by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf("recent") }
    var errorTagFilter by remember { mutableStateOf<String?>(null) }
    var items by remember { mutableStateOf<List<WrongQuestionItem>>(emptyList()) }
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var selectionMode by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    var editingNoteFor by remember { mutableStateOf<WrongQuestionItem?>(null) }
    var editingNote by remember { mutableStateOf("") }
    var editingTag by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf<WrongQuestionItem?>(null) }
    var expandedId by remember { mutableStateOf<Long?>(null) }

    suspend fun reload() {
        items = repo.getWrongItems(
            includeArchived = includeArchived,
            filter = search,
            sort = sort,
            errorTag = errorTagFilter
        )
    }
    LaunchedEffect(refreshKey, includeArchived, search, sort, errorTagFilter) { reload() }

    val exportJsonLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            runCatching {
                val chosen = items.filter { it.question.dbId in selected }.ifEmpty { items }.map { it.question }
                val bytes = repo.importExportManager.exportBytes(chosen, ImportExportManager.Format.JSON)
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("无法写入")
            }.onSuccess { Toast.makeText(context, "错题 JSON 已导出", Toast.LENGTH_SHORT).show() }
                .onFailure { Toast.makeText(context, "导出失败: ${it.message}", Toast.LENGTH_LONG).show() }
        }
    }
    val exportMdLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
        if (uri != null) scope.launch {
            runCatching {
                val chosen = items.filter { it.question.dbId in selected }.ifEmpty { items }
                val md = buildString {
                    append("# 错题本导出\n\n")
                    chosen.forEachIndexed { i, item ->
                        val q = item.question
                        val w = item.entity
                        append("## ${i + 1}. ${q.question}\n\n")
                        q.options.entries.sortedBy { it.key }.forEach { (k, v) -> append("- **$k.** $v\n") }
                        append("\n**答案：** ${q.answer}\n\n")
                        append("**错误次数：** ${w.wrongCount} · **最近答错：** ${formatTime(w.lastWrongAt)}\n\n")
                        if (!w.lastWrongOption.isNullOrBlank()) append("**最近错误选项：** ${w.lastWrongOption}\n\n")
                        if (!w.errorTag.isNullOrBlank()) append("**错因：** ${w.errorTag}\n\n")
                        if (!w.note.isNullOrBlank()) append("**备注：** ${w.note}\n\n")
                        if (!q.explanation.isNullOrBlank()) append("**解析：** ${q.explanation}\n\n")
                    }
                }
                context.contentResolver.openOutputStream(uri)?.use { it.write(md.toByteArray()) } ?: error("无法写入")
            }.onSuccess { Toast.makeText(context, "错题 Markdown 已导出", Toast.LENGTH_SHORT).show() }
                .onFailure { Toast.makeText(context, "导出失败: ${it.message}", Toast.LENGTH_LONG).show() }
        }
    }
    val exportPdfLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) scope.launch {
            runCatching {
                val chosen = items.filter { it.question.dbId in selected }.ifEmpty { items }.map { it.question }
                val bytes = repo.importExportManager.exportBytes(chosen, ImportExportManager.Format.PDF)
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("无法写入")
            }.onSuccess { Toast.makeText(context, "错题 PDF 已导出", Toast.LENGTH_SHORT).show() }
                .onFailure { Toast.makeText(context, "导出失败: ${it.message}", Toast.LENGTH_LONG).show() }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SearchField(search, { search = it }, "搜索错题、标签、解析、备注")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                FilterChip(selected = !includeArchived, onClick = { includeArchived = false }, label = { Text("错题") })
                FilterChip(selected = includeArchived, onClick = { includeArchived = true }, label = { Text("归档") })
                FilterChip(selected = selectionMode, onClick = { selectionMode = !selectionMode; selected = emptySet() }, label = { Text("批量") })
                TextButton(onClick = { showSortMenu = true }) {
                    Text("排序：" + when (sort) {
                        "wrong_count" -> "错误次数"
                        "mastery" -> "掌握程度"
                        "time" -> "时间"
                        else -> "最近"
                    })
                }
                DropdownMenu(showSortMenu, onDismissRequest = { showSortMenu = false }) {
                    listOf("recent" to "最近答错", "wrong_count" to "错误次数", "mastery" to "掌握程度", "time" to "时间").forEach { (k, l) ->
                        DropdownMenuItem(text = { Text(l) }, onClick = { sort = k; showSortMenu = false })
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = errorTagFilter == null, onClick = { errorTagFilter = null }, label = { Text("全部错因") })
                ERROR_TAGS.forEach { tag ->
                    FilterChip(selected = errorTagFilter == tag, onClick = { errorTagFilter = if (errorTagFilter == tag) null else tag }, label = { Text(tag) })
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(onClick = {
                    val qs = items.filter { !selectionMode || it.question.dbId in selected }.ifEmpty { items }.map { it.question }
                    if (qs.isNotEmpty()) onStartReview(qs)
                }, enabled = items.isNotEmpty(), modifier = Modifier.weight(1f)) { Text("开始错题复习") }
                OutlinedButton(onClick = { exportJsonLauncher.launch("错题本.json") }, enabled = items.isNotEmpty()) { Text("JSON") }
                OutlinedButton(onClick = { exportMdLauncher.launch("错题本.md") }, enabled = items.isNotEmpty()) { Text("MD") }
                OutlinedButton(onClick = { exportPdfLauncher.launch("错题本.pdf") }, enabled = items.isNotEmpty()) { Text("PDF") }
            }
            if (selectionMode) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { selected = if (selected.size == items.size) emptySet() else items.map { it.question.dbId }.toSet() }) {
                        Text(if (selected.size == items.size) "取消全选" else "全选")
                    }
                    TextButton(onClick = {
                        scope.launch {
                            repo.batchArchiveWrong(selected.toList(), archived = true)
                            selected = emptySet()
                            reload(); onDataChanged()
                        }
                    }, enabled = selected.isNotEmpty()) { Text("归档所选") }
                    TextButton(onClick = {
                        scope.launch {
                            repo.batchArchiveWrong(selected.toList(), archived = false)
                            selected = emptySet()
                            reload(); onDataChanged()
                        }
                    }, enabled = selected.isNotEmpty()) { Text("恢复所选") }
                    TextButton(onClick = {
                        scope.launch {
                            selected.forEach { repo.removeWrongManual(it) }
                            selected = emptySet()
                            reload(); onDataChanged()
                        }
                    }, enabled = selected.isNotEmpty()) { Text("移出错题本", color = MaterialTheme.colorScheme.error) }
                }
            }
        }
        if (items.isEmpty()) {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Text(if (includeArchived) "暂无归档错题" else "暂无错题", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(items, key = { it.question.dbId }) { item ->
                    val q = item.question
                    val w = item.entity
                    val expanded = expandedId == q.dbId || selectionMode
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (selectionMode) {
                                    Checkbox(
                                        checked = q.dbId in selected,
                                        onCheckedChange = { checked ->
                                            selected = if (checked) selected + q.dbId else selected - q.dbId
                                        }
                                    )
                                }
                                Column(Modifier.weight(1f).clickable { expandedId = if (expandedId == q.dbId) null else q.dbId }) {
                                    Text(q.title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                    Text(q.question, maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        "错 ${w.wrongCount} 次 · 连对 ${w.correctStreak} 次" +
                                            (w.errorTag?.let { " · $it" } ?: "") +
                                            if (w.archived) " · 已归档" else "",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            if (expanded) {
                                Spacer(Modifier.height(8.dp))
                                q.options.entries.sortedBy { it.key }.forEach { (k, v) ->
                                    val correct = k in q.correctAnswerSet
                                    val wasWrong = w.lastWrongOption?.contains(k) == true
                                    Text(
                                        "$k. $v" + if (wasWrong) " [曾错选]" else "" + if (correct) " [正确]" else "",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = when {
                                            correct -> Color(0xFF2E7D32)
                                            wasWrong -> Color(0xFFC62828)
                                            else -> MaterialTheme.colorScheme.onSurface
                                        },
                                        fontWeight = if (correct || wasWrong) FontWeight.Bold else FontWeight.Normal
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Text("答案：${q.answer}", fontWeight = FontWeight.Bold, color = Color(0xFF2E7D32))
                                if (!q.explanation.isNullOrBlank()) {
                                    Spacer(Modifier.height(4.dp))
                                    Text("解析：${q.explanation}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (!w.note.isNullOrBlank()) {
                                    Spacer(Modifier.height(4.dp))
                                    Text("备注：${w.note}", style = MaterialTheme.typography.bodySmall)
                                }
                                Text(
                                    "首次答错 ${formatTime(w.firstWrongAt)} · 最近答错 ${formatTime(w.lastWrongAt)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    TextButton(onClick = { onOpenAiChat(q.dbId) }) { Text("问 AI") }
                                    TextButton(onClick = {
                                        editingNoteFor = item
                                        editingNote = w.note.orEmpty()
                                        editingTag = w.errorTag
                                    }) { Text("备注/错因") }
                                    TextButton(onClick = {
                                        scope.launch {
                                            repo.archiveWrong(q.dbId, !w.archived)
                                            reload(); onDataChanged()
                                        }
                                    }) { Text(if (w.archived) "恢复" else "归档") }
                                    if (!w.archived) {
                                        TextButton(onClick = {
                                            scope.launch {
                                                repo.removeWrongManual(q.dbId)
                                                reload(); onDataChanged()
                                            }
                                        }) { Text("移出", color = MaterialTheme.colorScheme.error) }
                                    } else {
                                        TextButton(onClick = { confirmDelete = item }) { Text("彻底删除", color = MaterialTheme.colorScheme.error) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    editingNoteFor?.let { item ->
        AlertDialog(
            onDismissRequest = { editingNoteFor = null },
            title = { Text("错题备注与错因") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = editingNote,
                        onValueChange = { editingNote = it },
                        label = { Text("自定义错题备注") },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("错因标记", style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        ERROR_TAGS.forEach { tag ->
                            FilterChip(
                                selected = editingTag == tag,
                                onClick = { editingTag = if (editingTag == tag) null else tag },
                                label = { Text(tag) }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val i = editingNoteFor ?: return@TextButton
                    scope.launch {
                        repo.updateWrongDetails(i.question.dbId, editingNote.trim().ifBlank { null }, editingTag)
                        editingNoteFor = null
                        reload(); onDataChanged()
                    }
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { editingNoteFor = null }) { Text("取消") } }
        )
    }
    confirmDelete?.let { item ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("彻底删除错题记录") },
            text = { Text("将永久删除该错题的记录与备注，题目本身不会删除。确定继续？") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        repo.removeWrongManual(item.question.dbId)
                        confirmDelete = null
                        reload(); onDataChanged()
                    }
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("取消") } }
        )
    }
}

private fun formatTime(timestamp: Long): String {
    if (timestamp <= 0L) return "—"
    return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(timestamp))
}
