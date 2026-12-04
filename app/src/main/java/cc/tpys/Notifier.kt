package cc.tpys

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import java.util.Locale

/**
 * 压缩完成通知。
 *
 * 走 IMPORTANCE_LOW：不响铃不震动，只是留在通知栏里备查——
 * 用户多半正在别的应用里，回到图压才发现跑完了；正在看界面时也不会被打断。
 */
object Notifier {

    private const val CHANNEL_ID = "tuya_done"
    private const val ID = 1002

    fun done(context: Context, r: Result) {
        if (!canNotify(context)) return
        // 一张没成也没什么好报的，别用空通知占位置
        if (r.done == 0 && r.failed == 0) return

        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        ensureChannel(nm)

        val title = when {
            r.cancelled -> "已中止 · 完成 ${r.done} 张"
            r.failed > 0 -> "完成 ${r.done} 张 · 失败 ${r.failed} 张"
            else -> "完成 ${r.done} 张"
        }
        val detail = buildString {
            if (r.srcBytes > 0 && r.outBytes > 0) {
                append(fmt(r.srcBytes))
                append(" → ")
                append(fmt(r.outBytes))
                append("（${r.ratioPct}%）　省 ")
                append(fmt(r.savedBytes))
            } else {
                append("省 ")
                append(fmt(r.savedBytes))
            }
            if (r.skipped > 0) append("　跳过 ${r.skipped} 张")
            if (r.elapsedMs > 0) {
                append("　")
                append(String.format(Locale.US, "%.1fs", r.elapsedMs / 1000.0))
            }
        }

        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val n = Notification.Builder(context, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(detail)
            .setStyle(Notification.BigTextStyle().bigText(detail))
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setShowWhen(true)
            .build()
        runCatching { nm.notify(ID, n) }
    }

    private fun canNotify(context: Context): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 33) return true
        return context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun ensureChannel(nm: NotificationManager) {
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "完成提醒", NotificationManager.IMPORTANCE_LOW)
                .apply {
                    setShowBadge(false)
                    description = "批量压缩结束后提示结果"
                }
        )
    }

    private fun fmt(b: Long): String {
        if (b < 1024) return "$b B"
        val kb = b / 1024.0
        if (kb < 1024) return String.format(Locale.US, "%.0f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
        return String.format(Locale.US, "%.2f GB", mb / 1024.0)
    }
}
