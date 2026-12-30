package com.kaori.learnhelper.ui.screen

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.google.gson.GsonBuilder
import com.kaori.learnhelper.data.Question
import com.kaori.learnhelper.data.QuestionType
import com.kaori.learnhelper.data.QuestionValidator
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuestionEditScreen(
    question: Question?,
    onSave: (Question) -> Unit,
    onBack: () -> Unit
) {
    val isNew = question == null
    var tag by remember { mutableStateOf(question?.displayTag ?: "") }
    var number by remember { mutableStateOf(question?.number?.toString() ?: "") }
    var questionText by remember { mutableStateOf(question?.question ?: "") }
    var type by remember { mutableStateOf(question?.resolvedType ?: QuestionType.SINGLE) }
    var answer by remember { mutableStateOf(question?.answer ?: "") }
    var explanation by remember { mutableStateOf(question?.explanationText ?: "") }
    var options by remember {
        mutableStateOf(question?.options?.entries?.sortedBy { it.key }?.map { it.key to it.value } ?: listOf("A" to "", "B" to ""))
    }
    var difficulty by remember { mutableStateOf(question?.difficulty ?: 3) }
    var tagsText by remember { mutableStateOf(question?.tags?.joinToString(",").orEmpty()) }
    var kpText by remember { mutableStateOf(question?.knowledgePoints?.joinToString(",").orEmpty()) }
    var source by remember { mutableStateOf(question?.source.orEmpty()) }
    var reference by remember { mutableStateOf(question?.reference.orEmpty()) }
    var score by remember { mutableStateOf(question?.score?.toString() ?: "1.0") }
    var groupId by remember { mutableStateOf(question?.groupId.orEmpty()) }
    var extraJson by remember { mutableStateOf(question?.extraJson.orEmpty()) }
    var mediaText by remember { mutableStateOf(question?.mediaList()?.joinToString("\n").orEmpty()) }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    BackHandler { onBack() }

    fun validate(): String? {
        val q = buildQuestion(question, tag, number, questionText, type, answer, explanation, options, difficulty, tagsText, kpText, source, reference, score, groupId, extraJson, mediaText)
        val errors = QuestionValidator.validate(q)
        if (errors.isNotEmpty()) return errors.joinToString("；")
        return null
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (isNew) "新建题目" else "编辑题目") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(androidx.compose.material.icons.Icons.Default.ArrowBack, "返回") } }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("基本信息", fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(tag, { tag = it }, label = { Text("标签/分类") }, singleLine = true, modifier = Modifier.weight(1f))
                OutlinedTextField(number, { number = it.filter(Char::isDigit) }, label = { Text("题号") }, singleLine = true, modifier = Modifier.weight(0.4f))
            }
            Text("题型", fontWeight = FontWeight.Bold)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                QuestionType.all.forEach { t ->
                    FilterChip(selected = type == t, onClick = { type = t }, label = { Text(QuestionType.label(t)) })
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                (1..5).forEach { d ->
                    FilterChip(selected = difficulty == d, onClick = { difficulty = d }, label = { Text("难度$d") })
                }
            }
            HorizontalDivider()
            Text("题目内容", fontWeight = FontWeight.Bold)
            OutlinedTextField(questionText, { questionText = it }, label = { Text("题干") }, minLines = 3, maxLines = 10, modifier = Modifier.fillMaxWidth())

            if (type in listOf(QuestionType.SINGLE, QuestionType.MULTI, QuestionType.JUDGE, QuestionType.SHARED_OPTIONS, QuestionType.IMAGE, QuestionType.CASE)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("选项", fontWeight = FontWeight.Bold)
                    if (options.size < 8) {
                        IconButton(onClick = {
                            val nextKey = ('A' + options.size).toString()
                            options = options + (nextKey to "")
                        }) { Icon(Icons.Default.Add, "添加选项") }
                    }
                }
                if (type == QuestionType.JUDGE && options.size < 2) {
                    options = listOf("A" to "正确", "B" to "错误")
                }
                options.forEachIndexed { index, (key, value) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("$key.", fontWeight = FontWeight.Bold, modifier = Modifier.width(28.dp))
                        OutlinedTextField(value, { newVal ->
                            options = options.toMutableList().also { it[index] = key to newVal }
                        }, modifier = Modifier.weight(1f), singleLine = true)
                        if (options.size > 2) {
                            IconButton(onClick = {
                                options = options.toMutableList().also { it.removeAt(index) }.mapIndexed { i, (_, v) -> ('A' + i).toString() to v }
                            }) { Icon(Icons.Default.Delete, "删除") }
                        }
                    }
                }
            }
            if (type in listOf(QuestionType.MATCHING, QuestionType.SORTING)) {
                Text("配对/排序项（格式: A. 内容 每行一项）", fontWeight = FontWeight.Bold)
                options.forEachIndexed { index, (key, value) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("$key.", fontWeight = FontWeight.Bold, modifier = Modifier.width(28.dp))
                        OutlinedTextField(value, { newVal -> options = options.toMutableList().also { it[index] = key to newVal } }, modifier = Modifier.weight(1f), singleLine = true)
                    }
                }
                TextButton(onClick = {
                    val key = ('A' + options.size).toString()
                    options = options + (key to "")
                }) { Text("添加一项") }
            }
            OutlinedTextField(answer, { answer = it.uppercase() }, label = {
                Text(when (type) {
                    QuestionType.MULTI -> "答案（如 BC）"
                    QuestionType.JUDGE -> "答案（A 正确 / B 错误）"
                    QuestionType.FILL, QuestionType.CLOZE -> "答案（多空用 ;; 分隔，同空多答案用 |）"
                    QuestionType.SHORT -> "参考答案"
                    QuestionType.MATCHING -> "配对答案（如 A-1,B-2）"
                    QuestionType.SORTING -> "排序答案（如 B>A>C）"
                    else -> "答案"
                })
            }, minLines = if (type == QuestionType.SHORT) 2 else 1, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(explanation, { explanation = it }, label = { Text("解析（支持 Markdown）") }, minLines = 3, maxLines = 12, modifier = Modifier.fillMaxWidth())

            HorizontalDivider()
            Text("扩展信息", fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(tagsText, { tagsText = it }, label = { Text("多标签（逗号分隔）") }, modifier = Modifier.weight(1f))
                OutlinedTextField(kpText, { kpText = it }, label = { Text("知识点（逗号分隔）") }, modifier = Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(source, { source = it }, label = { Text("来源") }, modifier = Modifier.weight(1f))
                OutlinedTextField(reference, { reference = it }, label = { Text("参考资料") }, modifier = Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(score, { score = it }, label = { Text("分值") }, singleLine = true, modifier = Modifier.weight(1f))
                OutlinedTextField(groupId, { groupId = it }, label = { Text("题目组 ID（共用题干/选项）") }, singleLine = true, modifier = Modifier.weight(1f))
            }
            OutlinedTextField(mediaText, { mediaText = it }, label = { Text("图片/媒体 URI（每行一个）") }, minLines = 1, maxLines = 4, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(extraJson, { extraJson = it }, label = { Text("题型专属数据 JSON（如 sharedStem/sharedOptions/pairs）") }, minLines = 1, maxLines = 5, modifier = Modifier.fillMaxWidth())
            if (question?.uuid?.isNotBlank() == true) {
                Text("稳定 ID：${question.uuid}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(12.dp))
            Button(onClick = {
                val error = validate()
                if (error != null) {
                    scope.launch { snackbarHostState.showSnackbar(error) }
                    return@Button
                }
                onSave(buildQuestion(question, tag, number, questionText, type, answer, explanation, options, difficulty, tagsText, kpText, source, reference, score, groupId, extraJson, mediaText))
            }, modifier = Modifier.fillMaxWidth()) { Text("保存") }
            Spacer(Modifier.height(24.dp))
        }
    }
}

private fun buildQuestion(
    original: Question?,
    tag: String,
    number: String,
    questionText: String,
    type: String,
    answer: String,
    explanation: String,
    options: List<Pair<String, String>>,
    difficulty: Int,
    tagsText: String,
    kpText: String,
    source: String,
    reference: String,
    score: String,
    groupId: String,
    extraJson: String,
    mediaText: String
): Question {
    val split = { raw: String -> raw.split(Regex("[,，;；\\n]+")).map { it.trim() }.filter { it.isNotBlank() }.distinct() }
    val media = mediaText.lines().map { it.trim() }.filter { it.isNotBlank() }
    val cleanedExtra = if (extraJson.isBlank()) null else runCatching {
        val gson = GsonBuilder().setPrettyPrinting().create()
        val obj = com.google.gson.JsonParser.parseString(extraJson)
        gson.toJson(obj)
    }.getOrElse { extraJson }
    return Question(
        tag = tag.trim().ifBlank { null },
        number = number.toIntOrNull() ?: original?.number ?: 0,
        question = questionText.trim(),
        options = if (type in listOf(QuestionType.FILL, QuestionType.SHORT)) emptyMap() else options.filter { it.second.isNotBlank() }.associate { it.first to it.second.trim() },
        answer = answer.trim(),
        explanation = explanation.trim().ifBlank { null },
        type = type,
        year = original?.year,
        month = original?.month,
        dbId = original?.dbId ?: 0L,
        uuid = original?.uuid.orEmpty(),
        contentHash = "",
        difficulty = difficulty,
        tags = split(tagsText),
        knowledgePoints = split(kpText),
        source = source.trim().ifBlank { null },
        reference = reference.trim().ifBlank { null },
        score = score.toFloatOrNull() ?: 1f,
        groupId = groupId.trim().ifBlank { null },
        extraJson = cleanedExtra,
        isArchived = original?.isArchived ?: false,
        isUserEdited = true,
        conflictUpstreamJson = original?.conflictUpstreamJson,
        sortOrder = original?.sortOrder ?: 0,
        deletedAt = original?.deletedAt,
        mediaJson = if (media.isEmpty()) null else GsonBuilder().create().toJson(media),
        bankId = original?.bankId
    )
}
