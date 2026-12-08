package com.example.shortformblocker

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import androidx.fragment.app.Fragment
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import java.util.concurrent.Executors

// TODO: Rename parameter arguments, choose names that match
// the fragment initialization parameters, e.g. ARG_ITEM_NUMBER
private const val ARG_PARAM1 = "param1"
private const val ARG_PARAM2 = "param2"
private const val TAG = "MetricsFragment"

/**
 * A simple [Fragment] subclass.
 * Use the [MetricsFragment.newInstance] factory method to
 * create an instance of this fragment.
 */
class MetricsFragment : Fragment() {
    // TODO: Rename and change types of parameters
    private var param1: String? = null
    private var param2: String? = null

    // Background thread for reading usage stats, and a handler to post results back to the UI
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        arguments?.let {
            param1 = it.getString(ARG_PARAM1)
            param2 = it.getString(ARG_PARAM2)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        // Inflate the layout for this fragment
        return inflater.inflate(R.layout.fragment_metrics, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        // Open the system Usage access screen so the user can grant access
        view.findViewById<Button>(R.id.grantUsageAccessButton).setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            } catch (e: ActivityNotFoundException) {
                Toast.makeText(
                    requireContext(),
                    "Usage access settings aren't available on this device",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        loadLeaderboard()
    }

    override fun onResume() {
        super.onResume()
        // Re-check every time, since the user may be returning from Settings
        val hasAccess = UsageStatsHelper.hasUsageAccess(requireContext())
        view?.findViewById<View>(R.id.usageAccessCard)?.visibility =
            if (hasAccess) View.GONE else View.VISIBLE

        if (hasAccess) loadWeeklyUsage()
    }

    override fun onDestroy() {
        super.onDestroy()
        // kill the background thread when the fragment's gone so it doesn't leak
        executor.shutdown()
    }

    // grabs usage for last week (sun-sat) and this week (sun-today) in the background
    private fun loadWeeklyUsage() {
        // use the app context in the background so its not holding onto the fragment/activity if the user leaves the page
        val appContext = requireContext().applicationContext

        // figure out which days to load. weeks start on sunday to match the SUN-SAT labels
        val today = LocalDate.now()
        val thisWeekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY))
        val lastWeekStart = thisWeekStart.minusWeeks(1)

        // 14 days starting from last sunday, minus any days that haven't happened yet
        val days = (0L until 14L)
            .map { lastWeekStart.plusDays(it) }
            .filter { !it.isAfter(today) }

        // reading usage needs time to load, so keep it off the main (ui) thread
        executor.execute {
            val usage = UsageStatsHelper.usageForDays(appContext, days)

            // views can only be touched on the main thread, so hop back over to it
            mainHandler.post {
                // user might've left the page while this was loading
                if (!isAdded || view == null) return@post

                syncWithFirestore(usage, lastWeekStart, today)
            }
        }
    }

    // saves recent days to firestore and fills in older days from what was saved before
    // (android only keeps ~7-10 days of usage, so firestore is how we remember last week)
    private fun syncWithFirestore(
        deviceUsage: Map<LocalDate, Map<String, Long>>,
        lastWeekStart: LocalDate,
        today: LocalDate
    ) {
        // daily totals from the phone, e.g. 2026-11-29 -> 720000
        val deviceTotals = deviceUsage.mapValues { (_, apps) -> apps.values.sum() }

        // not logged in -> just use what the phone has
        val uid = FirebaseAuth.getInstance().currentUser?.uid
        if (uid == null) {
            showWeeklyUsage(deviceTotals)
            return
        }

        // users/{uid}/dailyUsage/{yyyy-MM-dd}
        val usageRef = UsageSync.usageRef(uid)

        // dates are saved as yyyy-MM-dd text, which sorts the same as the actual dates
        usageRef.whereGreaterThanOrEqualTo("date", lastWeekStart.toString())
            .get()
            .addOnSuccessListener { snapshot ->
                // what was saved before: date -> total ms
                val stored = snapshot.documents.associate { doc ->
                    doc.id to (doc.getLong("totalMs") ?: 0L)
                }

                // keep whichever number is bigger for each day
                // - a save from earlier today will be lower than the real total
                // - a day android already deleted shows up as 0 on the phone
                val merged = deviceTotals.mapValues { (day, total) ->
                    maxOf(total, stored[day.toString()] ?: 0L)
                }

                UsageSync.saveRecentDays(usageRef, deviceUsage, stored, today)

                if (!isAdded || view == null) return@addOnSuccessListener
                showWeeklyUsage(merged)
            }
            .addOnFailureListener { e ->
                // couldn't reach firestore -> fall back to the phone's numbers
                Log.w(TAG, "failed to load saved usage", e)
                if (!isAdded || view == null) return@addOnFailureListener
                showWeeklyUsage(deviceTotals)
            }
    }

