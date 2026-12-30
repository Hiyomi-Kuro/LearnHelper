package com.kaori.learnhelper.ui.screen

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.unit.dp
import com.kaori.learnhelper.data.AppRepository
import com.kaori.learnhelper.data.BackupInfo
import com.kaori.learnhelper.ui.components.AppTopBar
import com.kaori.learnhelper.ui.components.AppCard
import com.kaori.learnhelper.ui.components.SectionTitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun BackupScreen(
    repo: AppRepository,
    onBack: () -> Unit,
    onRefreshGlobal: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var backups by remember { mutableStateOf<List<BackupInfo>>(emptyList()) }
    var refresh by remember { mutableIntStateOf(0) }
    var password by remember { mutableStateOf("") }
    var includeSensitive by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var pendingRestore by remember { mutableStateOf<ByteArray?>(null) }
    var pendingRestoreName by remember { mutableStateOf("") }
    var restorePassword by remember { mutableStateOf("") }
    var showRestoreDialog by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<com.kaori.learnhelper.data.BackupManager.BackupPreview?>(null) }
    var restoreMode by remember { mutableStateOf(com.kaori.learnhelper.data.BackupManager.RestoreMode.MERGE) }
    var selBanks by remember { mutableStateOf(true) }
    var selLearning by remember { mutableStateOf(true) }
    var selAi by remember { mutableStateOf(true) }
    var selProfiles by remember { mutableStateOf(true) }
    var selSettings by remember { mutableStateOf(true) }
    val prefs = repo.prefs

    LaunchedEffect(refresh) { backups = repo.backupManager.listBackups() }

    val exportBackupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) {
            scope.launch {
                busy = true; message = null
                runCatching {
                    val bytes = withContext(Dispatchers.IO) { repo.backupManager.createBackupBytes(includeSensitive, password.ifBlank { null }) }
                    context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("无法写入")
                }.onSuccess { message = "备份已导出" }
                    .onFailure { message = "导出失败: ${it.message}" }
                busy = false
            }
        }
    }
    val importBackupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                busy = true; message = null
                runCatching {
                    val bytes = withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("无法读取文件")
                    }
                    pendingRestore = bytes
                    pendingRestoreName = uri.lastPathSegment ?: "备份文件"
                    restorePassword = ""
                    preview = repo.backupManager.preview(bytes, pendingRestoreName)
                    showRestoreDialog = true
                }.onFailure { message = "读取失败: ${it.message}" }
                busy = false
            }
        }
    }

    Scaffold(topBar = { AppTopBar("备份与恢复", onBack = onBack) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
            SectionTitle("创建备份")
            AppCard {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("备份包含题库、稳定 ID、学习档案、错题、收藏、笔记、答题历史、FSRS 复习状态、会话、AI 对话与任务、目标、预设和普通设置。", style = MaterialTheme.typography.bodySmall)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(checked = includeSensitive, onCheckedChange = { includeSensitive = it })
                        Text("包含 API Key / WebDAV 密码（必须设置加密密码）", style = MaterialTheme.typography.bodySmall)
                    }
                    OutlinedTextField(password, { password = it }, label = { Text("加密密码（可选；包含敏感配置时必填）") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            if (includeSensitive && password.isBlank()) {
                                message = "包含敏感配置时必须设置密码"
                            } else {
                                scope.launch {
                                    busy = true; message = null
                                    runCatching {
                                        val file = withContext(Dispatchers.IO) { repo.backupManager.saveBackupFile(includeSensitive, password.ifBlank { null }) }
                                        message = "已保存备份：${file.name}"
                                        refresh++
                                    }.onFailure { message = "备份失败: ${it.message}" }
                                    busy = false
                                }
                            }
                        }, enabled = !busy, modifier = Modifier.weight(1f)) { Text("保存到应用备份目录") }
                        OutlinedButton(onClick = {
                            if (includeSensitive && password.isBlank()) {
                                message = "包含敏感配置时必须设置密码"
                            } else {
                                val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
                                exportBackupLauncher.launch("learnhelper-$stamp.lhbackup")
                            }
                        }, enabled = !busy, modifier = Modifier.weight(1f)) { Text("导出备份文件") }
                    }
                    OutlinedButton(onClick = { importBackupLauncher.launch(arrayOf("*/*")) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("从文件恢复备份") }
                }
            }
            SectionTitle("自动备份")
            AppCard {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(checked = prefs.autoBackupEnabled, onCheckedChange = { prefs.autoBackupEnabled = it; refresh++ })
                        Text("启用定时自动备份（每日维护任务检查）", modifier = Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField("${prefs.backupIntervalDays}", { prefs.backupIntervalDays = it.filter(Char::isDigit).toIntOrNull() ?: 7; refresh++ }, label = { Text("间隔天数") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField("${prefs.backupKeepCount}", { prefs.backupKeepCount = it.filter(Char::isDigit).toIntOrNull() ?: 5; refresh++ }, label = { Text("保留数量") }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                    Text("上次备份：${if (prefs.lastBackupAt > 0) SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(prefs.lastBackupAt)) else "从未"}", style = MaterialTheme.typography.labelSmall)
                }
            }
            SectionTitle("应用备份目录（${backups.size}）")
            if (backups.isEmpty()) Text("暂无备份文件", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            backups.forEach { info ->
                AppCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(info.fileName, fontWeight = FontWeight.Bold)
                            Text(
                                "${SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(info.createdAt))} · ${"%.1f".format(info.sizeBytes / 1024.0)} KB" + if (info.encrypted) " · 已加密" else "",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                        TextButton(onClick = {
                            val bytes = repo.backupManager.readBackupFile(info.fileName)
                            if (bytes != null) {
                                pendingRestore = bytes; pendingRestoreName = info.fileName; pendingRestore = bytes
                                scope.launch {
                                    preview = repo.backupManager.preview(bytes, info.fileName, restorePassword.ifBlank { null })
                                    showRestoreDialog = true
                                }
                            }
                        }) { Text("恢复") }
                        TextButton(onClick = { repo.backupManager.deleteBackupFile(info.fileName); refresh++ }) { Text("删除", color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        }
    }

    if (showRestoreDialog) {
        AlertDialog(
            onDismissRequest = { showRestoreDialog = false },
            title = { Text("恢复备份") },
            text = {
                Column(Modifier.height(380.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    preview?.let { p ->
                        Text("文件：${p.fileName}", fontWeight = FontWeight.Bold)
                        Text("创建时间：${SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(p.createdAt))}", style = MaterialTheme.typography.bodySmall)
                        Text("题目 ${p.questionCount} · 表 ${p.tableCounts.size} · 设置 ${p.settingsCount}", style = MaterialTheme.typography.bodySmall)
                        if (!p.valid) {
                            Text(p.message, color = MaterialTheme.colorScheme.error)
                            if (p.encrypted) {
                                OutlinedTextField(restorePassword, { restorePassword = it }, label = { Text("解密密码") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                                Button(onClick = {
                                    scope.launch {
                                        val bytes = pendingRestore ?: return@launch
                                        val newPreview = withContext(Dispatchers.IO) { repo.backupManager.preview(bytes, pendingRestoreName, restorePassword) }
                                        preview = newPreview
                                        if (newPreview.valid) {
                                            message = "解密成功"
                                        }
                                    }
                                }) { Text("解密预览") }
                            }
                        } else {
                            Text("恢复方式", fontWeight = FontWeight.Bold)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                FilterChip(selected = restoreMode == com.kaori.learnhelper.data.BackupManager.RestoreMode.MERGE, onClick = { restoreMode = com.kaori.learnhelper.data.BackupManager.RestoreMode.MERGE }, label = { Text("合并不删除本地") })
                                FilterChip(selected = restoreMode == com.kaori.learnhelper.data.BackupManager.RestoreMode.OVERWRITE, onClick = { restoreMode = com.kaori.learnhelper.data.BackupManager.RestoreMode.OVERWRITE }, label = { Text("覆盖所选类别") })
                            }
                            Text("选择恢复内容", fontWeight = FontWeight.Bold)
                            RestoreCheck("题库与题目", selBanks) { selBanks = it }
                            RestoreCheck("学习记录/错题/笔记/闪卡/会话", selLearning) { selLearning = it }
                            RestoreCheck("AI 任务", selAi) { selAi = it }
                            RestoreCheck("学习档案与目标", selProfiles) { selProfiles = it }
                            RestoreCheck("设置与模型配置", selSettings) { selSettings = it }
                            p.tableCounts.forEach { (table, count) -> Text("$table: $count", style = MaterialTheme.typography.labelSmall) }
                        }
                    }
                }
            },
            confirmButton = {
                if (preview?.valid == true) {
                    Button(onClick = {
                        scope.launch {
                            busy = true
                            runCatching {
                                val bytes = pendingRestore ?: error("没有备份文件")
                                val payload = withContext(Dispatchers.IO) { repo.backupManager.parseBackup(bytes, restorePassword.ifBlank { null }) }
                                val result = repo.backupManager.restore(
                                    payload,
                                    restoreMode,
                                    com.kaori.learnhelper.data.BackupManager.RestoreSelection(
                                        banks = selBanks, learning = selLearning, ai = selAi,
                                        profiles = selProfiles, settings = selSettings
                                    )
                                )
                                message = "恢复成功：$result"
                                showRestoreDialog = false
                                onRefreshGlobal()
                            }.onFailure { message = "恢复失败（已回滚）: ${it.message}" }
                            busy = false
                        }
                    }, enabled = !busy) { Text("确认恢复") }
                } else {
                    TextButton(onClick = { showRestoreDialog = false }) { Text("关闭") }
                }
            },
            dismissButton = { if (preview?.valid == true) TextButton(onClick = { showRestoreDialog = false }) { Text("取消") } }
        )
    }
}

@Composable
private fun RestoreCheck(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.material3.Checkbox(checked = checked, onCheckedChange = onChange)
        Text(label)
    }
}
