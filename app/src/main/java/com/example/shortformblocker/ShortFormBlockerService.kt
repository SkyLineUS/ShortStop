package com.example.shortformblocker

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import com.google.firebase.auth.FirebaseAuth

class ShortFormBlockerService : AccessibilityService() {
    companion object {
        private const val BACK_SETTLE_MS = 800L

        // Viewer IDs are specific to the full-screen player, unlike tabs and feed previews.
        private val viewerIds = mapOf(
            "com.google.android.youtube" to listOf(
                "reel_watch_fragment_root",
                "reel_recycler",
                "reel_player_page"
            ),
            "com.instagram.android" to listOf("clips_viewer_view_pager")
        )

        fun isEnabled(context: Context): Boolean {
            val component = ComponentName(context, ShortFormBlockerService::class.java)
            val manager = context.getSystemService(AccessibilityManager::class.java) ?: return false
            return manager.getEnabledAccessibilityServiceList(
                AccessibilityServiceInfo.FEEDBACK_ALL_MASK
            ).any {
                val service = it.resolveInfo.serviceInfo
                ComponentName(service.packageName, service.name) == component
            }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var nextBackAt = 0L
    private val recheck = Runnable { checkActiveWindow() }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val packageName = event.packageName?.toString() ?: return
        if (!isBlocking(packageName)) return

        val delay = nextBackAt - SystemClock.uptimeMillis()
        if (delay > 0) {
            // Let Back settle before inspecting the new screen.
            handler.removeCallbacks(recheck)
            handler.postDelayed(recheck, delay)
        } else {
            handler.removeCallbacks(recheck)
            checkActiveWindow(packageName)
        }
    }

    private fun isBlocking(packageName: String): Boolean {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return false
        val key = when (UsageStatsHelper.TRACKED_PACKAGES[packageName]) {
            "youtube" -> "yt_$uid"
            "instagram" -> "ig_$uid"
            else -> return false
        }
        return getSharedPreferences("home_cache", MODE_PRIVATE).getBoolean(key, false)
    }

    private fun checkActiveWindow(expectedPackage: String? = null) {
        val root = rootInActiveWindow ?: return
        val blocked = try {
            val packageName = root.packageName?.toString() ?: return
            if (expectedPackage != null && packageName != expectedPackage) return
            if (!isBlocking(packageName)) return

            viewerIds[packageName].orEmpty().any { id ->
                val matches = root.findAccessibilityNodeInfosByViewId("$packageName:id/$id")
                try {
                    matches.any { it.isVisibleToUser }
                } finally {
                    matches.forEach(::releaseNode)
                }
            }
        } finally {
            releaseNode(root)
        }

        if (blocked) {
            nextBackAt = SystemClock.uptimeMillis() + BACK_SETTLE_MS
            performGlobalAction(GLOBAL_ACTION_BACK)
        }
    }

    @Suppress("DEPRECATION")
    private fun releaseNode(node: AccessibilityNodeInfo) {
        // Nodes are pooled on Android versions before API 33.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) node.recycle()
    }

    override fun onInterrupt() {
        handler.removeCallbacks(recheck)
    }

    override fun onDestroy() {
        handler.removeCallbacks(recheck)
        super.onDestroy()
    }
}
