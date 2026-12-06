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
