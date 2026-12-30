package com.kaori.learnhelper.ui.screen

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kaori.learnhelper.data.AppRepository
import com.kaori.learnhelper.data.ChatParams
import com.kaori.learnhelper.data.LlmConfig
import com.kaori.learnhelper.data.TokenUsage
import com.kaori.learnhelper.data.db.SyncStateEntity
import com.kaori.learnhelper.network.QwenApi
import com.kaori.learnhelper.ui.AppUiState
import com.kaori.learnhelper.ui.LearnViewModel
import com.kaori.learnhelper.ui.components.AppCard
import com.kaori.learnhelper.ui.components.AppTopBar
import com.kaori.learnhelper.ui.components.SectionTitle
import kotlinx.coroutines.launch

private const val OPENCODE_GO_BASE = "https://opencode.ai/inference/go/openai/v1"

data class ProviderTemplate(
    val name: String,
    val apiBaseUrl: String,
    val models: List<String>,
    val supportsModelDiscovery: Boolean = false,
    val hint: String? = null
)

val providerTemplates = listOf(
    ProviderTemplate(
        "OpenCode Go", OPENCODE_GO_BASE,
        listOf("deepseek-v4.1-flash", "glm-5.3", "kimi-k3", "minimax-m4", "claude-haiku-5-5", "gpt-6-luna", "grok-4.7", "qwen3.8-max", "qwen3.8-flash", "mimo-v2.6-flash", "hy4-flash", "glm-5.4", "kimi-k3.2-flash", "step-5"),
        supportsModelDiscovery = true,
        hint = "在 https://opencode.ai/console 创建 API Key（oc_sk_...），需要订阅 OpenCode Go；请求自动携带 x-opencode-session。"
    ),
    ProviderTemplate("OpenAI", "https://api.openai.com/v1", listOf("gpt-4o", "gpt-4o-mini", "gpt-4.1", "o3", "o4-mini")),
    ProviderTemplate("Claude", "https://api.anthropic.com/v1", listOf("claude-sonnet-4-5-20250514", "claude-haiku-4-5-20251001")),
    ProviderTemplate("Google Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", listOf("gemini-2.5-pro", "gemini-2.5-flash", "gemini-2.0-flash")),
    ProviderTemplate("阿里云百炼", "https://dashscope.aliyuncs.com/compatible-mode/v1", listOf("qwen3.5-plus", "qwen-plus", "qwen-turbo", "qwen-max")),
    ProviderTemplate("DeepSeek", "https://api.deepseek.com/v1", listOf("deepseek-chat", "deepseek-reasoner")),
    ProviderTemplate("腾讯云混元", "https://api.hunyuan.cloud.tencent.com/v1", listOf("hunyuan-pro", "hunyuan-standard")),
    ProviderTemplate("xAI Grok", "https://api.x.ai/v1", listOf("grok-3", "grok-3-mini")),
    ProviderTemplate("硅基流动", "https://api.siliconflow.cn/v1", listOf("Qwen/Qwen3-235B-A22B", "deepseek-ai/DeepSeek-V3")),
    ProviderTemplate("Moonshot", "https://api.moonshot.cn/v1", listOf("moonshot-v1-auto", "moonshot-v1-32k")),
    ProviderTemplate("智谱 AI", "https://open.bigmodel.cn/api/paas/v4", listOf("glm-4-plus", "glm-4-flash"))
)

