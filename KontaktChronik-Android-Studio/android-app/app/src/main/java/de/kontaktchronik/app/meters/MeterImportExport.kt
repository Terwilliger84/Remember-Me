package de.kontaktchronik.app.meters

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.Charset
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.util.zip.ZipInputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow

enum class PlausibilitySeverity {
    OK,
    INFO,
    WARNING,
    ERROR
}

enum class PlausibilityKind {
    DUPLICATE,
    SAME_DATE_CONFLICT,
    DIGIT_SWAP,
    DECIMAL_SHIFT,
    BACKWARDS,
    SPIKE,
    FUTURE_DATE
}

data class PlausibilityIssue(
    val kind: PlausibilityKind,
    val severity: PlausibilitySeverity,
    val message: String,
    val suggestedValue: Double? = null,
    val suggestedActionLabel: String? = null
)

data class ImportCandidateRow(
    val localId: Int,
    val meterType: String,
    val dateIso: String,
    val timeHm: String = "",
    val value: Double,
    val remarks: List<String> = emptyList(),
    val isMeterReset: Boolean = false,
    val selected: Boolean = true,
    val existingReadingId: Long? = null,
    val sourceInfo: String = "",
    val issues: List<PlausibilityIssue> = emptyList(),
    val feedInValue: Double? = null,
    val plausibilityIgnored: Boolean = false
)

data class MeterImportParseResult(
    val rows: List<ImportCandidateRow>,
    val skippedLines: List<String>,
    val detectedFormat: String
)

object MeterCsvExporter {
    private fun escapeCsvCell(raw: String): String {
        val clean = raw.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ')
        return if (clean.contains(';') || clean.contains('"')) {
            "\"" + clean.replace("\"", "\"\"") + "\""
        } else {
            clean
        }
    }

    fun buildGermanCsv(
        readings: List<MeterReadingEntity>,
        configs: Map<String, MeterConfig>
    ): String {
        val sb = StringBuilder()
        sb.append('\uFEFF')
        sb.append("Datum;Uhrzeit;Zählerart;Zählerstand;Einheit;Rückspeisung;Zählerwechsel;Bemerkungen\r\n")
        val sorted = readings.sortedWith(
            compareBy<MeterReadingEntity> { it.dateIso }
                .thenBy { it.meterType }
                .thenBy { it.createdAtEpochMs }
        )
        sorted.forEach { r ->
            val mt = MeterType.fromId(r.meterType)
            val cfg = configs[mt.id] ?: MeterConfig(meterType = mt.id, unit = mt.defaultUnit)
            val remarks = allRemarksForReading(r).joinToString(" | ")
            val feedInStr = if (mt == MeterType.STROM && r.feedInValue != null) formatInputNumberDe(r.feedInValue) else ""
            val cols = listOf(
                formatMeterDateDe(r.dateIso),
                r.timeHm,
                mt.label,
                formatInputNumberDe(r.value),
                cfg.effectiveUnit(),
                feedInStr,
                if (readingHasResetFlag(r)) "Ja" else "Nein",
                remarks
            )
            sb.append(cols.joinToString(";") { escapeCsvCell(it) })
            sb.append("\r\n")
        }
        return sb.toString()
    }

    fun shareCsvFile(
        context: Context,
        readings: List<MeterReadingEntity>,
        configs: Map<String, MeterConfig>
    ): Result<String> = runCatching {
        val dateStr = formatMeterDateDe(LocalDate.now().toString())
        val fileName = "Remember-Me-Zaehlerstaende-$dateStr.csv"
        val file = File(context.cacheDir, fileName)
        file.writeText(buildGermanCsv(readings, configs), Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_SUBJECT, "Remember Me – Zählerstände ($dateStr)")
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Zählerstände als CSV exportieren"))
        fileName
    }
}

object MeterPlausibilityChecker {
    private fun dailyCeiling(meterType: MeterType): Double = when (meterType) {
        MeterType.STROM -> 500.0
        MeterType.GAS -> 200.0
        MeterType.WASSER -> 30.0
    }

    private fun median(values: List<Double>): Double? {
        if (values.isEmpty()) return null
        val s = values.sorted()
        val mid = s.size / 2
        return if (s.size % 2 == 1) s[mid] else (s[mid - 1] + s[mid]) / 2.0
    }

    private data class TimelineNode(
        val key: String,
        val candidateLocalId: Int?,
        val existingId: Long?,
        val meterType: String,
        val dateIso: String,
        val date: LocalDate?,
        val value: Double,
        val isReset: Boolean
    )

    private fun valueToDigitTemplate(value: Double): Pair<String, Int> {
        val rounded = kotlin.math.round(value * 1000.0) / 1000.0
        val str = if (abs(rounded - rounded.toLong().toDouble()) < 1e-9) {
            rounded.toLong().toString()
        } else {
            "%.3f".format(java.util.Locale.US, rounded).trimEnd('0').trimEnd('.')
        }
        val dotIdx = str.indexOf('.')
        val decimals = if (dotIdx >= 0) str.length - dotIdx - 1 else 0
        return str.replace(".", "") to decimals
    }

    private fun parseFromDigitTemplate(digits: String, decimals: Int): Double? {
        if (digits.isBlank()) return null
        return if (decimals <= 0) {
            digits.toDoubleOrNull()
        } else {
            if (digits.length <= decimals) {
                ("0." + digits.padStart(decimals, '0')).toDoubleOrNull()
            } else {
                val splitAt = digits.length - decimals
                (digits.substring(0, splitAt) + "." + digits.substring(splitAt)).toDoubleOrNull()
            }
        }
    }

