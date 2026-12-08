package com.example.shortformblocker

import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import java.time.LocalDate

object UsageSync {
    private fun userRef(uid: String): DocumentReference =
        FirebaseFirestore.getInstance().collection("users").document(uid)

    fun usageRef(uid: String): CollectionReference = userRef(uid).collection("dailyUsage")

    fun leaderboardRef(uid: String): CollectionReference = userRef(uid).collection("leaderboardUsage")

    fun saveDays(
        uid: String, today: LocalDate, deviceUsage: Map<LocalDate, Map<String, Long>>
    ): Task<Unit> {
        val usage = usageRef(uid)
        val leaderboard = leaderboardRef(uid)
        return FirebaseFirestore.getInstance().runTransaction { transaction ->
            // Firestore transactions require all reads before any writes.
            val savedDays = deviceUsage.keys.associateWith { day ->
                transaction.get(usage.document(day.toString()))
            }
            val leaderboardUpdates = deviceUsage.mapValues { (day, apps) ->
                val savedTotal = savedDays.getValue(day).getLong("totalMs")
                val freshTotal = apps.values.sum()
                if (savedTotal == null || freshTotal > savedTotal) {
                    freshTotal
                } else {
                    // Backfill a missing or older total from a private record already in Firebase.
                    val shared = transaction.get(leaderboard.document(day.toString()))
                    savedTotal.takeIf { shared.getLong("totalMs") != it }
                }
            }
            for ((day, apps) in deviceUsage) {
                val saved = savedDays.getValue(day)
                val freshTotal = apps.values.sum()
                val savedTotal = saved.getLong("totalMs")
                val observedDay = day.isBefore(today)
                if (savedTotal == null || freshTotal > savedTotal) {
                    transaction.set(saved.reference, dayData(day, apps, observedDay), SetOptions.merge())
                } else if (observedDay && saved.getBoolean("observedDay") != true) {
                    transaction.update(saved.reference, "observedDay", true)
                }
                leaderboardUpdates[day]?.let { total ->
                    transaction.set(
                        leaderboard.document(day.toString()),
                        mapOf("date" to day.toString(), "totalMs" to total)
                    )
                }
            }
        }
    }

    private fun dayData(day: LocalDate, apps: Map<String, Long>, observedDay: Boolean) = mapOf(
        "date" to day.toString(),
        "totalMs" to apps.values.sum(),
        "apps" to apps,
        "observedDay" to observedDay,
        "updatedAt" to FieldValue.serverTimestamp()
    )
}
