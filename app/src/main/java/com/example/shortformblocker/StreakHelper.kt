package com.example.shortformblocker

import android.content.Context
import android.util.Log
import com.google.firebase.firestore.FirebaseFirestore
import java.time.LocalDate

// the streak = how many days in a row the user stayed under their total daily limit
// (targeted apps limits added up). going over today's limit breaks it right away
object StreakHelper {

    private const val TAG = "StreakHelper"

    data class Streak(val current: Long, val longest: Long)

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

            // the last day that's already been counted. accounts that don't have this yet
            // just start counting from today
            val checkedThrough = doc.getString("streakCheckedThrough")
                ?.let { LocalDate.parse(it) } ?: yesterday

            // grab saved usage for the days we still need to count (and at least the last week)
            val from = minOf(checkedThrough.plusDays(1), today.minusDays(6))
            usageRef.whereGreaterThanOrEqualTo("date", from.toString()).get()
                .addOnSuccessListener { snapshot ->
                    val stored = snapshot.documents.associate { it.id to (it.getLong("totalMs") ?: 0L) }

                    // save the phone's numbers too, so they're still around after android deletes them
                    UsageSync.saveRecentDays(usageRef, deviceUsage, stored, today)

                    // same as metrics: take whichever is bigger, phone or firestore
                    fun overLimit(day: LocalDate): Boolean {
                        val used = maxOf(
                            deviceUsage[day]?.values?.sum() ?: 0L,
                            stored[day.toString()] ?: 0L
                        )
                        return used > UsageMonitorService.totalLimitMs(limits, day.toString())
                    }

                    // go through each finished day we haven't counted yet
                    // (days with no usage at all count as staying under the limit)
                    var streak = savedStreak
                    var longest = savedLongest
                    var day = checkedThrough.plusDays(1)
                    while (!day.isAfter(yesterday)) {
                        streak = if (overLimit(day)) 0 else streak + 1
                        longest = maxOf(longest, streak)
                        day = day.plusDays(1)
                    }

                    // today isn't over so it doesn't add to the streak yet, but going over breaks it now
                    if (overLimit(today)) streak = 0

                    // only write if something changed
                    if (streak != savedStreak || longest != savedLongest || checkedThrough != yesterday) {
                        userRef.update(
                            mapOf(
                                "currentStreak" to streak,
                                "longestStreak" to longest,
                                "streakCheckedThrough" to yesterday.toString()
                            )
                        ).addOnFailureListener { e -> Log.w(TAG, "failed to save streak", e) }
                    }

                    onResult(Streak(streak, longest))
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
