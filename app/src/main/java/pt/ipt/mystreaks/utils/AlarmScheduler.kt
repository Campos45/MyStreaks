package pt.ipt.mystreaks.utils

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import pt.ipt.mystreaks.data.AppDatabase
import pt.ipt.mystreaks.data.model.Task
import pt.ipt.mystreaks.services.DiaryAlarmReceiver
import pt.ipt.mystreaks.services.StreakAlarmReceiver
import pt.ipt.mystreaks.services.TaskAlarmReceiver
import java.util.Calendar
import java.util.concurrent.TimeUnit

object AlarmScheduler {

    private const val REQ_STREAK_ALARM_BASE = 100_000
    private const val REQ_TASK_DUE_ALARM_BASE = 200_000
    private const val REQ_TASK_WEEK_ALARM_BASE = 300_000

    private const val REQ_STREAK_NOTIF_BASE = 400_000
    private const val REQ_TASK_DUE_NOTIF_BASE = 500_000
    private const val REQ_TASK_WEEK_NOTIF_BASE = 600_000

    const val EXTRA_STREAK_ID = "STREAK_ID"
    const val EXTRA_TASK_ID = "TASK_ID"
    const val EXTRA_TASK_NAME = "TASK_NAME"
    const val EXTRA_IS_WEEK_REMINDER = "IS_WEEK_REMINDER"
    const val EXTRA_MINUTES_BEFORE = "MINUTES_BEFORE"

    fun streakNotificationId(streakId: Int): Int = REQ_STREAK_NOTIF_BASE + streakId

    fun taskNotificationId(taskId: Int, isWeekReminder: Boolean): Int =
        if (isWeekReminder) REQ_TASK_WEEK_NOTIF_BASE + taskId else REQ_TASK_DUE_NOTIF_BASE + taskId

    fun scheduleStreakAlarm(context: Context, streakId: Int, hour: Int, minute: Int) {
        val appContext = context.applicationContext
        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(appContext, StreakAlarmReceiver::class.java).apply {
            putExtra(EXTRA_STREAK_ID, streakId)
        }
        val pendingIntent = PendingIntent.getBroadcast(
            appContext,
            REQ_STREAK_ALARM_BASE + streakId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (before(Calendar.getInstance())) add(Calendar.DATE, 1)
        }

        scheduleExact(alarmManager, cal.timeInMillis, pendingIntent)
    }

