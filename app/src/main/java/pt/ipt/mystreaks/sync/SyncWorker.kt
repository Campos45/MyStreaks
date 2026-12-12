package pt.ipt.mystreaks.sync

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import pt.ipt.mystreaks.R
import pt.ipt.mystreaks.ui.main.MainActivity

class SyncWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val syncManager = SyncManager(applicationContext)
        if (!syncManager.store.isAuthenticated() ||
            !syncManager.store.isVaultUnlocked() ||
            syncManager.store.getServerUrl().isBlank() ||
            syncManager.store.isAutoSyncPaused()
        ) {
            return Result.success()
        }

        return try {
            val result = syncManager.syncNow(isBackground = true)
            if (result.conflictsCreated > 0) {
                showConflictsNotification(result.conflictsCreated)
            }
            Result.success()
        } catch (_: SyncSafetyBrakeException) {
            syncManager.store.setAutoSyncPaused(true)
            showSafetyBrakeNotification()
            Result.success()
        } catch (e: Exception) {
            // Retry transient network errors (e.g. Tailscale disconnected temporarily)
            Result.retry()
        }
    }

    private fun showSafetyBrakeNotification() {
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channelId = "sync_conflicts_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                applicationContext.getString(R.string.sync_section_title),
                NotificationManager.IMPORTANCE_HIGH
            )
            manager.createNotificationChannel(channel)
        }

        val intent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_SHOW_SYNC_PREVIEW, true)
        }
        val pi = PendingIntent.getActivity(
            applicationContext,
            9502,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(applicationContext, channelId)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(applicationContext.getString(R.string.sync_safety_brake_title))
            .setContentText(applicationContext.getString(R.string.sync_safety_brake_body))
            .setStyle(NotificationCompat.BigTextStyle().bigText(applicationContext.getString(R.string.sync_safety_brake_body)))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()

        manager.notify(9502, notification)
    }

    private fun showConflictsNotification(count: Int) {
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channelId = "sync_conflicts_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                applicationContext.getString(R.string.sync_section_title),
                NotificationManager.IMPORTANCE_HIGH
            )
            manager.createNotificationChannel(channel)
        }

        val intent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_TAB, MainActivity.TAB_SETTINGS)
        }
        val pi = PendingIntent.getActivity(
            applicationContext,
            9501,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(applicationContext, channelId)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(applicationContext.getString(R.string.sync_conflicts_notif_title))
            .setContentText(applicationContext.getString(R.string.sync_conflicts_notif_body, count))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()

        manager.notify(9501, notification)
    }
}
