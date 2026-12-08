package com.example.shortformblocker

import androidx.lifecycle.ViewModel
import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.FirebaseFirestore

internal class SocialScreenState : ViewModel() {
    private var accountId: String? = null
    var friends: List<SocialProfile>? = null
    var requests: List<SocialProfile>? = null
    var leaderboard: List<LeaderboardEntry>? = null
    var leaderboardWeek: String? = null

    fun selectAccount(uid: String) {
        if (accountId == uid) return
        accountId = uid
        friends = null
        requests = null
        leaderboard = null
        leaderboardWeek = null
    }

    fun forgetFriend(uid: String) {
        friends = friends?.filterNot { it.uid == uid }
        leaderboard = leaderboard?.filterNot { it.profile.uid == uid }
    }
}

internal data class SocialProfile(val uid: String, val name: String, val username: String) {
    val initials: String
        get() = name.split(' ').filter { it.isNotBlank() }
            .take(2).joinToString("") { it.first().uppercase() }
}

internal data class LeaderboardEntry(val profile: SocialProfile, val totalMs: Long)

internal fun FirebaseFirestore.loadSocialProfile(uid: String): Task<SocialProfile> =
    collection("userDirectory").document(uid).get().continueWith { task ->
        val doc = task.result
        val username = doc.getString("username").orEmpty()
        SocialProfile(uid, doc.getString("displayName").orEmpty().ifBlank { username }, username)
    }
