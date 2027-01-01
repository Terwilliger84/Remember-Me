package de.kontaktchronik.app.data

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class ExtractedBackupPayload(
    val jsonText: String,
    val photoFiles: Map<String, ByteArray>,
    val isZip: Boolean
)

object BackupZipHelper {
    private fun sanitizeEntryPath(raw: String): String {
        return raw.replace('\\', '/')
            .trim()
            .removePrefix("./")
            .removePrefix("/")
    }

    private fun isSafeZipEntry(name: String): Boolean {
        val clean = sanitizeEntryPath(name)
        return clean.isNotBlank() && !clean.contains("..") && !clean.startsWith("/")
    }

    fun isZipBytes(bytes: ByteArray): Boolean {
        return bytes.size >= 4 &&
            bytes[0] == 0x50.toByte() &&
            bytes[1] == 0x4B.toByte() &&
            (bytes[2] == 0x03.toByte() || bytes[2] == 0x05.toByte() || bytes[2] == 0x07.toByte())
    }

    private fun writeBackupZipToStream(
        os: OutputStream,
        rootJson: JSONObject,
        contactPhotos: Map<String, ByteArray>,
        meterPhotos: Map<String, ByteArray>,
        metersCsvContent: String
    ) {
        ZipOutputStream(os).use { zos ->
            zos.setLevel(Deflater.DEFAULT_COMPRESSION)

            // 1. backup.json (ohne Base64-Ballast, referenziert photos/...)
            zos.putNextEntry(ZipEntry("backup.json"))
            zos.write(rootJson.toString(2).toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            // 2. Zählerstände als direkt in Excel lesbare CSV
            if (metersCsvContent.isNotBlank()) {
                zos.putNextEntry(ZipEntry("zaehlerstaende.csv"))
                zos.write(metersCsvContent.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }

            // 3. Kontaktfotos
            contactPhotos.forEach { (entryPath, bytes) ->
                if (isSafeZipEntry(entryPath) && bytes.isNotEmpty()) {
                    zos.putNextEntry(ZipEntry(sanitizeEntryPath(entryPath)))
                    zos.write(bytes)
                    zos.closeEntry()
                }
            }

            // 4. Zählerfotos
            meterPhotos.forEach { (entryPath, bytes) ->
                if (isSafeZipEntry(entryPath) && bytes.isNotEmpty()) {
                    zos.putNextEntry(ZipEntry(sanitizeEntryPath(entryPath)))
                    zos.write(bytes)
                    zos.closeEntry()
                }
            }
        }
    }

    fun writeBackupZipFile(
        targetFile: File,
        rootJson: JSONObject,
        contactPhotos: Map<String, ByteArray>,
        meterPhotos: Map<String, ByteArray>,
        metersCsvContent: String
    ) {
        FileOutputStream(targetFile).use { fos ->
            writeBackupZipToStream(fos, rootJson, contactPhotos, meterPhotos, metersCsvContent)
        }
    }

    fun writeBackupZipToBytes(
        rootJson: JSONObject,
        contactPhotos: Map<String, ByteArray>,
        meterPhotos: Map<String, ByteArray>,
        metersCsvContent: String
    ): ByteArray {
        val baos = ByteArrayOutputStream()
        writeBackupZipToStream(baos, rootJson, contactPhotos, meterPhotos, metersCsvContent)
        return baos.toByteArray()
    }

    fun readBackupPayloadFromBytes(bytes: ByteArray): ExtractedBackupPayload {
        if (!isZipBytes(bytes)) {
            return ExtractedBackupPayload(
                jsonText = String(bytes, Charsets.UTF_8),
                photoFiles = emptyMap(),
                isZip = false
            )
        }

        var backupJsonText = ""
        var firstJsonFallback = ""
        val photos = mutableMapOf<String, ByteArray>()

        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory && isSafeZipEntry(entry.name)) {
                    val cleanName = sanitizeEntryPath(entry.name)
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var total = 0
                    val maxEntrySize = 25 * 1024 * 1024 // 25 MB Schutzgrenze pro Eintrag
                    while (true) {
                        val read = zis.read(buf)
                        if (read <= 0) break
                        total += read
                        if (total > maxEntrySize) break
                        out.write(buf, 0, read)
                    }
                    val entryBytes = out.toByteArray()
                    when {
                        cleanName.equals("backup.json", ignoreCase = true) -> {
                            backupJsonText = String(entryBytes, Charsets.UTF_8)
                        }
                        cleanName.lowercase().endsWith(".json") && firstJsonFallback.isBlank() -> {
                            firstJsonFallback = String(entryBytes, Charsets.UTF_8)
                        }
                        cleanName.startsWith("photos/", ignoreCase = true) -> {
                            photos[cleanName] = entryBytes
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        val finalJson = backupJsonText.ifBlank { firstJsonFallback }
        if (finalJson.isBlank()) {
            throw IllegalArgumentException("Im ZIP-Archiv wurde keine backup.json gefunden.")
        }
        return ExtractedBackupPayload(
            jsonText = finalJson,
            photoFiles = photos,
            isZip = true
        )
    }

    fun readBackupPayloadFromUri(context: Context, uri: Uri): ExtractedBackupPayload {
        val rawBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalStateException("Sicherungsdatei konnte nicht geöffnet werden.")
        return readBackupPayloadFromBytes(rawBytes)
    }
}
