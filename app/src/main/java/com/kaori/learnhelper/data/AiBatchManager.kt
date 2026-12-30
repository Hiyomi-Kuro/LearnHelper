package com.kaori.learnhelper.data

import android.content.Context
import android.util.Log
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.kaori.learnhelper.data.db.AiTaskEntity
import com.kaori.learnhelper.data.db.AiTaskItemEntity
import com.kaori.learnhelper.data.db.FlashcardEntity
import com.kaori.learnhelper.data.db.QuestionNoteEntity
import com.kaori.learnhelper.network.QwenApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout
import java.util.UUID
import kotlin.math.min

class AiBatchManager(
    private val context: Context,
    private val repo: AppRepository
) {
    private val gson = Gson()
    private val qwenApi = QwenApi()
    private val mutex = Mutex()

    companion object {
        val TASK_TYPES = listOf(
            "explain" to "批量生成/补全解析",
            "check_answer" to "批量检查答案",
            "fix_format" to "批量修复题目格式",
            "analyze_options" to "批量分析选项",
            "extract_tags" to "提取标签和知识点",
            "similar" to "生成相似题",
            "flashcards" to "生成闪卡",
            "mnemonics" to "生成记忆口诀",
            "error_analysis" to "分析错因",
            "translate" to "批量翻译题目"
        )

        fun typeLabel(type: String): String = TASK_TYPES.firstOrNull { it.first == type }?.second ?: type
    }

    suspend fun createTask(
        name: String,
        type: String,
        questions: List<Question>,
        config: AiTaskConfig
    ): AiTaskEntity {
        val taskId = "ai_" + UUID.randomUUID().toString().replace("-", "")
        val now = System.currentTimeMillis()
        val task = AiTaskEntity(
            id = taskId,
            name = name.ifBlank { typeLabel(type) },
            type = type,
            status = "pending",
            configJson = gson.toJson(config),
            promptTemplate = config.promptTemplate,
            modelConfigId = config.modelConfigId,
            totalItems = questions.size,
            concurrency = config.concurrency.coerceIn(1, 8),
            intervalMs = config.intervalMs.coerceAtLeast(0),
            timeoutMs = config.timeoutMs.coerceAtLeast(5_000),
            maxCostUsd = config.maxCostUsd,
            createdAt = now,
            updatedAt = now
        )
        val items = questions.mapIndexed { index, q ->
            AiTaskItemEntity(
                taskId = taskId,
                questionId = q.dbId,
                itemIndex = index,
                status = "pending",
                inputJson = gson.toJson(q)
            )
        }
        repo.createAiTask(task, items)
        repo.logSync("ai_task", "创建任务「${task.name}」共 ${questions.size} 题")
        return task
    }

    fun enqueueTask(taskId: String) {
        val data = Data.Builder().putString("taskId", taskId).build()
        val request = OneTimeWorkRequestBuilder<AiBatchWorker>()
            .setInputData(data)
            .addTag("ai_task_$taskId")
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            "ai_task_$taskId",
            ExistingWorkPolicy.KEEP,
            request
        )
    }

    suspend fun startTask(taskId: String) {
        val task = repo.getAiTask(taskId) ?: return
        if (task.status == "cancelled" || task.status == "completed") return
        repo.updateAiTask(task.copy(status = "running", errorMessage = null))
        enqueueTask(taskId)
    }

    suspend fun pauseTask(taskId: String) {
        val task = repo.getAiTask(taskId) ?: return
        if (task.status == "running" || task.status == "pending") {
            repo.updateAiTask(task.copy(status = "paused"))
            resetRunningItems(taskId)
        }
    }

    suspend fun cancelTask(taskId: String) {
        val task = repo.getAiTask(taskId) ?: return
        repo.updateAiTask(task.copy(status = "cancelled", updatedAt = System.currentTimeMillis()))
        resetRunningItems(taskId, markSkipped = true)
    }

    private suspend fun resetRunningItems(taskId: String, markSkipped: Boolean = false) {
        repo.getAiTaskItems(taskId).filter { it.status == "running" || (markSkipped && it.status == "pending") }.forEach { item ->
            repo.updateAiTaskItem(item.copy(status = if (markSkipped) "skipped" else "pending"))
        }
    }

    suspend fun retryFailed(taskId: String) {
        val task = repo.getAiTask(taskId) ?: return
        repo.getAiTaskItems(taskId).filter { it.status == "failed" }.forEach { item ->
            repo.updateAiTaskItem(item.copy(status = "pending", error = null))
        }
        val failed = repo.getAiTaskItems(taskId).count { it.status == "failed" }
        val skipped = repo.getAiTaskItems(taskId).count { it.status == "skipped" }
        repo.updateAiTask(task.copy(status = "pending", failedItems = failed, skippedItems = skipped))
        startTask(taskId)
    }

    suspend fun runTaskToCompletion(taskId: String) {
        if (!mutex.tryLock()) return
        try {
            val task = repo.getAiTask(taskId) ?: return
            if (task.status == "paused" || task.status == "cancelled") return
            if (task.status != "running") repo.updateAiTask(task.copy(status = "running"))
            val config = runCatching { gson.fromJson(task.configJson, AiTaskConfig::class.java) }.getOrNull() ?: AiTaskConfig()
            val configModel = task.modelConfigId?.let { id -> repo.prefs.getLlmConfigs().find { it.id == id } }
            val llm = configModel ?: repo.prefs.getConfigForTask(task.type)
            if (llm == null || llm.apiKey.isBlank()) {
                repo.updateAiTask(task.copy(status = "failed", errorMessage = "未配置可用的大模型或 API Key"))
                return
            }
            val items = repo.getAiTaskItems(taskId).filter { it.status == "pending" || it.status == "running" }
            val semaphore = Semaphore(task.concurrency.coerceIn(1, 8))
            val total = repo.getAiTaskItems(taskId).size
            val results = java.util.concurrent.CopyOnWriteArrayList<Pair<AiTaskItemEntity, Boolean>>()
            kotlinx.coroutines.coroutineScope {
                items.forEach { item ->
                    launch {
                        semaphore.withPermit {
                            val latest = repo.getAiTask(taskId)
                            if (latest == null || latest.status == "paused" || latest.status == "cancelled") return@withPermit
                            val currentTask = repo.getAiTask(taskId) ?: return@withPermit
                            if (currentTask.maxCostUsd != null && currentTask.costUsd >= currentTask.maxCostUsd) {
                                repo.updateAiTask(currentTask.copy(status = "paused", errorMessage = "已达到费用上限"))
                                return@withPermit
                            }
                            val processed = processItemWithRetry(task, config, llm, item)
                            results += processed.first to processed.second
                            if (config.intervalMs > 0) delay(config.intervalMs)
                        }
                    }
                }
            }
            val allItems = repo.getAiTaskItems(taskId)
            val latestTask = repo.getAiTask(taskId) ?: return
            if (latestTask.status == "cancelled") return
            val completed = allItems.count { it.status == "done" || it.status == "applied" }
            val failedCount = allItems.count { it.status == "failed" }
            val skipped = allItems.count { it.status == "skipped" }
            val status = when {
                latestTask.status == "paused" -> "paused"
                completed + failedCount + skipped >= total -> if (failedCount > 0 && completed == 0) "failed" else "completed"
                else -> latestTask.status
            }
            repo.updateAiTask(
                latestTask.copy(
                    status = status,
                    completedItems = completed,
                    failedItems = failedCount,
                    skippedItems = skipped,
                    totalItems = total
                )
            )
        } catch (e: Exception) {
            Log.e("AiBatchManager", "Task failed", e)
            repo.getAiTask(taskId)?.let { repo.updateAiTask(it.copy(status = "failed", errorMessage = e.message)) }
        } finally {
            mutex.unlock()
        }
    }

    private suspend fun processItemWithRetry(
        task: AiTaskEntity,
        config: AiTaskConfig,
        llm: LlmConfig,
        item: AiTaskItemEntity
    ): Pair<AiTaskItemEntity, Boolean> {
        val existingTask = repo.getAiTask(task.id)
        if (existingTask?.status == "paused" || existingTask?.status == "cancelled") return item to false
        val question = item.inputJson?.let { runCatching { gson.fromJson(it, Question::class.java) }.getOrNull() }
        val maxAttempts = 4
        var lastError: String? = null
        for (attempt in 1..maxAttempts) {
            val currentTask = repo.getAiTask(task.id)
            if (currentTask == null || currentTask.status == "paused" || currentTask.status == "cancelled") {
                repo.updateAiTaskItem(item.copy(status = "pending"))
                return item to false
            }
            repo.updateAiTaskItem(item.copy(status = "running", attempts = attempt, error = null))
            try {
                val messages = buildPromptMessages(task, config, question)
                val responseFormat = if (config.useStructuredOutput && llm.supportsStructured) "{\"type\":\"json_object\"}" else null
                val (raw, usage) = withTimeout(task.timeoutMs) {
                    qwenApi.complete(
                        messages = messages,
                        config = llm,
                        sessionId = "ses_lh_task_${task.id}_${item.itemIndex}",
                        responseFormatJson = responseFormat
                    )
                }
                usage?.let {
                    repo.prefs.addTokenUsage(llm, it, task.type)
                    val t = repo.getAiTask(task.id)
                    if (t != null) {
                        repo.updateAiTask(
                            t.copy(
                                inputTokens = t.inputTokens + it.inputTokens,
                                outputTokens = t.outputTokens + it.outputTokens,
                                costUsd = t.costUsd + it.costUsd
                            )
                        )
                    }
                }
                val json = extractJson(raw)
                val updatedItem = item.copy(
                    status = "done",
                    resultJson = raw,
                    draftJson = json,
                    error = null,
                    attempts = attempt,
                    inputTokens = item.inputTokens + (usage?.inputTokens ?: 0),
                    outputTokens = item.outputTokens + (usage?.outputTokens ?: 0),
                    costUsd = item.costUsd + (usage?.costUsd ?: 0.0)
                )
                repo.updateAiTaskItem(updatedItem)
                return updatedItem to true
            } catch (e: Exception) {
                lastError = e.message ?: e.javaClass.simpleName
                if (attempt < maxAttempts) {
                    val backoff = min(8000L, 500L * (1L shl (attempt - 1)))
                    delay(backoff)
                }
            }
        }
        val failed = item.copy(status = "failed", error = lastError ?: "未知错误", attempts = maxAttempts)
        repo.updateAiTaskItem(failed)
        return failed to false
    }

    private fun buildPromptMessages(task: AiTaskEntity, config: AiTaskConfig, question: Question?): List<ChatMessage> {
        val qText = question?.let { q ->
            buildString {
                append("题目ID: ${q.uuid}\n")
                append("标签: ${q.allTags.joinToString("、")}\n")
                append("题型: ${q.typeLabel}\n")
                append("题干: ${q.question}\n")
                if (q.options.isNotEmpty()) {
                    append("选项:\n")
                    q.options.entries.sortedBy { it.key }.forEach { (k, v) -> append("$k. $v\n") }
                }
                append("标准答案: ${q.answer}\n")
                if (!q.explanation.isNullOrBlank()) append("原始解析: ${q.explanation}\n")
            }
        }.orEmpty()
        val defaultInstruction = when (task.type) {
            "explain" -> "请为这道题生成简明准确的中文解析，返回 JSON：{\"explanation\":\"...\"}"
            "check_answer" -> "请检查题目答案是否正确，返回 JSON：{\"correct\":true,\"suggestedAnswer\":\"...\",\"confidence\":0.9,\"comment\":\"...\"}。不要擅自改写原答案。"
            "fix_format" -> "请修复题目格式，返回 JSON：{\"question\":\"...\",\"options\":{\"A\":\"...\"},\"answer\":\"...\",\"type\":\"single\",\"difficulty\":3}"
            "analyze_options" -> "请逐项分析每个选项，返回 JSON：{\"options\":{\"A\":\"...\"},\"summary\":\"...\"}"
            "extract_tags" -> "请提取 3-8 个标签和知识点，返回 JSON：{\"tags\":[\"...\"],\"knowledgePoints\":[\"...\"]}"
            "similar" -> "请生成 2 道同考点相似题，返回 JSON：{\"questions\":[{\"question\":\"...\",\"options\":{\"A\":\"...\"},\"answer\":\"A\",\"explanation\":\"...\",\"type\":\"single\"}]}，必须包含答案和解析。"
            "flashcards" -> "请生成 1-5 张复习闪卡，返回 JSON：{\"cards\":[{\"front\":\"...\",\"back\":\"...\"}]}"
            "mnemonics" -> "请生成简短记忆口诀，返回 JSON：{\"mnemonic\":\"...\"}"
            "error_analysis" -> "请分析这道题的常见错因和对应知识点，返回 JSON：{\"errorAnalysis\":\"...\",\"errorTag\":\"知识不足|概念混淆|审题失误|猜测|其他\"}"
            "translate" -> "请将题目、选项和解析翻译为英文，返回 JSON：{\"question\":\"...\",\"options\":{\"A\":\"...\"},\"answer\":\"...\",\"explanation\":\"...\"}"
            else -> "请处理题目并以 JSON 返回结果。"
        }
        val prompt = task.promptTemplate.ifBlank { defaultInstruction } + "\n\n" + qText
        return listOf(
            ChatMessage("system", "你是严谨的医学考试题库编辑助手。只返回合法 JSON，不要包含 Markdown 代码块或额外解释。"),
            ChatMessage("user", prompt)
        )
    }

    private fun extractJson(raw: String): String = AiResponseParser.extractJsonObject(raw)

    suspend fun applyItem(itemId: Long, apply: Boolean, targetBankId: String? = null): String {
        val item = repo.database().aiTaskItemDao().getById(itemId) ?: return "子项不存在"
        val task = repo.getAiTask(item.taskId) ?: return "任务不存在"
        if (!apply) {
            repo.updateAiTaskItem(item.copy(status = "rejected"))
            updateTaskCounters(task.id)
            return "已忽略"
        }
        val draft = item.draftJson ?: item.resultJson ?: return "没有可应用的结果"
        val obj = runCatching { JsonParser.parseString(extractJson(draft)).asJsonObject }.getOrNull()
            ?: return "结果不是合法 JSON"
        val question = item.questionId?.let { repo.getQuestion(it) }
        val config = runCatching { gson.fromJson(task.configJson, AiTaskConfig::class.java) }.getOrNull() ?: AiTaskConfig()
        when (task.type) {
            "explain" -> if (question != null) {
                val exp = obj.get("explanation")?.asString ?: return "缺少 explanation"
                repo.saveCustomExplanation(question.dbId, exp)
            }
            "check_answer" -> if (question != null) {
                val comment = obj.get("comment")?.asString.orEmpty()
                val suggested = obj.get("suggestedAnswer")?.asString.orEmpty()
                val note = buildString {
                    append("AI 答案核对：")
                    append(if (obj.get("correct")?.asBoolean == true) "原答案正确" else "建议核对答案")
                    if (suggested.isNotBlank()) append("，建议答案：$suggested")
                    if (comment.isNotBlank()) append("\n$comment")
                }
                val wrong = repo.database().wrongAnswerDao().findByQuestionId(question.dbId)
                if (wrong != null) {
                    repo.updateWrongDetails(question.dbId, ((wrong.note ?: "") + "\n" + note).trim(), wrong.errorTag)
                } else {
                    repo.saveNote(QuestionNoteEntity(questionId = question.dbId, title = "AI 答案核对", content = note))
                }
            }
            "fix_format" -> if (question != null) {
                val updated = question.copy(
                    question = obj.get("question")?.takeIf { it.isJsonPrimitive }?.asString ?: question.question,
                    options = obj.get("options")?.takeIf { it.isJsonObject }?.asJsonObject?.entrySet()?.associate { it.key to it.value.asString } ?: question.options,
                    type = obj.get("type")?.takeIf { it.isJsonPrimitive }?.asString ?: question.type,
                    difficulty = obj.get("difficulty")?.takeIf { it.isJsonPrimitive }?.asInt ?: question.difficulty
                )
                repo.saveQuestion(question.bankId ?: return "无法确定题库", updated)
            }
            "analyze_options" -> if (question != null) {
                val summary = obj.get("summary")?.asString.orEmpty()
                val optionsAnalysis = obj.get("options")?.takeIf { it.isJsonObject }?.asJsonObject?.entrySet()?.joinToString("\n") { "${it.key}. ${it.value.asString}" }.orEmpty()
                repo.saveCustomExplanation(question.dbId, listOf(optionsAnalysis, summary).filter { it.isNotBlank() }.joinToString("\n\n"))
            }
            "extract_tags" -> if (question != null) {
                val tags = obj.get("tags")?.takeIf { it.isJsonArray }?.asJsonArray?.map { it.asString } ?: emptyList()
                val kps = obj.get("knowledgePoints")?.takeIf { it.isJsonArray }?.asJsonArray?.map { it.asString } ?: emptyList()
                val updated = question.copy(
                    tags = (question.tags + tags).distinct(),
                    knowledgePoints = (question.knowledgePoints + kps).distinct()
                )
                repo.saveQuestion(question.bankId ?: return "无法确定题库", updated)
            }
            "similar" -> {
                val bankId = targetBankId ?: config.targetBankId ?: question?.bankId
                if (bankId.isNullOrBlank()) return "请先选择题库"
                val arr = obj.get("questions")?.takeIf { it.isJsonArray }?.asJsonArray ?: return "缺少 questions"
                arr.forEachIndexed { index, el ->
                    val o = el.asJsonObject
                    val opts = o.get("options")?.takeIf { it.isJsonObject }?.asJsonObject?.entrySet()?.associate { it.key to it.value.asString } ?: emptyMap()
                    val q = Question(
                        tag = question?.tag ?: "AI 生成",
                        number = System.currentTimeMillis().toInt() % 100000 + index,
                        question = o.get("question")?.asString ?: return@forEachIndexed,
                        options = opts,
                        answer = o.get("answer")?.asString.orEmpty(),
                        explanation = o.get("explanation")?.asString,
                        type = o.get("type")?.asString ?: if ((o.get("answer")?.asString.orEmpty()).length > 1) QuestionType.MULTI else QuestionType.SINGLE,
                        source = "AI 相似题",
                        knowledgePoints = question?.knowledgePoints ?: emptyList()
                    )
                    repo.saveQuestion(bankId, q)
                }
            }
            "flashcards" -> {
                val arr = obj.get("cards")?.takeIf { it.isJsonArray }?.asJsonArray ?: return "缺少 cards"
                val cards = arr.mapIndexedNotNull { index, el ->
                    val o = el.asJsonObject
                    val front = o.get("front")?.asString?.takeIf { it.isNotBlank() } ?: return@mapIndexedNotNull null
                    val back = o.get("back")?.asString.orEmpty()
                    FlashcardEntity(
                        id = StableIds.newUuid(),
                        groupId = "AI 生成",
                        questionId = question?.dbId,
                        questionUuid = question?.uuid,
                        front = front,
                        back = back
                    )
                }
                repo.saveFlashcards(cards)
            }
            "mnemonics" -> if (question != null) {
                val mnemonic = obj.get("mnemonic")?.asString.orEmpty()
                if (mnemonic.isNotBlank()) {
                    val old = repo.getCustomExplanation(question.dbId).orEmpty()
                    repo.saveCustomExplanation(question.dbId, (old + "\n\n记忆口诀：" + mnemonic).trim())
                }
            }
            "error_analysis" -> if (question != null) {
                val tag = obj.get("errorTag")?.asString
                val note = obj.get("errorAnalysis")?.asString.orEmpty()
                repo.updateWrongDetails(question.dbId, note.ifBlank { null }, tag)
            }
            "translate" -> if (question != null) {
                val bankName = "英文 · ${question.displayTag.ifBlank { "翻译题库" }}"
                val targetBank = repo.getBanks().find { it.name == bankName }?.id
                    ?: repo.createBank(bankName)
                val opts = obj.get("options")?.takeIf { it.isJsonObject }?.asJsonObject?.entrySet()?.associate { it.key to it.value.asString } ?: question.options
                val translated = question.copy(
                    dbId = 0,
                    uuid = StableIds.newUuid(),
                    question = obj.get("question")?.asString ?: question.question,
                    options = opts,
                    answer = obj.get("answer")?.asString ?: question.answer,
                    explanation = obj.get("explanation")?.asString ?: question.explanation,
                    source = "AI 翻译: ${question.source ?: question.bankId}"
                )
                repo.saveQuestion(targetBank, translated)
            }
        }
        repo.updateAiTaskItem(item.copy(status = "applied"))
        updateTaskCounters(task.id)
        return "已应用"
    }

    private suspend fun updateTaskCounters(taskId: String) {
        val task = repo.getAiTask(taskId) ?: return
        val items = repo.getAiTaskItems(taskId)
        repo.updateAiTask(
            task.copy(
                completedItems = items.count { it.status == "done" || it.status == "applied" },
                failedItems = items.count { it.status == "failed" },
                skippedItems = items.count { it.status == "skipped" || it.status == "rejected" }
            )
        )
    }

    suspend fun generateQuestionsFromText(
        sourceText: String,
        prompt: String,
        count: Int,
        type: String,
        difficulty: Int,
        knowledgePoints: List<String>,
        config: LlmConfig
    ): List<Question> {
        val system = "你是严谨的题库生成助手。根据用户资料生成结构化题目，只返回合法 JSON 数组，每项包含 question, options, answer, explanation, type, difficulty, knowledgePoints, tags。不要编造资料中不存在的事实。"
        val user = buildString {
            append("请生成 $count 道题，题型：${QuestionType.label(type)}，难度：$difficulty/5。\n")
            if (knowledgePoints.isNotEmpty()) append("知识点：${knowledgePoints.joinToString("、")}\n")
            if (prompt.isNotBlank()) append("额外要求：$prompt\n")
            append("\n资料：\n")
            append(sourceText.take(24_000))
        }
        val (raw, usage) = qwenApi.complete(
            messages = listOf(ChatMessage("system", system), ChatMessage("user", user)),
            config = config,
            sessionId = "ses_lh_gen_${System.currentTimeMillis()}",
            responseFormatJson = if (config.supportsStructured) "{\"type\":\"json_object\"}" else null
        )
        usage?.let { repo.prefs.addTokenUsage(config, it, "generate_bank") }
        val cleaned = extractJsonArray(raw)
        val listType = object : com.google.gson.reflect.TypeToken<List<Question>>() {}.type
        val parsed: List<Question> = runCatching { gson.fromJson<List<Question>>(cleaned, listType) }.getOrElse {
            throw Exception("AI 返回内容无法解析为题目 JSON：${raw.take(200)}")
        }
        return parsed.mapIndexed { index, q ->
            q.copy(
                number = index + 1,
                uuid = q.uuid.ifBlank { StableIds.newUuid() },
                type = QuestionType.normalize(q.type ?: type),
                difficulty = q.difficulty.takeIf { it in 1..5 } ?: difficulty,
                knowledgePoints = (q.knowledgePoints + knowledgePoints).distinct(),
                source = "AI 生成"
            )
        }.filter { QuestionValidator.validate(it).isEmpty() || it.resolvedType == QuestionType.SHORT }
            .distinctBy { QuestionHashing.contentHash(it) }
            .mapIndexed { index, q -> q.copy(number = index + 1) }
    }

    private fun extractJsonArray(raw: String): String = AiResponseParser.extractJsonArray(raw)
}
