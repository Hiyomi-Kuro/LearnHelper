package com.kaori.learnhelper.ui.screen

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kaori.learnhelper.data.AppRepository
import com.kaori.learnhelper.data.DueReviewItem
import com.kaori.learnhelper.domain.FsrsCardState
import com.kaori.learnhelper.domain.FsrsRating
import com.kaori.learnhelper.domain.FsrsScheduler
import com.kaori.learnhelper.ui.components.AppTopBar
import kotlinx.coroutines.launch
import java.time.LocalDate

@Composable
fun ReviewScreen(
    repo: AppRepository,
    onBack: () -> Unit,
    onRefreshGlobal: () -> Unit,
    onOpenAiChat: (Long) -> Unit
) {
    val scope = rememberCoroutineScope()
    var includeEarly by remember { mutableStateOf(false) }
    var items by remember { mutableStateOf<List<DueReviewItem>>(emptyList()) }
    var forecast by remember { mutableStateOf<List<Pair<LocalDate, Int>>>(emptyList()) }
    var index by remember { mutableIntStateOf(0) }
    var revealed by remember { mutableStateOf(false) }
    var reviewed by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }

    suspend fun reload() {
        loading = true
        val now = System.currentTimeMillis()
        items = if (includeEarly) repo.getAllReviewItems().sortedBy { it.schedule.dueAt }
        else repo.getDueReviews(now = now, limit = 200)
        forecast = repo.getReviewForecast(days = 7, now = now)
        index = 0
        revealed = false
        loading = false
    }
    LaunchedEffect(includeEarly) { reload() }

    BackHandler { onRefreshGlobal(); onBack() }

    Scaffold(topBar = { AppTopBar("智能复习 (FSRS)", "已复习 $reviewed · 剩余 ${(items.size - index).coerceAtLeast(0)}", onBack = { onRefreshGlobal(); onBack() }) }) { padding ->
        if (loading) {
            Text("加载中...", modifier = Modifier.padding(padding).padding(32.dp))
        } else if (index >= items.size) {
            Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(if (items.isEmpty()) "暂无到期复习题" else "本轮复习完成", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("已复习 $reviewed 题", color = MaterialTheme.colorScheme.onSurfaceVariant)
                FilterChip(selected = includeEarly, onClick = { includeEarly = !includeEarly }, label = { Text("包含未到期题目（提前复习）") })
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text("未来 7 天待复习预测", fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        val max = (forecast.maxOfOrNull { it.second } ?: 0).coerceAtLeast(1)
                        forecast.forEach { (date, count) ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(date.toString().takeLast(5), style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(52.dp))
                                Card(
                                    modifier = Modifier.height(18.dp).weight(count.toFloat() / max, fill = true).padding(end = 4.dp),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primary)
                                ) { Spacer(Modifier.fillMaxSize()) }
                                Text("$count", style = MaterialTheme.typography.labelSmall)
                            }
                            Spacer(Modifier.height(4.dp))
                        }
                    }
                }
            }
        } else {
            val item = items[index]
            val q = item.question
            val card = FsrsCardState(
                dueAt = item.schedule.dueAt,
                stability = item.schedule.stability,
                difficulty = item.schedule.difficulty,
                elapsedDays = item.schedule.elapsedDays,
                scheduledDays = item.schedule.scheduledDays,
                reps = item.schedule.reps,
                lapses = item.schedule.lapses,
                state = item.schedule.state,
                lastReviewAt = item.schedule.lastReviewAt,
                lastRating = item.schedule.lastRating
            )
            val preview = remember(item.schedule) { FsrsScheduler.intervalPreview(card, System.currentTimeMillis(), repo.prefs.desiredRetention) }
            Column(Modifier.fillMaxSize().padding(padding).padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("${index + 1} / ${items.size} · ${q.typeLabel}", modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    FilterChip(selected = includeEarly, onClick = { includeEarly = !includeEarly }, label = { Text("提前复习") })
                }
                Text(q.displayTag.ifBlank { "未分类" }, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(q.question, style = MaterialTheme.typography.bodyLarge)
                q.options.entries.sortedBy { it.key }.forEach { (k, v) ->
                    val correct = k in q.correctAnswerSet && revealed
                    Text("$k. $v", color = if (correct) Color(0xFF2E7D32) else MaterialTheme.colorScheme.onSurface, fontWeight = if (correct) FontWeight.Bold else FontWeight.Normal)
                }
                if (!revealed) {
                    Button(onClick = { revealed = true }, modifier = Modifier.fillMaxWidth()) { Text("显示答案") }
                } else {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                        Column(Modifier.padding(12.dp)) {
                            Text("答案：${q.answer}", fontWeight = FontWeight.Bold, color = Color(0xFF2E7D32))
                            if (!q.explanation.isNullOrBlank()) {
                                Spacer(Modifier.height(6.dp))
                                Text(q.explanation, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    Text("你的记忆反馈（决定下次复习间隔）：", style = MaterialTheme.typography.labelMedium)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FsrsRating.entries.forEach { rating ->
                            Button(
                                onClick = {
                                    scope.launch {
                                        repo.rateReviewQuestion(q.dbId, rating)
                                        reviewed++
                                        index++
                                        revealed = false
                                        onRefreshGlobal()
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 8.dp)
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(rating.label, style = MaterialTheme.typography.labelMedium)
                                    Text("${preview[rating] ?: 0}天", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                    OutlinedButton(onClick = { onOpenAiChat(q.dbId) }, modifier = Modifier.fillMaxWidth()) { Text("问 AI 解析这道题") }
                    TextButton(onClick = { index++; revealed = false }, modifier = Modifier.fillMaxWidth()) { Text("跳过") }
                }
            }
        }
    }
}

