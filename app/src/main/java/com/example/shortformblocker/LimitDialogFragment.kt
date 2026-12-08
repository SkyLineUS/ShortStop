package com.example.shortformblocker

import android.app.Dialog
import android.os.Bundle
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment

class LimitDialogFragment : DialogFragment() {

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val appName = requireArguments().getString("appName") ?: "youtube"
        val title = appName.replaceFirstChar { it.uppercase() }

        val options = arrayOf("15 min", "30 min", "45 min", "60 min", "75 min", "90 min", "120 min")
        val values = intArrayOf(15, 30, 45, 60, 75, 90, 120)

        return AlertDialog.Builder(requireContext())
            .setTitle("$title Daily Limit")
            .setItems(options) { dialog, selectedIndex ->

                // Send the limit back to SettingsFragment
                parentFragmentManager.setFragmentResult(
                    "dailyLimitResult_$appName",
                    Bundle().apply {
                        putLong(
                            "newLimit",
                            values[selectedIndex].toLong()
                        )
                    }
                )
            }.setNegativeButton("Cancel", null)
            .create()
    }

    companion object {
        fun newInstance(appName: String): LimitDialogFragment {
            return LimitDialogFragment().apply {
                arguments = Bundle().apply {
                    putString("appName", appName)
                }
            }
        }
    }
}