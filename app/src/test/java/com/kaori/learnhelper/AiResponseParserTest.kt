package com.kaori.learnhelper

import com.kaori.learnhelper.data.AiResponseParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AiResponseParserTest {
    @Test
    fun extractsJsonObjectFromCodeFenceAndProse() {
        val raw = "好的，结果如下：\n```json\n{\"explanation\":\"解析\",\"score\":0.9}\n```\n希望有帮助"
        val json = AiResponseParser.extractJsonObject(raw)
        assertTrue(json.startsWith("{"))
        assertTrue(json.endsWith("}"))
        assertTrue(json.contains("\"explanation\""))
    }

    @Test
    fun extractsJsonArrayAndWrappedQuestions() {
        assertEquals("[1,2,3]", AiResponseParser.extractJsonArray("```json\n[1,2,3]\n```"))
        val wrapped = "{\"questions\":[{\"question\":\"q\"}]}"
        assertEquals("[{\"question\":\"q\"}]", AiResponseParser.extractJsonArray(wrapped))
    }

    @Test
    fun malformedJsonFallsBackWithoutCrash() {
        assertEquals("not json", AiResponseParser.extractJsonObject("not json"))
        assertEquals("plain text", AiResponseParser.extractJsonArray("plain text"))
    }
}
