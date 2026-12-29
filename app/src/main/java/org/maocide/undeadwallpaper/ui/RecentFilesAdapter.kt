// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.ui

import org.maocide.undeadwallpaper.R

import org.maocide.undeadwallpaper.model.RecentFile
import org.maocide.undeadwallpaper.model.VideoSettings
import org.maocide.undeadwallpaper.data.VideoFileManager
import org.maocide.undeadwallpaper.render.RenderShaders
import org.maocide.undeadwallpaper.utils.ColorMathHelper
import org.maocide.undeadwallpaper.utils.setSafeOnClickListener

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.TextUtils
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Collections
import kotlin.math.roundToInt

class RecentFilesAdapter(
    private val recentFiles: MutableList<RecentFile>,
    var currentVideoUriString: String?,
    private val videoFileManager: VideoFileManager,
    private val coroutineScope: CoroutineScope,
    private val onItemClick: (RecentFile) -> Unit,
    private val onSettingsClick: (RecentFile) -> Unit
) : RecyclerView.Adapter<RecentFilesAdapter.ViewHolder>() {

    private val decodeSemaphore = Semaphore(4)
    private var settingsByFileName: Map<String, VideoSettings> = emptyMap()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.recent_file_item, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val recentFile = recentFiles[position]
        holder.bind(recentFile)
    }

    override fun onViewRecycled(holder: ViewHolder) {
        super.onViewRecycled(holder)
        holder.cancelThumbnailLoad()
    }

    override fun getItemCount(): Int = recentFiles.size

    fun updateSettings(settingsMap: Map<String, VideoSettings>) {
        settingsByFileName = settingsMap
    }

    fun setActiveUri(newUriString: String?) {
        val oldUriString = currentVideoUriString
        if (oldUriString == newUriString) return
        currentVideoUriString = newUriString

        val oldIndex = recentFiles.indexOfFirst { Uri.fromFile(it.file).toString() == oldUriString }
        val newIndex = recentFiles.indexOfFirst { Uri.fromFile(it.file).toString() == newUriString }

        if (oldIndex != -1) notifyItemChanged(oldIndex)
        if (newIndex != -1) notifyItemChanged(newIndex)
        if (oldIndex == -1 && newIndex == -1) notifyDataSetChanged()
    }

    fun onItemMove(fromPosition: Int, toPosition: Int) {
        if (fromPosition < toPosition) {
            for (i in fromPosition until toPosition) {
                Collections.swap(recentFiles, i, i + 1)
            }
        } else {
            for (i in fromPosition downTo toPosition + 1) {
                Collections.swap(recentFiles, i, i - 1)
            }
        }
        notifyItemMoved(fromPosition, toPosition)
    }

    fun onItemDismiss(item: RecentFile) {
        val currentPosition = recentFiles.indexOf(item)
        if (currentPosition != -1) {
            recentFiles.removeAt(currentPosition)
            notifyItemRemoved(currentPosition)
        }
    }

    fun restoreItem(item: RecentFile) {
        val currentPosition = recentFiles.indexOf(item)
        if (currentPosition != -1) {
            notifyItemChanged(currentPosition)
        }
    }

    fun getItems(): List<RecentFile> {
        return recentFiles.toList()
    }

    inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val itemContainer: View = itemView.findViewById(R.id.item_container)
        private val thumbnail: ImageView = itemView.findViewById(R.id.thumbnail)
        private val thumbnailAccentDot: View = itemView.findViewById(R.id.thumbnail_accent_dot)
        private val fileName: TextView = itemView.findViewById(R.id.file_name)
        private val settingsButton: ImageView = itemView.findViewById(R.id.button_settings)
        private val breadcrumbContainer: View = itemView.findViewById(R.id.breadcrumb_container)
        private val breadcrumbText: TextView = itemView.findViewById(R.id.breadcrumb_text)
        private val accentDotDrawable = GradientDrawable().apply { shape = GradientDrawable.OVAL }
        private val accentDotStrokePx = (1.5f * itemView.resources.displayMetrics.density).roundToInt().coerceAtLeast(1)

        private var boundFile: File? = null
        private var thumbnailJob: Job? = null

        init {
            itemView.setSafeOnClickListener(debounceMs = 300L) {
                val position = bindingAdapterPosition
                if (position != RecyclerView.NO_POSITION) {
                    onItemClick(recentFiles[position])
                }
            }

            settingsButton.setSafeOnClickListener(debounceMs = 300L) {
                val position = bindingAdapterPosition
                if (position != RecyclerView.NO_POSITION) {
                    onSettingsClick(recentFiles[position])
                }
            }
        }

        fun bind(recentFile: RecentFile) {
            cancelThumbnailLoad()
            boundFile = recentFile.file

            val settings = settingsByFileName[recentFile.file.name] ?: VideoSettings(recentFile.file.name)
            fileName.text = settings.getEffectiveDisplayName()

            // Apply live color filter from video settings.
            thumbnail.colorFilter = RenderShaders.createColorFilter(
                brightness = settings.brightness,
                contrast = settings.contrast,
                saturation = settings.saturation,
                temperature = settings.temperature,
                tint = settings.tint,
                hue = settings.hue
            )

            val cachedBitmap = recentFile.thumbnail ?: videoFileManager.getCachedThumbnail(recentFile.file.name)
            if (cachedBitmap != null && !cachedBitmap.isRecycled) {
                thumbnail.setImageBitmap(cachedBitmap)
            } else {
                thumbnail.setImageDrawable(null) // clear if recycled
                val targetFile = recentFile.file
                thumbnailJob = coroutineScope.launch(Dispatchers.IO) {
                    decodeSemaphore.withPermit {
                        ensureActive()
                        val decoded = videoFileManager.getOrLoadThumbnailCached(targetFile)
                        ensureActive()
                        if (decoded != null) {
                            withContext(Dispatchers.Main) {
                                if (boundFile == targetFile) {
                                    thumbnail.setImageBitmap(decoded)
                                }
                            }
                        }
                    }
                }
            }

            val itemUriString = Uri.fromFile(recentFile.file).toString()
            if (itemUriString == currentVideoUriString) {
                // Highlight the active row using the app's primary color with 20% opacity
                val typedValue = TypedValue()
                itemView.context.theme.resolveAttribute(androidx.appcompat.R.attr.colorPrimary, typedValue, true)
                val primaryColor = ContextCompat.getColor(itemView.context, typedValue.resourceId)
                // 51 is roughly 20% alpha (0.2 * 255)
                val highlightColor = androidx.core.graphics.ColorUtils.setAlphaComponent(primaryColor, 51)

                itemContainer.setBackgroundColor(highlightColor)

                // Retro Winamp-style marquee strictly on the active row
                fileName.isSingleLine = true
                fileName.ellipsize = TextUtils.TruncateAt.MARQUEE
                fileName.marqueeRepeatLimit = -1
                fileName.setHorizontallyScrolling(true)
                fileName.isSelected = true
            } else {
                // Reset background and keep inactive rows calm and readable on 2 lines
                itemContainer.setBackgroundColor(Color.TRANSPARENT)

                fileName.isSelected = false
                fileName.setHorizontallyScrolling(false)
                fileName.isSingleLine = false
                fileName.maxLines = 2
                fileName.ellipsize = TextUtils.TruncateAt.END
            }

            val customAccent = settings.customAccentColor
            if (customAccent != null) { // Show accent color on thumb
                accentDotDrawable.setColor(customAccent)
                accentDotDrawable.setStroke(
                    accentDotStrokePx,
                    ColorMathHelper.getContrastingStrokeColor(customAccent)
                )
                thumbnailAccentDot.background = accentDotDrawable
                thumbnailAccentDot.visibility = View.VISIBLE
            } else {
                thumbnailAccentDot.visibility = View.GONE
            }

            // Update Breadcrumb
            val breadcrumbString = settings.getBreadcrumbText(itemView.context)

            if (breadcrumbString == null) {
                breadcrumbContainer.visibility = View.GONE
            } else {
                breadcrumbContainer.visibility = View.VISIBLE
                breadcrumbText.text = breadcrumbString
            }
        }

        fun cancelThumbnailLoad() {
            thumbnailJob?.cancel()
            thumbnailJob = null
            thumbnail.colorFilter = null
        }
    }
}
