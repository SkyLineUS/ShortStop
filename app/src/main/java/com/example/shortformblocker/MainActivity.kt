package com.example.shortformblocker

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.bottomnavigation.BottomNavigationView

class MainActivity : AppCompatActivity() {

    // asks for notification permission. tracking still runs if they say no,
    // they just won't get limit alerts
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)

        val bottomNavigationView = findViewById<BottomNavigationView>(R.id.bottomNavigationView)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, 0)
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
            if (item.itemId == R.id.nav_home) {
                supportFragmentManager.beginTransaction()
                    .replace(R.id.main, HomeFragment())
                    .commit()
            } else if (item.itemId == R.id.nav_settings) {
                supportFragmentManager.beginTransaction()
                    .replace(R.id.main, SettingsFragment())
                    .commit()
            } else if (item.itemId == R.id.nav_insights) {
                supportFragmentManager.beginTransaction()
                    .replace(R.id.main, MetricsFragment())
                    .commit()
            }

            true
        }
    }

    override fun onResume() {
        super.onResume()
        // start background tracking whenever the app is opened
        UsageMonitorService.start(this)
    }
}
