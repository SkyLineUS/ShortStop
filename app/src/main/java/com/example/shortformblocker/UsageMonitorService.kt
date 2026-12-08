package com.example.shortformblocker

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.google.android.gms.tasks.Task
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import java.time.LocalDate
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

// runs in the background (with an ongoing notification) and every 30 sec checks
// how long the user's been on the targeted app today. sends a warning 5 min before
// the limit, a "time's up" at the limit, and reminders if they keep going
class UsageMonitorService : Service() {

    companion object {
        private const val TAG = "UsageMonitorService"
        private const val CHECK_EVERY_SEC = 30L
        private const val SYNC_INTERVAL_MS = 60_000L
        private const val WARN_BEFORE_MS = 5 * 60_000L     // "warn me 5 min before limit"
        private const val REMIND_EVERY_MS = 5 * 60_000L    // "remind me if ignored"

        // same defaults as SignUpFragment / SettingsFragment
        private val DEFAULT_LIMITS = mapOf("youtube" to 60L, "instagram" to 45L)
        private val DISPLAY_NAMES = mapOf("youtube" to "YouTube", "instagram" to "Instagram")

        // starts tracking (only if logged in and usage access is on). safe to call a bunch of times
        fun start(context: Context) {
            if (FirebaseAuth.getInstance().currentUser == null) return
            if (!UsageStatsHelper.hasUsageAccess(context)) return
            try {
                ContextCompat.startForegroundService(context, Intent(context, UsageMonitorService::class.java))
            } catch (e: IllegalStateException) {
                // android sometimes blocks this, it'll try again next time the app opens
                Log.w(TAG, "couldn't start tracking service", e)
            }
        }

        // stops tracking (on log out)
        fun stop(context: Context) {
            context.stopService(Intent(context, UsageMonitorService::class.java))
        }

        // the limit for a day in minutes (a pending limit kicks in once its date arrives, same as settings)
        // also used by StreakHelper
        fun limitFor(cache: SharedPreferences, app: String, day: String): Long {
            val current = cache.getLong("${app}_limit", DEFAULT_LIMITS[app] ?: 60L)
            val pendingDate = cache.getString("${app}_date", null)
            return if (cache.contains("${app}_pending") && pendingDate != null && day >= pendingDate) {
                cache.getLong("${app}_pending", current)
            } else current
        }

        // targeted app limits added up, in ms
        fun totalLimitMs(cache: SharedPreferences, day: String): Long =
            DEFAULT_LIMITS.keys.sumOf { limitFor(cache, it, day) } * 60_000L
    }

    // background thread that runs check() every 30 sec
    private var scheduler: ScheduledExecutorService? = null

    private data class SyncAttempt(
        val uid: String,
        val day: LocalDate,
        val totalMs: Long,
        val startedAt: Long,
        val task: Task<Unit>
    )

    // Accessed only on the monitor's scheduler thread.
    private var lastSyncAttempt: SyncAttempt? = null
    private var lastSuccessfulSync: SyncAttempt? = null

    // nothing binds to this service, it's only started
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        NotificationHelper.createChannels(this)

        // android requires this within a few seconds of startForegroundService()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else 0
        try {
            ServiceCompat.startForeground(
                this, NotificationHelper.TRACKING_NOTIFICATION_ID,
                NotificationHelper.trackingNotification(this), type
            )
        } catch (e: Exception) {
            Log.w(TAG, "couldn't go foreground", e)
            stopSelf()
            return START_NOT_STICKY
        }

        val uid = FirebaseAuth.getInstance().currentUser?.uid
        if (uid == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        // grab the latest limits each time the app opens
        refreshLimits(uid)

        // start the 30 sec loop (only once, even if start() gets called again)
        if (scheduler == null) {
            scheduler = Executors.newSingleThreadScheduledExecutor().apply {
                scheduleWithFixedDelay({ check() }, 0, CHECK_EVERY_SEC, TimeUnit.SECONDS)
            }
        }
        return START_STICKY // if android kills the service, it'll restart it later
    }

    override fun onDestroy() {
        super.onDestroy()
        scheduler?.shutdownNow()
    }

    // the settings page caches limits in settings_cache_$uid, so read from the same place
    private fun settingsCache(uid: String): SharedPreferences =
        getSharedPreferences("settings_cache_$uid", MODE_PRIVATE)

