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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kaori.learnhelper.data.AppRepository
import com.kaori.learnhelper.data.db.FlashcardEntity
import com.kaori.learnhelper.domain.FsrsRating
import com.kaori.learnhelper.ui.components.AppTopBar
import com.kaori.learnhelper.ui.components.EmptyState
import kotlinx.coroutines.launch

@Composable
fun FlashcardReviewScreen(
    repo: AppRepository,
    groupId: String?,
    onBack: () -> Unit,
    onRefreshGlobal: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var cards by remember { mutableStateOf<List<FlashcardEntity>>(emptyList()) }
    var index by remember { mutableIntStateOf(0) }
    var revealed by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var reviewedCount by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        val due = repo.getDueFlashcards().filter { groupId == null || it.groupId == groupId }
        cards = due.ifEmpty { repo.getFlashcards(groupId).filter { it.dueAt <= System.currentTimeMillis() || it.reps == 0 } }
        loading = false
    }

    BackHandler { onRefreshGlobal(); onBack() }

    Scaffold(topBar = { AppTopBar("闪卡复习", "剩余 ${(cards.size - index).coerceAtLeast(0)} 张", onBack = { onRefreshGlobal(); onBack() }) }) { padding ->
        if (loading) {
            EmptyState("加载中...", modifier = Modifier.padding(padding))
        } else if (index >= cards.size) {
            Column(Modifier.fillMaxSize().padding(padding).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Text("本轮复习完成", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(8.dp))
                Text("共复习 $reviewedCount 张闪卡", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(16.dp))
                Button(onClick = { onRefreshGlobal(); onBack() }) { Text("完成") }
            }
        } else {
            val card = cards[index]
            Column(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                LinearProgressIndicator(progress = { (index + 1f) / cards.size }, modifier = Modifier.fillMaxWidth())
                Text("${index + 1} / ${cards.size} · ${card.groupId}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Card(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.Center) {
                        Text("正面", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(8.dp))
                        MarkdownText(card.front, style = MaterialTheme.typography.titleMedium)
                        if (revealed) {
                            Spacer(Modifier.height(20.dp))
                            Text("背面", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.height(8.dp))
                            MarkdownText(card.back, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
                if (!revealed) {
                    Button(onClick = { revealed = true }, modifier = Modifier.fillMaxWidth()) { Text("显示答案") }
                } else {
                    val preview = remember(card.id) {
                        com.kaori.learnhelper.domain.FsrsScheduler.intervalPreview(
                            com.kaori.learnhelper.domain.FsrsCardState(
                                dueAt = card.dueAt, stability = card.stability, difficulty = card.difficulty,
                                elapsedDays = card.elapsedDays, scheduledDays = card.scheduledDays,
                                reps = card.reps, lapses = card.lapses, state = card.state,
                                lastReviewAt = card.lastReviewAt, lastRating = card.lastRating
                            ),
                            System.currentTimeMillis()
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FsrsRating.entries.forEach { rating ->
                            val days = preview[rating] ?: 0
                            Button(
                                onClick = {
                                    scope.launch {
                                        repo.reviewFlashcard(card.id, rating)
                                        reviewedCount++
                                        revealed = false
                                        index++
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 8.dp)
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(rating.label, fontWeight = FontWeight.Bold)
                                    Text(if (days <= 0) "<1天" else "${days}天", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                    TextButton(onClick = { index++; revealed = false }, modifier = Modifier.fillMaxWidth()) { Text("跳过这张") }
                }
            }
        }
    }
}
