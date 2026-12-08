package com.example.shortformblocker

import android.content.Context
import android.util.Log
import com.google.firebase.firestore.FirebaseFirestore
import java.time.LocalDate
import java.time.ZoneId

// the streak = how many days in a row the user stayed under their total daily limit
// (targeted apps limits added up). going over today's limit breaks it right away
object StreakHelper {

    private const val TAG = "StreakHelper"

    data class Streak(val current: Long, val longest: Long)

    internal data class CompletedDays(val current: Long, val longest: Long, val through: LocalDate)

    internal fun countCompletedDays(
        previous: CompletedDays,
        today: LocalDate,
        knownUsage: (LocalDate) -> Long?,
        limit: (LocalDate) -> Long
    ): CompletedDays {
        var result = previous
        var day = previous.through.plusDays(1)
        val oldestRecoverable = today.minusDays(9)
        while (day.isBefore(today)) {
            val used = knownUsage(day)
            // Wait for missing recent data. Once it ages out, resume with a new streak.
            if (used == null && !day.isBefore(oldestRecoverable)) break
            val current = if (used != null && used < limit(day)) result.current + 1 else 0
            result = CompletedDays(current, maxOf(result.longest, current), day)
            day = day.plusDays(1)
        }
        return result
    }

    // deviceUsage = what the phone has for the last few days (empty if there's no usage access)
    // saves the new streak to the user doc so the profile page shows the same thing
    fun update(
        context: Context,
        uid: String,
        deviceUsage: Map<LocalDate, Map<String, Long>>,
        today: LocalDate,
        onResult: (Streak) -> Unit
    ) {
        val userRef = FirebaseFirestore.getInstance().collection("users").document(uid)
        val usageRef = UsageSync.usageRef(uid)
        val limits = context.getSharedPreferences("settings_cache_$uid", Context.MODE_PRIVATE)
        val yesterday = today.minusDays(1)

        userRef.get().addOnSuccessListener { doc ->
            val savedStreak = doc.getLong("currentStreak") ?: 0L
            val savedLongest = doc.getLong("longestStreak") ?: 0L

            val accountStart = doc.getTimestamp("createdAt")?.toDate()
                ?.toInstant()?.atZone(ZoneId.systemDefault())?.toLocalDate()
            val checkedThrough = doc.getString("streakCheckedThrough")
                ?.let { LocalDate.parse(it) } ?: minOf(accountStart?.minusDays(1) ?: yesterday, yesterday)

            // grab saved usage for the days we still need to count (and at least the last week)
            val from = minOf(checkedThrough.plusDays(1), today.minusDays(6))
            usageRef.whereGreaterThanOrEqualTo("date", from.toString()).get()
                .addOnSuccessListener { snapshot ->
                    val stored = snapshot.documents.associateBy { it.id }

                    fun knownUsage(day: LocalDate): Long? {
                        val local = deviceUsage[day]?.values?.sum()
                        val saved = stored[day.toString()]
                        val confirmed = day == today || saved?.getBoolean("observedDay") == true
                        val remote = if (confirmed || local != null) saved?.getLong("totalMs") else null
                        return listOfNotNull(local, remote).maxOrNull()
                    }

                    val completed = countCompletedDays(
                        CompletedDays(doc.getLong("completedStreak") ?: savedStreak, savedLongest, checkedThrough),
                        today,
                        ::knownUsage
                    ) { day -> UsageMonitorService.totalLimitMs(limits, day.toString()) }

                    val todayUsage = knownUsage(today)
                    val streak = if (todayUsage != null &&
                        todayUsage >= UsageMonitorService.totalLimitMs(limits, today.toString())
                    ) 0 else completed.current

                    if (streak != savedStreak || completed.longest != savedLongest || completed.through != checkedThrough) {
                        userRef.update(
                            mapOf(
                                "currentStreak" to streak,
                                "completedStreak" to completed.current,
                                "longestStreak" to completed.longest,
                                "streakCheckedThrough" to completed.through.toString()
                            )
                        ).addOnFailureListener { e -> Log.w(TAG, "failed to save streak", e) }
                    }

                    onResult(Streak(streak, completed.longest))
                }
                .addOnFailureListener { e ->
                    // couldn't load saved usage -> just show what was saved before
                    Log.w(TAG, "failed to load usage for streak", e)
                    onResult(Streak(savedStreak, savedLongest))
                }
        }.addOnFailureListener { e ->
            Log.w(TAG, "failed to load streak", e)
        }
    }
}
