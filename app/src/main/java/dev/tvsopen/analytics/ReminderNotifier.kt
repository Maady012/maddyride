package dev.tvsopen.analytics

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import dev.tvsopen.prefs.ReminderStore

/**
 * Posts one notification per day when a service or document reminder is due or
 * due soon. Silent when nothing needs attention and when notification
 * permission is missing; the in-app card still shows the status either way.
 */
object ReminderNotifier {
    const val CHANNEL = "ride_reminders"
    const val NOTIF_ID = 4202

    fun checkAndNotify(ctx: Context, odoKm: Float, avgDailyKm30d: Float?, todayEpoch: Long) {
        val docs = ReminderStore.documents(ctx, todayEpoch)
        val service = if (odoKm > 0f) {
            AnalyticsCalculator.predictService(odoKm, avgDailyKm30d)
        } else {
            null
        }
        val lines = ReminderCalculator.alertLines(
            serviceRemainingKm = service?.remainingKm ?: Int.MAX_VALUE,
            serviceDays = service?.estimatedDays,
            documents = docs,
        )
        if (lines.isEmpty()) return
        if (ReminderStore.lastNotifiedDay(ctx) == todayEpoch) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL,
                    "Service & document reminders",
                    NotificationManager.IMPORTANCE_DEFAULT,
                )
            )
        }
        val launch = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName) ?: return
        launch.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pending = PendingIntent.getActivity(
            ctx,
            1,
            launch,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_agenda)
            .setContentTitle("TVSRide reminder")
            .setContentText(lines.first())
            .setStyle(NotificationCompat.BigTextStyle().bigText(lines.joinToString("\n")))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        nm.notify(NOTIF_ID, notification)
        ReminderStore.markNotified(ctx, todayEpoch)
    }
}
