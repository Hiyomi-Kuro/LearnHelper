package com.kaori.learnhelper.notify

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.kaori.learnhelper.LearnHelperApplication
import com.kaori.learnhelper.MainActivity
import com.kaori.learnhelper.R
import com.kaori.learnhelper.data.AppGraph
import java.util.Calendar
import java.util.concurrent.TimeUnit

class ReminderWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val repo = AppGraph.repository(applicationContext)
        val prefs = repo.prefs
        if (!prefs.notificationsEnabled) return Result.success()
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(
                applicationContext, Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) return Result.success()
        val now = System.currentTimeMillis()
        val attempts = repo.database().answerAttemptDao().getByProfile(prefs.activeProfileId)
        val todayStart = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val todayCount = attempts.count { it.createdAt >= todayStart }
        val due = repo.database().reviewScheduleDao().countDue(prefs.activeProfileId, now)
        val goal = repo.getGoals(prefs.activeProfileId).firstOrNull()
        val target = goal?.dailyQuestions ?: 0
        val text = buildString {
            append("今日已刷 $todayCount 题")
            if (target > 0) append(" / 目标 $target 题")
            if (due > 0) append("，有 $due 题待复习")
        }
        val intent = Intent(applicationContext, MainActivity::class.java).apply {
            action = if (due > 0) "com.kaori.learnhelper.action.OPEN_REVIEW" else "com.kaori.learnhelper.action.CONTINUE_QUIZ"
        }
        val pending = PendingIntent.getActivity(
            applicationContext, 1001, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(applicationContext, LearnHelperApplication.NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("LearnHelper 学习提醒")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(applicationContext).notify(1001, notification)
        return Result.success()
    }

    companion object {
        fun schedule(context: Context, hour: Int, minute: Int, enabled: Boolean) {
            val workManager = WorkManager.getInstance(context)
            if (!enabled) {
                workManager.cancelUniqueWork("daily_reminder")
                return
            }
            val now = Calendar.getInstance()
            val target = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
                set(Calendar.MINUTE, minute.coerceIn(0, 59))
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                if (timeInMillis <= now.timeInMillis) add(Calendar.DAY_OF_YEAR, 1)
            }
            val delay = target.timeInMillis - now.timeInMillis
            val request = PeriodicWorkRequestBuilder<ReminderWorker>(24, TimeUnit.HOURS)
                .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                .build()
            workManager.enqueueUniquePeriodicWork("daily_reminder", ExistingPeriodicWorkPolicy.UPDATE, request)
        }
    }
}

class DailyMaintenanceWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        return try {
            val repo = AppGraph.repository(applicationContext)
            repo.initialize()
            repo.backupManager.autoBackupIfDue()
            if (repo.prefs.webDavAutoSync && repo.prefs.webDavUrl.isNotBlank()) {
                runCatching { repo.webDavSync.sync(mode = com.kaori.learnhelper.data.SyncMode.AUTO) }
            }
            if (repo.prefs.autoCheckSubscriptions) {
                runCatching {
                    repo.githubSubscriptions.list().filter { it.enabled }.forEach { sub ->
                        if (repo.githubSubscriptions.checkUpdate(sub).hasUpdate) repo.githubSubscriptions.updateSubscription(sub)
                    }
                }
            }
            ReminderWorker.schedule(
                applicationContext,
                repo.prefs.dailyNotificationHour,
                repo.prefs.dailyNotificationMinute,
                repo.prefs.notificationsEnabled
            )
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }

    companion object {
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<DailyMaintenanceWorker>(24, TimeUnit.HOURS).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "daily_maintenance",
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }
}
