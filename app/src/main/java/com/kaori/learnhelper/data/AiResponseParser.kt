package com.kaori.learnhelper.data

import com.google.gson.JsonParser

object AiResponseParser {
    fun extractJsonObject(raw: String): String {
        val cleaned = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val first = cleaned.indexOf('{')
        val last = cleaned.lastIndexOf('}')
        return if (first >= 0 && last > first) cleaned.substring(first, last + 1) else cleaned
    }

    fun extractJsonArray(raw: String): String {
        val cleaned = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val start = cleaned.indexOf('[')
        val end = cleaned.lastIndexOf(']')
        if (start >= 0 && end > start) return cleaned.substring(start, end + 1)
        val objStart = cleaned.indexOf('{')
        val objEnd = cleaned.lastIndexOf('}')
        if (objStart >= 0 && objEnd > objStart) {
            val obj = JsonParser.parseString(cleaned.substring(objStart, objEnd + 1)).asJsonObject
            val arr = obj.get("questions")?.takeIf { it.isJsonArray }?.asJsonArray
            return arr?.toString() ?: cleaned
        }
        return cleaned
    }
}
