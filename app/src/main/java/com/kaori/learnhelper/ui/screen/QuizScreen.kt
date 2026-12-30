package com.kaori.learnhelper.ui.screen

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.kaori.learnhelper.data.AnswerSubmissionResult
import com.kaori.learnhelper.data.AppRepository
import com.kaori.learnhelper.data.GradeResult
import com.kaori.learnhelper.data.OptionOrdering
import com.kaori.learnhelper.data.Question
import com.kaori.learnhelper.data.QuestionScoring
import com.kaori.learnhelper.data.QuestionType
import com.kaori.learnhelper.data.QuizConfig
import com.kaori.learnhelper.data.QuizMode
import com.kaori.learnhelper.data.SessionBundle
import com.kaori.learnhelper.data.SessionFinishResult
import com.kaori.learnhelper.data.db.QuizSessionQuestionEntity
import com.kaori.learnhelper.ui.QuizKeyBridge
import com.kaori.learnhelper.ui.components.AppTopBar
import com.kaori.learnhelper.ui.components.LoadingState
import com.kaori.learnhelper.ui.components.formatDuration
import com.kaori.learnhelper.util.TtsController
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuizScreen(
    repo: AppRepository,
    sessionId: String,
    onExit: () -> Unit,
    onFinished: (SessionFinishResult) -> Unit,
    onOpenAiChat: (Question) -> Unit,
    onOpenExternalAi: (Question, String) -> Unit,
    onEditQuestion: (Question) -> Unit,
    onSessionReplaced: (String) -> Unit,
    onRefreshGlobal: () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val prefs = repo.prefs
    var bundle by remember { mutableStateOf<SessionBundle?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var currentIndex by rememberSaveable(sessionId) { mutableIntStateOf(0) }
    var selectedAnswers by remember { mutableStateOf<Set<String>>(emptySet()) }
    var textAnswer by remember { mutableStateOf("") }
    var blankAnswers by remember { mutableStateOf(listOf<String>()) }
    var sortingOrder by remember { mutableStateOf(listOf<String>()) }
    var submitted by remember { mutableStateOf(false) }
    var gradeResult by remember { mutableStateOf<GradeResult?>(null) }
    var showAnswerCard by remember { mutableStateOf(false) }
    var showFinishDialog by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var showRestartDialog by remember { mutableStateOf(false) }
    var waitingSelfEval by remember { mutableStateOf(false) }
    var markingType by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    var questionStartAt by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var lastTickAt by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var showMarkMenu by remember { mutableStateOf(false) }
    var customExplanation by remember { mutableStateOf<String?>(null) }
    var isBookmarked by remember { mutableStateOf(false) }
    var isWrong by remember { mutableStateOf(false) }
    var autoSubmittedTimeout by remember { mutableStateOf(false) }

    val tts = remember { TtsController(context) }
    DisposableEffect(Unit) {
        onDispose { tts.shutdown(); QuizKeyBridge.active = false }
    }

    LaunchedEffect(sessionId) {
        try {
            val b = repo.loadSession(sessionId)
            if (b == null || b.questions.isEmpty()) {
                loadError = "无法加载刷题会话（题目可能已被删除）"
            } else {
                bundle = b
                currentIndex = b.session.currentIndex.coerceIn(0, b.questions.size - 1)
                questionStartAt = System.currentTimeMillis()
                if (b.config.isExam && b.session.status == "finished") {
                    repo.finishSession(sessionId)?.let { onFinished(it) }
                }
            }
        } catch (e: Exception) {
            loadError = e.message
        }
    }

    // Persist current index when navigating.
    LaunchedEffect(sessionId, currentIndex) {
        val b = bundle ?: return@LaunchedEffect
        repo.updateSessionPosition(sessionId, currentIndex, b.session.timeSpentMs)
    }

    val b = bundle
    if (b == null) {
        if (loadError != null) {
            Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(loadError ?: "加载失败", color = MaterialTheme.colorScheme.error)
                Spacer(Modifier.height(12.dp))
                Button(onClick = onExit) { Text("返回") }
            }
        } else LoadingState("加载刷题会话...")
        return
    }

    val questions = b.questions
    val safeIndex = currentIndex.coerceIn(0, questions.size - 1)
    val question = questions[safeIndex]
    var sessionItems by remember(b.session.id) { mutableStateOf(b.items) }
    val currentItem = sessionItems.firstOrNull { it.questionId == question.dbId }
    val isExam = b.config.isExam
    val isRecite = b.config.mode == QuizMode.RECITE
    val hideAnswer = isExam || b.config.hideAnswer
    val hideExplanation = isExam || b.config.hideExplanation
    val showAnswer = !hideAnswer && (submitted || isRecite)
    val showExplanation = !hideExplanation && showAnswer
    val options = question.effectiveOptions()
    val displayOptions = remember(question.dbId, b.session.id, options) {
        OptionOrdering.build(
            question,
            seed = (b.session.id + question.uuid).hashCode().toLong(),
            shuffle = prefs.shuffleOptions || b.config.shuffleOptions
        )
    }
    val answeredCount = sessionItems.count { it.submitted || !it.selectedAnswer.isNullOrBlank() }
    val correctCount = sessionItems.count { it.isCorrect == true }
    val wrongCount = sessionItems.count { it.isCorrect == false }
    val elapsedSessionMs = b.session.timeSpentMs
    val remainingSec = b.config.durationLimitSec?.let { limit ->
        (limit - (elapsedSessionMs / 1000L)).coerceAtLeast(0L)
    }
    val currentElapsedMs = System.currentTimeMillis() - questionStartAt

    // Restore existing answer for current question.
    LaunchedEffect(question.dbId, sessionId) {
        val item = sessionItems.firstOrNull { it.questionId == question.dbId }
        submitted = item?.submitted == true
        selectedAnswers = item?.selectedAnswer?.let { ans ->
            when (question.resolvedType) {
                QuestionType.SINGLE, QuestionType.MULTI, QuestionType.JUDGE, QuestionType.SHARED_OPTIONS, QuestionType.IMAGE ->
                    QuestionScoring.parseChoiceSet(ans)
                QuestionType.SORTING -> QuestionScoring.parseChoiceSet(ans).map { it }.toSet()
                else -> emptySet()
            }
        } ?: emptySet()
        textAnswer = if (question.resolvedType == QuestionType.SHORT || question.resolvedType == QuestionType.MATCHING) item?.selectedAnswer.orEmpty() else ""
        if (question.resolvedType == QuestionType.FILL || question.resolvedType == QuestionType.CLOZE) {
            val blanks = question.answer.split(";;", "\n").size.coerceAtLeast(1)
            val parts = item?.selectedAnswer?.split(";;", "\n") ?: emptyList()
            blankAnswers = List(blanks) { i -> parts.getOrElse(i) { "" } }
        }
        if (question.resolvedType == QuestionType.SORTING) {
            sortingOrder = item?.selectedAnswer?.let { ans -> options.keys.filter { it in QuestionScoring.parseChoiceSet(ans) } } ?: emptyList()
        }
        gradeResult = if (item?.submitted == true && item.isCorrect != null) {
            GradeResult(item.isCorrect == true, if (item.isCorrect == true) 1f else 0f, false, if (item.isCorrect == true) "正确" else "错误")
        } else null
        waitingSelfEval = false
        errorMessage = null
        questionStartAt = System.currentTimeMillis()
        lastTickAt = questionStartAt
        scope.launch {
            customExplanation = repo.getCustomExplanation(question.dbId)
            isBookmarked = repo.isBookmarked(question.dbId)
            isWrong = repo.database().wrongAnswerDao().exists(question.dbId)
        }
        if (prefs.ttsAutoRead) {
            tts.configure(prefs.ttsSpeed, prefs.ttsLanguage)
            tts.speak(buildTtsText(question, options, showAnswer))
        }
    }

    // Timer tick for total elapsed and exam countdown.
    LaunchedEffect(sessionId) {
        while (bundle != null) {
            delay(1000L)
            tick++
            val now = System.currentTimeMillis()
            val delta = now - lastTickAt
            lastTickAt = now
            val current = bundle ?: break
            val updatedSession = current.session.copy(timeSpentMs = current.session.timeSpentMs + delta.coerceAtLeast(0))
            bundle = current.copy(session = updatedSession)
            if (isExam && b.config.durationLimitSec != null) {
                val limitMs = b.config.durationLimitSec * 1000L
                if (updatedSession.timeSpentMs >= limitMs && !autoSubmittedTimeout) {
                    autoSubmittedTimeout = true
                    scope.launch {
                        val result = repo.finishSession(sessionId)
                        if (result != null) {
                            onRefreshGlobal()
                            onFinished(result)
                        }
                    }
                }
            }
        }
    }

    // Setup/restore immersive mode and key bridge.
    DisposableEffect(prefs.immersiveQuiz, isExam, b.session.id) {
        val window = (context as? android.app.Activity)?.window
        if (window != null && prefs.immersiveQuiz) {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            WindowInsetsControllerCompat(window, view).apply {
                hide(WindowInsetsCompat.Type.systemBars())
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
        QuizKeyBridge.active = true
        onDispose {
            if (window != null && prefs.immersiveQuiz) {
                WindowCompat.setDecorFitsSystemWindows(window, true)
                WindowInsetsControllerCompat(window, view).show(WindowInsetsCompat.Type.systemBars())
            }
            QuizKeyBridge.active = false
            QuizKeyBridge.onPrev = null
            QuizKeyBridge.onNext = null
        }
    }
    QuizKeyBridge.onPrev = { if (safeIndex > 0) currentIndex = safeIndex - 1 }
    QuizKeyBridge.onNext = { if (safeIndex < questions.size - 1) currentIndex = safeIndex + 1 }

    fun currentAnswerString(): String = when (question.resolvedType) {
        QuestionType.FILL, QuestionType.CLOZE -> blankAnswers.joinToString(";;")
        QuestionType.SORTING -> sortingOrder.joinToString(">")
        QuestionType.SHORT, QuestionType.MATCHING -> textAnswer
        else -> selectedAnswers.sorted().joinToString("")
    }

    fun updateItem(transform: (QuizSessionQuestionEntity) -> QuizSessionQuestionEntity) {
        sessionItems = sessionItems.map { if (it.questionId == question.dbId) transform(it) else it }
    }

    fun doSubmit(manualCorrect: Boolean? = null) {
        val answer = currentAnswerString()
        if (answer.isBlank() || submitted) return
        if (!isExam && question.isSubjective && manualCorrect == null) {
            waitingSelfEval = true
            return
        }
        scope.launch {
            try {
                errorMessage = null
                val elapsed = System.currentTimeMillis() - questionStartAt
                if (isExam) {
                    repo.saveExamSelection(sessionId, question.dbId, answer)
                    updateItem { it.copy(selectedAnswer = answer) }
                    selectedAnswers = QuestionScoring.parseChoiceSet(answer)
                    return@launch
                }
                val result: AnswerSubmissionResult? = repo.submitPracticeAnswer(
                    sessionId = sessionId,
                    questionId = question.dbId,
                    userAnswer = answer,
                    elapsedMs = elapsed,
                    manualCorrect = manualCorrect
                )
                if (result != null) {
                    gradeResult = result.grade
                    submitted = true
                    waitingSelfEval = false
                    updateItem {
                        it.copy(
                            selectedAnswer = answer,
                            submitted = true,
                            isCorrect = result.grade.correct,
                            elapsedMs = elapsed,
                            answeredAt = System.currentTimeMillis(),
                            scoreAwarded = result.grade.scorePercent * question.score,
                            attempts = it.attempts + 1
                        )
                    }
                    if (!result.grade.correct) isWrong = true
                    if (prefs.autoAdvance && result.grade.correct && safeIndex < questions.size - 1 && !question.isSubjective) {
                        delay(prefs.autoAdvanceDelayMs.coerceIn(300L, 5000L))
                        if (bundle != null && safeIndex < questions.size - 1) {
                            currentIndex = safeIndex + 1
                        }
                    }
                }
            } catch (e: Exception) {
                errorMessage = e.message ?: "提交失败"
            }
        }
    }

    fun goNext() {
        if (safeIndex < questions.size - 1) {
            currentIndex = safeIndex + 1
        } else {
            showFinishDialog = true
        }
    }

    fun finishNow() {
        scope.launch {
            val result = repo.finishSession(sessionId)
            if (result != null) {
                onRefreshGlobal()
                onFinished(result)
            } else {
                errorMessage = "交卷失败"
            }
        }
    }

    fun speakCurrent() {
        tts.configure(prefs.ttsSpeed, prefs.ttsLanguage)
        tts.speak(buildTtsText(question, options, showAnswer))
    }

    BackHandler {
        scope.launch {
            repo.updateSessionPosition(sessionId, safeIndex, elapsedSessionMs)
            onExit()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(b.session.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (isExam) {
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    "倒计时 ${remainingSec?.let { formatDuration(it * 1000) } ?: "--:--"}",
                                    color = if ((remainingSec ?: 9999) < 300) Color(0xFFD32F2F) else MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        Text(
                            "第 ${safeIndex + 1}/${questions.size} 题 · 已答 $answeredCount · 对 $correctCount 错 $wrongCount · ${formatDuration(elapsedSessionMs)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = {
                        scope.launch {
                            repo.updateSessionPosition(sessionId, safeIndex, elapsedSessionMs)
                            onExit()
                        }
                    }) { Icon(Icons.Default.Close, "退出（保留会话）") }
                },
                actions = {
                    if (!isExam) {
                        TextButton(onClick = { showAnswerCard = true }) { Text("答题卡") }
                    } else {
                        TextButton(onClick = { showAnswerCard = true }) { Text("答题卡") }
                    }
                    IconButton(onClick = { speakCurrent() }) { Text("🔊", fontSize = 18.sp) }
                    Box {
                        IconButton(onClick = { showMenu = true }) { Icon(Icons.Default.MoreVert, "更多") }
                        DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                            DropdownMenuItem(text = { Text("标记当前题") }, onClick = { showMenu = false; showMarkMenu = true })
                            if (!isExam) {
                                DropdownMenuItem(text = { Text(if (isBookmarked) "取消收藏" else "收藏题目") }, onClick = {
                                    showMenu = false
                                    scope.launch { isBookmarked = repo.toggleBookmark(question.dbId) }
                                })
                                DropdownMenuItem(text = { Text("编辑题目") }, onClick = { showMenu = false; onEditQuestion(question) })
                                DropdownMenuItem(text = { Text("删除题目") }, onClick = { showMenu = false; showDeleteDialog = true })
                            }
                            DropdownMenuItem(text = { Text("重新开始本次刷题") }, onClick = { showMenu = false; showRestartDialog = true })
                            DropdownMenuItem(text = { Text("立即交卷/查看结果") }, onClick = { showMenu = false; showFinishDialog = true })
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .pointerInput(prefs.gestureNav, safeIndex, questions.size) {
                    if (prefs.gestureNav) {
                        var totalDrag = 0f
                        detectHorizontalDragGestures(
                            onDragStart = { totalDrag = 0f },
                            onDragEnd = {
                                if (totalDrag > 120f && safeIndex > 0) currentIndex = safeIndex - 1
                                else if (totalDrag < -120f && safeIndex < questions.size - 1) currentIndex = safeIndex + 1
                            }
                        ) { _, dragAmount -> totalDrag += dragAmount }
                    }
                }
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            LinearProgressIndicator(
                progress = { if (questions.isEmpty()) 0f else (safeIndex + 1).toFloat() / questions.size },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
            if (errorMessage != null) {
                Text(errorMessage ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(6.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    if (prefs.showTagInQuiz && question.displayTag.isNotBlank()) {
                        Text(question.displayTag, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    if (prefs.showNumberInQuiz) {
                        Text(question.title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Text(question.typeLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
                if (question.difficulty != 3) {
                    Spacer(Modifier.width(6.dp))
                    Text("难度${question.difficulty}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (question.groupId != null && !question.sharedStem().isNullOrBlank()) {
                Spacer(Modifier.height(8.dp))
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                    Text(question.sharedStem().orEmpty(), modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                question.question,
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = (18f * prefs.questionFontScale).coerceIn(12f, 34f).sp),
                lineHeight = (26f * prefs.questionFontScale * prefs.lineSpacingScale).coerceIn(16f, 60f).sp
            )
            val media = question.mediaList()
            if (media.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                media.forEach { uri ->
                    QuestionImage(context, uri)
                }
            }
            Spacer(Modifier.height(12.dp))

            when (question.resolvedType) {
                QuestionType.FILL, QuestionType.CLOZE -> {
                    val blanks = question.answer.split(";;", "\n").size.coerceAtLeast(1)
                    if (blankAnswers.size != blanks) blankAnswers = List(blanks) { blankAnswers.getOrElse(it) { "" } }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        blankAnswers.forEachIndexed { index, value ->
                            OutlinedTextField(
                                value = value,
                                onValueChange = { newValue ->
                                    blankAnswers = blankAnswers.toMutableList().also { it[index] = newValue }
                                },
                                label = { Text("第 ${index + 1} 空") },
                                enabled = !submitted && !isExam,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                    if (!submitted && !isExam) {
                        Spacer(Modifier.height(10.dp))
                        Button(onClick = { doSubmit() }, enabled = blankAnswers.any { it.isNotBlank() }, modifier = Modifier.fillMaxWidth()) { Text("提交答案") }
                    }
                }
                QuestionType.SORTING -> {
                    Text("按正确顺序依次点击选项：", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    options.entries.sortedBy { it.key }.forEach { (key, value) ->
                        val order = sortingOrder.indexOf(key)
                        OutlinedCard(
                            onClick = {
                                if (!submitted && !isExam) {
                                    sortingOrder = if (key in sortingOrder) sortingOrder - key else sortingOrder + key
                                }
                            },
                            modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                            colors = CardDefaults.outlinedCardColors(
                                containerColor = if (order >= 0) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface
                            )
                        ) {
                            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (order >= 0) {
                                    Text("${order + 1}. ", fontWeight = FontWeight.Bold)
                                } else {
                                    Text("$key. ", fontWeight = FontWeight.Bold)
                                }
                                Text(value, modifier = Modifier.weight(1f))
                            }
                        }
                    }
                    if (sortingOrder.isNotEmpty() && !submitted && !isExam) {
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { sortingOrder = emptyList() }) { Text("清空顺序") }
                            Button(onClick = { doSubmit() }, modifier = Modifier.weight(1f)) { Text("提交答案") }
                        }
                    }
                }
                QuestionType.SHORT, QuestionType.MATCHING -> {
                    OutlinedTextField(
                        value = textAnswer,
                        onValueChange = { textAnswer = it },
                        label = { Text(if (question.resolvedType == QuestionType.MATCHING) "配对结果（如 A-1,B-2）" else "作答内容") },
                        enabled = !submitted && !isExam,
                        minLines = 3,
                        maxLines = 8,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (!submitted && !isExam) {
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = { doSubmit() }, enabled = textAnswer.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text("提交答案") }
                    }
                }
                else -> {
                    if (options.isEmpty()) {
                        OutlinedTextField(
                            value = textAnswer,
                            onValueChange = { textAnswer = it },
                            label = { Text("请作答") },
                            enabled = !submitted && !isExam,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (!submitted && !isExam) {
                            Spacer(Modifier.height(8.dp))
                            Button(onClick = { doSubmit() }, enabled = textAnswer.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text("提交答案") }
                        }
                    } else {
                        val choiceType = when {
                            question.resolvedType == QuestionType.JUDGE -> QuestionType.JUDGE
                            question.resolvedType == QuestionType.MULTI || (question.resolvedType == QuestionType.CASE && question.answer.length > 1) -> QuestionType.MULTI
                            else -> QuestionType.SINGLE
                        }
                        displayOptions.forEach { displayOption ->
                            val originalKey = displayOption.originalKey
                            val isSelected = originalKey in selectedAnswers
                            val isCorrectOption = originalKey in question.correctAnswerSet
                            val cardColor = when {
                                isRecite && isCorrectOption -> Color(0xFF4CAF50).copy(alpha = 0.16f)
                                isRecite -> MaterialTheme.colorScheme.surfaceVariant
                                isExam -> if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
                                showAnswer && isCorrectOption -> Color(0xFF4CAF50).copy(alpha = 0.16f)
                                showAnswer && isSelected && !isCorrectOption -> Color(0xFFF44336).copy(alpha = 0.16f)
                                !showAnswer && isSelected -> MaterialTheme.colorScheme.primaryContainer
                                else -> MaterialTheme.colorScheme.surfaceVariant
                            }
                            val borderColor = when {
                                isExam && isSelected -> MaterialTheme.colorScheme.primary
                                isRecite && isCorrectOption -> Color(0xFF4CAF50)
                                showAnswer && isCorrectOption -> Color(0xFF4CAF50)
                                showAnswer && isSelected && !isCorrectOption -> Color(0xFFF44336)
                                !showAnswer && isSelected -> MaterialTheme.colorScheme.primary
                                else -> MaterialTheme.colorScheme.outlineVariant
                            }
                            OutlinedCard(
                                onClick = {
                                    if (isRecite) return@OutlinedCard
                                    if (isExam) {
                                        val answer = when (choiceType) {
                                            QuestionType.MULTI -> {
                                                val newSet = if (isSelected) selectedAnswers - originalKey else selectedAnswers + originalKey
                                                selectedAnswers = newSet
                                                newSet.sorted().joinToString("")
                                            }
                                            else -> {
                                                selectedAnswers = setOf(originalKey)
                                                originalKey
                                            }
                                        }
                                        updateItem { it.copy(selectedAnswer = answer) }
                                        scope.launch { repo.saveExamSelection(sessionId, question.dbId, answer) }
                                    } else if (!submitted) {
                                        if (choiceType == QuestionType.MULTI) {
                                            selectedAnswers = if (isSelected) selectedAnswers - originalKey else selectedAnswers + originalKey
                                        } else {
                                            selectedAnswers = setOf(originalKey)
                                            if (prefs.autoSubmitSingle) doSubmit()
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                colors = CardDefaults.outlinedCardColors(containerColor = cardColor),
                                border = BorderStroke(if (isSelected || (showAnswer && isCorrectOption)) 2.dp else 1.dp, borderColor)
                            ) {
                                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        "${displayOption.displayLabel}.",
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.width(28.dp)
                                    )
                                    Text(
                                        displayOption.text,
                                        modifier = Modifier.weight(1f),
                                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = (16f * prefs.optionFontScale).coerceIn(11f, 30f).sp)
                                    )
                                    if (showAnswer && isCorrectOption) {
                                        Text(" ✓", color = Color(0xFF2E7D32), fontWeight = FontWeight.Bold)
                                    } else if (showAnswer && isSelected && !isCorrectOption) {
                                        Text(" ✗", color = Color(0xFFC62828), fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                        if (!isExam && !submitted && choiceType != QuestionType.SINGLE && selectedAnswers.isNotEmpty() && !isRecite) {
                            Spacer(Modifier.height(8.dp))
                            Button(onClick = { doSubmit() }, modifier = Modifier.fillMaxWidth()) {
                                Text("确认答案（已选 ${selectedAnswers.sorted().joinToString("")}）")
                            }
                        }
                    }
                }
            }

            // Manual self-assessment for subjective questions.
            if (waitingSelfEval && !isExam) {
                Spacer(Modifier.height(10.dp))
                Text("简答题请对照参考答案自评：", style = MaterialTheme.typography.bodySmall)
                if (!question.answer.isBlank() && !hideAnswer) {
                    Text("参考答案：${question.answer}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { doSubmit(true) }, modifier = Modifier.weight(1f)) { Text("自评正确") }
                    OutlinedButton(onClick = { doSubmit(false) }, modifier = Modifier.weight(1f)) { Text("自评错误") }
                }
            }

            // Mark buttons.
            if (!isRecite) {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("difficult" to "疑难", "uncertain" to "不确定", "guessed" to "猜对").forEach { (mark, label) ->
                        FilterChip(
                            selected = currentItem?.markType == mark,
                            onClick = {
                                scope.launch {
                                    repo.toggleMark(sessionId, question.dbId, mark)
                                    val newType = if (currentItem?.markType == mark) null else mark
                                    updateItem { it.copy(markType = newType, isMarked = newType != null) }
                                }
                            },
                            label = { Text(label) }
                        )
                    }
                }
            }

            // Result and explanation.
            if (showAnswer) {
                Spacer(Modifier.height(10.dp))
                HorizontalDivider()
                Spacer(Modifier.height(8.dp))
                val correctStr = question.answer
                if (isRecite) {
                    Text("答案：$correctStr", color = Color(0xFF2E7D32), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                } else {
                    val g = gradeResult
                    val isCorrect = g?.correct ?: (submitted && currentItem?.isCorrect == true)
                    Text(
                        if (isCorrect) "回答正确" + (g?.detail?.takeIf { it.isNotBlank() }?.let { "（$it）" } ?: "") else "回答错误，正确答案：$correctStr",
                        color = if (isCorrect) Color(0xFF2E7D32) else Color(0xFFC62828),
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleMedium
                    )
                    if (question.resolvedType == QuestionType.SHORT) {
                        Text("参考答案：$correctStr", style = MaterialTheme.typography.bodyMedium)
                    }
                    if (isWrong) {
                        Text("已加入错题本", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    // FSRS rating for smart review mode
                    if (b.config.mode == QuizMode.SMART_REVIEW && !isExam) {
                        Spacer(Modifier.height(8.dp))
                        Text("本次记忆反馈（FSRS）：", style = MaterialTheme.typography.labelMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            listOf(
                                com.kaori.learnhelper.domain.FsrsRating.AGAIN to "忘记",
                                com.kaori.learnhelper.domain.FsrsRating.HARD to "困难",
                                com.kaori.learnhelper.domain.FsrsRating.GOOD to "良好",
                                com.kaori.learnhelper.domain.FsrsRating.EASY to "简单"
                            ).forEach { (rating, label) ->
                                OutlinedButton(onClick = {
                                    scope.launch {
                                        repo.rateReviewQuestion(question.dbId, rating)
                                        onRefreshGlobal()
                                        goNext()
                                    }
                                }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) { Text(label) }
                            }
                        }
                    }
                }
                if (showExplanation && !question.explanationText.isNullOrBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text("解析", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    Text(
                        question.explanationText,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = (15f * prefs.explanationFontScale).coerceIn(11f, 30f).sp,
                            lineHeight = (22f * prefs.explanationFontScale * prefs.lineSpacingScale).sp
                        )
                    )
                }
                if (!isExam && !customExplanation.isNullOrBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text("AI 解析", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    MarkdownText(
                        text = customExplanation ?: "",
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = (15f * prefs.explanationFontScale).sp)
                    )
                }
                if (!isExam) {
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { onOpenAiChat(question) }, modifier = Modifier.weight(1f)) { Text("AI 答疑") }
                        OutlinedButton(onClick = { onOpenExternalAi(question, currentAnswerString()) }, modifier = Modifier.weight(1f)) { Text("问外部 AI") }
                    }
                    if (prefs.volumeKeysNav) {
                        Text("已启用音量键翻题", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            // Navigation.
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { if (safeIndex > 0) currentIndex = safeIndex - 1 },
                    enabled = safeIndex > 0,
                    modifier = Modifier.weight(1f)
                ) { Text("上一题") }
                Button(
                    onClick = {
                        if (!submitted && !isExam && currentAnswerString().isNotBlank() && prefs.autoSubmitSingle && !question.isSubjective) {
                            doSubmit()
                        } else {
                            goNext()
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) { Text(if (safeIndex == questions.size - 1) "完成/交卷" else "下一题") }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = { showFinishDialog = true }, modifier = Modifier.fillMaxWidth()) {
                Text(if (isExam) "交卷并评分" else "结束本次刷题")
            }
            Spacer(Modifier.height(32.dp))
        }
    }

    if (showAnswerCard) {
        AnswerCardDialog(
            questions = questions,
            items = sessionItems,
            currentIndex = safeIndex,
            isExam = isExam,
            onJump = { showAnswerCard = false; currentIndex = it },
            onDismiss = { showAnswerCard = false }
        )
    }
    if (showMarkMenu) {
        AlertDialog(
            onDismissRequest = { showMarkMenu = false },
            title = { Text("标记题目") },
            text = { Text("选择标记类型，便于后续筛选复习") },
            confirmButton = {
                TextButton(onClick = {
                    showMarkMenu = false
                    scope.launch {
                        repo.toggleMark(sessionId, question.dbId, "difficult")
                        updateItem { it.copy(markType = "difficult", isMarked = true) }
                    }
                }) { Text("疑难") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        showMarkMenu = false
                        scope.launch {
                            repo.toggleMark(sessionId, question.dbId, "uncertain")
                            updateItem { it.copy(markType = "uncertain", isMarked = true) }
                        }
                    }) { Text("不确定") }
                    TextButton(onClick = { showMarkMenu = false }) { Text("取消") }
                }
            }
        )
    }
    if (showFinishDialog) {
        val unanswered = questions.size - sessionItems.count { it.submitted || !it.selectedAnswer.isNullOrBlank() }
        AlertDialog(
            onDismissRequest = { showFinishDialog = false },
            title = { Text(if (isExam) "确认交卷" else "结束刷题") },
            text = {
                Text(
                    "共 ${questions.size} 题，已答 ${questions.size - unanswered} 题，未答 $unanswered 题。" +
                        if (unanswered > 0 && isExam) "\n\n未作答题目将按错误计分。" else "\n\n确定结束并保存本次记录？"
                )
            },
            confirmButton = {
                TextButton(onClick = { showFinishDialog = false; finishNow() }) { Text(if (isExam) "交卷" else "查看结果") }
            },
            dismissButton = { TextButton(onClick = { showFinishDialog = false }) { Text("继续答题") } }
        )
    }
    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text("删除题目") },
            text = { Text("将题目移入回收站，关联的错题、笔记和聊天记录不会立即永久删除。确定继续？") },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteDialog = false
                    scope.launch {
                        repo.deleteQuestion(question.dbId, permanent = false)
                        onRefreshGlobal()
                        val remaining = questions.filterNot { it.dbId == question.dbId }
                        if (remaining.isEmpty()) onExit() else {
                            // Keep current session list consistent for this screen.
                            bundle = bundle?.copy(
                                questions = remaining,
                                items = sessionItems.filterNot { it.questionId == question.dbId }
                            )
                            currentIndex = safeIndex.coerceAtMost(remaining.size - 1)
                        }
                    }
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { showDeleteDialog = false }) { Text("取消") } }
        )
    }
    if (showRestartDialog) {
        AlertDialog(
            onDismissRequest = { showRestartDialog = false },
            title = { Text("重新开始") },
            text = { Text("将创建一个相同配置的新会话，当前会话保留在历史中但不再继续。") },
            confirmButton = {
                TextButton(onClick = {
                    showRestartDialog = false
                    scope.launch {
                        val newBundle = repo.createSession(
                            b.session.name + " 重开",
                            b.config,
                            b.questions
                        )
                        if (newBundle != null) {
                            repo.setSessionStatus(sessionId, "finished")
                            onSessionReplaced(newBundle.session.id)
                        }
                    }
                }) { Text("重新开始") }
            },
            dismissButton = { TextButton(onClick = { showRestartDialog = false }) { Text("取消") } }
        )
    }
}

private fun buildTtsText(question: Question, options: Map<String, String>, showAnswer: Boolean): String {
    return buildString {
        append(question.question).append("。")
        options.entries.sortedBy { it.key }.forEach { (k, v) -> append("$k，$v。") }
        if (showAnswer) {
            append("答案：${question.answer}。")
            if (!question.explanationText.isNullOrBlank()) append("解析：${question.explanationText}")
        }
    }
}

@Composable
private fun QuestionImage(context: Context, uriString: String) {
    val bitmap = remember(uriString) {
        runCatching {
            val input = if (uriString.startsWith("content://") || uriString.startsWith("file://")) {
                context.contentResolver.openInputStream(Uri.parse(uriString))
            } else {
                java.io.File(uriString).inputStream()
            }
            input?.use { BitmapFactory.decodeStream(it) }
        }.getOrNull()
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = "题目图片",
            modifier = Modifier.fillMaxWidth().height((bitmap.height.toFloat() / bitmap.width * 220).coerceIn(120f, 420f).dp)
        )
    } else {
        Text("图片：$uriString", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun AnswerCardDialog(
    questions: List<Question>,
    items: List<QuizSessionQuestionEntity>,
    currentIndex: Int,
    isExam: Boolean,
    onJump: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    var jumpInput by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("答题卡") },
        text = {
            Column {
                Text(
                    "已答 ${items.count { it.submitted || !it.selectedAnswer.isNullOrBlank() }}/${questions.size}",
                    style = MaterialTheme.typography.bodySmall
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = jumpInput,
                        onValueChange = { jumpInput = it.filter(Char::isDigit) },
                        label = { Text("题号跳转") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(onClick = {
                        val idx = (jumpInput.toIntOrNull() ?: return@Button) - 1
                        if (idx in questions.indices) onJump(idx)
                    }) { Text("跳转") }
                }
                Spacer(Modifier.height(8.dp))
                LazyColumn(modifier = Modifier.height(320.dp)) {
                    items(questions.chunked(6).withIndex().toList().size) { rowIdx ->
                        val row = questions.chunked(6)[rowIdx]
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            row.forEachIndexed { colIdx, q ->
                                val index = rowIdx * 6 + colIdx
                                val item = items.firstOrNull { it.questionId == q.dbId }
                                val answered = item?.submitted == true || !item?.selectedAnswer.isNullOrBlank()
                                val color = when {
                                    index == currentIndex -> MaterialTheme.colorScheme.primary
                                    item?.isCorrect == true && !isExam -> Color(0xFF2E7D32)
                                    item?.isCorrect == false && !isExam -> Color(0xFFC62828)
                                    answered -> MaterialTheme.colorScheme.secondary
                                    item?.isMarked == true -> Color(0xFFF9A825)
                                    else -> MaterialTheme.colorScheme.surfaceVariant
                                }
                                Card(
                                    onClick = { onJump(index) },
                                    colors = CardDefaults.cardColors(containerColor = color),
                                    modifier = Modifier.weight(1f).height(42.dp)
                                ) {
                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        Text("${index + 1}", color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                            }
                            repeat(6 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } }
    )
}
