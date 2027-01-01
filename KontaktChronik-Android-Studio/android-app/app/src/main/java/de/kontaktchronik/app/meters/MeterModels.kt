package de.kontaktchronik.app.meters

import androidx.room.Entity
import androidx.room.PrimaryKey
import org.json.JSONArray
import org.json.JSONObject
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs

enum class MeterType(
    val id: String,
    val label: String,
    val icon: String,
    val defaultUnit: String,
    val colorHex: Long
) {
    STROM("STROM", "Strom", "⚡", "kWh", 0xFFF59E0B),
    GAS("GAS", "Gas", "🔥", "m³", 0xFFEA580C),
    WASSER("WASSER", "Wasser", "💧", "m³", 0xFF0EA5E9);

    companion object {
        fun fromId(raw: String?): MeterType {
            val clean = raw?.trim()?.uppercase().orEmpty()
            return values().firstOrNull { it.id == clean } ?: STROM
        }
    }
}

@Entity(tableName = "meter_readings")
data class MeterReadingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val meterType: String,
    val value: Double,
    val dateIso: String,
    val timeHm: String = "",
    val note: String = "",
    val remarksJson: String = "[]",
    val isMeterReset: Boolean = false,
    val photoPath: String = "",
    val ocrRawText: String = "",
    val createdAtEpochMs: Long = System.currentTimeMillis(),
    val feedInValue: Double? = null,
    val plausibilityIgnored: Boolean = false
)

@Entity(tableName = "meter_reminders")
data class MeterReminderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val meterType: String = "ALL",
    val nextDateIso: String,
    val anchorDayOfMonth: Int = 1,
    val isRecurring: Boolean = true,
    val repeatCount: Int = 1,
    val repeatUnit: String = "MONTHS",
    val leadDays: Int = 0,
    val reminderHour: Int = 9,
    val reminderMinute: Int = 0,
    val note: String = "",
    val enabled: Boolean = true,
    val lastCompletedIso: String? = null
)

data class MeterConfig(
    val meterType: String,
    val customName: String = "",
    val meterNumber: String = "",
    val unit: String = MeterType.fromId(meterType).defaultUnit,
    val pricePerUnit: Double? = null,
    val gasKwhFactor: Double = 10.5,
    val generalNotes: String = ""
) {
    fun displayName(): String {
        val type = MeterType.fromId(meterType)
        return customName.trim().ifBlank { type.label }
    }

    fun effectiveUnit(): String {
        val type = MeterType.fromId(meterType)
        return unit.trim().ifBlank { type.defaultUnit }
    }
}

val PRESET_METER_REMARKS = listOf(
    "Jahresablesung",
    "An Versorger gemeldet",
    "Zählerwechsel",
    "Urlaub / Abwesend",
    "Heizperiode",
    "Hoher Verbrauch",
    "Tarifwechsel",
    "Geschätzt"
)

fun parseRemarksJson(raw: String?): List<String> {
    if (raw.isNullOrBlank()) return emptyList()
    return runCatching {
        val arr = JSONArray(raw)
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val s = arr.optString(i, "").trim()
            if (s.isNotBlank() && out.none { it.equals(s, ignoreCase = true) }) {
                out += s
            }
        }
        out
    }.getOrDefault(emptyList())
}

fun serializeRemarksJson(list: List<String>): String {
    val arr = JSONArray()
    val seen = mutableSetOf<String>()
    list.forEach { raw ->
        val clean = raw.trim()
        if (clean.isNotBlank() && seen.add(clean.lowercase())) {
            arr.put(clean)
        }
    }
    return arr.toString()
}

fun allRemarksForReading(r: MeterReadingEntity): List<String> {
    val list = parseRemarksJson(r.remarksJson).toMutableList()
    val n = r.note.trim()
    if (n.isNotBlank() && list.none { it.equals(n, ignoreCase = true) }) {
        list.add(n)
    }
    return list
}

fun readingHasResetFlag(r: MeterReadingEntity): Boolean {
    if (r.isMeterReset) return true
    return allRemarksForReading(r).any { it.equals("Zählerwechsel", ignoreCase = true) }
}

/**
 * Parst deutsche und internationale Dezimalzahlen wie "14582,4", "14.582,4", "14582.4" oder "1 234,5".
 */
