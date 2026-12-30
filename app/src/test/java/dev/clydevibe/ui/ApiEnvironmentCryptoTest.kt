package dev.clydevibe.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import javax.crypto.KeyGenerator

class ApiEnvironmentCryptoTest {
    private fun key() = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test fun encryptsAndDecryptsEnvironmentValues() {
        val secret = key()
        val raw = "API_BASE_URL=https://staging.example.com\nAPI_TOKEN=secret-value"
        val encrypted = ApiEnvironmentCrypto.encrypt(raw, secret)
        assertNotEquals(raw, encrypted.toString(Charsets.ISO_8859_1))
        assertEquals(raw, ApiEnvironmentCrypto.decrypt(encrypted, secret))
    }

    @Test fun usesFreshInitializationVectorForEverySave() {
        val secret = key()
        val first = ApiEnvironmentCrypto.encrypt("TOKEN=same-value", secret)
        val second = ApiEnvironmentCrypto.encrypt("TOKEN=same-value", secret)
        assertNotEquals(first.toList(), second.toList())
        assertEquals("TOKEN=same-value", ApiEnvironmentCrypto.decrypt(first, secret))
        assertEquals("TOKEN=same-value", ApiEnvironmentCrypto.decrypt(second, secret))
    }

    @Test fun bindsCiphertextToTheEnvironmentName() {
        val secret = key()
        val encrypted = ApiEnvironmentCrypto.encrypt("TOKEN=secret", secret, "staging".toByteArray())
        assertEquals("TOKEN=secret", ApiEnvironmentCrypto.decrypt(encrypted, secret, "staging".toByteArray()))
        assertThrows(Exception::class.java) {
            ApiEnvironmentCrypto.decrypt(encrypted, secret, "production".toByteArray())
        }
    }

    @Test fun rejectsTamperedAndTruncatedCiphertext() {
        val secret = key()
        val encrypted = ApiEnvironmentCrypto.encrypt("TOKEN=secret", secret)
        val tampered = encrypted.copyOf().apply { this[lastIndex] = (this[lastIndex].toInt() xor 1).toByte() }
        assertThrows(Exception::class.java) { ApiEnvironmentCrypto.decrypt(tampered, secret) }
        assertThrows(IllegalArgumentException::class.java) {
            ApiEnvironmentCrypto.decrypt(byteArrayOf(1, 2, 3), secret)
        }
    }
}
