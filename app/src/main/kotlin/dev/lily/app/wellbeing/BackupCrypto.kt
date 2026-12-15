package dev.lily.app.wellbeing

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.CipherOutputStream
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** 密码不对，或者密文被改过。 */
class BackupPasswordException(message: String = "密码不正确或备份已损坏", cause: Throwable? = null) :
    Exception(message, cause)

/**
 * 完整备份的密码加密。
 *
 * 格式：`LILYBK1\n` + salt(16) + iv(12) + AES/GCM 密文。
 * 只在本机做流式加解密，不上传、不保存密码；密码丢了，备份就真的打不开。
 */
object BackupCrypto {
    private val MAGIC = "LILYBK1\n".toByteArray(Charsets.US_ASCII)
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private const val ITERATIONS = 120_000
    private const val KEY_BITS = 256

    fun isEncrypted(file: File): Boolean = runCatching {
        file.inputStream().use { input ->
            val head = ByteArray(MAGIC.size)
            input.read(head) == MAGIC.size && head.contentEquals(MAGIC)
        }
    }.getOrDefault(false)

    fun encrypt(source: InputStream, sink: OutputStream, password: CharArray) {
        val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { SecureRandom().nextBytes(it) }
        val key = deriveKey(password, salt)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.ENCRYPT_MODE,
                SecretKeySpec(key, "AES"),
                GCMParameterSpec(TAG_BITS, iv),
            )
            sink.write(MAGIC)
            sink.write(salt)
            sink.write(iv)
            CipherOutputStream(sink, cipher).use { output ->
                source.copyTo(output, 64 * 1024)
            }
        } finally {
            key.fill(0)
        }
    }

    fun decrypt(source: InputStream, sink: OutputStream, password: CharArray) {
        val magic = ByteArray(MAGIC.size)
        if (source.read(magic) != MAGIC.size || !magic.contentEquals(MAGIC)) {
            throw BackupPasswordException("这不是加密备份")
        }
        val salt = readFully(source, SALT_BYTES)
        val iv = readFully(source, IV_BYTES)
        val key = deriveKey(password, salt)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(key, "AES"),
                GCMParameterSpec(TAG_BITS, iv),
            )
            try {
                CipherInputStream(source, cipher).use { input ->
                    input.copyTo(sink, 64 * 1024)
                }
            } catch (e: Exception) {
                if (e.hasBadTag()) throw BackupPasswordException(cause = e) else throw e
            }
        } finally {
            key.fill(0)
        }
    }

    private fun deriveKey(password: CharArray, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(password, salt, ITERATIONS, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun Throwable.hasBadTag(): Boolean {
        var current: Throwable? = this
        while (current != null) {
            if (current is AEADBadTagException) return true
            current = current.cause
        }
        return false
    }

    private fun readFully(source: InputStream, size: Int): ByteArray {
        val bytes = ByteArray(size)
        var offset = 0
        while (offset < size) {
            val read = source.read(bytes, offset, size - offset)
            if (read <= 0) throw BackupPasswordException("加密备份不完整")
            offset += read
        }
        return bytes
    }
}
