package com.kaori.learnhelper.ui.screen

import android.widget.Toast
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kaori.learnhelper.data.AppRepository
import com.kaori.learnhelper.data.FileConflict
import com.kaori.learnhelper.data.GitHubSubscription
import com.kaori.learnhelper.data.ImportExportManager
import com.kaori.learnhelper.data.QuestionBank
import com.kaori.learnhelper.ui.AppUiState
import com.kaori.learnhelper.ui.LearnViewModel
import com.kaori.learnhelper.ui.components.AppCard
import com.kaori.learnhelper.ui.components.AppTopBar
import com.kaori.learnhelper.ui.components.EmptyState
import com.kaori.learnhelper.ui.components.SearchField
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun BankManagerScreen(
    vm: LearnViewModel,
    state: AppUiState,
    onOpenBankDetail: (String) -> Unit,
    onOpenImport: () -> Unit,
    onOpenTrash: () -> Unit,
    onOpenQuality: () -> Unit,
    onRequestStorageAccess: () -> Unit,
    onRefreshGlobal: () -> Unit
) {
    val repo = vm.repo
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var search by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf("name") }
    var selectedFolder by remember { mutableStateOf<String?>(null) }
    var folders by remember { mutableStateOf<List<com.kaori.learnhelper.data.db.BankFolderEntity>>(emptyList()) }
    var banks by remember { mutableStateOf(state.banks) }
    var showFolderDialog by remember { mutableStateOf(false) }
    var folderName by remember { mutableStateOf("") }
    var showCreateBank by remember { mutableStateOf(false) }
    var newBankName by remember { mutableStateOf("") }
    var renameBank by remember { mutableStateOf<QuestionBank?>(null) }
    var renameText by remember { mutableStateOf("") }
    var copyBank by remember { mutableStateOf<QuestionBank?>(null) }
    var copyText by remember { mutableStateOf("") }
    var mergeSource by remember { mutableStateOf<QuestionBank?>(null) }
    var moveBank by remember { mutableStateOf<QuestionBank?>(null) }
    var deleteBank by remember { mutableStateOf<QuestionBank?>(null) }
    var revisionsBank by remember { mutableStateOf<QuestionBank?>(null) }
    var revisions by remember { mutableStateOf<List<com.kaori.learnhelper.data.BankRevisionInfo>>(emptyList()) }
    var menuBank by remember { mutableStateOf<String?>(null) }
    var showSubscriptions by remember { mutableStateOf(false) }
    var subscriptions by remember { mutableStateOf<List<GitHubSubscription>>(emptyList()) }
    var subName by remember { mutableStateOf("") }
    var subUrl by remember { mutableStateOf("") }
    var subBranch by remember { mutableStateOf("main") }
    var subBusy by remember { mutableStateOf(false) }
    var subMessage by remember { mutableStateOf<String?>(null) }
    var showConflicts by remember { mutableStateOf(false) }
    var conflicts by remember { mutableStateOf<List<FileConflict>>(emptyList()) }
    var statusText by remember { mutableStateOf("") }
    var externalStatus by remember { mutableStateOf(state.externalSync) }

    suspend fun reload() {
        banks = repo.getBanks()
        folders = repo.getFolders()
        externalStatus = repo.externalSync.status.value
        conflicts = repo.externalSync.loadConflicts()
    }
    LaunchedEffect(refresh, state.refreshKey) {
        reload()
        subscriptions = repo.githubSubscriptions.list()
        statusText = externalStatus.message
    }
    LaunchedEffect(state.externalSync) {
        externalStatus = state.externalSync
        statusText = state.externalSync.message
    }

    val filteredBanks = remember(banks, search, selectedFolder, sort) {
        banks.filter { b ->
            (selectedFolder == "__unfiled__" && b.folderId == null || selectedFolder == null || b.folderId == selectedFolder) &&
                (search.isBlank() || b.name.contains(search, true) || (b.description ?: "").contains(search, true))
        }.let { list ->
            when (sort) {
                "recent" -> list.sortedByDescending { it.lastUsedAt }
                "count" -> list.sortedByDescending { it.questionCount }
                "progress" -> list.sortedByDescending { it.updatedAt }
                else -> list.sortedBy { it.name }
            }
        }
    }

    Scaffold(topBar = { AppTopBar("题库") }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SearchField(search, { search = it }, "搜索题库名称")
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = selectedFolder == null, onClick = { selectedFolder = null }, label = { Text("全部") })
                    FilterChip(selected = selectedFolder == "__unfiled__", onClick = { selectedFolder = "__unfiled__" }, label = { Text("未分组") })
                    folders.forEach { f ->
                        FilterChip(selected = selectedFolder == f.id, onClick = { selectedFolder = f.id }, label = { Text(f.name) })
                    }
                    FilterChip(selected = false, onClick = { showFolderDialog = true }, label = { Text("+ 文件夹") })
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf("name" to "名称", "recent" to "最近使用", "count" to "题量", "progress" to "最近更新").forEach { (v, l) ->
                        FilterChip(selected = sort == v, onClick = { sort = v }, label = { Text(l) })
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(onClick = { newBankName = ""; showCreateBank = true }) { Text("新建题库") }
                    OutlinedButton(onClick = onOpenImport) { Text("导入/生成") }
                    OutlinedButton(onClick = { showSubscriptions = true }) { Text("GitHub 订阅") }
                    OutlinedButton(onClick = onOpenQuality) { Text("质量检查") }
                    OutlinedButton(onClick = onOpenTrash) { Text("回收站") }
                }
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Column(Modifier.padding(10.dp)) {
                        Text("外部 JSON 同步目录", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                        Text(
                            "${externalStatus.status} · ${externalStatus.message.ifBlank { statusText.ifBlank { "未同步" } }}" +
                                if (conflicts.isNotEmpty()) " · 冲突 ${conflicts.size}" else "",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (!repo.externalSync.hasStorageAccess()) {
                                TextButton(onClick = onRequestStorageAccess) { Text("授权共享目录") }
                            } else {
                                TextButton(onClick = { repo.externalSync.syncNow(); Toast.makeText(context, "正在扫描", Toast.LENGTH_SHORT).show() }) { Text("立即扫描") }
                            }
                            if (conflicts.isNotEmpty()) TextButton(onClick = { showConflicts = true }) { Text("处理冲突 (${conflicts.size})") }
                        }
                    }
                }
            }
            if (filteredBanks.isEmpty()) EmptyState("没有匹配的题库", "可新建、导入或调整筛选")
            else LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(filteredBanks, key = { it.id }) { bank ->
                    Card(onClick = { onOpenBankDetail(bank.id) }, modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(bank.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "${bank.questionCount} 题" + (if (bank.hasMultiChoice) " · 含多选" else "") + (if (bank.isBuiltin) " · 内置" else "") +
                                        (if (bank.sourceUrl != null) " · 已订阅/外部" else ""),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (bank.description != null) Text(bank.description, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                            }
                            IconButton(onClick = { menuBank = bank.id }) {
                                Icon(Icons.Default.MoreVert, "更多")
                            }
                            DropdownMenu(expanded = menuBank == bank.id, onDismissRequest = { menuBank = null }) {
                                DropdownMenuItem(text = { Text("重命名") }, onClick = { menuBank = null; renameBank = bank; renameText = bank.name })
                                DropdownMenuItem(text = { Text("移动到文件夹") }, onClick = { menuBank = null; moveBank = bank })
                                DropdownMenuItem(text = { Text("复制题库") }, onClick = { menuBank = null; copyBank = bank; copyText = bank.name + " 副本" })
                                if (!bank.isBuiltin) {
                                    DropdownMenuItem(text = { Text("合并到其他题库") }, onClick = { menuBank = null; mergeSource = bank })
                                    DropdownMenuItem(text = { Text("删除到回收站") }, onClick = { menuBank = null; deleteBank = bank })
                                }
                                DropdownMenuItem(text = { Text("版本历史与回滚") }, onClick = {
                                    menuBank = null; revisionsBank = bank
                                    scope.launch { revisions = repo.getBankRevisions(bank.id) }
                                })
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateBank) {
        AlertDialog(
            onDismissRequest = { showCreateBank = false },
            title = { Text("新建题库") },
            text = { OutlinedTextField(newBankName, { newBankName = it }, label = { Text("题库名称") }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    if (newBankName.isBlank()) return@TextButton
                    scope.launch {
                        repo.createBank(newBankName.trim(), folderId = selectedFolder?.takeIf { it != "__unfiled__" })
                        showCreateBank = false; reload(); onRefreshGlobal()
                    }
                }) { Text("创建") }
            },
            dismissButton = { TextButton(onClick = { showCreateBank = false }) { Text("取消") } }
        )
    }
    if (showFolderDialog) {
        AlertDialog(
            onDismissRequest = { showFolderDialog = false },
            title = { Text("文件夹管理") },
            text = {
                Column(Modifier.height(280.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(folderName, { folderName = it }, label = { Text("新建文件夹名称") }, singleLine = true)
                    Button(onClick = {
                        if (folderName.isBlank()) return@Button
                        scope.launch { repo.createFolder(folderName.trim()); folderName = ""; reload() }
                    }) { Text("创建文件夹") }
                    folders.forEach { f ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(f.name, modifier = Modifier.weight(1f))
                            TextButton(onClick = {
                                folderName = f.name
                            }) { Text("改名") }
                            TextButton(onClick = { scope.launch { repo.deleteFolder(f.id); reload() } }) { Text("删除", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showFolderDialog = false }) { Text("关闭") } }
        )
    }
    renameBank?.let { bank ->
        AlertDialog(
            onDismissRequest = { renameBank = null },
            title = { Text("重命名题库") },
            text = { OutlinedTextField(renameText, { renameText = it }, label = { Text("新名称") }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch { repo.renameBank(bank.id, renameText.trim()); renameBank = null; reload(); onRefreshGlobal() }
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { renameBank = null }) { Text("取消") } }
        )
    }
    copyBank?.let { bank ->
        AlertDialog(
            onDismissRequest = { copyBank = null },
            title = { Text("复制题库") },
            text = { OutlinedTextField(copyText, { copyText = it }, label = { Text("副本名称") }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch { repo.copyBank(bank.id, copyText.trim()); copyBank = null; reload(); onRefreshGlobal() }
                }) { Text("复制") }
            },
            dismissButton = { TextButton(onClick = { copyBank = null }) { Text("取消") } }
        )
    }
    moveBank?.let { bank ->
        AlertDialog(
            onDismissRequest = { moveBank = null },
            title = { Text("移动题库到文件夹") },
            text = {
                Column {
                    TextButton(onClick = {
                        scope.launch { repo.moveBankToFolder(bank.id, null); moveBank = null; reload() }
                    }) { Text("未分组") }
                    folders.forEach { f ->
                        TextButton(onClick = {
                            scope.launch { repo.moveBankToFolder(bank.id, f.id); moveBank = null; reload() }
                        }) { Text(f.name) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { moveBank = null }) { Text("取消") } }
        )
    }
    mergeSource?.let { source ->
        AlertDialog(
            onDismissRequest = { mergeSource = null },
            title = { Text("合并题库") },
            text = {
                Column(Modifier.height(280.dp).verticalScroll(rememberScrollState())) {
                    Text("将「${source.name}」合并到：", style = MaterialTheme.typography.bodySmall)
                    banks.filter { it.id != source.id && !it.isBuiltin }.forEach { target ->
                        TextButton(onClick = {
                            scope.launch {
                                repo.mergeBanks(listOf(target.id, source.id), target.name)
                                mergeSource = null; reload(); onRefreshGlobal()
                            }
                        }) { Text(target.name) }
                    }
                    if (banks.none { it.id != source.id && !it.isBuiltin }) Text("没有其他可合并的自建题库")
                }
            },
            confirmButton = { TextButton(onClick = { mergeSource = null }) { Text("取消") } }
        )
    }
    deleteBank?.let { bank ->
        AlertDialog(
            onDismissRequest = { deleteBank = null },
            title = { Text("删除到回收站") },
            text = { Text("题库及题目会移入回收站，可在回收站恢复；学习记录仍保留。确定继续？") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch { repo.softDeleteBank(bank.id); deleteBank = null; reload(); onRefreshGlobal() }
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleteBank = null }) { Text("取消") } }
        )
    }
    revisionsBank?.let { bank ->
        AlertDialog(
            onDismissRequest = { revisionsBank = null },
            title = { Text("版本历史 · ${bank.name}") },
            text = {
                Column(Modifier.height(300.dp).verticalScroll(rememberScrollState())) {
                    if (revisions.isEmpty()) Text("暂无版本记录")
                    revisions.forEach { rev ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("v${rev.revision} · ${rev.reason}", style = MaterialTheme.typography.bodySmall)
                                Text(SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(rev.createdAt)) + " · ${rev.questionCount} 题" + if (rev.rolledBack) " · 已回滚" else "", style = MaterialTheme.typography.labelSmall)
                            }
                            if (!rev.rolledBack) TextButton(onClick = {
                                scope.launch {
                                    repo.rollbackBankRevision(rev.id)
                                    revisions = repo.getBankRevisions(bank.id)
                                    reload(); onRefreshGlobal()
                                }
                            }) { Text("回滚") }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { revisionsBank = null }) { Text("关闭") } }
        )
    }
    if (showSubscriptions) {
        AlertDialog(
            onDismissRequest = { showSubscriptions = false },
            title = { Text("GitHub 题库订阅") },
            text = {
                Column(Modifier.height(380.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(subUrl, { subUrl = it }, label = { Text("GitHub 仓库/目录/文件/Raw URL") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(subName, { subName = it }, label = { Text("订阅名称") }, singleLine = true)
                    OutlinedTextField(subBranch, { subBranch = it }, label = { Text("分支（仓库/目录 URL）") }, singleLine = true)
                    Button(onClick = {
                        if (subUrl.isBlank()) return@Button
                        scope.launch {
                            subBusy = true; subMessage = null
                            try {
                                val newSub = repo.githubSubscriptions.add(subName, subUrl, subBranch)
                                val res = repo.githubSubscriptions.updateSubscription(newSub)
                                subMessage = res.message
                                subscriptions = repo.githubSubscriptions.list()
                                subName = ""; subUrl = ""
                                reload(); onRefreshGlobal()
                            } catch (e: Exception) { subMessage = e.message }
                            subBusy = false
                        }
                    }, enabled = !subBusy) { Text(if (subBusy) "处理中..." else "添加并更新") }
                    subMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    Text("已订阅", fontWeight = FontWeight.Bold)
                    subscriptions.forEach { sub ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(10.dp)) {
                                Text(sub.name, fontWeight = FontWeight.Bold)
                                Text(sub.url, style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text("分支：${sub.branch} · 版本：${sub.version ?: "未同步"} · ${if (sub.lastSyncAt > 0) SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(sub.lastSyncAt)) else "未更新"}", style = MaterialTheme.typography.labelSmall)
                                if (!sub.lastError.isNullOrBlank()) Text("错误：${sub.lastError}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                                Row {
                                    TextButton(onClick = {
                                        scope.launch {
                                            subBusy = true
                                            val res = repo.githubSubscriptions.checkUpdate(sub)
                                            subMessage = "检查：${res.message}（版本 ${res.version}）"
                                            subBusy = false
                                        }
                                    }, enabled = !subBusy) { Text("检查更新") }
                                    TextButton(onClick = {
                                        scope.launch {
                                            subBusy = true
                                            val res = repo.githubSubscriptions.updateSubscription(sub)
                                            subMessage = res.message
                                            subscriptions = repo.githubSubscriptions.list()
                                            reload(); onRefreshGlobal()
                                            subBusy = false
                                        }
                                    }, enabled = !subBusy) { Text("更新") }
                                    TextButton(onClick = {
                                        repo.githubSubscriptions.remove(sub.id)
                                        subscriptions = repo.githubSubscriptions.list()
                                    }) { Text("取消订阅", color = MaterialTheme.colorScheme.error) }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showSubscriptions = false }) { Text("关闭") } }
        )
    }
    if (showConflicts) {
        AlertDialog(
            onDismissRequest = { showConflicts = false },
            title = { Text("外部题库同步冲突") },
            text = {
                Column(Modifier.height(320.dp).verticalScroll(rememberScrollState())) {
                    if (conflicts.isEmpty()) Text("无冲突")
                    conflicts.forEach { c ->
                        Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Column(Modifier.padding(10.dp)) {
                                Text(c.source, fontWeight = FontWeight.Bold)
                                Text(c.message, style = MaterialTheme.typography.bodySmall)
                                Row {
                                    TextButton(onClick = {
                                        scope.launch {
                                            runCatching { repo.externalSync.resolveConflictUseRemote(c) }
                                                .onFailure { Toast.makeText(context, it.message, Toast.LENGTH_LONG).show() }
                                            conflicts = repo.externalSync.loadConflicts(); reload(); onRefreshGlobal()
                                        }
                                    }) { Text("使用文件夹版本") }
                                    TextButton(onClick = {
                                        scope.launch {
                                            repo.externalSync.resolveConflictKeepLocal(c)
                                            conflicts = repo.externalSync.loadConflicts(); reload(); onRefreshGlobal()
                                        }
                                    }) { Text("保留本地版本") }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showConflicts = false }) { Text("关闭") } }
        )
    }
}