    fun cancelStreakAlarm(context: Context, streakId: Int) {
        val appContext = context.applicationContext
        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(appContext, StreakAlarmReceiver::class.java).apply {
            putExtra(EXTRA_STREAK_ID, streakId)
        }
        val pendingIntent = PendingIntent.getBroadcast(
            appContext,
            REQ_STREAK_ALARM_BASE + streakId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        alarmManager.cancel(pendingIntent)
    }

    fun scheduleTaskDueAlarm(context: Context, taskId: Int, taskName: String, dueDate: Long?) {
        if (dueDate == null || dueDate <= System.currentTimeMillis()) return
        val appContext = context.applicationContext
        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(appContext, TaskAlarmReceiver::class.java).apply {
            putExtra(EXTRA_TASK_ID, taskId)
            putExtra(EXTRA_TASK_NAME, taskName)
        }
        val pendingIntent = PendingIntent.getBroadcast(
            appContext,
            REQ_TASK_DUE_ALARM_BASE + taskId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        scheduleExact(alarmManager, dueDate, pendingIntent)
    }

    fun scheduleTaskWeekReminder(
        context: Context,
        taskId: Int,
        taskName: String,
        startMillis: Long?,
        minutesBefore: Int?
    ) {
        if (startMillis == null || minutesBefore == null) return
        val triggerAt = startMillis - minutesBefore * 60_000L
        if (triggerAt <= System.currentTimeMillis()) return

        val appContext = context.applicationContext
        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(appContext, TaskAlarmReceiver::class.java).apply {
            putExtra(EXTRA_TASK_ID, taskId)
            putExtra(EXTRA_TASK_NAME, taskName)
            putExtra(EXTRA_IS_WEEK_REMINDER, true)
            putExtra(EXTRA_MINUTES_BEFORE, minutesBefore)
        }
        val pendingIntent = PendingIntent.getBroadcast(
            appContext,
            REQ_TASK_WEEK_ALARM_BASE + taskId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        scheduleExact(alarmManager, triggerAt, pendingIntent)
    }

    fun cancelAllTaskAlarms(context: Context, taskId: Int, taskName: String = "") {
        val appContext = context.applicationContext
        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager

        val dueIntent = Intent(appContext, TaskAlarmReceiver::class.java).apply {
            putExtra(EXTRA_TASK_ID, taskId)
            if (taskName.isNotEmpty()) putExtra(EXTRA_TASK_NAME, taskName)
        }
        val duePending = PendingIntent.getBroadcast(
            appContext,
            REQ_TASK_DUE_ALARM_BASE + taskId,
            dueIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        alarmManager.cancel(duePending)

        val weekIntent = Intent(appContext, TaskAlarmReceiver::class.java).apply {
            putExtra(EXTRA_TASK_ID, taskId)
            if (taskName.isNotEmpty()) putExtra(EXTRA_TASK_NAME, taskName)
            putExtra(EXTRA_IS_WEEK_REMINDER, true)
        }
        val weekPending = PendingIntent.getBroadcast(
            appContext,
            REQ_TASK_WEEK_ALARM_BASE + taskId,
            weekIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        alarmManager.cancel(weekPending)
    }

    private val ALARM_WINDOW_MS = TimeUnit.DAYS.toMillis(30)

    /**
     * Unified helper to schedule both due-date and week-reminder alarms for a task,
     * cancelling them if the task is completed, archived, or deleted.
     * Limits scheduling to a 30-day rolling window to stay within OEM AlarmManager quotas.
     */
    fun scheduleTaskAlarms(context: Context, task: Task) {
        if (task.id <= 0) return
        cancelAllTaskAlarms(context, task.id, task.name)
        if (task.isAllDay || task.isCompleted || task.isArchived || task.deletedAt != null) return
        val due = task.dueDate ?: return
        val now = System.currentTimeMillis()
        if (due > now + ALARM_WINDOW_MS) return
        scheduleTaskDueAlarm(context, task.id, task.name, due)
        val reminderMins = task.reminderMinutesBefore
        if (reminderMins != null && reminderMins > 0) {
            scheduleTaskWeekReminder(context, task.id, task.name, due, reminderMins)
        }
    }

    suspend fun rescheduleAllAlarms(context: Context, db: AppDatabase) {
        val appContext = context.applicationContext
        val streaks = db.streakDao().getAllStreaksIncludingDeletedSync()
        for (streak in streaks) {
            cancelStreakAlarm(appContext, streak.id)
            val h = streak.remindHour
            val m = streak.remindMinute
            if (streak.deletedAt == null && !streak.isArchived && h != null && m != null) {
                scheduleStreakAlarm(appContext, streak.id, h, m)
            }
        }
        val tasks = db.taskDao().getAllTasksIncludingDeletedSync()
        for (task in tasks) {
            if (task.deletedAt != null || task.isArchived || task.isCompleted) {
                cancelAllTaskAlarms(appContext, task.id, task.name)
            } else {
                scheduleTaskAlarms(appContext, task)
            }
        }
        DiaryAlarmReceiver.scheduleDailyReminder(appContext)
    }

    fun scheduleExact(alarmManager: AlarmManager, triggerAt: Long, pendingIntent: PendingIntent) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
                return
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            } else {
                alarmManager.setExact(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            }
        } catch (_: SecurityException) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            } else {
                alarmManager.set(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            }
        }
    }
}
