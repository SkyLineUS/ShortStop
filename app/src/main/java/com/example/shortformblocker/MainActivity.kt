package com.example.shortformblocker

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.view.View
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import com.google.android.material.bottomnavigation.BottomNavigationView

class MainActivity : AppCompatActivity() {
    private var showingInsights = false
    private var previousTab = R.id.nav_home

    // asks for notification permission. tracking still runs if they say no,
    // they just won't get limit alerts
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)

        val bottomNavigationView = findViewById<BottomNavigationView>(R.id.bottomNavigationView)

        val main = findViewById<View>(R.id.main)
        val insights = findViewById<View>(R.id.insightsContainer)
        showingInsights = savedInstanceState?.getBoolean("showingInsights") == true
        previousTab = savedInstanceState?.getInt("previousTab", R.id.nav_home) ?: R.id.nav_home
        val insightsBack = onBackPressedDispatcher.addCallback(this, showingInsights) {
            bottomNavigationView.selectedItemId = previousTab
        }
        main.isVisible = !showingInsights
        insights.isVisible = showingInsights

        ViewCompat.setOnApplyWindowInsetsListener(main.parent as View) { _, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            main.setPadding(systemBars.left, systemBars.top, systemBars.right, 0)
            insights.setPadding(systemBars.left, systemBars.top, systemBars.right, 0)
            insets
        }

        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.main, HomeFragment())
                .commit()

            // ask for notif perms when the app opens (stop showing after 2 no's)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                !NotificationHelper.canNotify(this)
            ) {
                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        bottomNavigationView.setOnItemSelectedListener { item ->
            val fragments = supportFragmentManager
            val transaction = fragments.beginTransaction().setReorderingAllowed(true)
            val metrics = fragments.findFragmentById(R.id.insightsContainer)
            val primary = fragments.findFragmentById(R.id.main)
            val wasShowingInsights = showingInsights
            showingInsights = item.itemId == R.id.nav_insights

            if (showingInsights) {
                if (!wasShowingInsights) previousTab = bottomNavigationView.selectedItemId
                if (metrics == null) {
                    transaction.add(R.id.insightsContainer, MetricsFragment())
                } else {
                    transaction.setMaxLifecycle(metrics, Lifecycle.State.RESUMED)
                }
                if (primary != null) transaction.setMaxLifecycle(primary, Lifecycle.State.STARTED)
            } else if (wasShowingInsights && item.itemId == previousTab && primary != null) {
                transaction.setMaxLifecycle(primary, Lifecycle.State.RESUMED)
                if (metrics != null) transaction.setMaxLifecycle(metrics, Lifecycle.State.STARTED)
            } else {
                val destination = when (item.itemId) {
                    R.id.nav_home -> HomeFragment()
                    R.id.nav_settings -> SettingsFragment()
                    else -> return@setOnItemSelectedListener false
                }
                transaction.replace(R.id.main, destination)
                if (metrics != null) transaction.setMaxLifecycle(metrics, Lifecycle.State.STARTED)
            }

            // Finish switching containers in the same frame as the tab selection.
            insightsBack.isEnabled = showingInsights
            main.isVisible = !showingInsights
            insights.isVisible = showingInsights
            transaction.commitNow()
            true
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("showingInsights", showingInsights)
        outState.putInt("previousTab", previousTab)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        // start background tracking whenever the app is opened
        UsageMonitorService.start(this)
    }
}
