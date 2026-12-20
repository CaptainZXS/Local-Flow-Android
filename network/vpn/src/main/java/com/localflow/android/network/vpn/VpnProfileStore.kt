package com.localflow.android.network.vpn

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.localflow.android.data.di.IoDispatcher
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/** Storage boundary for the WireGuard profile. Values are secrets and are never logged. */
interface VpnProfileStorage {
    suspend fun read(): String?
    suspend fun write(configText: String)
    suspend fun clear()
}

/**
 * Stores the WireGuard configuration encrypted with an AES-256-GCM key held by Android Keystore.
 * Only LocalFlow's process can use the keystore key; the file lives in app-private storage and
 * is excluded from exports, logs, and screenshots of UI state. Decryption failures are reported
 * (never silently ignored) so the user can remove and re-import the profile.
 */
@Singleton
class EncryptedFileVpnProfileStore @Inject constructor(
    @ApplicationContext private val context: Context,
    @IoDispatcher private val io: CoroutineDispatcher,
) : VpnProfileStorage {
    override suspend fun read(): String? = withContext(io) {
        val file = profileFile()
        if (!file.exists()) return@withContext null
        val envelope = try {
            file.readText(Charsets.UTF_8)
        } catch (e: Exception) {
            throw VpnProfileStoreException("The stored tunnel profile could not be read.", e)
        }
        decryptEnvelope(envelope)
    }

    override suspend fun write(configText: String) = withContext(io) {
        val envelope = encryptEnvelope(configText)
        val target = profileFile()
        val temp = File(target.parentFile, target.name + ".tmp")
        try {
            temp.writeText(envelope, Charsets.UTF_8)
            temp.setReadable(true, true)
            temp.setWritable(true, true)
            if (!temp.renameTo(target)) {
                target.delete()
                if (!temp.renameTo(target)) {
                    temp.delete()
                    throw VpnProfileStoreException("The encrypted tunnel profile could not be saved.")
                }
            }
        } catch (e: VpnProfileStoreException) {
            throw e
        } catch (e: Exception) {
            temp.delete()
            throw VpnProfileStoreException("The encrypted tunnel profile could not be saved.", e)
        }
    }

    override suspend fun clear() {
        withContext(io) {
            val target = profileFile()
            if (target.exists() && !target.delete()) {
                throw VpnProfileStoreException("The stored tunnel profile could not be removed.")
            }
            File(target.parentFile, target.name + ".tmp").delete()
        }
    }

    private fun profileFile(): File = File(context.filesDir, FILE_NAME)

    private fun encryptEnvelope(plaintext: String): String =
        VpnProfileEnvelope.encrypt(plaintext, getOrCreateKey())

    private fun decryptEnvelope(envelope: String): String =
        VpnProfileEnvelope.decrypt(envelope, getOrCreateKey())

    @Synchronized
    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(false)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    companion object {
        const val FILE_NAME = "wireguard_profile.enc"
        const val KEY_ALIAS = "localflow.vpn.profile.v1"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
    }
}

/**
 * Versioned AES-256-GCM envelope used for the WireGuard profile. The key comes from Android
 * Keystore in production; keeping the envelope logic separate lets JVM unit tests verify
 * round-trips, random IVs, and tamper rejection without device-only keystore hardware.
 */
internal object VpnProfileEnvelope {
    const val FORMAT_VERSION = "v1"
    const val TRANSFORMATION = "AES/GCM/NoPadding"
    const val GCM_TAG_BITS = 128

    fun encrypt(plaintext: String, key: SecretKey): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val encoder = Base64.getEncoder()
        return "$FORMAT_VERSION:${encoder.encodeToString(iv)}:${encoder.encodeToString(ciphertext)}"
    }

    fun decrypt(envelope: String, key: SecretKey): String {
        val parts = envelope.trim().split(':')
        if (parts.size != 3 || parts[0] != FORMAT_VERSION) {
            throw VpnProfileStoreException("The stored tunnel profile has an unrecognized format. Remove it and import the WireGuard profile again.")
        }
        return try {
            val decoder = Base64.getDecoder()
            val iv = decoder.decode(parts[1])
            val ciphertext = decoder.decode(parts[2])
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (e: VpnProfileStoreException) {
            throw e
        } catch (e: Exception) {
            throw VpnProfileStoreException(
                "The stored tunnel profile could not be decrypted with Android Keystore. Remove it and import the WireGuard profile again.",
                e,
            )
        }
    }
}

class VpnProfileStoreException(message: String, cause: Throwable? = null) : Exception(message, cause)
