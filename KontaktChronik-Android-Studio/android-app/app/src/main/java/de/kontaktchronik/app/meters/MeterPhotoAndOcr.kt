package de.kontaktchronik.app.meters

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.util.Base64
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

data class OcrLineInput(
    val text: String,
    val heightPx: Int,
    val topPx: Int = 0
)

data class MeterOcrCandidate(
    val value: Double,
    val formatted: String,
    val score: Int,
    val reason: String
)

data class MeterOcrResult(
    val bestValue: Double?,
    val candidates: List<MeterOcrCandidate>,
    val rawText: String,
    val statusMessage: String,
    val detectedFeedInValue: Double? = null
)

object MeterPhotoStorage {
    private const val PHOTOS_DIR_NAME = "meter_photos"
    private const val MAX_STORED_DIM = 800
    private const val JPEG_QUALITY = 45

    private fun photosDir(context: Context): File {
        return File(context.filesDir, PHOTOS_DIR_NAME).apply {
            if (!exists()) mkdirs()
        }
    }

    fun createTempCameraUri(context: Context): Uri {
        val tempFile = File(context.cacheDir, "meter_cam_capture.jpg")
        return FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            tempFile
        )
    }

    private fun calculateInSampleSize(rawWidth: Int, rawHeight: Int, targetMaxDim: Int): Int {
        var inSampleSize = 1
        val maxSide = max(rawWidth, rawHeight)
        while ((maxSide / inSampleSize) > (targetMaxDim * 2)) {
            inSampleSize *= 2
        }
        return inSampleSize.coerceAtLeast(1)
    }

    private fun scaleBitmapToMaxDim(bmp: Bitmap, maxDim: Int): Bitmap {
        val w = bmp.width.coerceAtLeast(1)
        val h = bmp.height.coerceAtLeast(1)
        val maxSide = max(w, h)
        if (maxSide <= maxDim) return bmp
        val scale = maxDim.toFloat() / maxSide.toFloat()
        val newW = (w * scale).roundToInt().coerceAtLeast(1)
        val newH = (h * scale).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bmp, newW, newH, true)
    }

    private fun readExifRotationDegrees(context: Context, uri: Uri): Int {
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val exif = ExifInterface(stream)
                when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            } ?: 0
        }.getOrDefault(0)
    }

    fun decodeOrientedBitmap(context: Context, uri: Uri, maxDim: Int = 1600): Bitmap? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            val sampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDim)
            val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, opts)
            } ?: return null

            val rotation = readExifRotationDegrees(context, uri)
            val oriented = if (rotation != 0) {
                val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
                val rotBmp = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
                if (rotBmp !== decoded) decoded.recycle()
                rotBmp
            } else {
                decoded
            }

            val scaled = scaleBitmapToMaxDim(oriented, maxDim)
            if (scaled !== oriented) oriented.recycle()
            scaled
        }.getOrNull()
    }

    fun saveCompressedMeterPhoto(context: Context, bitmap: Bitmap): Pair<String, Int>? {
        return runCatching {
            val scaled = scaleBitmapToMaxDim(bitmap, MAX_STORED_DIM)
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            val bytes = out.toByteArray()
            if (scaled !== bitmap) scaled.recycle()

            val fileName = "meter_${System.currentTimeMillis()}_${(100..999).random()}.jpg"
            val file = File(photosDir(context), fileName)
            file.writeBytes(bytes)
            "$PHOTOS_DIR_NAME/$fileName" to bytes.size
        }.getOrNull()
    }

    fun resolvePhotoFile(context: Context, photoPath: String): File? {
        val clean = photoPath.trim()
        if (clean.isBlank()) return null
        val file = File(context.filesDir, clean)
        return if (file.exists() && file.isFile) file else null
    }

    fun getPhotoSizeBytes(context: Context, photoPath: String): Long {
        return resolvePhotoFile(context, photoPath)?.length() ?: 0L
    }

    fun loadBitmap(context: Context, photoPath: String): Bitmap? {
        val file = resolvePhotoFile(context, photoPath) ?: return null
        return runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
    }

    fun readPhotoBytes(context: Context, photoPath: String): ByteArray? {
        val file = resolvePhotoFile(context, photoPath) ?: return null
        return runCatching { file.readBytes() }.getOrNull()
    }

    fun readPhotoAsBase64(context: Context, photoPath: String): String {
        val bytes = readPhotoBytes(context, photoPath) ?: return ""
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    fun saveJpegBytesToPhotoFile(context: Context, rawBytes: ByteArray): String {
        if (rawBytes.isEmpty()) return ""
        return runCatching {
            val bytesToWrite = if (rawBytes.size > 140_000) {
                val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size)
                if (decoded != null) {
                    val scaled = scaleBitmapToMaxDim(decoded, MAX_STORED_DIM)
                    val out = ByteArrayOutputStream()
                    scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
                    if (scaled !== decoded) decoded.recycle()
                    scaled.recycle()
                    out.toByteArray()
                } else {
                    rawBytes
                }
            } else {
                rawBytes
            }
            val fileName = "meter_${System.currentTimeMillis()}_${(100..999).random()}.jpg"
            val file = File(photosDir(context), fileName)
            file.writeBytes(bytesToWrite)
            "$PHOTOS_DIR_NAME/$fileName"
        }.getOrDefault("")
    }

    fun saveBase64ToPhotoFile(context: Context, base64: String): String {
        val clean = base64.substringAfter("base64,", base64).trim()
        if (clean.isBlank()) return ""
        return runCatching {
            val rawBytes = Base64.decode(clean, Base64.DEFAULT)
            saveJpegBytesToPhotoFile(context, rawBytes)
        }.getOrDefault("")
    }

    fun deletePhotoFile(context: Context, photoPath: String) {
        runCatching {
            val file = resolvePhotoFile(context, photoPath)
            file?.delete()
        }
    }
}