fun parseGermanDecimal(raw: String): Double? {
    val cleaned = raw.trim()
        .replace("\u00A0", "")
        .replace(" ", "")
        .replace("'", "")
        .replace(Regex("[^0-9.,-]"), "")
    if (cleaned.isBlank() || cleaned == "-" || cleaned == "." || cleaned == ",") return null

    val lastDot = cleaned.lastIndexOf('.')
    val lastComma = cleaned.lastIndexOf(',')
    val normalized = when {
        lastDot >= 0 && lastComma >= 0 -> {
            if (lastComma > lastDot) {
                cleaned.replace(".", "").replace(",", ".")
            } else {
                cleaned.replace(",", "")
            }
        }
        lastComma >= 0 -> {
            val commaCount = cleaned.count { it == ',' }
            if (commaCount == 1) {
                cleaned.replace(",", ".")
            } else {
                val head = cleaned.substringBeforeLast(',').replace(",", "")
                val tail = cleaned.substringAfterLast(',')
                "$head.$tail"
            }
        }
        lastDot >= 0 -> {
            val dotCount = cleaned.count { it == '.' }
            if (dotCount > 1) {
                cleaned.replace(".", "")
            } else {
                cleaned
            }
        }
        else -> cleaned
    }
    return normalized.toDoubleOrNull()?.takeIf { it.isFinite() }
}

private val GERMAN_SYMBOLS = DecimalFormatSymbols(Locale.GERMAN).apply {
    decimalSeparator = ','
    groupingSeparator = '.'
}

fun formatMeterNumberDe(value: Double, maxDecimals: Int = 2): String {
    if (!value.isFinite()) return "0"
    val pattern = if (maxDecimals <= 0) {
        "#,##0"
    } else {
        "#,##0." + "#".repeat(maxDecimals)
    }
    val fmt = DecimalFormat(pattern, GERMAN_SYMBOLS).apply {
        isGroupingUsed = true
    }
    val safeVal = if (abs(value) < 1e-9) 0.0 else value
    return fmt.format(safeVal)
}

fun formatCurrencyDe(value: Double): String {
    if (!value.isFinite()) return "0,00 €"
    val fmt = DecimalFormat("#,##0.00", GERMAN_SYMBOLS).apply {
        isGroupingUsed = true
    }
    return "${fmt.format(if (abs(value) < 1e-9) 0.0 else value)} €"
}

fun formatInputNumberDe(value: Double): String {
    if (!value.isFinite()) return ""
    val rounded = kotlin.math.round(value * 1000.0) / 1000.0
    val asLong = rounded.toLong()
    return if (abs(rounded - asLong.toDouble()) < 1e-9) {
        asLong.toString()
    } else {
        DecimalFormat("0.###", GERMAN_SYMBOLS).apply {
            isGroupingUsed = false
        }.format(rounded)
    }
}

fun formatMeterDateDe(iso: String): String {
    val clean = iso.trim().substringBefore('T')
    val parts = clean.split("-")
    return if (parts.size == 3) {
        "${parts[2].padStart(2, '0')}.${parts[1].padStart(2, '0')}.${parts[0]}"
    } else {
        clean
    }
}

fun meterIconForScope(meterType: String): String {
    return when (meterType.trim().uppercase()) {
        MeterType.STROM.id -> MeterType.STROM.icon
        MeterType.GAS.id -> MeterType.GAS.icon
        MeterType.WASSER.id -> MeterType.WASSER.icon
        else -> "📊"
    }
}

fun meterLabelForScope(meterType: String): String {
    return when (meterType.trim().uppercase()) {
        MeterType.STROM.id -> "Strom"
        MeterType.GAS.id -> "Gas"
        MeterType.WASSER.id -> "Wasser"
        else -> "Alle Zähler"
    }
}

fun defaultMeterConfigs(): Map<String, MeterConfig> = mapOf(
    MeterType.STROM.id to MeterConfig(meterType = MeterType.STROM.id, unit = MeterType.STROM.defaultUnit),
    MeterType.GAS.id to MeterConfig(meterType = MeterType.GAS.id, unit = MeterType.GAS.defaultUnit, gasKwhFactor = 10.5),
    MeterType.WASSER.id to MeterConfig(meterType = MeterType.WASSER.id, unit = MeterType.WASSER.defaultUnit)
)

