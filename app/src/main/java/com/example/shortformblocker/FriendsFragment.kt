package com.example.shortformblocker

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import com.google.android.gms.tasks.Tasks
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.button.MaterialButton
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.MetadataChanges

// Friends screen: search/add friends, pending friend requests, and the friends list.

class FriendsFragment : Fragment() {

    private var requestsListener: ListenerRegistration? = null
    private var friendsListener: ListenerRegistration? = null

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.fragment_friends, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        // Initialize firebase
        val auth = FirebaseAuth.getInstance()
        val db = FirebaseFirestore.getInstance()
        val uid = auth.currentUser?.uid ?: return

        val searchUsername = view.findViewById<EditText>(R.id.et_search_username)
        val addFriendButton = view.findViewById<MaterialButton>(R.id.btn_add_friend)
        val friendRequestsTitle = view.findViewById<TextView>(R.id.friendRequestsTitle)
        val friendRequestsContainer = view.findViewById<LinearLayout>(R.id.friendRequestsContainer)
        val myFriendsTitle = view.findViewById<TextView>(R.id.myFriendsTitle)
        val friendsContainer = view.findViewById<LinearLayout>(R.id.friendsContainer)
        val state = ViewModelProvider(requireActivity())[SocialScreenState::class.java]
        state.selectAccount(uid)
        fun screenIsCurrent() = this.view === view && auth.currentUser?.uid == uid


        view.findViewById<View>(R.id.btn_back).setOnClickListener {
            parentFragmentManager.popBackStack()
        }

