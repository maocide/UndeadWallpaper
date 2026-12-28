// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.maocide.undeadwallpaper.utils.FileLogger
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.MessageDigest
import java.security.ProviderException
import java.util.Base64
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import kotlin.system.exitProcess

interface ChecksumKeyProvider {
    fun hasKey(alias: String): Boolean
    fun generateKey(alias: String)
    fun getKey(alias: String): SecretKey?
}

class AndroidKeystoreProvider : ChecksumKeyProvider {
    private val keyStore by lazy { KeyStore.getInstance("AndroidKeyStore").apply { load(null) } }

    override fun hasKey(alias: String): Boolean {
        return keyStore.containsAlias(alias)
    }

    override fun generateKey(alias: String) {
        val keyGenerator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_HMAC_SHA256,
            "AndroidKeyStore"
        )
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
        ).build()
        keyGenerator.init(spec)
        keyGenerator.generateKey()
    }

    override fun getKey(alias: String): SecretKey? {
        return keyStore.getKey(alias, null) as? SecretKey
    }
}

class ConfigChecksumHelper(
    private val provider: ChecksumKeyProvider = AndroidKeystoreProvider(),
    private val onMissingKey: () -> Nothing = { exitProcess(0) },
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    private val executor: ExecutorService = sharedExecutor
) {
    companion object {
        private const val TAG = "ConfigChecksumHelper"
        const val ALIAS = "undead_config_crc_v1"
        const val KEY_CONFIG_CRC = "config_crc"
        const val DEFAULT_TIMEOUT_MS = 2_500L

        private val sharedExecutor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "config-crc").apply { isDaemon = true }
        }
    }

    private fun <T> runBounded(block: () -> T): T {
        val future = executor.submit(Callable { block() })
        return try {
            future.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            future.cancel(true)
            FileLogger.e(TAG, "Keystore operation timed out.")
            onMissingKey()
        } catch (_: InterruptedException) {
            future.cancel(true)
            Thread.currentThread().interrupt()
            FileLogger.e(TAG, "Keystore operation interrupted.")
            onMissingKey()
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        }
    }

    fun hasHardwareKey(): Boolean {
        return runBounded {
            try {
                provider.hasKey(ALIAS)
            } catch (e: Exception) {
                FileLogger.e(TAG, "Keystore check failed.", e)
                onMissingKey()
            }
        }
    }

    fun generateHardwareKey() {
        runBounded {
            if (!provider.hasKey(ALIAS)) {
                try {
                    provider.generateKey(ALIAS)
                } catch (e: Exception) {
                    FileLogger.e(TAG, "Keystore initialization failed.", e)
                    onMissingKey()
                }
            }
        }
    }

    private fun computeEncodedChecksumOrNull(playlistJson: String?, activeUri: String?): String? {
        val payload = "v1|uri=${activeUri.orEmpty()}|playlist=${playlistJson.orEmpty()}"
        // Single read retry for transient Keystore binder delays under boot load.
        val key = provider.getKey(ALIAS) ?: provider.getKey(ALIAS) ?: return null
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(key)
        val hash = mac.doFinal(payload.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(hash)
    }

    fun computeChecksum(playlistJson: String?, activeUri: String?): String {
        return runBounded {
            try {
                computeEncodedChecksumOrNull(playlistJson, activeUri) ?: run {
                    FileLogger.e(TAG, "Keystore key unavailable.")
                    onMissingKey()
                }
            } catch (e: Exception) {
                FileLogger.e(TAG, "Keystore checksum failed.", e)
                onMissingKey()
            }
        }
    }

    fun verifyChecksum(playlistJson: String?, activeUri: String?, storedChecksum: String?): Boolean {
        if (storedChecksum == null) return false
        return runBounded {
            try {
                if (!provider.hasKey(ALIAS)) return@runBounded false
                val computed = computeEncodedChecksumOrNull(playlistJson, activeUri) ?: return@runBounded false
                MessageDigest.isEqual(
                    computed.toByteArray(Charsets.UTF_8),
                    storedChecksum.toByteArray(Charsets.UTF_8)
                )
            } catch (_: GeneralSecurityException) {
                false
            } catch (_: ProviderException) {
                false
            } catch (e: Exception) {
                FileLogger.e(TAG, "Keystore verification failed.", e)
                onMissingKey()
            }
        }
    }
}