    // copies the limits + notification toggles from firestore into the settings cache
    private fun refreshLimits(uid: String) {
        val cache = settingsCache(uid)
        val userRef = FirebaseFirestore.getInstance().collection("users").document(uid)

        userRef.get().addOnSuccessListener { doc ->
            cache.edit {
                doc.getBoolean("warnBeforeLimit")?.let { putBoolean("warnBeforeLimit", it) }
                doc.getBoolean("remindIfIgnored")?.let { putBoolean("remindIfIgnored", it) }
            }
        }
        userRef.collection("trackedApps").get().addOnSuccessListener { snapshot ->
            cache.edit {
                snapshot.documents.forEach { doc ->
                    val app = doc.id
                    doc.getLong("dailyLimitMin")?.let { putLong("${app}_limit", it) }
                    val pending = doc.getLong("pendingLimitMin")
                    val pendingDate = doc.getString("pendingLimitDate")
                    if (pending != null && pendingDate != null) {
                        putLong("${app}_pending", pending)
                        putString("${app}_date", pendingDate)
                    } else {
                        remove("${app}_pending")
                        remove("${app}_date")
                    }
                }
            }
        }
    }

    private fun syncUsage(uid: String, day: LocalDate, apps: Map<String, Long>) {
        val now = SystemClock.elapsedRealtime()
        val previousAttempt = lastSyncAttempt
        if (previousAttempt != null) {
            if (!previousAttempt.task.isComplete) return
            if (previousAttempt.task.isSuccessful) lastSuccessfulSync = previousAttempt
            if (previousAttempt.uid == uid && previousAttempt.day == day &&
                now - previousAttempt.startedAt < SYNC_INTERVAL_MS
            ) return
        }

        val totalMs = apps.values.sum()
        val synced = lastSuccessfulSync
        val needsBackfill = synced == null || synced.uid != uid || synced.day != day
        if (!needsBackfill && totalMs <= synced.totalMs) return

        // Refresh completed days at startup and rollover, including yesterday's final total.
        val recentUsage = if (needsBackfill) {
            UsageStatsHelper.usageForDays(this, (1L..6L).map { day.minusDays(it) })
        } else {
            emptyMap()
        }
        val task = UsageSync.saveDays(uid, day, recentUsage + (day to apps))
        lastSyncAttempt = SyncAttempt(uid, day, totalMs, now, task)
        task.addOnFailureListener { e -> Log.w(TAG, "failed to sync usage", e) }
    }

    // Runs every 30 seconds to sync usage and check open apps for alerts.
    private fun check() {
        // an uncaught error would stop the loop for good, so catch everything
        try {
            val uid = FirebaseAuth.getInstance().currentUser?.uid
            if (uid == null) { // logged out
                stopSelf()
                return
            }
            if (!UsageStatsHelper.hasUsageAccess(this)) return

            val day = LocalDate.now()
            val snapshot = UsageStatsHelper.todaySnapshot(this, day)
            if (snapshot.historyAvailable) syncUsage(uid, day, snapshot.totals)
            if (snapshot.openApps.isEmpty()) return // not on youtube/instagram right now

            val settings = settingsCache(uid)
            val today = day.toString()
            val now = System.currentTimeMillis()

            // remembers which alerts were sent today so they don't repeat. resets each day
            val alerts = getSharedPreferences("alerts_$uid", MODE_PRIVATE)
            if (alerts.getString("date", null) != today) {
                alerts.edit {
                    clear()
                    putString("date", today)
                }
            }

            for (app in snapshot.openApps) {
                val used = snapshot.totals[app] ?: 0L
                val limitMin = limitFor(settings, app, today)
                val limitMs = limitMin * 60_000L
                val name = DISPLAY_NAMES[app] ?: app

                if (used >= limitMs) {
                    // past the limit: first time -> time's up, after that -> remind every 5 min (if on)
                    val lastAlert = alerts.getLong("${app}_alerted", 0L)
                    val remind = settings.getBoolean("remindIfIgnored", true)
                    if (lastAlert == 0L) {
                        val posted = NotificationHelper.showLimitAlert(
                            this, app, "Time's up for $name",
                            "You've hit your $limitMin-minute daily limit. Time for a break!"
                        )
                        if (posted) alerts.edit { putLong("${app}_alerted", now) }
                    } else if (remind && now - lastAlert >= REMIND_EVERY_MS) {
                        val posted = NotificationHelper.showLimitAlert(
                            this, app, "Still on $name",
                            "You're ${UsageStatsHelper.formatDuration(used - limitMs)} over your daily limit"
                        )
                        if (posted) alerts.edit { putLong("${app}_alerted", now) }
                    }
                } else if (used >= limitMs - WARN_BEFORE_MS &&
                    settings.getBoolean("warnBeforeLimit", true) &&
                    !alerts.getBoolean("${app}_warned", false)
                ) {
                    // within 5 min of the limit -> warn once
                    val posted = NotificationHelper.showLimitAlert(
                        this, app, "${UsageStatsHelper.formatDuration(limitMs - used)} left on $name",
                        "You've used ${UsageStatsHelper.formatDuration(used)} of your $limitMin-minute limit"
                    )
                    if (posted) alerts.edit { putBoolean("${app}_warned", true) }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "check failed", e)
        }
    }
}
