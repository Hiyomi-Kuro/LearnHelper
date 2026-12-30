package com.kaori.learnhelper.ui.screen

import android.net.Uri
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
import androidx.compose.foundation.verticalScroll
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
import com.kaori.learnhelper.data.ImportExportManager
import com.kaori.learnhelper.data.ImportPreview
import com.kaori.learnhelper.data.ImportResult
import com.kaori.learnhelper.data.ImportStrategy
import com.kaori.learnhelper.data.Question
import com.kaori.learnhelper.data.QuestionType
import com.kaori.learnhelper.ui.AppUiState
import com.kaori.learnhelper.ui.components.AppTopBar
import com.kaori.learnhelper.ui.components.EmptyState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ImportScreen(
    repo: AppRepository,
    state: AppUiState,
    initialUri: Uri? = null,
    initialText: String? = null,
    onBack: () -> Unit,
    onRefreshGlobal: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(if (initialText != null) 1 else 0) }
    var previews by remember { mutableStateOf<List<ImportPreview>>(emptyList()) }
    var activePreview by remember { mutableStateOf<ImportPreview?>(null) }
    var bankName by remember { mutableStateOf("") }
    var strategy by remember { mutableStateOf(ImportStrategy.MERGE) }
    var busy by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var results by remember { mutableStateOf<List<ImportResult>>(emptyList()) }
    var clipboardText by remember { mutableStateOf(initialText.orEmpty()) }
    var importJob by remember { mutableStateOf<Job?>(null) }
    var editingQuestion by remember { mutableStateOf<Question?>(null) }
    var editingIndex by remember { mutableStateOf(-1) }
    var exportBankId by remember { mutableStateOf<String?>(null) }
    var exportFormat by remember { mutableStateOf(ImportExportManager.Format.JSON) }
    // AI generation
    var aiSourceText by remember { mutableStateOf("") }
    var aiPrompt by remember { mutableStateOf("") }
    var aiCount by remember { mutableStateOf("5") }
    var aiType by remember { mutableStateOf(QuestionType.SINGLE) }
    var aiDifficulty by remember { mutableStateOf(3) }
    var aiKp by remember { mutableStateOf("") }
    var aiPreview by remember { mutableStateOf<ImportPreview?>(null) }

    fun applyPreviewToState(preview: ImportPreview) {
        previews = previews + preview
        activePreview = preview
        if (bankName.isBlank()) bankName = preview.sourceName.substringBeforeLast('.').ifBlank { "导入题库" }
    }

    suspend fun importBytes(name: String, bytes: ByteArray, format: ImportExportManager.Format? = null) {
        busy = true; errorMessage = null
        runCatching {
            withContext(Dispatchers.IO) {
                repo.importExportManager.preview(name, bytes, format)
            }
        }.onSuccess { applyPreviewToState(it) }
            .onFailure { errorMessage = "解析失败: ${it.message}" }
        busy = false
    }

    LaunchedEffect(initialUri) {
        if (initialUri != null) runCatching {
            val bytes = repo.importExportManager.readUriBytes(initialUri)
            importBytes(repo.importExportManager.displayName(initialUri), bytes)
        }.onFailure { errorMessage = it.message }
    }
    LaunchedEffect(initialText) {
        if (!initialText.isNullOrBlank()) {
            clipboardText = initialText
            val preview = withContext(Dispatchers.IO) {
                repo.importExportManager.preview("剪贴板.txt", initialText.toByteArray(), ImportExportManager.Format.TXT)
            }
            applyPreviewToState(preview)
        }
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                busy = true; errorMessage = null
                for (uri in uris) {
                    runCatching {
                        val bytes = repo.importExportManager.readUriBytes(uri)
                        val name = repo.importExportManager.displayName(uri)
                        val preview = withContext(Dispatchers.IO) { repo.importExportManager.preview(name, bytes) }
                        applyPreviewToState(preview)
                    }.onFailure { errorMessage = "部分文件失败: ${it.message}" }
                }
                busy = false
            }
        }
    }
    val aiFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                busy = true; errorMessage = null
                runCatching {
                    val bytes = repo.importExportManager.readUriBytes(uri)
                    val name = repo.importExportManager.displayName(uri)
                    val fmt = repo.importExportManager.detectFormat(name, context.contentResolver.getType(uri))
                    val text = withContext(Dispatchers.IO) { repo.importExportManager.extractPlainText(bytes, fmt) }
                    aiSourceText = if (aiSourceText.isBlank()) text else aiSourceText + "\n\n" + text
                }.onFailure { errorMessage = "资料解析失败: ${it.message}" }
                busy = false
            }
        }
    }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val bankId = exportBankId
        if (uri != null && bankId != null) {
            scope.launch {
                runCatching {
                    val questions = repo.loadQuestions(bankId, includeArchived = true)
                    val bytes = withContext(Dispatchers.IO) {
                        repo.importExportManager.exportBytes(questions, exportFormat)
                    }
                    context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("无法写入")
                }.onSuccess { statusMessage = "已导出 ${exportFormat.name}" }
                    .onFailure { errorMessage = "导出失败: ${it.message}" }
            }
        }
    }

    Scaffold(topBar = { AppTopBar("题库导入 / 导出 / AI 生成", onBack = onBack) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("导入题库", "AI 生成题库", "导出题库").forEachIndexed { i, title ->
                    FilterChip(selected = tab == i, onClick = { tab = i }, label = { Text(title) })
                }
            }
            if (busy) Text("正在处理，请稍候...", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 16.dp))
            errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
            statusMessage?.let { Text(it, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }

            when (tab) {
                0 -> ImportTab(
                    previews = previews,
                    activePreview = activePreview,
                    bankName = bankName,
                    strategy = strategy,
                    busy = busy,
                    results = results,
                    onPickFiles = { filePicker.launch(arrayOf("application/json", "text/csv", "text/plain", "text/markdown", "application/pdf", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "image/*", "*/*")) },
                    onClipboardText = { clipboardText = it },
                    clipboardText = clipboardText,
                    onParseClipboard = {
                        scope.launch {
                            if (clipboardText.isBlank()) return@launch
                            busy = true; errorMessage = null
                            runCatching {
                                val p = withContext(Dispatchers.IO) {
                                    repo.importExportManager.preview("剪贴板.txt", clipboardText.toByteArray(), ImportExportManager.Format.TXT)
                                }
                                applyPreviewToState(p)
                            }.onFailure { errorMessage = it.message }
                            busy = false
                        }
                    },
                    onSelectPreview = { activePreview = it; if (bankName.isBlank()) bankName = it.sourceName.substringBeforeLast('.') },
                    onBankName = { bankName = it },
                    onStrategy = { strategy = it },
                    onEditQuestion = { index, q -> editingIndex = index; editingQuestion = q },
                    onDeleteQuestion = { index ->
                        val p = activePreview ?: return@ImportTab
                        val updated = p.copy(questions = p.questions.toMutableList().also { it.removeAt(index) })
                        activePreview = updated
                        previews = previews.map { if (it === p) updated else it }
                    },
                    onImport = {
                        val targets = previews.ifEmpty { listOfNotNull(activePreview) }
                        if (targets.isEmpty()) return@ImportTab
                        importJob = scope.launch {
                            busy = true; errorMessage = null; results = emptyList()
                            val newResults = mutableListOf<ImportResult>()
                            for ((index, p) in targets.withIndex()) {
                                runCatching {
                                    val name = if (targets.size == 1) bankName.ifBlank { p.sourceName } else p.sourceName.substringBeforeLast('.')
                                    repo.importExportManager.applyImport(p, strategy, name)
                                }.onSuccess { newResults += it }
                                    .onFailure { errorMessage = "第 ${index + 1} 个文件导入失败: ${it.message}" }
                                results = newResults.toList()
                            }
                            busy = false
                            previews = emptyList(); activePreview = null
                            statusMessage = "导入完成：新增 ${newResults.sumOf { it.added }}，更新 ${newResults.sumOf { it.updated }}，归档 ${newResults.sumOf { it.archived }}，跳过 ${newResults.sumOf { it.skipped }}"
                            onRefreshGlobal()
                        }
                    },
                    onCancelImport = { importJob?.cancel(); busy = false; statusMessage = "已取消导入" }
                )
                1 -> AiGenerateTab(
                    sourceText = aiSourceText,
                    prompt = aiPrompt,
                    count = aiCount,
                    type = aiType,
                    difficulty = aiDifficulty,
                    kpText = aiKp,
                    busy = busy,
                    preview = aiPreview,
                    bankName = bankName.ifBlank { "AI 生成题库" },
                    onSourceChange = { aiSourceText = it },
                    onPromptChange = { aiPrompt = it },
                    onCountChange = { aiCount = it.filter(Char::isDigit) },
                    onTypeChange = { aiType = it },
                    onDifficultyChange = { aiDifficulty = it },
                    onKpChange = { aiKp = it },
                    onPickFile = { aiFilePicker.launch(arrayOf("*/*")) },
                    onBankName = { bankName = it },
                    onGenerate = {
                        val config = repo.prefs.getConfigForTask("generate_bank")
                        if (config == null || config.apiKey.isBlank()) {
                            errorMessage = "请先在设置中配置大模型与 API Key"
                        } else if (aiSourceText.isBlank()) {
                            errorMessage = "请先输入资料文本或导入资料文件"
                        } else {
                            scope.launch {
                                busy = true; errorMessage = null
                                runCatching {
                                    val questions = withContext(Dispatchers.IO) {
                                        repo.aiTaskManager.generateQuestionsFromText(
                                            sourceText = aiSourceText,
                                            prompt = aiPrompt,
                                            count = (aiCount.toIntOrNull() ?: 5).coerceIn(1, 50),
                                            type = aiType,
                                            difficulty = aiDifficulty,
                                            knowledgePoints = aiKp.split(Regex("[,，;；\\s]+")).filter { it.isNotBlank() },
                                            config = config
                                        )
                                    }
                                    if (questions.isEmpty()) error("AI 没有返回通过校验的题目")
                                    aiPreview = ImportPreview("AI生成", "AI", questions, emptyList())
                                }.onFailure { errorMessage = "AI 生成失败: ${it.message}" }
                                busy = false
                            }
                        }
                    },
                    onSaveGenerated = {
                        val p = aiPreview ?: return@AiGenerateTab
                        scope.launch {
                            busy = true; errorMessage = null
                            runCatching {
                                repo.importBankFromQuestions(bankName.ifBlank { "AI 生成题库" }, p.questions, ImportStrategy.APPEND)
                            }.onSuccess {
                                statusMessage = "已保存 AI 生成题库"
                                aiPreview = null
                                onRefreshGlobal()
                            }.onFailure { errorMessage = it.message }
                            busy = false
                        }
                    }
                )
                else -> ExportTab(
                    banks = state.banks,
                    selectedBankId = exportBankId,
                    format = exportFormat,
                    onSelectBank = { exportBankId = it },
                    onFormat = { exportFormat = it },
                    onExport = {
                        val id = exportBankId
                        if (id == null) {
                            errorMessage = "请先选择题库"
                        } else {
                            val bank = state.banks.find { it.id == id }
                            val ext = exportFormat.extension
                            exportLauncher.launch("${(bank?.name ?: "题库").replace(Regex("""[\\/:*?"<>|\\s]+"""), "_")}.$ext")
                        }
                    }
                )
            }
        }
    }

    if (editingQuestion != null && editingIndex >= 0) {
        QuestionEditScreen(
            question = editingQuestion,
            onSave = { updated ->
                val p = activePreview
                if (p != null) {
                    val list = p.questions.toMutableList().also { it[editingIndex] = updated }
                    val updatedPreview = p.copy(questions = list)
                    activePreview = updatedPreview
                    previews = previews.map { if (it === p) updatedPreview else it }
                }
                editingQuestion = null
                editingIndex = -1
            },
            onBack = { editingQuestion = null; editingIndex = -1 }
        )
    }
}

