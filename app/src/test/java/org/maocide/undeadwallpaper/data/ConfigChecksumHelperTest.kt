// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.data

import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import kotlinx.serialization.encodeToString
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class SoftwareChecksumKeyProvider : ChecksumKeyProvider {
    private val keys = mutableMapOf<String, SecretKey>()

    override fun hasKey(alias: String): Boolean {
        return keys.containsKey(alias)
    }

    override fun generateKey(alias: String) {
        val keyGenerator = KeyGenerator.getInstance("HmacSHA256")
        keyGenerator.init(256)
        keys[alias] = keyGenerator.generateKey()
    }

    override fun getKey(alias: String): SecretKey? {
        return keys[alias]
    }
}

class ConfigChecksumHelperTest {

    private lateinit var provider: SoftwareChecksumKeyProvider
    private lateinit var helper: ConfigChecksumHelper

    @Before
    fun setup() {
        provider = SoftwareChecksumKeyProvider()
        helper = ConfigChecksumHelper(provider)
    }

    @Test
    fun testGenerateAndHasKey() {
        assertFalse(helper.hasHardwareKey())
        helper.generateHardwareKey()
        assertTrue(helper.hasHardwareKey())
    }

    @Test
    fun testComputeAndVerifyChecksum() {
        helper.generateHardwareKey()
        val playlistJson = "[{\"fileName\":\"video.mp4\"}]"
        val uri = "file:///data/user/0/video.mp4"

        val computed = helper.computeChecksum(playlistJson, uri)
        
        // Should verify correctly
        assertTrue(helper.verifyChecksum(playlistJson, uri, computed))
        
        // Mutated JSON
        assertFalse(helper.verifyChecksum("[{\"fileName\":\"video2.mp4\"}]", uri, computed))
        
        // Mutated URI
        assertFalse(helper.verifyChecksum(playlistJson, "file:///data/user/0/video2.mp4", computed))
    }

    @Test
    fun testVerifyWithNulls() {
        helper.generateHardwareKey()
        
        val checksumString = helper.computeChecksum(null, null)
        assertTrue(helper.verifyChecksum(null, null, checksumString))
        assertFalse(helper.verifyChecksum("foo", null, checksumString))
        assertFalse(helper.verifyChecksum(null, "bar", checksumString))
    }

    @Test
    fun testVideoSettingsSerializationWithContrastAndSaturationPreservesIntegrity() {
        helper.generateHardwareKey()
        val jsonParser = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

        // 1. Legacy JSON without contrast and saturation
        val legacyJson = """[{"fileName":"sample.mp4","brightness":1.2}]"""
        val uri = "file:///storage/sample.mp4"
        val legacyChecksum = helper.computeChecksum(legacyJson, uri)
        assertTrue(helper.verifyChecksum(legacyJson, uri, legacyChecksum))

        // 2. Decode legacy JSON using current VideoSettings data class
        val decoded = jsonParser.decodeFromString<List<org.maocide.undeadwallpaper.model.VideoSettings>>(legacyJson)
        assertEquals(1, decoded.size)
        assertEquals("sample.mp4", decoded[0].fileName)
        assertEquals(1.2f, decoded[0].brightness, 0.001f)
        assertEquals(1.0f, decoded[0].contrast, 0.001f) // Defaults properly
        assertEquals(1.0f, decoded[0].saturation, 0.001f) // Defaults properly

        // 3. New JSON with contrast and saturation
        val newSettings = decoded[0].copy(contrast = 1.1f, saturation = 0.9f)
        val newJson = jsonParser.encodeToString<List<org.maocide.undeadwallpaper.model.VideoSettings>>(listOf(newSettings))
        val newChecksum = helper.computeChecksum(newJson, uri)

        assertTrue(helper.verifyChecksum(newJson, uri, newChecksum))
        assertFalse(helper.verifyChecksum(newJson, uri, legacyChecksum))
    }

    @Test
    fun testMissingKeyFailsClosedWithoutSelfHealing() {
        var failClosedTriggered = false
        class FailClosedSentinel : RuntimeException()

        val failClosedHelper = ConfigChecksumHelper(
            provider = provider,
            onMissingKey = {
                failClosedTriggered = true
                throw FailClosedSentinel()
            }
        )

        // verifyChecksum returns false cleanly without triggering process exit
        assertFalse(failClosedHelper.verifyChecksum("[]", "file:///a.mp4", "deadbeef"))
        assertFalse(failClosedTriggered)

        // computeChecksum invokes fail-closed exit and NEVER generates/self-heals a key
        assertThrows(FailClosedSentinel::class.java) {
            failClosedHelper.computeChecksum("[]", "file:///a.mp4")
        }
        assertTrue(failClosedTriggered)
        assertFalse(provider.hasKey(ConfigChecksumHelper.ALIAS))
    }

    @Test
    fun testTransientGetKeyHiccupRetriesOnceAndGenerateFailureFailsClosed() {
        provider.generateKey(ConfigChecksumHelper.ALIAS)
        var getCalls = 0
        val flakyProvider = object : ChecksumKeyProvider {
            override fun hasKey(alias: String) = provider.hasKey(alias)
            override fun generateKey(alias: String) = throw java.security.KeyStoreException("KeyMint unavailable")
            override fun getKey(alias: String): SecretKey? {
                getCalls++
                return if (getCalls == 1) null else provider.getKey(alias)
            }
        }

        class FailClosedSentinel : RuntimeException()
        val flakyHelper = ConfigChecksumHelper(
            provider = flakyProvider,
            onMissingKey = { throw FailClosedSentinel() }
        )

        // Single read-only retry recovers from transient Keystore hiccup
        val crc = flakyHelper.computeChecksum("[]", "file:///a.mp4")
        assertTrue(crc.isNotBlank())
        assertEquals(2, getCalls)

        // Broken key generation fails closed instead of leaking uncaught KeyStoreException
        val brokenGenProvider = object : ChecksumKeyProvider {
            override fun hasKey(alias: String) = false
            override fun generateKey(alias: String) = throw java.security.KeyStoreException("KeyMint unavailable")
            override fun getKey(alias: String): SecretKey? = null
        }
        val brokenHelper = ConfigChecksumHelper(
            provider = brokenGenProvider,
            onMissingKey = { throw FailClosedSentinel() }
        )
        assertThrows(FailClosedSentinel::class.java) {
            brokenHelper.generateHardwareKey()
        }
    }