    private fun findBestDigitSwap(
        currentValue: Double,
        prevValue: Double?,
        nextValue: Double?,
        expectedValue: Double?,
        medianDaily: Double?,
        daysFromPrev: Long
    ): Double? {
        if (currentValue < 10.0 || expectedValue == null) return null
        val (digits, decimals) = valueToDigitTemplate(currentValue)
        if (digits.length < 3 || digits.length > 10) return null

        val spanTol = if (prevValue != null && nextValue != null && nextValue > prevValue) {
            max(15.0, (nextValue - prevValue) * 0.35)
        } else {
            val rateTol = if (medianDaily != null) medianDaily * max(1L, daysFromPrev) * 2.2 else 0.0
            max(15.0, max(rateTol, abs(expectedValue) * 0.08))
        }

        val currentErr = abs(currentValue - expectedValue)

        fun isMonotonicAndBetter(cand: Double): Boolean {
            if (!cand.isFinite() || cand < 0.0 || abs(cand - currentValue) < 1e-6) return false
            if (prevValue != null && cand < prevValue - 0.001) return false
            if (nextValue != null && cand > nextValue + 0.001) return false
            val err = abs(cand - expectedValue)
            return err <= spanTol && err < currentErr * 0.65
        }

        val adjacentMatches = mutableListOf<Pair<Double, Double>>()
        for (i in 0 until digits.length - 1) {
            if (digits[i] == digits[i + 1]) continue
            val chars = digits.toCharArray()
            val tmp = chars[i]
            chars[i] = chars[i + 1]
            chars[i + 1] = tmp
            val cand = parseFromDigitTemplate(String(chars), decimals) ?: continue
            if (isMonotonicAndBetter(cand)) {
                adjacentMatches += cand to abs(cand - expectedValue)
            }
        }
        if (adjacentMatches.isNotEmpty()) {
            return adjacentMatches.minByOrNull { it.second }?.first
        }

        val anySwapMatches = mutableListOf<Pair<Double, Double>>()
        for (i in 0 until digits.length - 1) {
            for (j in i + 2 until digits.length) {
                if (digits[i] == digits[j]) continue
                val chars = digits.toCharArray()
                val tmp = chars[i]
                chars[i] = chars[j]
                chars[j] = tmp
                val cand = parseFromDigitTemplate(String(chars), decimals) ?: continue
                if (isMonotonicAndBetter(cand)) {
                    anySwapMatches += cand to abs(cand - expectedValue)
                }
            }
        }
        return anySwapMatches.minByOrNull { it.second }?.first
    }

    private fun findBestDecimalShift(
        currentValue: Double,
        prevValue: Double?,
        nextValue: Double?,
        expectedValue: Double?,
        medianDaily: Double?,
        daysFromPrev: Long
    ): Double? {
        if (currentValue <= 0.0 || expectedValue == null) return null
        val tol = if (prevValue != null && nextValue != null && nextValue > prevValue) {
            max(15.0, (nextValue - prevValue) * 0.45)
        } else {
            val rateTol = if (medianDaily != null) medianDaily * max(1L, daysFromPrev) * 2.5 else 0.0
            max(15.0, max(rateTol, abs(expectedValue) * 0.15))
        }
        val currentErr = abs(currentValue - expectedValue)
        val factors = listOf(0.1, 0.01, 0.001, 10.0, 100.0)
        return factors
            .map { currentValue * it }
            .filter { cand ->
                cand.isFinite() && cand >= 0.0 &&
                    (prevValue == null || cand >= prevValue - 0.001) &&
                    (nextValue == null || cand <= nextValue + 0.001) &&
                    abs(cand - expectedValue) <= tol &&
                    abs(cand - expectedValue) < currentErr * 0.35
            }
            .minByOrNull { abs(it - expectedValue) }
    }