object MeterOcrParser {
    private val OBIS_PRIMARY_REGEX = Regex("\\b1[.,]8[.,]0\\b")
    private val OBIS_SECONDARY_REGEX = Regex("\\b(?:1[.,]8[.,][12]|2[.,]8[.,]0)\\b")
    private val OBIS_ANY_REGEX = Regex("\\b[012][.,][0-9][.,][0-9]\\b")
    private val SPACED_DIGITS_REGEX = Regex("(?<!\\d)(?:\\d\\s+){3,}\\d(?!\\d)")
    private val TOKEN_REGEX = Regex("[0-9OoIl|SB][0-9OoIl|SB.,' ]{1,16}")
    private val NEG_UNIT_REGEX = Regex("(?:\\b(?:v|a|hz|w|imp|bar|mbar|q3|g4|g6|g10|nr|din|ce|ip|mid|bj|baujahr|typ|sn|no)\\b|°c|imp/kwh|u/kwh)", RegexOption.IGNORE_CASE)
    private val STROM_UNIT_REGEX = Regex("\\bkwh\\b", RegexOption.IGNORE_CASE)
    private val VOL_UNIT_REGEX = Regex("m[³3'\"]", RegexOption.IGNORE_CASE)

    private fun fixNumericLookalikes(token: String): Pair<String, Boolean> {
        var modified = false
        val sb = StringBuilder(token.length)
        for (ch in token) {
            val mapped = when (ch) {
                'O', 'o' -> { modified = true; '0' }
                'I', 'l', '|' -> { modified = true; '1' }
                'S' -> { modified = true; '5' }
                'B' -> { modified = true; '8' }
                else -> ch
            }
            sb.append(mapped)
        }
        return sb.toString() to modified
    }

    private fun isObisToken(token: String): Boolean {
        val compact = token.replace(" ", "")
        return compact.matches(Regex("[012][.,][0-9][.,][0-9]"))
    }

    private fun isLikelyMeterSerial(digitsOnly: String, meterNumberDigits: String): Boolean {
        if (meterNumberDigits.length < 5) return false
        return digitsOnly == meterNumberDigits ||
            (digitsOnly.length >= 6 && meterNumberDigits.contains(digitsOnly)) ||
            (meterNumberDigits.length >= 6 && digitsOnly.contains(meterNumberDigits))
    }