@Composable
private fun ImportTab(
    previews: List<ImportPreview>,
    activePreview: ImportPreview?,
    bankName: String,
    strategy: ImportStrategy,
    busy: Boolean,
    results: List<ImportResult>,
    onPickFiles: () -> Unit,
    clipboardText: String,
    onClipboardText: (String) -> Unit,
    onParseClipboard: () -> Unit,
    onSelectPreview: (ImportPreview) -> Unit,
    onBankName: (String) -> Unit,
    onStrategy: (ImportStrategy) -> Unit,
    onEditQuestion: (Int, Question) -> Unit,
    onDeleteQuestion: (Int) -> Unit,
    onImport: () -> Unit,
    onCancelImport: () -> Unit
) {
    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onPickFiles, enabled = !busy, modifier = Modifier.weight(1f)) { Text("选择文件（可多选）") }
        }
        Text("支持 JSON、CSV、TSV、XLSX、DOCX、PDF、TXT、Markdown、APKG、图片 OCR", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(clipboardText, onClipboardText, label = { Text("剪贴板/文本题库导入") }, minLines = 2, maxLines = 4, modifier = Modifier.fillMaxWidth())
        OutlinedButton(onClick = onParseClipboard, enabled = clipboardText.isNotBlank() && !busy, modifier = Modifier.fillMaxWidth()) { Text("解析剪贴板文本") }
        if (previews.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                previews.forEach { p ->
                    FilterChip(selected = activePreview === p, onClick = { onSelectPreview(p) }, label = { Text("${p.sourceName.take(12)} (${p.questions.size})") })
                }
            }
            OutlinedTextField(bankName, onBankName, label = { Text("导入到题库名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf(
                    ImportStrategy.MERGE to "合并更新",
                    ImportStrategy.OVERWRITE to "覆盖缺失归档",
                    ImportStrategy.APPEND to "仅追加",
                    ImportStrategy.SKIP_DUPLICATES to "跳过重复"
                ).forEach { (s, label) ->
                    FilterChip(selected = strategy == s, onClick = { onStrategy(s) }, label = { Text(label) })
                }
            }
            activePreview?.let { p ->
                if (p.warnings.isNotEmpty() || p.errors.isNotEmpty()) {
                    Text((p.warnings + p.errors).joinToString("\n"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onImport, enabled = !busy, modifier = Modifier.weight(1f)) { Text("确认导入 ${previews.sumOf { it.questions.size }} 题") }
                    if (busy) OutlinedButton(onClick = onCancelImport) { Text("取消") }
                }
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(p.questions.size) { index ->
                        val q = p.questions[index]
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(10.dp)) {
                                Text("${index + 1}. ${q.question}", maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text("${q.typeLabel} · 答案 ${q.answer}" + if (q.difficulty != 3) " · 难度 ${q.difficulty}" else "", style = MaterialTheme.typography.labelSmall)
                                Row {
                                    TextButton(onClick = { onEditQuestion(index, q) }) { Text("编辑") }
                                    TextButton(onClick = { onDeleteQuestion(index) }) { Text("移除", color = MaterialTheme.colorScheme.error) }
                                }
                            }
                        }
                    }
                }
            } ?: EmptyState("请选择一个导入预览", modifier = Modifier.weight(1f))
        } else if (results.isNotEmpty()) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                results.forEach { r ->
                    Text("${r.bankName}: 新增 ${r.added}，更新 ${r.updated}，归档 ${r.archived}，跳过 ${r.skipped}", style = MaterialTheme.typography.bodySmall)
                }
            }
        } else {
            EmptyState("选择文件或粘贴文本开始导入", "解析后会先显示导入预览，确认后再写入数据库")
        }
    }
}

