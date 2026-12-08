package com.hunter.ownplayer

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.Key
import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class VaultCryptoFormatTest {
    private fun newKey(): Key = KeyGenerator.getInstance("AES").apply {
        init(256)
    }.generateKey()

    private fun encryptVaultPayload(plainText: ByteArray, key: Key): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key)
        }
        return cipher.iv + cipher.doFinal(plainText)
    }

    @Test
    fun decryptsValidVaultPayload() {
        val key = newKey()
        val plainText = "Private Vault stream integration".toByteArray()
        val encrypted = encryptVaultPayload(plainText, key)
        val output = ByteArrayOutputStream()

        VaultCryptoFormat.decryptAuthenticated(ByteArrayInputStream(encrypted), output, key)

        assertArrayEquals(plainText, output.toByteArray())
    }

    @Test
    fun rejectsPayloadWithCorruptedAuthenticationTag() {
        val key = newKey()
        val encrypted = encryptVaultPayload("must not be exported".toByteArray(), key)
        encrypted[encrypted.lastIndex] = (encrypted.last().toInt() xor 0x01).toByte()
        val output = ByteArrayOutputStream()

        assertThrows(GeneralSecurityException::class.java) {
            VaultCryptoFormat.decryptAuthenticated(ByteArrayInputStream(encrypted), output, key)
        }
    }

    @Test
    fun rejectsFileWithTruncatedInitializationVector() {
        val key = newKey()

        assertThrows(IllegalArgumentException::class.java) {
            VaultCryptoFormat.decryptAuthenticated(
                ByteArrayInputStream(byteArrayOf(1, 2, 3)),
                ByteArrayOutputStream(),
                key
            )
        }
    }

    @Test
    fun rejectsEmptyCiphertextAfterInitializationVector() {
        val key = newKey()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key)
        }

        assertThrows(GeneralSecurityException::class.java) {
            VaultCryptoFormat.decryptAuthenticated(
                ByteArrayInputStream(cipher.iv),
                ByteArrayOutputStream(),
                key
            )
        }
    }
}