    fun parseCandidates(
        lines: List<OcrLineInput>,
        meterType: MeterType,
        previousValue: Double?,
        meterNumber: String = ""
    ): List<MeterOcrCandidate> {
        if (lines.isEmpty()) return emptyList()
        val maxLineHeight = lines.maxOfOrNull { it.heightPx }?.coerceAtLeast(1) ?: 1
        val meterNumberDigits = meterNumber.filter { it.isDigit() }
        val scoredByKey = mutableMapOf<Long, MeterOcrCandidate>()

        fun addCandidate(value: Double, score: Int, reasons: List<String>) {
            if (!value.isFinite() || value < 0.0 || value > 999_999_999.0) return
            val key = kotlin.math.round(value * 1000.0).toLong()
            val reasonText = reasons.distinct().take(2).joinToString(" • ").ifBlank { "Erkannt" }
            val existing = scoredByKey[key]
            if (existing == null || score > existing.score) {
                scoredByKey[key] = MeterOcrCandidate(
                    value = value,
                    formatted = formatInputNumberDe(value),
                    score = score,
                    reason = reasonText
                )
            }
        }

        lines.forEachIndexed { idx, line ->
            val rawLine = line.text.trim()
            if (rawLine.isBlank()) return@forEachIndexed
            val prevLineText = lines.getOrNull(idx - 1)?.text.orEmpty()

            val collapsedLine = SPACED_DIGITS_REGEX.replace(rawLine) { m ->
                m.value.replace(Regex("\\s+"), "")
            }

            val hasObisPrimary = OBIS_PRIMARY_REGEX.containsMatchIn(rawLine) || OBIS_PRIMARY_REGEX.containsMatchIn(prevLineText)
            val hasObisSecondary = OBIS_SECONDARY_REGEX.containsMatchIn(rawLine)
            val hasStromUnit = STROM_UNIT_REGEX.containsMatchIn(rawLine)
            val hasVolUnit = VOL_UNIT_REGEX.containsMatchIn(rawLine)
            val heightBonus = ((line.heightPx.toDouble() / maxLineHeight.toDouble()) * 35.0).roundToInt()

            val rawWithoutObis = OBIS_ANY_REGEX.replace(collapsedLine, "   ")
            val matches = TOKEN_REGEX.findAll(rawWithoutObis).toList()
            for (m in matches) {
                val rawTok = m.value.trim().trim('.', ',', '\'')
                if (rawTok.isBlank()) continue

                // Nur überwiegend numerische Tokens zulassen
                val digitCount = rawTok.count { it.isDigit() }
                val alphaCount = rawTok.count { it.isLetter() }
                if (digitCount < 2 || alphaCount > 2 || alphaCount >= digitCount) continue

                val (fixedTok, hadLookalikeFix) = fixNumericLookalikes(rawTok)
                if (isObisToken(fixedTok)) continue

                val parsedVal = parseGermanDecimal(fixedTok) ?: continue
                val intPartDigits = fixedTok
                    .replace(" ", "")
                    .substringBefore(',')
                    .let { if (it.count { c -> c == '.' } > 1) it.replace(".", "") else it.substringBefore('.') }
                    .filter { it.isDigit() }
                val allDigits = fixedTok.filter { it.isDigit() }

                // Zu lange Barcodes / Seriennummern ignorieren
                if (intPartDigits.length > 9 || allDigits.length < 2) continue

                val hasExplicitDecimal = fixedTok.contains(',') ||
                    (fixedTok.contains('.') && fixedTok.count { it == '.' } == 1 && fixedTok.substringAfter('.').length in 1..3)

                var score = 20 + heightBonus
                val reasons = mutableListOf<String>()

                if (!hadLookalikeFix) {
                    score += 8
                } else {
                    score -= 6
                }

                if (meterType == MeterType.STROM) {
                    if (hasObisPrimary) { score += 80; reasons += "OBIS 1.8.0" }
                    else if (hasObisSecondary) { score += 45; reasons += "OBIS" }
                    if (hasStromUnit) { score += 40; reasons += "kWh" }
                } else {
                    if (hasVolUnit) { score += 40; reasons += "m³" }
                }

                if (intPartDigits.length in 4..7) {
                    score += 15
                    if (reasons.isEmpty() && line.heightPx >= maxLineHeight * 0.72) {
                        reasons += "Großes Display"
                    }
                } else if (intPartDigits.length <= 2 && !hasExplicitDecimal) {
                    score -= 25
                }

                // Kontext-Check für technische Nebenwerte
                val ctxStart = (m.range.first - 14).coerceAtLeast(0)
                val ctxEnd = (m.range.last + 14).coerceAtMost(rawWithoutObis.length)
                val localCtx = rawWithoutObis.substring(ctxStart, ctxEnd)
                if (NEG_UNIT_REGEX.containsMatchIn(localCtx)) {
                    score -= 55
                }

                // Zählernummer ausschließen
                if (isLikelyMeterSerial(allDigits, meterNumberDigits)) {
                    score -= 120
                }

                // Jahreszahl-Strafe (z.B. 2024, 2026) sofern nicht im Bereich des Vorstands
                val isYear = !hasExplicitDecimal && intPartDigits.length == 4 &&
                    parsedVal in 1990.0..2035.0 &&
                    (previousValue == null || parsedVal < previousValue * 0.8 || parsedVal > previousValue + 5000.0)
                if (isYear) {
                    score -= 45
                }

                // Plausibilität anhand des letzten gespeicherten Zählerstands
                if (previousValue != null && previousValue >= 0.0) {
                    val maxExpectedJump = max(5000.0, previousValue * 0.6)
                    if (parsedVal >= previousValue && parsedVal <= previousValue + maxExpectedJump) {
                        score += 50
                        reasons += "Plausibel"
                        if (parsedVal <= previousValue + 2000.0) {
                            score += 25
                        }
                    } else if (parsedVal < previousValue && abs(parsedVal - previousValue) > 0.01) {
                        score -= 20
                    }
                }

                addCandidate(parsedVal, score, reasons)

                // Typischer Rollenzähler-Fall: rote Nachkommastellen ohne Komma mitgelesen
                if (!hasExplicitDecimal && previousValue != null && previousValue >= 10.0 && intPartDigits.length in 5..8) {
                    val maxExpectedJump = max(5000.0, previousValue * 0.6)
                    for (div in listOf(10.0, 100.0)) {
                        val shifted = parsedVal / div
                        if (shifted >= previousValue && shifted <= previousValue + maxExpectedJump) {
                            val shiftBonus = if (shifted <= previousValue + 2000.0) 80 else 58
                            addCandidate(
                                shifted,
                                20 + heightBonus + shiftBonus,
                                listOf("Nachkomma korrigiert", "Plausibel")
                            )
                        }
                    }
                }
            }
        }

        return scoredByKey.values
            .filter { it.score >= 5 }
            .sortedByDescending { it.score }
            .take(5)
    }

