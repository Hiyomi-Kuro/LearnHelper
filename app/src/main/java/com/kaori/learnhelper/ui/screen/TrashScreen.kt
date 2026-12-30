package com.kaori.learnhelper.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kaori.learnhelper.data.AppRepository
import com.kaori.learnhelper.data.QuestionBank
import com.kaori.learnhelper.ui.components.AppTopBar
import com.kaori.learnhelper.ui.components.EmptyState
import kotlinx.coroutines.launch

@Composable
fun TrashScreen(
    repo: AppRepository,
    onBack: () -> Unit,
    onRefreshGlobal: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var banks by remember { mutableStateOf<List<QuestionBank>>(emptyList()) }
    var questions by remember { mutableStateOf<List<com.kaori.learnhelper.data.Question>>(emptyList()) }
    var purgeAll by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(refresh) {
        banks = repo.getDeletedBanks()
        questions = repo.getDeletedQuestions()
    }

    Scaffold(topBar = { AppTopBar("回收站", onBack = onBack, actions = {
        TextButton(onClick = { purgeAll = true }, enabled = banks.isNotEmpty() || questions.isNotEmpty()) { Text("彻底清空", color = MaterialTheme.colorScheme.error) }
    }) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (banks.isEmpty() && questions.isEmpty()) EmptyState("回收站为空", "删除的题库和题目会暂存在这里，可恢复或彻底删除")
            else LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (banks.isNotEmpty()) item { Text("已删除题库", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary) }
                items(banks, key = { "b_${it.id}" }) { bank ->
                    Card(Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(bank.name, fontWeight = FontWeight.Bold)
                                Text("${bank.questionCount} 题", style = MaterialTheme.typography.labelSmall)
                            }
                            TextButton(onClick = {
                                scope.launch { repo.restoreBank(bank.id); refresh++; onRefreshGlobal() }
                            }) { Text("恢复") }
                            TextButton(onClick = {
                                scope.launch { repo.purgeBank(bank.id); refresh++; onRefreshGlobal() }
                            }) { Text("彻底删除", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
                if (questions.isNotEmpty()) item { Text("已删除题目", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary) }
                items(questions, key = { "q_${it.dbId}" }) { q ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Text(q.title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            Text(q.question, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text("答案：${q.answer}", style = MaterialTheme.typography.labelSmall)
                            Row {
                                TextButton(onClick = {
                                    scope.launch { repo.restoreQuestion(q.dbId); refresh++; onRefreshGlobal() }
                                }) { Text("恢复") }
                                TextButton(onClick = {
                                    scope.launch { repo.deleteQuestion(q.dbId, permanent = true); refresh++; onRefreshGlobal() }
                                }) { Text("彻底删除", color = MaterialTheme.colorScheme.error) }
                            }
                        }
                    }
                }
            }
        }
    }
    if (purgeAll) {
        AlertDialog(
            onDismissRequest = { purgeAll = false },
            title = { Text("彻底清空回收站") },
            text = { Text("此操作不可恢复，将永久删除回收站内所有题库和题目及其关联笔记、错题、对话和答题记录。") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        busy = true
                        banks.forEach { repo.purgeBank(it.id) }
                        questions.forEach { repo.deleteQuestion(it.dbId, permanent = true) }
                        busy = false; purgeAll = false; refresh++; onRefreshGlobal()
                    }
                }) { Text("彻底清空", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { purgeAll = false }) { Text("取消") } }
        )
    }
}
