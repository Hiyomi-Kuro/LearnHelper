package com.kaori.learnhelper.ui.screen

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.width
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
import com.kaori.learnhelper.data.AppRepository
import com.kaori.learnhelper.data.QuizFilter
import com.kaori.learnhelper.data.StudyPlanProgress
import com.kaori.learnhelper.data.StudyStats
import com.kaori.learnhelper.data.db.StudyGoalEntity
import com.kaori.learnhelper.data.db.StudyProfileEntity
import com.kaori.learnhelper.ui.AppUiState
import com.kaori.learnhelper.ui.LearnViewModel
import com.kaori.learnhelper.ui.components.AppCard
import com.kaori.learnhelper.ui.components.AppTopBar
import com.kaori.learnhelper.ui.components.SectionTitle
import com.kaori.learnhelper.ui.components.StatTile
import com.kaori.learnhelper.ui.components.formatDuration
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.ZoneId
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

@Composable
fun StatsScreen(
    vm: LearnViewModel,
    state: AppUiState,
    onRefreshGlobal: () -> Unit
) {
    val repo = vm.repo
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var range by remember { mutableStateOf("all") }
    var customFrom by remember { mutableStateOf("") }
    var customTo by remember { mutableStateOf("") }
    var bankFilter by remember { mutableStateOf<String?>(null) }
    var stats by remember { mutableStateOf<StudyStats>(state.stats) }
    var goals by remember { mutableStateOf<List<StudyPlanProgress>>(state.goals) }
    var profiles by remember { mutableStateOf(state.profiles) }
    var showProfileDialog by remember { mutableStateOf(false) }
    var profileEdit by remember { mutableStateOf<StudyProfileEntity?>(null) }
    var profileName by remember { mutableStateOf("") }
    var profileExamName by remember { mutableStateOf("") }
    var profileExamDate by remember { mutableStateOf("") }
    var showGoalDialog by remember { mutableStateOf(false) }
    var goalEdit by remember { mutableStateOf<StudyGoalEntity?>(null) }
    var goalTitle by remember { mutableStateOf("") }
    var goalQuestions by remember { mutableStateOf("20") }
    var goalReviews by remember { mutableStateOf("30") }
    var goalMinutes by remember { mutableStateOf("30") }
    var goalExamDate by remember { mutableStateOf("") }
    var showBankMenu by remember { mutableStateOf(false) }
    var aiReport by remember { mutableStateOf<String?>(null) }
    var reportLoading by remember { mutableStateOf(false) }
    var reportError by remember { mutableStateOf<String?>(null) }
    val reportPrefs = remember { context.getSharedPreferences("ai_reports", android.content.Context.MODE_PRIVATE) }
    fun periodKey() = "${state.activeProfileId}_${range}_${bankFilter.orEmpty()}"

    suspend fun reload() {
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val (from, to) = when (range) {
            "7" -> now - 6 * 86400_000L to now
            "30" -> now - 29 * 86400_000L to now
            "today" -> {
                val start = LocalDate.now().atStartOfDay(zone).toInstant().toEpochMilli(); start to now
            }
            "custom" -> {
                val f = runCatching { LocalDate.parse(customFrom).atStartOfDay(zone).toInstant().toEpochMilli() }.getOrNull()
                val t = runCatching { LocalDate.parse(customTo).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1 }.getOrNull()
                f to t
            }
            else -> null to null
        }
        val filter = bankFilter?.let { QuizFilter(bankIds = listOf(it)) }
        stats = repo.getStudyStats(from = from, to = to, filter = filter, now = now)
        goals = repo.getStudyPlanProgress()
        profiles = repo.getProfiles()
        aiReport = reportPrefs.getString(periodKey(), null)
    }
    LaunchedEffect(state.activeProfileId, state.refreshKey, range, bankFilter, customFrom, customTo) { reload() }

    Scaffold(topBar = { AppTopBar("学习统计") }) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("all" to "全部", "today" to "今日", "7" to "近7日", "30" to "近30日", "custom" to "自定义").forEach { (k, l) ->
                        FilterChip(selected = range == k, onClick = { range = k }, label = { Text(l) })
                    }
                    TextButton(onClick = { showBankMenu = true }) {
                        Text("题库：" + (state.banks.find { it.id == bankFilter }?.name?.take(10) ?: "全部"))
                    }
                }
                if (range == "custom") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(customFrom, { customFrom = it }, label = { Text("开始 yyyy-MM-dd") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(customTo, { customTo = it }, label = { Text("结束 yyyy-MM-dd") }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                }
            }
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatTile("累计答题", stats.totalAttempts.toString(), Modifier.weight(1f))
                    StatTile("不同题目", stats.distinctQuestions.toString(), Modifier.weight(1f))
                    StatTile("正确率", "${"%.1f".format(stats.correctRate * 100)}%", Modifier.weight(1f))
                }
            }
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatTile("首次正确率", "${"%.1f".format(stats.firstCorrectRate * 100)}%", Modifier.weight(1f))
                    StatTile("平均耗时", "${stats.avgDurationMs / 1000}秒", Modifier.weight(1f))
                    StatTile("连续学习", "${stats.streakDays}天", Modifier.weight(1f))
                }
            }
            item {
                AppCard {
                    Column {
                        Text("题库覆盖与掌握情况", fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(6.dp))
                        Text("覆盖率 ${"%.1f".format(stats.coverage * 100)}% · 未做 ${stats.unseenCount} · 已掌握 ${stats.masteredCount} · 薄弱 ${stats.weakCount} · 待复习 ${stats.dueCount}")
                        Spacer(Modifier.height(6.dp))
                        androidx.compose.material3.LinearProgressIndicator(
                            progress = { stats.coverage.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
            item { SectionTitle("学习热力图（最近一年）") }
            item {
                Heatmap(stats.heatmap, Modifier.fillMaxWidth().height(96.dp))
            }
            item { SectionTitle("近 30 日正确率与学习量") }
            item {
                TrendChart(stats, Modifier.fillMaxWidth().height(120.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("今日 ${stats.todayAttempts} 题", style = MaterialTheme.typography.labelSmall)
                    Text("近7日 ${stats.last7Attempts} 题", style = MaterialTheme.typography.labelSmall)
                    Text("近30日 ${stats.last30Attempts} 题", style = MaterialTheme.typography.labelSmall)
                    Text("总时长 ${formatDuration(stats.totalDurationMs)}", style = MaterialTheme.typography.labelSmall)
                }
            }
            item {
                AppCard {
                    Column {
                        Text("智能复习完成情况", fontWeight = FontWeight.Bold)
                        Text("近 30 日完成复习 ${stats.reviewCompleted30d} 次 · 当前待复习 ${stats.dueCount} 题", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (stats.topWrongQuestions.isNotEmpty()) {
                item { SectionTitle("高频错题 TOP") }
                items(stats.topWrongQuestions, key = { "tw_${it.first}" }) { (qid, count) ->
                    AppCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("题目 #$qid · 错误 $count 次", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            TextButton(onClick = { scope.launch { vm.repo.logSync("stats", "top wrong $qid"); onRefreshGlobal() } }) { Text("查看记录") }
                        }
                    }
                }
            }
            if (stats.knowledgeMastery.isNotEmpty()) {
                item { SectionTitle("知识点/标签掌握度") }
                items(stats.knowledgeMastery.take(20), key = { "kp_${it.knowledgePoint}" }) { kp ->
                    AppCard {
                        Column {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(kp.knowledgePoint, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.weight(1f))
                                Text("${kp.mastered}/${kp.total} 掌握", style = MaterialTheme.typography.labelSmall)
                            }
                            Text("正确率 ${"%.0f".format(kp.accuracy * 100)}%", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            androidx.compose.material3.LinearProgressIndicator(
                                progress = { if (kp.total == 0) 0f else kp.mastered.toFloat() / kp.total },
                                modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                            )
                        }
                    }
                }
            }
            if (stats.examTrend.isNotEmpty()) {
                item { SectionTitle("模拟考试成绩趋势") }
                items(stats.examTrend.takeLast(10).reversed(), key = { "exam_${it.timestamp}" }) { point ->
                    AppCard {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(point.timestamp)))
                            Text("${"%.1f".format(point.score)} / ${"%.1f".format(point.maxScore)}", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
            item {
                SectionTitle("学习计划与目标", trailing = {
                    TextButton(onClick = {
                        goalEdit = null; goalTitle = ""; goalQuestions = "20"; goalReviews = "30"; goalMinutes = "30"; goalExamDate = ""
                        showGoalDialog = true
                    }) { Text("添加") }
                })
            }
            if (goals.isEmpty()) {
                item { Text("尚未设置每日目标和考试日期", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
            } else {
                items(goals, key = { "goal_${it.goal.id}" }) { plan ->
                    AppCard {
                        Column {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(plan.goal.title.ifBlank { "每日学习目标" }, fontWeight = FontWeight.Bold)
                                Row {
                                    TextButton(onClick = {
                                        goalEdit = plan.goal
                                        goalTitle = plan.goal.title
                                        goalQuestions = plan.goal.dailyQuestions.toString()
                                        goalReviews = plan.goal.dailyReviews.toString()
                                        goalMinutes = plan.goal.dailyMinutes.toString()
                                        goalExamDate = plan.goal.examDate?.let {
                                            LocalDate.ofInstant(java.time.Instant.ofEpochMilli(it), ZoneId.systemDefault()).toString()
                                        }.orEmpty()
                                        showGoalDialog = true
                                    }) { Text("编辑") }
                                    TextButton(onClick = {
                                        scope.launch { repo.deleteGoal(plan.goal.id); reload(); onRefreshGlobal() }
                                    }) { Text("删除", color = MaterialTheme.colorScheme.error) }
                                }
                            }
                            Text("今日刷题 ${plan.todayQuestions}/${plan.goal.dailyQuestions} · 复习 ${plan.todayReviews}/${plan.goal.dailyReviews} · 时长 ${plan.todayMinutes}/${plan.goal.dailyMinutes} 分钟")
                            if (plan.daysUntilExam != null) {
                                Text("距考试 ${plan.daysUntilExam} 天 · 剩余题量 ${plan.remainingQuestions} · 建议每日 ${plan.suggestedDailyQuestions} 题", style = MaterialTheme.typography.bodySmall)
                            } else {
                                Text("剩余题量 ${plan.remainingQuestions} · 建议每日 ${plan.suggestedDailyQuestions} 题", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
            item {
                SectionTitle("AI 学习报告", trailing = {
                    TextButton(onClick = {
                        scope.launch {
                            reportLoading = true
                            reportError = null
                            try {
                                val config = repo.prefs.getConfigForTask("period_report") ?: error("请先配置大模型")
                                val s = stats
                                val prompt = buildString {
                                    append("学习统计周期：$range，题库：${bankFilter ?: "全部"}\n")
                                    append("累计答题 ${s.totalAttempts}，不同题目 ${s.distinctQuestions}，正确率 ${"%.1f".format(s.correctRate * 100)}%，首次正确率 ${"%.1f".format(s.firstCorrectRate * 100)}%，平均耗时 ${s.avgDurationMs / 1000} 秒，连续学习 ${s.streakDays} 天，覆盖率 ${"%.1f".format(s.coverage * 100)}%。\n")
                                    append("未做 ${s.unseenCount}，已掌握 ${s.masteredCount}，薄弱 ${s.weakCount}，待复习 ${s.dueCount}，近30日复习 ${s.reviewCompleted30d} 次。\n")
                                    append("高频错题：${s.topWrongQuestions.take(10).joinToString { "题目#${it.first} 错${it.second}次" }}\n")
                                    append("薄弱知识点：${s.knowledgeMastery.sortedBy { it.accuracy }.take(10).joinToString { "${it.knowledgePoint}(${it.mastered}/${it.total})" }}\n")
                                    append("请给出本周学习报告：总体评价、薄弱知识点、高频错误原因、个性化复习建议、下一周期目标。不得编造未提供的统计。")
                                }
                                val (text, usage) = vm.qwenApi.complete(
                                    listOf(
                                        com.kaori.learnhelper.data.ChatMessage("system", repo.prefs.analysisSystemPrompt),
                                        com.kaori.learnhelper.data.ChatMessage("user", prompt)
                                    ),
                                    config,
                                    sessionId = "ses_lh_report_${state.activeProfileId}"
                                )
                                usage?.let { repo.prefs.addTokenUsage(config, it, "period_report") }
                                aiReport = text
                                reportPrefs.edit().putString(periodKey(), text).apply()
                            } catch (e: Exception) {
                                reportError = e.message
                            } finally {
                                reportLoading = false
                            }
                        }
                    }, enabled = !reportLoading) { Text(if (reportLoading) "生成中..." else "生成报告") }
                })
            }
            item {
                if (reportError != null) Text(reportError ?: "", color = MaterialTheme.colorScheme.error)
                if (aiReport != null) AppCard {
                    Column {
                        MarkdownText(aiReport ?: "", style = MaterialTheme.typography.bodyMedium)
                    }
                } else {
                    Text("基于真实统计数据生成日/周/月/自定义周期学习报告，不上传完整题库。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item {
                SectionTitle("学习档案", trailing = {
                    TextButton(onClick = {
                        profileEdit = null; profileName = ""; profileExamName = ""; profileExamDate = ""; showProfileDialog = true
                    }) { Text("新建") }
                })
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    profiles.forEach { profile ->
                        FilterChip(
                            selected = profile.id == state.activeProfileId,
                            onClick = { vm.switchProfile(profile.id) },
                            label = { Text(profile.name) }
                        )
                    }
                }
                profiles.filter { it.id == state.activeProfileId }.forEach { p ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            profileEdit = p; profileName = p.name; profileExamName = p.examName.orEmpty()
                            profileExamDate = p.examDate?.let { LocalDate.ofInstant(java.time.Instant.ofEpochMilli(it), ZoneId.systemDefault()).toString() }.orEmpty()
                            showProfileDialog = true
                        }) { Text("编辑当前档案") }
                        if (p.id != "default") TextButton(onClick = {
                            scope.launch { repo.deleteProfile(p.id); reload(); onRefreshGlobal() }
                        }) { Text("删除", color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        }
    }

    if (showBankMenu) {
        AlertDialog(
            onDismissRequest = { showBankMenu = false },
            title = { Text("按题库筛选统计") },
            text = {
                Column(Modifier.height(300.dp).verticalScroll(rememberScrollState())) {
                    TextButton(onClick = { bankFilter = null; showBankMenu = false }, modifier = Modifier.fillMaxWidth()) { Text("全部题库") }
                    state.banks.forEach { b ->
                        TextButton(onClick = { bankFilter = b.id; showBankMenu = false }, modifier = Modifier.fillMaxWidth()) {
                            Text(b.name, maxLines = 1)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showBankMenu = false }) { Text("关闭") } }
        )
    }

    if (showGoalDialog) {
        AlertDialog(
            onDismissRequest = { showGoalDialog = false },
            title = { Text(if (goalEdit == null) "添加学习目标" else "编辑学习目标") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(goalTitle, { goalTitle = it }, label = { Text("目标名称") }, singleLine = true)
                    OutlinedTextField(goalQuestions, { goalQuestions = it.filter(Char::isDigit) }, label = { Text("每日刷题数") }, singleLine = true)
                    OutlinedTextField(goalReviews, { goalReviews = it.filter(Char::isDigit) }, label = { Text("每日复习数") }, singleLine = true)
                    OutlinedTextField(goalMinutes, { goalMinutes = it.filter(Char::isDigit) }, label = { Text("每日学习分钟") }, singleLine = true)
                    OutlinedTextField(goalExamDate, { goalExamDate = it }, label = { Text("考试日期 yyyy-MM-dd（可选）") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val examMs = runCatching {
                        LocalDate.parse(goalExamDate.trim()).plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() - 1
                    }.getOrNull()
                    scope.launch {
                        val base = goalEdit
                        repo.saveGoal(
                            StudyGoalEntity(
                                id = base?.id ?: UUID.randomUUID().toString(),
                                profileId = state.activeProfileId,
                                title = goalTitle.trim(),
                                dailyQuestions = goalQuestions.toIntOrNull() ?: 0,
                                dailyReviews = goalReviews.toIntOrNull() ?: 0,
                                dailyMinutes = goalMinutes.toIntOrNull() ?: 0,
                                examDate = examMs,
                                active = true,
                                createdAt = base?.createdAt ?: System.currentTimeMillis()
                            )
                        )
                        showGoalDialog = false
                        reload(); onRefreshGlobal()
                    }
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { showGoalDialog = false }) { Text("取消") } }
        )
    }

    if (showProfileDialog) {
        AlertDialog(
            onDismissRequest = { showProfileDialog = false },
            title = { Text(if (profileEdit == null) "新建学习档案" else "编辑学习档案") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(profileName, { profileName = it }, label = { Text("档案名称") }, singleLine = true)
                    OutlinedTextField(profileExamName, { profileExamName = it }, label = { Text("考试名称") }, singleLine = true)
                    OutlinedTextField(profileExamDate, { profileExamDate = it }, label = { Text("考试日期 yyyy-MM-dd") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (profileName.isBlank()) return@TextButton
                    val examMs = runCatching {
                        LocalDate.parse(profileExamDate.trim()).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    }.getOrNull()
                    scope.launch {
                        val base = profileEdit
                        repo.saveProfile(
                            StudyProfileEntity(
                                id = base?.id ?: UUID.randomUUID().toString(),
                                name = profileName.trim(),
                                examName = profileExamName.trim().ifBlank { null },
                                examDate = examMs,
                                isDefault = base?.isDefault ?: false,
                                createdAt = base?.createdAt ?: System.currentTimeMillis()
                            )
                        )
                        showProfileDialog = false
                        reload(); onRefreshGlobal()
                    }
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { showProfileDialog = false }) { Text("取消") } }
        )
    }
}

@Composable
private fun Heatmap(values: Map<String, Int>, modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.primary
    val empty = MaterialTheme.colorScheme.surfaceVariant
    val maxVal = (values.values.maxOrNull() ?: 1).coerceAtLeast(1)
    Canvas(modifier = modifier) {
        val days = 365
        val cols = 53
        val rows = 7
        val gap = 2f
        val cellW = (size.width - gap * (cols - 1)) / cols
        val cellH = (size.height - gap * (rows - 1)) / rows
        val today = LocalDate.now()
        for (i in 0 until days) {
            val date = today.minusDays((days - 1 - i).toLong())
            val count = values[date.toString()] ?: 0
            val col = i / 7
            val row = i % 7
            if (col >= cols) continue
            val x = col * (cellW + gap)
            val y = row * (cellH + gap)
            val alpha = if (count == 0) 1f else (0.25f + 0.75f * (count.toFloat() / maxVal)).coerceIn(0.25f, 1f)
            drawRoundRect(
                color = if (count == 0) empty else color.copy(alpha = alpha),
                topLeft = androidx.compose.ui.geometry.Offset(x, y),
                size = androidx.compose.ui.geometry.Size(cellW, cellH),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(2f, 2f)
            )
        }
    }
}

@Composable
private fun TrendChart(stats: StudyStats, modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.primary
    val wrongColor = Color(0xFFC62828)
    Canvas(modifier = modifier) {
        val list = stats.dailyTrend
        if (list.isEmpty()) return@Canvas
        val maxAttempts = (list.maxOfOrNull { it.attempts } ?: 1).coerceAtLeast(1)
        val barW = size.width / list.size
        list.forEachIndexed { i, day ->
            val barH = size.height * (day.attempts.toFloat() / maxAttempts)
            val x = i * barW + barW * 0.15f
            drawRect(
                color = color.copy(alpha = 0.35f),
                topLeft = androidx.compose.ui.geometry.Offset(x, size.height - barH),
                size = androidx.compose.ui.geometry.Size(barW * 0.7f, barH)
            )
            val correctH = size.height * (day.correct.toFloat() / maxAttempts)
            drawRect(
                color = color,
                topLeft = androidx.compose.ui.geometry.Offset(x, size.height - correctH),
                size = androidx.compose.ui.geometry.Size(barW * 0.7f, correctH)
            )
        }
    }
}
