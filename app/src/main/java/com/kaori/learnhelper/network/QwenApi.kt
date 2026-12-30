package com.kaori.learnhelper.network

import com.kaori.learnhelper.data.ChatMessage
import com.kaori.learnhelper.data.ChatParams
import com.kaori.learnhelper.data.LlmConfig
import com.kaori.learnhelper.data.TokenUsage
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

class QwenApi {
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(300, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private val defaultSessionId: String = newSessionId()

    @Volatile
    var lastUsage: TokenUsage? = null
        private set

    fun chatStream(
        messages: List<ChatMessage>,
        config: LlmConfig,
        paramOverrides: ChatParams? = null,
        sessionId: String = defaultSessionId
    ): Flow<String> = flow {
        if (config.apiKey.isBlank()) throw Exception("请先在设置中配置 API Key")

        lastUsage = null
        val params = paramOverrides?.mergeOver(config) ?: ChatParams(
            maxTokens = config.maxTokens,
            temperature = config.temperature,
            topP = config.topP
        )
        val baseUrl = normalizeBaseUrl(config.apiBaseUrl)
        val isOpenCodeGateway = isOpenCodeGateway(baseUrl)
        val isDashScope = isDashScope(baseUrl)

        val messagesJson = JSONArray()
        messages.forEach { msg ->
            messagesJson.put(JSONObject().apply {
                put("role", msg.role)
                put("content", msg.content)
            })
        }

        val body = JSONObject().apply {
            put("model", config.apiModel)
            put("messages", messagesJson)
            put("stream", true)
            put("stream_options", JSONObject().put("include_usage", true))
            // DashScope-specific switch; other OpenAI-compatible gateways may reject unknown fields.
            if (isDashScope) put("enable_thinking", false)
            params.maxTokens?.let { put("max_tokens", it) }
            params.temperature?.let { put("temperature", it.toDouble()) }
            params.topP?.let { put("top_p", it.toDouble()) }
            applyCustomBody(this, config.customBodyJson)
        }

        val request = buildRequest(baseUrl, config, body.toString(), "text/event-stream", sessionId)
        val call = client.newCall(request)
        val job = currentCoroutineContext()[kotlinx.coroutines.Job]
        job?.invokeOnCompletion { call.cancel() }
        val response = call.execute()

        if (!response.isSuccessful) {
            val responseBody = response.body?.string() ?: ""
            val errorMsg = extractErrorMessage(responseBody)
            val hint = when (response.code) {
                401 -> "（API Key 无效或已过期）"
                402 -> "（账户余额不足）"
                403 -> "（没有权限，请确认已订阅 OpenCode Go 且工作区允许该模型）"
                429 -> "（请求过于频繁或额度已用尽）"
                else -> ""
            }
            throw Exception("API 错误 (${response.code})$hint: $errorMsg")
        }

        val reader = response.body?.byteStream()?.bufferedReader()
            ?: throw Exception("响应为空")

        reader.use { r ->
            var line = r.readLine()
            while (line != null) {
                val trimmed = line.trim()
                if (trimmed.startsWith("data:")) {
                    val data = trimmed.removePrefix("data:").trim()
                    if (data == "[DONE]") break
                    if (data.isNotEmpty()) {
                        val json = runCatching { JSONObject(data) }.getOrNull()
                        if (json != null) {
                            val streamError = json.opt("error")
                            if (streamError != null && streamError != JSONObject.NULL) {
                                val msg = when (streamError) {
                                    is JSONObject -> streamError.optString("message", streamError.toString())
                                    else -> streamError.toString()
                                }
                                throw Exception("API 流式错误: $msg")
                            }
                            if (json.optString("type") == "error") {
                                val msg = json.optJSONObject("error")?.optString("message")
                                    ?: json.optString("message")
                                throw Exception("API 流式错误: $msg")
                            }
                            val delta = json.optJSONArray("choices")
                                ?.optJSONObject(0)
                                ?.optJSONObject("delta")
                            val contentValue = delta?.opt("content")
                            val content = if (contentValue == null || contentValue == JSONObject.NULL) {
                                ""
                            } else {
                                contentValue.toString()
                            }
                            if (content.isNotEmpty()) emit(content)
                            parseUsage(json)?.let { lastUsage = it }
                        }
                    }
                }
                line = r.readLine()
            }
        }
    }.flowOn(Dispatchers.IO)

    suspend fun chat(
        messages: List<ChatMessage>,
        config: LlmConfig,
        paramOverrides: ChatParams? = null,
        sessionId: String = defaultSessionId
    ): String {
        val sb = StringBuilder()
        chatStream(messages, config, paramOverrides, sessionId).collect { sb.append(it) }
        return sb.toString()
    }

    /** Fetch OpenAI-compatible model IDs (used by the OpenCode Go model picker). */
    suspend fun fetchModels(apiBaseUrl: String, apiKey: String): List<String> = withContext(Dispatchers.IO) {
        val baseUrl = normalizeBaseUrl(apiBaseUrl)
        val request = Request.Builder()
            .url("$baseUrl/models")
            .header("Authorization", "Bearer $apiKey")
            .header("Accept", "application/json")
            .header("User-Agent", USER_AGENT)
            .apply {
                if (isOpenCodeGateway(baseUrl)) {
                    header("x-opencode-session", defaultSessionId)
                }
            }
            .get()
            .build()

        client.newCall(request).execute().use { response ->
            val responseBody = response.body?.string() ?: ""
            if (!response.isSuccessful) {
                throw Exception("获取模型列表失败 (${response.code}): ${extractErrorMessage(responseBody)}")
            }
            val data = JSONObject(responseBody).optJSONArray("data") ?: JSONArray()
            val result = mutableListOf<String>()
            for (i in 0 until data.length()) {
                val item = data.optJSONObject(i) ?: continue
                val type = item.optString("type", "chat")
                if (type.isNotEmpty() && type != "chat") continue
                val id = item.optString("id").trim()
                if (id.isNotEmpty()) result += id
            }
            result.distinct()
        }
    }

    private fun buildRequest(
        baseUrl: String,
        config: LlmConfig,
        body: String,
        accept: String,
        sessionId: String,
        extraHeaders: Map<String, String> = emptyMap()
    ): Request {
        val builder = Request.Builder()
            .url("$baseUrl/chat/completions")
            .header("Authorization", "Bearer ${config.apiKey}")
            .header("Content-Type", "application/json")
            .header("Accept", accept)
            .header("User-Agent", USER_AGENT)
            .apply {
                if (isOpenCodeGateway(baseUrl)) {
                    header("x-opencode-session", sessionId)
                }
            }
        parseHeaders(config.headersJson).forEach { (k, v) -> builder.header(k, v) }
        extraHeaders.forEach { (k, v) -> builder.header(k, v) }
        return builder.post(body.toRequestBody(JSON_CONTENT_TYPE)).build()
    }

    private fun parseHeaders(json: String?): Map<String, String> {
        if (json.isNullOrBlank()) return emptyMap()
        return try {
            val obj = JsonParser.parseString(json).asJsonObject
            obj.keySet().associateWith { obj.get(it).asString }
        } catch (_: Exception) { emptyMap() }
    }

    private fun applyCustomBody(body: JSONObject, json: String?) {
        if (json.isNullOrBlank()) return
        try {
            val obj = JSONObject(json)
            obj.keys().forEach { key ->
                if (!body.has(key)) body.put(key, obj.get(key))
            }
        } catch (_: Exception) { }
    }

    /** Non-streaming completion used by batch tasks, analysis reports, and structured extraction. */
    suspend fun complete(
        messages: List<ChatMessage>,
        config: LlmConfig,
        paramOverrides: ChatParams? = null,
        sessionId: String = defaultSessionId,
        responseFormatJson: String? = null
    ): Pair<String, TokenUsage?> = withContext(Dispatchers.IO) {
        if (config.apiKey.isBlank()) throw Exception("请先在设置中配置 API Key")
        lastUsage = null
        val baseUrl = normalizeBaseUrl(config.apiBaseUrl)
        val params = paramOverrides?.mergeOver(config) ?: ChatParams(config.maxTokens, config.temperature, config.topP)
        val arr = JSONArray()
        messages.forEach { msg ->
            arr.put(JSONObject().apply {
                put("role", msg.role)
                put("content", msg.content)
            })
        }
        val body = JSONObject().apply {
            put("model", config.apiModel)
            put("messages", arr)
            put("stream", false)
            if (isDashScope(baseUrl)) put("enable_thinking", false)
            params.maxTokens?.let { put("max_tokens", it) }
            params.temperature?.let { put("temperature", it.toDouble()) }
            params.topP?.let { put("top_p", it.toDouble()) }
            if (!responseFormatJson.isNullOrBlank()) {
                runCatching { put("response_format", JSONObject(responseFormatJson)) }
            }
            applyCustomBody(this, config.customBodyJson)
        }
        val request = buildRequest(baseUrl, config, body.toString(), "application/json", sessionId)
        val call = client.newCall(request)
        val job = currentCoroutineContext()[kotlinx.coroutines.Job]
        job?.invokeOnCompletion { call.cancel() }
        call.execute().use { response ->
            val responseBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val hint = when (response.code) {
                    401 -> "（API Key 无效或已过期）"
                    402 -> "（账户余额不足）"
                    403 -> "（没有权限或未订阅）"
                    429 -> "（请求过于频繁或额度已用尽）"
                    else -> ""
                }
                throw Exception("API 错误 (${response.code})$hint: ${extractErrorMessage(responseBody)}")
            }
            val json = JSONObject(responseBody)
            val text = json.optJSONArray("choices")
                ?.optJSONObject(0)
                ?.optJSONObject("message")
                ?.optString("content")
                .orEmpty()
            val usage = parseUsage(json)
            lastUsage = usage
            text to usage
        }
    }