fun parseMeterConfigsJson(raw: String?): Map<String, MeterConfig> {
    val base = defaultMeterConfigs().toMutableMap()
    if (raw.isNullOrBlank()) return base
    return runCatching {
        val obj = JSONObject(raw)
        MeterType.values().forEach { mt ->
            val item = obj.optJSONObject(mt.id) ?: return@forEach
            val rawPrice = if (item.has("pricePerUnit") && !item.isNull("pricePerUnit")) {
                item.optDouble("pricePerUnit", Double.NaN).takeIf { it.isFinite() && it >= 0.0 }
            } else {
                null
            }
            val factor = item.optDouble("gasKwhFactor", 10.5).takeIf { it.isFinite() && it > 0.0 } ?: 10.5
            base[mt.id] = MeterConfig(
                meterType = mt.id,
                customName = item.optString("customName", ""),
                meterNumber = item.optString("meterNumber", ""),
                unit = item.optString("unit", mt.defaultUnit).ifBlank { mt.defaultUnit },
                pricePerUnit = rawPrice,
                gasKwhFactor = factor,
                generalNotes = item.optString("generalNotes", "")
            )
        }
        base
    }.getOrDefault(base)
}

fun serializeMeterConfigsJson(configs: Map<String, MeterConfig>): String {
    val obj = JSONObject()
    MeterType.values().forEach { mt ->
        val cfg = configs[mt.id] ?: MeterConfig(meterType = mt.id, unit = mt.defaultUnit)
        obj.put(
            mt.id,
            JSONObject().apply {
                put("meterType", mt.id)
                put("customName", cfg.customName)
                put("meterNumber", cfg.meterNumber)
                put("unit", cfg.effectiveUnit())
                if (cfg.pricePerUnit != null && cfg.pricePerUnit.isFinite() && cfg.pricePerUnit >= 0.0) {
                    put("pricePerUnit", cfg.pricePerUnit)
                } else {
                    put("pricePerUnit", JSONObject.NULL)
                }
                put("gasKwhFactor", cfg.gasKwhFactor)
                put("generalNotes", cfg.generalNotes)
            }
        )
    }
    return obj.toString()
}

object MeterReminderMath {
    fun addAnchoredInterval(
        date: LocalDate,
        anchorDay: Int,
        count: Int,
        unit: String
    ): LocalDate {
        val step = count.coerceAtLeast(1).toLong()
        val safeAnchor = anchorDay.coerceIn(1, 31)
        return when (unit.trim().uppercase()) {
            "DAYS" -> date.plusDays(step)
            "WEEKS" -> date.plusWeeks(step)
            "YEARS" -> {
                val target = date.plusYears(step)
                val maxD = target.lengthOfMonth()
                target.withDayOfMonth(safeAnchor.coerceAtMost(maxD))
            }
            else -> { // MONTHS
                val target = date.plusMonths(step)
                val maxD = target.lengthOfMonth()
                target.withDayOfMonth(safeAnchor.coerceAtMost(maxD))
            }
        }
    }

    fun parseNextDate(reminder: MeterReminderEntity, fallback: LocalDate = LocalDate.now()): LocalDate {
        return runCatching { LocalDate.parse(reminder.nextDateIso.trim()) }.getOrDefault(fallback)
    }

    fun advanceReminderNextDate(
        reminder: MeterReminderEntity,
        afterDate: LocalDate = LocalDate.now()
    ): LocalDate {
        val start = parseNextDate(reminder, afterDate)
        val anchor = if (reminder.anchorDayOfMonth in 1..31) reminder.anchorDayOfMonth else start.dayOfMonth
        var next = addAnchoredInterval(start, anchor, reminder.repeatCount, reminder.repeatUnit)
        var guard = 0
        while (!next.isAfter(afterDate) && guard < 1000) {
            next = addAnchoredInterval(next, anchor, reminder.repeatCount, reminder.repeatUnit)
            guard++
        }
        return next
    }

    fun daysUntilReminder(reminder: MeterReminderEntity, today: LocalDate = LocalDate.now()): Long {
        val target = parseNextDate(reminder, today)
        return ChronoUnit.DAYS.between(today, target)
    }

    fun formatReminderRhythm(reminder: MeterReminderEntity): String {
        if (!reminder.isRecurring) return "📅 Einmalig"
        val c = reminder.repeatCount.coerceAtLeast(1)
        val unitText = when (reminder.repeatUnit.trim().uppercase()) {
            "DAYS" -> if (c == 1) "1 Tag" else "$c Tage"
            "WEEKS" -> if (c == 1) "1 Woche" else "$c Wochen"
            "YEARS" -> if (c == 1) "1 Jahr" else "$c Jahre"
            else -> if (c == 1) "1 Monat" else "$c Monate"
        }
        return "🔁 Alle $unitText"
    }
}

