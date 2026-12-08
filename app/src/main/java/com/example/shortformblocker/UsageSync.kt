package com.example.shortformblocker

import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import java.time.LocalDate

object UsageSync {
    fun usageRef(uid: String): CollectionReference =
        FirebaseFirestore.getInstance()
            .collection("users").document(uid)
            .collection("dailyUsage")

    fun saveDays(uid: String, deviceUsage: Map<LocalDate, Map<String, Long>>): Task<Unit> {
        val usage = usageRef(uid)
        return FirebaseFirestore.getInstance().runTransaction { transaction ->
            // Firestore transactions require all reads before any writes.
            val savedDays = deviceUsage.keys.associateWith { day ->
                transaction.get(usage.document(day.toString()))
            }
            for ((day, apps) in deviceUsage) {
                val saved = savedDays.getValue(day)
                val freshTotal = apps.values.sum()
                val savedTotal = saved.getLong("totalMs")
                if (savedTotal == null || freshTotal > savedTotal) {
                    transaction.set(saved.reference, dayData(day, apps), SetOptions.merge())
                }
            }
        }
    }

    private fun dayData(day: LocalDate, apps: Map<String, Long>) = mapOf(
        "date" to day.toString(),
        "totalMs" to apps.values.sum(),
        "apps" to apps,
        "updatedAt" to FieldValue.serverTimestamp()
    )
}