@Composable
fun SettingsScreen(
    vm: LearnViewModel,
    state: AppUiState,
    onOpenBackup: () -> Unit,
    onOpenAiTasks: () -> Unit,
    onOpenKnowledge: () -> Unit,
    onOpenImport: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onRequestStorageAccess: () -> Unit,
    onThemeChanged: () -> Unit
) {
    val repo = vm.repo
    val prefs = repo.prefs
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var configs by remember { mutableStateOf(prefs.getLlmConfigs()) }
    var activeConfigId by remember { mutableStateOf(prefs.activeLlmConfigId) }
    var usageMap by remember { mutableStateOf(prefs.getTokenUsageMap()) }
    var breakdown by remember { mutableStateOf(prefs.getTokenUsageBreakdown()) }
    var showConfigDialog by remember { mutableStateOf(false) }
    var editingConfig by remember { mutableStateOf<LlmConfig?>(null) }
    var templatePrefill by remember { mutableStateOf<ProviderTemplate?>(null) }
    var showDeleteConfig by remember { mutableStateOf<LlmConfig?>(null) }
    var showTaskBinding by remember { mutableStateOf(false) }
    var bindingTask by remember { mutableStateOf<String?>(null) }
    var showPrompts by remember { mutableStateOf(false) }
    var chatPrompt by remember { mutableStateOf(prefs.chatSystemPrompt) }
    var analysisPrompt by remember { mutableStateOf(prefs.analysisSystemPrompt) }
    var chatParams by remember { mutableStateOf(prefs.chatPromptParams) }
    var analysisParams by remember { mutableStateOf(prefs.analysisPromptParams) }
    var showChatParams by remember { mutableStateOf(false) }
    var showAnalysisParams by remember { mutableStateOf(false) }
    var showAdvanced by remember { mutableStateOf(false) }
    var showSync by remember { mutableStateOf(false) }
    var syncMessage by remember { mutableStateOf<String?>(null) }
    var syncing by remember { mutableStateOf(false) }
    var webdavUrl by remember { mutableStateOf(prefs.webDavUrl) }
    var webdavUser by remember { mutableStateOf(prefs.webDavUser) }
    var webdavPass by remember { mutableStateOf(prefs.webDavPassword) }
    var syncthingDir by remember { mutableStateOf(prefs.syncthingFolder) }
    var externalStatus by remember { mutableStateOf(state.externalSync) }

    LaunchedEffect(refresh, state.refreshKey) {
        configs = prefs.getLlmConfigs()
        activeConfigId = prefs.activeLlmConfigId
        usageMap = prefs.getTokenUsageMap()
        breakdown = prefs.getTokenUsageBreakdown()
        externalStatus = repo.externalSync.status.value
    }

    val exportConfigLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use {
                    it.write(prefs.exportLlmConfigsJson(includeApiKeys = false).toByteArray())
                } ?: error("无法写入")
            }.onSuccess { Toast.makeText(context, "模型配置已导出（不含 API Key）", Toast.LENGTH_SHORT).show() }
                .onFailure { Toast.makeText(context, "导出失败: ${it.message}", Toast.LENGTH_LONG).show() }
        }
    }
    val importConfigLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: error("无法读取")
                prefs.importLlmConfigsJson(text, overwrite = false)
            }.onSuccess { Toast.makeText(context, "已导入模型配置", Toast.LENGTH_SHORT).show(); refresh++ }
                .onFailure { Toast.makeText(context, "导入失败: ${it.message}", Toast.LENGTH_LONG).show() }
        }
    }

    Scaffold(topBar = { AppTopBar("设置") }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // ========== AI Model configs ==========
            SectionTitle("大模型配置")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(onClick = { editingConfig = null; templatePrefill = null; showConfigDialog = true }, modifier = Modifier.weight(1f)) { Text("手动添加配置") }
                OutlinedButton(onClick = { exportConfigLauncher.launch("learnhelper-models.json") }) { Text("导出") }
                OutlinedButton(onClick = { importConfigLauncher.launch(arrayOf("application/json", "*/*")) }) { Text("导入") }
            }
            if (configs.isEmpty()) {
                Text("或选择一个模板快速开始（API Key 使用 Android Keystore 加密保存）", style = MaterialTheme.typography.bodySmall)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    providerTemplates.forEach { template ->
                        FilterChip(
                            selected = false,
                            onClick = { editingConfig = null; templatePrefill = template; showConfigDialog = true },
                            label = { Text(template.name) }
                        )
                    }
                }
            }
            configs.forEach { config ->
                val isActive = config.id == activeConfigId
                AppCard(containerColor = if (isActive) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = isActive, onClick = {
                            prefs.activeLlmConfigId = config.id
                            activeConfigId = config.id
                            refresh++
                        })
                        Column(Modifier.weight(1f)) {
                            Text(config.name.ifBlank { config.apiModel }, fontWeight = FontWeight.Bold)
                            Text("${config.apiModel} | ${config.apiBaseUrl.take(42)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val caps = listOfNotNull(
                                if (config.supportsVision) "视觉" else null,
                                if (config.supportsReasoning) "推理" else null,
                                if (config.supportsStructured) "结构化" else null
                            ).joinToString("·")
                            if (caps.isNotBlank()) Text("能力：$caps", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
                        }
                        TextButton(onClick = { editingConfig = config; showConfigDialog = true }) { Text("编辑") }
                        if (configs.size > 1) TextButton(onClick = { showDeleteConfig = config }) { Text("删除", color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
            OutlinedButton(onClick = { showTaskBinding = true }, modifier = Modifier.fillMaxWidth()) { Text("按 AI 任务绑定默认模型") }

            Text(
                if (showPrompts) "提示词与参数（收起）" else "提示词与参数（展开）",
                modifier = Modifier.clickable { showPrompts = !showPrompts },
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold
            )
            if (showPrompts) {
                OutlinedTextField(chatPrompt, { chatPrompt = it }, label = { Text("答疑提示词") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                TextButton(onClick = { showChatParams = !showChatParams }) { Text(if (showChatParams) "收起答疑参数" else "展开答疑参数") }
                if (showChatParams) ParamEditor(chatParams) { chatParams = it }
                OutlinedTextField(analysisPrompt, { analysisPrompt = it }, label = { Text("分析提示词") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                TextButton(onClick = { showAnalysisParams = !showAnalysisParams }) { Text(if (showAnalysisParams) "收起分析参数" else "展开分析参数") }
                if (showAnalysisParams) ParamEditor(analysisParams) { analysisParams = it }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        prefs.chatSystemPrompt = chatPrompt.trim()
                        prefs.analysisSystemPrompt = analysisPrompt.trim()
                        prefs.chatPromptParams = chatParams
                        prefs.analysisPromptParams = analysisParams
                        Toast.makeText(context, "已保存", Toast.LENGTH_SHORT).show()
                    }, modifier = Modifier.weight(1f)) { Text("保存提示词") }
                    OutlinedButton(onClick = {
                        prefs.resetPrompts()
                        chatPrompt = prefs.chatSystemPrompt
                        analysisPrompt = prefs.analysisSystemPrompt
                        chatParams = ChatParams()
                        analysisParams = ChatParams()
                    }, modifier = Modifier.weight(1f)) { Text("恢复默认") }
                }
            }

            // ========== AI tools ==========
            SectionTitle("AI 能力")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onOpenAiTasks, modifier = Modifier.weight(1f)) { Text("AI 批量任务中心") }
                OutlinedButton(onClick = onOpenKnowledge, modifier = Modifier.weight(1f)) { Text("知识点管理") }
            }
            OutlinedButton(onClick = onOpenImport, modifier = Modifier.fillMaxWidth()) { Text("AI 题库生成 / 多格式导入导出") }

            // ========== Token stats ==========
            SectionTitle("Token 与费用统计")
            if (usageMap.isEmpty()) {
                Text("暂无消耗记录", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            } else {
                usageMap.forEach { (key, usage) ->
                    val parts = key.split("|", limit = 2)
                    AppCard {
                        Column {
                            Text(parts.getOrElse(1) { "" }, fontWeight = FontWeight.Bold)
                            Text("...${parts.getOrElse(0) { "" }.takeLast(36)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("输入: ${usage.inputTokens}", style = MaterialTheme.typography.labelSmall)
                                Text("输出: ${usage.outputTokens}", style = MaterialTheme.typography.labelSmall)
                                Text("缓存: ${usage.cacheTokens}", style = MaterialTheme.typography.labelSmall)
                            }
                            if (usage.costUsd > 0 || usage.allowanceUsd > 0 || usage.requests > 0) {
                                Text("请求 ${usage.requests} 次" + (if (usage.costUsd > 0) " · 费用 $${"%.4f".format(usage.costUsd)}" else "") + (if (usage.allowanceUsd > 0) " · 额度 $${"%.4f".format(usage.allowanceUsd)}" else ""), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
                            }
                        }
                    }
                }
                Text(
                    if (showAdvanced) "按日期/提供商/模型/任务细分（收起）" else "按日期/提供商/模型/任务细分（展开）",
                    modifier = Modifier.clickable { showAdvanced = !showAdvanced },
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelMedium
                )
                if (showAdvanced) {
                    breakdown.entries.sortedByDescending { it.value.inputTokens + it.value.outputTokens }.take(30).forEach { (key, usage) ->
                        val parts = key.split("|")
                        Text("${parts.getOrNull(0)} · ${parts.getOrNull(1)} · ${parts.getOrNull(3)} · in ${usage.inputTokens} out ${usage.outputTokens}", style = MaterialTheme.typography.labelSmall)
                    }
                }
                OutlinedButton(onClick = { prefs.clearTokenUsage(); refresh++ }, modifier = Modifier.fillMaxWidth()) { Text("清空统计") }
            }

            // ========== Backup / sync ==========
            SectionTitle("备份与同步")
            Button(onClick = onOpenBackup, modifier = Modifier.fillMaxWidth()) { Text("完整备份与恢复") }
            Text("外部 JSON 题库同步：${externalStatus.status} · ${externalStatus.message.ifBlank { "未同步" }}", style = MaterialTheme.typography.bodySmall)
            if (!repo.externalSync.hasStorageAccess()) {
                OutlinedButton(onClick = onRequestStorageAccess, modifier = Modifier.fillMaxWidth()) { Text("授予共享题库目录访问权限") }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { repo.externalSync.syncNow(); Toast.makeText(context, "开始扫描同步", Toast.LENGTH_SHORT).show() }, modifier = Modifier.weight(1f)) { Text("立即扫描共享题库") }
                    OutlinedButton(onClick = { refresh++ }, modifier = Modifier.weight(1f)) { Text("刷新状态") }
                }
            }
            Text(
                if (showSync) "WebDAV / Syncthing 同步（收起）" else "WebDAV / Syncthing 同步（展开）",
                modifier = Modifier.clickable { showSync = !showSync },
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold
            )
            if (showSync) {
                OutlinedTextField(webdavUrl, { webdavUrl = it }, label = { Text("WebDAV 地址（https://...）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(webdavUser, { webdavUser = it }, label = { Text("用户名") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(webdavPass, { webdavPass = it }, label = { Text("密码") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = prefs.webDavAutoSync, onCheckedChange = { prefs.webDavAutoSync = it; refresh++ })
                    Text("自动同步（每次启动/维护任务）", style = MaterialTheme.typography.bodySmall)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = {
                        prefs.webDavUrl = webdavUrl.trim(); prefs.webDavUser = webdavUser.trim(); prefs.webDavPassword = webdavPass
                        scope.launch { syncing = true; val res = repo.webDavSync.testConnection(); syncMessage = res.message; syncing = false }
                    }, enabled = !syncing) { Text("测试连接") }
                    Button(onClick = {
                        prefs.webDavUrl = webdavUrl.trim(); prefs.webDavUser = webdavUser.trim(); prefs.webDavPassword = webdavPass
                        scope.launch {
                            syncing = true
                            val res = repo.webDavSync.sync(mode = com.kaori.learnhelper.data.SyncMode.AUTO)
                            syncMessage = res.message + if (res.conflict) "（可再次选择合并/上传/下载）" else ""
                            syncing = false
                        }
                    }, enabled = !syncing) { Text("同步") }
                    OutlinedButton(onClick = {
                        prefs.webDavUrl = webdavUrl.trim(); prefs.webDavUser = webdavUser.trim(); prefs.webDavPassword = webdavPass
                        scope.launch { syncing = true; val res = repo.webDavSync.sync(mode = com.kaori.learnhelper.data.SyncMode.MERGE); syncMessage = res.message; syncing = false }
                    }, enabled = !syncing) { Text("合并") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = {
                        prefs.webDavUrl = webdavUrl.trim(); prefs.webDavUser = webdavUser.trim(); prefs.webDavPassword = webdavPass
                        scope.launch { syncing = true; val res = repo.webDavSync.sync(mode = com.kaori.learnhelper.data.SyncMode.PUSH); syncMessage = res.message; syncing = false }
                    }, enabled = !syncing) { Text("上传覆盖云端") }
                    OutlinedButton(onClick = {
                        prefs.webDavUrl = webdavUrl.trim(); prefs.webDavUser = webdavUser.trim(); prefs.webDavPassword = webdavPass
                        scope.launch { syncing = true; val res = repo.webDavSync.sync(mode = com.kaori.learnhelper.data.SyncMode.PULL); syncMessage = res.message; syncing = false }
                    }, enabled = !syncing) { Text("下载覆盖本地") }
                }
                if (syncing) CircularProgressIndicator(Modifier.height(20.dp))
                syncMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                Text("Syncthing 兼容目录", fontWeight = FontWeight.Bold)
                OutlinedTextField(syncthingDir, { syncthingDir = it }, label = { Text("设备上的共享目录绝对路径") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = {
                        prefs.syncthingFolder = syncthingDir.trim()
                        scope.launch { syncing = true; val res = repo.webDavSync.syncViaSyncthingFolder(); syncMessage = res.message; syncing = false }
                    }, enabled = !syncing) { Text("同步到 Syncthing 目录") }
                }
                Text("同步默认不包含 API Key；不会直接同步正在运行的 SQLite 文件。", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            // ========== Appearance ==========
            SectionTitle("外观与阅读")
            Text("主题模式", style = MaterialTheme.typography.labelMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("system" to "跟随系统", "light" to "浅色", "dark" to "深色").forEach { (v, l) ->
                    FilterChip(selected = prefs.themeMode == v, onClick = { prefs.themeMode = v; onThemeChanged() }, label = { Text(l) })
                }
            }
            SwitchRow("Material 3 动态取色", prefs.dynamicColor) { prefs.dynamicColor = it; onThemeChanged(); refresh++ }
            SliderRow("题干字体", prefs.questionFontScale, 0.8f..1.6f) { prefs.questionFontScale = it; refresh++ }
            SliderRow("选项字体", prefs.optionFontScale, 0.8f..1.6f) { prefs.optionFontScale = it; refresh++ }
            SliderRow("解析字体", prefs.explanationFontScale, 0.8f..1.6f) { prefs.explanationFontScale = it; refresh++ }
            SliderRow("聊天字体", prefs.chatFontScale, 0.8f..1.6f) { prefs.chatFontScale = it; refresh++ }
            SliderRow("行距", prefs.lineSpacingScale, 0.8f..1.6f) { prefs.lineSpacingScale = it; refresh++ }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = prefs.readingDensity == "comfortable", onClick = { prefs.readingDensity = "comfortable" }, label = { Text("舒适密度") })
                FilterChip(selected = prefs.readingDensity == "compact", onClick = { prefs.readingDensity = "compact" }, label = { Text("紧凑密度") })
            }
            SwitchRow("沉浸式刷题", prefs.immersiveQuiz) { prefs.immersiveQuiz = it; refresh++ }
            SwitchRow("平板/大屏双栏（题库与统计）", prefs.tabletTwoPane) { prefs.tabletTwoPane = it; refresh++ }

            // ========== Quiz behavior ==========
            SectionTitle("刷题与复习")
            SwitchRow("单选自动提交", prefs.autoSubmitSingle) { prefs.autoSubmitSingle = it; refresh++ }
            SwitchRow("答对自动跳转", prefs.autoAdvance) { prefs.autoAdvance = it; refresh++ }
            SliderRow("自动跳转延迟（毫秒）", prefs.autoAdvanceDelayMs / 1000f, 0.5f..5f) { prefs.autoAdvanceDelayMs = (it * 1000).toLong() }
            SwitchRow("选项随机排列", prefs.shuffleOptions) { prefs.shuffleOptions = it; refresh++ }
            SwitchRow("显示答案", prefs.showAnswerInQuiz) { prefs.showAnswerInQuiz = it; refresh++ }
            SwitchRow("显示解析", prefs.showExplanationInQuiz) { prefs.showExplanationInQuiz = it; refresh++ }
            SwitchRow("显示题号", prefs.showNumberInQuiz) { prefs.showNumberInQuiz = it; refresh++ }
            SwitchRow("显示标签", prefs.showTagInQuiz) { prefs.showTagInQuiz = it; refresh++ }
            SwitchRow("音量键翻题", prefs.volumeKeysNav) { prefs.volumeKeysNav = it; refresh++ }
            SwitchRow("手势翻题", prefs.gestureNav) { prefs.gestureNav = it; refresh++ }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField("${prefs.dailyNewLimit}", { prefs.dailyNewLimit = it.filter(Char::isDigit).toIntOrNull() ?: 20 }, label = { Text("每日新题上限") }, singleLine = true, modifier = Modifier.weight(1f))
                OutlinedTextField("${prefs.dailyReviewLimit}", { prefs.dailyReviewLimit = it.filter(Char::isDigit).toIntOrNull() ?: 100 }, label = { Text("每日复习上限") }, singleLine = true, modifier = Modifier.weight(1f))
            }
            SliderRow("目标记忆保留率 ${"%.0f".format(prefs.desiredRetention * 100)}%", prefs.desiredRetention, 0.7f..0.97f) { prefs.desiredRetention = it; refresh++ }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField("${prefs.autoArchiveWrongStreak}", { prefs.autoArchiveWrongStreak = it.filter(Char::isDigit).toIntOrNull() ?: 0 }, label = { Text("连对自动归档错题（0=关闭）") }, singleLine = true, modifier = Modifier.weight(1f))
            }

            // ========== TTS / notifications ==========
            SectionTitle("朗读与提醒")
            SliderRow("朗读语速", prefs.ttsSpeed, 0.5f..2f) { prefs.ttsSpeed = it; refresh++ }
            OutlinedTextField(prefs.ttsLanguage, { prefs.ttsLanguage = it; refresh++ }, label = { Text("朗读语言（如 zh-CN）") }, singleLine = true)
            SwitchRow("进入题目自动朗读", prefs.ttsAutoRead) { prefs.ttsAutoRead = it; refresh++ }
            SwitchRow("每日学习/复习提醒", prefs.notificationsEnabled) {
                prefs.notificationsEnabled = it
                if (it) onRequestNotificationPermission()
                com.kaori.learnhelper.notify.ReminderWorker.schedule(context, prefs.dailyNotificationHour, prefs.dailyNotificationMinute, it)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField("${prefs.dailyNotificationHour}", { prefs.dailyNotificationHour = (it.filter(Char::isDigit).toIntOrNull() ?: 20).coerceIn(0, 23) }, label = { Text("提醒小时") }, singleLine = true, modifier = Modifier.weight(1f))
                OutlinedTextField("${prefs.dailyNotificationMinute}", { prefs.dailyNotificationMinute = (it.filter(Char::isDigit).toIntOrNull() ?: 0).coerceIn(0, 59) }, label = { Text("提醒分钟") }, singleLine = true, modifier = Modifier.weight(1f))
            }
            TextButton(onClick = {
                com.kaori.learnhelper.notify.ReminderWorker.schedule(context, prefs.dailyNotificationHour, prefs.dailyNotificationMinute, prefs.notificationsEnabled)
                Toast.makeText(context, "提醒计划已更新", Toast.LENGTH_SHORT).show()
            }) { Text("应用提醒时间") }

            // ========== External AI ==========
            SectionTitle("外部 AI 跳转")
            OutlinedTextField(prefs.externalAiPackage, { prefs.externalAiPackage = it; refresh++ }, label = { Text("外部 AI 应用包名") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(prefs.externalAiUrl, { prefs.externalAiUrl = it; refresh++ }, label = { Text("外部 AI 链接（可选，优先于包名）") }, singleLine = true, modifier = Modifier.fillMaxWidth())

            SectionTitle("数据管理")
            OutlinedButton(onClick = onOpenImport, modifier = Modifier.fillMaxWidth()) { Text("导入 / 导出题库") }
            Text("内置执医题库与导入题库数据均保存在本地 Room 数据库；删除内置题库不会删除用户自建题库。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(24.dp))
        }
    }

    if (showConfigDialog) {
        LlmConfigDialog(
            qwenApi = vm.qwenApi,
            config = editingConfig,
            templatePrefill = templatePrefill,
            onSave = { config ->
                if (editingConfig != null) prefs.updateLlmConfig(config) else prefs.addLlmConfig(config)
                showConfigDialog = false
                refresh++
            },
            onDismiss = { showConfigDialog = false }
        )
    }
    showDeleteConfig?.let { config ->
        AlertDialog(
            onDismissRequest = { showDeleteConfig = null },
            title = { Text("删除模型配置") },
            text = { Text("确定删除「${config.name.ifBlank { config.apiModel }}」？对应 API Key 也会从加密存储移除。") },
            confirmButton = {
                TextButton(onClick = { prefs.deleteLlmConfig(config.id); showDeleteConfig = null; refresh++ }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { showDeleteConfig = null }) { Text("取消") } }
        )
    }
    if (showTaskBinding) {
        val bindings = prefs.getTaskModelBindings()
        val tasks = listOf(
            "chat" to "AI 答疑", "result_analysis" to "刷题结果分析", "period_report" to "周期学习报告",
            "explain" to "批量解析", "check_answer" to "答案检查", "translate" to "批量翻译",
            "generate_bank" to "AI 题库生成"
        )
        AlertDialog(
            onDismissRequest = { showTaskBinding = false },
            title = { Text("按任务绑定默认模型") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    tasks.forEach { (key, label) ->
                        val bound = bindings[key]?.let { id -> configs.find { it.id == id }?.name?.ifBlank { configs.find { it.id == id }?.apiModel } }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("$label：${bound ?: "跟随全局默认"}", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = { bindingTask = key }) { Text("选择") }
                        }
                    }
                    bindingTask?.let { key ->
                        Text("为 ${tasks.firstOrNull { it.first == key }?.second} 选择模型：", fontWeight = FontWeight.Bold)
                        TextButton(onClick = {
                            val map = prefs.getTaskModelBindings().toMutableMap(); map.remove(key); prefs.saveTaskModelBindings(map); bindingTask = null
                        }) { Text("使用全局默认") }
                        configs.forEach { cfg ->
                            TextButton(onClick = {
                                val map = prefs.getTaskModelBindings().toMutableMap(); map[key] = cfg.id; prefs.saveTaskModelBindings(map); bindingTask = null
                            }) { Text(cfg.name.ifBlank { cfg.apiModel }) }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showTaskBinding = false; bindingTask = null }) { Text("完成") } }
        )
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun SliderRow(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Column {
        Text("$label: ${"%.2f".format(value)}", style = MaterialTheme.typography.bodySmall)
        Slider(value = value.coerceIn(range.start, range.endInclusive), onValueChange = onChange, valueRange = range)
    }
}

@Composable
private fun ParamEditor(params: ChatParams, onChange: (ChatParams) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(params.maxTokens?.toString() ?: "", { onChange(params.copy(maxTokens = it.toIntOrNull())) }, label = { Text("max_tokens") }, singleLine = true, modifier = Modifier.weight(1f))
        OutlinedTextField(params.temperature?.toString() ?: "", { onChange(params.copy(temperature = it.toFloatOrNull())) }, label = { Text("temperature") }, singleLine = true, modifier = Modifier.weight(1f))
        OutlinedTextField(params.topP?.toString() ?: "", { onChange(params.copy(topP = it.toFloatOrNull())) }, label = { Text("top_p") }, singleLine = true, modifier = Modifier.weight(1f))
    }
}

@Composable
fun LlmConfigDialog(
    qwenApi: QwenApi,
    config: LlmConfig?,
    templatePrefill: ProviderTemplate? = null,
    onSave: (LlmConfig) -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(config?.name ?: templatePrefill?.name ?: "") }
    var url by remember { mutableStateOf(config?.apiBaseUrl ?: templatePrefill?.apiBaseUrl ?: OPENCODE_GO_BASE) }
    var key by remember { mutableStateOf(config?.apiKey ?: "") }
    var model by remember { mutableStateOf(config?.apiModel ?: templatePrefill?.models?.firstOrNull() ?: "deepseek-v4.1-flash") }
    var showKey by remember { mutableStateOf(false) }
    var headersJson by remember { mutableStateOf(config?.headersJson ?: "") }
    var customBody by remember { mutableStateOf(config?.customBodyJson ?: "") }
    var maxTokens by remember { mutableStateOf(config?.maxTokens?.toString() ?: "") }
    var temperature by remember { mutableStateOf(config?.temperature?.toString() ?: "") }
    var topP by remember { mutableStateOf(config?.topP?.toString() ?: "") }
    var supportsVision by remember { mutableStateOf(config?.supportsVision ?: false) }
    var supportsReasoning by remember { mutableStateOf(config?.supportsReasoning ?: false) }
    var supportsStructured by remember { mutableStateOf(config?.supportsStructured ?: false) }
    var showTemplates by remember { mutableStateOf(false) }
    var showAdvanced by remember { mutableStateOf(false) }
    var fetchedModels by remember { mutableStateOf<List<String>>(emptyList()) }
    var fetching by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }
    var testOk by remember { mutableStateOf<Boolean?>(null) }
    val matchedProvider = providerTemplates.find { url.trimEnd('/').startsWith(it.apiBaseUrl.trimEnd('/')) }
    val suggestions = fetchedModels.ifEmpty { matchedProvider?.models.orEmpty() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (config == null) "添加模型配置" else "编辑模型配置") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (showTemplates) "选择模板（收起）" else "选择模板（展开）", modifier = Modifier.clickable { showTemplates = !showTemplates }, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                if (showTemplates) {
                    providerTemplates.forEach { t ->
                        Card(onClick = {
                            name = t.name; url = t.apiBaseUrl; model = t.models.first(); fetchedModels = emptyList(); showTemplates = false
                        }, modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                            Column(Modifier.padding(8.dp)) {
                                Text(t.name, fontWeight = FontWeight.Bold)
                                Text(t.models.take(4).joinToString(", "), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
                OutlinedTextField(name, { name = it }, label = { Text("配置名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(url, { url = it }, label = { Text("API 地址") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(key, { key = it }, label = { Text("API Key（加密保存）") }, singleLine = true, visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(), trailingIcon = { TextButton(onClick = { showKey = !showKey }) { Text(if (showKey) "隐藏" else "显示") } }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(model, { model = it }, label = { Text("模型名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                matchedProvider?.hint?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (matchedProvider?.supportsModelDiscovery == true) {
                    OutlinedButton(onClick = {
                        fetching = true; testResult = null
                        scope.launch {
                            try { fetchedModels = qwenApi.fetchModels(url.trim(), key.trim()) }
                            catch (e: Exception) { testResult = e.message }
                            fetching = false
                        }
                    }, enabled = !fetching && key.isNotBlank()) {
                        if (fetching) CircularProgressIndicator(Modifier.width(14.dp).height(14.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(if (fetching) "获取中..." else "从 API 获取模型列表")
                    }
                }
                if (suggestions.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        suggestions.forEach { m ->
                            FilterChip(selected = model == m, onClick = { model = m }, label = { Text(m.take(20)) })
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = supportsVision, onClick = { supportsVision = !supportsVision }, label = { Text("视觉") })
                    FilterChip(selected = supportsReasoning, onClick = { supportsReasoning = !supportsReasoning }, label = { Text("推理") })
                    FilterChip(selected = supportsStructured, onClick = { supportsStructured = !supportsStructured }, label = { Text("结构化输出") })
                }
                OutlinedButton(onClick = {
                    testResult = null
                    scope.launch {
                        val res = qwenApi.testConnection(
                            LlmConfig(name = name, apiBaseUrl = url.trim(), apiKey = key.trim(), apiModel = model.trim(), headersJson = headersJson.takeIf { it.isNotBlank() })
                        )
                        testOk = res.success
                        testResult = res.message + (res.sample?.let { "\n返回：$it" } ?: "")
                    }
                }, enabled = key.isNotBlank() && model.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text("测试连接") }
                testResult?.let { Text(it, color = if (testOk == false) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
                Text(if (showAdvanced) "高级参数（收起）" else "高级参数（展开）", modifier = Modifier.clickable { showAdvanced = !showAdvanced }, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                if (showAdvanced) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(maxTokens, { maxTokens = it.filter(Char::isDigit) }, label = { Text("max_tokens") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(temperature, { temperature = it }, label = { Text("temperature") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(topP, { topP = it }, label = { Text("top_p") }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                    OutlinedTextField(headersJson, { headersJson = it }, label = { Text("自定义请求头 JSON，如 {\"X-Tenant\":\"a\"}") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(customBody, { customBody = it }, label = { Text("额外请求体 JSON（如兼容参数）") }, modifier = Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = {
            TextButton(enabled = key.isNotBlank() && model.isNotBlank(), onClick = {
                onSave(
                    LlmConfig(
                        id = config?.id ?: LlmConfig().id,
                        name = name.trim().ifBlank { model.trim() },
                        apiBaseUrl = url.trim(),
                        apiKey = key.trim(),
                        apiModel = model.trim(),
                        maxTokens = maxTokens.toIntOrNull(),
                        temperature = temperature.toFloatOrNull(),
                        topP = topP.toFloatOrNull(),
                        headersJson = headersJson.trim().ifBlank { null },
                        customBodyJson = customBody.trim().ifBlank { null },
                        providerId = matchedProvider?.name.orEmpty(),
                        supportsVision = supportsVision,
                        supportsReasoning = supportsReasoning,
                        supportsStructured = supportsStructured
                    )
                )
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}