    @Test
    fun testStalledGetKeyFailsClosedInComputeAndVerify() {
        provider.generateKey(ConfigChecksumHelper.ALIAS)
        val validCrc = helper.computeChecksum("[]", "file:///a.mp4")

        val releaseStall = java.util.concurrent.CountDownLatch(1)
        val stalledProvider = object : ChecksumKeyProvider {
            override fun hasKey(alias: String) = true
            override fun generateKey(alias: String) = Unit
            override fun getKey(alias: String): SecretKey? {
                try {
                    releaseStall.await(5, java.util.concurrent.TimeUnit.SECONDS)
                } catch (_: InterruptedException) {
                    // Simulate uninterruptible native Binder ioctl hang by ignoring interrupt briefly
                    val end = System.nanoTime() + 300_000_000L
                    while (System.nanoTime() < end && releaseStall.count > 0) {
                        Thread.yield()
                    }
                }
                return null
            }
        }

        class FailClosedSentinel : RuntimeException()
        val testExec = java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
            val stalledHelper = ConfigChecksumHelper(
                provider = stalledProvider,
                onMissingKey = { throw FailClosedSentinel() },
                timeoutMs = 100L,
                executor = testExec
            )

            // computeChecksum fails closed on stall
            assertThrows(FailClosedSentinel::class.java) {
                stalledHelper.computeChecksum("[]", "file:///a.mp4")
            }

            // verifyChecksum NEVER swallows a stall as false — it must also fail closed!
            assertThrows(FailClosedSentinel::class.java) {
                stalledHelper.verifyChecksum("[]", "file:///a.mp4", validCrc)
            }
        } finally {
            releaseStall.countDown()
            testExec.shutdownNow()
        }
    }

    @Test
    fun testStalledHasKeyAndGenerateKeyFailClosed() {
        val releaseStall = java.util.concurrent.CountDownLatch(1)
        val stalledHasKeyProvider = object : ChecksumKeyProvider {
            override fun hasKey(alias: String): Boolean {
                try {
                    releaseStall.await(5, java.util.concurrent.TimeUnit.SECONDS)
                } catch (_: InterruptedException) {}
                return false
            }
            override fun generateKey(alias: String) = Unit
            override fun getKey(alias: String): SecretKey? = null
        }

        class FailClosedSentinel : RuntimeException()
        val exec1 = java.util.concurrent.Executors.newSingleThreadExecutor()
        val exec2 = java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
            val h1 = ConfigChecksumHelper(
                provider = stalledHasKeyProvider,
                onMissingKey = { throw FailClosedSentinel() },
                timeoutMs = 100L,
                executor = exec1
            )
            assertThrows(FailClosedSentinel::class.java) {
                h1.hasHardwareKey()
            }

            val h2 = ConfigChecksumHelper(
                provider = stalledHasKeyProvider,
                onMissingKey = { throw FailClosedSentinel() },
                timeoutMs = 100L,
                executor = exec2
            )
            assertThrows(FailClosedSentinel::class.java) {
                h2.generateHardwareKey()
            }
        } finally {
            releaseStall.countDown()
            exec1.shutdownNow()
            exec2.shutdownNow()
        }
    }

    @Test
    fun testConcurrentFloodQueuesOnSingleWorkerAndFailsClosed() {
        val releaseStall = java.util.concurrent.CountDownLatch(1)
        val workerThreadsSeen = java.util.Collections.synchronizedSet(mutableSetOf<Thread>())
        val stalledProvider = object : ChecksumKeyProvider {
            override fun hasKey(alias: String) = true
            override fun generateKey(alias: String) = Unit
            override fun getKey(alias: String): SecretKey? {
                workerThreadsSeen.add(Thread.currentThread())
                val end = System.nanoTime() + 400_000_000L
                while (System.nanoTime() < end && releaseStall.count > 0) {
                    Thread.yield()
                }
                return null
            }
        }

        class FailClosedSentinel : RuntimeException()
        val singleExec = java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
            val floodHelper = ConfigChecksumHelper(
                provider = stalledProvider,
                onMissingKey = { throw FailClosedSentinel() },
                timeoutMs = 100L,
                executor = singleExec
            )

            val callers = 4
            val failClosedCount = java.util.concurrent.atomic.AtomicInteger(0)
            val startGate = java.util.concurrent.CountDownLatch(1)
            val doneGate = java.util.concurrent.CountDownLatch(callers)

            repeat(callers) {
                Thread {
                    startGate.await()
                    try {
                        floodHelper.computeChecksum("[]", "file:///a.mp4")
                    } catch (_: FailClosedSentinel) {
                        failClosedCount.incrementAndGet()
                    } finally {
                        doneGate.countDown()
                    }
                }.start()
            }

            startGate.countDown()
            assertTrue(doneGate.await(3, java.util.concurrent.TimeUnit.SECONDS))
            assertEquals(callers, failClosedCount.get())
            assertEquals(1, workerThreadsSeen.size)
        } finally {
            releaseStall.countDown()
            singleExec.shutdownNow()
        }
    }
}
