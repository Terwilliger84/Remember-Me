package de.kontaktchronik.app.data

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class CloudBackupEntry(
    val id: String,
    val createdAt: String,
    val sizeBytes: Long,
    val version: String,
    val summary: String,
    val device: String
)

object CloudBackupManager {
    const val BACKEND_BASE_URL = "https://wichteln.kirchnerapp.workers.dev"
    private const val MAGIC = "RMBAK1"
    private const val SALT_LEN = 16
    private const val IV_LEN = 12
    private const val PBKDF2_ITERATIONS = 100_000
    private const val KEY_BITS = 256
    private const val GCM_TAG_BITS = 128
    private const val KEY_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private val DATE_FMT = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")

    private data class DerivedSecrets(
        val slotId: String,
        val authToken: String,
        val kdfPassword: String
    )

    private fun sha256Hex(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format("%02x", b))
        }
        return sb.toString()
    }

    private fun normalizeKey(rawKey: String): String {
        val clean = rawKey.trim()
        if (clean.length < 6) {
            throw IllegalArgumentException("Backup-Schlüssel muss mindestens 6 Zeichen lang sein.")
        }
        return clean
    }

    private fun deriveSecrets(rawKey: String): DerivedSecrets {
        val normalized = normalizeKey(rawKey)
        val slotId = sha256Hex("RM_BACKUP_SLOT_V1:$normalized").substring(0, 32)
        val authToken = sha256Hex("RM_BACKUP_AUTH_V1:$normalized")
        val kdfPassword = sha256Hex("RM_BACKUP_ENC_V1:$normalized")
        return DerivedSecrets(slotId = slotId, authToken = authToken, kdfPassword = kdfPassword)
    }

    private fun deriveAesKey(kdfPassword: String, salt: ByteArray): SecretKeySpec {
        // kdfPassword ist reines ASCII-Hex, daher konsistent zwischen JVM/Android und Web Crypto.
        val spec = PBEKeySpec(kdfPassword.toCharArray(), salt, PBKDF2_ITERATIONS, KEY_BITS)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val keyBytes = factory.generateSecret(spec).encoded
        return SecretKeySpec(keyBytes, "AES")
    }

    fun generateReadableKey(): String {
        val rnd = SecureRandom()
        fun group(): String = buildString(4) {
            repeat(4) {
                append(KEY_ALPHABET[rnd.nextInt(KEY_ALPHABET.length)])
            }
        }
        return "RM-${group()}-${group()}-${group()}"
    }

    fun encryptBytes(plainBytes: ByteArray, rawKey: String): ByteArray {
        val secrets = deriveSecrets(rawKey)
        val rnd = SecureRandom()
        val salt = ByteArray(SALT_LEN).also { rnd.nextBytes(it) }
        val iv = ByteArray(IV_LEN).also { rnd.nextBytes(it) }
        val aesKey = deriveAesKey(secrets.kdfPassword, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, aesKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        val cipherText = cipher.doFinal(plainBytes)
        val magicBytes = MAGIC.toByteArray(Charsets.US_ASCII)
        val out = ByteArrayOutputStream(magicBytes.size + salt.size + iv.size + cipherText.size)
        out.write(magicBytes)
        out.write(salt)
        out.write(iv)
        out.write(cipherText)
        return out.toByteArray()
    }

    fun decryptBytes(encryptedBytes: ByteArray, rawKey: String): ByteArray {
        val secrets = deriveSecrets(rawKey)
        val magicBytes = MAGIC.toByteArray(Charsets.US_ASCII)
        val headerLen = magicBytes.size + SALT_LEN + IV_LEN
        if (encryptedBytes.size < headerLen + 16) {
            throw IllegalArgumentException("Falscher Backup-Schlüssel oder beschädigte Datei.")
        }
        for (i in magicBytes.indices) {
            if (encryptedBytes[i] != magicBytes[i]) {
                throw IllegalArgumentException("Falscher Backup-Schlüssel oder beschädigte Datei.")
            }
        }
        val salt = encryptedBytes.copyOfRange(magicBytes.size, magicBytes.size + SALT_LEN)
        val iv = encryptedBytes.copyOfRange(magicBytes.size + SALT_LEN, headerLen)
        val cipherText = encryptedBytes.copyOfRange(headerLen, encryptedBytes.size)
        val aesKey = deriveAesKey(secrets.kdfPassword, salt)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, aesKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.doFinal(cipherText)
        } catch (_: Exception) {
            throw IllegalArgumentException("Falscher Backup-Schlüssel oder beschädigte Datei.")
        }
    }

    fun formatCloudBackupTimestampDe(iso: String): String {
        return runCatching {
            Instant.parse(iso.trim()).atZone(ZoneId.systemDefault()).format(DATE_FMT)
        }.getOrElse { iso }
    }

    private fun parseEntry(obj: JSONObject): CloudBackupEntry {
        return CloudBackupEntry(
            id = obj.optString("id", ""),
            createdAt = obj.optString("createdAt", ""),
            sizeBytes = obj.optLong("sizeBytes", 0L),
            version = obj.optString("version", ""),
            summary = obj.optString("summary", ""),
            device = obj.optString("device", "")
        )
    }

    private fun readErrorMessage(conn: HttpURLConnection, fallback: String): String {
        val errText = runCatching {
            conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
        }.getOrNull().orEmpty()
        if (errText.isNotBlank()) {
            runCatching {
                val errJson = JSONObject(errText)
                val msg = errJson.optString("error", "")
                if (msg.isNotBlank()) return msg
            }
        }
        return "$fallback (HTTP ${conn.responseCode})"
    }

    suspend fun listBackups(rawKey: String): Result<List<CloudBackupEntry>> = withContext(Dispatchers.IO) {
        runCatching {
            val secrets = deriveSecrets(rawKey)
            val conn = (URL("$BACKEND_BASE_URL/api/backup/${secrets.slotId}").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15_000
                readTimeout = 20_000
                setRequestProperty("X-Backup-Auth", secrets.authToken)
            }
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw IllegalStateException(readErrorMessage(conn, "Liste konnte nicht geladen werden"))
                }
                val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val json = JSONObject(text)
                val arr = json.optJSONArray("items")
                val out = mutableListOf<CloudBackupEntry>()
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        out += parseEntry(item)
                    }
                }
                out
            } finally {
                conn.disconnect()
            }
        }
    }

    suspend fun uploadBackup(
        rawKey: String,
        zipBytes: ByteArray,
        version: String,
        summary: String,
        device: String = "Android"
    ): Result<CloudBackupEntry> = withContext(Dispatchers.IO) {
        runCatching {
            val secrets = deriveSecrets(rawKey)
            val encrypted = encryptBytes(zipBytes, rawKey)
            val metaJson = JSONObject().apply {
                put("version", version)
                put("summary", summary)
                put("device", device)
            }.toString()
            val metaB64 = Base64.encodeToString(metaJson.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)

            val conn = (URL("$BACKEND_BASE_URL/api/backup/${secrets.slotId}").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 20_000
                readTimeout = 45_000
                setFixedLengthStreamingMode(encrypted.size)
                setRequestProperty("Content-Type", "application/octet-stream")
                setRequestProperty("X-Backup-Auth", secrets.authToken)
                setRequestProperty("X-Backup-Meta", metaB64)
            }
            try {
                conn.outputStream.use { os -> os.write(encrypted) }
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw IllegalStateException(readErrorMessage(conn, "Upload fehlgeschlagen"))
                }
                val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val json = JSONObject(text)
                val itemObj = json.optJSONObject("item")
                    ?: throw IllegalStateException("Unerwartete Server-Antwort.")
                parseEntry(itemObj)
            } finally {
                conn.disconnect()
            }
        }
    }

    suspend fun downloadBackupZip(rawKey: String, backupId: String): Result<ByteArray> = withContext(Dispatchers.IO) {
        runCatching {
            val secrets = deriveSecrets(rawKey)
            val conn = (URL("$BACKEND_BASE_URL/api/backup/${secrets.slotId}/$backupId").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15_000
                readTimeout = 45_000
                setRequestProperty("X-Backup-Auth", secrets.authToken)
            }
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw IllegalStateException(readErrorMessage(conn, "Download fehlgeschlagen"))
                }
                val encBytes = conn.inputStream.use { it.readBytes() }
                decryptBytes(encBytes, rawKey)
            } finally {
                conn.disconnect()
            }
        }
    }

    suspend fun deleteBackup(rawKey: String, backupId: String): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val secrets = deriveSecrets(rawKey)
            val conn = (URL("$BACKEND_BASE_URL/api/backup/${secrets.slotId}/$backupId").openConnection() as HttpURLConnection).apply {
                requestMethod = "DELETE"
                connectTimeout = 15_000
                readTimeout = 20_000
                setRequestProperty("X-Backup-Auth", secrets.authToken)
            }
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw IllegalStateException(readErrorMessage(conn, "Löschen fehlgeschlagen"))
                }
                val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                JSONObject(text).optInt("remaining", 0)
            } finally {
                conn.disconnect()
            }
        }
    }
}
