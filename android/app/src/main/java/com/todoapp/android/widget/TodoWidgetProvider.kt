package com.todoapp.android.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.todoapp.android.MainActivity
import com.todoapp.android.R
import com.todoapp.android.data.TodoDatabase
import com.todoapp.android.data.TodoRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class TodoWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        updateWidgets(context, appWidgetManager, appWidgetIds, triggerSync = false)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_REFRESH) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, TodoWidgetProvider::class.java))
            updateWidgets(context, mgr, ids, triggerSync = true)
        }
    }

    companion object {
        const val ACTION_REFRESH = "com.todoapp.android.ACTION_WIDGET_REFRESH"

        fun requestUpdate(context: Context) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, TodoWidgetProvider::class.java))
            if (ids.isNotEmpty()) {
                updateWidgets(context, mgr, ids, triggerSync = false)
            }
        }

        private fun updateWidgets(
            context: Context,
            mgr: AppWidgetManager,
            ids: IntArray,
            triggerSync: Boolean,
        ) {
            CoroutineScope(Dispatchers.IO).launch {
                if (triggerSync) {
                    runCatching { TodoRepository(context).sync() }
                }
                val dao = TodoDatabase.get(context).dao()
                val today = TodoRepository.todayIso()
                val open = dao.observeTasks().first().filter { !it.completed && it.parentId == 0L }
                val due = open.filter { it.dueDate.isNotEmpty() && it.dueDate <= today }
                    .sortedBy { it.dueDate }
                val overdueCount = due.count { it.dueDate < today }
                val listToShow = if (due.isNotEmpty()) due else open

                val header = when {
                    overdueCount > 0 -> "Today (${due.size}) · $overdueCount overdue"
                    due.isNotEmpty() -> "Today (${due.size})"
                    else -> "Open Tasks (${open.size})"
                }
                val body = if (listToShow.isEmpty()) {
                    "All caught up! Tap + to add a task."
                } else {
                    listToShow.take(6).joinToString("\n") { t ->
                        val prefix = if (t.dueDate.isNotEmpty() && t.dueDate < today) "! " else "• "
                        prefix + t.content
                    }
                }

                val openAppIntent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                val openAppPi = PendingIntent.getActivity(
                    context,
                    3001,
                    openAppIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )

                val quickAddIntent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    putExtra(MainActivity.EXTRA_QUICK_ADD, true)
                }
                val quickAddPi = PendingIntent.getActivity(
                    context,
                    3002,
                    quickAddIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )

                val refreshIntent = Intent(context, TodoWidgetProvider::class.java).apply {
                    action = ACTION_REFRESH
                }
                val refreshPi = PendingIntent.getBroadcast(
                    context,
                    3003,
                    refreshIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )

                for (appWidgetId in ids) {
                    val views = RemoteViews(context.packageName, R.layout.widget_todo)
                    views.setTextViewText(R.id.widget_title, header)
                    views.setTextViewText(R.id.widget_body, body)
                    views.setOnClickPendingIntent(R.id.widget_root, openAppPi)
                    views.setOnClickPendingIntent(R.id.widget_body, openAppPi)
                    views.setOnClickPendingIntent(R.id.widget_add, quickAddPi)
                    views.setOnClickPendingIntent(R.id.widget_refresh, refreshPi)
                    mgr.updateAppWidget(appWidgetId, views)
                }
            }
        }
    }
}
