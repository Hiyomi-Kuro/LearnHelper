package com.kaori.learnhelper.ui.screen

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.unit.dp
import com.kaori.learnhelper.data.ChatMessage
import com.kaori.learnhelper.data.ImportExportManager
import com.kaori.learnhelper.data.Question
import com.kaori.learnhelper.data.QuizConfig
import com.kaori.learnhelper.data.QuizMode
import com.kaori.learnhelper.data.QuizResult
import com.kaori.learnhelper.data.QuizSummaryItem
import com.kaori.learnhelper.network.QwenApi
import com.kaori.learnhelper.ui.components.AppTopBar
import com.kaori.learnhelper.ui.components.ErrorBanner
import com.kaori.learnhelper.ui.components.LoadingState
import com.kaori.learnhelper.ui.components.formatDuration
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuizResultScreen(
    repo: com.kaori.learnhelper.data.AppRepository,
    qwenApi: QwenApi,
    summaryId: Long,
    onBack: () -> Unit,
    onPracticeWrong: (List<Question>) -> Unit,
    onRefreshGlobal: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var summary by remember { mutableStateOf<QuizSummaryItem?>(null) }
    var sessionQuestions by remember { mutableStateOf<List<Question>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var aiAnalysis by remember { mutableStateOf<String?>(null) }
    var streaming by remember { mutableStateOf("") }
    var analyzing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var exportError by remember { mutableStateOf<String?>(null) }

    suspend fun load() {
        loading = true
        val summaries = repo.getSummaries()
        summary = summaries.find { it.id == summaryId }
        aiAnalysis = summary?.aiAnalysis
        val sid = summary?.sessionId
        if (sid != null) {
            sessionQuestions = repo.loadSession(sid)?.questions ?: emptyList()
        }
        loading = false
    }
    LaunchedEffect(summaryId, repo) { load() }

    val jsonExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val s = summary ?: return@rememberLauncherForActivityResult
        if (uri != null) {
            scope.launch {
                runCatching {
                    val wrongQs = wrongQuestionList(summary, sessionQuestions)
                    val bytes = repo.importExportManager.exportBytes(wrongQs, ImportExportManager.Format.JSON)
                    context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("无法写入")
                }.onFailure { exportError = "导出失败: ${it.message}" }
                    .onSuccess { Toast.makeText(context, "已导出", Toast.LENGTH_SHORT).show() }
            }
        }
    }
    val pdfExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    val wrongQs = wrongQuestionList(summary, sessionQuestions)
                    if (wrongQs.isEmpty()) error("没有错题可导出 PDF")
                    val bytes = repo.importExportManager.exportBytes(wrongQs, ImportExportManager.Format.PDF)
                    context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("无法写入")
                }.onFailure { exportError = "导出失败: ${it.message}" }
                    .onSuccess { Toast.makeText(context, "PDF 已导出", Toast.LENGTH_SHORT).show() }
            }
        }
    }

    fun buildAnalysisPrompt(s: QuizSummaryItem): String = buildString {
        append("刷题结果：${s.totalCount} 题，对 ${s.correctCount}，错 ${s.wrongCount}，正确率 ${"%.0f".format(s.accuracy * 100)}%，用时 ${formatDuration((summary?.id ?: 0).let { 0 })}。\n")
        if (s.wrongDetails.isNotEmpty()) {
            append("错题：\n")
            s.wrongDetails.take(30).forEachIndexed { i, d ->
                append("${i + 1}. ${d.question}\n")
                d.options.entries.take(5).forEach { (k, v) -> append("  $k. $v\n") }
                append("  我选：${d.userAnswer}  正确：${d.correctAnswer}\n")
                if (!d.explanation.isNullOrBlank()) append("  解析：${d.explanation.take(300)}\n")
            }
        }
        if (s.wrongDetails.size > 30) append("（其余错题已省略）\n")
        append("\n请基于以上真实数据给出：1. 一句话总评；2. 薄弱知识点；3. 错误原因；4. 可执行的复习建议。")
    }

    fun analyze() {
        val s = summary ?: return
        if (analyzing) return
        val config = repo.prefs.getConfigForTask("result_analysis") ?: return
        if (config.apiKey.isBlank()) {
            error = "请先在设置中配置大模型 API Key"
            return
        }
        analyzing = true
        error = null
        streaming = ""
        scope.launch {
            try {
                val messages = listOf(
                    ChatMessage("system", repo.prefs.analysisSystemPrompt),
                    ChatMessage("user", buildAnalysisPrompt(s))
                )
                val sb = StringBuilder()
                qwenApi.chatStream(messages, config, repo.prefs.analysisPromptParams).collect { delta ->
                    sb.append(delta)
                    streaming = sb.toString()
                }
                qwenApi.lastUsage?.let { repo.prefs.addTokenUsage(config, it, "result_analysis") }
                aiAnalysis = sb.toString()
                repo.updateSummaryAnalysis(s.id, sb.toString())
                streaming = ""
            } catch (e: Exception) {
                error = e.message ?: "分析失败"
            } finally {
                analyzing = false
            }
        }
    }

    BackHandler { onBack() }

    if (loading) {
        LoadingState("加载结果...")
        return
    }
    val s = summary
    if (s == null) {
        Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text("未找到刷题记录")
            Button(onClick = onBack) { Text("返回") }
        }
        return
    }

    val dateStr = remember(s.timestamp) { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(s.timestamp)) }
    val wrongQs = wrongQuestionList(s, sessionQuestions)
    val accuracyColor = when {
        s.accuracy >= 0.8f -> Color(0xFF2E7D32)
        s.accuracy >= 0.6f -> Color(0xFFF57C00)
        else -> Color(0xFFC62828)
    }

    Scaffold(topBar = { AppTopBar("刷题结果", dateStr, onBack = onBack) }) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("${"%.1f".format(s.accuracy * 100)}%", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, color = accuracyColor)
                        Text("正确率", style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            ResultMetric("总计", s.totalCount.toString())
                            ResultMetric("正确", s.correctCount.toString())
                            ResultMetric("错误", s.wrongCount.toString())
                        }
                    }
                }
            }
            if (s.wrongDetails.isNotEmpty()) {
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { onPracticeWrong(wrongQs) }, enabled = wrongQs.isNotEmpty(), modifier = Modifier.weight(1f)) {
                            Text("错题重练")
                        }
                        OutlinedButton(onClick = { jsonExport.launch("错题_${s.id}.json") }, modifier = Modifier.weight(1f)) { Text("导出 JSON") }
                        OutlinedButton(onClick = { pdfExport.launch("错题_${s.id}.pdf") }, modifier = Modifier.weight(1f)) { Text("导出 PDF") }
                    }
                }
                items(s.wrongDetails.size) { index ->
                    val d = s.wrongDetails[index]
                    val question = wrongQs.getOrNull(index)
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Text("${index + 1}. ${d.question}", style = MaterialTheme.typography.bodyMedium)
                            Spacer(Modifier.height(4.dp))
                            d.options.entries.sortedBy { it.key }.forEach { (k, v) ->
                                val isCorrect = k in d.correctAnswer
                                val isUser = k in d.userAnswer
                                val color = when {
                                    isCorrect -> Color(0xFF2E7D32)
                                    isUser -> Color(0xFFC62828)
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                                Text(
                                    "$k. $v${if (isUser && !isCorrect) " [你的答案]" else ""}${if (isCorrect) " [正确]" else ""}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = color,
                                    fontWeight = if (isCorrect || isUser) FontWeight.Bold else FontWeight.Normal
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Text("你的答案：${d.userAnswer}  正确答案：${d.correctAnswer}", style = MaterialTheme.typography.bodySmall)
                            if (!d.explanation.isNullOrBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text("解析：${d.explanation}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (question != null) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = { onPracticeWrong(listOf(question)) }) { Text("单题重练") }
                                }
                            }
                        }
                    }
                }
            }
            item {
                Text("AI 学习分析", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            }
            item {
                val display = streaming.ifEmpty { aiAnalysis }
                if (display != null) {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            if (analyzing) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(6.dp))
                                    Text("AI 正在分析...", style = MaterialTheme.typography.bodySmall)
                                }
                            } else {
                                MarkdownText(display, style = MaterialTheme.typography.bodyMedium)
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { analyze() }, enabled = !analyzing) { Text("重新生成") }
                                OutlinedButton(onClick = {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    clipboard.setPrimaryClip(ClipData.newPlainText("AI 分析", display))
                                    Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
                                }) { Text("复制") }
                            }
                        }
                    }
                } else {
                    Button(onClick = { analyze() }, enabled = !analyzing, modifier = Modifier.fillMaxWidth()) { Text("生成 AI 学习分析") }
                }
            }
            if (error != null) item { ErrorBanner(error ?: "", onRetry = { analyze() }) }
            if (exportError != null) item { ErrorBanner(exportError ?: "") }
            item {
                OutlinedButton(onClick = {
                    scope.launch {
                        repo.deleteSummary(s.id)
                        onRefreshGlobal()
                        onBack()
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text("删除此记录", color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

@Composable
private fun ResultMetric(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}

private fun wrongQuestionList(summary: QuizSummaryItem?, sessionQuestions: List<Question>): List<Question> {
    if (summary == null) return emptyList()
    if (sessionQuestions.isNotEmpty()) {
        val wrongTexts = summary.wrongDetails.map { it.question }.toSet()
        val matched = sessionQuestions.filter { it.question in wrongTexts }
        if (matched.isNotEmpty()) return matched
    }
    return summary.wrongDetails.mapIndexed { index, d ->
        Question(
            tag = "错题",
            number = index + 1,
            question = d.question,
            options = d.options,
            answer = d.correctAnswer,
            explanation = d.explanation,
            type = if (d.correctAnswer.length > 1) "multi" else "single"
        )
    }
}