    fun evaluate(
        candidates: List<ImportCandidateRow>,
        existingReadings: List<MeterReadingEntity>,
        today: LocalDate = LocalDate.now()
    ): List<ImportCandidateRow> {
        if (candidates.isEmpty()) return emptyList()
        val replacedExistingIds = candidates.mapNotNull { it.existingReadingId }.toSet()
        val ignoredLocalIds = candidates.filter { it.plausibilityIgnored }.map { it.localId }.toSet()
        val byMeter = mutableMapOf<String, MutableList<TimelineNode>>()

        existingReadings.forEach { r ->
            if (replacedExistingIds.contains(r.id)) return@forEach
            val mtId = MeterType.fromId(r.meterType).id
            byMeter.getOrPut(mtId) { mutableListOf() }.add(
                TimelineNode(
                    key = "db_${r.id}",
                    candidateLocalId = null,
                    existingId = r.id,
                    meterType = mtId,
                    dateIso = r.dateIso,
                    date = runCatching { LocalDate.parse(r.dateIso) }.getOrNull(),
                    value = r.value,
                    isReset = readingHasResetFlag(r)
                )
            )
        }

        candidates.forEach { c ->
            if (!c.selected) return@forEach
            val mtId = MeterType.fromId(c.meterType).id
            byMeter.getOrPut(mtId) { mutableListOf() }.add(
                TimelineNode(
                    key = "cand_${c.localId}",
                    candidateLocalId = c.localId,
                    existingId = c.existingReadingId,
                    meterType = mtId,
                    dateIso = c.dateIso,
                    date = runCatching { LocalDate.parse(c.dateIso) }.getOrNull(),
                    value = c.value,
                    isReset = c.isMeterReset || c.remarks.any { it.equals("Zählerwechsel", ignoreCase = true) }
                )
            )
        }

        val issuesByLocalId = mutableMapOf<Int, MutableList<PlausibilityIssue>>()

        byMeter.forEach { (mtId, nodeList) ->
            val mt = MeterType.fromId(mtId)
            val sorted = nodeList.sortedWith(compareBy<TimelineNode> { it.dateIso }.thenBy { it.key })

            // Robuster Median des Tagesverbrauchs
            val rates = mutableListOf<Double>()
            for (i in 1 until sorted.size) {
                val p = sorted[i - 1]
                val cur = sorted[i]
                if (cur.isReset || p.date == null || cur.date == null) continue
                val days = ChronoUnit.DAYS.between(p.date, cur.date)
                val delta = cur.value - p.value
                if (days >= 1L && delta >= 0.0 && delta / days <= dailyCeiling(mt)) {
                    rates += delta / days.toDouble()
                }
            }
            val medDaily = median(rates)

            // Schneller Check auf Duplikate & gleiche Daten gegen DB + andere Zeilen
            val allNodesByDate = mutableMapOf<String, MutableList<TimelineNode>>()
            sorted.forEach { n -> allNodesByDate.getOrPut(n.dateIso) { mutableListOf() }.add(n) }

            for (i in sorted.indices) {
                val cur = sorted[i]
                val localId = cur.candidateLocalId ?: continue
                if (ignoredLocalIds.contains(localId)) continue
                val list = issuesByLocalId.getOrPut(localId) { mutableListOf() }

                // Zukunftsdatum
                if (cur.date != null && cur.date.isAfter(today)) {
                    list += PlausibilityIssue(
                        kind = PlausibilityKind.FUTURE_DATE,
                        severity = PlausibilitySeverity.WARNING,
                        message = "Datum liegt in der Zukunft (${formatMeterDateDe(cur.dateIso)})."
                    )
                }

                // Gleicher Tag
                val sameDateOthers = allNodesByDate[cur.dateIso].orEmpty().filter { it.key != cur.key }
                if (sameDateOthers.any { abs(it.value - cur.value) < 0.01 }) {
                    list += PlausibilityIssue(
                        kind = PlausibilityKind.DUPLICATE,
                        severity = PlausibilitySeverity.INFO,
                        message = "Doppelter Eintrag für ${formatMeterDateDe(cur.dateIso)} (${formatMeterNumberDe(cur.value)})."
                    )
                } else if (sameDateOthers.isNotEmpty()) {
                    val other = sameDateOthers.first()
                    list += PlausibilityIssue(
                        kind = PlausibilityKind.SAME_DATE_CONFLICT,
                        severity = PlausibilitySeverity.WARNING,
                        message = "Abweichender Stand am selben Tag (${formatMeterNumberDe(other.value)})."
                    )
                }

                if (cur.isReset) continue

                val prev = sorted.getOrNull(i - 1)?.takeIf { it.dateIso != cur.dateIso }
                    ?: (i - 1 downTo 0).map { sorted[it] }.firstOrNull { it.dateIso < cur.dateIso }
                val next = sorted.getOrNull(i + 1)?.takeIf { it.dateIso != cur.dateIso && !it.isReset }
                    ?: (i + 1 until sorted.size).map { sorted[it] }.firstOrNull { it.dateIso > cur.dateIso && !it.isReset }

                val daysFromPrev = if (prev?.date != null && cur.date != null) ChronoUnit.DAYS.between(prev.date, cur.date) else 0L
                val totalSpanDays = if (prev?.date != null && next?.date != null) ChronoUnit.DAYS.between(prev.date, next.date) else 0L

                val expectedValue: Double? = when {
                    prev != null && next != null && next.value >= prev.value && totalSpanDays > 0L && daysFromPrev > 0L -> {
                        prev.value + (next.value - prev.value) * (daysFromPrev.toDouble() / totalSpanDays.toDouble())
                    }
                    prev != null && medDaily != null && daysFromPrev > 0L -> {
                        prev.value + medDaily * daysFromPrev.toDouble()
                    }
                    next != null && medDaily != null && cur.date != null && next.date != null -> {
                        val daysToNext = ChronoUnit.DAYS.between(cur.date, next.date)
                        if (daysToNext > 0L) (next.value - medDaily * daysToNext.toDouble()).coerceAtLeast(0.0) else null
                    }
                    else -> null
                }

                val isBackwards = prev != null && cur.value < prev.value - 0.001
                val isAboveNext = next != null && cur.value > next.value + 0.001
                val deltaFromPrev = if (prev != null) cur.value - prev.value else 0.0
                val dailyRate = if (prev != null && daysFromPrev >= 1L) deltaFromPrev / daysFromPrev.toDouble() else 0.0
                val isSpike = prev != null && daysFromPrev >= 5L && deltaFromPrev > 5.0 && (
                    (medDaily != null && medDaily > 0.01 && dailyRate > medDaily * 3.0) ||
                        dailyRate > dailyCeiling(mt)
                    )

                if (isBackwards || isAboveNext || isSpike) {
                    val swap = findBestDigitSwap(
                        currentValue = cur.value,
                        prevValue = prev?.value,
                        nextValue = next?.value,
                        expectedValue = expectedValue,
                        medianDaily = medDaily,
                        daysFromPrev = daysFromPrev
                    )
                    if (swap != null) {
                        val fmtSwap = formatMeterNumberDe(swap, 2)
                        list += PlausibilityIssue(
                            kind = PlausibilityKind.DIGIT_SWAP,
                            severity = PlausibilitySeverity.WARNING,
                            message = "Möglicher Zahlendreher! Statt ${formatMeterNumberDe(cur.value, 2)} wäre $fmtSwap plausibel.",
                            suggestedValue = swap,
                            suggestedActionLabel = "✨ $fmtSwap übernehmen"
                        )
                        continue
                    }

                    val shift = findBestDecimalShift(
                        currentValue = cur.value,
                        prevValue = prev?.value,
                        nextValue = next?.value,
                        expectedValue = expectedValue,
                        medianDaily = medDaily,
                        daysFromPrev = daysFromPrev
                    )
                    if (shift != null) {
                        val fmtShift = formatMeterNumberDe(shift, 2)
                        list += PlausibilityIssue(
                            kind = PlausibilityKind.DECIMAL_SHIFT,
                            severity = PlausibilitySeverity.WARNING,
                            message = "Möglicher Kommafehler! Statt ${formatMeterNumberDe(cur.value, 2)} wäre $fmtShift plausibel.",
                            suggestedValue = shift,
                            suggestedActionLabel = "✨ $fmtShift übernehmen"
                        )
                        continue
                    }

                    if (isBackwards) {
                        list += PlausibilityIssue(
                            kind = PlausibilityKind.BACKWARDS,
                            severity = PlausibilitySeverity.WARNING,
                            message = "Stand kleiner als vorher (${formatMeterNumberDe(prev!!.value, 2)} am ${formatMeterDateDe(prev.dateIso)}). Tippfehler oder Zählerwechsel?"
                        )
                    } else if (isAboveNext) {
                        list += PlausibilityIssue(
                            kind = PlausibilityKind.SPIKE,
                            severity = PlausibilitySeverity.WARNING,
                            message = "Stand höher als späterer Eintrag (${formatMeterNumberDe(next!!.value, 2)} am ${formatMeterDateDe(next.dateIso)})."
                        )
                    } else if (isSpike) {
                        val typTxt = medDaily?.let { " vs. typisch ${formatMeterNumberDe(it, 2)}/T" }.orEmpty()
                        list += PlausibilityIssue(
                            kind = PlausibilityKind.SPIKE,
                            severity = PlausibilitySeverity.WARNING,
                            message = "Ungewöhnlich hoher Verbrauch (Ø ${formatMeterNumberDe(dailyRate, 2)}/T$typTxt)."
                        )
                    }
                }
            }
        }

        // Unselektierte Kandidaten zumindest auf exaktes DB-Duplikat prüfen
        candidates.forEach { c ->
            if (c.selected || c.plausibilityIgnored) return@forEach
            val mtId = MeterType.fromId(c.meterType).id
            val isDbDup = existingReadings.any {
                it.id != c.existingReadingId &&
                    MeterType.fromId(it.meterType).id == mtId &&
                    it.dateIso == c.dateIso &&
                    abs(it.value - c.value) < 0.01
            }
            if (isDbDup) {
                issuesByLocalId[c.localId] = mutableListOf(
                    PlausibilityIssue(
                        kind = PlausibilityKind.DUPLICATE,
                        severity = PlausibilitySeverity.INFO,
                        message = "Bereits gespeichert (${formatMeterDateDe(c.dateIso)})."
                    )
                )
            }
        }

        return candidates.map { c ->
            c.copy(issues = if (c.plausibilityIgnored) emptyList() else issuesByLocalId[c.localId].orEmpty())
        }
    }

