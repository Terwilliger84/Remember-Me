package de.kontaktchronik.app.meters

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import de.kontaktchronik.app.ui.AppThemeSpec
import de.kontaktchronik.app.ui.CompactButton
import de.kontaktchronik.app.ui.DangerActionButton
import de.kontaktchronik.app.ui.InfoHintIcon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

data class MeterCaptureRequest(
    val meterType: String,
    val reminderId: Long? = null,
    val timestamp: Long = System.currentTimeMillis()
)

@Composable
private fun MeterPill(
    label: String,
    selected: Boolean,
    accentColor: Color,
    theme: AppThemeSpec,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val bg = if (selected) accentColor.copy(alpha = if (theme.isLight) 0.16f else 0.24f) else theme.btnBg
    val border = if (selected) accentColor else theme.borderSlate
    val txt = if (selected) (if (theme.isLight) accentColor else theme.textPrimary) else theme.textSecondary
    Box(
        modifier = modifier
            .background(bg, RoundedCornerShape(8.dp))
            .border(if (selected) 1.5.dp else 1.dp, border, RoundedCornerShape(8.dp))
            .clip(RoundedCornerShape(8.dp))
            .clickable { onClick() }
            .padding(horizontal = 9.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = txt,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun MeterPhotoThumb(
    photoPath: String,
    sizeDp: Int = 46,
    borderColor: Color,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val bmp by produceState<Bitmap?>(initialValue = null, key1 = photoPath) {
        value = withContext(Dispatchers.IO) {
            MeterPhotoStorage.loadBitmap(context, photoPath)
        }
    }
    if (bmp != null) {
        Image(
            bitmap = bmp!!.asImageBitmap(),
            contentDescription = "Zählerfoto",
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(sizeDp.dp)
                .clip(RoundedCornerShape(8.dp))
                .border(1.dp, borderColor, RoundedCornerShape(8.dp))
                .clickable { onClick() }
        )
    } else if (photoPath.isNotBlank()) {
        Box(
            modifier = Modifier
                .size(sizeDp.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(borderColor.copy(alpha = 0.25f))
                .clickable { onClick() },
            contentAlignment = Alignment.Center
        ) {
            Text("📷", fontSize = 16.sp)
        }
    }
}

@Composable
private fun MeterChartLegendRow(
    primaryColor: Color,
    primaryLabel: String,
    secondaryColor: Color,
    secondaryLabel: String,
    theme: AppThemeSpec
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(primaryColor, CircleShape)
            )
            Text(
                text = primaryLabel,
                color = theme.textSecondary,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(secondaryColor, CircleShape)
            )
            Text(
                text = secondaryLabel,
                color = theme.textSecondary,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun MeterSingleChart(
    stats: MeterSummaryStats,
    config: MeterConfig,
    chartMode: String, // "CONSUMPTION" | "READING" | "DAILY"
    theme: AppThemeSpec,
    compact: Boolean = false,
    onEditReading: (MeterReadingEntity) -> Unit = {}
) {
    val meterType = stats.meterType
    val accent = Color(meterType.colorHex)
    val feedInColor = Color(0xFF10B981)
    val feedInTextColor = if (theme.isLight) Color(0xFF059669) else Color(0xFF34D399)
    val unit = config.effectiveUnit()
    val price = config.pricePerUnit?.takeIf { it.isFinite() && it >= 0.0 }
    var selectedIdx by remember(meterType, chartMode, stats.points.size, stats.monthlyBuckets.size) {
        mutableStateOf<Int?>(null)
    }

    val chartHeight = if (compact) 145.dp else 195.dp
    val gridColor = theme.borderSlate.copy(alpha = 0.65f)
    val labelColorArgb = theme.textMuted.toArgb()
    val feedInLabelColorArgb = feedInTextColor.toArgb()

    if (chartMode == "CONSUMPTION") {
        val buckets = stats.monthlyBuckets
        if (buckets.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(92.dp)
                    .background(theme.bgSlate, RoundedCornerShape(10.dp))
                    .border(1.dp, theme.borderSlate, RoundedCornerShape(10.dp))
                    .padding(12.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (stats.readingCount == 0) {
                        "Noch keine ${meterType.label}-Stände erfasst."
                    } else {
                        "Mindestens 2 Stände für Monatsverbrauch nötig."
                    },
                    color = theme.textSecondary,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center
                )
            }
            return
        }
        val hasFeedInSeries = meterType == MeterType.STROM && buckets.any { it.feedIn > 1e-9 }
        val maxVal = max(
            buckets.maxOf { max(it.consumption, if (hasFeedInSeries) it.feedIn else 0.0) },
            0.01
        ) * 1.15
        val clampedIdx = selectedIdx?.takeIf { it in buckets.indices }
        val activeBucket = clampedIdx?.let { buckets[it] } ?: buckets.last()
        val bucketFeedIn = if (meterType == MeterType.STROM) {
            activeBucket.relatedReadings.lastOrNull { it.feedInValue != null }?.feedInValue
        } else null

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(theme.bgSlate, RoundedCornerShape(8.dp))
                    .padding(horizontal = 9.dp, vertical = 5.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${if (clampedIdx != null) "Auswahl" else "Letzter Monat"}: ${activeBucket.label}",
                            color = theme.textSecondary,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "${formatMeterNumberDe(activeBucket.consumption, 1)} $unit" +
                                (activeBucket.estimatedCost?.let { " • ${formatCurrencyDe(it)}" } ?: ""),
                            color = accent,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    if (activeBucket.relatedReadings.size == 1) {
                        CompactButton("✏️ Ändern") {
                            onEditReading(activeBucket.relatedReadings.first())
                        }
                    }
                }
                if (meterType == MeterType.STROM && activeBucket.feedIn > 1e-9) {
                    Text(
                        text = "☀️ Rückspeisung: ${formatMeterNumberDe(activeBucket.feedIn, 1)} $unit" +
                            (bucketFeedIn?.let { " • Stand: ${formatMeterNumberDe(it, 2)} $unit" } ?: ""),
                        color = feedInTextColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                } else if (bucketFeedIn != null) {
                    Text(
                        text = "☀️ Rückspeisung (Stand): ${formatMeterNumberDe(bucketFeedIn, 2)} $unit",
                        color = feedInTextColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                if (activeBucket.relatedReadings.size > 1) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        activeBucket.relatedReadings.forEach { rel ->
                            MeterPill(
                                label = "✏️ ${formatMeterDateDe(rel.dateIso)}: ${formatMeterNumberDe(rel.value, 1)}",
                                selected = false,
                                accentColor = accent,
                                theme = theme
                            ) {
                                onEditReading(rel)
                            }
                        }
                    }
                }
            }

            if (hasFeedInSeries) {
                MeterChartLegendRow(
                    primaryColor = accent,
                    primaryLabel = "Verbrauch",
                    secondaryColor = feedInColor,
                    secondaryLabel = "Rückspeisung",
                    theme = theme
                )
            }

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(chartHeight)
                    .pointerInput(buckets) {
                        detectTapGestures { offset ->
                            val padLeft = 52f
                            val padRight = 14f
                            val plotW = (size.width - padLeft - padRight).coerceAtLeast(1f)
                            val relX = (offset.x - padLeft).coerceIn(0f, plotW)
                            val idx = ((relX / plotW) * buckets.size).toInt().coerceIn(0, buckets.lastIndex)
                            selectedIdx = idx
                        }
                    }
            ) {
                val padLeft = 52f
                val padRight = 14f
                val padTop = 16f
                val padBottom = 34f
                val plotW = (size.width - padLeft - padRight).coerceAtLeast(1f)
                val plotH = (size.height - padTop - padBottom).coerceAtLeast(1f)

                val textPaint = android.graphics.Paint().apply {
                    color = labelColorArgb
                    textSize = 23f
                    isAntiAlias = true
                }

                // Grid & Y-Labels
                val gridSteps = 4
                for (i in 0..gridSteps) {
                    val frac = i.toFloat() / gridSteps.toFloat()
                    val y = padTop + plotH * (1f - frac)
                    drawLine(
                        color = gridColor,
                        start = Offset(padLeft, y),
                        end = Offset(size.width - padRight, y),
                        strokeWidth = 1.2f,
                        pathEffect = if (i == 0) null else PathEffect.dashPathEffect(floatArrayOf(8f, 8f))
                    )
                    val v = maxVal * frac
                    val lbl = formatMeterNumberDe(v, if (maxVal >= 100) 0 else 1)
                    textPaint.textAlign = android.graphics.Paint.Align.RIGHT
                    drawContext.canvas.nativeCanvas.drawText(lbl, padLeft - 8f, y + 7f, textPaint)
                }

                val slotW = plotW / buckets.size.toFloat()
                val labelStep = max(1, (buckets.size + 4) / 5)

                if (!hasFeedInSeries) {
                    val barW = (slotW * 0.62f).coerceIn(10f, 54f)
                    buckets.forEachIndexed { idx, bucket ->
                        val ratio = (bucket.consumption / maxVal).toFloat().coerceIn(0f, 1f)
                        val barH = (plotH * ratio).coerceAtLeast(4f)
                        val cx = padLeft + slotW * idx + slotW / 2f
                        val x = cx - barW / 2f
                        val y = padTop + plotH - barH
                        val isSel = clampedIdx == idx
                        drawRoundRect(
                            color = if (isSel) accent else accent.copy(alpha = if (clampedIdx == null) 0.86f else 0.45f),
                            topLeft = Offset(x, y),
                            size = Size(barW, barH),
                            cornerRadius = CornerRadius(6f, 6f)
                        )
                        if (isSel) {
                            drawRoundRect(
                                color = theme.textPrimary,
                                topLeft = Offset(x - 1f, y - 1f),
                                size = Size(barW + 2f, barH + 2f),
                                cornerRadius = CornerRadius(7f, 7f),
                                style = Stroke(width = 2f)
                            )
                        }
                        if (idx == 0 || idx == buckets.lastIndex || idx % labelStep == 0) {
                            textPaint.textAlign = android.graphics.Paint.Align.CENTER
                            drawContext.canvas.nativeCanvas.drawText(
                                bucket.label,
                                cx,
                                size.height - 6f,
                                textPaint
                            )
                        }
                    }
                } else {
                    val gap = 4f
                    val pairW = (slotW * 0.74f).coerceIn(16f, 64f)
                    val subW = ((pairW - gap) / 2f).coerceAtLeast(6f)
                    buckets.forEachIndexed { idx, bucket ->
                        val cx = padLeft + slotW * idx + slotW / 2f
                        val isSel = clampedIdx == idx

                        if (bucket.consumption > 1e-9) {
                            val ratio = (bucket.consumption / maxVal).toFloat().coerceIn(0f, 1f)
                            val barH = (plotH * ratio).coerceAtLeast(4f)
                            val xLeft = cx - gap / 2f - subW
                            val y = padTop + plotH - barH
                            drawRoundRect(
                                color = if (isSel) accent else accent.copy(alpha = if (clampedIdx == null) 0.88f else 0.45f),
                                topLeft = Offset(xLeft, y),
                                size = Size(subW, barH),
                                cornerRadius = CornerRadius(5f, 5f)
                            )
                            if (isSel) {
                                drawRoundRect(
                                    color = theme.textPrimary,
                                    topLeft = Offset(xLeft - 1f, y - 1f),
                                    size = Size(subW + 2f, barH + 2f),
                                    cornerRadius = CornerRadius(6f, 6f),
                                    style = Stroke(width = 1.8f)
                                )
                            }
                        }

                        if (bucket.feedIn > 1e-9) {
                            val fiRatio = (bucket.feedIn / maxVal).toFloat().coerceIn(0f, 1f)
                            val fiBarH = (plotH * fiRatio).coerceAtLeast(4f)
                            val xRight = cx + gap / 2f
                            val yFi = padTop + plotH - fiBarH
                            drawRoundRect(
                                color = if (isSel) feedInColor else feedInColor.copy(alpha = if (clampedIdx == null) 0.88f else 0.45f),
                                topLeft = Offset(xRight, yFi),
                                size = Size(subW, fiBarH),
                                cornerRadius = CornerRadius(5f, 5f)
                            )
                            if (isSel) {
                                drawRoundRect(
                                    color = theme.textPrimary,
                                    topLeft = Offset(xRight - 1f, yFi - 1f),
                                    size = Size(subW + 2f, fiBarH + 2f),
                                    cornerRadius = CornerRadius(6f, 6f),
                                    style = Stroke(width = 1.8f)
                                )
                            }
                        }

                        if (idx == 0 || idx == buckets.lastIndex || idx % labelStep == 0) {
                            textPaint.textAlign = android.graphics.Paint.Align.CENTER
                            drawContext.canvas.nativeCanvas.drawText(
                                bucket.label,
                                cx,
                                size.height - 6f,
                                textPaint
                            )
                        }
                    }
                }
            }
        }
    } else {
        // Linien-/Flächendiagramm für Zählerstand oder Ø/Tag
        val pts = if (chartMode == "DAILY") {
            stats.points.filter {
                (it.dailyAvg != null && !it.isReset && !it.isAnomalyNegative) ||
                    (meterType == MeterType.STROM && it.feedInDailyAvg != null && !it.isReset && !it.isFeedInAnomalyNegative)
            }
        } else {
            stats.points
        }
        if (pts.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(92.dp)
                    .background(theme.bgSlate, RoundedCornerShape(10.dp))
                    .border(1.dp, theme.borderSlate, RoundedCornerShape(10.dp))
                    .padding(12.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (chartMode == "DAILY") {
                        "Mindestens 2 Stände für Tagesverbrauch nötig."
                    } else {
                        "Noch keine ${meterType.label}-Stände im Zeitraum."
                    },
                    color = theme.textSecondary,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center
                )
            }
            return
        }

        val hasFeedInSeries = if (chartMode == "DAILY") {
            meterType == MeterType.STROM && pts.any { it.feedInDailyAvg != null && !it.isFeedInAnomalyNegative }
        } else {
            meterType == MeterType.STROM && pts.any { it.reading.feedInValue != null }
        }
        val useDualAxis = chartMode == "READING" && hasFeedInSeries

        val primaryValues = if (chartMode == "DAILY") {
            pts.mapNotNull { if (!it.isReset && !it.isAnomalyNegative) it.dailyAvg else null }
        } else {
            pts.map { it.reading.value }
        }
        val dailyFeedInValues = if (chartMode == "DAILY" && hasFeedInSeries) {
            pts.mapNotNull { if (!it.isReset && !it.isFeedInAnomalyNegative) it.feedInDailyAvg else null }
        } else {
            emptyList()
        }
        val minVal: Double
        val maxVal: Double
        if (chartMode == "DAILY") {
            val rawMax = (primaryValues + dailyFeedInValues).maxOrNull() ?: 0.0
            minVal = 0.0
            maxVal = if (rawMax < 1e-6) 10.0 else rawMax * 1.15
        } else {
            val rawMin = primaryValues.minOrNull() ?: 0.0
            val rawMax = primaryValues.maxOrNull() ?: 1.0
            minVal = (rawMin - max(1.0, (rawMax - rawMin) * 0.12)).coerceAtLeast(0.0)
            maxVal = if (abs(rawMax - minVal) < 1e-6) rawMax + 10.0 else rawMax + (rawMax - minVal) * 0.12
        }
        val span = (maxVal - minVal).coerceAtLeast(1e-6)

        val readingFeedInValues = if (useDualAxis) pts.mapNotNull { it.reading.feedInValue } else emptyList()
        val fiRawMin = readingFeedInValues.minOrNull() ?: 0.0
        val fiRawMax = readingFeedInValues.maxOrNull() ?: 1.0
        val fiMin = if (useDualAxis) (fiRawMin - max(1.0, (fiRawMax - fiRawMin) * 0.12)).coerceAtLeast(0.0) else 0.0
        val fiMax = if (useDualAxis) {
            if (abs(fiRawMax - fiMin) < 1e-6) fiRawMax + 10.0 else fiRawMax + (fiRawMax - fiMin) * 0.12
        } else 1.0
        val fiSpan = (fiMax - fiMin).coerceAtLeast(1e-6)

        val clampedIdx = selectedIdx?.takeIf { it in pts.indices }
        val activePt = clampedIdx?.let { pts[it] } ?: pts.last()
        val activeRemarks = allRemarksForReading(activePt.reading)

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(theme.bgSlate, RoundedCornerShape(8.dp))
                    .clickable { onEditReading(activePt.reading) }
                    .padding(horizontal = 9.dp, vertical = 5.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${formatMeterDateDe(activePt.reading.dateIso)}${if (activePt.reading.timeHm.isNotBlank()) " ${activePt.reading.timeHm}" else ""}",
                            color = theme.textSecondary,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        val rightLabel = when {
                            chartMode == "DAILY" && activePt.dailyAvg != null ->
                                "${formatMeterNumberDe(activePt.dailyAvg, 2)} $unit/Tag"
                            chartMode == "DAILY" ->
                                "–"
                            activePt.isReset ->
                                "${formatMeterNumberDe(activePt.reading.value)} $unit (Wechsel)"
                            activePt.delta != null && !activePt.isAnomalyNegative ->
                                "${formatMeterNumberDe(activePt.reading.value)} $unit (+${formatMeterNumberDe(activePt.delta, 1)})"
                            else ->
                                "${formatMeterNumberDe(activePt.reading.value)} $unit"
                        }
                        Text(
                            text = rightLabel,
                            color = accent,
                            fontSize = 11.2.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    CompactButton("✏️ Ändern") {
                        onEditReading(activePt.reading)
                    }
                }
                if (chartMode == "DAILY" && meterType == MeterType.STROM) {
                    if (activePt.feedInDailyAvg != null && !activePt.isFeedInAnomalyNegative) {
                        val fiStandSuffix = activePt.reading.feedInValue?.let {
                            " • Stand: ${formatMeterNumberDe(it, 2)} $unit"
                        } ?: ""
                        Text(
                            text = "☀️ Rückspeisung: ${formatMeterNumberDe(activePt.feedInDailyAvg, 2)} $unit/Tag$fiStandSuffix",
                            color = feedInTextColor,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    } else if (activePt.reading.feedInValue != null) {
                        Text(
                            text = "☀️ Rückspeisung: ${formatMeterNumberDe(activePt.reading.feedInValue, 2)} $unit",
                            color = feedInTextColor,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                } else if (meterType == MeterType.STROM && activePt.reading.feedInValue != null) {
                    val fiDeltaSuffix = if (activePt.feedInDelta != null && !activePt.isFeedInAnomalyNegative) {
                        " (+${formatMeterNumberDe(activePt.feedInDelta, 1)})"
                    } else ""
                    Text(
                        text = "☀️ Rückspeisung: ${formatMeterNumberDe(activePt.reading.feedInValue, 2)} $unit$fiDeltaSuffix",
                        color = feedInTextColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                if (activePt.delta != null && !activePt.isReset && !activePt.isAnomalyNegative && price != null) {
                    Text(
                        text = "Abschnitt: ${activePt.days}T • Ø ${formatMeterNumberDe(activePt.dailyAvg ?: 0.0, 2)} $unit/Tag • ≈ ${formatCurrencyDe(activePt.delta * price)}",
                        color = theme.textMuted,
                        fontSize = 10.sp
                    )
                }
                if (activePt.reading.plausibilityIgnored) {
                    Text(
                        text = "🙈 Prüfung ignoriert",
                        color = theme.textMuted,
                        fontSize = 10.sp
                    )
                }
                if (activeRemarks.isNotEmpty()) {
                    Text(
                        text = "📝 ${activeRemarks.joinToString(" • ")}",
                        color = theme.textSecondary,
                        fontSize = 10.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (hasFeedInSeries) {
                MeterChartLegendRow(
                    primaryColor = accent,
                    primaryLabel = if (chartMode == "DAILY") "Verbrauch/Tag" else "Bezug",
                    secondaryColor = feedInColor,
                    secondaryLabel = if (chartMode == "DAILY") "Rückspeisung/Tag" else "Rückspeisung (rechts)",
                    theme = theme
                )
            }

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(chartHeight)
                    .pointerInput(pts, useDualAxis) {
                        detectTapGestures { offset ->
                            val padLeft = 62f
                            val padRight = if (useDualAxis) 62f else 18f
                            val plotW = (size.width - padLeft - padRight).coerceAtLeast(1f)
                            if (pts.size == 1) {
                                selectedIdx = 0
                            } else {
                                val relX = (offset.x - padLeft).coerceIn(0f, plotW)
                                val idx = ((relX / plotW) * (pts.size - 1)).roundToInt().coerceIn(0, pts.lastIndex)
                                selectedIdx = idx
                            }
                        }
                    }
            ) {
                val padLeft = 62f
                val padRight = if (useDualAxis) 62f else 18f
                val padTop = 18f
                val padBottom = 34f
                val plotW = (size.width - padLeft - padRight).coerceAtLeast(1f)
                val plotH = (size.height - padTop - padBottom).coerceAtLeast(1f)

                val textPaint = android.graphics.Paint().apply {
                    color = labelColorArgb
                    textSize = 22f
                    isAntiAlias = true
                }
                val feedInPaint = android.graphics.Paint().apply {
                    color = feedInLabelColorArgb
                    textSize = 21f
                    isAntiAlias = true
                    textAlign = android.graphics.Paint.Align.LEFT
                }

                val gridSteps = 4
                for (i in 0..gridSteps) {
                    val frac = i.toFloat() / gridSteps.toFloat()
                    val y = padTop + plotH * (1f - frac)
                    drawLine(
                        color = gridColor,
                        start = Offset(padLeft, y),
                        end = Offset(size.width - padRight, y),
                        strokeWidth = 1.2f,
                        pathEffect = if (i == 0) null else PathEffect.dashPathEffect(floatArrayOf(8f, 8f))
                    )
                    val v = minVal + span * frac
                    val lbl = formatMeterNumberDe(v, if (span >= 50) 0 else 1)
                    textPaint.textAlign = android.graphics.Paint.Align.RIGHT
                    drawContext.canvas.nativeCanvas.drawText(lbl, padLeft - 8f, y + 7f, textPaint)

                    if (useDualAxis) {
                        val fv = fiMin + fiSpan * frac
                        val flbl = formatMeterNumberDe(fv, if (fiSpan >= 50) 0 else 1)
                        drawContext.canvas.nativeCanvas.drawText(flbl, size.width - padRight + 8f, y + 7f, feedInPaint)
                    }
                }

                fun xForIndex(idx: Int): Float = if (pts.size == 1) {
                    padLeft + plotW / 2f
                } else {
                    padLeft + (idx.toFloat() / (pts.size - 1).toFloat()) * plotW
                }

                // Selected vertical guideline
                if (clampedIdx != null) {
                    val selX = xForIndex(clampedIdx)
                    drawLine(
                        color = accent.copy(alpha = 0.5f),
                        start = Offset(selX, padTop),
                        end = Offset(selX, padTop + plotH),
                        strokeWidth = 2f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f))
                    )
                }

                // Primary series (Bezug / Verbrauch)
                val primaryCoords = pts.mapIndexedNotNull { idx, pt ->
                    val v = if (chartMode == "DAILY") {
                        if (!pt.isReset && !pt.isAnomalyNegative) pt.dailyAvg else null
                    } else {
                        pt.reading.value
                    } ?: return@mapIndexedNotNull null
                    val norm = ((v - minVal) / span).toFloat().coerceIn(0f, 1f)
                    val y = padTop + plotH * (1f - norm)
                    Triple(idx, Offset(xForIndex(idx), y), pt)
                }

                if (primaryCoords.size >= 2) {
                    val linePath = Path().apply {
                        moveTo(primaryCoords.first().second.x, primaryCoords.first().second.y)
                        for (i in 1 until primaryCoords.size) {
                            lineTo(primaryCoords[i].second.x, primaryCoords[i].second.y)
                        }
                    }
                    val areaPath = Path().apply {
                        addPath(linePath)
                        lineTo(primaryCoords.last().second.x, padTop + plotH)
                        lineTo(primaryCoords.first().second.x, padTop + plotH)
                        close()
                    }
                    drawPath(
                        path = areaPath,
                        brush = Brush.verticalGradient(
                            colors = listOf(accent.copy(alpha = 0.28f), accent.copy(alpha = 0.02f)),
                            startY = padTop,
                            endY = padTop + plotH
                        )
                    )
                    drawPath(
                        path = linePath,
                        color = accent,
                        style = Stroke(width = 4.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                }

                // Secondary series (Rückspeisung in Emerald Green)
                val feedInCoords = if (hasFeedInSeries) {
                    pts.mapIndexedNotNull { idx, pt ->
                        val fv = if (chartMode == "DAILY") {
                            if (!pt.isReset && !pt.isFeedInAnomalyNegative) pt.feedInDailyAvg else null
                        } else {
                            pt.reading.feedInValue
                        } ?: return@mapIndexedNotNull null
                        val norm = if (useDualAxis) {
                            ((fv - fiMin) / fiSpan).toFloat().coerceIn(0f, 1f)
                        } else {
                            ((fv - minVal) / span).toFloat().coerceIn(0f, 1f)
                        }
                        val y = padTop + plotH * (1f - norm)
                        Pair(idx, Offset(xForIndex(idx), y))
                    }
                } else emptyList()

                if (feedInCoords.size >= 2) {
                    val fiLinePath = Path().apply {
                        moveTo(feedInCoords.first().second.x, feedInCoords.first().second.y)
                        for (i in 1 until feedInCoords.size) {
                            lineTo(feedInCoords[i].second.x, feedInCoords[i].second.y)
                        }
                    }
                    val fiAreaPath = Path().apply {
                        addPath(fiLinePath)
                        lineTo(feedInCoords.last().second.x, padTop + plotH)
                        lineTo(feedInCoords.first().second.x, padTop + plotH)
                        close()
                    }
                    drawPath(
                        path = fiAreaPath,
                        brush = Brush.verticalGradient(
                            colors = listOf(feedInColor.copy(alpha = 0.16f), feedInColor.copy(alpha = 0.01f)),
                            startY = padTop,
                            endY = padTop + plotH
                        )
                    )
                    drawPath(
                        path = fiLinePath,
                        color = feedInColor,
                        style = Stroke(width = 4f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                }

                // Primary dots
                primaryCoords.forEach { (idx, pos, pt) ->
                    val hasRemarks = allRemarksForReading(pt.reading).isNotEmpty()
                    val isSel = clampedIdx == idx
                    if (hasRemarks || pt.isReset) {
                        drawCircle(
                            color = Color(0xFFF59E0B),
                            radius = if (isSel) 11f else 8.5f,
                            center = pos,
                            style = Stroke(width = 2.5f)
                        )
                    }
                    drawCircle(
                        color = theme.cardSlate,
                        radius = if (isSel) 8f else 5.5f,
                        center = pos
                    )
                    drawCircle(
                        color = if (pt.isAnomalyNegative) Color(0xFFDC2626) else accent,
                        radius = if (isSel) 6f else 4f,
                        center = pos
                    )
                }

                // Feed-in dots
                feedInCoords.forEach { (idx, pos) ->
                    val isSel = clampedIdx == idx
                    drawCircle(
                        color = theme.cardSlate,
                        radius = if (isSel) 7.5f else 5.2f,
                        center = pos
                    )
                    drawCircle(
                        color = feedInColor,
                        radius = if (isSel) 5.5f else 3.8f,
                        center = pos
                    )
                }

                // X-axis date labels across all pts
                val labelStep = max(1, (pts.size + 3) / 4)
                pts.forEachIndexed { idx, pt ->
                    if (idx == 0 || idx == pts.lastIndex || idx % labelStep == 0) {
                        val dParts = pt.reading.dateIso.split("-")
                        val shortDate = if (dParts.size == 3) "${dParts[2]}.${dParts[1]}." else pt.reading.dateIso
                        textPaint.textAlign = android.graphics.Paint.Align.CENTER
                        drawContext.canvas.nativeCanvas.drawText(shortDate, xForIndex(idx), size.height - 6f, textPaint)
                    }
                }
            }
        }
    }
}

@Composable
private fun StatMiniTile(
    label: String,
    value: String,
    sub: String = "",
    valueColor: Color,
    theme: AppThemeSpec,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .background(theme.bgSlate, RoundedCornerShape(9.dp))
            .border(1.dp, theme.borderSlate, RoundedCornerShape(9.dp))
            .padding(horizontal = 9.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(label, color = theme.textMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(value, color = valueColor, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (sub.isNotBlank()) {
            Text(sub, color = theme.textSecondary, fontSize = 9.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun MetersScreen(
    themeSpec: AppThemeSpec,
    readings: List<MeterReadingEntity>,
    reminders: List<MeterReminderEntity>,
    configs: Map<String, MeterConfig>,
    initialCaptureRequest: MeterCaptureRequest? = null,
    onConsumeCaptureRequest: () -> Unit = {},
    onUpsertReading: (MeterReadingEntity) -> Unit,
    onDeleteReading: (MeterReadingEntity) -> Unit,
    onUpsertReminder: (MeterReminderEntity) -> Unit,
    onDeleteReminder: (MeterReminderEntity) -> Unit,
    onSaveConfigs: (Map<String, MeterConfig>) -> Unit,
    onConfirmDelete: (String, () -> Unit) -> Unit,
    onImportReadings: (List<MeterReadingEntity>) -> Unit = {}
) {
    val context = LocalContext.current
    var selectedFilter by remember { mutableStateOf("ALL") } // "ALL" | "STROM" | "GAS" | "WASSER"
    var timeframe by remember { mutableStateOf("ALL") } // "6M" | "1Y" | "ALL"
    var chartMode by remember { mutableStateOf("CONSUMPTION") } // "CONSUMPTION" | "READING" | "DAILY"
    var searchQuery by remember { mutableStateOf("") }

    var showReadingDialog by remember { mutableStateOf(false) }
    var editingReading by remember { mutableStateOf<MeterReadingEntity?>(null) }
    var captureDefaultMeterType by remember { mutableStateOf(MeterType.STROM.id) }
    var captureLinkedReminderId by remember { mutableStateOf<Long?>(null) }

    var showReminderDialog by remember { mutableStateOf(false) }
    var editingReminder by remember { mutableStateOf<MeterReminderEntity?>(null) }

    var showConfigDialog by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }
    var lightboxReading by remember { mutableStateOf<MeterReadingEntity?>(null) }

    LaunchedEffect(initialCaptureRequest) {
        if (initialCaptureRequest != null) {
            editingReading = null
            captureDefaultMeterType = when (initialCaptureRequest.meterType.uppercase()) {
                MeterType.GAS.id -> MeterType.GAS.id
                MeterType.WASSER.id -> MeterType.WASSER.id
                else -> MeterType.STROM.id
            }
            captureLinkedReminderId = initialCaptureRequest.reminderId
            showReadingDialog = true
            onConsumeCaptureRequest()
        }
    }

    val statsByType = remember(readings, configs, timeframe) {
        MeterType.values().associateWith { mt ->
            val cfg = configs[mt.id] ?: MeterConfig(meterType = mt.id, unit = mt.defaultUnit)
            MeterAnalyticsEngine.computeStats(mt, readings, cfg, timeframe)
        }
    }

    // Map für schnelle Delta-Anzeige im Verlauf
    val pointByReadingId = remember(statsByType) {
        val map = mutableMapOf<Long, MeterDeltaPoint>()
        statsByType.values.forEach { st ->
            st.points.forEach { pt ->
                if (pt.reading.id > 0L) map[pt.reading.id] = pt
            }
        }
        map
    }

    // Alle Punkte unabhängig vom Zeitraum für Delta-Badges im Verlauf
    val fullDeltaByReadingId = remember(readings, configs) {
        val map = mutableMapOf<Long, MeterDeltaPoint>()
        MeterType.values().forEach { mt ->
            val cfg = configs[mt.id] ?: MeterConfig(meterType = mt.id, unit = mt.defaultUnit)
            val fullStats = MeterAnalyticsEngine.computeStats(mt, readings, cfg, "ALL")
            fullStats.points.forEach { pt ->
                if (pt.reading.id > 0L) map[pt.reading.id] = pt
            }
        }
        map
    }

    val filteredReadings = remember(readings, selectedFilter, searchQuery) {
        val q = searchQuery.trim().lowercase()
        readings.filter { r ->
            val matchesType = selectedFilter == "ALL" || r.meterType.equals(selectedFilter, ignoreCase = true)
            if (!matchesType) return@filter false
            if (q.isBlank()) return@filter true
            val mt = MeterType.fromId(r.meterType)
            val remarksText = allRemarksForReading(r).joinToString(" ").lowercase()
            val feedInMatch = r.feedInValue?.let { fv ->
                "rückspeisung".contains(q) || "einspeisung".contains(q) ||
                    formatMeterNumberDe(fv).contains(q) || formatInputNumberDe(fv).contains(q)
            } == true
            mt.label.lowercase().contains(q) ||
                formatMeterDateDe(r.dateIso).contains(q) ||
                r.dateIso.contains(q) ||
                formatMeterNumberDe(r.value).contains(q) ||
                formatInputNumberDe(r.value).contains(q) ||
                feedInMatch ||
                remarksText.contains(q)
        }
    }

    val visibleReminders = remember(reminders, selectedFilter) {
        reminders.filter { rem ->
            selectedFilter == "ALL" ||
                rem.meterType.equals("ALL", ignoreCase = true) ||
                rem.meterType.equals(selectedFilter, ignoreCase = true)
        }.sortedWith(compareBy<MeterReminderEntity> { !it.enabled }.thenBy { it.nextDateIso })
    }

    val totalEstMonthlyCost = remember(statsByType) {
        val list = statsByType.values.mapNotNull { it.estMonthlyCost }
        if (list.isEmpty()) null else list.sum()
    }
    val totalEstAnnualCost = remember(statsByType) {
        val list = statsByType.values.mapNotNull { it.estAnnualCost }
        if (list.isEmpty()) null else list.sum()
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        // 1. Header
        item(key = "meter_header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "⚡ Zählerstände",
                        color = themeSpec.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    InfoHintIcon(
                        title = "Gas, Wasser & Strom",
                        text = "Erfasse deine Zählerstände manuell oder per Foto mit automatischer Texterkennung. Diagramm, Verbrauch, Jahresprognose und Erinnerungen aktualisieren sich sofort."
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    CompactButton("+ Ablesen") {
                        editingReading = null
                        captureLinkedReminderId = null
                        captureDefaultMeterType = if (selectedFilter == "ALL") MeterType.STROM.id else selectedFilter
                        showReadingDialog = true
                    }
                    CompactButton("📥") {
                        showImportDialog = true
                    }
                    CompactButton("🔔") {
                        editingReminder = null
                        showReminderDialog = true
                    }
                    CompactButton("⚙") {
                        showConfigDialog = true
                    }
                }
            }
        }

        // 2. 3 KPI-Karten (Strom, Gas, Wasser)
        item(key = "meter_kpi_cards") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                MeterType.values().forEach { mt ->
                    val stats = statsByType[mt]!!
                    val cfg = configs[mt.id] ?: MeterConfig(meterType = mt.id, unit = mt.defaultUnit)
                    val accent = Color(mt.colorHex)
                    val isSel = selectedFilter == mt.id
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .background(
                                if (isSel) accent.copy(alpha = if (themeSpec.isLight) 0.12f else 0.18f) else themeSpec.cardSlate,
                                RoundedCornerShape(11.dp)
                            )
                            .border(
                                if (isSel) 1.8.dp else 1.dp,
                                if (isSel) accent else themeSpec.borderSlate,
                                RoundedCornerShape(11.dp)
                            )
                            .clip(RoundedCornerShape(11.dp))
                            .clickable {
                                selectedFilter = if (selectedFilter == mt.id) "ALL" else mt.id
                            }
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp)
                                .background(accent, RoundedCornerShape(2.dp))
                        )
                        Spacer(modifier = Modifier.height(1.dp))
                        Text(
                            text = "${mt.icon} ${cfg.displayName()}",
                            color = themeSpec.textSecondary,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = stats.latestReading?.let {
                                "${formatMeterNumberDe(it.value, 1)}"
                            } ?: "–",
                            color = themeSpec.textPrimary,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = stats.avgPerMonth?.let {
                                "Ø ${formatMeterNumberDe(it, 0)} ${cfg.effectiveUnit()}/M"
                            } ?: cfg.effectiveUnit(),
                            color = if (stats.avgPerMonth != null) accent else themeSpec.textMuted,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (mt == MeterType.STROM && stats.latestFeedInReading?.feedInValue != null) {
                            Text(
                                text = "☀️ ${formatMeterNumberDe(stats.latestFeedInReading.feedInValue, 1)} ${cfg.effectiveUnit()}",
                                color = Color(0xFF059669),
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        // 3. Filter & Zeitraum
        item(key = "meter_filters") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                MeterPill("Alle", selectedFilter == "ALL", themeSpec.accent, themeSpec) {
                    selectedFilter = "ALL"
                }
                MeterType.values().forEach { mt ->
                    MeterPill("${mt.icon} ${mt.label}", selectedFilter == mt.id, Color(mt.colorHex), themeSpec) {
                        selectedFilter = mt.id
                    }
                }
                Spacer(modifier = Modifier.width(6.dp))
                listOf("6M" to "6M", "1Y" to "1J", "ALL" to "Alles").forEach { (id, lbl) ->
                    MeterPill(lbl, timeframe == id, themeSpec.accent, themeSpec) {
                        timeframe = id
                    }
                }
            }
        }

        // 4. Ablese-Erinnerungen
        item(key = "meter_reminders_card") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(themeSpec.cardSlate, RoundedCornerShape(12.dp))
                    .border(1.dp, themeSpec.borderSlate, RoundedCornerShape(12.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "🔔 Ablese-Erinnerungen (${visibleReminders.size})",
                        color = themeSpec.textPrimary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                    CompactButton("+ Erinnerung") {
                        editingReminder = null
                        showReminderDialog = true
                    }
                }
                if (visibleReminders.isEmpty()) {
                    Text(
                        text = "Keine Erinnerung angelegt – tippe auf „+ Erinnerung“, um regelmäßig an das Ablesen erinnert zu werden.",
                        color = themeSpec.textSecondary,
                        fontSize = 11.sp
                    )
                } else {
                    visibleReminders.forEach { rem ->
                        val days = MeterReminderMath.daysUntilReminder(rem)
                        val badgeText = when {
                            !rem.enabled -> "Pausiert"
                            days < 0L -> "Überfällig (${-days}T)"
                            days == 0L -> "Heute!"
                            days == 1L -> "Morgen"
                            else -> "in ${days}T"
                        }
                        val badgeColor = when {
                            !rem.enabled -> themeSpec.textMuted
                            days <= 0L -> Color(0xFFDC2626)
                            days <= 7L -> Color(0xFFD97706)
                            else -> themeSpec.accent
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(themeSpec.bgSlate, RoundedCornerShape(9.dp))
                                .border(
                                    if (rem.enabled && days <= 0L) 1.4.dp else 1.dp,
                                    if (rem.enabled && days <= 0L) Color(0xFFF59E0B) else themeSpec.borderSlate,
                                    RoundedCornerShape(9.dp)
                                )
                                .padding(horizontal = 9.dp, vertical = 7.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable {
                                        editingReminder = rem
                                        showReminderDialog = true
                                    }
                                    .padding(end = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "${meterIconForScope(rem.meterType)} ${rem.title}",
                                        color = if (rem.enabled) themeSpec.textPrimary else themeSpec.textMuted,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    Box(
                                        modifier = Modifier
                                            .background(badgeColor.copy(alpha = 0.16f), RoundedCornerShape(6.dp))
                                            .padding(horizontal = 5.dp, vertical = 1.dp)
                                    ) {
                                        Text(
                                            text = badgeText,
                                            color = badgeColor,
                                            fontSize = 9.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1
                                        )
                                    }
                                }
                                Text(
                                    text = "${formatMeterDateDe(rem.nextDateIso)} • ${"%02d:%02d".format(rem.reminderHour, rem.reminderMinute)} • ${MeterReminderMath.formatReminderRhythm(rem)}",
                                    color = themeSpec.textSecondary,
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (rem.note.isNotBlank()) {
                                    Text(
                                        text = rem.note,
                                        color = themeSpec.textMuted,
                                        fontSize = 10.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                CompactButton("📸") {
                                    editingReading = null
                                    captureDefaultMeterType = if (rem.meterType == "ALL") MeterType.STROM.id else rem.meterType
                                    captureLinkedReminderId = rem.id
                                    showReadingDialog = true
                                }
                                if (rem.isRecurring && rem.enabled && days <= 0L) {
                                    CompactButton("⏭") {
                                        val nextDate = MeterReminderMath.advanceReminderNextDate(rem, LocalDate.now())
                                        onUpsertReminder(
                                            rem.copy(
                                                nextDateIso = nextDate.toString(),
                                                lastCompletedIso = LocalDate.now().toString()
                                            )
                                        )
                                    }
                                }
                                CompactButton("✏️") {
                                    editingReminder = rem
                                    showReminderDialog = true
                                }
                            }
                        }
                    }
                }
            }
        }

        // 5. Diagramm & Auswertung (immer sichtbar)
        item(key = "meter_chart_card") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(themeSpec.cardSlate, RoundedCornerShape(12.dp))
                    .border(1.dp, themeSpec.borderSlate, RoundedCornerShape(12.dp))
                    .padding(11.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "📊 Diagramm & Auswertung",
                        color = themeSpec.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(
                            "CONSUMPTION" to "Verbrauch",
                            "READING" to "Stand",
                            "DAILY" to "Ø/Tag"
                        ).forEach { (id, lbl) ->
                            MeterPill(lbl, chartMode == id, themeSpec.accent, themeSpec) {
                                chartMode = id
                            }
                        }
                    }
                }

                if (selectedFilter == "ALL") {
                    if (totalEstMonthlyCost != null && totalEstAnnualCost != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            StatMiniTile(
                                label = "Geschätzte Kosten / Monat",
                                value = formatCurrencyDe(totalEstMonthlyCost),
                                sub = "Alle Zähler mit Tarif",
                                valueColor = themeSpec.accent,
                                theme = themeSpec,
                                modifier = Modifier.weight(1f)
                            )
                            StatMiniTile(
                                label = "Jahresprognose gesamt",
                                value = formatCurrencyDe(totalEstAnnualCost),
                                sub = "Hochgerechnet auf 365T",
                                valueColor = themeSpec.textPrimary,
                                theme = themeSpec,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    MeterType.values().forEach { mt ->
                        val st = statsByType[mt]!!
                        val cfg = configs[mt.id] ?: MeterConfig(meterType = mt.id, unit = mt.defaultUnit)
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${mt.icon} ${cfg.displayName()} (${st.readingCount})",
                                    color = Color(mt.colorHex),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                st.annualProjection?.let { proj ->
                                    Text(
                                        text = "≈ ${formatMeterNumberDe(proj, 0)} ${cfg.effectiveUnit()}/J." +
                                            (st.estAnnualCost?.let { " • ${formatCurrencyDe(it)}" } ?: ""),
                                        color = themeSpec.textSecondary,
                                        fontSize = 10.sp
                                    )
                                }
                            }
                            MeterSingleChart(
                                stats = st,
                                config = cfg,
                                chartMode = chartMode,
                                theme = themeSpec,
                                compact = true,
                                onEditReading = { r ->
                                    editingReading = r
                                    captureLinkedReminderId = null
                                    showReadingDialog = true
                                }
                            )
                        }
                    }
                } else {
                    val mt = MeterType.fromId(selectedFilter)
                    val st = statsByType[mt]!!
                    val cfg = configs[mt.id] ?: MeterConfig(meterType = mt.id, unit = mt.defaultUnit)
                    val accent = Color(mt.colorHex)
                    val unit = cfg.effectiveUnit()

                    MeterSingleChart(
                        stats = st,
                        config = cfg,
                        chartMode = chartMode,
                        theme = themeSpec,
                        compact = false,
                        onEditReading = { r ->
                            editingReading = r
                            captureLinkedReminderId = null
                            showReadingDialog = true
                        }
                    )

                    // 2-Spalten-Auswertung
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            val trendStr = st.trendPercent?.let { pct ->
                                val sign = if (pct >= 0) "▲ +" else "▼ "
                                "$sign${formatMeterNumberDe(pct, 1)} %"
                            } ?: st.lastDeltaDays?.let { "über ${it} Tage" }.orEmpty()
                            StatMiniTile(
                                label = "Letzter Verbrauch",
                                value = st.lastDelta?.let { "${formatMeterNumberDe(it, 1)} $unit" } ?: "–",
                                sub = trendStr,
                                valueColor = accent,
                                theme = themeSpec,
                                modifier = Modifier.weight(1f)
                            )
                            StatMiniTile(
                                label = "Ø Tag / Monat",
                                value = st.avgPerMonth?.let { "${formatMeterNumberDe(it, 1)} $unit/M" } ?: "–",
                                sub = st.avgPerDay?.let { "Ø ${formatMeterNumberDe(it, 2)} $unit/Tag" }.orEmpty(),
                                valueColor = themeSpec.textPrimary,
                                theme = themeSpec,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            val projSub = if (mt == MeterType.GAS && st.gasAnnualKwh != null) {
                                "≈ ${formatMeterNumberDe(st.gasAnnualKwh, 0)} kWh/J. (Faktor ${formatMeterNumberDe(cfg.gasKwhFactor, 1)})"
                            } else {
                                "Hochrechnung auf 365T"
                            }
                            StatMiniTile(
                                label = "Jahresprognose",
                                value = st.annualProjection?.let { "${formatMeterNumberDe(it, 0)} $unit" } ?: "–",
                                sub = projSub,
                                valueColor = themeSpec.textPrimary,
                                theme = themeSpec,
                                modifier = Modifier.weight(1f)
                            )
                            StatMiniTile(
                                label = if (st.estMonthlyCost != null) "Geschätzte Kosten" else "Gesamt (Zeitraum)",
                                value = st.estMonthlyCost?.let { "${formatCurrencyDe(it)} / M" }
                                    ?: "${formatMeterNumberDe(st.totalConsumption, 1)} $unit",
                                sub = st.estAnnualCost?.let { "≈ ${formatCurrencyDe(it)} / Jahr" }
                                    ?: if (st.minDelta != null && st.maxDelta != null) {
                                        "Min ${formatMeterNumberDe(st.minDelta, 1)} • Max ${formatMeterNumberDe(st.maxDelta, 1)}"
                                    } else "${st.readingCount} Stände",
                                valueColor = if (st.estMonthlyCost != null) accent else themeSpec.textPrimary,
                                theme = themeSpec,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (cfg.meterNumber.isNotBlank() || cfg.generalNotes.isNotBlank()) {
                            Text(
                                text = listOfNotNull(
                                    cfg.meterNumber.takeIf { it.isNotBlank() }?.let { "Zählernr.: $it" },
                                    cfg.generalNotes.takeIf { it.isNotBlank() }
                                ).joinToString(" • "),
                                color = themeSpec.textMuted,
                                fontSize = 10.5.sp
                            )
                        }
                    }
                }
            }
        }

        // 6. Verlauf & Suche
        item(key = "meter_history_header") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "📋 Verlauf & Bemerkungen (${filteredReadings.size})",
                    color = themeSpec.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    label = { Text("🔎 Bemerkung, Datum oder Stand suchen…", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        if (filteredReadings.isEmpty()) {
            item(key = "meter_history_empty") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(themeSpec.cardSlate, RoundedCornerShape(10.dp))
                        .border(1.dp, themeSpec.borderSlate, RoundedCornerShape(10.dp))
                        .padding(14.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (readings.isEmpty()) {
                            "Noch keine Zählerstände gespeichert. Tippe oben auf „+ Ablesen“."
                        } else {
                            "Keine Einträge für diesen Filter."
                        },
                        color = themeSpec.textSecondary,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            items(filteredReadings, key = { "mr_${it.id}" }) { r ->
                val mt = MeterType.fromId(r.meterType)
                val accent = Color(mt.colorHex)
                val cfg = configs[mt.id] ?: MeterConfig(meterType = mt.id, unit = mt.defaultUnit)
                val unit = cfg.effectiveUnit()
                val pt = fullDeltaByReadingId[r.id] ?: pointByReadingId[r.id]
                val remarks = allRemarksForReading(r)

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(themeSpec.cardSlate, RoundedCornerShape(11.dp))
                        .border(1.dp, themeSpec.borderSlate, RoundedCornerShape(11.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (r.photoPath.isNotBlank()) {
                            MeterPhotoThumb(
                                photoPath = r.photoPath,
                                sizeDp = 48,
                                borderColor = accent.copy(alpha = 0.6f),
                                onClick = { lightboxReading = r }
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(accent.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(mt.icon, fontSize = 18.sp)
                            }
                        }

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clickable {
                                    editingReading = r
                                    captureLinkedReminderId = null
                                    showReadingDialog = true
                                },
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${formatMeterNumberDe(r.value, 2)} $unit",
                                    color = themeSpec.textPrimary,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = cfg.displayName(),
                                    color = accent,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                            }
                            val deltaBadge = when {
                                pt?.isReset == true -> "🔄 Zählerwechsel"
                                pt?.isAnomalyNegative == true -> "⚠️ Kleiner als vorher"
                                pt?.delta != null -> {
                                    val dailyStr = pt.dailyAvg?.let { " • ${formatMeterNumberDe(it, 2)}/T" }.orEmpty()
                                    "+${formatMeterNumberDe(pt.delta, 1)} $unit$dailyStr"
                                }
                                else -> "Startwert"
                            }
                            Text(
                                text = "${formatMeterDateDe(r.dateIso)}${if (r.timeHm.isNotBlank()) " ${r.timeHm}" else ""} • $deltaBadge",
                                color = if (pt?.isAnomalyNegative == true) Color(0xFFDC2626) else themeSpec.textSecondary,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (mt == MeterType.STROM && r.feedInValue != null) {
                                Text(
                                    text = "☀️ Rückspeisung: ${formatMeterNumberDe(r.feedInValue, 2)} $unit",
                                    color = Color(0xFF059669),
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (r.plausibilityIgnored) {
                                Text(
                                    text = "🙈 Prüfung ignoriert",
                                    color = themeSpec.textMuted,
                                    fontSize = 10.sp,
                                    maxLines = 1
                                )
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            CompactButton("✏️") {
                                editingReading = r
                                captureLinkedReminderId = null
                                showReadingDialog = true
                            }
                            DangerActionButton("🗑️") {
                                onConfirmDelete(
                                    "${mt.label}-Stand vom ${formatMeterDateDe(r.dateIso)} (${formatMeterNumberDe(r.value)} $unit) löschen?"
                                ) {
                                    if (r.photoPath.isNotBlank()) {
                                        MeterPhotoStorage.deletePhotoFile(context, r.photoPath)
                                    }
                                    onDeleteReading(r)
                                }
                            }
                        }
                    }

                    if (remarks.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            remarks.forEach { remText ->
                                Box(
                                    modifier = Modifier
                                        .background(themeSpec.bgSlate, RoundedCornerShape(7.dp))
                                        .border(1.dp, themeSpec.borderSlate, RoundedCornerShape(7.dp))
                                        .padding(horizontal = 7.dp, vertical = 3.dp)
                                ) {
                                    Text(
                                        text = "📝 $remText",
                                        color = themeSpec.textSecondary,
                                        fontSize = 10.5.sp,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item(key = "meter_bottom_spacer") {
            Spacer(modifier = Modifier.height(16.dp))
        }
    }

    // Dialog 1: Zählerstand erfassen / bearbeiten (inkl. Kamera, Galerie & Auto-OCR)
    if (showReadingDialog) {
        MeterReadingEditorDialog(
            themeSpec = themeSpec,
            existing = editingReading,
            defaultMeterType = captureDefaultMeterType,
            linkedReminder = captureLinkedReminderId?.let { id -> reminders.find { it.id == id } },
            allReadings = readings,
            allReminders = reminders,
            configs = configs,
            onDismiss = {
                showReadingDialog = false
                editingReading = null
                captureLinkedReminderId = null
            },
            onSave = { savedReading, reminderToAdvance ->
                onUpsertReading(savedReading)
                if (reminderToAdvance != null) {
                    if (reminderToAdvance.isRecurring) {
                        val nextD = MeterReminderMath.advanceReminderNextDate(reminderToAdvance, LocalDate.now())
                        onUpsertReminder(
                            reminderToAdvance.copy(
                                nextDateIso = nextD.toString(),
                                lastCompletedIso = LocalDate.now().toString()
                            )
                        )
                    } else {
                        onUpsertReminder(
                            reminderToAdvance.copy(
                                enabled = false,
                                lastCompletedIso = LocalDate.now().toString()
                            )
                        )
                    }
                }
                showReadingDialog = false
                editingReading = null
                captureLinkedReminderId = null
            },
            onOpenLightbox = { readingForPreview ->
                lightboxReading = readingForPreview
            }
        )
    }

    // Dialog 2: Zählerfoto Vollbildansicht
    lightboxReading?.let { lbReading ->
        MeterPhotoLightboxDialog(
            reading = lbReading,
            config = configs[lbReading.meterType] ?: MeterConfig(meterType = lbReading.meterType),
            themeSpec = themeSpec,
            onDismiss = { lightboxReading = null }
        )
    }

    // Dialog 3: Ablese-Erinnerung anlegen / bearbeiten
    if (showReminderDialog) {
        MeterReminderEditorDialog(
            themeSpec = themeSpec,
            existing = editingReminder,
            defaultScope = selectedFilter,
            onDismiss = {
                showReminderDialog = false
                editingReminder = null
            },
            onSave = { rem ->
                onUpsertReminder(rem)
                showReminderDialog = false
                editingReminder = null
            },
            onDelete = { rem ->
                onConfirmDelete("Erinnerung „${rem.title}“ löschen?") {
                    onDeleteReminder(rem)
                    showReminderDialog = false
                    editingReminder = null
                }
            }
        )
    }

    // Dialog 4: Tarife & Zähler-Stammdaten
    if (showConfigDialog) {
        MeterConfigsEditorDialog(
            themeSpec = themeSpec,
            configs = configs,
            onDismiss = { showConfigDialog = false },
            onSave = { updated ->
                onSaveConfigs(updated)
                showConfigDialog = false
            }
        )
    }

    if (showImportDialog) {
        MeterImportDialog(
            themeSpec = themeSpec,
            existingReadings = readings,
            configs = configs,
            defaultMeterType = if (selectedFilter == "ALL") MeterType.STROM.id else selectedFilter,
            onDismiss = { showImportDialog = false },
            onImportReadings = { list -> onImportReadings(list) },
            onUpdateExistingReading = { updated -> onUpsertReading(updated) }
        )
    }
}

@Composable
private fun MeterReadingEditorDialog(
    themeSpec: AppThemeSpec,
    existing: MeterReadingEntity?,
    defaultMeterType: String,
    linkedReminder: MeterReminderEntity?,
    allReadings: List<MeterReadingEntity>,
    allReminders: List<MeterReminderEntity>,
    configs: Map<String, MeterConfig>,
    onDismiss: () -> Unit,
    onSave: (MeterReadingEntity, MeterReminderEntity?) -> Unit,
    onOpenLightbox: (MeterReadingEntity) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var meterTypeId by remember { mutableStateOf(existing?.meterType ?: defaultMeterType) }
    var valueText by remember { mutableStateOf(existing?.let { formatInputNumberDe(it.value) }.orEmpty()) }
    var feedInText by remember { mutableStateOf(existing?.feedInValue?.let { formatInputNumberDe(it) }.orEmpty()) }
    var plausibilityIgnored by remember { mutableStateOf(existing?.plausibilityIgnored ?: false) }
    var dateIso by remember { mutableStateOf(existing?.dateIso ?: LocalDate.now().toString()) }
    var timeHm by remember {
        mutableStateOf(
            existing?.timeHm ?: LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
        )
    }
    var isMeterReset by remember { mutableStateOf(existing?.isMeterReset ?: false) }
    var remarks by remember { mutableStateOf(existing?.let { allRemarksForReading(it) } ?: emptyList()) }
    var customRemarkInput by remember { mutableStateOf("") }
    var photoPath by remember { mutableStateOf(existing?.photoPath.orEmpty()) }
    var newlyCreatedPhotoPath by remember { mutableStateOf("") }
    var photoSizeBytes by remember {
        mutableStateOf(if (existing?.photoPath?.isNotBlank() == true) MeterPhotoStorage.getPhotoSizeBytes(context, existing.photoPath) else 0L)
    }
    var ocrRawText by remember { mutableStateOf(existing?.ocrRawText.orEmpty()) }
    var ocrStatus by remember { mutableStateOf("") }
    var ocrCandidates by remember { mutableStateOf<List<MeterOcrCandidate>>(emptyList()) }
    var isRunningOcr by remember { mutableStateOf(false) }
    var showRawOcr by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf("") }

    val matchingDueReminder = remember(linkedReminder, allReminders, meterTypeId) {
        linkedReminder ?: allReminders.firstOrNull { rem ->
            rem.enabled &&
                (rem.meterType == "ALL" || rem.meterType.equals(meterTypeId, ignoreCase = true)) &&
                MeterReminderMath.daysUntilReminder(rem) <= rem.leadDays.coerceAtLeast(0).toLong()
        }
    }
    var advanceReminderChecked by remember(matchingDueReminder?.id) {
        mutableStateOf(matchingDueReminder != null && existing == null)
    }

    val currentMeter = MeterType.fromId(meterTypeId)
    val currentConfig = configs[currentMeter.id] ?: MeterConfig(meterType = currentMeter.id, unit = currentMeter.defaultUnit)
    val prevReading = remember(allReadings, meterTypeId, dateIso, existing?.id) {
        allReadings
            .filter {
                it.id != (existing?.id ?: -1L) &&
                    it.meterType.equals(meterTypeId, ignoreCase = true) &&
                    it.dateIso <= dateIso
            }
            .sortedWith(compareBy<MeterReadingEntity> { it.dateIso }.thenBy { it.createdAtEpochMs }.thenBy { it.id })
            .lastOrNull()
    }

    fun runOcrOnBitmap(bitmap: Bitmap) {
        isRunningOcr = true
        ocrStatus = "🔍 Zählerstand wird ausgelesen…"
        ocrCandidates = emptyList()
        scope.launch {
            val result = MeterOcrEngine.recognizeMeterFromBitmap(
                bitmap = bitmap,
                meterType = currentMeter,
                previousValue = prevReading?.value,
                meterNumber = currentConfig.meterNumber
            )
            ocrRawText = result.rawText
            ocrCandidates = result.candidates
            ocrStatus = result.statusMessage
            if (result.bestValue != null && valueText.isBlank()) {
                valueText = formatInputNumberDe(result.bestValue)
            } else if (result.bestValue != null) {
                valueText = formatInputNumberDe(result.bestValue)
            }
            if (currentMeter == MeterType.STROM && result.detectedFeedInValue != null && feedInText.isBlank()) {
                feedInText = formatInputNumberDe(result.detectedFeedInValue)
            }
            isRunningOcr = false
        }
    }

    fun handleIncomingPhotoUri(uri: android.net.Uri) {
        isRunningOcr = true
        ocrStatus = "📷 Foto wird optimiert & ausgewertet…"
        scope.launch {
            val ocrBitmap = withContext(Dispatchers.IO) {
                MeterPhotoStorage.decodeOrientedBitmap(context, uri, maxDim = 1600)
            }
            if (ocrBitmap == null) {
                isRunningOcr = false
                ocrStatus = "⚠️ Foto konnte nicht geladen werden."
                return@launch
            }
            val saved = withContext(Dispatchers.IO) {
                MeterPhotoStorage.saveCompressedMeterPhoto(context, ocrBitmap)
            }
            if (saved != null) {
                // Altes temporäres Foto dieser Sitzung aufräumen
                if (newlyCreatedPhotoPath.isNotBlank() && newlyCreatedPhotoPath != saved.first) {
                    MeterPhotoStorage.deletePhotoFile(context, newlyCreatedPhotoPath)
                }
                photoPath = saved.first
                newlyCreatedPhotoPath = saved.first
                photoSizeBytes = saved.second.toLong()
            }
            val result = MeterOcrEngine.recognizeMeterFromBitmap(
                bitmap = ocrBitmap,
                meterType = currentMeter,
                previousValue = prevReading?.value,
                meterNumber = currentConfig.meterNumber
            )
            withContext(Dispatchers.IO) {
                ocrBitmap.recycle()
            }
            ocrRawText = result.rawText
            ocrCandidates = result.candidates
            ocrStatus = result.statusMessage
            if (result.bestValue != null) {
                valueText = formatInputNumberDe(result.bestValue)
            }
            if (currentMeter == MeterType.STROM && result.detectedFeedInValue != null && feedInText.isBlank()) {
                feedInText = formatInputNumberDe(result.detectedFeedInValue)
            }
            isRunningOcr = false
        }
    }

    var pendingCameraUri by remember { mutableStateOf<android.net.Uri?>(null) }
    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { ok ->
        val uri = pendingCameraUri
        if (ok && uri != null) {
            handleIncomingPhotoUri(uri)
        }
    }
    val galleryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            handleIncomingPhotoUri(uri)
        }
    }

    Dialog(
        onDismissRequest = {
            if (newlyCreatedPhotoPath.isNotBlank() && newlyCreatedPhotoPath != existing?.photoPath) {
                MeterPhotoStorage.deletePhotoFile(context, newlyCreatedPhotoPath)
            }
            onDismiss()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .widthIn(max = 440.dp)
                .heightIn(max = 720.dp)
                .background(themeSpec.cardSlate, RoundedCornerShape(16.dp))
                .border(1.5.dp, themeSpec.borderSlate, RoundedCornerShape(16.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (existing == null) "⚡ Zählerstand erfassen" else "✏️ Zählerstand bearbeiten",
                    color = themeSpec.textPrimary,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.Bold
                )
                CompactButton("✕") {
                    if (newlyCreatedPhotoPath.isNotBlank() && newlyCreatedPhotoPath != existing?.photoPath) {
                        MeterPhotoStorage.deletePhotoFile(context, newlyCreatedPhotoPath)
                    }
                    onDismiss()
                }
            }
            HorizontalDivider(color = themeSpec.borderSlate)

            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                // Zählerart wählen
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MeterType.values().forEach { mt ->
                        MeterPill(
                            label = "${mt.icon} ${mt.label}",
                            selected = meterTypeId == mt.id,
                            accentColor = Color(mt.colorHex),
                            theme = themeSpec,
                            modifier = Modifier.weight(1f)
                        ) {
                            meterTypeId = mt.id
                        }
                    }
                }

                if (prevReading != null) {
                    Text(
                        text = "Letzter Stand: ${formatMeterNumberDe(prevReading.value)} ${currentConfig.effectiveUnit()} am ${formatMeterDateDe(prevReading.dateIso)}",
                        color = themeSpec.textSecondary,
                        fontSize = 11.sp
                    )
                }

                // Foto & automatische OCR-Auslesung
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(themeSpec.bgSlate, RoundedCornerShape(10.dp))
                        .border(1.dp, themeSpec.borderSlate, RoundedCornerShape(10.dp))
                        .padding(9.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Text(
                        text = "📷 Zählerfoto & Auto-Auslesen",
                        color = themeSpec.textPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        CompactButton("📷 Kamera", modifier = Modifier.weight(1f)) {
                            runCatching {
                                val uri = MeterPhotoStorage.createTempCameraUri(context)
                                pendingCameraUri = uri
                                cameraLauncher.launch(uri)
                            }.onFailure { err ->
                                ocrStatus = "⚠️ Kamera nicht verfügbar: ${err.localizedMessage ?: "Fehler"}"
                            }
                        }
                        CompactButton("🖼️ Galerie", modifier = Modifier.weight(1f)) {
                            runCatching {
                                galleryLauncher.launch("image/*")
                            }.onFailure { err ->
                                ocrStatus = "⚠️ Galerie nicht verfügbar: ${err.localizedMessage ?: "Fehler"}"
                            }
                        }
                    }

                    if (photoPath.isNotBlank()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            MeterPhotoThumb(
                                photoPath = photoPath,
                                sizeDp = 58,
                                borderColor = Color(currentMeter.colorHex),
                                onClick = {
                                    onOpenLightbox(
                                        MeterReadingEntity(
                                            id = existing?.id ?: 0L,
                                            meterType = meterTypeId,
                                            value = parseGermanDecimal(valueText) ?: 0.0,
                                            dateIso = dateIso,
                                            photoPath = photoPath,
                                            remarksJson = serializeRemarksJson(remarks)
                                        )
                                    )
                                }
                            )
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                val kb = (photoSizeBytes / 1024L).coerceAtLeast(1L)
                                Text(
                                    text = "Gespeichert (komprimiert, ~$kb KB)",
                                    color = themeSpec.textSecondary,
                                    fontSize = 10.5.sp
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    CompactButton("🔄 Neu lesen") {
                                        scope.launch {
                                            val bmp = withContext(Dispatchers.IO) {
                                                MeterPhotoStorage.loadBitmap(context, photoPath)
                                            }
                                            if (bmp != null) {
                                                runOcrOnBitmap(bmp)
                                            }
                                        }
                                    }
                                    CompactButton("✕ Foto") {
                                        if (newlyCreatedPhotoPath.isNotBlank() && newlyCreatedPhotoPath == photoPath) {
                                            MeterPhotoStorage.deletePhotoFile(context, newlyCreatedPhotoPath)
                                            newlyCreatedPhotoPath = ""
                                        }
                                        photoPath = ""
                                        photoSizeBytes = 0L
                                        ocrCandidates = emptyList()
                                    }
                                }
                            }
                        }
                    }

                    if (isRunningOcr) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color(currentMeter.colorHex))
                            Text(ocrStatus, color = themeSpec.textSecondary, fontSize = 11.sp)
                        }
                    } else if (ocrStatus.isNotBlank()) {
                        Text(
                            text = ocrStatus,
                            color = if (ocrStatus.startsWith("✅")) themeSpec.treeGreen else themeSpec.textSecondary,
                            fontSize = 11.sp
                        )
                    }

                    if (ocrCandidates.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            ocrCandidates.forEach { cand ->
                                MeterPill(
                                    label = "${cand.formatted} (${cand.reason})",
                                    selected = parseGermanDecimal(valueText)?.let { abs(it - cand.value) < 0.001 } == true,
                                    accentColor = Color(currentMeter.colorHex),
                                    theme = themeSpec
                                ) {
                                    valueText = cand.formatted
                                }
                            }
                        }
                    }

                    if (ocrRawText.isNotBlank()) {
                        Text(
                            text = if (showRawOcr) "▲ Erkannten Rohtext ausblenden" else "▼ Erkannten Rohtext anzeigen",
                            color = themeSpec.accent,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clickable { showRawOcr = !showRawOcr }
                        )
                        if (showRawOcr) {
                            Text(
                                text = ocrRawText,
                                color = themeSpec.textMuted,
                                fontSize = 10.sp
                            )
                        }
                    }
                }

                // Zählerstand Eingabe
                OutlinedTextField(
                    value = valueText,
                    onValueChange = {
                        valueText = it
                        errorMsg = ""
                    },
                    label = { Text("Zählerstand (${currentConfig.effectiveUnit()}) *") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                val parsedLive = parseGermanDecimal(valueText)
                if (parsedLive != null && prevReading != null && !isMeterReset) {
                    val liveDelta = parsedLive - prevReading.value
                    Text(
                        text = if (liveDelta >= 0.0) {
                            "Verbrauch seit ${formatMeterDateDe(prevReading.dateIso)}: +${formatMeterNumberDe(liveDelta, 2)} ${currentConfig.effectiveUnit()}"
                        } else {
                            "⚠️ Kleiner als letzter Stand (${formatMeterNumberDe(prevReading.value)}). Bei Zählerwechsel unten aktivieren."
                        },
                        color = if (liveDelta >= 0.0) themeSpec.treeGreen else Color(0xFFDC2626),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                if (currentMeter == MeterType.STROM) {
                    OutlinedTextField(
                        value = feedInText,
                        onValueChange = {
                            feedInText = it
                            errorMsg = ""
                        },
                        label = { Text("☀️ Rückspeisung (optional, ${currentConfig.effectiveUnit()})") },
                        placeholder = { Text("z. B. 420,5 (2.8.0) – nur erfassen", fontSize = 11.sp) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = if (prevReading?.feedInValue != null) {
                            "Wird nur separat erfasst (nicht verrechnet). Letzte Rückspeisung: ${formatMeterNumberDe(prevReading.feedInValue, 2)} ${currentConfig.effectiveUnit()}"
                        } else {
                            "Wird nur separat erfasst – nicht mit dem Verbrauch verrechnet."
                        },
                        color = themeSpec.textMuted,
                        fontSize = 10.sp
                    )
                }

                // Datum & Uhrzeit
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CompactButton("📅 ${formatMeterDateDe(dateIso)}", modifier = Modifier.weight(1.3f)) {
                        val cur = runCatching { LocalDate.parse(dateIso) }.getOrDefault(LocalDate.now())
                        DatePickerDialog(
                            context,
                            { _, y, m, d ->
                                dateIso = LocalDate.of(y, m + 1, d).toString()
                            },
                            cur.year, cur.monthValue - 1, cur.dayOfMonth
                        ).show()
                    }
                    CompactButton("⏰ ${timeHm.ifBlank { "--:--" }}", modifier = Modifier.weight(0.9f)) {
                        val parts = timeHm.split(":")
                        val h = parts.getOrNull(0)?.toIntOrNull() ?: 9
                        val min = parts.getOrNull(1)?.toIntOrNull() ?: 0
                        TimePickerDialog(
                            context,
                            { _, sh, sm -> timeHm = "%02d:%02d".format(sh, sm) },
                            h, min, true
                        ).show()
                    }
                }

                // Zählerwechsel-Schalter
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(themeSpec.bgSlate, RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "🔄 Zählerwechsel / Neuer Startwert",
                        color = themeSpec.textPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Switch(
                        checked = isMeterReset,
                        onCheckedChange = { checked ->
                            isMeterReset = checked
                            if (checked && remarks.none { it.equals("Zählerwechsel", true) }) {
                                remarks = remarks + "Zählerwechsel"
                            }
                        }
                    )
                }

                // Verschiedene Bemerkungen
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "📝 Bemerkungen (mehrere möglich)",
                        color = themeSpec.textPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        PRESET_METER_REMARKS.forEach { preset ->
                            val isSel = remarks.any { it.equals(preset, ignoreCase = true) }
                            MeterPill(
                                label = if (isSel) "✓ $preset" else preset,
                                selected = isSel,
                                accentColor = Color(currentMeter.colorHex),
                                theme = themeSpec
                            ) {
                                remarks = if (isSel) {
                                    remarks.filterNot { it.equals(preset, ignoreCase = true) }
                                } else {
                                    if (preset == "Zählerwechsel") isMeterReset = true
                                    remarks + preset
                                }
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = customRemarkInput,
                            onValueChange = { customRemarkInput = it },
                            label = { Text("Eigene Bemerkung hinzufügen", fontSize = 11.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        CompactButton("+") {
                            val clean = customRemarkInput.trim()
                            if (clean.isNotBlank() && remarks.none { it.equals(clean, ignoreCase = true) }) {
                                remarks = remarks + clean
                                customRemarkInput = ""
                            }
                        }
                    }
                    if (remarks.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            remarks.forEach { item ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(themeSpec.bgSlate, RoundedCornerShape(7.dp))
                                        .border(1.dp, themeSpec.borderSlate, RoundedCornerShape(7.dp))
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "📝 $item",
                                        color = themeSpec.textPrimary,
                                        fontSize = 11.5.sp,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = "✕",
                                        color = themeSpec.warnAmber,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier
                                            .clickable { remarks = remarks.filterNot { it == item } }
                                            .padding(horizontal = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // Fällige Erinnerung automatisch weiterschalten
                if (matchingDueReminder != null && existing == null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(themeSpec.bgSlate, RoundedCornerShape(8.dp))
                            .border(1.dp, themeSpec.borderSlate, RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (matchingDueReminder.isRecurring) {
                                "Erinnerung „${matchingDueReminder.title}“ weiterschalten"
                            } else {
                                "Erinnerung „${matchingDueReminder.title}“ erledigen"
                            },
                            color = themeSpec.textPrimary,
                            fontSize = 11.sp,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = advanceReminderChecked,
                            onCheckedChange = { advanceReminderChecked = it }
                        )
                    }
                }

                if (plausibilityIgnored) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(themeSpec.bgSlate, RoundedCornerShape(8.dp))
                            .border(1.dp, themeSpec.borderSlate, RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "🙈 Plausibilitätsprüfung ignoriert",
                            color = themeSpec.textPrimary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = plausibilityIgnored,
                            onCheckedChange = { plausibilityIgnored = it }
                        )
                    }
                }

                if (errorMsg.isNotBlank()) {
                    Text(errorMsg, color = Color(0xFFDC2626), fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            HorizontalDivider(color = themeSpec.borderSlate)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
            ) {
                CompactButton("Abbrechen") {
                    if (newlyCreatedPhotoPath.isNotBlank() && newlyCreatedPhotoPath != existing?.photoPath) {
                        MeterPhotoStorage.deletePhotoFile(context, newlyCreatedPhotoPath)
                    }
                    onDismiss()
                }
                CompactButton("💾 Speichern") {
                    val parsed = parseGermanDecimal(valueText)
                    if (parsed == null || parsed < 0.0) {
                        errorMsg = "Bitte einen gültigen Zählerstand eingeben."
                        return@CompactButton
                    }
                    val parsedFeedIn: Double? = if (currentMeter == MeterType.STROM && feedInText.isNotBlank()) {
                        val fi = parseGermanDecimal(feedInText)
                        if (fi == null || fi < 0.0) {
                            errorMsg = "Bitte gültige Rückspeisung (≥ 0) eingeben oder leer lassen."
                            return@CompactButton
                        }
                        fi
                    } else null
                    val finalRemarks = remarks.toMutableList()
                    val pendingRemark = customRemarkInput.trim()
                    if (pendingRemark.isNotBlank() && finalRemarks.none { it.equals(pendingRemark, ignoreCase = true) }) {
                        finalRemarks += pendingRemark
                    }
                    // Falls vorheriges Foto ersetzt wurde, altes löschen
                    if (existing != null && existing.photoPath.isNotBlank() && existing.photoPath != photoPath) {
                        MeterPhotoStorage.deletePhotoFile(context, existing.photoPath)
                    }
                    val saved = MeterReadingEntity(
                        id = existing?.id ?: 0L,
                        meterType = meterTypeId,
                        value = parsed,
                        dateIso = dateIso,
                        timeHm = timeHm,
                        note = "",
                        remarksJson = serializeRemarksJson(finalRemarks),
                        isMeterReset = isMeterReset || finalRemarks.any { it.equals("Zählerwechsel", ignoreCase = true) },
                        photoPath = photoPath,
                        ocrRawText = ocrRawText,
                        createdAtEpochMs = existing?.createdAtEpochMs ?: System.currentTimeMillis(),
                        feedInValue = parsedFeedIn,
                        plausibilityIgnored = plausibilityIgnored
                    )
                    onSave(saved, if (advanceReminderChecked) matchingDueReminder else null)
                }
            }
        }
    }
}

@Composable
private fun MeterPhotoLightboxDialog(
    reading: MeterReadingEntity,
    config: MeterConfig,
    themeSpec: AppThemeSpec,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val bmp by produceState<Bitmap?>(initialValue = null, key1 = reading.photoPath) {
        value = withContext(Dispatchers.IO) {
            MeterPhotoStorage.loadBitmap(context, reading.photoPath)
        }
    }
    var scale by remember { mutableStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val mt = MeterType.fromId(reading.meterType)
    val remarks = allRemarksForReading(reading)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.94f))
                .padding(14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${mt.icon} ${config.displayName()}: ${formatMeterNumberDe(reading.value)} ${config.effectiveUnit()}",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "${formatMeterDateDe(reading.dateIso)}${if (reading.timeHm.isNotBlank()) " • ${reading.timeHm}" else ""}",
                        color = Color(0xFFCBD5E1),
                        fontSize = 12.sp
                    )
                }
                CompactButton("✕ Schließen") { onDismiss() }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val newScale = (scale * zoom).coerceIn(1f, 4f)
                            scale = newScale
                            offset = if (newScale > 1.05f) offset + pan else Offset.Zero
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                if (bmp != null) {
                    Image(
                        bitmap = bmp!!.asImageBitmap(),
                        contentDescription = "Zählerfoto Großansicht",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer(
                                scaleX = scale,
                                scaleY = scale,
                                translationX = offset.x,
                                translationY = offset.y
                            )
                    )
                } else {
                    Text("Kein Foto gefunden.", color = Color.LightGray, fontSize = 13.sp)
                }
            }

            if (remarks.isNotEmpty()) {
                Text(
                    text = "📝 ${remarks.joinToString(" • ")}",
                    color = Color(0xFFE2E8F0),
                    fontSize = 12.sp,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun MeterReminderEditorDialog(
    themeSpec: AppThemeSpec,
    existing: MeterReminderEntity?,
    defaultScope: String,
    onDismiss: () -> Unit,
    onSave: (MeterReminderEntity) -> Unit,
    onDelete: (MeterReminderEntity) -> Unit
) {
    val context = LocalContext.current
    var meterScope by remember { mutableStateOf(existing?.meterType ?: defaultScope) }
    var title by remember {
        mutableStateOf(
            existing?.title ?: when (meterScope) {
                MeterType.STROM.id -> "Stromzähler ablesen"
                MeterType.GAS.id -> "Gaszähler ablesen"
                MeterType.WASSER.id -> "Wasserzähler ablesen"
                else -> "Zählerstände ablesen"
            }
        )
    }
    var nextDateIso by remember {
        mutableStateOf(existing?.nextDateIso ?: LocalDate.now().plusMonths(1).withDayOfMonth(1).toString())
    }
    var anchorDay by remember {
        mutableStateOf(
            existing?.anchorDayOfMonth
                ?: runCatching { LocalDate.parse(nextDateIso).dayOfMonth }.getOrDefault(1)
        )
    }
    var isRecurring by remember { mutableStateOf(existing?.isRecurring ?: true) }
    var repeatCountText by remember { mutableStateOf((existing?.repeatCount ?: 1).toString()) }
    var repeatUnit by remember { mutableStateOf(existing?.repeatUnit ?: "MONTHS") }
    var leadDays by remember { mutableStateOf(existing?.leadDays ?: 0) }
    var reminderHour by remember { mutableStateOf(existing?.reminderHour ?: 9) }
    var reminderMinute by remember { mutableStateOf(existing?.reminderMinute ?: 0) }
    var note by remember { mutableStateOf(existing?.note.orEmpty()) }
    var enabled by remember { mutableStateOf(existing?.enabled ?: true) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .widthIn(max = 425.dp)
                .heightIn(max = 680.dp)
                .background(themeSpec.cardSlate, RoundedCornerShape(16.dp))
                .border(1.5.dp, themeSpec.borderSlate, RoundedCornerShape(16.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (existing == null) "🔔 Neue Ablese-Erinnerung" else "✏️ Erinnerung bearbeiten",
                    color = themeSpec.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
                CompactButton("✕") { onDismiss() }
            }
            HorizontalDivider(color = themeSpec.borderSlate)

            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Bereich
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    listOf("ALL" to "📊 Alle", "STROM" to "⚡ Strom", "GAS" to "🔥 Gas", "WASSER" to "💧 Wasser").forEach { (id, lbl) ->
                        MeterPill(lbl, meterScope == id, themeSpec.accent, themeSpec) {
                            meterScope = id
                            if (existing == null) {
                                title = when (id) {
                                    "STROM" -> "Stromzähler ablesen"
                                    "GAS" -> "Gaszähler ablesen"
                                    "WASSER" -> "Wasserzähler ablesen"
                                    else -> "Zählerstände ablesen"
                                }
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Titel") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                // Wunschdatum
                Text("Wunschdatum & Uhrzeit", color = themeSpec.textSecondary, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CompactButton("📅 ${formatMeterDateDe(nextDateIso)}", modifier = Modifier.weight(1.3f)) {
                        val cur = runCatching { LocalDate.parse(nextDateIso) }.getOrDefault(LocalDate.now())
                        DatePickerDialog(
                            context,
                            { _, y, m, d ->
                                val picked = LocalDate.of(y, m + 1, d)
                                nextDateIso = picked.toString()
                                anchorDay = picked.dayOfMonth
                            },
                            cur.year, cur.monthValue - 1, cur.dayOfMonth
                        ).show()
                    }
                    CompactButton("⏰ %02d:%02d".format(reminderHour, reminderMinute), modifier = Modifier.weight(0.9f)) {
                        TimePickerDialog(
                            context,
                            { _, h, min ->
                                reminderHour = h
                                reminderMinute = min
                            },
                            reminderHour, reminderMinute, true
                        ).show()
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    val today = LocalDate.now()
                    val quickDates = listOf(
                        "1. nächster Mon." to today.plusMonths(1).withDayOfMonth(1),
                        "15. Mon." to (if (today.dayOfMonth < 15) today.withDayOfMonth(15) else today.plusMonths(1).withDayOfMonth(15)),
                        "Monatsende" to today.withDayOfMonth(today.lengthOfMonth()),
                        "31.12." to LocalDate.of(today.year, 12, 31)
                    )
                    quickDates.forEach { (lbl, dt) ->
                        MeterPill(lbl, nextDateIso == dt.toString(), themeSpec.accent, themeSpec) {
                            nextDateIso = dt.toString()
                            anchorDay = dt.dayOfMonth
                        }
                    }
                }

                // Wiederkehrend
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(themeSpec.bgSlate, RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("🔁 Wiederkehrende Erinnerung", color = themeSpec.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Switch(checked = isRecurring, onCheckedChange = { isRecurring = it })
                }

                if (isRecurring) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        listOf(
                            Triple("Monatlich", 1, "MONTHS"),
                            Triple("Vierteljährl.", 3, "MONTHS"),
                            Triple("Halbjährl.", 6, "MONTHS"),
                            Triple("Jährlich", 1, "YEARS")
                        ).forEach { (lbl, c, u) ->
                            val isSel = repeatCountText.toIntOrNull() == c && repeatUnit == u
                            MeterPill(lbl, isSel, themeSpec.accent, themeSpec) {
                                repeatCountText = c.toString()
                                repeatUnit = u
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = repeatCountText,
                            onValueChange = { repeatCountText = it.filter { ch -> ch.isDigit() } },
                            label = { Text("Alle") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.width(76.dp)
                        )
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            listOf("DAYS" to "Tage", "WEEKS" to "Wo.", "MONTHS" to "Mon.", "YEARS" to "Jahre").forEach { (u, lbl) ->
                                MeterPill(lbl, repeatUnit == u, themeSpec.accent, themeSpec) {
                                    repeatUnit = u
                                }
                            }
                        }
                    }
                }

                // Vorwarnung
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Hinweis:", color = themeSpec.textSecondary, fontSize = 11.sp)
                    listOf(0 to "Am Tag", 1 to "1T vorher", 3 to "3T vorher").forEach { (d, lbl) ->
                        MeterPill(lbl, leadDays == d, themeSpec.accent, themeSpec) {
                            leadDays = d
                        }
                    }
                }

                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("Bemerkung (optional, z.B. Zähler im Keller)") },
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(themeSpec.bgSlate, RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Aktiv", color = themeSpec.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Switch(checked = enabled, onCheckedChange = { enabled = it })
                }
            }

            HorizontalDivider(color = themeSpec.borderSlate)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (existing != null) {
                    DangerActionButton("🗑️ Löschen") { onDelete(existing) }
                } else {
                    Spacer(modifier = Modifier.width(1.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CompactButton("Abbrechen") { onDismiss() }
                    CompactButton("💾 Speichern") {
                        val finalCount = (repeatCountText.toIntOrNull() ?: 1).coerceAtLeast(1)
                        val rem = MeterReminderEntity(
                            id = existing?.id ?: 0L,
                            title = title.trim().ifBlank { "Zähler ablesen" },
                            meterType = meterScope,
                            nextDateIso = nextDateIso,
                            anchorDayOfMonth = anchorDay.coerceIn(1, 31),
                            isRecurring = isRecurring,
                            repeatCount = finalCount,
                            repeatUnit = repeatUnit,
                            leadDays = leadDays,
                            reminderHour = reminderHour,
                            reminderMinute = reminderMinute,
                            note = note.trim(),
                            enabled = enabled,
                            lastCompletedIso = existing?.lastCompletedIso
                        )
                        onSave(rem)
                    }
                }
            }
        }
    }
}

@Composable
private fun MeterConfigsEditorDialog(
    themeSpec: AppThemeSpec,
    configs: Map<String, MeterConfig>,
    onDismiss: () -> Unit,
    onSave: (Map<String, MeterConfig>) -> Unit
) {
    var activeType by remember { mutableStateOf(MeterType.STROM.id) }
    val draft = remember {
        mutableStateMapOf<String, MeterConfig>().apply {
            MeterType.values().forEach { mt ->
                put(mt.id, configs[mt.id] ?: MeterConfig(meterType = mt.id, unit = mt.defaultUnit))
            }
        }
    }
    var priceInputs by remember {
        mutableStateOf(
            MeterType.values().associate { mt ->
                mt.id to (configs[mt.id]?.pricePerUnit?.let { formatInputNumberDe(it) }.orEmpty())
            }
        )
    }
    var gasFactorInput by remember {
        mutableStateOf(formatInputNumberDe(configs[MeterType.GAS.id]?.gasKwhFactor ?: 10.5))
    }

    val cur = draft[activeType] ?: MeterConfig(meterType = activeType)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .widthIn(max = 425.dp)
                .background(themeSpec.cardSlate, RoundedCornerShape(16.dp))
                .border(1.5.dp, themeSpec.borderSlate, RoundedCornerShape(16.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("⚙ Tarife & Zähler-Stammdaten", color = themeSpec.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                CompactButton("✕") { onDismiss() }
            }
            HorizontalDivider(color = themeSpec.borderSlate)

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MeterType.values().forEach { mt ->
                    MeterPill("${mt.icon} ${mt.label}", activeType == mt.id, Color(mt.colorHex), themeSpec, modifier = Modifier.weight(1f)) {
                        activeType = mt.id
                    }
                }
            }

            OutlinedTextField(
                value = cur.customName,
                onValueChange = { draft[activeType] = cur.copy(customName = it) },
                label = { Text("Bezeichnung (optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = cur.meterNumber,
                onValueChange = { draft[activeType] = cur.copy(meterNumber = it) },
                label = { Text("Zählernummer (wird beim OCR ignoriert)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = cur.unit,
                    onValueChange = { draft[activeType] = cur.copy(unit = it) },
                    label = { Text("Einheit") },
                    singleLine = true,
                    modifier = Modifier.weight(0.8f)
                )
                OutlinedTextField(
                    value = priceInputs[activeType].orEmpty(),
                    onValueChange = { v -> priceInputs = priceInputs + (activeType to v) },
                    label = { Text("Preis (€ / ${cur.effectiveUnit()})") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.weight(1.2f)
                )
            }
            if (activeType == MeterType.GAS.id) {
                OutlinedTextField(
                    value = gasFactorInput,
                    onValueChange = { gasFactorInput = it },
                    label = { Text("Gas-Umrechnung (kWh pro m³, z.B. 10,5)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            OutlinedTextField(
                value = cur.generalNotes,
                onValueChange = { draft[activeType] = cur.copy(generalNotes = it) },
                label = { Text("Standort / allgemeine Bemerkung") },
                modifier = Modifier.fillMaxWidth()
            )

            HorizontalDivider(color = themeSpec.borderSlate)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)) {
                CompactButton("Abbrechen") { onDismiss() }
                CompactButton("💾 Speichern") {
                    val result = MeterType.values().associate { mt ->
                        val base = draft[mt.id] ?: MeterConfig(meterType = mt.id, unit = mt.defaultUnit)
                        val price = parseGermanDecimal(priceInputs[mt.id].orEmpty())?.takeIf { it >= 0.0 }
                        val factor = if (mt == MeterType.GAS) {
                            parseGermanDecimal(gasFactorInput)?.takeIf { it > 0.0 } ?: 10.5
                        } else base.gasKwhFactor
                        mt.id to base.copy(
                            unit = base.unit.trim().ifBlank { mt.defaultUnit },
                            pricePerUnit = price,
                            gasKwhFactor = factor
                        )
                    }
                    onSave(result)
                }
            }
        }
    }
}
