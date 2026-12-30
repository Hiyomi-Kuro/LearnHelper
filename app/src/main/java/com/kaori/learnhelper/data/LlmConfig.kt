package com.kaori.learnhelper.data

import java.util.UUID

data class LlmConfig(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val apiBaseUrl: String = "https://opencode.ai/inference/go/openai/v1",
    val apiKey: String = "",
    val apiModel: String = "deepseek-v4.1-flash",
    val maxTokens: Int? = null,
    val temperature: Float? = null,
    val topP: Float? = null,
    val headersJson: String? = null,
    val customBodyJson: String? = null,
    val providerId: String = "",
    val supportsVision: Boolean = false,
    val supportsReasoning: Boolean = false,
    val supportsStructured: Boolean = false
)

data class ChatParams(
    val maxTokens: Int? = null,
    val temperature: Float? = null,
    val topP: Float? = null
) {
    fun mergeOver(base: LlmConfig): ChatParams = ChatParams(
        maxTokens = maxTokens ?: base.maxTokens,
        temperature = temperature ?: base.temperature,
        topP = topP ?: base.topP
    )
}

data class TokenUsage(
    val inputTokens: Long = 0,
    val outputTokens: Long = 0,
    val cacheTokens: Long = 0,
    val costUsd: Double = 0.0,
    val allowanceUsd: Double = 0.0,
    val requests: Long = 1
) {
    operator fun plus(other: TokenUsage) = TokenUsage(
        inputTokens + other.inputTokens,
        outputTokens + other.outputTokens,
        cacheTokens + other.cacheTokens,
        costUsd + other.costUsd,
        allowanceUsd + other.allowanceUsd,
        requests + other.requests
    )
}

data class ModelConnectionTestResult(
    val success: Boolean,
    val message: String,
    val latencyMs: Long = 0L,
    val sample: String? = null
)