    suspend fun testConnection(config: LlmConfig): com.kaori.learnhelper.data.ModelConnectionTestResult = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        try {
            val (text, _) = complete(
                messages = listOf(ChatMessage("user", "Reply with OK only.")),
                config = config.copy(maxTokens = config.maxTokens ?: 16, temperature = 0f),
                paramOverrides = ChatParams(maxTokens = 16, temperature = 0f, topP = null)
            )
            com.kaori.learnhelper.data.ModelConnectionTestResult(
                success = true,
                message = "连接成功，耗时 ${System.currentTimeMillis() - started}ms",
                latencyMs = System.currentTimeMillis() - started,
                sample = text.take(120)
            )
        } catch (e: Exception) {
            com.kaori.learnhelper.data.ModelConnectionTestResult(
                success = false,
                message = e.message ?: "连接失败",
                latencyMs = System.currentTimeMillis() - started
            )
        }
    }

    private fun parseUsage(json: JSONObject): TokenUsage? {
        val usage = json.optJSONObject("usage") ?: return null
        val opencode = usage.optJSONObject("opencode")
        val opencodeTokens = opencode?.optJSONObject("tokens")

        val inputTokens = usage.optLong("prompt_tokens", 0)
            .takeIf { it > 0 }
            ?: usage.optLong("input_tokens", 0)
            .takeIf { it > 0 }
            ?: opencodeTokens?.optLong("input", 0)
            ?: 0L

        val outputTokens = usage.optLong("completion_tokens", 0)
            .takeIf { it > 0 }
            ?: usage.optLong("output_tokens", 0)
            .takeIf { it > 0 }
            ?: opencodeTokens?.optLong("output", 0)
            ?: 0L

        val cacheTokens = usage.optJSONObject("prompt_tokens_details")
            ?.optLong("cached_tokens", 0)
            ?.takeIf { it > 0 }
            ?: usage.optLong("prompt_cache_hit_tokens", 0)
                .takeIf { it > 0 }
            ?: opencodeTokens?.optLong("cache_read", 0)
            ?: 0L

        val costUsd = usage.optDouble("cost", 0.0).takeIf { it.isFinite() && it > 0.0 } ?: 0.0
        val allowanceUsd = opencode?.optDouble("allowance", 0.0)
            ?.takeIf { it.isFinite() && it > 0.0 } ?: 0.0

        if (inputTokens == 0L && outputTokens == 0L && cacheTokens == 0L && costUsd == 0.0) return null

        return TokenUsage(
            inputTokens = inputTokens,
            outputTokens = outputTokens,
            cacheTokens = cacheTokens,
            costUsd = costUsd,
            allowanceUsd = allowanceUsd
        )
    }

    private fun extractErrorMessage(responseBody: String): String {
        if (responseBody.isBlank()) return "无响应内容"
        return try {
            val root = JSONObject(responseBody)
            val error = root.opt("error")
            when (error) {
                is JSONObject -> error.optString("message").ifBlank { error.toString() }
                is String -> error
                else -> root.optString("message").ifBlank { responseBody.take(500) }
            }
        } catch (_: Exception) {
            responseBody.take(500)
        }
    }

    companion object {
        private const val USER_AGENT = "LearnHelper/1.02 (Android; com.kaori.learnhelper)"
        private const val OPENCODE_GO_BASE_URL = "https://opencode.ai/inference/go/openai/v1"
        private val JSON_CONTENT_TYPE = "application/json".toMediaType()

        fun newSessionId(): String = "ses_" + UUID.randomUUID().toString().replace("-", "")

        fun isOpenCodeGo(baseUrl: String): Boolean =
            normalizeBaseUrl(baseUrl) == OPENCODE_GO_BASE_URL

        private fun isOpenCodeGateway(baseUrl: String): Boolean {
            val normalized = normalizeBaseUrl(baseUrl)
            return normalized.startsWith("https://opencode.ai/inference/")
        }

        private fun isDashScope(baseUrl: String): Boolean {
            val normalized = normalizeBaseUrl(baseUrl)
            return normalized.contains("dashscope.aliyuncs.com") ||
                normalized.contains("dashscope-intl.aliyuncs.com")
        }

        private fun normalizeBaseUrl(url: String): String = url.trim().trimEnd('/')
    }
}