data class MeterDeltaPoint(
    val reading: MeterReadingEntity,
    val delta: Double?,
    val days: Long,
    val dailyAvg: Double?,
    val isReset: Boolean,
    val isAnomalyNegative: Boolean,
    val feedInDelta: Double? = null,
    val feedInDays: Long = 0L,
    val feedInDailyAvg: Double? = null,
    val isFeedInAnomalyNegative: Boolean = false
)

data class MeterMonthlyBucket(
    val yearMonth: String,
    val label: String,
    val consumption: Double,
    val estimatedCost: Double?,
    val relatedReadings: List<MeterReadingEntity> = emptyList(),
    val feedIn: Double = 0.0
)

data class MeterSummaryStats(
    val meterType: MeterType,
    val readingCount: Int,
    val latestReading: MeterReadingEntity?,
    val previousReading: MeterReadingEntity?,
    val lastDelta: Double?,
    val lastDeltaDays: Long?,
    val trendPercent: Double?,
    val totalConsumption: Double,
    val avgPerDay: Double?,
    val avgPerMonth: Double?,
    val annualProjection: Double?,
    val gasAnnualKwh: Double?,
    val estMonthlyCost: Double?,
    val estAnnualCost: Double?,
    val minDelta: Double?,
    val maxDelta: Double?,
    val points: List<MeterDeltaPoint>,
    val monthlyBuckets: List<MeterMonthlyBucket>,
    val latestFeedInReading: MeterReadingEntity? = null
)

