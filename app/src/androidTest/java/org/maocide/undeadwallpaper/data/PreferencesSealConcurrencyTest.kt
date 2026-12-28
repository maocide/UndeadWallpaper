// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.data

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.maocide.undeadwallpaper.model.VideoSettings
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * The seal covers the playlist and the active URI together, and a mismatch wipes both.
 * The engine (active URI) and the UI (playlist) write through separate [PreferencesManager]
 * instances, so overlapping operations must never leave or observe a half-written seal.
 */
@RunWith(AndroidJUnit4::class)
class PreferencesSealConcurrencyTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteSharedPreferences(TEST_PREFS)
    }

    @After
    fun tearDown() {
        context.deleteSharedPreferences(TEST_PREFS)
    }

    @Test
    fun overlappingPlaylistAndUriWrites_neverWipeThePlaylist() {
        val engine = PreferencesManager(context, TEST_PREFS)
        val ui = PreferencesManager(context, TEST_PREFS)
        val reader = PreferencesManager(context, TEST_PREFS)

        ui.savePlaylistSettings(playlist(zoom = 1f))
        engine.saveActiveVideoUri(uri(0))

        val start = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>(null)
        fun worker(block: (Int) -> Unit) = thread {
            try {
                start.await()
                repeat(ITERATIONS) { if (failure.get() == null) block(it) }
            } catch (t: Throwable) {
                failure.compareAndSet(null, t)
            }
        }

        val workers = listOf(
            worker { engine.saveActiveVideoUri(uri(it % CLIPS)) },
            worker { i -> ui.updateVideoSettings(name(0)) { it.copy(zoom = 1f + i) } },
            worker {
                assertEquals("playlist wiped at read $it", CLIPS, reader.getPlaylistSettings().size)
                assertTrue("active URI wiped at read $it", reader.getActiveVideoUri() != null)
            }
        )
        start.countDown()
        workers.forEach { it.join() }

        failure.get()?.let { throw it }
        assertEquals(CLIPS, reader.getPlaylistSettings().size)
        assertEquals(uri((ITERATIONS - 1) % CLIPS), reader.getActiveVideoUri())
        assertEquals(ITERATIONS.toFloat(), reader.getVideoSettings(name(0)).zoom, 0f)
    }

    @Test
    fun changedPlaylistWithOldSeal_stillResets() {
        val prefs = PreferencesManager(context, TEST_PREFS)
        prefs.savePlaylistSettings(playlist(zoom = 1f))
        prefs.saveActiveVideoUri(uri(0))

        context.getSharedPreferences(TEST_PREFS, Context.MODE_PRIVATE).edit()
            .putString("playlist_settings", """[{"fileName":"injected.mp4"}]""")
            .commit()

        assertTrue(prefs.getPlaylistSettings().isEmpty())
        assertEquals(null, prefs.getActiveVideoUri())
    }

    private fun name(i: Int) = "clip_$i.mp4"
    private fun uri(i: Int) = "file:///videos/${name(i)}"
    private fun playlist(zoom: Float) = List(CLIPS) { VideoSettings(fileName = name(it), zoom = zoom) }

    private companion object {
        const val TEST_PREFS = "SEAL_CONCURRENCY_TEST"
        const val CLIPS = 3
        const val ITERATIONS = 60
    }
}
