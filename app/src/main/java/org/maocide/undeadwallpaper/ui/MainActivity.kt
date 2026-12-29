// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.ui

import org.maocide.undeadwallpaper.BuildConfig
import org.maocide.undeadwallpaper.databinding.ActivityMainBinding

import org.maocide.undeadwallpaper.R

import org.maocide.undeadwallpaper.data.PreferencesManager
import org.maocide.undeadwallpaper.event.WallpaperEvent
import org.maocide.undeadwallpaper.event.WallpaperEventBus
import org.maocide.undeadwallpaper.service.UndeadWallpaperService

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.net.Uri
import android.view.KeyEvent
import android.view.MotionEvent
import org.maocide.undeadwallpaper.utils.FileLogger
import org.maocide.undeadwallpaper.utils.InputGateDispatcher
import org.maocide.undeadwallpaper.utils.blockKeyboardFocus
import org.maocide.undeadwallpaper.utils.SafeKeyDebouncer
import org.maocide.undeadwallpaper.utils.setSafeOnClickListener
import java.io.File
import android.view.Display
import android.view.Menu
import android.view.MenuItem
import android.widget.Toast
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.navigation.findNavController
import androidx.navigation.ui.AppBarConfiguration
import androidx.navigation.ui.navigateUp
import androidx.navigation.ui.setupActionBarWithNavController
import com.google.android.material.snackbar.Snackbar
import androidx.core.net.toUri
import androidx.core.view.doOnLayout
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var appBarConfiguration: AppBarConfiguration
    private lateinit var binding: ActivityMainBinding
    private lateinit var preferencesManager: PreferencesManager

    private val sharedViewModel: SettingsViewModel by viewModels()
    private val keyDebouncer = SafeKeyDebouncer(debounceMs = 300L)
    private val inputGate = InputGateDispatcher(BuildConfig.DEBUG) { window.decorView.display?.displayId }

    private lateinit var tombstoneController: TombstoneController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        window.setHideOverlayWindows(true)
        window.blockKeyboardFocus(BuildConfig.DEBUG)

        setSupportActionBar(binding.toolbar)

        val navController = findNavController(R.id.nav_host_fragment_content_main)
        appBarConfiguration = AppBarConfiguration(navController.graph)
        setupActionBarWithNavController(navController, appBarConfiguration)

        preferencesManager = PreferencesManager(this)

        tombstoneController = TombstoneController(
            fab = binding.fabSetWallpaper,
            preferencesManager = preferencesManager
        ).apply {
            setup()
        }

        binding.fabSetWallpaper.setSafeOnClickListener(debounceMs = 300L) { view ->
            lifecycleScope.launch {
                val videoUri = getValidWallpaperUri()

                if (videoUri != null) {
                    preferencesManager.saveActiveVideoUri(videoUri.toString())
                    preferencesManager.saveAnchorVideoUri(videoUri.toString())
                    WallpaperEventBus.emit(WallpaperEvent.VideoUriChanged)

                    if (tombstoneController.isBroken) {
                        Snackbar.make(
                            view,
                            getString(R.string.resurrecting_wallpaper_message),
                            Snackbar.LENGTH_SHORT
                        ).setAnchorView(R.id.fab_set_wallpaper).show()

                        tombstoneController.resurrect {
                            launchWallpaperPicker()
                        }
                    } else {
                        Snackbar.make(
                            view,
                            getString(R.string.activating_wallpaper_message),
                            Snackbar.LENGTH_SHORT
                        ).setAnchorView(R.id.fab_set_wallpaper).show()

                        launchWallpaperPicker()
                    }
                } else {
                    Toast.makeText(
                        this@MainActivity,
                        getString(R.string.select_video_first_message),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        checkDisplayConfinement()
    }

    // A task moved to another display without recreation (e.g. `am display move-stack` onto a
    // scrcpy --new-display) skips onResume, but always loses top-resumed state and window focus.
    override fun onTopResumedActivityChanged(isTopResumedActivity: Boolean) {
        super.onTopResumedActivityChanged(isTopResumedActivity)
        checkDisplayConfinement()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        checkDisplayConfinement()
    }

    /**
     * The window's display follows a task move; the context display is the launch display.
     * Unknown display = [Display.INVALID_DISPLAY], which every caller treats as confined.
     */
    private fun currentDisplayId(): Int =
        window.decorView.display?.displayId
            ?: display?.displayId
            ?: Display.INVALID_DISPLAY

    private fun checkDisplayConfinement() {
        if (isFinishing) return
        val currentDisplayId = currentDisplayId()

        if (currentDisplayId != Display.DEFAULT_DISPLAY) {
            if (BuildConfig.DEBUG) {
                FileLogger.d("MainActivity", "DisplayConfinement: activity displayId=$currentDisplayId blocked")
            }
            binding.fabSetWallpaper.isEnabled = false
            Toast.makeText(
                this,
                getString(R.string.error_device_not_supported),
                Toast.LENGTH_LONG
            ).show()
            finish()
        } else {
            binding.fabSetWallpaper.isEnabled = true
        }
    }

    /**
     * Handles manual video interaction from playlist curation,
     * checking against the Unlucky 13 threshold to trigger the break animation.
     */
    fun onManualVideoInteraction() {
        tombstoneController.onManualTap()
    }

    private fun launchWallpaperPicker() {
        if (currentDisplayId() != Display.DEFAULT_DISPLAY) {
            Toast.makeText(
                this@MainActivity,
                getString(R.string.error_device_not_supported),
                Toast.LENGTH_LONG
            ).show()
            return
        }

        val intent = Intent(
            WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER
        )
        intent.putExtra(
            WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
            ComponentName(this@MainActivity, UndeadWallpaperService::class.java)
        )
        try {
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(
                this@MainActivity,
                getString(R.string.error_device_not_supported),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private suspend fun getValidWallpaperUri(): Uri? = withContext(Dispatchers.IO) {
        val uri = sharedViewModel.selectedVideoUri
            ?: preferencesManager.getAnchorVideoUri()?.toUri()
        val path = uri?.path ?: return@withContext null
        val file = File(path)
        if (file.exists() && file.isFile) uri else null
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        // Inflate the menu; this adds items to the action bar if it is present.
        menuInflater.inflate(R.menu.menu_main, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        val navController = findNavController(R.id.nav_host_fragment_content_main)
        return when (item.itemId) {
            R.id.action_faq -> {
                try {
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        data =
                            "https://maocide.github.io/UndeadWallpaper/faq.html".toUri()
                    }
                    startActivity(intent)
                } catch (e: Exception) {
                    FileLogger.e("MainActivity", "Failed to open FAQ browser link", e)

                    Toast.makeText(this, getString(R.string.error_no_browser), Toast.LENGTH_SHORT).show()
                }
                true
            }

            R.id.action_battery_optimization -> {
                try {
                    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.fromParts("package", packageName, null)
                    }
                    startActivity(intent)
                } catch (e: Exception) {
                    FileLogger.e("MainActivity", "Failed to open app info settings", e)
                    Toast.makeText(this, "Unable to open settings", Toast.LENGTH_SHORT).show()
                }
                true
            }

            R.id.action_settings -> {
                if (navController.currentDestination?.id != R.id.SecondFragment) {
                    navController.navigate(R.id.action_FirstFragment_to_SecondFragment)
                }
                true
            }

            else -> super.onOptionsItemSelected(item)
        }
    }

    // Touch-only input gate (InputGate): built-in touchscreen only, obscured / injected / mouse dropped
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean =
        inputGate.dispatchTouch(ev) { super.dispatchTouchEvent(it) }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean =
        inputGate.dispatchNonTouchMotion(ev) { super.dispatchGenericMotionEvent(it) }

    override fun dispatchTrackballEvent(ev: MotionEvent): Boolean =
        inputGate.dispatchNonTouchMotion(ev) { super.dispatchTrackballEvent(it) }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        inputGate.dispatchKey(event, currentFocus) {
            // Drop throttled action keys (Back) or machine-gun repeats
            keyDebouncer.shouldDropKeyEvent(it) || super.dispatchKeyEvent(it)
        }

    override fun onPause() {
        super.onPause()
        keyDebouncer.reset()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
    }

    override fun onSupportNavigateUp(): Boolean {
        val navController = findNavController(R.id.nav_host_fragment_content_main)
        return navController.navigateUp(appBarConfiguration)
                || super.onSupportNavigateUp()
    }
}