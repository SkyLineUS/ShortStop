package com.example.shortformblocker

import android.util.Log
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import java.time.LocalDate

// saving daily usage to firestore (used by MetricsFragment)
object UsageSync {

    private const val TAG = "UsageSync"

    // users/{uid}/dailyUsage
    fun usageRef(uid: String): CollectionReference =
        FirebaseFirestore.getInstance()
            .collection("users").document(uid)
            .collection("dailyUsage")

    // writes the last 7 days (the phone still has full data for these) to firestore
    // stored = what's already saved (date -> total ms), so days that didn't change get skipped
    fun saveRecentDays(
        usageRef: CollectionReference,
        deviceUsage: Map<LocalDate, Map<String, Long>>,
        stored: Map<String, Long>,
        today: LocalDate
    ) {
        val oldestToSave = today.minusDays(6)
        val batch = FirebaseFirestore.getInstance().batch()
        var hasWrites = false

        deviceUsage.forEach { (day, apps) ->
            if (day.isBefore(oldestToSave)) return@forEach

            // only write if the day is new or the total went up, so we don't waste writes
            val total = apps.values.sum()
            val saved = stored[day.toString()]
            if (saved != null && total <= saved) return@forEach

            batch.set(usageRef.document(day.toString()), dayData(day, apps), SetOptions.merge())
            hasWrites = true
        }

        // send all the writes at once
        if (hasWrites) {
            batch.commit().addOnFailureListener { e -> Log.w(TAG, "failed to save usage", e) }
        }
    }

    // what one day's document looks like
    private fun dayData(day: LocalDate, apps: Map<String, Long>) = mapOf(
        "date" to day.toString(),
        "totalMs" to apps.values.sum(),
        "apps" to apps, // per app breakdown, e.g. {youtube=600000, instagram=120000}
        "updatedAt" to FieldValue.serverTimestamp()
    )
}
