package com.kaori.learnhelper.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.kaori.learnhelper.MainActivity
import com.kaori.learnhelper.R

class StudyWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { updateWidget(context, appWidgetManager, it) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_REFRESH) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, StudyWidgetProvider::class.java))
            ids.forEach { updateWidget(context, manager, it) }
        }
    }

    companion object {
        const val ACTION_REFRESH = "com.kaori.learnhelper.action.WIDGET_REFRESH"
        private const val PREFS = "widget_cache"

        fun updateCache(context: Context, summary: String, goal: String) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("summary", summary)
                .putString("goal", goal)
                .apply()
            val intent = Intent(context, StudyWidgetProvider::class.java).setAction(ACTION_REFRESH)
            context.sendBroadcast(intent)
        }

        private fun updateWidget(context: Context, manager: AppWidgetManager, widgetId: Int) {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val views = RemoteViews(context.packageName, R.layout.widget_study)
            views.setTextViewText(R.id.widget_summary, prefs.getString("summary", "今日 0 题 · 待复习 0 题"))
            views.setTextViewText(R.id.widget_goal, prefs.getString("goal", "点击继续刷题"))
            val intent = Intent(context, MainActivity::class.java).apply {
                action = "com.kaori.learnhelper.action.CONTINUE_QUIZ"
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pending = PendingIntent.getActivity(
                context,
                widgetId,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_title, pending)
            views.setOnClickPendingIntent(R.id.widget_summary, pending)
            views.setOnClickPendingIntent(R.id.widget_goal, pending)
            manager.updateAppWidget(widgetId, views)
        }
    }
}
