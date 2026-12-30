package com.kaori.learnhelper.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kaori.learnhelper.data.AppGraph
import com.kaori.learnhelper.data.ExternalSyncStatus
import com.kaori.learnhelper.data.QuestionBank
import com.kaori.learnhelper.data.SessionWithProgress
import com.kaori.learnhelper.data.StudyPlanProgress
import com.kaori.learnhelper.data.db.StudyProfileEntity
import com.kaori.learnhelper.data.StudyStats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AppUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val banks: List<QuestionBank> = emptyList(),
    val profiles: List<StudyProfileEntity> = emptyList(),
    val activeProfileId: String = "default",
    val unfinishedSessions: List<SessionWithProgress> = emptyList(),
    val dueCount: Int = 0,
    val stats: StudyStats = StudyStats(),
    val goals: List<StudyPlanProgress> = emptyList(),
    val externalSync: ExternalSyncStatus = ExternalSyncStatus(),
    val refreshKey: Int = 0
)

class LearnViewModel(application: Application) : AndroidViewModel(application) {
    val repo = AppGraph.repository(application)
    val qwenApi = AppGraph.qwenApi()
    private val _uiState = MutableStateFlow(AppUiState())
    val uiState: StateFlow<AppUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    repo.initialize()
                    repo.getAiTasks().filter { it.status == "running" || it.status == "pending" && it.completedItems < it.totalItems }
                        .filter { it.status == "running" }
                        .forEach { repo.aiTaskManager.startTask(it.id) }
                    repo.backupManager.autoBackupIfDue()
                }
                com.kaori.learnhelper.notify.DailyMaintenanceWorker.schedule(getApplication())
                com.kaori.learnhelper.notify.ReminderWorker.schedule(
                    getApplication(),
                    repo.prefs.dailyNotificationHour,
                    repo.prefs.dailyNotificationMinute,
                    repo.prefs.notificationsEnabled
                )
                refresh()
            } catch (e: Exception) {
                _uiState.value = AppUiState(loading = false, error = e.message ?: "初始化失败")
            }
        }
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    if (repo.prefs.webDavAutoSync && repo.prefs.webDavUrl.isNotBlank()) {
                        repo.webDavSync.sync(mode = com.kaori.learnhelper.data.SyncMode.AUTO)
                    }
                    if (repo.prefs.autoCheckSubscriptions) {
                        repo.githubSubscriptions.list().filter { it.enabled }.forEach { sub ->
                            val check = repo.githubSubscriptions.checkUpdate(sub)
                            if (check.hasUpdate) repo.githubSubscriptions.updateSubscription(sub)
                        }
                    }
                }
                refresh()
            }
        }
        viewModelScope.launch {
            repo.externalSync.status.collect { status ->
                _uiState.value = _uiState.value.copy(externalSync = status)
            }
        }
    }

    fun setError(message: String?) {
        _uiState.value = _uiState.value.copy(error = message)
    }

    fun refresh() {
        viewModelScope.launch {
            try {
                val state = withContext(Dispatchers.IO) {
                    val profileId = repo.prefs.activeProfileId
                    val banks = repo.getBanks()
                    val profiles = repo.getProfiles()
                    val unfinished = repo.getUnfinishedSessions(profileId)
                    val now = System.currentTimeMillis()
                    val due = repo.database().reviewScheduleDao().countDue(profileId, now)
                    val stats = repo.getStudyStats(profileId = profileId)
                    val goals = repo.getStudyPlanProgress(profileId)
                    AppUiState(
                        loading = false,
                        error = null,
                        banks = banks,
                        profiles = profiles,
                        activeProfileId = profileId,
                        unfinishedSessions = unfinished,
                        dueCount = due,
                        stats = stats,
                        goals = goals,
                        externalSync = repo.externalSync.status.value,
                        refreshKey = _uiState.value.refreshKey + 1
                    )
                }
                _uiState.value = state
                val goalText = if (state.goals.isNotEmpty()) {
                    val g = state.goals.first()
                    "每日目标 ${g.goal.dailyQuestions} 题 · 今日已刷 ${g.todayQuestions} 题"
                } else "点击继续刷题"
                com.kaori.learnhelper.widget.StudyWidgetProvider.updateCache(
                    getApplication<Application>(),
                    "今日 ${state.stats.todayAttempts} 题 · 待复习 ${state.dueCount} 题",
                    goalText
                )
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(loading = false, error = e.message)
            }
        }
    }

    fun switchProfile(profileId: String) {
        repo.prefs.activeProfileId = profileId
        refresh()
    }
}
