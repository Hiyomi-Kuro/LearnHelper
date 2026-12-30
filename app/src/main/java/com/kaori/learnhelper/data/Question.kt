package com.kaori.learnhelper.data

import android.content.Context
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import java.security.MessageDigest

object QuestionType {
    const val SINGLE = "single"
    const val MULTI = "multi"
    const val JUDGE = "judge"
    const val FILL = "fill"
    const val SHORT = "short"
    const val MATCHING = "matching"
    const val SORTING = "sorting"
    const val CLOZE = "cloze"
    const val CASE = "case"
    const val SHARED_OPTIONS = "shared_options"
    const val IMAGE = "image"

    val all = listOf(
        SINGLE, MULTI, JUDGE, FILL, SHORT, MATCHING,
        SORTING, CLOZE, CASE, SHARED_OPTIONS, IMAGE
    )

    fun label(type: String?): String = when (type) {
        MULTI -> "多选"
        JUDGE -> "判断"
        FILL -> "填空"
        SHORT -> "简答"
        MATCHING -> "配对"
        SORTING -> "排序"
        CLOZE -> "完形填空"
        CASE -> "病例共用题干"
        SHARED_OPTIONS -> "共用备选答案"
        IMAGE -> "图片题"
        else -> "单选"
    }

    fun isObjective(type: String?): Boolean = type != SHORT

    fun normalize(type: String?): String {
        val t = type?.trim()?.lowercase().orEmpty()
        return if (t in all) t else SINGLE
    }
}

