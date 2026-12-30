package com.kaori.learnhelper.ui.screen

import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kaori.learnhelper.data.AppRepository
import com.kaori.learnhelper.data.ImportStrategy
import com.kaori.learnhelper.data.QuizConfig
import com.kaori.learnhelper.data.QuizFilter
import com.kaori.learnhelper.data.QuizMode
import com.kaori.learnhelper.data.db.QuizPresetEntity
import com.kaori.learnhelper.data.db.StudyProfileEntity
import com.kaori.learnhelper.ui.AppUiState
import com.kaori.learnhelper.ui.LearnViewModel
import com.kaori.learnhelper.ui.components.AppCard
import com.kaori.learnhelper.ui.components.AppTopBar
import com.kaori.learnhelper.ui.components.EmptyState
import com.kaori.learnhelper.ui.components.SectionTitle
import com.kaori.learnhelper.ui.components.StatTile
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    vm: LearnViewModel,
    state: AppUiState,
    onStartConfig: (QuizConfig) -> Unit,
    onResumeSession: (String) -> Unit,
    onOpenReview: () -> Unit,
    onStartReview: (QuizConfig) -> Unit
) {
    val repo = vm.repo
    val scope = rememberCoroutineScope()
    var showProfileMenu by remember { mutableStateOf(false) }
    var showCustomDialog by remember { mutableStateOf(false) }
    var showPresetDialog by remember { mutableStateOf(false) }
    var presets by remember { mutableStateOf<List<QuizPresetEntity>>(emptyList()) }
    var editPreset by remember { mutableStateOf<QuizPresetEntity?>(null) }
    var deletePreset by remember { mutableStateOf<QuizPresetEntity?>(null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(state.refreshKey) {
        presets = repo.getPresets()
    }

    Scaffold(
        topBar = {
            AppTopBar(
                title = "学习",
                subtitle = "本地优先 · 离线可用",
                actions = {
                    Column {
                        TextButton(onClick = { showProfileMenu = true }) {
                            val name = state.profiles.find { it.id == state.activeProfileId }?.name ?: "默认档案"
                            Text(name.take(8), maxLines = 1)
                        }
                        DropdownMenu(expanded = showProfileMenu, onDismissRequest = { showProfileMenu = false }) {
                            state.profiles.forEach { p ->
                                DropdownMenuItem(
                                    text = { Text(p.name + if (p.id == state.activeProfileId) " ✓" else "") },
                                    onClick = {
                                        showProfileMenu = false
                                        vm.switchProfile(p.id)
                                    }
                                )
                            }
                        }
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (state.error != null) {
                item { Text(state.error, color = MaterialTheme.colorScheme.error) }
            }
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatTile("今日答题", state.stats.todayAttempts.toString(), Modifier.weight(1f))
                    StatTile("待复习", state.dueCount.toString(), Modifier.weight(1f))
                    StatTile("正确率", "${"%.0f".format(state.stats.correctRate * 100)}%", Modifier.weight(1f))
                    StatTile("连续学习", "${state.stats.streakDays}天", Modifier.weight(1f))
                }
            }
            item {
                val goal = state.goals.firstOrNull()
                AppCard {
                    Column {
                        Text(
                            if (goal != null) "今日学习计划：${goal.goal.title.ifBlank { "每日目标" }}" else "尚未设置学习计划",
                            fontWeight = FontWeight.Bold
                        )
                        if (goal != null) {
                            Spacer(Modifier.height(6.dp))
                            val target = goal.goal.dailyQuestions.coerceAtLeast(1)
                            LinearProgressIndicator(
                                progress = { (goal.todayQuestions.toFloat() / target).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "刷题 ${goal.todayQuestions}/${goal.goal.dailyQuestions} · 复习 ${goal.todayReviews}/${goal.goal.dailyReviews} · 时长 ${goal.todayMinutes}/${goal.goal.dailyMinutes} 分钟" +
                                    (goal.daysUntilExam?.let { " · 距考试 ${it} 天" } ?: ""),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            Text(
                                "到「统计」页设置每日刷题、复习和考试日期",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
            if (state.unfinishedSessions.isNotEmpty()) {
                item { SectionTitle("继续未完成的刷题") }
                items(state.unfinishedSessions, key = { it.session.id }) { item ->
                    AppCard(onClick = { onResumeSession(item.session.id) }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(item.session.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "${QuizMode.label(item.session.mode)} · 进度 ${item.answered}/${item.total} · 正确 ${item.correct}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            TextButton(onClick = {
                                scope.launch {
                                    repo.deleteSession(item.session.id)
                                    vm.refresh()
                                }
                            }) { Text("删除", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }
            item { SectionTitle("快速开始") }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        QuickModeButton("顺序刷题", "按题库顺序", Modifier.weight(1f)) {
                            onStartConfig(QuizConfig(mode = QuizMode.SEQUENTIAL, random = false))
                        }
                        QuickModeButton("随机刷题", "重新打乱顺序", Modifier.weight(1f)) {
                            onStartConfig(QuizConfig(mode = QuizMode.RANDOM, random = true, strategy = "random"))
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        QuickModeButton("智能复习", "${state.dueCount} 题到期", Modifier.weight(1f)) {
                            onStartReview(QuizConfig(mode = QuizMode.SMART_REVIEW, strategy = "due"))
                        }
                        QuickModeButton("背诵模式", "直接看答案", Modifier.weight(1f)) {
                            onStartConfig(QuizConfig(mode = QuizMode.RECITE, random = false))
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        QuickModeButton("未做题", "${state.stats.unseenCount} 题", Modifier.weight(1f)) {
                            onStartConfig(QuizConfig(mode = QuizMode.UNSEEN, random = false))
                        }
                        QuickModeButton("薄弱题强化", "${state.stats.weakCount} 题", Modifier.weight(1f)) {
                            onStartConfig(QuizConfig(mode = QuizMode.WEAK_REINFORCE, strategy = "weak"))
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        QuickModeButton("高频错题", "按错误次数", Modifier.weight(1f)) {
                            onStartConfig(QuizConfig(mode = QuizMode.HIGH_FREQ_WRONG, strategy = "wrong_count"))
                        }
                        QuickModeButton("收藏题", "收藏题目复习", Modifier.weight(1f)) {
                            onStartConfig(QuizConfig(mode = QuizMode.BOOKMARK))
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        QuickModeButton("错题复习", "传统错题本", Modifier.weight(1f)) {
                            onStartConfig(QuizConfig(mode = QuizMode.WRONG_REVIEW))
                        }
                        QuickModeButton("每日挑战", "每日 10 题", Modifier.weight(1f)) {
                            onStartConfig(QuizConfig(mode = QuizMode.DAILY_CHALLENGE, random = true, strategy = "random"))
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        QuickModeButton("模拟考试", "计时 · 交卷评分", Modifier.weight(1f)) {
                            showCustomDialog = true
                        }
                        QuickModeButton("快速刷题", "随机 10 题", Modifier.weight(1f)) {
                            onStartConfig(QuizConfig(mode = QuizMode.QUICK, random = true, strategy = "random"))
                        }
                    }
                }
            }
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { showCustomDialog = true }, modifier = Modifier.weight(1f)) { Text("自定义刷题 / 组卷") }
                    OutlinedButton(onClick = { showPresetDialog = true }, modifier = Modifier.weight(1f)) { Text("刷题预设") }
                }
            }
            item { SectionTitle("我的预设") }
            if (presets.isEmpty()) {
                item {
                    Text(
                        "暂无预设，点击「刷题预设」或自定义刷题后保存",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                items(presets, key = { it.id }) { preset ->
                    AppCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(preset.name, fontWeight = FontWeight.Bold)
                                Text(
                                    QuizMode.label(preset.mode),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            TextButton(onClick = {
                                val cfg = repo.parsePresetConfig(preset)
                                onStartConfig(cfg)
                            }) { Text("开始") }
                        }
                    }
                }
            }
            item { SectionTitle("题库概览") }
            items(state.banks.take(5), key = { "bank_${it.id}" }) { bank ->
                AppCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(bank.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${bank.questionCount} 题" + if (bank.isBuiltin) " · 内置" else "", style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton(onClick = {
                            onStartConfig(QuizConfig(mode = QuizMode.SEQUENTIAL, filter = QuizFilter(bankIds = listOf(bank.id))))
                        }) { Text("刷题") }
                    }
                }
            }
        }
    }

    if (showCustomDialog) {
        CustomQuizDialog(
            repo = repo,
            banks = state.banks,
            initialExam = false,
            onDismiss = { showCustomDialog = false },
            onSavedPreset = {
                scope.launch { presets = repo.getPresets() }
            },
            onStart = {
                showCustomDialog = false
                onStartConfig(it)
            }
        )
    }
    if (showPresetDialog) {
        PresetManagerDialog(
            repo = repo,
            presets = presets,
            onDismiss = { showPresetDialog = false },
            onChanged = { scope.launch { presets = repo.getPresets() } },
            onStart = { preset -> onStartConfig(repo.parsePresetConfig(preset)) },
            onEdit = { editPreset = it; showPresetDialog = false }
        )
    }
    if (editPreset != null) {
        val preset = editPreset!!
        CustomQuizDialog(
            repo = repo,
            banks = state.banks,
            initialExam = preset.mode == QuizMode.MOCK_EXAM,
            initialConfig = repo.parsePresetConfig(preset),
            initialName = preset.name,
            onDismiss = { editPreset = null },
            onSavedPreset = { scope.launch { presets = repo.getPresets() } },
            onStart = {
                editPreset = null
                onStartConfig(it)
            }
        )
    }
    deletePreset?.let { preset ->
        AlertDialog(
            onDismissRequest = { deletePreset = null },
            title = { Text("删除预设") },
            text = { Text("确定删除「${preset.name}」？") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        repo.deletePreset(preset.id)
                        presets = repo.getPresets()
                    }
                    deletePreset = null
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deletePreset = null }) { Text("取消") } }
        )
    }
}

@Composable
private fun QuickModeButton(title: String, subtitle: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = modifier, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(12.dp)) {
            Text(title, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun PresetManagerDialog(
    repo: AppRepository,
    presets: List<QuizPresetEntity>,
    onDismiss: () -> Unit,
    onChanged: () -> Unit,
    onStart: (QuizPresetEntity) -> Unit,
    onEdit: (QuizPresetEntity) -> Unit
) {
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("刷题预设") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (presets.isEmpty()) Text("暂无预设")
                presets.forEach { p ->
                    AppCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(p.name, fontWeight = FontWeight.Bold)
                                Text(QuizMode.label(p.mode), style = MaterialTheme.typography.labelSmall)
                            }
                            TextButton(onClick = { onStart(p); onDismiss() }) { Text("开始") }
                            TextButton(onClick = {
                                scope.launch { repo.duplicatePreset(p.id); onChanged() }
                            }) { Text("复制") }
                            TextButton(onClick = { onEdit(p) }) { Text("编辑") }
                            TextButton(onClick = {
                                scope.launch { repo.deletePreset(p.id); onChanged() }
                            }) { Text("删除", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } }
    )
}

@Composable
fun CustomQuizDialog(
    repo: AppRepository,
    banks: List<com.kaori.learnhelper.data.QuestionBank>,
    initialExam: Boolean = false,
    initialConfig: QuizConfig? = null,
    initialName: String = "",
    onDismiss: () -> Unit,
    onSavedPreset: () -> Unit,
    onStart: (QuizConfig) -> Unit
) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(initialName) }
    var mode by remember { mutableStateOf(initialConfig?.mode ?: if (initialExam) QuizMode.MOCK_EXAM else QuizMode.CUSTOM) }
    var isExam by remember { mutableStateOf(initialExam || initialConfig?.isExam == true) }
    var bankFilter by remember { mutableStateOf("") }
    val selectedBanks = remember { mutableStateOf((initialConfig?.filter?.bankIds ?: emptyList()).toSet()) }
    var limit by remember { mutableStateOf((initialConfig?.filter?.limit ?: 20).toString()) }
    var duration by remember { mutableStateOf(((initialConfig?.durationLimitSec ?: 1800) / 60).toString()) }
    var passScore by remember { mutableStateOf((initialConfig?.passingScore ?: 60f).toString()) }
    var strategy by remember { mutableStateOf(initialConfig?.strategy ?: "random") }
    var typeFilter by remember { mutableStateOf((initialConfig?.filter?.types ?: emptyList()).toSet()) }
    var statusFilter by remember { mutableStateOf((initialConfig?.filter?.statuses ?: emptyList()).toSet()) }
    var onlyBookmarked by remember { mutableStateOf(initialConfig?.filter?.bookmarkedOnly ?: false) }
    var difficulty by remember { mutableStateOf((initialConfig?.filter?.difficulties?.firstOrNull() ?: 0).toString()) }
    var showAdvanced by remember { mutableStateOf(false) }
    var allTags by remember { mutableStateOf<List<String>>(emptyList()) }
    var selectedTags by remember { mutableStateOf((initialConfig?.filter?.tags ?: emptyList()).toSet()) }

    LaunchedEffect(Unit) {
        allTags = repo.loadAllQuestions().flatMap { it.allTags }.distinct().take(80)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isExam) "模拟考试组卷" else "自定义刷题") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("预设名称（可选）") }, singleLine = true)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(selected = isExam, onClick = { isExam = !isExam; if (isExam) mode = QuizMode.MOCK_EXAM }, label = { Text("模拟考试") })
                    Spacer(Modifier.height(4.dp))
                    FilterChip(selected = !isExam, onClick = { isExam = false; mode = QuizMode.CUSTOM }, label = { Text("普通自定义") })
                }
                OutlinedTextField(
                    value = bankFilter,
                    onValueChange = { bankFilter = it },
                    label = { Text("搜索并选择题库（不选=全部题库）") },
                    singleLine = true
                )
                val filteredBanks = banks.filter { bankFilter.isBlank() || it.name.contains(bankFilter, ignoreCase = true) }.take(30)
                Column(Modifier.height(140.dp).verticalScroll(rememberScrollState())) {
                    filteredBanks.forEach { b ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = b.id in selectedBanks.value,
                                onCheckedChange = { checked ->
                                    selectedBanks.value = if (checked) selectedBanks.value + b.id else selectedBanks.value - b.id
                                }
                            )
                            Text(b.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = limit,
                        onValueChange = { limit = it.filter(Char::isDigit) },
                        label = { Text("题量") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = difficulty,
                        onValueChange = { difficulty = it.filter(Char::isDigit).take(1) },
                        label = { Text("难度 0=不限") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                if (isExam) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = duration,
                            onValueChange = { duration = it.filter(Char::isDigit) },
                            label = { Text("时长（分钟）") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = passScore,
                            onValueChange = { passScore = it },
                            label = { Text("及格分数") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Text("抽题策略", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf("random" to "随机", "sequential" to "顺序", "weak" to "薄弱优先", "wrong_count" to "错题优先", "due" to "到期优先").forEach { (value, label) ->
                        FilterChip(selected = strategy == value, onClick = { strategy = value }, label = { Text(label) })
                    }
                }
                Text(
                    if (showAdvanced) "更多筛选 (收起)" else "更多筛选 (展开)",
                    modifier = Modifier.clickable { showAdvanced = !showAdvanced },
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelMedium
                )
                if (showAdvanced) {
                    Text("题型", style = MaterialTheme.typography.labelSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("single" to "单选", "multi" to "多选", "judge" to "判断", "fill" to "填空", "short" to "简答").forEach { (v, l) ->
                            FilterChip(
                                selected = v in typeFilter,
                                onClick = { typeFilter = if (v in typeFilter) typeFilter - v else typeFilter + v },
                                label = { Text(l) }
                            )
                        }
                    }
                    Text("状态", style = MaterialTheme.typography.labelSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("new" to "未做", "wrong" to "答错", "mastered" to "已掌握", "due" to "待复习").forEach { (v, l) ->
                            FilterChip(
                                selected = v in statusFilter,
                                onClick = { statusFilter = if (v in statusFilter) statusFilter - v else statusFilter + v },
                                label = { Text(l) }
                            )
                        }
                    }
                    FilterChip(selected = onlyBookmarked, onClick = { onlyBookmarked = !onlyBookmarked }, label = { Text("仅收藏题") })
                    if (allTags.isNotEmpty()) {
                        Text("标签/知识点（可多选）", style = MaterialTheme.typography.labelSmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            allTags.take(20).forEach { tag ->
                                FilterChip(
                                    selected = tag in selectedTags,
                                    onClick = { selectedTags = if (tag in selectedTags) selectedTags - tag else selectedTags + tag },
                                    label = { Text(tag.take(8)) }
                                )
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        val cfg = buildConfig(
                            mode, isExam, selectedBanks.value.toList(), limit.toIntOrNull() ?: 20,
                            strategy, typeFilter.toList(), statusFilter.toList(), onlyBookmarked,
                            difficulty.toIntOrNull() ?: 0, selectedTags.toList(),
                            if (isExam) (duration.toIntOrNull() ?: 30) * 60 else null,
                            passScore.toFloatOrNull()
                        )
                        scope.launch {
                            repo.savePreset(name.ifBlank { QuizMode.label(mode) }, mode, cfg)
                            onSavedPreset()
                        }
                    }) { Text("保存预设") }
                    Button(onClick = {
                        val cfg = buildConfig(
                            mode, isExam, selectedBanks.value.toList(), limit.toIntOrNull() ?: 20,
                            strategy, typeFilter.toList(), statusFilter.toList(), onlyBookmarked,
                            difficulty.toIntOrNull() ?: 0, selectedTags.toList(),
                            if (isExam) (duration.toIntOrNull() ?: 30) * 60 else null,
                            passScore.toFloatOrNull()
                        )
                        onStart(cfg)
                    }) { Text("开始") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

fun buildConfig(
    mode: String,
    isExam: Boolean,
    bankIds: List<String>,
    limit: Int,
    strategy: String,
    types: List<String>,
    statuses: List<String>,
    bookmarkedOnly: Boolean,
    difficulty: Int,
    tags: List<String>,
    durationSec: Int?,
    passingScore: Float?
): QuizConfig {
    return QuizConfig(
        mode = if (isExam) QuizMode.MOCK_EXAM else mode,
        random = strategy == "random",
        isExam = isExam,
        durationLimitSec = durationSec,
        passingScore = passingScore,
        strategy = strategy,
        filter = QuizFilter(
            bankIds = bankIds,
            tags = tags,
            types = types,
            statuses = statuses,
            bookmarkedOnly = bookmarkedOnly,
            difficulties = if (difficulty > 0) listOf(difficulty) else emptyList(),
            limit = limit
        ),
        shuffleOptions = false
    )
}
