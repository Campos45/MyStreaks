package pt.ipt.mystreaks.services

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import pt.ipt.mystreaks.R
import pt.ipt.mystreaks.data.AppDatabase
import pt.ipt.mystreaks.ui.main.MainActivity
import pt.ipt.mystreaks.utils.AlarmScheduler

class TaskAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        // 1. AÇÃO DE REBOOT (Requer proteção contra "morte" da app)
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == "android.intent.action.QUICKBOOT_POWERON") {
            val pendingResult = goAsync()
            val database = AppDatabase.getDatabase(appContext)

            CoroutineScope(Dispatchers.IO).launch {
                try {
                    withTimeoutOrNull(8_000L) {
                        val tasks = database.taskDao().getPendingDueTasksSync()
                        for (task in tasks) {
                            AlarmScheduler.scheduleTaskAlarms(appContext, task)
                        }
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                } finally {
                    pendingResult.finish()
                }
            }
            return
        }

        // 2. AÇÃO NORMAL DE NOTIFICAR (validar na BD Room antes de notificar)
        val fallbackName = intent.getStringExtra(AlarmScheduler.EXTRA_TASK_NAME) ?: "Tens uma tarefa pendente!"
        val taskId = intent.getIntExtra(AlarmScheduler.EXTRA_TASK_ID, -1)
        val isWeekReminder = intent.getBooleanExtra(AlarmScheduler.EXTRA_IS_WEEK_REMINDER, false)
        val minutesBefore = intent.getIntExtra(AlarmScheduler.EXTRA_MINUTES_BEFORE, 15)

        if (taskId <= 0) return

        val pendingResult = goAsync()
        val database = AppDatabase.getDatabase(appContext)
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(8_000L) {
                    val task = database.taskDao().getTaskById(taskId)
                    if (task != null && !task.isCompleted && !task.isArchived && task.deletedAt == null) {
                        showNotification(appContext, task.name.ifBlank { fallbackName }, task.id, isWeekReminder, minutesBefore)
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun showNotification(
        context: Context,
        taskName: String,
        taskId: Int,
        isWeekReminder: Boolean = false,
        minutesBefore: Int = 15
    ) {
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channelId = "tasks_channel"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "Lembretes de Tarefas", NotificationManager.IMPORTANCE_HIGH)
            notificationManager.createNotificationChannel(channel)
        }

        val targetTab = if (isWeekReminder) MainActivity.TAB_WEEK else MainActivity.TAB_TASKS
        val notifReqAndId = AlarmScheduler.taskNotificationId(taskId, isWeekReminder)

        val mainIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_TAB, targetTab)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            notifReqAndId,
            mainIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = if (isWeekReminder) {
            "⏰ $taskName"
        } else {
            "Prazo a Terminar! ⏳"
        }
        val text = if (isWeekReminder) {
            if (minutesBefore > 0) "O evento '$taskName' vai começar em $minutesBefore minutos!"
            else "O evento '$taskName' está a começar agora!"
        } else {
            taskName
        }

        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        notificationManager.notify(notifReqAndId, notification)
    }
}