data class Question(
    val tag: String? = null,
    val number: Int = 0,
    val question: String = "",
    val options: Map<String, String> = emptyMap(),
    val answer: String = "",
    val explanation: String? = null,
    val type: String? = null,
    // backward compat: old JSON uses year+month instead of tag
    val year: String? = null,
    val month: String? = null,
    @Transient val dbId: Long = 0L,
    val uuid: String = "",
    val contentHash: String = "",
    val difficulty: Int = 3,
    val tags: List<String> = emptyList(),
    val knowledgePoints: List<String> = emptyList(),
    val source: String? = null,
    val reference: String? = null,
    val score: Float = 1f,
    val groupId: String? = null,
    val extraJson: String? = null,
    val isArchived: Boolean = false,
    val isUserEdited: Boolean = false,
    val conflictUpstreamJson: String? = null,
    val sortOrder: Int = 0,
    val deletedAt: Long? = null,
    val mediaJson: String? = null,
    @Transient val bankId: String? = null
) {
    /** Legacy stable ID kept for backward compatibility when matching old data. */
    val id: String
        get() = if (tag != null) "${tag}_$number" else "${year ?: ""}_${month ?: ""}_$number"

    val displayTag: String
        get() = tag ?: if (!year.isNullOrBlank() || !month.isNullOrBlank())
            "${year ?: ""}年${month ?: ""}月" else ""

    val title: String
        get() {
            val t = displayTag
            return if (t.isNotBlank()) "$t 第${number}题" else "第${number}题"
        }

    val resolvedType: String get() = QuestionType.normalize(type)
    val isMultiChoice: Boolean get() = resolvedType == QuestionType.MULTI
    val isSubjective: Boolean get() = !QuestionType.isObjective(resolvedType)
    val typeLabel: String get() = QuestionType.label(resolvedType)
    val explanationText: String get() = explanation ?: ""
    val correctAnswerSet: Set<String>
        get() = answer.map { it.toString() }.toSortedSet()

    val allTags: List<String>
        get() = (listOfNotNull(tag?.takeIf { it.isNotBlank() }) + tags).distinct()

    fun extraObject(): com.google.gson.JsonObject? = try {
        extraJson?.takeIf { it.isNotBlank() }?.let { JsonParser.parseString(it).asJsonObject }
    } catch (_: Exception) {
        null
    }

    fun sharedStem(): String? = extraObject()?.get("sharedStem")?.takeIf { !it.isJsonNull }?.asString
    fun sharedOptions(): Map<String, String>? {
        val obj = extraObject()?.getAsJsonObject("sharedOptions") ?: return null
        return obj.keySet().associateWith { obj.get(it).asString }
    }

    fun effectiveOptions(): Map<String, String> = sharedOptions()?.takeIf { it.isNotEmpty() } ?: options

    fun mediaList(): List<String> {
        val raw = mediaJson ?: extraObject()?.get("media")?.toString() ?: return emptyList()
        return try {
            val type = object : TypeToken<List<String>>() {}.type
            Gson().fromJson<List<String>>(raw, type) ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }
}

data class BuiltinBankEntry(
    val id: String,
    val name: String,
    val file: String,
    val questionCount: Int = 0
)

data class BuiltinBankManifest(
    val version: String = "",
    val source: String? = null,
    val bankCount: Int = 0,
    val questionCount: Int = 0,
    val banks: List<BuiltinBankEntry> = emptyList()
)

data class GradeResult(
    val correct: Boolean,
    val scorePercent: Float,
    val requiresManualReview: Boolean = false,
    val detail: String = ""
)

object QuestionScoring {
    fun grade(question: Question, userAnswer: String, aiScorePercent: Float? = null): GradeResult {
        val type = question.resolvedType
        val normalizedUser = userAnswer.trim()
        if (type == QuestionType.SHORT) {
            if (aiScorePercent != null) {
                val p = (aiScorePercent.coerceIn(0f, 100f)) / 100f
                return GradeResult(p >= 0.6f, p, false, "AI 辅助评分 ${"%.0f".format(aiScorePercent)}%")
            }
            if (normalizedUser.equals(question.answer.trim(), ignoreCase = true)) {
                return GradeResult(true, 1f, false, "与参考答案一致")
            }
            return GradeResult(false, 0f, true, "主观题需人工自评")
        }
        if (type == QuestionType.FILL || type == QuestionType.CLOZE) {
            val expectedBlanks = question.answer.split(";;", "\n").map { it.trim() }.filter { it.isNotEmpty() }
            val actualBlanks = normalizedUser.split(";;", "\n").map { it.trim() }
            if (expectedBlanks.isEmpty()) return GradeResult(false, 0f)
            var hit = 0
            expectedBlanks.forEachIndexed { i, expected ->
                val alternatives = expected.split("|").map { normalizeText(it) }.filter { it.isNotEmpty() }
                val actual = normalizeText(actualBlanks.getOrElse(i) { "" })
                if (actual.isNotEmpty() && alternatives.any { it == actual || it.equals(actual, ignoreCase = true) }) hit++
            }
            val pct = hit.toFloat() / expectedBlanks.size
            return GradeResult(hit == expectedBlanks.size, pct, false, "答对 $hit/${expectedBlanks.size} 空")
        }
        if (type == QuestionType.SORTING || type == QuestionType.MATCHING) {
            val expected = normalizeSequence(question.answer)
            val actual = normalizeSequence(normalizedUser)
            val correct = expected.isNotEmpty() && expected == actual
            val pct = if (expected.isEmpty()) 0f else {
                val matched = expected.zip(actual).count { it.first == it.second }
                matched.toFloat() / expected.size
            }
            return GradeResult(correct, pct, false, if (correct) "顺序/配对正确" else "顺序/配对不一致")
        }
        val expectedSet = parseChoiceSet(question.answer)
        val actualSet = parseChoiceSet(normalizedUser)
        val correct = expectedSet.isNotEmpty() && expectedSet == actualSet
        return GradeResult(correct, if (correct) 1f else 0f, false, "答案 ${expectedSet.joinToString("")}")
    }

    fun parseChoiceSet(input: String): Set<String> {
        val cleaned = input.trim().uppercase()
        if (cleaned.isEmpty()) return emptySet()
        // Supports comma separated multi choices and compact "ABC".
        return cleaned.filter { it.isLetterOrDigit() }.map { it.toString() }.toSet()
    }

    private fun normalizeSequence(input: String): List<String> =
        input.uppercase().split(Regex("[,;>\\-\\s]+")).map { it.trim() }.filter { it.isNotEmpty() }

    private fun normalizeText(input: String): String =
        input.trim().lowercase().replace(Regex("[\\s，。,.；;：:！!？?（）()\\[\\]【】\"'“”‘’]"), "")
}

object QuestionHashing {
    private val gson = Gson()

    fun normalizeForHash(text: String): String =
        text.lowercase()
            .replace(Regex("[\\s\\u3000]+"), "")
            .replace(Regex("[，。,.；;：:！!？?（）()\\[\\]【】\"'“”‘’]"), "")

    fun sha256(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun contentHash(question: Question): String {
        val opt = question.options.entries.sortedBy { it.key }
            .joinToString("|") { "${it.key}:${normalizeForHash(it.value)}" }
        return sha256(normalizeForHash(question.question) + "#" + opt)
    }

    fun bigramSimilarity(a: String, b: String): Double {
        val na = normalizeForHash(a)
        val nb = normalizeForHash(b)
        if (na == nb) return 1.0
        if (na.length < 2 || nb.length < 2) return 0.0
        val setA = (0 until na.length - 1).map { na.substring(it, it + 2) }.toSet()
        val setB = (0 until nb.length - 1).map { nb.substring(it, it + 2) }.toSet()
        val union = setA.union(setB).size
        if (union == 0) return 0.0
        return setA.intersect(setB).size.toDouble() / union
    }
}

data class QuestionQualityIssue(
    val type: String,
    val message: String,
    val questionId: Long? = null,
    val questionUuid: String? = null,
    val bankId: String? = null,
    val questionTitle: String = ""
)

object QuestionValidator {
    fun validate(question: Question): List<String> {
        val errors = mutableListOf<String>()
        if (question.question.isBlank()) errors += "题干为空"
        val type = question.resolvedType
        if (type in listOf(
                QuestionType.SINGLE, QuestionType.MULTI, QuestionType.JUDGE,
                QuestionType.SHARED_OPTIONS, QuestionType.IMAGE
            )
        ) {
            val opts = question.effectiveOptions()
            if (opts.size < 2) errors += "至少需要 2 个选项"
            if (opts.values.any { it.isBlank() }) errors += "存在空选项"
            if (question.answer.isBlank()) errors += "答案为空"
            val keys = opts.keys.map { it.uppercase() }.toSet()
            val ansKeys = question.answer.uppercase().filter { it.isLetterOrDigit() }.map { it.toString() }
            if (ansKeys.any { it !in keys }) errors += "答案包含无效选项"
            if (type == QuestionType.SINGLE && ansKeys.size != 1) errors += "单选题答案数量必须为 1"
            if (type == QuestionType.MULTI && ansKeys.size < 2) errors += "多选题答案至少为 2 个"
            if (type == QuestionType.JUDGE && ansKeys.size != 1) errors += "判断题答案必须为 1 个"
        } else {
            if (question.answer.isBlank() && type != QuestionType.SHORT) errors += "答案为空"
        }
        if (type in listOf(QuestionType.MATCHING, QuestionType.SORTING, QuestionType.FILL, QuestionType.CLOZE)) {
            if (question.answer.isBlank()) errors += "缺少标准答案"
        }
        val dupOptions = question.options.values
            .map { QuestionHashing.normalizeForHash(it) }
            .filter { it.isNotBlank() }
            .groupingBy { it }.eachCount().filter { it.value > 1 }
        if (dupOptions.isNotEmpty()) errors += "存在重复选项"
        return errors
    }

    fun isIncomplete(question: Question): List<String> {
        val errors = validate(question)
        if (!question.isSubjective && question.explanation.isNullOrBlank()) {
            // Missing explanation is a quality warning, not a parse error.
        }
        return errors
    }
}

object QuestionLoader {
    private val gson = Gson()

    fun loadBuiltinManifest(context: Context): BuiltinBankManifest {
        val json = context.assets.open("banks/manifest.json").bufferedReader().use { it.readText() }
        return gson.fromJson(json, BuiltinBankManifest::class.java) ?: BuiltinBankManifest()
    }

    fun loadFromAssetFile(context: Context, assetPath: String): List<Question> {
        val json = context.assets.open(assetPath).bufferedReader().use { it.readText() }
        return parseQuestions(json)
    }

    fun parseQuestions(json: String): List<Question> {
        val type = object : TypeToken<List<Question>>() {}.type
        val questions: List<Question> = gson.fromJson(json, type) ?: emptyList()
        return questions.sortedWith(compareBy({ it.displayTag }, { it.number }))
    }

    fun toJson(questions: List<Question>, pretty: Boolean = true): String {
        val gson = if (pretty) Gson().newBuilder().setPrettyPrinting().serializeNulls().create() else Gson()
        return gson.toJson(questions)
    }
}

data class DisplayOption(
    val originalKey: String,
    val displayLabel: String,
    val text: String
)

object OptionOrdering {
    /**
     * Build display options with stable per-session shuffling. The original option key is kept
     * alongside the display label so answers are always mapped back to the canonical key.
     */
    fun build(question: Question, seed: Long, shuffle: Boolean): List<DisplayOption> {
        val options = question.effectiveOptions()
        val entries = options.entries.sortedBy { it.key }
        val ordered = if (shuffle && entries.size > 1) {
            val localSeed = seed xor question.uuid.hashCode().toLong() xor question.dbId
            entries.shuffled(kotlin.random.Random(localSeed))
        } else entries
        return ordered.mapIndexed { index, entry ->
            DisplayOption(
                originalKey = entry.key,
                displayLabel = ('A' + index).toString(),
                text = entry.value
            )
        }
    }

    fun toCanonicalAnswer(selectedOriginalKeys: Collection<String>): String =
        selectedOriginalKeys.sorted().joinToString("")

    fun fromDisplayLabels(displayLabels: Collection<String>, displayOptions: List<DisplayOption>): Set<String> {
        val labels = displayLabels.map { it.uppercase() }.toSet()
        return displayOptions.filter { it.displayLabel in labels }.map { it.originalKey }.toSet()
    }
}
