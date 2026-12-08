package com.hunter.ownplayer

import java.io.InputStream
import java.io.OutputStream
import java.security.Key
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec

/**
 * Reads the Private Vault file format (12-byte IV followed by AES-GCM ciphertext)
 * and streams decrypted bytes to an app-private temporary output.
 *
 * Callers must not expose the output as a user destination until this method
 * returns successfully, because GCM authenticates the payload in doFinal().
 */
internal object VaultCryptoFormat {
    private const val IV_SIZE_BYTES = 12
    private const val TAG_SIZE_BITS = 128

    fun decryptAuthenticated(input: InputStream, output: OutputStream, key: Key) {
        val iv = ByteArray(IV_SIZE_BYTES)
        var offset = 0

        // Read the complete IV; short or malformed files are rejected.
        while (offset < iv.size) {
            val count = input.read(iv, offset, iv.size - offset)
            require(count > 0) { "Invalid vault file: missing initialization vector" }
            offset += count
        }

        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_SIZE_BITS, iv))
        }

        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (count == 0) continue

            // Intermediate plaintext is written only to a private temporary file.
            cipher.update(buffer, 0, count)?.let(output::write)
        }

        // Throws AEADBadTagException if any ciphertext or authentication tag is invalid.
        val finalBytes = try {
            cipher.doFinal()
        } catch (error: java.security.ProviderException) {
            // Some JCE providers report a truncated GCM tag as ProviderException.
            throw java.security.GeneralSecurityException("Invalid or truncated vault ciphertext", error)
        }
        finalBytes.takeIf { it.isNotEmpty() }?.let(output::write)
    }
}
