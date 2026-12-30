package com.kaori.learnhelper

import com.kaori.learnhelper.data.OptionOrdering
import com.kaori.learnhelper.data.Question
import com.kaori.learnhelper.data.QuestionHashing
import com.kaori.learnhelper.data.QuestionLoader
import com.kaori.learnhelper.data.QuestionScoring
import com.kaori.learnhelper.data.QuestionType
import com.kaori.learnhelper.data.QuestionValidator
import com.kaori.learnhelper.data.StableIds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QuestionLogicTest {
    private fun choice(type: String, answer: String) = Question(
        tag = "测试", number = 1, question = "题干",
        options = mapOf("A" to "甲", "B" to "乙", "C" to "丙", "D" to "丁"),
        answer = answer, type = type
    )

    @Test
    fun singleAndMultiScoring() {
        assertTrue(QuestionScoring.grade(choice(QuestionType.SINGLE, "B"), "B").correct)
        assertFalse(QuestionScoring.grade(choice(QuestionType.SINGLE, "B"), "A").correct)
        assertTrue(QuestionScoring.grade(choice(QuestionType.MULTI, "AC"), "CA").correct)
        assertFalse(QuestionScoring.grade(choice(QuestionType.MULTI, "AC"), "A").correct)
        assertTrue(QuestionScoring.grade(choice(QuestionType.JUDGE, "A"), "a").correct)
    }

    @Test
    fun fillAndClozeSupportAlternativesAndPartialScore() {
        val q = Question(question = "1+1=___；2+2=___", answer = "2|两;;4|四", type = QuestionType.FILL)
        val perfect = QuestionScoring.grade(q, "两;;4")
        assertTrue(perfect.correct)
        assertEquals(1f, perfect.scorePercent, 0.001f)
        val partial = QuestionScoring.grade(q, "2;;5")
        assertFalse(partial.correct)
        assertEquals(0.5f, partial.scorePercent, 0.001f)
        assertTrue(partial.detail.contains("1/2"))
    }

    @Test
    fun sortingAndMatchingScoring() {
        val sorting = Question(question = "排序", options = mapOf("A" to "1", "B" to "2", "C" to "3"), answer = "B>A>C", type = QuestionType.SORTING)
        assertTrue(QuestionScoring.grade(sorting, "B>A>C").correct)
        assertTrue(QuestionScoring.grade(sorting, "B,A,C").correct)
        assertFalse(QuestionScoring.grade(sorting, "A>B>C").correct)
        val matching = Question(question = "配对", options = mapOf("A" to "1", "B" to "2"), answer = "A-1,B-2", type = QuestionType.MATCHING)
        assertTrue(QuestionScoring.grade(matching, "A-1,B-2").correct)
        assertFalse(QuestionScoring.grade(matching, "A-2,B-1").correct)
    }

    @Test
    fun shortAnswerNeedsManualSelfAssessmentAndSupportsAiScore() {
        val q = Question(question = "简述", answer = "参考答案", type = QuestionType.SHORT)
        val raw = QuestionScoring.grade(q, "完全不同")
        assertTrue(raw.requiresManualReview)
        assertFalse(raw.correct)
        assertTrue(QuestionScoring.grade(q, "x", aiScorePercent = 80f).correct)
        assertFalse(QuestionScoring.grade(q, "x", aiScorePercent = 40f).correct)
        assertTrue(QuestionScoring.grade(q, "参考答案").correct)
    }

    @Test
    fun validatorCatchesInvalidAnswersAndDuplicates() {
        val invalid = choice(QuestionType.SINGLE, "E")
        assertTrue(QuestionValidator.validate(invalid).any { it.contains("无效选项") })
        val multiOne = choice(QuestionType.MULTI, "A")
        assertTrue(QuestionValidator.validate(multiOne).any { it.contains("多选") })
        val dup = Question(question = "q", options = mapOf("A" to "same", "B" to "same"), answer = "A", type = QuestionType.SINGLE)
        assertTrue(QuestionValidator.validate(dup).any { it.contains("重复选项") })
        val blank = Question(question = "", options = mapOf("A" to "a", "B" to "b"), answer = "A", type = QuestionType.SINGLE)
        assertTrue(QuestionValidator.validate(blank).any { it.contains("题干为空") })
    }

    @Test
    fun optionShufflePreservesAnswerMapping() {
        val q = choice(QuestionType.MULTI, "AC")
        val ordered = OptionOrdering.build(q, seed = 42L, shuffle = false)
        assertEquals(listOf("A", "B", "C", "D"), ordered.map { it.originalKey })
        val shuffled = OptionOrdering.build(q, seed = 42L, shuffle = true)
        assertEquals(setOf("A", "B", "C", "D"), shuffled.map { it.originalKey }.toSet())
        // Display labels are always A..D in order, but mapping back finds canonical keys.
        val displayLabels = shuffled.take(2).map { it.displayLabel }
        val canonical = OptionOrdering.fromDisplayLabels(displayLabels, shuffled)
        assertEquals(shuffled.take(2).map { it.originalKey }.toSet(), canonical)
        // Shuffling must not alter the question's canonical correct answer set.
        assertEquals(setOf("A", "C"), q.correctAnswerSet)
        // Same seed deterministic.
        assertEquals(shuffled, OptionOrdering.build(q, seed = 42L, shuffle = true))
    }

    @Test
    fun hashingNormalizesPunctuationAndWhitespace() {
        val a = Question(question = "高血压 的诊断标准？", options = mapOf("A" to "≥140/90 mmHg", "B" to "其他"), answer = "A")
        val b = Question(question = "高血压的诊断标准?", options = mapOf("A" to "≥140/90mmHg", "B" to "其他"), answer = "A")
        assertEquals(QuestionHashing.contentHash(a), QuestionHashing.contentHash(b))
        val c = a.copy(question = "低血压的诊断标准？")
        assertNotEquals(QuestionHashing.contentHash(a), QuestionHashing.contentHash(c))
        assertTrue(QuestionHashing.bigramSimilarity(a.question, b.question) > 0.9)
        assertTrue(QuestionHashing.bigramSimilarity("abc", "xyz") < 0.2)
    }

    @Test
    fun stableUuidIsDeterministicAndUuidShaped() {
        val a = StableIds.uuidFromName("bank:question1")
        val b = StableIds.uuidFromName("bank:question1")
        val c = StableIds.uuidFromName("bank:question2")
        assertEquals(a, b)
        assertNotEquals(a, c)
        assertTrue(a.matches(Regex("[0-9a-f]{8}-[0-9a-f]{4}-5[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")))
        val random = StableIds.newUuid()
        assertNotEquals(random, StableIds.newUuid())
    }

    @Test
    fun legacyJsonParsingRemainsCompatible() {
        val json = """[
          {"tag":"循环","number":1,"question":"题干","options":{"A":"甲","B":"乙"},"answer":"A","type":"single","explanation":"解析"},
          {"year":"2024","month":"6","number":2,"question":"旧格式","options":{"A":"甲","B":"乙"},"answer":"AB"}
        ]"""
        val parsed = QuestionLoader.parseQuestions(json)
        assertEquals(2, parsed.size)
        val legacy = parsed.find { it.number == 2 }!!
        assertEquals("2024年6月", legacy.displayTag)
        assertEquals("2024_6_2", legacy.id)
        assertEquals("single", legacy.resolvedType)
        assertEquals("AB", legacy.answer)
    }

    @Test
    fun questionTypesLabelsAndNormalization() {
        assertEquals(11, QuestionType.all.size)
        assertEquals(QuestionType.SINGLE, QuestionType.normalize("unknown"))
        assertEquals(QuestionType.MULTI, QuestionType.normalize("MULTI"))
        assertEquals("多选", QuestionType.label("multi"))
        assertTrue(QuestionType.isObjective("single"))
        assertFalse(QuestionType.isObjective("short"))
    }
}
