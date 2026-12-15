package org.maocide.undeadwallpaper.ui

import android.os.SystemClock
import android.text.Editable
import android.text.InputFilter
import android.text.TextWatcher
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import org.maocide.undeadwallpaper.data.PreferencesManager
import org.maocide.undeadwallpaper.databinding.SheetVideoSettingsBinding
import org.maocide.undeadwallpaper.model.BackdropMode
import org.maocide.undeadwallpaper.model.VideoSettings
import org.maocide.undeadwallpaper.utils.ColorMathHelper
import org.maocide.undeadwallpaper.utils.preventDoubleInput
import org.maocide.undeadwallpaper.utils.setSafeOnClickListener

/**
 * Controller encapsulating the Theme tab inside [VideoSettingsSheet]:
 * - Backdrop Canvas mode chips, 2D [ColorSpectrumView], two-way Hex binding, in-session
 *   `lastPickedBackdropColor` memory, and reset button
 * - Material You Accent mode chips (`null == Auto Palette`), 2D [ColorSpectrumView], two-way Hex binding,
 *   in-session `lastPickedAccentColor` memory, and reset button
 * - Tilted `[ NEW! ]` stamp lifecycle (`badge_new_theme_tab`) synchronized with `SettingsFragment`
 */
class ThemeSettingsController(
    private val binding: SheetVideoSettingsBinding,
    private val preferencesManager: PreferencesManager,
    private val fileName: String,
    private val applyModifiedState: (TextView, ImageView, Boolean) -> Unit,
    private val onPreviewChanged: () -> Unit,
    private val onPersistSettings: (
        emitVideoSettingsChanged: Boolean,
        emitThemeColorsChanged: Boolean,
        updater: (VideoSettings) -> VideoSettings
    ) -> Unit
) {
    private var isUpdatingUi = false
    private var isUpdatingBackdropHex = false
    private var isUpdatingAccentHex = false
    private var videoExtractedPrimaryColor: Int? = null
    private var lastPickedBackdropColor: Int? = null
    private var lastPickedAccentColor: Int? = null
    private var lastBackdropHexPersistMs: Long = 0L
    private var lastAccentHexPersistMs: Long = 0L
    private var backdropHexWatcher: TextWatcher? = null
    private var accentHexWatcher: TextWatcher? = null

    private val hexInputFilters = arrayOf(
        InputFilter.LengthFilter(7),
        InputFilter { source, start, end, _, _, _ ->
            for (i in start until end) {
                val c = source[i]
                val isAllowed = c == '#' || c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'
                if (!isAllowed) return@InputFilter ""
            }
            null
        }
    )

    companion object {
        private const val HEX_PERSIST_DEBOUNCE_MS = 300L
    }

    fun setup(initialSettings: VideoSettings) {
        videoExtractedPrimaryColor = initialSettings.primaryColor
        lastPickedBackdropColor = if (initialSettings.backdropMode == BackdropMode.SOLID_COLOR) {
            initialSettings.backdropColor
        } else {
            null
        }
        lastPickedAccentColor = initialSettings.customAccentColor

        val seenThemeEpoch = preferencesManager.getAccordionSeenEpoch(PreferencesManager.KEY_SEEN_EPOCH_VIDEO_THEME)
        if (AccordionController.shouldShowNewBadge(seenThemeEpoch, PreferencesManager.FEATURE_EPOCH_VIDEO_THEME)) {
            binding.badgeNewThemeTab.visibility = View.VISIBLE
            binding.badgeNewThemeTab.alpha = 1f
            binding.badgeNewThemeTab.scaleX = 1f
            binding.badgeNewThemeTab.scaleY = 1f
            binding.badgeNewThemeTab.rotation = AccordionController.computeRandomStampRotation()
        } else {
            binding.badgeNewThemeTab.visibility = View.GONE
        }

        setupBackdropControls()
        setupAccentControls()
    }

    fun syncWith(settings: VideoSettings) {
        val defaults = VideoSettings(fileName)
        isUpdatingUi = true
        try {
            // Backdrop Canvas
            val isSolidBackdrop = settings.backdropMode == BackdropMode.SOLID_COLOR
            val displayBackdropColor = if (isSolidBackdrop) {
                lastPickedBackdropColor = settings.backdropColor
                settings.backdropColor
            } else {
                lastPickedBackdropColor ?: settings.backdropColor
            }
            binding.backdropModeGroup.check(
                if (isSolidBackdrop) binding.chipBackdropSolid.id else binding.chipBackdropAmbient.id
            )
            binding.backdropColorPickerContainer.visibility = if (isSolidBackdrop) View.VISIBLE else View.GONE
            binding.backdropColorSpectrum.setColor(displayBackdropColor, notify = false)
            binding.backdropColorSwatch.setCardBackgroundColor(displayBackdropColor)
            setBackdropHexTextSafe(ColorMathHelper.formatHex(displayBackdropColor))
            applyModifiedState(binding.backdropLabel, binding.backdropIcon, isSolidBackdrop)

            // Material You Accent (null == Auto Palette)
            val customAccent = settings.customAccentColor
            val isCustomAccent = customAccent != null
            val displayAccentColor = customAccent
                ?: lastPickedAccentColor
                ?: settings.primaryColor
                ?: videoExtractedPrimaryColor
                ?: ColorMathHelper.DEFAULT_CUSTOM_ACCENT_COLOR
            if (customAccent != null) {
                lastPickedAccentColor = customAccent
            }
            binding.accentModeGroup.check(
                if (isCustomAccent) binding.chipAccentCustom.id else binding.chipAccentAuto.id
            )
            binding.accentColorPickerContainer.visibility = if (isCustomAccent) View.VISIBLE else View.GONE
            binding.accentColorSpectrum.setColor(displayAccentColor, notify = false)
            binding.accentColorSwatch.setCardBackgroundColor(displayAccentColor)
            setAccentHexTextSafe(ColorMathHelper.formatHex(displayAccentColor))
            applyModifiedState(binding.accentLabel, binding.accentIcon, isCustomAccent)
        } finally {
            isUpdatingUi = false
        }
    }

    fun getSelectedBackdropMode(): BackdropMode {
        return if (binding.backdropModeGroup.checkedChipId == binding.chipBackdropSolid.id) {
            BackdropMode.SOLID_COLOR
        } else {
            BackdropMode.AMBIENT_BLUR
        }
    }

    fun getSelectedBackdropColor(): Int = binding.backdropColorSpectrum.getColor()

    fun resetSessionColorMemory() {
        lastPickedBackdropColor = null
        lastPickedAccentColor = null
    }

    fun getExtractedPrimaryColor(): Int? = videoExtractedPrimaryColor

    fun dismissNewBadge(animate: Boolean) {
        val seenEpoch = preferencesManager.getAccordionSeenEpoch(PreferencesManager.KEY_SEEN_EPOCH_VIDEO_THEME)
        if (seenEpoch < PreferencesManager.FEATURE_EPOCH_VIDEO_THEME) {
            preferencesManager.setAccordionSeenEpoch(
                PreferencesManager.KEY_SEEN_EPOCH_VIDEO_THEME,
                PreferencesManager.FEATURE_EPOCH_VIDEO_THEME
            )
        }
        val badge = binding.badgeNewThemeTab
        if (badge.visibility == View.VISIBLE) {
            if (animate) {
                badge.animate()
                    .alpha(0f)
                    .scaleX(0.7f)
                    .scaleY(0.7f)
                    .setDuration(AccordionController.ANIMATION_DURATION_MS)
                    .withEndAction { badge.visibility = View.GONE }
                    .start()
            } else {
                badge.visibility = View.GONE
            }
        }
    }

    fun cleanup() {
        backdropHexWatcher?.let { binding.backdropHexEditText.removeTextChangedListener(it) }
        accentHexWatcher?.let { binding.accentHexEditText.removeTextChangedListener(it) }
        backdropHexWatcher = null
        accentHexWatcher = null
        binding.backdropColorSpectrum.onColorChanged = null
        binding.backdropColorSpectrum.onColorCommitted = null
        binding.accentColorSpectrum.onColorChanged = null
        binding.accentColorSpectrum.onColorCommitted = null
    }

    private fun setupBackdropControls() {
        val defaults = VideoSettings(fileName)
        binding.chipBackdropAmbient.preventDoubleInput()
        binding.chipBackdropSolid.preventDoubleInput()

        binding.backdropIcon.setSafeOnClickListener(debounceMs = 300L) {
            if (binding.backdropModeGroup.checkedChipId != binding.chipBackdropAmbient.id) {
                isUpdatingUi = true
                try {
                    binding.backdropModeGroup.check(binding.chipBackdropAmbient.id)
                    binding.backdropColorPickerContainer.visibility = View.GONE
                    applyModifiedState(binding.backdropLabel, binding.backdropIcon, false)
                } finally {
                    isUpdatingUi = false
                }
                onPersistSettings(true, false) {
                    it.copy(
                        backdropMode = defaults.backdropMode,
                        backdropColor = defaults.backdropColor
                    )
                }
                onPreviewChanged()
            }
        }

        binding.backdropModeGroup.setOnCheckedStateChangeListener { _, checkedIds ->
            if (checkedIds.isEmpty() || isUpdatingUi) return@setOnCheckedStateChangeListener
            val isSolid = checkedIds[0] == binding.chipBackdropSolid.id
            binding.backdropColorPickerContainer.visibility = if (isSolid) View.VISIBLE else View.GONE
            applyModifiedState(binding.backdropLabel, binding.backdropIcon, isSolid)
            if (isSolid) {
                val seededColor = lastPickedBackdropColor ?: defaults.backdropColor
                lastPickedBackdropColor = seededColor
                binding.backdropColorSpectrum.setColor(seededColor, notify = false)
                binding.backdropColorSwatch.setCardBackgroundColor(seededColor)
                setBackdropHexTextSafe(ColorMathHelper.formatHex(seededColor))
                onPersistSettings(true, false) {
                    it.copy(
                        backdropMode = BackdropMode.SOLID_COLOR,
                        backdropColor = seededColor
                    )
                }
            } else {
                onPersistSettings(true, false) {
                    it.copy(
                        backdropMode = BackdropMode.AMBIENT_BLUR,
                        backdropColor = defaults.backdropColor
                    )
                }
            }
            onPreviewChanged()
        }

        binding.backdropColorSpectrum.onColorChanged = { color, fromUser ->
            if (fromUser && !isUpdatingUi) {
                lastPickedBackdropColor = color
                binding.backdropColorSwatch.setCardBackgroundColor(color)
                setBackdropHexTextSafe(ColorMathHelper.formatHex(color))
                onPreviewChanged()
            }
        }

        binding.backdropColorSpectrum.onColorCommitted = { color ->
            if (!isUpdatingUi) {
                lastPickedBackdropColor = color
                applyModifiedState(binding.backdropLabel, binding.backdropIcon, true)
                onPersistSettings(true, false) {
                    it.copy(
                        backdropMode = BackdropMode.SOLID_COLOR,
                        backdropColor = color
                    )
                }
            }
        }

        binding.backdropHexEditText.preventDoubleInput()
        binding.backdropHexEditText.filters = hexInputFilters
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (isUpdatingUi || isUpdatingBackdropHex) return
                // Never allow restored, hidden, or unfocused background state to override AMBIENT_BLUR mode
                if (getSelectedBackdropMode() != BackdropMode.SOLID_COLOR) return
                if (!binding.backdropHexEditText.hasWindowFocus()) return
                val parsed = ColorMathHelper.parseHexOrNull(s?.toString()) ?: return
                if (parsed == binding.backdropColorSpectrum.getColor()) return
                val now = SystemClock.elapsedRealtime()
                if (now - lastBackdropHexPersistMs < HEX_PERSIST_DEBOUNCE_MS) return
                lastBackdropHexPersistMs = now
                lastPickedBackdropColor = parsed
                binding.backdropColorSpectrum.setColor(parsed, notify = false)
                binding.backdropColorSwatch.setCardBackgroundColor(parsed)
                applyModifiedState(binding.backdropLabel, binding.backdropIcon, true)
                onPreviewChanged()
                onPersistSettings(true, false) {
                    it.copy(
                        backdropMode = BackdropMode.SOLID_COLOR,
                        backdropColor = parsed
                    )
                }
            }
        }
        backdropHexWatcher = watcher
        binding.backdropHexEditText.addTextChangedListener(watcher)
    }

    private fun setupAccentControls() {
        binding.accentColorSpectrum.setMode(ColorSpectrumView.SpectrumMode.HUE_BAR_1D)
        binding.chipAccentAuto.preventDoubleInput()
        binding.chipAccentCustom.preventDoubleInput()

        binding.accentIcon.setSafeOnClickListener(debounceMs = 300L) {
            if (binding.accentModeGroup.checkedChipId != binding.chipAccentAuto.id) {
                isUpdatingUi = true
                try {
                    binding.accentModeGroup.check(binding.chipAccentAuto.id)
                    binding.accentColorPickerContainer.visibility = View.GONE
                    applyModifiedState(binding.accentLabel, binding.accentIcon, false)
                } finally {
                    isUpdatingUi = false
                }
                // Accent edits never alter OpenGL geometry/chunking: emit ThemeColorsChanged only!
                onPersistSettings(false, true) {
                    it.copy(customAccentColor = null)
                }
            }
        }

        binding.accentModeGroup.setOnCheckedStateChangeListener { _, checkedIds ->
            if (checkedIds.isEmpty() || isUpdatingUi) return@setOnCheckedStateChangeListener
            val isCustom = checkedIds[0] == binding.chipAccentCustom.id
            binding.accentColorPickerContainer.visibility = if (isCustom) View.VISIBLE else View.GONE
            applyModifiedState(binding.accentLabel, binding.accentIcon, isCustom)
            if (isCustom) {
                val seededColor = lastPickedAccentColor
                    ?: videoExtractedPrimaryColor
                    ?: ColorMathHelper.DEFAULT_CUSTOM_ACCENT_COLOR
                lastPickedAccentColor = seededColor
                binding.accentColorSpectrum.setColor(seededColor, notify = false)
                binding.accentColorSwatch.setCardBackgroundColor(seededColor)
                setAccentHexTextSafe(ColorMathHelper.formatHex(seededColor))
                onPersistSettings(false, true) {
                    it.copy(customAccentColor = seededColor)
                }
            } else {
                onPersistSettings(false, true) {
                    it.copy(customAccentColor = null)
                }
            }
        }

        binding.accentColorSpectrum.onColorChanged = { color, fromUser ->
            if (fromUser && !isUpdatingUi) {
                lastPickedAccentColor = color
                binding.accentColorSwatch.setCardBackgroundColor(color)
                setAccentHexTextSafe(ColorMathHelper.formatHex(color))
            }
        }

        binding.accentColorSpectrum.onColorCommitted = { color ->
            if (!isUpdatingUi) {
                lastPickedAccentColor = color
                onPersistSettings(false, true) {
                    it.copy(customAccentColor = color)
                }
            }
        }

        binding.accentHexEditText.preventDoubleInput()
        binding.accentHexEditText.filters = hexInputFilters
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (isUpdatingUi || isUpdatingAccentHex) return
                // Never allow restored, hidden, or unfocused background state to override Auto Palette mode
                if (binding.accentModeGroup.checkedChipId != binding.chipAccentCustom.id) return
                if (!binding.accentHexEditText.hasWindowFocus()) return
                val parsed = ColorMathHelper.parseHexOrNull(s?.toString()) ?: return
                if (parsed == binding.accentColorSpectrum.getColor()) return
                val now = SystemClock.elapsedRealtime()
                if (now - lastAccentHexPersistMs < HEX_PERSIST_DEBOUNCE_MS) return
                lastAccentHexPersistMs = now
                lastPickedAccentColor = parsed
                binding.accentColorSpectrum.setColor(parsed, notify = false)
                binding.accentColorSwatch.setCardBackgroundColor(parsed)
                onPersistSettings(false, true) {
                    it.copy(customAccentColor = parsed)
                }
            }
        }
        accentHexWatcher = watcher
        binding.accentHexEditText.addTextChangedListener(watcher)
    }

    private fun setBackdropHexTextSafe(hex: String) {
        if (binding.backdropHexEditText.text?.toString() == hex) return
        isUpdatingBackdropHex = true
        try {
            binding.backdropHexEditText.setText(hex)
            binding.backdropHexEditText.setSelection(hex.length)
        } finally {
            isUpdatingBackdropHex = false
        }
    }

    private fun setAccentHexTextSafe(hex: String) {
        if (binding.accentHexEditText.text?.toString() == hex) return
        isUpdatingAccentHex = true
        try {
            binding.accentHexEditText.setText(hex)
            binding.accentHexEditText.setSelection(hex.length)
        } finally {
            isUpdatingAccentHex = false
        }
    }
}
