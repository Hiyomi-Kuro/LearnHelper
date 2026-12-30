package com.kaori.learnhelper

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.kaori.learnhelper.data.AppGraph
import java.io.File

class LearnHelperApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        AppGraph.repository(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                "学习提醒",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "每日学习目标与智能复习到期提醒"
            }
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
        // Clean stale temp files left by interrupted imports/exports.
        runCatching {
            File(cacheDir, "learnhelper").mkdirs()
            cacheDir.listFiles()?.filter { it.name.startsWith("import_") || it.name.startsWith("export_") }
                ?.filter { it.lastModified() < System.currentTimeMillis() - 24 * 3600_000L }
                ?.forEach { it.delete() }
        }
    }

    companion object {
        const val NOTIFICATION_CHANNEL_ID = "learn_helper_reminders"
    }
}