    // splits the 14 days into this week and last week and draws them on the chart
    private fun showWeeklyUsage(totals: Map<LocalDate, Long>) {
        if (totals.isEmpty()) return

        // totals always starts at last week's sunday and ends today
        val lastWeekStart = totals.keys.min()
        val thisWeekStart = lastWeekStart.plusWeeks(1)
        val today = totals.keys.max()

        // 7 values each, sun-sat
        // days later this week haven't happened yet, so they're null (not drawn)
        val thisWeek = (0L until 7L).map { i ->
            val day = thisWeekStart.plusDays(i)
            if (day.isAfter(today)) null else totals[day] ?: 0L
        }
        val lastWeek = (0L until 7L).map { i ->
            totals[lastWeekStart.plusDays(i)] ?: 0L
        }

        view?.findViewById<UsageChartView>(R.id.weeklyChartView)?.setData(thisWeek, lastWeek)
    }

    private data class LeaderboardUser(
        val name: String,
        val username: String,
        val totalMs: Long
    )

    // Shows the leaderboard with lowest screen times first
    private fun showLeaderboard(users: List<LeaderboardUser>) {
        val container = view?.findViewById<LinearLayout>(
            R.id.leaderboardContainer
        ) ?: return
        // Clear old cards
        container.removeAllViews()
        val sortedUsers = users.sortedBy { it.totalMs }
        // One card for each user
        sortedUsers.forEachIndexed { index, user ->
            val card = layoutInflater.inflate(
                R.layout.item_leaderboard,
                container,
                false
            )

            card.findViewById<TextView>(R.id.rankTextView).text =
                "${index + 1}"

            card.findViewById<TextView>(R.id.nameTextView).text =
                user.name

            card.findViewById<TextView>(R.id.usernameTextView).text =
                "@${user.username}"

            card.findViewById<TextView>(R.id.timeTextView).text =
                UsageStatsHelper.formatDuration(user.totalMs)

            container.addView(card)
        }
    }

    // Loads screen time for this week for you and friends
    private fun loadLeaderboard() {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        val db = FirebaseFirestore.getInstance()
        // Start week on Sunday
        val today = LocalDate.now()
        val weekStart = today.with(
            TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY)
        )

        db.collection("users").document(uid)
            .collection("friends")
            .get().addOnSuccessListener { snapshot ->
                val userIds = (
                        listOf(uid) + snapshot.documents.map { it.id }
                        ).distinct()

                val users = mutableListOf<LeaderboardUser>()
                // Loads each user and displays leaderboard
                fun loadNext(index: Int) {
                    if (index >= userIds.size) {
                        if (isAdded && view != null) {
                            showLeaderboard(users)
                        }
                        return
                    }

                    val userId = userIds[index]
                    // Get names and usernames
                    db.collection("userDirectory").document(userId)
                        .get().addOnSuccessListener { document ->

                            val name = if (userId == uid) {
                                "You"
                            } else {
                                document.getString("displayName")
                                    ?: document.getString("username")
                                    ?: "Unknown User"
                            }

                            val username = document.getString("username") ?: "unknown"
                            // Get their daily usage for the week
                            db.collection("users").document(userId)
                                .collection("dailyUsage")
                                .whereGreaterThanOrEqualTo(
                                    "date", weekStart.toString()
                                ).whereLessThanOrEqualTo(
                                    "date", today.toString()
                                ).get().addOnSuccessListener { usageSnapshot ->
                                    // Skip the ones with no data
                                    if (!usageSnapshot.isEmpty) {
                                        val totalMs = usageSnapshot.documents.sumOf {
                                            it.getLong("totalMs") ?: 0L
                                        }
                                        users.add(LeaderboardUser(name, username, totalMs))
                                    }
                                    loadNext(index + 1)
                                }.addOnFailureListener { e ->
                                    Log.w(TAG, "Failed to load weekly usage", e)
                                    if (isAdded) {
                                        Toast.makeText(
                                            requireContext(),
                                            "Couldn't load leaderboard usage",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                    loadNext(index + 1)
                                }
                        }.addOnFailureListener { e ->
                            Log.w(TAG, "Failed to load user profile", e)
                            loadNext(index + 1)
                        }
                }
                loadNext(0)
            }.addOnFailureListener { e ->
                Log.w(TAG, "Failed to load friends", e)
            }
    }

    companion object {
        /**
         * Use this factory method to create a new instance of
         * this fragment using the provided parameters.
         *
         * @param param1 Parameter 1.
         * @param param2 Parameter 2.
         * @return A new instance of fragment MetricsFragment.
         */
        // TODO: Rename and change types and number of parameters
        @JvmStatic
        fun newInstance(param1: String, param2: String) =
            MetricsFragment().apply {
                arguments = Bundle().apply {
                    putString(ARG_PARAM1, param1)
                    putString(ARG_PARAM2, param2)
                }
            }
    }
}