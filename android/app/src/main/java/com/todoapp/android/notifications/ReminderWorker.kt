package com.todoapp.android.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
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
import com.todoapp.android.MainActivity
import com.todoapp.android.data.TodoDatabase
import com.todoapp.android.data.TodoRepository
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

class ReminderWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        // Best-effort sync before inspecting local tasks
        val repo = TodoRepository(applicationContext)
        repo.sync()
        postDueSummary(applicationContext, forceIfEmpty = false)
        return Result.success()
    }

    companion object {
        const val CHANNEL_ID = "todo_due_reminders"
        private const val WORK_NAME = "todo_periodic_reminders"

        fun schedule(context: Context) {
            ensureChannel(context)
            val req = PeriodicWorkRequestBuilder<ReminderWorker>(6, TimeUnit.HOURS).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                req,
            )
        }

        fun ensureChannel(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val existing = nm.getNotificationChannel(CHANNEL_ID)
            if (existing == null) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    "Due Task Reminders",
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply {
                    description = "Reminders for tasks due today or overdue"
                }
                nm.createNotificationChannel(ch)
            }
        }

        suspend fun postDueSummary(context: Context, forceIfEmpty: Boolean): Boolean {
            ensureChannel(context)
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                return false
            }
            val dao = TodoDatabase.get(context).dao()
            val today = TodoRepository.todayIso()
            val tasks = dao.observeTasks().first()
                .filter { !it.completed && it.parentId == 0L && it.dueDate.isNotEmpty() && it.dueDate <= today }
            val overdue = tasks.count { it.dueDate < today }
            val dueToday = tasks.count { it.dueDate == today }
            if (tasks.isEmpty() && !forceIfEmpty) return true

            val title = when {
                tasks.isEmpty() -> "Todo: All caught up!"
                overdue > 0 && dueToday > 0 -> "$dueToday due today · $overdue overdue"
                overdue > 0 -> "$overdue overdue tasks"
                else -> "$dueToday tasks due today"
            }
            val preview = if (tasks.isEmpty()) {
                "No overdue or due-today tasks."
            } else {
                tasks.take(4).joinToString("\n") { "• ${it.content}" }
            }

            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pi = PendingIntent.getActivity(
                context,
                1001,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            val notif = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_my_calendar)
                .setContentTitle(title)
                .setContentText(tasks.firstOrNull()?.content ?: preview)
                .setStyle(NotificationCompat.BigTextStyle().bigText(preview))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()

            NotificationManagerCompat.from(context).notify(2001, notif)
            return true
        }
    }
}