    fun extractObisFeedIn(rawText: String): Double? {
        val lines = rawText.split(Regex("\\r?\\n")).map { it.trim() }.filter { it.isNotBlank() }
        val obisFeedInRe = Regex("\\b2[.,]8[.,][01]\\b")
        for (i in lines.indices) {
            val line = lines[i]
            val prevLine = if (i > 0) lines[i - 1] else ""
            if (!obisFeedInRe.containsMatchIn(line) && !obisFeedInRe.containsMatchIn(prevLine)) continue
            val collapsed = line.replace(SPACED_DIGITS_REGEX) { it.value.replace(Regex("\\s+"), "") }
            val withoutObis = collapsed.replace(OBIS_ANY_REGEX, "   ")
            for (match in TOKEN_REGEX.findAll(withoutObis)) {
                val rawTok = match.value.trim().trim('.', ',', '\'')
                if (rawTok.isBlank()) continue
                val digitCount = rawTok.count { it.isDigit() }
                val alphaCount = rawTok.count { it.isLetter() }
                if (digitCount < 2 || alphaCount > 2 || alphaCount >= digitCount) continue
                val (fixedTok, _) = fixNumericLookalikes(rawTok)
                if (isObisToken(fixedTok)) continue
                val parsed = parseGermanDecimal(fixedTok) ?: continue
                if (parsed.isFinite() && parsed >= 0.0 && parsed <= 999_999_999.0) {
                    return parsed
                }
            }
        }
        return null
    }
}

object MeterOcrEngine {
    suspend fun recognizeMeterFromBitmap(
        bitmap: Bitmap,
        meterType: MeterType,
        previousValue: Double?,
        meterNumber: String = ""
    ): MeterOcrResult = suspendCancellableCoroutine { cont ->
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val inputImage = InputImage.fromBitmap(bitmap, 0)
        recognizer.process(inputImage)
            .addOnSuccessListener { visionText ->
                val rawText = visionText.text.orEmpty().trim()
                val lines = mutableListOf<OcrLineInput>()
                for (block in visionText.textBlocks) {
                    for (line in block.lines) {
                        val box = line.boundingBox
                        lines += OcrLineInput(
                            text = line.text.orEmpty(),
                            heightPx = box?.height() ?: 16,
                            topPx = box?.top ?: 0
                        )
                    }
                }
                val candidates = MeterOcrParser.parseCandidates(
                    lines = lines,
                    meterType = meterType,
                    previousValue = previousValue,
                    meterNumber = meterNumber
                )
                val detectedFeedIn = if (meterType == MeterType.STROM) {
                    MeterOcrParser.extractObisFeedIn(rawText)
                } else null
                val best = candidates.firstOrNull()
                val status = when {
                    best != null -> "✅ Stand erkannt: ${best.formatted} ${meterType.defaultUnit}" +
                        (if (detectedFeedIn != null) " • ☀️ ${formatInputNumberDe(detectedFeedIn)}" else "") +
                        " (bitte kurz prüfen)"
                    rawText.isNotBlank() -> "ℹ️ Text erkannt, aber keine eindeutige Zahl gefunden – bitte manuell eingeben"
                    else -> "⚠️ Kein Text erkannt – bitte näher / heller fotografieren oder manuell eingeben"
                }
                if (cont.isActive) {
                    cont.resume(
                        MeterOcrResult(
                            bestValue = best?.value,
                            candidates = candidates,
                            rawText = rawText,
                            statusMessage = status,
                            detectedFeedInValue = detectedFeedIn
                        )
                    )
                }
            }
            .addOnFailureListener { err ->
                if (cont.isActive) {
                    cont.resume(
                        MeterOcrResult(
                            bestValue = null,
                            candidates = emptyList(),
                            rawText = "",
                            statusMessage = "⚠️ Texterkennung nicht verfügbar (${err.localizedMessage ?: "Fehler"}) – bitte manuell eingeben"
                        )
                    )
                }
            }
    }
}
