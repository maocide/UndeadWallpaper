// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.ui

import org.maocide.undeadwallpaper.BuildConfig
import org.maocide.undeadwallpaper.databinding.FragmentAboutBinding

import org.maocide.undeadwallpaper.data.PreferencesManager
import org.maocide.undeadwallpaper.utils.FileLogger
import org.maocide.undeadwallpaper.utils.preventDoubleInput
import org.maocide.undeadwallpaper.utils.setSafeOnClickListener
import org.maocide.undeadwallpaper.utils.showGated

import android.content.Intent
import android.os.Bundle
import android.text.method.LinkMovementMethod
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder


/**
 * A simple [Fragment] subclass as the second destination in the navigation, the about page.
 */
class AboutFragment : Fragment() {

    private var _binding: FragmentAboutBinding? = null
    private lateinit var preferencesManager: PreferencesManager

    // This property is only valid between onCreateView and
    // onDestroyView.
    private val binding get() = _binding!!

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentAboutBinding.inflate(inflater, container, false)
        preferencesManager = PreferencesManager(requireContext())
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState) // Moved to top

        // Use ViewBinding to access TextViews and set MovementMethod
        binding.textviewGithub.movementMethod = LinkMovementMethod.getInstance()
        binding.textviewLicense.movementMethod = LinkMovementMethod.getInstance()

        if (BuildConfig.DEBUG) {
            setupDebugOptions()
        }

        binding.cardDebugOptions.visibility =
            if (BuildConfig.DEBUG && preferencesManager.isUndead()) View.VISIBLE else View.GONE
    }

    private fun setupDebugOptions() {
        // Initialize the switch state based on preferences
        binding.switchEnableLogging.isChecked = preferencesManager.isLoggingEnabled()
        updateLogButtonsState()

        // Handle Switch Toggle
        binding.switchEnableLogging.preventDoubleInput()
        binding.switchEnableLogging.setOnCheckedChangeListener { _, isChecked ->
            preferencesManager.saveLoggingEnabled(isChecked)
            FileLogger.setLoggingEnabled(isChecked)

            if (isChecked) {
                Toast.makeText(requireContext(), "Local file logging enabled", Toast.LENGTH_SHORT).show()
                // Ensure logger is initialized if this is the first time it's enabled manually
                FileLogger.init(requireContext().applicationContext)
            } else {
                Toast.makeText(requireContext(), "Local file logging disabled", Toast.LENGTH_SHORT).show()
            }
        }

        // Handle Share Button
        binding.buttonShareLog.setSafeOnClickListener {
            val logFile = FileLogger.getLogFile()
            if (logFile != null && logFile.exists() && logFile.length() > 0) {

                MaterialAlertDialogBuilder(requireContext())
                    .setTitle("Share Debug Log")
                    .setMessage("The debug log may contain sensitive information such as file names or device details. Are you sure you want to share it?")
                    .setPositiveButton("Share") { _, _ ->
                        val uri = androidx.core.content.FileProvider.getUriForFile(
                            requireContext(),
                            "${requireContext().packageName}.fileprovider",
                            logFile
                        )

                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }

                        startActivity(Intent.createChooser(intent, "Share Debug Log"))
                    }
                    .setNegativeButton("Cancel", null)
                    .showGated(BuildConfig.DEBUG)

            } else {
                Toast.makeText(context, "Log file not found or empty", Toast.LENGTH_SHORT).show()
                updateLogButtonsState() // Refresh state
            }
        }

        // Handle Clear Button
        binding.buttonClearLog.setSafeOnClickListener {
            FileLogger.clearLog()
            Toast.makeText(context, "Log file cleared", Toast.LENGTH_SHORT).show()
            updateLogButtonsState()
        }
    }

    override fun onResume() {
        super.onResume()
        val showDebugCard = BuildConfig.DEBUG && preferencesManager.isUndead()
        binding.cardDebugOptions.visibility = if (showDebugCard) View.VISIBLE else View.GONE

        if (showDebugCard) {
            updateLogButtonsState()
            binding.switchEnableLogging.isChecked = preferencesManager.isLoggingEnabled()
        }
    }

    private fun updateLogButtonsState() {
        val logFile = FileLogger.getLogFile()
        val hasLogs = logFile != null && logFile.exists() && logFile.length() > 0

        binding.buttonShareLog.isEnabled = hasLogs
        binding.buttonClearLog.isEnabled = hasLogs
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}