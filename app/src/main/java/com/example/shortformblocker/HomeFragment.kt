package com.example.shortformblocker

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.fragment.app.Fragment
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import androidx.core.content.edit
import java.time.LocalDate
import java.util.concurrent.Executors

// TODO: Rename parameter arguments, choose names that match
// the fragment initialization parameters, e.g. ARG_ITEM_NUMBER
private const val ARG_PARAM1 = "param1"
private const val ARG_PARAM2 = "param2"

/**
 * A simple [Fragment] subclass.
 * Use the [HomeFragment.newInstance] factory method to
 * create an instance of this fragment.
 */
class HomeFragment : Fragment() {
    // TODO: Rename and change types of parameters
    private var param1: String? = null
    private var param2: String? = null
    private var isBindingSwitches = false

    // background thread for reading usage stats + handler to get back to the ui thread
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
        return inflater.inflate(R.layout.fragment_home, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val auth = FirebaseAuth.getInstance()
        val db = FirebaseFirestore.getInstance()

        // Bind text views and switches
        val greetingTextView = view.findViewById<TextView>(R.id.greetingTextView)
        val youtubeSwitch = view.findViewById<MaterialSwitch>(R.id.youtubeSwitch)
        val instagramSwitch = view.findViewById<MaterialSwitch>(R.id.instagramSwitch)
        val profileContainer = view.findViewById<View>(R.id.profileContainer)

        // Profile button
        profileContainer.setOnClickListener {
            parentFragmentManager.beginTransaction()
                .replace(R.id.main, ProfileFragment())
                .addToBackStack(null)
                .commit()
        }

        val uid = auth.currentUser?.uid ?: return
        val userRef = db.collection("users").document(uid)
        val prefs = requireContext().getSharedPreferences("home_cache", Context.MODE_PRIVATE)

        // Use cached values for greeting and switches
        val cachedName = prefs.getString("name_$uid","")?.trim().orEmpty()
        if (cachedName.isNotEmpty()){
            greetingTextView.text = "Hello, $cachedName!"
        }
        val cachedYoutube = prefs.getBoolean("yt_$uid", false)
        val cachedInstagram = prefs.getBoolean("ig_$uid", false)
        val cachedStreak = prefs.getLong("streak_$uid", 0L)
        showStreak(view, cachedStreak)

        isBindingSwitches = true
        youtubeSwitch.isChecked = cachedYoutube
        instagramSwitch.isChecked = cachedInstagram
        isBindingSwitches = false

        val changedLocally = mutableSetOf<String>()
        fun bindBlockSwitch(toggle: MaterialSwitch, appId: String, cacheKey: String) {
            toggle.setOnCheckedChangeListener { _, isChecked ->
                if (isBindingSwitches) return@setOnCheckedChangeListener
                changedLocally.add(appId)
                prefs.edit { putBoolean(cacheKey, isChecked) }
                userRef.collection("trackedApps").document(appId)
                    .set(mapOf("blockShortFormOnly" to isChecked), SetOptions.merge())
                updateAccessibilityPrompt(view)
            }
        }
        bindBlockSwitch(youtubeSwitch, "youtube", "yt_$uid")
        bindBlockSwitch(instagramSwitch, "instagram", "ig_$uid")

        view.findViewById<View>(R.id.enableShortFormBlockingButton).setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(
                    requireContext(), R.string.accessibility_settings_unavailable, Toast.LENGTH_SHORT
                ).show()
            }
        }
        updateAccessibilityPrompt(view)

        // Update name from db, update screen, save to SharedPreferences
        userRef.get()
            .addOnSuccessListener { doc ->
                if (!isAdded) return@addOnSuccessListener
                val firstName = doc.getString("firstName")?.trim().orEmpty()
                if (firstName.isNotEmpty()) {
                    greetingTextView.text = "Hello, $firstName!"
                    prefs.edit { putString("name_$uid", firstName) }
                } else {
                    greetingTextView.text = "Hello, User!"
                }
            }
            .addOnFailureListener { e ->
                if (!isAdded) return@addOnFailureListener
                Toast.makeText(
                    requireContext(),
                    e.localizedMessage ?: "Failed to load user data",
                    Toast.LENGTH_SHORT
                ).show()
            }
        // Update toggles from db, update screen, save to SharedPreferences
        userRef.collection("trackedApps").get()
            .addOnSuccessListener { snapshot ->
                if (this.view !== view || auth.currentUser?.uid != uid) return@addOnSuccessListener

                fun applySavedSwitch(toggle: MaterialSwitch, appId: String, cacheKey: String) {
                    if (appId in changedLocally) return
                    val enabled = snapshot.documents.firstOrNull { it.id == appId }
                        ?.getBoolean("blockShortFormOnly") ?: false
                    prefs.edit { putBoolean(cacheKey, enabled) }
                    toggle.isChecked = enabled
                }

                isBindingSwitches = true
                applySavedSwitch(youtubeSwitch, "youtube", "yt_$uid")
                applySavedSwitch(instagramSwitch, "instagram", "ig_$uid")
                isBindingSwitches = false
                updateAccessibilityPrompt(view)
            }
            .addOnFailureListener { e ->
                if (!isAdded) return@addOnFailureListener
                Toast.makeText(
                    requireContext(),
                    e.localizedMessage ?: "Failed to load app settings",
                    Toast.LENGTH_SHORT
                ).show()
            }
    }

    private fun updateAccessibilityPrompt(root: View) {
        val blockingRequested = root.findViewById<MaterialSwitch>(R.id.youtubeSwitch).isChecked ||
            root.findViewById<MaterialSwitch>(R.id.instagramSwitch).isChecked
        val needsAccess = blockingRequested && !ShortFormBlockerService.isEnabled(requireContext())
        root.findViewById<View>(R.id.enableShortFormBlockingButton).visibility =
            if (needsAccess) View.VISIBLE else View.GONE
    }

    override fun onResume() {
        super.onResume()
        view?.let(::updateAccessibilityPrompt)
        // recheck the streak every time the page shows up (e.g. coming back from youtube)
        refreshStreak()
    }

    override fun onDestroy() {
        super.onDestroy()
        executor.shutdown()
    }

    // reads the phone's usage in the background, then works out the streak with StreakHelper
    private fun refreshStreak() {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        val appContext = requireContext().applicationContext
        val today = LocalDate.now()

        executor.execute {
            // the phone only keeps ~7-10 days, anything older comes from firestore
            val deviceUsage = if (UsageStatsHelper.hasUsageAccess(appContext)) {
                UsageStatsHelper.usageForDays(appContext, (0L until 10L).map { today.minusDays(it) })
            } else emptyMap()

            mainHandler.post {
                if (!isAdded || view == null) return@post
                StreakHelper.update(appContext, uid, deviceUsage, today) { streak ->
                    val root = view ?: return@update
                    showStreak(root, streak.current)
                    appContext.getSharedPreferences("home_cache", Context.MODE_PRIVATE)
                        .edit { putLong("streak_$uid", streak.current) }
                }
            }
        }
    }

    // "1 Day" vs "5 Days"
    private fun showStreak(root: View, streak: Long) {
        root.findViewById<TextView>(R.id.streakCountTextView).text = streak.toString()
        root.findViewById<TextView>(R.id.streakDaysTextView).text = if (streak == 1L) "Day" else "Days"
    }

    companion object {
        /**
         * Use this factory method to create a new instance of
         * this fragment using the provided parameters.
         *
         * @param param1 Parameter 1.
         * @param param2 Parameter 2.
         * @return A new instance of fragment HomeFragment.
         */
        // TODO: Rename and change types and number of parameters
        @JvmStatic
        fun newInstance(param1: String, param2: String) =
            HomeFragment().apply {
                arguments = Bundle().apply {
                    putString(ARG_PARAM1, param1)
                    putString(ARG_PARAM2, param2)
                }
            }
    }
}