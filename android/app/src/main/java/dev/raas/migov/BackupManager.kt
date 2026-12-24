package dev.raas.migov

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

@Serializable
data class BackupPayload(
    val version: Int = 1,
    val exportedAt: Long = 0,
    val data: AppData,
    val secrets: DeviceSecrets
)

/**
 * Portable, password-protected backup. The file is a real ZIP (deflate) with a
 * readable manifest and an AES-256-GCM encrypted payload (PBKDF2-SHA256 key).
 * The family/Gobierno decides where to store it (Drive, USB, etc.).
 */
object BackupManager {
    private const val ITERATIONS = 120_000
    private const val SALT_LEN = 16
    private const val IV_LEN = 12
    private const val TAG_BITS = 128
    private const val ENTRY_PAYLOAD = "payload.enc"

    private fun deriveKey(password: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, ITERATIONS, 256)
        try {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            return SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    fun writeZip(out: OutputStream, payload: BackupPayload, password: String) {
        val salt = Crypto.randomBytes(SALT_LEN)
        val iv = Crypto.randomBytes(IV_LEN)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, deriveKey(password, salt), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD("migov-backup-v1".toByteArray(Charsets.UTF_8))
        val plain = AppJson.encodeToString(payload).toByteArray(Charsets.UTF_8)
        val ct = cipher.doFinal(plain)
        val blob = salt + iv + ct
        val manifest = """{"app":"migov","format":"encrypted-zip","version":${payload.version},"exportedAt":${payload.exportedAt}}"""
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(manifest.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry(ENTRY_PAYLOAD))
            zip.write(blob)
            zip.closeEntry()
        }
    }

    fun readZip(input: InputStream, password: String): BackupPayload {
        var blob: ByteArray? = null
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (!entry.isDirectory && entry.name == ENTRY_PAYLOAD) {
                    blob = zip.readBytes()
                }
                zip.closeEntry()
            }
        }
        val data = blob ?: throw ZipException("missing encrypted payload")
        if (data.size < SALT_LEN + IV_LEN + 16) throw ZipException("truncated payload")
        val salt = data.copyOfRange(0, SALT_LEN)
        val iv = data.copyOfRange(SALT_LEN, SALT_LEN + IV_LEN)
        val ct = data.copyOfRange(SALT_LEN + IV_LEN, data.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, deriveKey(password, salt), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD("migov-backup-v1".toByteArray(Charsets.UTF_8))
        val plain = cipher.doFinal(ct)
        return AppJson.decodeFromString<BackupPayload>(String(plain, Charsets.UTF_8))
    }
}
