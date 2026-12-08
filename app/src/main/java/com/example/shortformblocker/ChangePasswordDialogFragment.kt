package com.example.shortformblocker

import android.app.Dialog
import android.os.Bundle
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth

class ChangePasswordDialogFragment : DialogFragment() {

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {

        val current = EditText(requireContext()).apply { hint = "Current Password" }
        val new = EditText(requireContext()).apply { hint = "New Password" }
        val confirm = EditText(requireContext()).apply { hint = "Confirm New Password" }

        val layout = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
        }

        listOf(current, new, confirm).forEach {
            it.setSingleLine(true)
            it.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            layout.addView(it)
        }

        val dialog = AlertDialog.Builder(requireContext())
            .setTitle("Change Password")
            .setView(layout)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save", null)
            .create()

        dialog.setOnShowListener {
            val saveButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)

            saveButton.setOnClickListener {
                val oldPassword = current.text.toString()
                val newPassword = new.text.toString()
                val confirmation = confirm.text.toString()

                val error = when {
                    oldPassword.isEmpty() || newPassword.isEmpty() || confirmation.isEmpty() ->
                        "All fields are required"

                    newPassword != confirmation -> "Passwords do not match"
                    newPassword.length < 6 -> "Password must be at least 6 characters"
                    newPassword == oldPassword -> "New password must be different"
                    else -> null
                }

                if (error != null) {
                    Toast.makeText(requireContext(), error, Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }

                val user = FirebaseAuth.getInstance().currentUser
                val email = user?.email

                if (user == null || email == null) {
                    Toast.makeText(
                        requireContext(),
                        "Please log in again",
                        Toast.LENGTH_SHORT
                    ).show()
                    return@setOnClickListener
                }

                saveButton.isEnabled = false

                val credential = EmailAuthProvider.getCredential(email, oldPassword)

                user.reauthenticate(credential)
                    .addOnSuccessListener {
                        user.updatePassword(newPassword)
                            .addOnSuccessListener {
                                if (isAdded) {
                                    dismiss()
                                    Toast.makeText(
                                        requireContext(),
                                        "Password updated",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }.addOnFailureListener {
                                if (isAdded) {
                                    saveButton.isEnabled = true
                                    Toast.makeText(
                                        requireContext(),
                                        "Failed to update password",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                    }.addOnFailureListener {
                        if (isAdded) {
                            saveButton.isEnabled = true
                            Toast.makeText(
                                requireContext(),
                                "Incorrect current password",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
            }
        }
        return dialog
    }
}