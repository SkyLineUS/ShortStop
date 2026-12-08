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
import androidx.lifecycle.ViewModelProvider
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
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
    private val leaderboardCards = mutableMapOf<String, View>()
    private var leaderboardRefresh = 0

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
    }

    override fun onResume() {
        super.onResume()
        // Re-check every time, since the user may be returning from Settings
        val hasAccess = UsageStatsHelper.hasUsageAccess(requireContext())
        view?.findViewById<View>(R.id.usageAccessCard)?.visibility =
            if (hasAccess) View.GONE else View.VISIBLE

        if (hasAccess) loadWeeklyUsage()
        view?.let(::loadLeaderboard)
    }

    override fun onDestroyView() {
        leaderboardCards.clear()
        super.onDestroyView()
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
            val observed = UsageStatsHelper.usageForDays(appContext, days)
            val usage = days.associateWith { observed[it].orEmpty() }

            // views can only be touched on the main thread, so hop back over to it
            mainHandler.post {
                // user might've left the page while this was loading
                if (!isAdded || view == null) return@post

                loadSavedUsage(usage, lastWeekStart)
            }
        }
    }

    // Fill in older days from usage saved by the background monitor.
    private fun loadSavedUsage(
        deviceUsage: Map<LocalDate, Map<String, Long>>,
        lastWeekStart: LocalDate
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

    private fun showLeaderboard(root: View, uid: String, users: List<LeaderboardEntry>) {
        val container = root.findViewById<LinearLayout>(R.id.leaderboardContainer)
        val ids = users.mapTo(mutableSetOf()) { it.profile.uid }
        for (removed in leaderboardCards.keys.toSet() - ids) {
            container.removeView(leaderboardCards.remove(removed))
        }
        users.forEachIndexed { index, user ->
            val card = leaderboardCards.getOrPut(user.profile.uid) {
                layoutInflater.inflate(R.layout.item_leaderboard, container, false)
            }
            val currentIndex = container.indexOfChild(card)
            if (currentIndex != index) {
                if (currentIndex >= 0) container.removeViewAt(currentIndex)
                container.addView(card, index)
            }

            fun setText(id: Int, value: String) {
                val label = card.findViewById<TextView>(id)
                if (label.text.toString() != value) label.text = value
            }
            setText(R.id.rankTextView, "${index + 1}")
            setText(R.id.nameTextView, if (user.profile.uid == uid) "You" else user.profile.name)
            setText(R.id.usernameTextView, "@${user.profile.username}")
            setText(R.id.timeTextView, UsageStatsHelper.formatDuration(user.totalMs))
        }
    }

    private fun loadLeaderboard(root: View) {
        val auth = FirebaseAuth.getInstance()
        val uid = auth.currentUser?.uid ?: return
        val db = FirebaseFirestore.getInstance()
        val state = ViewModelProvider(requireActivity())[SocialScreenState::class.java]
        state.selectAccount(uid)
        val today = LocalDate.now()
        val weekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY)).toString()
        val status = root.findViewById<TextView>(R.id.leaderboardStatus)

        val refresh = ++leaderboardRefresh
        fun isCurrent() =
            view === root && leaderboardRefresh == refresh && auth.currentUser?.uid == uid
        fun showStatus(message: Int?) {
            status.visibility = if (message == null) View.GONE else View.VISIBLE
            if (message != null) status.setText(message)
        }

        if (state.leaderboardWeek != weekStart) {
            state.leaderboard = null
            state.leaderboardWeek = weekStart
        }
        val cached = state.leaderboard
        val visible = cached.orEmpty()
        showLeaderboard(root, uid, visible)
        showStatus(when {
            cached == null -> R.string.leaderboard_loading
            cached.isEmpty() -> R.string.leaderboard_empty
            else -> null
        })

        db.collection("users").document(uid).collection("friends").get(Source.SERVER)
            .addOnSuccessListener { snapshot ->
                if (!isCurrent()) return@addOnSuccessListener
                val ids = (listOf(uid) + snapshot.documents.map { it.id }).distinct()
                val previous = visible.associateBy { it.profile.uid }
                val usageRequests = ids.associateWith { id ->
                    UsageSync.leaderboardRef(id)
                        .whereGreaterThanOrEqualTo("date", weekStart)
                        .whereLessThanOrEqualTo("date", today.toString())
                        .get(Source.SERVER)
                }
                val profileRequests = ids.associateWith { id ->
                    previous[id]?.profile?.let { Tasks.forResult(it) } ?: db.loadSocialProfile(id)
                }

                Tasks.whenAllComplete(usageRequests.values + profileRequests.values)
                    .addOnSuccessListener {
                        if (!isCurrent()) return@addOnSuccessListener
                        var fetchFailed = false
                        val users = ids.mapNotNull { id ->
                            val usage = usageRequests.getValue(id)
                            val profile = profileRequests.getValue(id)
                            if (!usage.isSuccessful) {
                                val error = usage.exception as? FirebaseFirestoreException
                                // Older friendships need a new acceptance before totals are shared.
                                if (error?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                                    return@mapNotNull null
                                }
                                fetchFailed = true
                                return@mapNotNull previous[id]
                            }
                            if (usage.result.isEmpty) return@mapNotNull null
                            val displayProfile = if (profile.isSuccessful) profile.result else {
                                SocialProfile(id, getString(R.string.unknown_user), "")
                            }
                            LeaderboardEntry(displayProfile, usage.result.documents.sumOf {
                                it.getLong("totalMs") ?: 0L
                            })
                        }.sortedWith(compareBy({ it.totalMs }, { it.profile.uid }))

                        state.leaderboard = users
                        if (users != visible) showLeaderboard(root, uid, users)
                        showStatus(when {
                            fetchFailed -> R.string.leaderboard_error
                            users.isEmpty() -> R.string.leaderboard_empty
                            else -> null
                        })
                    }
            }
            .addOnFailureListener { e ->
                Log.w(TAG, "Failed to load leaderboard friends", e)
                if (isCurrent()) showStatus(R.string.leaderboard_error)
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