package app.paralino.core.provider

import app.paralino.core.crypto.CryptoCore
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ImageCryptoRealTest {
    @Test
    fun binaryImageCryptoRoundTripIsAuthenticated(): Unit = runBlocking {
        val crypto = CryptoCore(CryptoFrameworkLibsodiumDesktop())
        val key = crypto.getNewSymmetricKey()
        val jpegBytes = ByteArray(512) { (it * 37 + 11).toByte() }
        val encrypted = crypto.encryptBytesWithKey(jpegBytes, key)
        assertFalse(encrypted.contentEquals(jpegBytes))
        assertContentEquals(jpegBytes, crypto.decryptBytesWithKey(encrypted, key))

        val wrongKey = crypto.getNewSymmetricKey()
        assertFailsWith<Exception> { crypto.decryptBytesWithKey(encrypted, wrongKey) }

        val tampered = encrypted.copyOf()
        tampered[tampered.size - 1] = (tampered[tampered.size - 1].toInt() xor 0x01).toByte()
        assertFailsWith<Exception> { crypto.decryptBytesWithKey(tampered, key) }
        assertTrue(encrypted.size > jpegBytes.size)
        Unit
    }
}
