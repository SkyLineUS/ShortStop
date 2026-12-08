package com.example.shortformblocker

import android.Manifest
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import java.time.LocalDate
import java.time.ZoneId

/**
 * Helper for reading app usage from the system's UsageStatsManager.
 * Requires the user to grant "Usage access" in system settings.
 */
object UsageStatsHelper {

    // the apps we're tracking: package name -> short key
    // keys match the trackedApps doc ids in firestore (look in HomeFragment)
    // if more apps want to be tracked then add its package name here
    val TRACKED_PACKAGES = mapOf(
        "com.google.android.youtube" to "youtube",
        "com.instagram.android" to "instagram"
    )

    // two event types
    // resumed = app opened on screen, paused = app left the screen
    // these are the same numbers as ACTIVITY_RESUMED / ACTIVITY_PAUSED (api 29+) and
    // MOVE_TO_FOREGROUND / MOVE_TO_BACKGROUND (api 26-28), so using the raw
    // numbers works on every version without deprecation warnings
    private const val EVENT_RESUMED = 1
    private const val EVENT_PAUSED = 2

    // Returns true if the user has granted this app Usage access
    @Suppress("DEPRECATION")
    fun hasUsageAccess(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName
            )
        } else {
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName
            )
        }
        return if (mode == AppOpsManager.MODE_DEFAULT) {
            context.checkCallingOrSelfPermission(Manifest.permission.PACKAGE_USAGE_STATS) ==
                    PackageManager.PERMISSION_GRANTED
        } else {
            mode == AppOpsManager.MODE_ALLOWED
        }
    }

    // An empty app map means confirmed zero. A missing day means no usable history.
    fun usageForDays(context: Context, days: List<LocalDate>): Map<LocalDate, Map<String, Long>> {
        val zone = ZoneId.systemDefault()
        return buildMap {
            for (day in days) {
                val start = day.atStartOfDay(zone).toInstant().toEpochMilli()
                val end = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                val snapshot = usageSnapshot(context, start, end)
                if (snapshot.historyAvailable) put(day, snapshot.totals)
            }
        }
    }

    data class UsageSnapshot(
        val totals: Map<String, Long>,
        val openApps: Set<String>,
        val historyAvailable: Boolean
    )

    private fun usageSnapshot(context: Context, start: Long, end: Long): UsageSnapshot {
        val manager = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val totals = mutableMapOf<String, Long>()
        val openSince = mutableMapOf<String, Long>()
        val seen = mutableSetOf<String>()
        val cutoff = minOf(end, System.currentTimeMillis())

        // Read the preceding day to establish which sessions were already open at midnight.
        val events = manager.queryEvents(start - 86_400_000L, cutoff)
            ?: return UsageSnapshot(emptyMap(), emptySet(), false)
        val historyAvailable = events.hasNextEvent()

        fun addTime(key: String, from: Long, until: Long) {
            val duration = until - maxOf(start, from)
            if (duration > 0) totals[key] = (totals[key] ?: 0L) + duration
        }

        val event = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.eventType == UsageEvents.Event.DEVICE_SHUTDOWN ||
                event.eventType == UsageEvents.Event.DEVICE_STARTUP
            ) {
                openSince.forEach { (key, from) -> addTime(key, from, event.timeStamp) }
                openSince.clear()
                seen.addAll(TRACKED_PACKAGES.values)
                continue
            }
            val key = TRACKED_PACKAGES[event.packageName] ?: continue
            when (event.eventType) {
                EVENT_RESUMED -> openSince.putIfAbsent(key, event.timeStamp)
                EVENT_PAUSED -> {
                    val from = openSince.remove(key) ?: if (key !in seen) start else null
                    if (from != null) addTime(key, from, event.timeStamp)
                }
                else -> continue
            }
            seen.add(key)
        }

        openSince.forEach { (key, from) -> addTime(key, from, cutoff) }
        return UsageSnapshot(totals, openSince.keys.toSet(), historyAvailable)
    }

    fun todaySnapshot(context: Context, day: LocalDate): UsageSnapshot {
        val midnight = day.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        return usageSnapshot(context, midnight, System.currentTimeMillis())
    }

    // turns ms into something readable like "45m" or "1h 5m"
    fun formatDuration(ms: Long): String {
        val totalMinutes = ms / 60_000  // 60,000 ms in a minute
        val hours = totalMinutes / 60
        val minutes = totalMinutes % 60 // leftover minutes after the full hours
        return if (hours > 0) "${hours}h ${minutes}m" else "${minutes}m"
    }
}