        // Search by username
        addFriendButton.setOnClickListener {
            val username = searchUsername.text.toString().trim().lowercase()

            if (username.isEmpty()){
                Toast.makeText(requireContext(), "Enter a username", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            // Find user in userDirectory
            db.collection("userDirectory")
                .whereEqualTo("username", username)
                .limit(1)
                .get()
                .addOnSuccessListener { result ->
                    if (!screenIsCurrent()) return@addOnSuccessListener
                    if (result.isEmpty){
                        Toast.makeText(requireContext(), "User not found", Toast.LENGTH_SHORT).show()
                    } else {
                        val foundUser = result.documents[0]
                        // Stop requests to yourself
                        if (foundUser.id == uid) {
                            Toast.makeText(requireContext(), "You cannot add yourself", Toast.LENGTH_SHORT).show()
                        } else {
                            val foundUsername = foundUser.getString("username")

                            // Send friend request to the selected user
                            val requestData = hashMapOf(
                                "fromUid" to uid,
                                "status" to "pending",
                                "createdAt" to FieldValue.serverTimestamp()
                            )

                            db.collection("users")
                                .document(foundUser.id)
                                .collection("friendRequests")
                                .document(uid)
                                .set(requestData)
                                .addOnSuccessListener {
                                    if (isAdded) {
                                        Toast.makeText(
                                            requireContext(),
                                            "Friend request sent to @$foundUsername",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }.addOnFailureListener {
                                    if (isAdded) {
                                        Toast.makeText(
                                            requireContext(),
                                            "Failed to send friend request",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                        }
                    }
                }.addOnFailureListener {
                    if (isAdded){
                        Toast.makeText(requireContext(), "Failed to search users", Toast.LENGTH_SHORT).show()
                    }
                }
        }

        fun renderRequests(profiles: List<SocialProfile>) {
            friendRequestsTitle.text = getString(R.string.friend_request_count, profiles.size)
            friendRequestsContainer.removeAllViews()
            for (profile in profiles) {
                val row = layoutInflater.inflate(R.layout.item_friend_request, friendRequestsContainer, false)
                row.findViewById<TextView>(R.id.requestName).text = profile.name
                row.findViewById<TextView>(R.id.requestUsername).text = "@${profile.username}"
                row.findViewById<TextView>(R.id.requestAvatar).text = profile.initials
                row.findViewById<View>(R.id.btn_accept).setOnClickListener {
                    acceptFriendRequest(db, uid, profile.uid)
                }
                row.findViewById<View>(R.id.btn_decline).setOnClickListener {
                    declineFriendRequest(db, uid, profile.uid)
                }
                friendRequestsContainer.addView(row)
            }
        }

        fun renderFriends(profiles: List<SocialProfile>) {
            myFriendsTitle.text = getString(R.string.friend_count, profiles.size)
            friendsContainer.removeAllViews()
            for (profile in profiles) {
                val row = layoutInflater.inflate(R.layout.item_friend, friendsContainer, false)
                row.findViewById<TextView>(R.id.friendName).text = profile.name
                row.findViewById<TextView>(R.id.friendUsername).text = "@${profile.username}"
                row.findViewById<TextView>(R.id.friendAvatar).text = profile.initials
                row.findViewById<View>(R.id.removeFriendButton).setOnClickListener {
                    confirmRemoval(db, uid, profile) {
                        if (screenIsCurrent()) {
                            val previous = state.friends
                            state.forgetFriend(profile.uid)
                            if (previous != state.friends) renderFriends(state.friends.orEmpty())
                        } else if (auth.currentUser?.uid == uid) {
                            state.forgetFriend(profile.uid)
                        }
                    }
                }
                friendsContainer.addView(row)
            }
        }

        val user = db.collection("users").document(uid)
        requestsListener = observeProfiles(
            db, user.collection("friendRequests"), ::screenIsCurrent,
            { state.requests }, { state.requests = it }, friendRequestsTitle, ::renderRequests
        )
        friendsListener = observeProfiles(
            db, user.collection("friends"), ::screenIsCurrent,
            { state.friends },
            { rows ->
                state.friends = rows
                val ids = rows.map { it.uid }.toSet()
                state.leaderboard = state.leaderboard?.filter { it.profile.uid == uid || it.profile.uid in ids }
            },
            myFriendsTitle, ::renderFriends
        )
    }

    private fun observeProfiles(
        db: FirebaseFirestore,
        collection: CollectionReference,
        isCurrent: () -> Boolean,
        cached: () -> List<SocialProfile>?,
        save: (List<SocialProfile>) -> Unit,
        title: TextView,
        render: (List<SocialProfile>) -> Unit
    ): ListenerRegistration {
        var revision = 0
        val titleText = title.text
        val initial = cached()
        if (initial == null) title.setText(R.string.loading_friends)
        else render(initial)

        return collection.addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
            if (!isCurrent()) return@addSnapshotListener
            val version = ++revision
            if (error != null || snapshot == null) {
                if (cached() == null) title.text = titleText
                Toast.makeText(requireContext(), R.string.friends_load_failed, Toast.LENGTH_SHORT).show()
                return@addSnapshotListener
            }
            // A cache snapshot may be partial. Keep the last complete list until the server replies.
            if (snapshot.metadata.isFromCache && !snapshot.metadata.hasPendingWrites() &&
                (cached() != null || snapshot.isEmpty)
            ) return@addSnapshotListener

            val cachedById = cached().orEmpty().associateBy { it.uid }
            val profiles = snapshot.documents.map { doc -> db.loadSocialProfile(doc.id) }
            Tasks.whenAllComplete(profiles).addOnSuccessListener {
                if (!isCurrent() || version != revision) return@addOnSuccessListener
                val rows = profiles.mapIndexed { index, task ->
                    if (task.isSuccessful) task.result else {
                        val id = snapshot.documents[index].id
                        cachedById[id] ?: SocialProfile(id, getString(R.string.unknown_user), "")
                    }
                }.sortedWith(compareBy({ it.name.lowercase() }, { it.uid }))
                if (rows != cached()) {
                    save(rows)
                    render(rows)
                }
            }
        }
    }

    private fun confirmRemoval(
        db: FirebaseFirestore, uid: String, profile: SocialProfile, onRemoved: () -> Unit
    ) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.remove_friend)
            .setMessage(getString(R.string.remove_friend_confirmation, profile.name))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.remove_friend) { _, _ ->
                val users = db.collection("users")
                val mine = users.document(uid)
                val theirs = users.document(profile.uid)
                db.batch()
                    .delete(mine.collection("friends").document(profile.uid))
                    .delete(theirs.collection("friends").document(uid))
                    .delete(mine.collection("friendApprovals").document(profile.uid))
                    .delete(theirs.collection("friendApprovals").document(uid))
                    .commit()
                    .addOnSuccessListener { onRemoved() }
                    .addOnFailureListener {
                        if (isAdded) {
                            Toast.makeText(requireContext(), R.string.remove_friend_failed, Toast.LENGTH_SHORT).show()
                        }
                    }
            }
            .show()
    }

    // Accept a friend request and create friendship for both users
    private fun acceptFriendRequest(
        db: FirebaseFirestore,
        uid: String,
        senderUid: String
    ) {
        val myFriend = db.collection("users")
            .document(uid)
            .collection("friends")
            .document(senderUid)

        val theirFriend = db.collection("users")
            .document(senderUid)
            .collection("friends")
            .document(uid)

        val request = db.collection("users")
            .document(uid)
            .collection("friendRequests")
            .document(senderUid)

        val approval = db.collection("users").document(uid)
            .collection("friendApprovals").document(senderUid)
        val batch = db.batch()
        val acceptedAt = mapOf("addedAt" to FieldValue.serverTimestamp())
        batch.set(myFriend, acceptedAt)
        batch.set(theirFriend, acceptedAt)
        batch.set(approval, acceptedAt)
        batch.delete(request)
        // Acceptance also clears a crossing request sent by the recipient.
        batch.delete(db.collection("users").document(senderUid)
            .collection("friendRequests").document(uid))

        batch.commit().addOnSuccessListener {
                if (isAdded) {
                    Toast.makeText(requireContext(), "Friend added", Toast.LENGTH_SHORT).show()
                }
            }.addOnFailureListener {
                if (isAdded) {
                    Toast.makeText(requireContext(), "Failed to accept request", Toast.LENGTH_SHORT).show()
                }
            }
    }

    // Decline a friend request
    private fun declineFriendRequest(
        db: FirebaseFirestore,
        uid: String,
        senderUid: String
    ) {
        db.collection("users")
            .document(uid)
            .collection("friendRequests")
            .document(senderUid)
            .delete()
            .addOnSuccessListener {
                if (isAdded) {
                    Toast.makeText(requireContext(), "Friend request declined", Toast.LENGTH_SHORT).show()
                }
            }.addOnFailureListener {
                if (isAdded) {
                    Toast.makeText(requireContext(), "Failed to decline request", Toast.LENGTH_SHORT).show()
                }
            }
    }

    // Remove Firestore listeners when leaving the screen
    override fun onDestroyView() {
        requestsListener?.remove()
        friendsListener?.remove()

        requestsListener = null
        friendsListener = null

        super.onDestroyView()
    }
}