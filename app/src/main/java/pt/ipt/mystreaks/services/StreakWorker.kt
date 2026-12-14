package pt.ipt.mystreaks.services

import android.content.Context
import androidx.room.withTransaction
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import pt.ipt.mystreaks.data.AppDatabase
import pt.ipt.mystreaks.data.model.AppLog
import pt.ipt.mystreaks.data.model.Streak
import pt.ipt.mystreaks.sync.SyncManager
import pt.ipt.mystreaks.widget.DiaryWidgetProvider
import pt.ipt.mystreaks.widget.StreakWidgetProvider

class StreakWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val database = AppDatabase.getDatabase(applicationContext)
        val dao = database.streakDao()
        val logDao = database.appLogDao()

        val now = System.currentTimeMillis()
        val streaks = dao.getActiveStreaksList()
        val changedStreaks = mutableListOf<Streak>()
        val brokenLogs = mutableListOf<AppLog>()
        var anyBroken = false

        for (streak in streaks) {
            val broken = streak.withBrokenResetIfNeeded(now)
            if (broken != null) {
                changedStreaks.add(broken)
                brokenLogs.add(
                    AppLog(
                        type = "STREAK_QUEBRADA",
                        message = "A atividade '${streak.name}' quebrou!"
                    )
                )
                anyBroken = true
            } else {
                val synced = streak.withSyncedDynamicState(now)
                if (streak.count != synced.count || streak.isCompleted != synced.isCompleted || streak.currentStartDate != synced.currentStartDate) {
                    changedStreaks.add(synced)
                }
            }
        }

        if (changedStreaks.isNotEmpty() || brokenLogs.isNotEmpty()) {
            database.withTransaction {
                if (changedStreaks.isNotEmpty()) {
                    dao.updateAll(changedStreaks)
                }
                for (log in brokenLogs) {
                    logDao.insertLog(log)
                }
            }
            if (anyBroken) {
                SyncManager.registerAppContext(applicationContext)
                SyncManager.notifyLocalMutation()
            }
        }

        // Notificar os Widgets (Streaks + Diário) para atualizar na Home Screen à meia-noite
        StreakWidgetProvider.triggerUpdate(applicationContext)
        DiaryWidgetProvider.triggerUpdate(applicationContext)

        return Result.success()
    }
}