object MeterAnalyticsEngine {
    fun computeStats(
        meterType: MeterType,
        allReadings: List<MeterReadingEntity>,
        config: MeterConfig,
        timeframe: String = "ALL", // "6M" | "1Y" | "ALL"
        today: LocalDate = LocalDate.now()
    ): MeterSummaryStats {
        val sortedAll = allReadings
            .filter { MeterType.fromId(it.meterType) == meterType }
            .sortedWith(compareBy<MeterReadingEntity> { it.dateIso }.thenBy { it.createdAtEpochMs }.thenBy { it.id })

        val allPoints = mutableListOf<MeterDeltaPoint>()
        var prev: MeterReadingEntity? = null
        var prevFeedIn: MeterReadingEntity? = null
        val monthlyRaw = linkedMapOf<YearMonth, Double>()
        val monthlyFeedInRaw = linkedMapOf<YearMonth, Double>()

        for (r in sortedAll) {
            val prevReading = prev
            val isReset = readingHasResetFlag(r)
            val curDate = runCatching { LocalDate.parse(r.dateIso) }.getOrNull()

            if (isReset) {
                prevFeedIn = null
            }
            var fiDelta: Double? = null
            var fiDays = 0L
            var fiDailyAvg: Double? = null
            var fiAnomalyNeg = false
            val curFiVal = r.feedInValue?.takeIf { meterType == MeterType.STROM && it.isFinite() && it >= 0.0 }
            if (curFiVal != null) {
                val pFi = prevFeedIn
                val pFiVal = pFi?.feedInValue
                if (pFi != null && pFiVal != null && !isReset) {
                    val prevFiDate = runCatching { LocalDate.parse(pFi.dateIso) }.getOrNull()
                    val fiRawDays = if (prevFiDate != null && curDate != null) {
                        ChronoUnit.DAYS.between(prevFiDate, curDate)
                    } else 0L
                    val deltaFi = curFiVal - pFiVal
                    if (deltaFi < -1e-9) {
                        fiDelta = deltaFi
                        fiDays = fiRawDays.coerceAtLeast(0L)
                        fiDailyAvg = null
                        fiAnomalyNeg = true
                    } else {
                        val safeFiDays = fiRawDays.coerceAtLeast(1L)
                        val safeFiDelta = deltaFi.coerceAtLeast(0.0)
                        fiDelta = safeFiDelta
                        fiDays = fiRawDays.coerceAtLeast(0L)
                        fiDailyAvg = safeFiDelta / safeFiDays.toDouble()
                        if (prevFiDate != null && curDate != null && safeFiDelta > 0.0) {
                            if (fiRawDays <= 0L) {
                                val ym = YearMonth.from(curDate)
                                monthlyFeedInRaw[ym] = (monthlyFeedInRaw[ym] ?: 0.0) + safeFiDelta
                            } else {
                                var cursor: LocalDate = prevFiDate
                                while (cursor.isBefore(curDate)) {
                                    val ym = YearMonth.from(cursor)
                                    val nextMonthStart = ym.plusMonths(1).atDay(1)
                                    val segEnd = if (nextMonthStart.isBefore(curDate)) nextMonthStart else curDate
                                    val segDays = ChronoUnit.DAYS.between(cursor, segEnd)
                                    if (segDays > 0L) {
                                        val portion = safeFiDelta * (segDays.toDouble() / fiRawDays.toDouble())
                                        monthlyFeedInRaw[ym] = (monthlyFeedInRaw[ym] ?: 0.0) + portion
                                    }
                                    cursor = segEnd
                                }
                            }
                        }
                    }
                }
                prevFeedIn = r
            }

            if (prevReading == null || isReset) {
                allPoints += MeterDeltaPoint(
                    reading = r,
                    delta = null,
                    days = 0L,
                    dailyAvg = null,
                    isReset = isReset,
                    isAnomalyNegative = false,
                    feedInDelta = fiDelta,
                    feedInDays = fiDays,
                    feedInDailyAvg = fiDailyAvg,
                    isFeedInAnomalyNegative = fiAnomalyNeg
                )
            } else {
                val prevDate = runCatching { LocalDate.parse(prevReading.dateIso) }.getOrNull()
                val rawDays = if (prevDate != null && curDate != null) {
                    ChronoUnit.DAYS.between(prevDate, curDate)
                } else 0L
                val deltaVal = r.value - prevReading.value
                if (deltaVal < -1e-9) {
                    allPoints += MeterDeltaPoint(
                        reading = r,
                        delta = deltaVal,
                        days = rawDays.coerceAtLeast(0L),
                        dailyAvg = null,
                        isReset = false,
                        isAnomalyNegative = true,
                        feedInDelta = fiDelta,
                        feedInDays = fiDays,
                        feedInDailyAvg = fiDailyAvg,
                        isFeedInAnomalyNegative = fiAnomalyNeg
                    )
                } else {
                    val safeDays = rawDays.coerceAtLeast(1L)
                    val safeDelta = deltaVal.coerceAtLeast(0.0)
                    val daily = safeDelta / safeDays.toDouble()
                    allPoints += MeterDeltaPoint(
                        reading = r,
                        delta = safeDelta,
                        days = rawDays.coerceAtLeast(0L),
                        dailyAvg = daily,
                        isReset = false,
                        isAnomalyNegative = false,
                        feedInDelta = fiDelta,
                        feedInDays = fiDays,
                        feedInDailyAvg = fiDailyAvg,
                        isFeedInAnomalyNegative = fiAnomalyNeg
                    )
                    // Proportional auf Kalendermonate aufteilen
                    if (prevDate != null && curDate != null && safeDelta > 0.0) {
                        if (rawDays <= 0L) {
                            val ym = YearMonth.from(curDate)
                            monthlyRaw[ym] = (monthlyRaw[ym] ?: 0.0) + safeDelta
                        } else {
                            var cursor: LocalDate = prevDate
                            while (cursor.isBefore(curDate)) {
                                val ym = YearMonth.from(cursor)
                                val nextMonthStart = ym.plusMonths(1).atDay(1)
                                val segEnd = if (nextMonthStart.isBefore(curDate)) nextMonthStart else curDate
                                val segDays = ChronoUnit.DAYS.between(cursor, segEnd)
                                if (segDays > 0L) {
                                    val portion = safeDelta * (segDays.toDouble() / rawDays.toDouble())
                                    monthlyRaw[ym] = (monthlyRaw[ym] ?: 0.0) + portion
                                }
                                cursor = segEnd
                            }
                        }
                    }
                }
            }
            prev = r
        }

        val cutoffDate: LocalDate? = when (timeframe.uppercase()) {
            "6M" -> today.minusMonths(6)
            "1Y" -> today.minusYears(1)
            else -> null
        }

        val filteredPoints = if (cutoffDate != null) {
            allPoints.filter { pt ->
                val d = runCatching { LocalDate.parse(pt.reading.dateIso) }.getOrNull()
                d == null || !d.isBefore(cutoffDate)
            }
        } else {
            allPoints
        }

        val validDeltaPoints = filteredPoints.filter {
            it.delta != null && !it.isReset && !it.isAnomalyNegative
        }
        val allValidDeltaPoints = allPoints.filter {
            it.delta != null && !it.isReset && !it.isAnomalyNegative
        }

        val latest = sortedAll.lastOrNull()
        val previous = if (sortedAll.size >= 2) sortedAll[sortedAll.size - 2] else null
        val latestDeltaPt = allValidDeltaPoints.lastOrNull()
        val prevDeltaPt = if (allValidDeltaPoints.size >= 2) allValidDeltaPoints[allValidDeltaPoints.size - 2] else null

        val trendPct = if (
            latestDeltaPt?.dailyAvg != null &&
            prevDeltaPt?.dailyAvg != null &&
            prevDeltaPt.dailyAvg > 1e-6
        ) {
            ((latestDeltaPt.dailyAvg - prevDeltaPt.dailyAvg) / prevDeltaPt.dailyAvg) * 100.0
        } else null

        val totalConsumption = validDeltaPoints.sumOf { it.delta ?: 0.0 }
        val totalDays = validDeltaPoints.sumOf { it.days.coerceAtLeast(1L) }
        val avgPerDay = if (validDeltaPoints.isNotEmpty() && totalDays > 0L) {
            totalConsumption / totalDays.toDouble()
        } else null
        val avgPerMonth = avgPerDay?.times(30.4375)
        val annualProjection = avgPerDay?.times(365.0)
        val gasAnnualKwh = if (meterType == MeterType.GAS && annualProjection != null) {
            annualProjection * config.gasKwhFactor
        } else null

        val price = config.pricePerUnit?.takeIf { it.isFinite() && it >= 0.0 }
        val estMonthlyCost = if (price != null && avgPerMonth != null) avgPerMonth * price else null
        val estAnnualCost = if (price != null && annualProjection != null) annualProjection * price else null

        val minDelta = validDeltaPoints.minOfOrNull { it.delta ?: 0.0 }
        val maxDelta = validDeltaPoints.maxOfOrNull { it.delta ?: 0.0 }

        val latestFeedIn = sortedAll.lastOrNull { it.feedInValue != null }

        val cutoffYm = cutoffDate?.let { YearMonth.from(it) }
        val allYearMonths = (monthlyRaw.keys + monthlyFeedInRaw.keys)
            .filter { ym -> cutoffYm == null || !ym.isBefore(cutoffYm) }
            .sorted()
        val buckets = allYearMonths.map { ym ->
            val value = monthlyRaw[ym] ?: 0.0
            val feedInVal = monthlyFeedInRaw[ym] ?: 0.0
            val shortMonth = ym.month.getDisplayName(TextStyle.SHORT, Locale.GERMAN)
                .trimEnd('.')
            val yy = (ym.year % 100).toString().padStart(2, '0')
            val ymStr = ym.toString()
            val inMonth = sortedAll.filter { it.dateIso.startsWith(ymStr) }
            val related = if (inMonth.isNotEmpty()) {
                inMonth
            } else {
                val after = sortedAll.firstOrNull { it.dateIso > "$ymStr-31" }
                listOfNotNull(after ?: sortedAll.lastOrNull())
            }
            MeterMonthlyBucket(
                yearMonth = ymStr,
                label = "$shortMonth $yy",
                consumption = value,
                estimatedCost = price?.let { value * it },
                relatedReadings = related,
                feedIn = feedInVal
            )
        }

        return MeterSummaryStats(
            meterType = meterType,
            readingCount = sortedAll.size,
            latestReading = latest,
            previousReading = previous,
            lastDelta = latestDeltaPt?.delta,
            lastDeltaDays = latestDeltaPt?.days,
            trendPercent = trendPct,
            totalConsumption = totalConsumption,
            avgPerDay = avgPerDay,
            avgPerMonth = avgPerMonth,
            annualProjection = annualProjection,
            gasAnnualKwh = gasAnnualKwh,
            estMonthlyCost = estMonthlyCost,
            estAnnualCost = estAnnualCost,
            minDelta = minDelta,
            maxDelta = maxDelta,
            points = filteredPoints,
            monthlyBuckets = buckets,
            latestFeedInReading = latestFeedIn
        )
    }
}
