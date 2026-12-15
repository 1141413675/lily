package dev.lily.app.wellbeing

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BackupCryptoTest {

    private val payload = "聊天记录与照片索引".repeat(2048).toByteArray()

    @Test
    fun `encrypts and decrypts the same bytes`() {
        val encrypted = ByteArrayOutputStream()
        BackupCrypto.encrypt(ByteArrayInputStream(payload), encrypted, "correct horse".toCharArray())
        val cipher = encrypted.toByteArray()
        assertTrue(cipher.size > payload.size)

        val decrypted = ByteArrayOutputStream()
        BackupCrypto.decrypt(ByteArrayInputStream(cipher), decrypted, "correct horse".toCharArray())
        assertContentEquals(payload, decrypted.toByteArray())
    }

    @Test
    fun `wrong password fails with a typed error`() {
        val encrypted = ByteArrayOutputStream()
        BackupCrypto.encrypt(ByteArrayInputStream(payload), encrypted, "right".toCharArray())

        assertFailsWith<BackupPasswordException> {
            BackupCrypto.decrypt(ByteArrayInputStream(encrypted.toByteArray()), ByteArrayOutputStream(), "wrong".toCharArray())
        }
    }

    @Test
    fun `detects the encrypted header`() {
        val encrypted = ByteArrayOutputStream()
        BackupCrypto.encrypt(ByteArrayInputStream(payload), encrypted, "pw".toCharArray())
        val file = java.io.File.createTempFile("lily-crypto", ".enc")
        try {
            file.writeBytes(encrypted.toByteArray())
            assertTrue(BackupCrypto.isEncrypted(file))
            file.writeText("plain text")
            assertFalse(BackupCrypto.isEncrypted(file))
        } finally {
            file.delete()
        }
    }
}
