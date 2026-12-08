package com.hunter.ownplayer

import android.content.Context
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec

/**
 * App-private encrypted storage. Content is encrypted with AES-256-GCM and a
 * non-exportable Android Keystore key. Only ciphertext is persisted.
 */
class SecureVault(context: Context) {
    private val app = context.applicationContext
    private val directory = File(app.filesDir, "private_vault").apply { mkdirs() }
    private val alias = "own_player_private_vault_v1"

    data class Entry(val id: String, val bytes: Long)

    private val preferences = app.getSharedPreferences("own_player_vault_security", Context.MODE_PRIVATE)
    private val pinAttemptPolicy = VaultPinAttemptPolicy()

    private fun pinAttemptState(): VaultPinAttemptState = VaultPinAttemptState(
        failedAttempts = preferences.getInt("pin_failed_attempts", 0).coerceAtLeast(0),
        lockedUntilEpochMs = preferences.getLong("pin_locked_until", 0L).coerceAtLeast(0L)
    )

    private fun savePinAttemptState(state: VaultPinAttemptState) {
        preferences.edit()
            .putInt("pin_failed_attempts", state.failedAttempts)
            .putLong("pin_locked_until", state.lockedUntilEpochMs)
            .apply()
    }

    /** Remaining lockout time, rounded up to whole seconds for user-facing feedback. */
    fun remainingPinLockoutSeconds(nowEpochMs: Long = System.currentTimeMillis()): Long {
        val remaining = pinAttemptPolicy.remainingLockoutMs(pinAttemptState(), nowEpochMs)
        return (remaining + 999L) / 1_000L
    }

    fun hasPin(): Boolean = preferences.contains("pin_hash") && preferences.contains("pin_salt")

    fun setPin(pin: String) {
        require(pin.matches(Regex("[0-9]{6,12}"))) { "PIN must be 6 to 12 digits" }
        val salt = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        val hash = derivePinHash(pin, salt)
        preferences.edit()
            .putString("pin_salt", android.util.Base64.encodeToString(salt, android.util.Base64.NO_WRAP))
            .putString("pin_hash", android.util.Base64.encodeToString(hash, android.util.Base64.NO_WRAP))
            .remove("pin_failed_attempts")
            .remove("pin_locked_until")
            .apply()
    }

    /**
     * Allows five consecutive failed attempts, then enforces a persisted
     * 30-second lockout. A successful PIN entry resets the failure state.
     */
    @Synchronized
    fun verifyPin(pin: String): Boolean {
        val now = System.currentTimeMillis()
        val state = pinAttemptState()
        if (pinAttemptPolicy.remainingLockoutMs(state, now) > 0L) return false

        val saltText = preferences.getString("pin_salt", null) ?: return false
        val hashText = preferences.getString("pin_hash", null) ?: return false
        val matches = try {
            val salt = android.util.Base64.decode(saltText, android.util.Base64.NO_WRAP)
            val expected = android.util.Base64.decode(hashText, android.util.Base64.NO_WRAP)
            val actual = derivePinHash(pin, salt)
            java.security.MessageDigest.isEqual(expected, actual)
        } catch (_: Exception) {
            false
        }

        if (matches) {
            savePinAttemptState(pinAttemptPolicy.reset())
        } else {
            savePinAttemptState(pinAttemptPolicy.recordFailure(state, now))
        }
        return matches
    }

    private fun derivePinHash(pin: String, salt: ByteArray): ByteArray {
        val spec = javax.crypto.spec.PBEKeySpec(pin.toCharArray(), salt, 120_000, 256)
        return try {
            javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun key(): java.security.Key {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        store.getKey(alias, null)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build())
        return generator.generateKey()
    }

    fun importFile(context: Context, source: Uri): String {
        val id = UUID.randomUUID().toString()
        val target = File(directory, "$id.vault")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        try {
            FileOutputStream(target).use { output ->
                output.write(cipher.iv)
                javax.crypto.CipherOutputStream(output, cipher).use { encrypted ->
                    val input = context.contentResolver.openInputStream(source)
                        ?: throw IllegalArgumentException("Cannot open selected file")
                    input.use { it.copyTo(encrypted) }
                }
            }
            return id
        } catch (error: Exception) {
            // Never leave a partial ciphertext file that looks like a valid vault item.
            target.delete()
            throw error
        }
    }

    fun entries(): List<Entry> = directory.listFiles { f -> f.isFile && f.extension == "vault" }
        ?.map { Entry(it.nameWithoutExtension, it.length()) }?.sortedByDescending { it.id } ?: emptyList()

    fun export(context: Context, id: String, destination: Uri) {
        val source = File(directory, "$id.vault")
        require(source.isFile) { "Vault item not found" }
        FileInputStream(source).use { input ->
            val iv = ByteArray(12)
            var offset = 0
            while (offset < iv.size) {
                val count = input.read(iv, offset, iv.size - offset)
                require(count > 0) { "Invalid vault file" }
                offset += count
            }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            }
            val decrypted = javax.crypto.CipherInputStream(input, cipher)
            context.contentResolver.openOutputStream(destination)?.use { output -> decrypted.copyTo(output) }
                ?: throw IllegalArgumentException("Cannot write destination")
        }
    }

    fun delete(id: String): Boolean = File(directory, "$id.vault").delete()
}
