package com.kaori.learnhelper.data

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class PreferenceManager(context: Context) {
    private val appContext = context.applicationContext
    private val prefs: SharedPreferences = appContext.getSharedPreferences("learn_helper", Context.MODE_PRIVATE)
    private val gson = Gson()
    private val secureStore = SecureStore(appContext)

    companion object {
        const val DEFAULT_CHAT_PROMPT = "你是一位考试辅导老师。请简洁明了地解答学生关于以下题目的疑惑，回答要精炼，避免冗余。"
        const val DEFAULT_ANALYSIS_PROMPT = "你是一位考试辅导老师。请简洁地分析刷题结果，每个要点用1-2句话概括，不要展开过多。"
        const val DEFAULT_PROFILE_ID = "default"
        private const val KEY_PREFIX_SECRET = "llm_key_"
        private const val KEY_WEBDAV_PASSWORD = "webdav_password"
    }

    init {
        migrateLegacyApiKeys()
    }

    // ==================== LLM Configs (API Key encrypted) ====================

    fun getLlmConfigs(): List<LlmConfig> {
        val json = prefs.getString("llm_configs", null) ?: migrateOldConfig().let { return it }
        val list = try {
            val type = object : TypeToken<List<LlmConfig>>() {}.type
            gson.fromJson<List<LlmConfig>>(json, type) ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
        return list.map { hydrateConfig(it) }
    }

    fun saveLlmConfigs(configs: List<LlmConfig>) {
        val sanitized = configs.map { config ->
            if (config.apiKey.isNotBlank()) {
                secureStore.putSecret(KEY_PREFIX_SECRET + config.id, config.apiKey)
            }
            config.copy(apiKey = "")
        }
        prefs.edit().putString("llm_configs", gson.toJson(sanitized)).apply()
    }

    private fun hydrateConfig(config: LlmConfig): LlmConfig {
        val storedKey = secureStore.getSecret(KEY_PREFIX_SECRET + config.id)
        if (storedKey != null) return config.copy(apiKey = storedKey)
        if (config.apiKey.isNotBlank()) {
            // Legacy plaintext config found; encrypt and rewrite immediately.
            secureStore.putSecret(KEY_PREFIX_SECRET + config.id, config.apiKey)
            return config.copy(apiKey = config.apiKey)
        }
        return config
    }

    private fun migrateLegacyApiKeys() {
        val json = prefs.getString("llm_configs", null) ?: return
        try {
            val type = object : TypeToken<List<LlmConfig>>() {}.type
            val list = gson.fromJson<List<LlmConfig>>(json, type) ?: return
            if (list.any { it.apiKey.isNotBlank() }) {
                saveLlmConfigs(list)
            }
        } catch (_: Exception) {
        }
    }

    var activeLlmConfigId: String
        get() = prefs.getString("active_llm_config_id", "") ?: ""
        set(value) = prefs.edit().putString("active_llm_config_id", value).apply()

    fun getActiveLlmConfig(): LlmConfig? {
        val configs = getLlmConfigs()
        return configs.find { it.id == activeLlmConfigId } ?: configs.firstOrNull()
    }

    fun addLlmConfig(config: LlmConfig) {
        val configs = getLlmConfigs() + config
        saveLlmConfigs(configs)
        if (configs.size == 1) activeLlmConfigId = config.id
    }

    fun updateLlmConfig(config: LlmConfig) {
        if (config.apiKey.isBlank()) {
            val oldKey = secureStore.getSecret(KEY_PREFIX_SECRET + config.id)
            if (!oldKey.isNullOrBlank()) secureStore.putSecret(KEY_PREFIX_SECRET + config.id, oldKey)
        }
        saveLlmConfigs(getLlmConfigs().map { if (it.id == config.id) config else it })
    }

    fun deleteLlmConfig(id: String) {
        val configs = getLlmConfigs().filter { it.id != id }
        secureStore.remove(KEY_PREFIX_SECRET + id)
        saveLlmConfigs(configs)
        if (activeLlmConfigId == id) {
            activeLlmConfigId = configs.firstOrNull()?.id ?: ""
        }
        val bindings = getTaskModelBindings().toMutableMap()
        bindings.entries.removeAll { it.value == id }
        saveTaskModelBindings(bindings)
    }

    /** Migrate old single-config fields to new multi-config */
    private fun migrateOldConfig(): List<LlmConfig> {
        val oldKey = prefs.getString("api_key", "") ?: ""
        val oldModel = prefs.getString("api_model", "") ?: ""
        val oldUrl = prefs.getString("api_base_url", "") ?: ""
        if (oldKey.isBlank() && oldModel.isBlank()) return emptyList()
        val config = LlmConfig(
            name = oldModel.ifBlank { "默认配置" },
            apiBaseUrl = oldUrl.ifBlank { "https://opencode.ai/inference/go/openai/v1" },
            apiKey = oldKey,
            apiModel = oldModel.ifBlank { "deepseek-v4.1-flash" }
        )
        saveLlmConfigs(listOf(config))
        activeLlmConfigId = config.id
        prefs.edit().remove("api_key").remove("api_model").remove("api_base_url").apply()
        return listOf(config)
    }

    fun exportLlmConfigsJson(includeApiKeys: Boolean = false): String {
        val configs = getLlmConfigs().map { if (includeApiKeys) it else it.copy(apiKey = "") }
        return gson.toJson(configs)
    }

    fun importLlmConfigsJson(json: String, overwrite: Boolean = false): Int {
        val type = object : TypeToken<List<LlmConfig>>() {}.type
        val imported: List<LlmConfig> = gson.fromJson(json, type) ?: emptyList()
        if (imported.isEmpty()) return 0
        val existing = if (overwrite) emptyList() else getLlmConfigs()
        val merged = existing.associateBy { it.id }.toMutableMap()
        imported.forEach { merged[it.id] = it }
        saveLlmConfigs(merged.values.toList())
        if (activeLlmConfigId.isBlank()) activeLlmConfigId = merged.keys.firstOrNull().orEmpty()
        return imported.size
    }

    // Legacy accessors
    var apiKey: String
        get() = getActiveLlmConfig()?.apiKey ?: ""
        set(value) { /* no-op */ }
    var apiModel: String
        get() = getActiveLlmConfig()?.apiModel ?: "deepseek-v4.1-flash"
        set(value) { /* no-op */ }
    var apiBaseUrl: String
        get() = getActiveLlmConfig()?.apiBaseUrl ?: ""
        set(value) { /* no-op */ }

    // ==================== Task model bindings ====================

    fun getTaskModelBindings(): Map<String, String> {
        val json = prefs.getString("task_model_bindings", null) ?: return emptyMap()
        return try {
            val type = object : TypeToken<Map<String, String>>() {}.type
            gson.fromJson<Map<String, String>>(json, type) ?: emptyMap()
        } catch (_: Exception) { emptyMap() }
    }

    fun saveTaskModelBindings(map: Map<String, String>) {
        prefs.edit().putString("task_model_bindings", gson.toJson(map)).apply()
    }

    fun getConfigForTask(taskType: String): LlmConfig? {
        val configs = getLlmConfigs()
        val boundId = getTaskModelBindings()[taskType]
        return configs.find { it.id == boundId }
            ?: configs.find { it.id == activeLlmConfigId }
            ?: configs.firstOrNull()
    }

    // ==================== Prompts with params ====================

    var chatSystemPrompt: String
        get() = prefs.getString("chat_system_prompt", null) ?: DEFAULT_CHAT_PROMPT
        set(value) = prefs.edit().putString("chat_system_prompt", value).apply()

    var analysisSystemPrompt: String
        get() = prefs.getString("analysis_system_prompt", null) ?: DEFAULT_ANALYSIS_PROMPT
        set(value) = prefs.edit().putString("analysis_system_prompt", value).apply()

    var chatPromptParams: ChatParams
        get() {
            val json = prefs.getString("chat_prompt_params", null) ?: return ChatParams()
            return try { gson.fromJson(json, ChatParams::class.java) } catch (_: Exception) { ChatParams() }
        }
        set(value) = prefs.edit().putString("chat_prompt_params", gson.toJson(value)).apply()

    var analysisPromptParams: ChatParams
        get() {
            val json = prefs.getString("analysis_prompt_params", null) ?: return ChatParams()
            return try { gson.fromJson(json, ChatParams::class.java) } catch (_: Exception) { ChatParams() }
        }
        set(value) = prefs.edit().putString("analysis_prompt_params", gson.toJson(value)).apply()

    fun resetPrompts() {
        prefs.edit()
            .remove("chat_system_prompt")
            .remove("analysis_system_prompt")
            .remove("chat_prompt_params")
            .remove("analysis_prompt_params")
            .apply()
    }

    // ==================== Token Usage ====================

    fun getTokenUsageMap(): Map<String, TokenUsage> {
        val json = prefs.getString("token_usage", null) ?: return emptyMap()
        return try {
            val type = object : TypeToken<Map<String, TokenUsage>>() {}.type
            gson.fromJson<Map<String, TokenUsage>>(json, type) ?: emptyMap()
        } catch (_: Exception) { emptyMap() }
    }

    fun getTokenUsageBreakdown(): Map<String, TokenUsage> {
        val json = prefs.getString("token_usage_breakdown", null) ?: return emptyMap()
        return try {
            val type = object : TypeToken<Map<String, TokenUsage>>() {}.type
            gson.fromJson<Map<String, TokenUsage>>(json, type) ?: emptyMap()
        } catch (_: Exception) { emptyMap() }
    }

    fun addTokenUsage(config: LlmConfig, usage: TokenUsage, taskType: String = "chat") {
        val key = "${config.apiBaseUrl}|${config.apiModel}"
        val map = getTokenUsageMap().toMutableMap()
        map[key] = (map[key] ?: TokenUsage(requests = 0)) + usage
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val host = runCatching { java.net.URI(config.apiBaseUrl).host }.getOrDefault(config.apiBaseUrl)
        val bKey = "$day|${config.providerId.ifBlank { host }}|${config.apiModel}|$taskType"
        val breakdown = getTokenUsageBreakdown().toMutableMap()
        breakdown[bKey] = (breakdown[bKey] ?: TokenUsage(requests = 0)) + usage
        prefs.edit()
            .putString("token_usage", gson.toJson(map))
            .putString("token_usage_breakdown", gson.toJson(breakdown))
            .apply()
    }

    fun clearTokenUsage() {
        prefs.edit().remove("token_usage").remove("token_usage_breakdown").apply()
    }

    // ==================== Legacy Quiz preferences ====================

    var quizProgress: Int
        get() = prefs.getInt("quiz_progress", 0)
        set(value) = prefs.edit().putInt("quiz_progress", value).apply()

    var quizRandomSeed: Long
        get() = prefs.getLong("quiz_random_seed", System.nanoTime())
        set(value) = prefs.edit().putLong("quiz_random_seed", value).apply()

    var quizIsRandomMode: Boolean
        get() = prefs.getBoolean("quiz_is_random", true)
        set(value) = prefs.edit().putBoolean("quiz_is_random", value).apply()

    var quizIsReciteMode: Boolean
        get() = prefs.getBoolean("quiz_is_recite", false)
        set(value) = prefs.edit().putBoolean("quiz_is_recite", value).apply()

    // ==================== Appearance ====================

    var themeMode: String
        get() = prefs.getString("theme_mode", "system") ?: "system"
        set(value) = prefs.edit().putString("theme_mode", value).apply()

    var dynamicColor: Boolean
        get() = prefs.getBoolean("dynamic_color", true)
        set(value) = prefs.edit().putBoolean("dynamic_color", value).apply()

    var questionFontScale: Float
        get() = prefs.getFloat("font_scale_question", 1f)
        set(value) = prefs.edit().putFloat("font_scale_question", value).apply()

    var optionFontScale: Float
        get() = prefs.getFloat("font_scale_option", 1f)
        set(value) = prefs.edit().putFloat("font_scale_option", value).apply()

    var explanationFontScale: Float
        get() = prefs.getFloat("font_scale_explanation", 1f)
        set(value) = prefs.edit().putFloat("font_scale_explanation", value).apply()

    var chatFontScale: Float
        get() = prefs.getFloat("font_scale_chat", 1f)
        set(value) = prefs.edit().putFloat("font_scale_chat", value).apply()

    var lineSpacingScale: Float
        get() = prefs.getFloat("line_spacing_scale", 1f)
        set(value) = prefs.edit().putFloat("line_spacing_scale", value).apply()

    var readingDensity: String
        get() = prefs.getString("reading_density", "comfortable") ?: "comfortable"
        set(value) = prefs.edit().putString("reading_density", value).apply()

    var immersiveQuiz: Boolean
        get() = prefs.getBoolean("immersive_quiz", false)
        set(value) = prefs.edit().putBoolean("immersive_quiz", value).apply()

    var tabletTwoPane: Boolean
        get() = prefs.getBoolean("tablet_two_pane", true)
        set(value) = prefs.edit().putBoolean("tablet_two_pane", value).apply()

    // ==================== Quiz behavior ====================

    var autoSubmitSingle: Boolean
        get() = prefs.getBoolean("auto_submit_single", true)
        set(value) = prefs.edit().putBoolean("auto_submit_single", value).apply()

    var autoAdvance: Boolean
        get() = prefs.getBoolean("auto_advance", false)
        set(value) = prefs.edit().putBoolean("auto_advance", value).apply()

    var autoAdvanceDelayMs: Long
        get() = prefs.getLong("auto_advance_delay_ms", 1200L)
        set(value) = prefs.edit().putLong("auto_advance_delay_ms", value).apply()

    var shuffleOptions: Boolean
        get() = prefs.getBoolean("shuffle_options", false)
        set(value) = prefs.edit().putBoolean("shuffle_options", value).apply()

    var showAnswerInQuiz: Boolean
        get() = prefs.getBoolean("show_answer_in_quiz", true)
        set(value) = prefs.edit().putBoolean("show_answer_in_quiz", value).apply()

    var showExplanationInQuiz: Boolean
        get() = prefs.getBoolean("show_explanation_in_quiz", true)
        set(value) = prefs.edit().putBoolean("show_explanation_in_quiz", value).apply()

    var showNumberInQuiz: Boolean
        get() = prefs.getBoolean("show_number_in_quiz", true)
        set(value) = prefs.edit().putBoolean("show_number_in_quiz", value).apply()

    var showTagInQuiz: Boolean
        get() = prefs.getBoolean("show_tag_in_quiz", true)
        set(value) = prefs.edit().putBoolean("show_tag_in_quiz", value).apply()

    var volumeKeysNav: Boolean
        get() = prefs.getBoolean("volume_keys_nav", false)
        set(value) = prefs.edit().putBoolean("volume_keys_nav", value).apply()

    var gestureNav: Boolean
        get() = prefs.getBoolean("gesture_nav", true)
        set(value) = prefs.edit().putBoolean("gesture_nav", value).apply()

    // ==================== TTS ====================

    var ttsSpeed: Float
        get() = prefs.getFloat("tts_speed", 1f)
        set(value) = prefs.edit().putFloat("tts_speed", value).apply()

    var ttsLanguage: String
        get() = prefs.getString("tts_language", "zh-CN") ?: "zh-CN"
        set(value) = prefs.edit().putString("tts_language", value).apply()

    var ttsAutoRead: Boolean
        get() = prefs.getBoolean("tts_auto_read", false)
        set(value) = prefs.edit().putBoolean("tts_auto_read", value).apply()

    // ==================== Notifications ====================

    var notificationsEnabled: Boolean
        get() = prefs.getBoolean("notifications_enabled", false)
        set(value) = prefs.edit().putBoolean("notifications_enabled", value).apply()

    var dailyNotificationHour: Int
        get() = prefs.getInt("daily_notification_hour", 20)
        set(value) = prefs.edit().putInt("daily_notification_hour", value).apply()

    var dailyNotificationMinute: Int
        get() = prefs.getInt("daily_notification_minute", 0)
        set(value) = prefs.edit().putInt("daily_notification_minute", value).apply()

    // ==================== Review / wrong book / goals ====================

    var dailyNewLimit: Int
        get() = prefs.getInt("daily_new_limit", 20)
        set(value) = prefs.edit().putInt("daily_new_limit", value).apply()

    var dailyReviewLimit: Int
        get() = prefs.getInt("daily_review_limit", 100)
        set(value) = prefs.edit().putInt("daily_review_limit", value).apply()

    var desiredRetention: Float
        get() = prefs.getFloat("desired_retention", 0.9f)
        set(value) = prefs.edit().putFloat("desired_retention", value.coerceIn(0.5f, 0.99f)).apply()

    var autoArchiveWrongStreak: Int
        get() = prefs.getInt("auto_archive_wrong_streak", 0)
        set(value) = prefs.edit().putInt("auto_archive_wrong_streak", value).apply()

    var activeProfileId: String
        get() = prefs.getString("active_profile_id", DEFAULT_PROFILE_ID) ?: DEFAULT_PROFILE_ID
        set(value) = prefs.edit().putString("active_profile_id", value).apply()

    // ==================== Backup / Sync ====================

    var autoBackupEnabled: Boolean
        get() = prefs.getBoolean("auto_backup_enabled", false)
        set(value) = prefs.edit().putBoolean("auto_backup_enabled", value).apply()

    var backupIntervalDays: Int
        get() = prefs.getInt("backup_interval_days", 7)
        set(value) = prefs.edit().putInt("backup_interval_days", value.coerceAtLeast(1)).apply()

    var backupKeepCount: Int
        get() = prefs.getInt("backup_keep_count", 5)
        set(value) = prefs.edit().putInt("backup_keep_count", value.coerceAtLeast(1)).apply()

    var lastBackupAt: Long
        get() = prefs.getLong("last_backup_at", 0L)
        set(value) = prefs.edit().putLong("last_backup_at", value).apply()

    var autoCheckSubscriptions: Boolean
        get() = prefs.getBoolean("auto_check_subscriptions", false)
        set(value) = prefs.edit().putBoolean("auto_check_subscriptions", value).apply()

    var webDavUrl: String
        get() = prefs.getString("webdav_url", "") ?: ""
        set(value) = prefs.edit().putString("webdav_url", value).apply()

    var webDavUser: String
        get() = prefs.getString("webdav_user", "") ?: ""
        set(value) = prefs.edit().putString("webdav_user", value).apply()

    var webDavPassword: String
        get() = secureStore.getSecret(KEY_WEBDAV_PASSWORD) ?: ""
        set(value) = secureStore.putSecret(KEY_WEBDAV_PASSWORD, value)

    var webDavAutoSync: Boolean
        get() = prefs.getBoolean("webdav_auto_sync", false)
        set(value) = prefs.edit().putBoolean("webdav_auto_sync", value).apply()

    var syncthingFolder: String
        get() = prefs.getString("syncthing_folder", "") ?: ""
        set(value) = prefs.edit().putString("syncthing_folder", value).apply()

    // ==================== External AI / sharing ====================

    var externalAiPackage: String
        get() = prefs.getString("external_ai_package", "com.openai.chatgpt") ?: "com.openai.chatgpt"
        set(value) = prefs.edit().putString("external_ai_package", value).apply()

    var externalAiUrl: String
        get() = prefs.getString("external_ai_url", "") ?: ""
        set(value) = prefs.edit().putString("external_ai_url", value).apply()

    // ==================== Export / import all settings for backup ====================

    fun exportSettingsMap(excludeSecrets: Boolean = true): Map<String, Any?> {
        val map = prefs.all.toMutableMap()
        map.remove("llm_configs")
        map.remove("api_key")
        if (excludeSecrets) {
            map.keys.removeAll { it.startsWith("webdav_") }
        }
        return map
    }

    fun importSettingsMap(map: Map<String, Any?>) {
        val editor = prefs.edit()
        map.forEach { (key, value) ->
            when (value) {
                null -> editor.remove(key)
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is String -> editor.putString(key, value)
            }
        }
        editor.apply()
    }
}
