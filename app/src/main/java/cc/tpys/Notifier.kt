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
 * Completion notification.
 *
 * IMPORTANCE_LOW so it neither rings nor vibrates: it waits in the shade for the
 * user, who is usually in another app and only notices afterwards. It also never
 * interrupts someone still looking at the screen.
 */
object Notifier {

    private const val CHANNEL_ID = "tuya_done"
    private const val ID = 1002

    fun done(context: Context, r: Result) {
        if (!canNotify(context)) return
        // Nothing succeeded and nothing failed: an empty notification is just noise
        if (r.done == 0 && r.failed == 0) return

        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val s = AppStrings.of(context)
        ensureChannel(nm, s)

        val title = s.notifyTitle(r.cancelled, r.done, r.failed)
        val detail = buildString {
            if (r.srcBytes > 0 && r.outBytes > 0) {
                append(s.notifySize(fmt(r.srcBytes), fmt(r.outBytes), r.ratioPct, fmt(r.savedBytes)))
            } else {
                append(s.notifySaved(fmt(r.savedBytes)))
            }
            if (r.skipped > 0) append(s.notifySkipped(r.skipped))
            if (r.elapsedMs > 0) {
                append(s.notifyElapsed(String.format(Locale.US, "%.1fs", r.elapsedMs / 1000.0)))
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

    private fun ensureChannel(nm: NotificationManager, s: Strings) {
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, s.notifyChannelDone, NotificationManager.IMPORTANCE_LOW)
                .apply {
                    setShowBadge(false)
                    description = s.notifyChannelDoneDesc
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
