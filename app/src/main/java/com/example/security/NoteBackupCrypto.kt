package com.example.security

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.CipherOutputStream
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * 备份文件加密：AES-256-GCM + PBKDF2，换机导入时需输入导出时设置的密码。
 *
 * 文件格式: MAGIC(7) + version(1) + salt(16) + iv(12) + ciphertext+tag
 */
object NoteBackupCrypto {

    private val MAGIC = "MINOTE1".encodeToByteArray()
    private const val VERSION: Byte = 1
    private const val SALT_LEN = 16
    private const val IV_LEN = 12
    private const val GCM_TAG_LEN = 128
    private const val PBKDF2_ITERATIONS = 120_000
    private const val KEY_LEN = 256
    private const val STREAM_BUF = 64 * 1024

    fun isEncrypted(data: ByteArray): Boolean {
        if (data.size < MAGIC.size + 1 + SALT_LEN + IV_LEN + 16) return false
        return MAGIC.indices.all { data[it] == MAGIC[it] }
    }

    fun isEncryptedFile(file: File): Boolean {
        if (!file.isFile || file.length() < MAGIC.size + 1L + SALT_LEN + IV_LEN + 16) return false
        return try {
            FileInputStream(file).use { ins ->
                val magic = ByteArray(MAGIC.size)
                if (!readFullyOrFalse(ins, magic)) return false
                magic.contentEquals(MAGIC)
            }
        } catch (_: Exception) {
            false
        }
    }

    fun encrypt(plainText: ByteArray, password: String): ByteArray {
        require(password.length >= 6) { "备份密码至少 6 位" }
        val salt = ByteArray(SALT_LEN).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(IV_LEN).also { SecureRandom().nextBytes(it) }
        val key = deriveKey(password, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_LEN, iv))
        val encrypted = cipher.doFinal(plainText)
        return MAGIC + byteArrayOf(VERSION) + salt + iv + encrypted
    }

    /**
     * 从明文文件流式加密到目标文件，避免整包明文+密文同时进堆。
     */
    fun encryptFile(plainFile: File, outFile: File, password: String) {
        require(password.length >= 6) { "备份密码至少 6 位" }
        require(plainFile.isFile && plainFile.length() > 0L) { "明文备份为空" }
        val salt = ByteArray(SALT_LEN).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(IV_LEN).also { SecureRandom().nextBytes(it) }
        val key = deriveKey(password, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_LEN, iv))

        FileOutputStream(outFile).use { fos ->
            BufferedOutputStream(fos, STREAM_BUF).use { bos ->
                bos.write(MAGIC)
                bos.write(byteArrayOf(VERSION))
                bos.write(salt)
                bos.write(iv)
                bos.flush()
                CipherOutputStream(bos, cipher).use { cos ->
                    FileInputStream(plainFile).use { input ->
                        val buf = ByteArray(STREAM_BUF)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            cos.write(buf, 0, n)
                        }
                    }
                }
            }
        }
    }

    @Deprecated("易 OOM，大备份请用 encryptFile")
    fun encryptToFile(plainText: ByteArray, password: String, outFile: File) {
        require(password.length >= 6) { "备份密码至少 6 位" }
        val salt = ByteArray(SALT_LEN).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(IV_LEN).also { SecureRandom().nextBytes(it) }
        val key = deriveKey(password, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_LEN, iv))
        val encrypted = cipher.doFinal(plainText)
        outFile.outputStream().buffered().use { out ->
            out.write(MAGIC)
            out.write(byteArrayOf(VERSION))
            out.write(salt)
            out.write(iv)
            out.write(encrypted)
            out.flush()
        }
    }

    fun decrypt(data: ByteArray, password: String): ByteArray {
        require(isEncrypted(data)) { "不是有效的 MiNote 加密备份文件" }
        var offset = MAGIC.size + 1
        val salt = data.copyOfRange(offset, offset + SALT_LEN)
        offset += SALT_LEN
        val iv = data.copyOfRange(offset, offset + IV_LEN)
        offset += IV_LEN
        val ciphertext = data.copyOfRange(offset, data.size)
        val key = deriveKey(password, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_LEN, iv))
        return try {
            cipher.doFinal(ciphertext)
        } catch (e: Exception) {
            throw IllegalArgumentException("密码错误或备份文件已损坏", e)
        }
    }

    /**
     * 流式解密到文件：密文按块 update，末尾 16 字节作 GCM tag 交给 doFinal。
     */
    fun decryptFile(encFile: File, outFile: File, password: String) {
        require(password.length >= 6) { "备份密码至少 6 位" }
        require(encFile.isFile && encFile.length() > 0L) { "备份文件为空" }
        FileInputStream(encFile).use { fis ->
            BufferedInputStream(fis, STREAM_BUF).use { input ->
                val magic = ByteArray(MAGIC.size)
                readFully(input, magic)
                require(magic.contentEquals(MAGIC)) { "不是有效的 MiNote 加密备份文件" }
                val version = input.read()
                require(version == (VERSION.toInt() and 0xFF)) { "不支持的备份版本" }
                val salt = ByteArray(SALT_LEN).also { readFully(input, it) }
                val iv = ByteArray(IV_LEN).also { readFully(input, it) }
                val key = deriveKey(password, salt)
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_LEN, iv))

                val tagLen = GCM_TAG_LEN / 8
                FileOutputStream(outFile).use { fos ->
                    BufferedOutputStream(fos, STREAM_BUF).use { out ->
                        val buf = ByteArray(STREAM_BUF)
                        var hold = ByteArray(0)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            val combined = if (hold.isEmpty()) {
                                buf.copyOf(n)
                            } else {
                                ByteArray(hold.size + n).also {
                                    System.arraycopy(hold, 0, it, 0, hold.size)
                                    System.arraycopy(buf, 0, it, hold.size, n)
                                }
                            }
                            if (combined.size > tagLen) {
                                val updateLen = combined.size - tagLen
                                val decrypted = cipher.update(combined, 0, updateLen)
                                if (decrypted != null && decrypted.isNotEmpty()) out.write(decrypted)
                                hold = combined.copyOfRange(updateLen, combined.size)
                            } else {
                                hold = combined
                            }
                        }
                        try {
                            val decrypted = cipher.doFinal(hold)
                            if (decrypted != null && decrypted.isNotEmpty()) out.write(decrypted)
                        } catch (e: Exception) {
                            outFile.delete()
                            throw IllegalArgumentException("密码错误或备份文件已损坏", e)
                        }
                        out.flush()
                    }
                }
            }
        }
    }

    private fun deriveKey(password: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, PBKDF2_ITERATIONS, KEY_LEN)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        return SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
    }

    private fun readFully(input: InputStream, dest: ByteArray) {
        var off = 0
        while (off < dest.size) {
            val n = input.read(dest, off, dest.size - off)
            if (n <= 0) throw IllegalArgumentException("备份文件已损坏")
            off += n
        }
    }

    private fun readFullyOrFalse(input: InputStream, dest: ByteArray): Boolean {
        var off = 0
        while (off < dest.size) {
            val n = input.read(dest, off, dest.size - off)
            if (n <= 0) return false
            off += n
        }
        return true
    }
}