@Composable
private fun AiGenerateTab(
    sourceText: String,
    prompt: String,
    count: String,
    type: String,
    difficulty: Int,
    kpText: String,
    busy: Boolean,
    preview: ImportPreview?,
    bankName: String,
    onSourceChange: (String) -> Unit,
    onPromptChange: (String) -> Unit,
    onCountChange: (String) -> Unit,
    onTypeChange: (String) -> Unit,
    onDifficultyChange: (Int) -> Unit,
    onKpChange: (String) -> Unit,
    onPickFile: () -> Unit,
    onBankName: (String) -> Unit,
    onGenerate: () -> Unit,
    onSaveGenerated: () -> Unit
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(sourceText, onSourceChange, label = { Text("教材/笔记/资料文本") }, minLines = 6, maxLines = 12, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onPickFile, enabled = !busy, modifier = Modifier.weight(1f)) { Text("从文件提取文本") }
            OutlinedTextField(count, onCountChange, label = { Text("生成题量") }, singleLine = true, modifier = Modifier.weight(1f))
        }
        OutlinedTextField(prompt, onPromptChange, label = { Text("额外生成要求（可选）") }, modifier = Modifier.fillMaxWidth())
        Text("题型", style = MaterialTheme.typography.labelMedium)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            QuestionType.all.forEach { t -> FilterChip(selected = type == t, onClick = { onTypeChange(t) }, label = { Text(QuestionType.label(t)) }) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            (1..5).forEach { d -> FilterChip(selected = difficulty == d, onClick = { onDifficultyChange(d) }, label = { Text("难度$d") }) }
        }
        OutlinedTextField(kpText, onKpChange, label = { Text("指定知识点（逗号分隔）") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(bankName, onBankName, label = { Text("保存到题库名称") }, modifier = Modifier.fillMaxWidth())
        Button(onClick = onGenerate, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "生成中..." else "AI 生成题目预览") }
        preview?.let { p ->
            Text("生成预览（${p.questions.size} 题），请人工核对后保存", fontWeight = FontWeight.Bold)
            p.questions.forEachIndexed { i, q ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(10.dp)) {
                        Text("${i + 1}. ${q.question}", maxLines = 3, overflow = TextOverflow.Ellipsis)
                        q.options.forEach { (k, v) -> Text("$k. $v", style = MaterialTheme.typography.labelSmall) }
                        Text("答案：${q.answer} · ${q.typeLabel} · 难度 ${q.difficulty}", style = MaterialTheme.typography.labelSmall)
                        if (!q.explanation.isNullOrBlank()) Text("解析：${q.explanation}", style = MaterialTheme.typography.labelSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Button(onClick = onSaveGenerated, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("确认保存到题库") }
        }
        Text("非结构化资料由本地解析或 AI 辅助解析；识别失败时不会假装导入成功。AI 生成题目需人工审核，不会直接覆盖原题答案。", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ExportTab(
    banks: List<com.kaori.learnhelper.data.QuestionBank>,
    selectedBankId: String?,
    format: ImportExportManager.Format,
    onSelectBank: (String) -> Unit,
    onFormat: (ImportExportManager.Format) -> Unit,
    onExport: () -> Unit
) {
    var search by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("选择要导出的题库", fontWeight = FontWeight.Bold)
        OutlinedTextField(search, { search = it }, label = { Text("搜索题库") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            banks.filter { search.isBlank() || it.name.contains(search, true) }.forEach { b ->
                Card(onClick = { onSelectBank(b.id) }, colors = androidx.compose.material3.CardDefaults.cardColors(
                    containerColor = if (b.id == selectedBankId) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
                ), modifier = Modifier.fillMaxWidth()) {
                    Text("${b.name} (${b.questionCount})", modifier = Modifier.padding(10.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Text("导出格式", fontWeight = FontWeight.Bold)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ImportExportManager.Format.entries.filter { it != ImportExportManager.Format.IMAGE }.forEach { f ->
                FilterChip(selected = format == f, onClick = { onFormat(f) }, label = { Text(f.name) })
            }
        }
        Button(onClick = onExport, enabled = selectedBankId != null, modifier = Modifier.fillMaxWidth()) {
            Text("导出为 ${format.name}" + (selectedBankId?.let { id -> " · " + banks.find { it.id == id }?.name } ?: ""))
        }
        Text("导出 JSON 保留稳定 UUID、多标签、知识点、难度、题型专属数据；旧版 JSON 仍可导入。", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
