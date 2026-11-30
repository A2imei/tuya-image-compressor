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
 * 压缩期间的前台服务，防止切后台被系统冻结。
 *
 * 类型固定 dataSync：Android 14 起必须声明类型，dataSync 与「批量文件处理」语义对应。
 * 注意 Android 15 的约束——必须在前台可见时启动，且每日累计有上限，
 * 所以它只在压缩进行中存在，用完立刻停，不做常驻。
 */
class KeepAliveService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val total = intent?.getIntExtra(EXTRA_TOTAL, 0) ?: 0
        ensureChannel()
        val notification = buildNotification(total)
        // dataSync 类型常量是 API 34 才有的；12/13 上传入未知 type 属未定义行为，
        // 老版本走两参数重载即可，类型声明由 Manifest 的 foregroundServiceType 兜底。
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

    private fun buildNotification(total: Int): Notification {
        val text = if (total > 0) "正在处理 $total 张图片" else "正在处理图片"
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("图压")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .build()
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "压缩任务", NotificationManager.IMPORTANCE_LOW)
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
