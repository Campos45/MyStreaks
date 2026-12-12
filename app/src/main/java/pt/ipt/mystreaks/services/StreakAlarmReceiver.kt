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
import pt.ipt.mystreaks.data.model.Streak
import pt.ipt.mystreaks.ui.main.MainActivity
import pt.ipt.mystreaks.utils.AlarmScheduler

class StreakAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        // 1. SUPORTE PARA REBOOT
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == "android.intent.action.QUICKBOOT_POWERON") {
            val pendingResult = goAsync()
            val database = AppDatabase.getDatabase(appContext)
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    withTimeoutOrNull(8_000L) {
                        val streaks = database.streakDao().getAllStreaksSync()
                        for (streak in streaks) {
                            val h = streak.remindHour
                            val m = streak.remindMinute
                            if (!streak.isArchived && h != null && m != null) {
                                AlarmScheduler.scheduleStreakAlarm(appContext, streak.id, h, m)
                            }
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

        // 2. DISPARO NORMAL DE LEMBRETE
        val streakId = intent.getIntExtra(AlarmScheduler.EXTRA_STREAK_ID, -1)
        if (streakId == -1) return
        val pendingResult = goAsync()

        val database = AppDatabase.getDatabase(appContext)
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(8_000L) {
                    val streak = database.streakDao().getStreakById(streakId)
                    if (streak != null && !streak.isArchived) {
                        val today = java.time.LocalDate.now()
                        val matchesNotifyDay = if (streak.notifyDays.isEmpty()) {
                            true
                        } else {
                            when (streak.type) {
                                "M" -> today.dayOfMonth in streak.notifyDays
                                else -> today.dayOfWeek.value in streak.notifyDays
                            }
                        }
                        if (matchesNotifyDay && !streak.isCompletedToday()) {
                            sendNotification(appContext, streak)
                        }
                        val h = streak.remindHour
                        val m = streak.remindMinute
                        if (h != null && m != null) {
                            AlarmScheduler.scheduleStreakAlarm(appContext, streak.id, h, m)
                        }
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun sendNotification(context: Context, streak: Streak) {
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channelId = "custom_streak_notifications"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "Lembretes", NotificationManager.IMPORTANCE_HIGH)
            notificationManager.createNotificationChannel(channel)
        }

        val notifReqAndId = AlarmScheduler.streakNotificationId(streak.id)
        val mainIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_TAB, MainActivity.TAB_STREAKS)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            notifReqAndId,
            mainIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, channelId)
            .setContentTitle("🔥 ${streak.name}")
            .setContentText("Ainda não concluíste a tua atividade! Não quebres a streak!")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        notificationManager.notify(notifReqAndId, notification)
    }
}