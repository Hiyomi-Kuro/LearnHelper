package com.kaori.learnhelper.data

data class QuizSummaryItem(
    val id: Long,
    val timestamp: Long,
    val totalCount: Int,
    val correctCount: Int,
    val wrongCount: Int,
    val accuracy: Float,
    val aiAnalysis: String?,
    val wrongDetails: List<WrongDetail>,
    val examMode: Boolean = false,
    val score: Float? = null,
    val maxScore: Float = 0f,
    val durationMs: Long = 0L,
    val mode: String? = null,
    val sessionId: String? = null
)

data class WrongDetail(
    val question: String,
    val options: Map<String, String> = emptyMap(),
    val userAnswer: String,
    val correctAnswer: String,
    val explanation: String? = null
)