    fun evaluateExisting(existingReadings: List<MeterReadingEntity>): List<ImportCandidateRow> {
        val asCandidates = existingReadings.mapIndexed { idx, r ->
            ImportCandidateRow(
                localId = idx + 1,
                meterType = MeterType.fromId(r.meterType).id,
                dateIso = r.dateIso,
                timeHm = r.timeHm,
                value = r.value,
                remarks = allRemarksForReading(r),
                isMeterReset = readingHasResetFlag(r),
                selected = true,
                existingReadingId = r.id,
                feedInValue = r.feedInValue,
                plausibilityIgnored = r.plausibilityIgnored
            )
        }
        return evaluate(asCandidates, existingReadings)
    }
}

object MeterFileImporter {
    private val EXCEL_EPOCH = LocalDate.of(1899, 12, 30)

    fun parseFlexibleDateToIso(raw: String): Pair<String, String>? {
        val clean = raw.trim().trim('"')
        if (clean.isBlank()) return null

        // Uhrzeit extrahieren falls vorhanden
        var timeHm = ""
        val timeMatch = Regex("\\b([01]?\\d|2[0-3]):([0-5]\\d)\\b").find(clean)
        if (timeMatch != null) {
            timeHm = "%02d:%02d".format(timeMatch.groupValues[1].toInt(), timeMatch.groupValues[2].toInt())
        }

        val datePart = clean.substringBefore('T').substringBefore(' ').trim()

        // Excel-Seriennummer (z.B. 45292 -> 2024-01-01)
        val asNum = datePart.replace(',', '.').toDoubleOrNull()
        if (asNum != null && asNum in 25000.0..75000.0 && !datePart.contains('.') && !datePart.contains('-') && !datePart.contains('/')) {
            val d = EXCEL_EPOCH.plusDays(asNum.toLong())
            return d.toString() to timeHm
        }

        fun safeDate(y: Int, m: Int, d: Int): String? {
            if (y !in 1950..2100 || m !in 1..12) return null
            val maxD = YearMonth.of(y, m).lengthOfMonth()
            if (d !in 1..maxD) return null
            return LocalDate.of(y, m, d).toString()
        }

        fun resolveYy(yy: Int): Int {
            val cur = LocalDate.now().year % 100
            return if (yy <= cur + 2) 2000 + yy else 1900 + yy
        }

        // DD.MM.YYYY / D.M.YY / MM.YYYY
        if (datePart.contains('.')) {
            val parts = datePart.split('.').map { it.trim() }.filter { it.isNotEmpty() }
            if (parts.size == 3) {
                val p0 = parts[0].toIntOrNull() ?: return null
                val p1 = parts[1].toIntOrNull() ?: return null
                val yRaw = parts[2].filter { it.isDigit() }
                val y = when (yRaw.length) {
                    2 -> resolveYy(yRaw.toIntOrNull() ?: return null)
                    4 -> yRaw.toIntOrNull() ?: return null
                    else -> return null
                }
                return safeDate(y, p1, p0)?.let { it to timeHm }
            } else if (parts.size == 2 && parts[1].length == 4) {
                val m = parts[0].toIntOrNull() ?: return null
                val y = parts[1].toIntOrNull() ?: return null
                return safeDate(y, m, 1)?.let { it to timeHm }
            }
        }

        // YYYY-MM-DD / DD-MM-YYYY
        if (datePart.contains('-')) {
            val parts = datePart.split('-').map { it.trim() }
            if (parts.size == 3) {
                val p0 = parts[0].toIntOrNull() ?: return null
                val p1 = parts[1].toIntOrNull() ?: return null
                val p2 = parts[2].toIntOrNull() ?: return null
                return if (parts[0].length == 4) {
                    safeDate(p0, p1, p2)?.let { it to timeHm }
                } else {
                    val y = if (parts[2].length == 2) resolveYy(p2) else p2
                    safeDate(y, p1, p0)?.let { it to timeHm }
                }
            }
        }

        // YYYY/MM/DD / DD/MM/YYYY
        if (datePart.contains('/')) {
            val parts = datePart.split('/').map { it.trim() }
            if (parts.size == 3) {
                val p0 = parts[0].toIntOrNull() ?: return null
                val p1 = parts[1].toIntOrNull() ?: return null
                val p2 = parts[2].toIntOrNull() ?: return null
                return if (parts[0].length == 4) {
                    safeDate(p0, p1, p2)?.let { it to timeHm }
                } else {
                    val y = if (parts[2].length == 2) resolveYy(p2) else p2
                    safeDate(y, p1, p0)?.let { it to timeHm }
                }
            } else if (parts.size == 2 && parts[1].length == 4) {
                val m = parts[0].toIntOrNull() ?: return null
                val y = parts[1].toIntOrNull() ?: return null
                return safeDate(y, m, 1)?.let { it to timeHm }
            }
        }
        return null
    }

    private fun isFeedInColumnHeader(raw: String): Boolean {
        val lower = raw.lowercase()
        return lower.contains("rückspeis") ||
            lower.contains("rueckspeis") ||
            lower.contains("einspeis") ||
            lower.contains("feed-in") ||
            lower.contains("feedin") ||
            lower.contains("feed_in") ||
            lower.contains("2.8.0") ||
            lower.contains("2,8,0") ||
            lower.contains("netzeinspeis") ||
            lower.contains("pv-einspeis")
    }

