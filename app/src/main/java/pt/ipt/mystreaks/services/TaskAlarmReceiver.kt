package pt.ipt.mystreaks.services

import android.app.AlarmManager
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
import pt.ipt.mystreaks.data.AppDatabase


class TaskAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        // 1. AÇÃO DE REBOOT (Requer proteção contra "morte" da app)
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == "android.intent.action.QUICKBOOT_POWERON") {
            val pendingResult = goAsync() // Protege o processo
            val database = AppDatabase.getDatabase(context)

            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val tasks = database.taskDao().getAllTasksSync()
                    val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

                    for (task in tasks) {
                        val dueDateLocal = task.dueDate
                        if (!task.isCompleted && !task.isArchived && dueDateLocal != null && dueDateLocal > System.currentTimeMillis()) {
                            val alarmIntent = Intent(context, TaskAlarmReceiver::class.java).apply {
                                putExtra("TASK_NAME", task.name)
                            }
                            val pendingIntent = PendingIntent.getBroadcast(
                                context, task.id, alarmIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                            )
                            try {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                                    alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, dueDateLocal, pendingIntent)
                                } else {
                                    alarmManager.setExact(AlarmManager.RTC_WAKEUP, dueDateLocal, pendingIntent)
                                }
                            } catch (e: SecurityException) {
                                alarmManager.set(AlarmManager.RTC_WAKEUP, dueDateLocal, pendingIntent)
                            }
                        }
                    }
                } finally {
                    pendingResult.finish() // Libertar memória
                }
            }
            return
        }

        // 2. AÇÃO NORMAL DE NOTIFICAR (Síncrono, não precisa de goAsync)
        val taskName = intent.getStringExtra("TASK_NAME") ?: "Tens uma tarefa pendente!"
        val isWeekReminder = intent.getBooleanExtra("IS_WEEK_REMINDER", false)
        val minutesBefore = intent.getIntExtra("MINUTES_BEFORE", 15)
        showNotification(context, taskName, isWeekReminder, minutesBefore)
    }

    private fun showNotification(context: Context, taskName: String, isWeekReminder: Boolean = false, minutesBefore: Int = 15) {
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channelId = "tasks_channel"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "Lembretes de Tarefas", NotificationManager.IMPORTANCE_HIGH)
            notificationManager.createNotificationChannel(channel)
        }

        val targetTab = if (isWeekReminder) {
            pt.ipt.mystreaks.ui.main.MainActivity.TAB_WEEK
        } else {
            pt.ipt.mystreaks.ui.main.MainActivity.TAB_TASKS
        }

        val mainIntent = Intent(context, pt.ipt.mystreaks.ui.main.MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(pt.ipt.mystreaks.ui.main.MainActivity.EXTRA_OPEN_TAB, targetTab)
        }
        val pendingIntent = PendingIntent.getActivity(
            context, taskName.hashCode(), mainIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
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
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        notificationManager.notify(taskName.hashCode(), notification)
    }
}