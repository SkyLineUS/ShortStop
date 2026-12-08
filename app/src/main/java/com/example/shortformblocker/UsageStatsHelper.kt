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

    // gives back foreground time (ms) per tracked app for each day, e.g. {2026-11-29={youtube=600000}}
    // this is slow, so don't call it on the main thread
    fun usageForDays(context: Context, days: List<LocalDate>): Map<LocalDate, Map<String, Long>> {
        val zone = ZoneId.systemDefault()

        // associateWith makes a map of day -> that day's usage
        return days.associateWith { day ->
            // turn the day into start/end timestamps
            val start = day.atStartOfDay(zone).toInstant().toEpochMilli()
            val end = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            usageForRange(context, start, end)
        }
    }

    // gives back foreground time (ms) per tracked app between start and end
    fun usageForRange(context: Context, start: Long, end: Long): Map<String, Long> =
        usageSnapshot(context, start, end).totals

    // totals = time per app, openApps = tracked apps that are still open at the end of the range
    // (for today, openApps is whatever tracked app is on screen right now)
    data class UsageSnapshot(val totals: Map<String, Long>, val openApps: Set<String>)

    // log time when the app was opened -> log time when it closes -> add total time open
    fun usageSnapshot(context: Context, start: Long, end: Long): UsageSnapshot {
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val totals = HashMap<String, Long>()    // app key -> total time
        val openSince = HashMap<String, Long>() // app key -> when it was opened
        val seen = HashSet<String>()            // apps we've already seen an event for

        // grab every app event in the range (null if we don't have access)
        val events = usm.queryEvents(start, end) ?: return UsageSnapshot(emptyMap(), emptySet())

        // reuse one event object instead of making a new one for every event
        val event = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)

            // skip apps we're not tracking
            val key = TRACKED_PACKAGES[event.packageName] ?: continue

            when (event.eventType) {
                // app opened: save the time (putIfAbsent keeps the earlier time if it's already open)
                EVENT_RESUMED -> openSince.putIfAbsent(key, event.timeStamp)

                // app closed: add how long it was open
                EVENT_PAUSED -> {
                    // if the first thing we see is a close, the app was already open when
                    // the range started (like using it past midnight), so count from the start
                    val from = openSince.remove(key) ?: if (key !in seen) start else null
                    if (from != null && event.timeStamp > from) {
                        totals[key] = (totals[key] ?: 0L) + (event.timeStamp - from)
                    }
                }
            }
            seen.add(key)
        }

        // anything still open when the range ends gets counted up to the end,
        // or up to right now if it's today and the day isn't over yet
        val cutoff = minOf(end, System.currentTimeMillis())
        openSince.forEach { (key, from) ->
            if (cutoff > from) totals[key] = (totals[key] ?: 0L) + (cutoff - from)
        }
        return UsageSnapshot(totals, openSince.keys.toSet())
    }

    // today's usage from midnight until now, plus which tracked app is open right now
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
