package cc.tpys

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/**
 * Foreground service that keeps a batch alive while the app is in the background.
 *
 * The type is fixed to dataSync: Android 14 requires one, and dataSync matches
 * "batch file processing". Android 15 also requires the service to start while the
 * app is visible and caps the daily total, so it exists only while compressing and
 * stops right after, never resident.
 */
class KeepAliveService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val total = intent?.getIntExtra(EXTRA_TOTAL, 0) ?: 0
        val s = AppStrings.of(this)
        ensureChannel(s)
        val notification = buildNotification(total, s)
        // The dataSync type constant only exists from API 34; passing an unknown type
        // on 12 and 13 is undefined behaviour, so older versions use the two argument
        // overload and rely on the manifest foregroundServiceType declaration.
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIF_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            @Suppress("DEPRECATION")
            startForeground(NOTIF_ID, notification)
        }
        return START_NOT_STICKY
    }

    private fun buildNotification(total: Int, s: Strings): Notification {
        val text = if (total > 0) s.serviceProcessing(total) else s.serviceProcessingUnknown
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .build()
    }

    private fun ensureChannel(s: Strings) {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, s.serviceChannel, NotificationManager.IMPORTANCE_LOW)
                    .apply { setShowBadge(false) }
            )
        }
    }

    companion object {
        private const val CHANNEL_ID = "tuya_task"
        private const val NOTIF_ID = 1001
        private const val EXTRA_TOTAL = "total"

        fun start(context: Context, total: Int) {
            val intent = Intent(context, KeepAliveService::class.java)
                .putExtra(EXTRA_TOTAL, total)
            runCatching { context.startForegroundService(intent) }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, KeepAliveService::class.java)) }
        }
    }
}
