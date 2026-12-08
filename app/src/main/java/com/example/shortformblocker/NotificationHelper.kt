package com.example.shortformblocker

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

// notification channels, the ongoing "tracking" notification, and limit alerts
object NotificationHelper {

    // channels = notification categories the user can turn on/off in system settings
    private const val CHANNEL_TRACKING = "tracking"   // quiet, always there while tracking
    private const val CHANNEL_ALERTS = "limit_alerts" // pops up with sound

    const val TRACKING_NOTIFICATION_ID = 1
    private const val ALERT_ID_BASE = 100 // + app index, so each app gets its own alert

    // safe to call more than once, android ignores channels that already exist
    fun createChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_TRACKING, "Usage tracking", NotificationManager.IMPORTANCE_LOW)
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ALERTS, "Limit alerts", NotificationManager.IMPORTANCE_HIGH)
        )
    }

    // android 13+ needs the POST_NOTIFICATIONS permission, older versions always allow it
    fun canNotify(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED

    // tapping a notification opens the app
    private fun openAppIntent(context: Context): PendingIntent =
        PendingIntent.getActivity(
            context, 0,
            Intent(context, AuthActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE
        )

    // the always-on notification a foreground service has to show
    fun trackingNotification(context: Context): Notification =
        NotificationCompat.Builder(context, CHANNEL_TRACKING)
            .setSmallIcon(R.drawable.ic_insights)
            .setContentTitle("Tracking your screen time")
            .setContentText("Watching YouTube and Instagram")
            .setOngoing(true)
            .setContentIntent(openAppIntent(context))
            .build()

    // a popup alert about a limit (warning, time's up, or reminder)
    fun showLimitAlert(context: Context, appKey: String, title: String, text: String): Boolean {
        val notifications = NotificationManagerCompat.from(context)
        val channel = context.getSystemService(NotificationManager::class.java)
            .getNotificationChannel(CHANNEL_ALERTS)
        if (!canNotify(context) || !notifications.areNotificationsEnabled() ||
            channel == null || channel.importance == NotificationManager.IMPORTANCE_NONE
        ) return false
        val id = ALERT_ID_BASE + UsageStatsHelper.TRACKED_PACKAGES.values.indexOf(appKey).coerceAtLeast(0)
        val notification = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_insights)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_HIGH) // for android 7 and below
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(context))
            .build()
        return try {
            notifications.notify(id, notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }
}