    private fun detectMeterTypeFromText(raw: String): String? {
        if (isFeedInColumnHeader(raw)) return null
        val lower = raw.lowercase()
        return when {
            lower.contains("strom") || lower.contains("elektro") || lower.contains("kwh") || lower.contains("power") || lower.contains("elec") -> MeterType.STROM.id
            lower.contains("gas") || lower.contains("heiz") -> MeterType.GAS.id
            lower.contains("wasser") || lower.contains("water") || lower.contains("kaltwasser") || lower.contains("warmwasser") -> MeterType.WASSER.id
            else -> null
        }
    }

    private fun splitRemarksCell(raw: String): List<String> {
        return raw.split(Regex("[|•]"))
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase() }
    }

    private fun isTruthyReset(raw: String): Boolean {
        val low = raw.trim().lowercase()
        return low == "ja" || low == "true" || low == "1" || low == "x" || low == "wechsel" || low == "yes"
    }

    private fun decodeTextWithFallback(bytes: ByteArray): String {
        val utf8 = String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")
        return if (utf8.contains('\uFFFD')) {
            runCatching { String(bytes, Charset.forName("windows-1252")) }.getOrDefault(utf8)
        } else {
            utf8
        }
    }

    private fun detectCsvDelimiter(lines: List<String>): Char {
        val sample = lines.take(10)
        val candidates = listOf(';', '\t', ',', '|')
        var best = ';'
        var bestScore = -1
        for (delim in candidates) {
            val counts = sample.map { line -> line.count { it == delim } }
            val sum = counts.sum()
            if (sum <= 0) continue
            val nonZeroLines = counts.count { it > 0 }
            val score = sum + nonZeroLines * 5
            if (score > bestScore) {
                bestScore = score
                best = delim
            }
        }
        return best
    }

    private fun parseDelimitedLine(line: String, delim: Char): List<String> {
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '"' -> {
                    if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                        sb.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                ch == delim && !inQuotes -> {
                    out += sb.toString().trim()
                    sb.setLength(0)
                }
                else -> sb.append(ch)
            }
            i++
        }
        out += sb.toString().trim()
        return out
    }

    private fun parseTableRows(
        rows: List<List<String>>,
        sheetOrFileHint: String,
        defaultMeterType: String,
        nextLocalIdStart: Int
    ): Pair<List<ImportCandidateRow>, List<String>> {
        val nonEmpty = rows.filter { row -> row.any { it.isNotBlank() } }
        if (nonEmpty.isEmpty()) return emptyList<ImportCandidateRow>() to emptyList()

        val firstRow = nonEmpty.first()
        val firstCellDate = firstRow.getOrNull(0)?.let { parseFlexibleDateToIso(it) }
        val looksLikeHeader = firstCellDate == null && firstRow.any { cell ->
            val low = cell.lowercase()
            low.contains("datum") || low.contains("date") || low.contains("stand") ||
                low.contains("wert") || low.contains("strom") || low.contains("gas") ||
                low.contains("wasser") || low.contains("bemerk") || low.contains("notiz") ||
                low.contains("art") || low.contains("zähler")
        }

        val header = if (looksLikeHeader) firstRow else emptyList()
        val dataRows = if (looksLikeHeader) nonEmpty.drop(1) else nonEmpty

        var dateCol = header.indexOfFirst {
            val l = it.lowercase()
            l.contains("datum") || l.contains("date") || l.contains("tag")
        }
        var timeCol = header.indexOfFirst {
            val l = it.lowercase()
            l.contains("uhr") || l.contains("zeit") || l.contains("time")
        }
        var typeCol = header.indexOfFirst {
            val l = it.lowercase()
            l.contains("zählerart") || l.contains("zaehlerart") || l == "art" || l == "typ" ||
                l.contains("type") || l.contains("medium") || l.contains("sparte")
        }
        var valueCol = header.indexOfFirst {
            val l = it.lowercase()
            l.contains("zählerstand") || l.contains("zaehlerstand") || l.contains("stand") ||
                l.contains("wert") || l.contains("ablesung") || l.contains("value") || l.contains("reading")
        }
        var resetCol = header.indexOfFirst {
            val l = it.lowercase()
            l.contains("wechsel") || l.contains("reset") || l.contains("neu")
        }
        val feedInCol = header.indexOfFirst { isFeedInColumnHeader(it) }
        val remarkCols = header.indices.filter { idx ->
            val l = header[idx].lowercase()
            l.contains("bemerk") || l.contains("notiz") || l.contains("komment") ||
                l.contains("note") || l.contains("info") || l.contains("hinweis")
        }

        // Breitformat erkennen (z.B. Datum | Strom | Gas | Wasser | Bemerkung)
        val wideMeterCols = mutableListOf<Pair<Int, String>>()
        header.forEachIndexed { idx, h ->
            if (idx == dateCol || idx == timeCol || idx == typeCol || idx == resetCol || idx == feedInCol || remarkCols.contains(idx)) return@forEachIndexed
            val det = detectMeterTypeFromText(h)
            if (det != null && !h.lowercase().contains("art") && !h.lowercase().contains("nr")) {
                wideMeterCols += idx to det
            }
        }
        val isWideFormat = wideMeterCols.size >= 2 || (wideMeterCols.size == 1 && typeCol == -1 && (valueCol == -1 || valueCol == wideMeterCols.first().first))

        if (dateCol == -1) dateCol = 0
        if (!isWideFormat && (valueCol == -1 || valueCol == feedInCol)) {
            valueCol = when {
                typeCol == 1 && firstRow.size >= 3 -> 2
                dateCol == 0 -> 1
                else -> 0
            }
        }

        val hintMeter = detectMeterTypeFromText(sheetOrFileHint) ?: defaultMeterType
        val out = mutableListOf<ImportCandidateRow>()
        val skipped = mutableListOf<String>()
        var localId = nextLocalIdStart

        dataRows.forEachIndexed { rowIdx, cols ->
            val rawDate = cols.getOrNull(dateCol).orEmpty()
            val parsedDate = parseFlexibleDateToIso(rawDate)
            if (parsedDate == null) {
                val preview = cols.filter { it.isNotBlank() }.joinToString(" | ").take(70)
                if (preview.isNotBlank()) skipped += "Zeile ${rowIdx + if (looksLikeHeader) 2 else 1}: Kein Datum ($preview)"
                return@forEachIndexed
            }
            val (dateIso, embeddedTime) = parsedDate
            val colTime = if (timeCol >= 0) cols.getOrNull(timeCol).orEmpty().trim() else ""
            val finalTime = colTime.ifBlank { embeddedTime }
            val remarks = buildList {
                remarkCols.forEach { rc ->
                    cols.getOrNull(rc)?.let { addAll(splitRemarksCell(it)) }
                }
                if (!looksLikeHeader && cols.size >= 3) {
                    val lastCol = if (typeCol >= 0) 3 else 2
                    for (extraIdx in lastCol until cols.size) {
                        addAll(splitRemarksCell(cols[extraIdx]))
                    }
                }
            }.distinctBy { it.lowercase() }
            val resetFlag = (resetCol >= 0 && isTruthyReset(cols.getOrNull(resetCol).orEmpty())) ||
                remarks.any { it.equals("Zählerwechsel", ignoreCase = true) }
            val parsedFeedIn = if (feedInCol >= 0) {
                cols.getOrNull(feedInCol)?.takeIf { it.isNotBlank() }?.let { parseGermanDecimal(it) }?.takeIf { it >= 0.0 }
            } else null

            if (isWideFormat) {
                var addedAny = false
                wideMeterCols.forEach { (colIdx, mType) ->
                    val rawVal = cols.getOrNull(colIdx).orEmpty().trim()
                    if (rawVal.isBlank()) return@forEach
                    val parsedVal = parseGermanDecimal(rawVal)
                    if (parsedVal != null && parsedVal >= 0.0) {
                        out += ImportCandidateRow(
                            localId = localId++,
                            meterType = mType,
                            dateIso = dateIso,
                            timeHm = finalTime,
                            value = parsedVal,
                            remarks = remarks,
                            isMeterReset = resetFlag,
                            sourceInfo = sheetOrFileHint,
                            feedInValue = if (mType == MeterType.STROM.id) parsedFeedIn else null
                        )
                        addedAny = true
                    }
                }
                if (!addedAny) {
                    skipped += "Zeile ${rowIdx + if (looksLikeHeader) 2 else 1}: Kein gültiger Zahlenwert"
                }
            } else {
                val rawType = if (typeCol >= 0) cols.getOrNull(typeCol).orEmpty() else ""
                val resolvedType = detectMeterTypeFromText(rawType) ?: hintMeter
                val rawVal = cols.getOrNull(valueCol).orEmpty()
                val parsedVal = parseGermanDecimal(rawVal)
                if (parsedVal == null || parsedVal < 0.0) {
                    skipped += "Zeile ${rowIdx + if (looksLikeHeader) 2 else 1}: Ungültiger Stand ($rawVal)"
                    return@forEachIndexed
                }
                out += ImportCandidateRow(
                    localId = localId++,
                    meterType = resolvedType,
                    dateIso = dateIso,
                    timeHm = finalTime,
                    value = parsedVal,
                    remarks = remarks,
                    isMeterReset = resetFlag,
                    sourceInfo = sheetOrFileHint,
                    feedInValue = if (resolvedType == MeterType.STROM.id) parsedFeedIn else null
                )
            }
        }
        return out to skipped
    }

    fun parseCsvOrText(rawText: String, fileHint: String, defaultMeterType: String): MeterImportParseResult {
        val lines = rawText.removePrefix("\uFEFF")
            .split(Regex("\\r?\\n"))
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.startsWith("#") }
        if (lines.isEmpty()) {
            return MeterImportParseResult(emptyList(), listOf("Keine Datenzeilen gefunden"), "CSV/Text")
        }
        val delim = detectCsvDelimiter(lines)
        val delimName = when (delim) {
            '\t' -> "TSV/Tab"
            ',' -> "CSV (,)"
            '|' -> "TXT (|)"
            else -> "CSV (;)"
        }
        val rows = lines.map { parseDelimitedLine(it, delim) }
        val (candidates, skipped) = parseTableRows(rows, fileHint, defaultMeterType, 1)
        return MeterImportParseResult(candidates, skipped, delimName)
    }

    fun parseJson(rawText: String, defaultMeterType: String): MeterImportParseResult {
        val clean = rawText.removePrefix("\uFEFF").trim()
        val arr: JSONArray = when {
            clean.startsWith("[") -> JSONArray(clean)
            clean.startsWith("{") -> {
                val obj = JSONObject(clean)
                val inner = obj.optJSONObject("state") ?: obj
                inner.optJSONArray("meterReadings") ?: JSONArray()
            }
            else -> JSONArray()
        }
        val out = mutableListOf<ImportCandidateRow>()
        val skipped = mutableListOf<String>()
        var localId = 1
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val rawDate = item.optString("dateIso", item.optString("date", item.optString("datum", "")))
            val parsedDate = parseFlexibleDateToIso(rawDate)
            val valNum = if (item.has("value")) item.optDouble("value", Double.NaN)
            else parseGermanDecimal(item.optString("stand", item.optString("wert", ""))) ?: Double.NaN
            if (parsedDate == null || !valNum.isFinite() || valNum < 0.0) {
                skipped += "JSON #${i + 1}: Ungültiger Eintrag"
                continue
            }
            val rawType = item.optString("meterType", item.optString("type", defaultMeterType))
            val mType = detectMeterTypeFromText(rawType) ?: MeterType.fromId(rawType).id
            val remList = mutableListOf<String>()
            item.optJSONArray("remarks")?.let { ra ->
                for (k in 0 until ra.length()) {
                    ra.optString(k, "").trim().takeIf { it.isNotBlank() }?.let { remList += it }
                }
            }
            val noteStr = item.optString("note", "").trim()
            if (noteStr.isNotBlank() && remList.none { it.equals(noteStr, true) }) remList += noteStr
            val rawFeedIn = when {
                item.has("feedInValue") && !item.isNull("feedInValue") -> item.optDouble("feedInValue", Double.NaN)
                item.has("rueckspeisung") && !item.isNull("rueckspeisung") -> parseGermanDecimal(item.optString("rueckspeisung", "")) ?: Double.NaN
                item.has("einspeisung") && !item.isNull("einspeisung") -> parseGermanDecimal(item.optString("einspeisung", "")) ?: Double.NaN
                else -> Double.NaN
            }
            val feedInVal = if (mType == MeterType.STROM.id && rawFeedIn.isFinite() && rawFeedIn >= 0.0) rawFeedIn else null
            out += ImportCandidateRow(
                localId = localId++,
                meterType = mType,
                dateIso = parsedDate.first,
                timeHm = item.optString("timeHm", parsedDate.second),
                value = valNum,
                remarks = remList,
                isMeterReset = item.optBoolean("isMeterReset", false) || remList.any { it.equals("Zählerwechsel", true) },
                sourceInfo = "JSON",
                feedInValue = feedInVal,
                plausibilityIgnored = item.optBoolean("plausibilityIgnored", false)
            )
        }
        return MeterImportParseResult(out, skipped, "JSON")
    }

    private fun unzipAllEntries(bytes: ByteArray): Map<String, ByteArray> {
        val map = linkedMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    while (true) {
                        val n = zis.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                    }
                    map[entry.name.replace('\\', '/').trimStart('/')] = out.toByteArray()
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return map
    }

    private fun colLettersToIndex(cellRef: String): Int {
        var idx = 0
        for (ch in cellRef) {
            if (!ch.isLetter()) break
            idx = idx * 26 + (ch.uppercaseChar() - 'A' + 1)
        }
        return (idx - 1).coerceAtLeast(0)
    }

    private fun newPullParser(bytes: ByteArray): XmlPullParser {
        return XmlPullParserFactory.newInstance().apply { isNamespaceAware = false }.newPullParser().apply {
            setInput(ByteArrayInputStream(bytes), "UTF-8")
        }
    }

    private fun parseXlsxSharedStrings(bytes: ByteArray): List<String> {
        val list = mutableListOf<String>()
        val parser = newPullParser(bytes)
        var inSi = false
        var inT = false
        val sb = StringBuilder()
        var ev = parser.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "si" -> { inSi = true; sb.setLength(0) }
                    "t" -> if (inSi) inT = true
                }
                XmlPullParser.TEXT -> if (inSi && inT) sb.append(parser.text.orEmpty())
                XmlPullParser.END_TAG -> when (parser.name) {
                    "t" -> inT = false
                    "si" -> { list += sb.toString(); inSi = false }
                }
            }
            ev = parser.next()
        }
        return list
    }

    private fun parseXlsxDateStyleIndices(bytes: ByteArray): Set<Int> {
        val customDateFmtIds = mutableSetOf<Int>()
        val cellXfDateIndices = mutableSetOf<Int>()
        val builtInDateIds = setOf(14, 15, 16, 17, 18, 19, 20, 21, 22, 45, 46, 47)
        val parser = newPullParser(bytes)
        var inCellXfs = false
        var xfIdx = 0
        var ev = parser.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "numFmt" -> {
                        val id = parser.getAttributeValue(null, "numFmtId")?.toIntOrNull()
                        val code = parser.getAttributeValue(null, "formatCode").orEmpty().lowercase()
                        if (id != null && (code.contains('y') || code.contains('d') || (code.contains('m') && !code.contains("0.0")))) {
                            customDateFmtIds += id
                        }
                    }
                    "cellXfs" -> { inCellXfs = true; xfIdx = 0 }
                    "xf" -> if (inCellXfs) {
                        val fmtId = parser.getAttributeValue(null, "numFmtId")?.toIntOrNull() ?: 0
                        if (builtInDateIds.contains(fmtId) || customDateFmtIds.contains(fmtId)) {
                            cellXfDateIndices += xfIdx
                        }
                        xfIdx++
                    }
                }
                XmlPullParser.END_TAG -> if (parser.name == "cellXfs") inCellXfs = false
            }
            ev = parser.next()
        }
        return cellXfDateIndices
    }

    private fun parseXlsxWorkbookSheets(entries: Map<String, ByteArray>): List<Pair<String, String>> {
        val wbBytes = entries["xl/workbook.xml"] ?: return emptyList()
        val relBytes = entries["xl/_rels/workbook.xml.rels"]
        val ridToTarget = mutableMapOf<String, String>()
        if (relBytes != null) {
            val rp = newPullParser(relBytes)
            var ev = rp.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG && rp.name == "Relationship") {
                    val id = rp.getAttributeValue(null, "Id").orEmpty()
                    val tgt = rp.getAttributeValue(null, "Target").orEmpty().trimStart('/')
                    if (id.isNotBlank() && tgt.isNotBlank()) {
                        ridToTarget[id] = if (tgt.startsWith("xl/")) tgt else "xl/$tgt"
                    }
                }
                ev = rp.next()
            }
        }
        val sheets = mutableListOf<Pair<String, String>>()
        val wp = newPullParser(wbBytes)
        var ev = wp.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG && wp.name == "sheet") {
                val name = wp.getAttributeValue(null, "name").orEmpty()
                val rid = wp.getAttributeValue(null, "r:id").orEmpty()
                val target = ridToTarget[rid]
                if (!target.isNullOrBlank()) sheets += name to target
            }
            ev = wp.next()
        }
        return sheets
    }

    fun parseXlsx(bytes: ByteArray, fileHint: String, defaultMeterType: String): MeterImportParseResult {
        val entries = unzipAllEntries(bytes)
        val shared = entries["xl/sharedStrings.xml"]?.let { parseXlsxSharedStrings(it) }.orEmpty()
        val dateStyles = entries["xl/styles.xml"]?.let { parseXlsxDateStyleIndices(it) }.orEmpty()
        val sheets = parseXlsxWorkbookSheets(entries).ifEmpty {
            entries.keys.filter { it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml") }
                .sorted()
                .map { it to it }
        }
        val allRows = mutableListOf<ImportCandidateRow>()
        val allSkipped = mutableListOf<String>()
        var nextId = 1

        sheets.forEach { (sheetName, path) ->
            val xmlBytes = entries[path] ?: return@forEach
            val tableRows = mutableListOf<List<String>>()
            val parser = newPullParser(xmlBytes)
            var currentRow = mutableListOf<String>()
            var cellCol = 0
            var cellType = ""
            var cellStyle = -1
            var inV = false
            var inT = false
            val textBuf = StringBuilder()

            var ev = parser.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                when (ev) {
                    XmlPullParser.START_TAG -> when (parser.name) {
                        "row" -> currentRow = mutableListOf()
                        "c" -> {
                            val ref = parser.getAttributeValue(null, "r").orEmpty()
                            cellCol = if (ref.isNotBlank()) colLettersToIndex(ref) else currentRow.size
                            cellType = parser.getAttributeValue(null, "t").orEmpty()
                            cellStyle = parser.getAttributeValue(null, "s")?.toIntOrNull() ?: -1
                            textBuf.setLength(0)
                        }
                        "v" -> inV = true
                        "t" -> inT = true
                    }
                    XmlPullParser.TEXT -> if (inV || inT) textBuf.append(parser.text.orEmpty())
                    XmlPullParser.END_TAG -> when (parser.name) {
                        "v" -> inV = false
                        "t" -> inT = false
                        "c" -> {
                            val raw = textBuf.toString().trim()
                            val valueStr = when (cellType) {
                                "s" -> raw.toIntOrNull()?.let { shared.getOrNull(it) }.orEmpty()
                                "inlineStr" -> raw
                                else -> {
                                    val num = raw.toDoubleOrNull()
                                    if (num != null && dateStyles.contains(cellStyle) && num in 25000.0..75000.0) {
                                        EXCEL_EPOCH.plusDays(num.toLong()).toString()
                                    } else raw
                                }
                            }
                            while (currentRow.size <= cellCol) currentRow.add("")
                            currentRow[cellCol] = valueStr
                        }
                        "row" -> if (currentRow.any { it.isNotBlank() }) tableRows += currentRow.toList()
                    }
                }
                ev = parser.next()
            }
            val (cands, skip) = parseTableRows(tableRows, sheetName.ifBlank { fileHint }, defaultMeterType, nextId)
            allRows += cands
            allSkipped += skip.map { "$sheetName: $it" }
            nextId += cands.size
        }
        return MeterImportParseResult(allRows, allSkipped, "Excel (.xlsx)")
    }

    fun parseOds(bytes: ByteArray, fileHint: String, defaultMeterType: String): MeterImportParseResult {
        val entries = unzipAllEntries(bytes)
        val contentXml = entries["content.xml"] ?: return MeterImportParseResult(emptyList(), listOf("Keine content.xml in ODS"), "ODS")
        val allRows = mutableListOf<ImportCandidateRow>()
        val allSkipped = mutableListOf<String>()
        var nextId = 1

        val parser = newPullParser(contentXml)
        var tableName = ""
        var tableRows = mutableListOf<List<String>>()
        var curRow = mutableListOf<String>()
        var cellRepeat = 1
        var cellDateVal = ""
        var cellNumVal = ""
        var inTextP = false
        val textBuf = StringBuilder()

        var ev = parser.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "table:table" -> {
                        tableName = parser.getAttributeValue(null, "table:name").orEmpty()
                        tableRows = mutableListOf()
                    }
                    "table:table-row" -> curRow = mutableListOf()
                    "table:table-cell" -> {
                        cellRepeat = (parser.getAttributeValue(null, "table:number-columns-repeated")?.toIntOrNull() ?: 1).coerceIn(1, 30)
                        cellDateVal = parser.getAttributeValue(null, "office:date-value").orEmpty()
                        cellNumVal = parser.getAttributeValue(null, "office:value").orEmpty()
                        textBuf.setLength(0)
                    }
                    "text:p" -> inTextP = true
                }
                XmlPullParser.TEXT -> if (inTextP) textBuf.append(parser.text.orEmpty())
                XmlPullParser.END_TAG -> when (parser.name) {
                    "text:p" -> inTextP = false
                    "table:table-cell" -> {
                        val txt = cellDateVal.ifBlank { cellNumVal.ifBlank { textBuf.toString().trim() } }
                        repeat(cellRepeat) { curRow += txt }
                    }
                    "table:table-row" -> if (curRow.any { it.isNotBlank() }) tableRows += curRow.toList()
                    "table:table" -> {
                        val (cands, skip) = parseTableRows(tableRows, tableName.ifBlank { fileHint }, defaultMeterType, nextId)
                        allRows += cands
                        allSkipped += skip.map { "$tableName: $it" }
                        nextId += cands.size
                    }
                }
            }
            ev = parser.next()
        }
        return MeterImportParseResult(allRows, allSkipped, "LibreOffice (.ods)")
    }

    private fun queryDisplayName(context: Context, uri: Uri): String {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0).orEmpty() else ""
            }.orEmpty()
        }.getOrDefault("")
    }

    fun parseFromUri(context: Context, uri: Uri, defaultMeterType: String): MeterImportParseResult {
        val fileName = queryDisplayName(context, uri)
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalStateException("Datei konnte nicht gelesen werden.")
        val lowerName = fileName.lowercase()
        val isZip = bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()

        if (isZip) {
            val entryNames = unzipAllEntries(bytes).keys
            return when {
                entryNames.any { it.startsWith("xl/") } || lowerName.endsWith(".xlsx") -> {
                    parseXlsx(bytes, fileName, defaultMeterType)
                }
                entryNames.contains("content.xml") || lowerName.endsWith(".ods") -> {
                    parseOds(bytes, fileName, defaultMeterType)
                }
                entryNames.any { it.equals("backup.json", true) || it.endsWith(".json", true) } -> {
                    val entries = unzipAllEntries(bytes)
                    val jBytes = entries["backup.json"] ?: entries.entries.first { it.key.endsWith(".json", true) }.value
                    parseJson(String(jBytes, Charsets.UTF_8), defaultMeterType).copy(detectedFormat = "ZIP-Backup")
                }
                else -> throw IllegalArgumentException("Unbekanntes ZIP-Format. Unterstützt: .xlsx, .ods, Remember-Me .zip.")
            }
        }

        val text = decodeTextWithFallback(bytes)
        val trimmed = text.trim()
        return if (lowerName.endsWith(".json") || trimmed.startsWith("[") || trimmed.startsWith("{")) {
            parseJson(text, defaultMeterType)
        } else {
            parseCsvOrText(text, fileName, defaultMeterType)
        }
    }
}
