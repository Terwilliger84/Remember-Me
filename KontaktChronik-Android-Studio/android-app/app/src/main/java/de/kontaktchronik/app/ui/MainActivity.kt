package de.kontaktchronik.app.ui

import android.Manifest
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import de.kontaktchronik.app.data.AppDatabase
import de.kontaktchronik.app.data.BackupZipHelper
import de.kontaktchronik.app.data.CloudBackupEntry
import de.kontaktchronik.app.data.CloudBackupManager
import de.kontaktchronik.app.data.ContactDeduplicator
import de.kontaktchronik.app.data.ContactsSyncRepository
import de.kontaktchronik.app.data.DeviceContactFullDetails
import de.kontaktchronik.app.data.PhotoSyncMode
import de.kontaktchronik.app.messaging.DirectMessagingService
import de.kontaktchronik.app.meters.*
import de.kontaktchronik.app.model.*
import de.kontaktchronik.app.reminders.BirthdayNotificationHelper
import de.kontaktchronik.app.reminders.DailyReminderWorker
import de.kontaktchronik.app.reminders.QuickActionDispatcher
import de.kontaktchronik.app.wichtel.WichtelCloudSync
import de.kontaktchronik.app.widget.RememberMeWidgetUpdater
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.Normalizer
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.roundToInt

// Zentrale Farbpalette (identisch für App & Homescreen-Widgets über AppThemeRegistry)
private var appThemeMode by mutableStateOf("warm")
private val currentThemeSpec: AppThemeSpec get() = AppThemeRegistry.byId(appThemeMode)
private val isLightMode: Boolean get() = currentThemeSpec.isLight

private val BgSlate: Color get() = currentThemeSpec.bgSlate
private val CardSlate: Color get() = currentThemeSpec.cardSlate
private val BorderSlate: Color get() = currentThemeSpec.borderSlate
private val BtnBg: Color get() = currentThemeSpec.btnBg
private val RootNodeBg: Color get() = currentThemeSpec.rootNodeBg
private val TextPrimary: Color get() = currentThemeSpec.textPrimary
private val TextSecondary: Color get() = currentThemeSpec.textSecondary
private val TextMuted: Color get() = currentThemeSpec.textMuted
private val AccentSteel: Color get() = currentThemeSpec.accent
private val WarnAmber: Color get() = currentThemeSpec.warnAmber
private val PartnerRose: Color get() = currentThemeSpec.partnerRose
private val TreeGreen: Color get() = currentThemeSpec.treeGreen

fun getThemeIcon(mode: String): String = AppThemeRegistry.byId(mode).icon

fun nextThemeMode(mode: String): String = AppThemeRegistry.nextMode(mode)

private val AVATAR_GRADIENTS = listOf(
    listOf(Color(0xFF4A90E2), Color(0xFF2563EB)),
    listOf(Color(0xFF38BDF8), Color(0xFF0284C7)),
    listOf(Color(0xFF60A5FA), Color(0xFF3B82F6)),
    listOf(Color(0xFF6366F1), Color(0xFF4338CA)),
    listOf(Color(0xFF2DD4BF), Color(0xFF0D9488)),
    listOf(Color(0xFF4C6EF5), Color(0xFF364FC7)),
    listOf(Color(0xFF0CA678), Color(0xFF087F5B))
)

fun getPersonInitials(name: String): String {
    val clean = stripNameRoleSuffix(name)
    val parts = clean.split(Regex("\\s+")).filter { it.isNotBlank() }
    if (parts.isEmpty()) return "?"
    if (parts.size == 1) return parts[0].take(2).uppercase()
    return "${parts.first().first()}${parts.last().first()}".uppercase()
}

fun encodeUriToBase64Jpeg(context: android.content.Context, uri: android.net.Uri, maxDim: Int = 256): String {
    return try {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            val bmp = BitmapFactory.decodeStream(stream) ?: return ""
            val w = bmp.width.coerceAtLeast(1)
            val h = bmp.height.coerceAtLeast(1)
            val scale = (maxDim.toFloat() / maxOf(w, h).toFloat()).coerceAtMost(1f)
            val scaled = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    bmp,
                    (w * scale).toInt().coerceAtLeast(1),
                    (h * scale).toInt().coerceAtLeast(1),
                    true
                )
            } else {
                bmp
            }
            val out = java.io.ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        }.orEmpty()
    } catch (e: Exception) {
        ""
    }
}

@Composable
fun PersonAvatar(name: String, photoBase64: String = "", sizeDp: Int = 36) {
    val imageBitmap = remember(photoBase64, name) {
        val raw = photoBase64.trim()
        if (raw.isNotBlank()) {
            runCatching {
                val clean = raw.substringAfter("base64,", raw).trim()
                val bytes = Base64.decode(clean, Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            }.getOrNull()
        } else {
            null
        }
    }
    if (imageBitmap != null) {
        Image(
            bitmap = imageBitmap,
            contentDescription = name,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(sizeDp.dp)
                .clip(CircleShape)
                .border(1.dp, BorderSlate, CircleShape)
        )
        return
    }
    // Sofortiges illustriertes Kontaktporträt (auch bevor die DB-Synchronisation durchgelaufen ist)
    val n = remember(name) { name.lowercase() }
    val gradColors = remember(name) {
        val hash = abs(name.fold(0) { acc, ch -> ch.code + ((acc shl 5) - acc) })
        AVATAR_GRADIENTS[hash % AVATAR_GRADIENTS.size]
    }
    Canvas(
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            .border(1.dp, BorderSlate, CircleShape)
    ) {
        val w = size.width
        val h = size.height
        drawRect(brush = Brush.linearGradient(gradColors))
        val skinColor = Color(0xFFF6D0B8)
        val hairColor = when {
            n.contains("helga") || n.contains("oma") -> Color(0xFFD9D9E0)
            n.contains("sabine") -> Color(0xFFB44C27)
            n.contains("leo") || n.contains("baby") -> Color(0xFFC68B59)
            else -> Color(0xFF4E3222)
        }
        val shirtColor = when {
            n.contains("helga") || n.contains("oma") -> Color(0xFF8E3A59)
            n.contains("anna") -> Color(0xFF2E7D5B)
            n.contains("thomas") -> Color(0xFF2B4C7E)
            else -> Color(0xFF334155)
        }
        // Schultern
        drawOval(
            color = shirtColor,
            topLeft = Offset(w * 0.16f, h * 0.72f),
            size = Size(w * 0.68f, h * 0.45f)
        )
        // Kopf
        drawOval(
            color = skinColor,
            topLeft = Offset(w * 0.29f, h * 0.24f),
            size = Size(w * 0.42f, h * 0.44f)
        )
        // Haare oben
        drawArc(
            color = hairColor,
            startAngle = 180f,
            sweepAngle = 180f,
            useCenter = true,
            topLeft = Offset(w * 0.27f, h * 0.20f),
            size = Size(w * 0.46f, h * 0.34f)
        )
        // Augen
        drawCircle(color = Color(0xFF2C201B), radius = w * 0.025f, center = Offset(w * 0.41f, h * 0.46f))
        drawCircle(color = Color(0xFF2C201B), radius = w * 0.025f, center = Offset(w * 0.59f, h * 0.46f))
        // Lächeln
        drawArc(
            color = Color(0xFFA84A3A),
            startAngle = 20f,
            sweepAngle = 140f,
            useCenter = false,
            topLeft = Offset(w * 0.41f, h * 0.49f),
            size = Size(w * 0.18f, h * 0.10f),
            style = Stroke(width = w * 0.025f, cap = StrokeCap.Round)
        )
    }
}

private val CenteredPillTextStyle = TextStyle(
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(
        alignment = LineHeightStyle.Alignment.Center,
        trim = LineHeightStyle.Trim.Both
    )
)

@Composable
fun BirthdayCountdownPill(
    birthdayIso: String?,
    isPastMode: Boolean,
    isCongratulatedToday: Boolean = false
) {
    if (birthdayIso.isNullOrBlank()) return
    val today = LocalDate.now()
    if (isPastMode) {
        val neg = ContactResolver.negativeDaysSinceLastBirthday(birthdayIso, today) ?: return
        val label = when {
            neg == 0L && isCongratulatedToday -> "✅ Gratuliert"
            neg == 0L -> "🎂 Heute!"
            else -> "vor ${abs(neg)}T"
        }
        Box(
            modifier = Modifier
                .background(if (neg == 0L && isCongratulatedToday) TreeGreen.copy(alpha = 0.16f) else BtnBg, RoundedCornerShape(999.dp))
                .border(1.dp, if (neg == 0L && isCongratulatedToday) TreeGreen else BorderSlate, RoundedCornerShape(999.dp))
                .padding(horizontal = 8.dp, vertical = 3.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                color = if (neg == 0L && isCongratulatedToday) TreeGreen else TextSecondary,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                style = CenteredPillTextStyle,
                maxLines = 1,
                softWrap = false
            )
        }
        return
    }
    val days = ContactResolver.daysUntilNextBirthday(birthdayIso, today) ?: return
    if (days > 7L) return
    val isToday = days == 0L
    val isSoon = days in 1L..7L
    val label = when {
        isToday && isCongratulatedToday -> "✅ Gratuliert"
        isToday -> "🎉 Heute!"
        days == 1L -> "🎂 Morgen!"
        else -> "🎂 in ${days}T"
    }
    val festiveGold = Color(0xFFD97706)
    val bgColor = when {
        isToday && isCongratulatedToday -> TreeGreen.copy(alpha = 0.16f)
        isToday -> festiveGold
        isSoon -> AccentSteel.copy(alpha = 0.16f)
        else -> BtnBg
    }
    val borderColor = when {
        isToday && isCongratulatedToday -> TreeGreen
        isToday -> festiveGold
        isSoon -> AccentSteel
        else -> BorderSlate
    }
    val textColor = when {
        isToday && isCongratulatedToday -> TreeGreen
        isToday -> Color.White
        isSoon -> AccentSteel
        else -> TextSecondary
    }
    Box(
        modifier = Modifier
            .background(bgColor, RoundedCornerShape(999.dp))
            .border(1.dp, borderColor, RoundedCornerShape(999.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            style = CenteredPillTextStyle,
            maxLines = 1,
            softWrap = false
        )
    }
}

val RELATION_PRESETS = listOf(
    "Ehe-Partner von",
    "Partner von",
    "Kind von"
)

fun isAllowedRelationLabel(label: String): Boolean =
    isDirectParentLabel(label) || isDirectChildLabel(label) || isPartnerRelation(label)

fun inverseRelationLabel(label: String): String {
    val l = label.trim().lowercase()
    return when {
        l.startsWith("kind") || l.startsWith("sohn") || l.startsWith("tochter") -> "Elternteil von"
        l.startsWith("mutter") || l.startsWith("vater") || l.startsWith("elternteil") || l.startsWith("eltern") -> "Kind von"
        l.startsWith("ehe-partner") || l.startsWith("ehepartner") -> "Ehe-Partner von"
        l.startsWith("partner") -> "Partner von"
        l.startsWith("bruder") || l.startsWith("schwester") || l.startsWith("geschwister") -> "Geschwister von"
        l.startsWith("oma") || l.startsWith("opa") || l.startsWith("großelter") -> "Enkelkind von"
        l.startsWith("enkel") -> "Oma/Opa von"
        l.startsWith("onkel") || l.startsWith("tante") -> "Neffe/Nichte von"
        l.startsWith("neffe") || l.startsWith("nichte") -> "Onkel/Tante von"
        l.startsWith("cousin") -> "Cousin/Cousine von"
        else -> "Verknüpft mit"
    }
}

fun isDirectParentLabel(label: String): Boolean {
    val l = label.trim().lowercase()
    return l.startsWith("mutter") || l.startsWith("vater") || l.startsWith("elternteil") || l.startsWith("eltern")
}

fun isDirectChildLabel(label: String): Boolean {
    val l = label.trim().lowercase()
    return l.startsWith("kind") || l.startsWith("sohn") || l.startsWith("tochter")
}

/**
 * Bestimmt den Generationen-Abstand von `fromPerson` zu `toPerson`:
 * Wenn `fromPerson` "Kind von" `toPerson` ist -> `toPerson` liegt 1 Generation höher (-1).
 * Wenn `fromPerson` "Mutter/Vater/Elternteil von" `toPerson` ist -> `toPerson` liegt 1 Generation tiefer (+1).
 * Wenn `fromPerson` "Ehe-Partner/Bruder/Schwester von" `toPerson` ist -> gleiche Generation (0).
 */
fun relationGenerationStep(label: String): Int {
    val l = label.trim().lowercase()
    return when {
        l.startsWith("kind") || l.startsWith("sohn") || l.startsWith("tochter") -> -1
        l.startsWith("enkel") -> -2
        l.startsWith("neffe") || l.startsWith("nichte") -> -1
        l.startsWith("mutter") || l.startsWith("vater") || l.startsWith("elternteil") || l.startsWith("eltern") -> 1
        l.startsWith("oma") || l.startsWith("opa") || l.startsWith("großelter") -> 2
        l.startsWith("onkel") || l.startsWith("tante") -> 1
        else -> 0
    }
}

fun isPartnerRelation(label: String): Boolean {
    val l = label.trim().lowercase()
    return l.contains("partner") || l.contains("ehe") || l.contains("verheiratet")
}

fun isSiblingRelation(label: String): Boolean {
    val l = label.trim().lowercase()
    return l.contains("bruder") || l.contains("schwester") || l.contains("geschwister")
}

val WEEKDAY_NAMES_DE = mapOf(
    1 to "Montag",
    2 to "Dienstag",
    3 to "Mittwoch",
    4 to "Donnerstag",
    5 to "Freitag",
    6 to "Samstag",
    7 to "Sonntag"
)

fun isWeeklyDateSpec(dateIso: String?): Boolean =
    dateIso?.trim()?.startsWith("WEEKLY:") == true

fun isRepeatDateSpec(dateIso: String?): Boolean =
    dateIso?.trim()?.startsWith("REPEAT:") == true

fun addIntervalToIsoDate(baseDate: LocalDate, count: Int, unit: String): LocalDate {
    val n = count.coerceAtLeast(1).toLong()
    return when (unit.uppercase()) {
        "WEEKS" -> baseDate.plusWeeks(n)
        "MONTHS" -> baseDate.plusMonths(n)
        "YEARS" -> baseDate.plusYears(n)
        else -> baseDate.plusDays(n)
    }
}

fun formatRhythmTextDe(count: Int, unit: String): String {
    val n = count.coerceAtLeast(1)
    return when (unit.uppercase()) {
        "WEEKS" -> if (n == 1) "1 Woche" else "$n Wochen"
        "MONTHS" -> if (n == 1) "1 Monat" else "$n Monate"
        "YEARS" -> if (n == 1) "1 Jahr" else "$n Jahre"
        else -> if (n == 1) "1 Tag" else "$n Tage"
    }
}

data class ParsedRepeatSpec(val count: Int, val unit: String, val nextDate: LocalDate)

fun parseRepeatDateSpec(dateIso: String?, today: LocalDate = LocalDate.now()): ParsedRepeatSpec? {
    if (!isRepeatDateSpec(dateIso)) return null
    val parts = dateIso!!.trim().split(":")
    val count = parts.getOrNull(1)?.toIntOrNull()?.coerceAtLeast(1) ?: 1
    val unit = (parts.getOrNull(2) ?: "DAYS").uppercase()
    var nextDate = runCatching { LocalDate.parse(parts.getOrNull(3).orEmpty()) }
        .getOrElse { addIntervalToIsoDate(today, count, unit) }
    var guard = 0
    while (nextDate.isBefore(today) && guard < 1000) {
        nextDate = addIntervalToIsoDate(nextDate, count, unit)
        guard++
    }
    return ParsedRepeatSpec(count, unit, nextDate)
}

fun getWeeklyDayNumber(dateIso: String?): Int? {
    if (!isWeeklyDateSpec(dateIso)) return null
    val num = dateIso!!.trim().substringAfter("WEEKLY:").toIntOrNull()
    return if (num != null && num in 1..7) num else null
}

fun daysUntilWeeklyDay(weekday1To7: Int, today: LocalDate = LocalDate.now()): Long {
    val isoToday = today.dayOfWeek.value // 1=Mon..7=Sun
    return ((weekday1To7 - isoToday + 7) % 7).toLong()
}

fun daysUntilEventSpec(dateIso: String?, today: LocalDate = LocalDate.now()): Long? {
    if (dateIso.isNullOrBlank()) return null
    if (isRepeatDateSpec(dateIso)) {
        val rep = parseRepeatDateSpec(dateIso, today) ?: return null
        return ChronoUnit.DAYS.between(today, rep.nextDate)
    }
    if (isWeeklyDateSpec(dateIso)) {
        val wd = getWeeklyDayNumber(dateIso) ?: return null
        return daysUntilWeeklyDay(wd, today)
    }
    val parsed = runCatching { LocalDate.parse(dateIso.trim()) }.getOrNull() ?: return null
    return ChronoUnit.DAYS.between(today, parsed)
}

fun formatEventBadgeText(ev: SpecialEventEntity, today: LocalDate = LocalDate.now()): String {
    if (isRepeatDateSpec(ev.dateIso)) {
        val rep = parseRepeatDateSpec(ev.dateIso, today) ?: return ev.title
        val rhythmStr = formatRhythmTextDe(rep.count, rep.unit)
        val nextStr = formatIsoToDdMmYyyy(rep.nextDate.toString())
        val diff = ChronoUnit.DAYS.between(today, rep.nextDate)
        return if (diff == 0L) {
            "🔔 Heute: ${ev.title} (alle $rhythmStr)"
        } else {
            "🔁 Alle $rhythmStr: ${ev.title} ($nextStr)"
        }
    }
    if (isWeeklyDateSpec(ev.dateIso)) {
        val wd = getWeeklyDayNumber(ev.dateIso) ?: 1
        val dayName = WEEKDAY_NAMES_DE[wd] ?: "Wochentag"
        val diff = daysUntilWeeklyDay(wd, today)
        return when (diff) {
            0L -> "🔔 Heute ($dayName): ${ev.title}"
            1L -> "🔁 Jeden $dayName: ${ev.title} (morgen)"
            else -> "🔁 Jeden $dayName: ${ev.title} (in ${diff}T)"
        }
    }
    return "${ev.title} (${formatIsoToDdMmYyyy(ev.dateIso)})"
}

fun stripNameRoleSuffix(fullName: String): String =
    fullName.replace(Regex("\\s*\\([^)]*\\)\\s*"), " ").trim()

fun extractFirstName(fullName: String): String {
    val clean = stripNameRoleSuffix(fullName)
    if (clean.contains(",")) {
        val after = clean.substringAfter(",").trim()
        if (after.isNotBlank()) {
            return after.split(Regex("\\s+")).firstOrNull()?.ifBlank { after } ?: after
        }
    }
    return clean.split(Regex("\\s+")).firstOrNull()?.ifBlank { clean } ?: clean
}

private val COMPANY_NAME_REGEX = Regex(
    "\\b(gmbh|mbh|kg|ohg|gbr|ag|ug|e\\.?v\\.?|co\\.|praxis|kanzlei|apotheke|autohaus|bäckerei|baeckerei|metzgerei|baugeschäft|baugeschaeft|hotel|restaurant|gasthof|schule|gemeinde|stadt|sparkasse|bank|versicherung|klinik|zentrum|verein)\\b",
    RegexOption.IGNORE_CASE
)

private val TRAILING_CONTACT_TAGS = setOf(
    "mobil", "handy", "privat", "arbeit", "büro", "buero", "festnetz", "tel", "tel.", "telefon", "zentrale", "home", "work"
)

fun isLikelyOrganizationName(cleanName: String): Boolean =
    COMPANY_NAME_REGEX.containsMatchIn(cleanName)

fun extractLastName(fullName: String): String {
    val clean = stripNameRoleSuffix(fullName)
    if (clean.isBlank()) return fullName.trim()
    if (clean.contains(",")) {
        val before = clean.substringBefore(",").trim()
        if (before.isNotBlank()) return before
    }
    if (isLikelyOrganizationName(clean)) {
        return clean
    }
    var parts = clean.split(Regex("\\s+")).filter { it.isNotBlank() }
    while (parts.size > 2 && TRAILING_CONTACT_TAGS.contains(parts.last().lowercase())) {
        parts = parts.dropLast(1)
    }
    return if (parts.size > 1) parts.last() else (parts.firstOrNull() ?: clean)
}

fun formatLastNameFirst(fullName: String): String {
    val trimmed = fullName.trim()
    if (trimmed.isBlank() || trimmed.contains(",")) return trimmed
    val roleMatch = Regex("(\\s*\\([^)]*\\))$").find(trimmed)
    val roleSuffix = roleMatch?.value.orEmpty()
    val clean = stripNameRoleSuffix(trimmed)
    if (isLikelyOrganizationName(clean)) return trimmed
    val rawParts = clean.split(Regex("\\s+")).filter { it.isNotBlank() }
    if (rawParts.size <= 1) return trimmed
    val trailingTags = mutableListOf<String>()
    var coreParts = rawParts
    while (coreParts.size > 2 && TRAILING_CONTACT_TAGS.contains(coreParts.last().lowercase())) {
        trailingTags.add(0, coreParts.last())
        coreParts = coreParts.dropLast(1)
    }
    val last = coreParts.last()
    val first = coreParts.dropLast(1).joinToString(" ")
    val extraTagSuffix = if (trailingTags.isNotEmpty()) " (${trailingTags.joinToString(" ")})" else ""
    return "$last, $first$extraTagSuffix$roleSuffix"
}

fun splitFullNameIntoFirstAndLast(fullName: String): Pair<String, String> {
    val trimmed = fullName.trim()
    if (trimmed.isBlank()) return "" to ""
    if (trimmed.contains(",")) {
        val last = trimmed.substringBefore(",").trim()
        val first = trimmed.substringAfter(",").trim()
        return first to last
    }
    val roleMatch = Regex("(\\s*\\([^)]*\\))$").find(trimmed)
    val roleSuffix = roleMatch?.value?.trim().orEmpty()
    val clean = stripNameRoleSuffix(trimmed)
    if (isLikelyOrganizationName(clean)) {
        return "" to trimmed
    }
    var parts = clean.split(Regex("\\s+")).filter { it.isNotBlank() }
    if (parts.isEmpty()) return "" to ""
    if (parts.size == 1) {
        val single = if (roleSuffix.isNotBlank()) "${parts[0]} $roleSuffix" else parts[0]
        return single to ""
    }
    val trailingTags = mutableListOf<String>()
    while (parts.size > 2 && TRAILING_CONTACT_TAGS.contains(parts.last().lowercase())) {
        trailingTags.add(0, parts.last())
        parts = parts.dropLast(1)
    }
    val last = parts.last()
    val firstBase = parts.dropLast(1).joinToString(" ")
    val extraSuffix = buildString {
        if (trailingTags.isNotEmpty()) append(" (${trailingTags.joinToString(" ")})")
        if (roleSuffix.isNotBlank()) append(" $roleSuffix")
    }
    return (firstBase + extraSuffix).trim() to last
}

fun combineFirstAndLastName(firstName: String, lastName: String): String {
    val f = firstName.replace(",", " ").trim().replace(Regex("\\s+"), " ")
    val l = lastName.replace(",", " ").trim().replace(Regex("\\s+"), " ")
    return when {
        l.isNotBlank() && f.isNotBlank() -> "$l, $f"
        f.isNotBlank() -> f
        l.isNotBlank() -> l
        else -> ""
    }
}

@Composable
fun contactFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = TextPrimary,
    unfocusedTextColor = TextPrimary,
    focusedContainerColor = CardSlate,
    unfocusedContainerColor = CardSlate,
    cursorColor = AccentSteel,
    focusedBorderColor = AccentSteel,
    unfocusedBorderColor = BorderSlate,
    focusedLabelColor = AccentSteel,
    unfocusedLabelColor = TextSecondary,
    focusedPlaceholderColor = TextMuted,
    unfocusedPlaceholderColor = TextMuted
)

@Composable
fun InfoHintIcon(
    title: String,
    text: String,
    modifier: Modifier = Modifier
) {
    var open by remember { mutableStateOf(false) }
    Box(
        modifier = modifier
            .size(19.dp)
            .background(AccentSteel.copy(alpha = 0.14f), CircleShape)
            .border(1.dp, AccentSteel.copy(alpha = 0.65f), CircleShape)
            .clip(CircleShape)
            .clickable { open = true },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "i",
            color = AccentSteel,
            fontSize = 11.sp,
            fontWeight = FontWeight.ExtraBold,
            textAlign = TextAlign.Center,
            style = CenteredPillTextStyle,
            maxLines = 1,
            softWrap = false
        )
    }
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            containerColor = CardSlate,
            title = {
                Text(
                    text = "ℹ️ $title",
                    color = TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            },
            text = {
                Text(
                    text = text,
                    color = TextSecondary,
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
            },
            confirmButton = {
                CompactButton("OK") { open = false }
            }
        )
    }
}

@Composable
fun PrimaryActionButton(
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val bgBrush = Brush.horizontalGradient(
        listOf(currentThemeSpec.primaryBtnStart, currentThemeSpec.primaryBtnEnd)
    )
    Box(
        modifier = modifier
            .background(bgBrush, RoundedCornerShape(8.dp))
            .border(1.dp, AccentSteel.copy(alpha = 0.75f), RoundedCornerShape(8.dp))
            .clip(RoundedCornerShape(8.dp))
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            style = CenteredPillTextStyle,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun DangerActionButton(
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .background(PartnerRose.copy(alpha = 0.12f), RoundedCornerShape(8.dp))
            .border(1.dp, PartnerRose.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
            .clip(RoundedCornerShape(8.dp))
            .clickable { onClick() }
            .padding(horizontal = 9.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = PartnerRose,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            style = CenteredPillTextStyle,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun StyledContactTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    leadingSymbol: String? = null,
    placeholder: String? = null,
    modifier: Modifier = Modifier.fillMaxWidth()
) {
    OutlinedTextField(
        value = value.replace("\n", " ").replace("\r", " "),
        onValueChange = { onValueChange(it.replace("\n", " ").replace("\r", " ")) },
        label = { Text(label, maxLines = 1, softWrap = false, fontSize = 11.5.sp) },
        placeholder = placeholder?.let { ph -> { Text(ph, maxLines = 1, softWrap = false, fontSize = 12.sp) } },
        leadingIcon = leadingSymbol?.let { sym ->
            {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .background(BgSlate, RoundedCornerShape(7.dp))
                        .border(1.dp, BorderSlate, RoundedCornerShape(7.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(sym, fontSize = 13.sp, style = CenteredPillTextStyle)
                }
            }
        },
        shape = RoundedCornerShape(10.dp),
        colors = contactFieldColors(),
        modifier = modifier,
        singleLine = true,
        maxLines = 1
    )
}

@Composable
fun ContactFormSectionCard(
    icon: String,
    title: String,
    badge: String? = null,
    onHeaderClick: (() -> Unit)? = null,
    trailingHeader: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(BgSlate.copy(alpha = if (isLightMode) 0.85f else 0.72f), RoundedCornerShape(14.dp))
            .border(1.dp, BorderSlate, RoundedCornerShape(14.dp))
            .padding(horizontal = 11.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (onHeaderClick != null) Modifier.clickable { onHeaderClick() } else Modifier)
                .padding(vertical = 1.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .background(CardSlate, RoundedCornerShape(7.dp))
                        .border(1.dp, BorderSlate, RoundedCornerShape(7.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(icon, fontSize = 12.sp, style = CenteredPillTextStyle)
                }
                Text(
                    text = title,
                    color = TextPrimary,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false
                )
                if (!badge.isNullOrBlank()) {
                    Box(
                        modifier = Modifier
                            .background(AccentSteel.copy(alpha = 0.16f), RoundedCornerShape(50))
                            .border(1.dp, AccentSteel.copy(alpha = 0.45f), RoundedCornerShape(50))
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = badge,
                            color = AccentSteel,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            style = CenteredPillTextStyle,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
            if (trailingHeader != null) {
                trailingHeader()
            }
        }
        content()
    }
}

@Composable
fun ContactOptionToggleRow(
    icon: String,
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                if (checked) AccentSteel.copy(alpha = 0.11f) else CardSlate,
                RoundedCornerShape(10.dp)
            )
            .border(
                1.dp,
                if (checked) AccentSteel.copy(alpha = 0.65f) else BorderSlate,
                RoundedCornerShape(10.dp)
            )
            .clip(RoundedCornerShape(10.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 10.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            modifier = Modifier.weight(1f)
        ) {
            Text(icon, fontSize = 14.sp, style = CenteredPillTextStyle, maxLines = 1, softWrap = false)
            Text(
                text = title,
                color = if (checked) TextPrimary else TextSecondary,
                fontSize = 12.sp,
                fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            if (!subtitle.isNullOrBlank()) {
                InfoHintIcon(title = title, text = subtitle)
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .width(36.dp)
                .height(20.dp)
                .background(
                    if (checked) AccentSteel else BorderSlate.copy(alpha = 0.8f),
                    RoundedCornerShape(50)
                )
                .padding(horizontal = 3.dp),
            contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart
        ) {
            Box(
                modifier = Modifier
                    .size(14.dp)
                    .background(Color.White, CircleShape)
            )
        }
    }
}

@Composable
fun ContactHeroBanner(
    displayName: String,
    placeholderTitle: String,
    birthdayText: String,
    photoBase64: String,
    onPickPhoto: () -> Unit,
    onRemovePhoto: () -> Unit,
    extraActionRow: (@Composable () -> Unit)? = null
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.horizontalGradient(listOf(RootNodeBg, BgSlate)),
                RoundedCornerShape(14.dp)
            )
            .border(1.dp, BorderSlate, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(58.dp)
                    .clickable { onPickPhoto() },
                contentAlignment = Alignment.BottomEnd
            ) {
                PersonAvatar(
                    name = displayName.ifBlank { "?" },
                    photoBase64 = photoBase64,
                    sizeDp = 56
                )
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .background(AccentSteel, CircleShape)
                        .border(1.5.dp, CardSlate, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text("📷", fontSize = 10.sp, style = CenteredPillTextStyle)
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = if (displayName.isNotBlank()) formatLastNameFirst(displayName) else placeholderTitle,
                    color = if (displayName.isNotBlank()) TextPrimary else TextMuted,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState())
                ) {
                    if (birthdayText.isNotBlank()) {
                        Box(
                            modifier = Modifier
                                .background(CardSlate.copy(alpha = 0.85f), RoundedCornerShape(6.dp))
                                .border(1.dp, BorderSlate, RoundedCornerShape(6.dp))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = "🎂 $birthdayText",
                                color = AccentSteel,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CompactButton("📷 Foto") {
                    onPickPhoto()
                }
                if (photoBase64.isNotBlank()) {
                    DangerActionButton("✕") {
                        onRemovePhoto()
                    }
                }
            }
        }
        if (extraActionRow != null) {
            extraActionRow()
        }
    }
}

@Composable
fun FirstAndLastNameFields(
    firstName: String,
    onFirstNameChange: (String) -> Unit,
    lastName: String,
    onLastNameChange: (String) -> Unit,
    firstLabel: String = "Vorname",
    lastLabel: String = "Nachname"
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        OutlinedTextField(
            value = firstName,
            onValueChange = { onFirstNameChange(it.replace("\n", " ").replace("\r", " ")) },
            label = { Text(firstLabel, maxLines = 1, softWrap = false, fontSize = 11.5.sp) },
            shape = RoundedCornerShape(10.dp),
            colors = contactFieldColors(),
            modifier = Modifier.weight(1f),
            singleLine = true,
            maxLines = 1
        )
        OutlinedTextField(
            value = lastName,
            onValueChange = { onLastNameChange(it.replace("\n", " ").replace("\r", " ")) },
            label = { Text(lastLabel, maxLines = 1, softWrap = false, fontSize = 11.5.sp) },
            shape = RoundedCornerShape(10.dp),
            colors = contactFieldColors(),
            modifier = Modifier.weight(1f),
            singleLine = true,
            maxLines = 1
        )
    }
}

@Composable
fun SingleLineExtraInfoRow(
    infoLabel: String,
    infoValue: String,
    onLabelChange: (String) -> Unit,
    onValueChange: (String) -> Unit,
    onDeleteClick: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        OutlinedTextField(
            value = infoLabel.replace("\n", " ").replace("\r", " "),
            onValueChange = { onLabelChange(it.replace("\n", " ").replace("\r", " ")) },
            label = { Text("Bezeichnung", maxLines = 1, softWrap = false, fontSize = 11.sp) },
            shape = RoundedCornerShape(10.dp),
            colors = contactFieldColors(),
            modifier = Modifier.weight(0.82f),
            singleLine = true,
            maxLines = 1
        )
        OutlinedTextField(
            value = infoValue.replace("\n", " ").replace("\r", " "),
            onValueChange = { onValueChange(it.replace("\n", " ").replace("\r", " ")) },
            label = { Text("Wert", maxLines = 1, softWrap = false, fontSize = 11.sp) },
            shape = RoundedCornerShape(10.dp),
            colors = contactFieldColors(),
            modifier = Modifier.weight(1.18f),
            singleLine = true,
            maxLines = 1
        )
        Box(
            modifier = Modifier
                .size(30.dp)
                .background(PartnerRose.copy(alpha = 0.12f), RoundedCornerShape(8.dp))
                .border(1.dp, PartnerRose.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                .clip(RoundedCornerShape(8.dp))
                .clickable { onDeleteClick() },
            contentAlignment = Alignment.Center
        ) {
            Text(
                "✕",
                color = PartnerRose,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                style = CenteredPillTextStyle,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
fun RelationPresetDropdownBox(
    selectedLabel: String,
    onSelectLabel: (String) -> Unit,
    prefixText: String = "",
    modifier: Modifier = Modifier.fillMaxWidth()
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(CardSlate, RoundedCornerShape(9.dp))
                .border(1.dp, if (expanded) AccentSteel else BorderSlate, RoundedCornerShape(9.dp))
                .clip(RoundedCornerShape(9.dp))
                .clickable { expanded = true }
                .padding(horizontal = 10.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (prefixText.isNotBlank()) "$prefixText $selectedLabel" else selectedLabel,
                color = TextPrimary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState())
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text("▼", color = AccentSteel, fontSize = 10.5.sp, maxLines = 1, softWrap = false)
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.background(CardSlate)
        ) {
            Column(modifier = Modifier.width(265.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(BgSlate)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "✓ $selectedLabel",
                        color = AccentSteel,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.weight(1f)
                    )
                    CompactButton("✓ OK") { expanded = false }
                }
                HorizontalDivider(color = BorderSlate)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 210.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    RELATION_PRESETS.forEach { preset ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    preset,
                                    color = if (preset == selectedLabel) AccentSteel else TextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = if (preset == selectedLabel) FontWeight.Bold else FontWeight.Normal,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            },
                            onClick = {
                                onSelectLabel(preset)
                                expanded = false
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun MultiRelationDraftEditor(
    draftRows: List<Pair<String, Long>>,
    onDraftRowsChange: (List<Pair<String, Long>>) -> Unit,
    candidatePersons: List<PersonEntity>,
    onSaveAllNow: (() -> Unit)? = null
) {
    val validCount = draftRows.count { it.second > 0L && it.first.isNotBlank() }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        draftRows.forEachIndexed { idx, (rowLabel, rowTargetId) ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CardSlate, RoundedCornerShape(10.dp))
                    .border(
                        1.dp,
                        if (rowTargetId > 0L) AccentSteel.copy(alpha = 0.55f) else BorderSlate,
                        RoundedCornerShape(10.dp)
                    )
                    .padding(9.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .background(AccentSteel.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                "#${idx + 1}",
                                color = AccentSteel,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        Text(
                            if (rowTargetId > 0L) "Bereit zum Verknüpfen" else "Beziehung auswählen",
                            color = if (rowTargetId > 0L) TreeGreen else TextMuted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    if (draftRows.size > 1 || rowTargetId > 0L) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .background(PartnerRose.copy(alpha = 0.12f), RoundedCornerShape(6.dp))
                                .border(1.dp, PartnerRose.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
                                .clip(RoundedCornerShape(6.dp))
                                .clickable {
                                    if (draftRows.size > 1) {
                                        onDraftRowsChange(draftRows.filterIndexed { i, _ -> i != idx })
                                    } else {
                                        onDraftRowsChange(listOf("Kind von" to -1L))
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "✕",
                                color = PartnerRose,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                style = CenteredPillTextStyle,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }

                RelationPresetDropdownBox(
                    selectedLabel = rowLabel,
                    onSelectLabel = { newLbl ->
                        onDraftRowsChange(
                            draftRows.toMutableList().also { it[idx] = newLbl to rowTargetId }
                        )
                    },
                    prefixText = "Art:"
                )

                ContactSearchDropdown(
                    persons = candidatePersons,
                    selectedPersonId = rowTargetId.takeIf { it > 0L },
                    onSelectPerson = { chosen ->
                        onDraftRowsChange(
                            draftRows.toMutableList().also { it[idx] = rowLabel to chosen.id }
                        )
                    },
                    allowNone = true,
                    noneLabel = "-- Kontakt auswählen --",
                    onSelectNone = {
                        onDraftRowsChange(
                            draftRows.toMutableList().also { it[idx] = rowLabel to -1L }
                        )
                    },
                    placeholderText = "🔎 Verknüpften Kontakt wählen",
                    showInlineAlphabet = draftRows.size == 1
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CompactButton("+ Beziehung") {
                val usedPresets = draftRows.map { it.first }.toSet()
                val nextDefault = listOf("Bruder von", "Schwester von", "Ehe-Partner von", "Kind von", "Mutter von", "Vater von")
                    .firstOrNull { it !in usedPresets } ?: "Kind von"
                onDraftRowsChange(draftRows + (nextDefault to -1L))
            }
            if (onSaveAllNow != null && validCount > 0) {
                PrimaryActionButton("✓ Verknüpfen ($validCount)") {
                    onSaveAllNow()
                }
            }
        }
    }
}

fun normalizeLatinLetter(ch: Char): String {
    val upper = ch.uppercaseChar()
    when (upper) {
        'Ä' -> return "A"
        'Ö', 'Ø' -> return "O"
        'Ü' -> return "U"
        'ß' -> return "S"
        'Ł' -> return "L"
        'Đ' -> return "D"
    }
    if (upper in 'A'..'Z') return upper.toString()
    val decomposed = Normalizer.normalize(upper.toString(), Normalizer.Form.NFD)
    val baseChar = decomposed.firstOrNull { it in 'A'..'Z' }
    return baseChar?.toString() ?: "#"
}

fun normalizeGermanSortKey(raw: String): String {
    val pre = raw.trim().lowercase()
        .replace("ä", "ae")
        .replace("ö", "oe")
        .replace("ü", "ue")
        .replace("ß", "ss")
        .replace("ł", "l")
        .replace("đ", "d")
        .replace("ø", "o")
    return Normalizer.normalize(pre, Normalizer.Form.NFD)
        .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
}

val LastNamePersonComparator: Comparator<PersonEntity> =
    compareBy<PersonEntity> { normalizeGermanSortKey(extractLastName(it.name)) }
        .thenBy { normalizeGermanSortKey(extractFirstName(it.name)) }
        .thenBy { it.name.lowercase() }

fun List<PersonEntity>.sortedByLastName(): List<PersonEntity> =
    this.sortedWith(LastNamePersonComparator)

fun extractLastNameInitial(fullName: String): String {
    val last = extractLastName(fullName).trim().ifBlank { fullName.trim() }
    val ch = last.firstOrNull { it.isLetterOrDigit() } ?: return "#"
    return if (ch.isLetter()) normalizeLatinLetter(ch) else "#"
}

fun extractTextInitial(text: String): String {
    val ch = text.trim().firstOrNull { it.isLetterOrDigit() } ?: return "#"
    return if (ch.isLetter()) normalizeLatinLetter(ch) else "#"
}

fun matchesPersonSearchAndLetter(person: PersonEntity, query: String, letter: String): Boolean {
    if (letter.isNotBlank() && letter != "Alle") {
        if (extractLastNameInitial(person.name) != letter) return false
    }
    val qRaw = query.trim().lowercase()
    if (qRaw.isBlank()) return true
    val fullLower = person.name.lowercase()
    val lastFirstLower = formatLastNameFirst(person.name).lowercase()
    val phoneLower = person.phone.lowercase()
    if (fullLower.contains(qRaw) || lastFirstLower.contains(qRaw) || phoneLower.contains(qRaw)) return true

    val haystackNorm = normalizeGermanSortKey("${person.name} ${formatLastNameFirst(person.name)} ${person.phone}")
    val tokens = qRaw.split(Regex("[\\s,]+")).filter { it.isNotBlank() }
    if (tokens.isEmpty()) return true
    return tokens.all { token ->
        val tokenNorm = normalizeGermanSortKey(token)
        fullLower.contains(token) ||
            lastFirstLower.contains(token) ||
            phoneLower.contains(token) ||
            (tokenNorm.isNotBlank() && haystackNorm.contains(tokenNorm))
    }
}

val ALPHABET_ROW_1 = listOf("Alle", "A", "B", "C", "D", "E", "F", "G", "H", "I", "J", "K", "L", "M")
val ALPHABET_ROW_2 = listOf("N", "O", "P", "Q", "R", "S", "T", "U", "V", "W", "X", "Y", "Z", "#")

@Composable
fun AlphabetQuickBar(
    selectedLetter: String,
    onSelectLetter: (String) -> Unit,
    availableLetters: Set<String>? = null
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(BgSlate, RoundedCornerShape(6.dp))
            .border(1.dp, BorderSlate, RoundedCornerShape(6.dp))
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        listOf(ALPHABET_ROW_1, ALPHABET_ROW_2).forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                rowItems.forEach { item ->
                    val isAll = item == "Alle"
                    val isActive = (isAll && (selectedLetter.isBlank() || selectedLetter == "Alle")) ||
                        (!isAll && selectedLetter == item)
                    val hasEntries = isAll || availableLetters == null || availableLetters.contains(item)
                    Box(
                        modifier = Modifier
                            .weight(if (isAll) 1.55f else 1f)
                            .background(
                                if (isActive) AccentSteel else CardSlate,
                                RoundedCornerShape(4.dp)
                            )
                            .border(
                                1.dp,
                                if (isActive) AccentSteel else BorderSlate,
                                RoundedCornerShape(4.dp)
                            )
                            .clickable {
                                if (isAll || selectedLetter == item) {
                                    onSelectLetter("Alle")
                                } else {
                                    onSelectLetter(item)
                                }
                            }
                            .padding(vertical = 3.5.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = item,
                            color = when {
                                isActive -> BgSlate
                                hasEntries -> TextPrimary
                                else -> TextMuted.copy(alpha = 0.4f)
                            },
                            fontSize = if (isAll) 8.5.sp else 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            style = CenteredPillTextStyle,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ContactSearchDropdown(
    persons: List<PersonEntity>,
    selectedPersonId: Long? = null,
    onSelectPerson: (PersonEntity) -> Unit,
    placeholderText: String = "🔎 Suchen",
    confirmButtonLabel: String = "✓ OK",
    onConfirmAction: (() -> Unit)? = null,
    allowNone: Boolean = false,
    noneLabel: String = "-- Keine --",
    onSelectNone: (() -> Unit)? = null,
    externalSearchQuery: String? = null,
    onExternalSearchQueryChange: ((String) -> Unit)? = null,
    externalSelectedLetter: String? = null,
    onExternalSelectedLetterChange: ((String) -> Unit)? = null,
    showInlineAlphabet: Boolean = false,
    checkedPersonIds: Set<Long>? = null,
    onToggleCheckedPerson: ((PersonEntity) -> Unit)? = null,
    hiddenPersons: List<PersonEntity> = emptyList(),
    onShowHidden: (() -> Unit)? = null
) {
    var internalExpanded by remember { mutableStateOf(false) }
    var internalQuery by remember { mutableStateOf("") }
    var internalLetter by remember { mutableStateOf("Alle") }

    val query = externalSearchQuery ?: internalQuery
    val setQuery: (String) -> Unit = onExternalSearchQueryChange ?: { internalQuery = it }
    val letter = externalSelectedLetter ?: internalLetter
    val setLetter: (String) -> Unit = onExternalSelectedLetterChange ?: { internalLetter = it }

    val availableLetters = remember(persons) {
        persons.map { extractLastNameInitial(it.name) }.toSet()
    }
    val sortedFiltered = remember(persons, query, letter) {
        persons
            .filter { matchesPersonSearchAndLetter(it, query, letter) }
            .sortedWith(LastNamePersonComparator)
    }
    val matchingHiddenCount = remember(hiddenPersons, query, letter) {
        if (hiddenPersons.isEmpty() || (query.isBlank() && (letter.isBlank() || letter == "Alle"))) 0
        else hiddenPersons.count { matchesPersonSearchAndLetter(it, query, letter) }
    }
    val selectedPerson = remember(persons, selectedPersonId) {
        persons.find { it.id == selectedPersonId }
    }
    val displayTitle = when {
        selectedPerson != null -> formatLastNameFirst(selectedPerson.name)
        allowNone && selectedPersonId == -1L -> noneLabel
        query.isNotBlank() || (letter.isNotBlank() && letter != "Alle") -> {
            val filterInfo = buildList {
                if (letter.isNotBlank() && letter != "Alle") add("[$letter]")
                if (query.isNotBlank()) add("„$query“")
            }.joinToString(" ")
            "🔎 Filter $filterInfo (${sortedFiltered.size} Treffer)"
        }
        else -> "$placeholderText (${persons.size})"
    }

    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CardSlate, RoundedCornerShape(8.dp))
                    .border(
                        1.dp,
                        if (internalExpanded || query.isNotBlank() || (letter.isNotBlank() && letter != "Alle")) AccentSteel else BorderSlate,
                        RoundedCornerShape(8.dp)
                    )
                    .clickable { internalExpanded = true }
                    .padding(horizontal = 10.dp, vertical = 9.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = displayTitle,
                    color = if (selectedPerson != null || query.isNotBlank() || (letter.isNotBlank() && letter != "Alle")) TextPrimary else TextSecondary,
                    fontSize = 12.5.sp,
                    fontWeight = if (selectedPerson != null) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (query.isNotBlank() || (letter.isNotBlank() && letter != "Alle")) {
                        Text(
                            text = "✕",
                            color = WarnAmber,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clickable {
                                    setQuery("")
                                    setLetter("Alle")
                                }
                                .padding(horizontal = 4.dp)
                        )
                    }
                    Text(
                        text = "▼ (${sortedFiltered.size})",
                        color = AccentSteel,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            if (internalExpanded) {
                Dialog(
                    onDismissRequest = { internalExpanded = false },
                    properties = DialogProperties(usePlatformDefaultWidth = false)
                ) {
                    val searchFocusRequester = remember { FocusRequester() }
                    val keyboardController = LocalSoftwareKeyboardController.current
                    LaunchedEffect(Unit) {
                        kotlinx.coroutines.delay(120)
                        runCatching { searchFocusRequester.requestFocus() }
                        keyboardController?.show()
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { internalExpanded = false }
                            .padding(horizontal = 14.dp, vertical = 28.dp),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 460.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(CardSlate, RoundedCornerShape(12.dp))
                                .border(1.5.dp, AccentSteel, RoundedCornerShape(12.dp))
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { }
                        ) {
                            // Oben fixierte Leiste: Bestätigen + Suche + ABCD-Schnellwahl
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(BgSlate)
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = if (selectedPerson != null) {
                                            "✓ ${formatLastNameFirst(selectedPerson.name)}"
                                        } else {
                                            "📋 ${sortedFiltered.size} Kontakte (Nachname A–Z)"
                                        },
                                        color = AccentSteel,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                                        CompactButton("✕") {
                                            internalExpanded = false
                                        }
                                        CompactButton(confirmButtonLabel) {
                                            onConfirmAction?.invoke()
                                            internalExpanded = false
                                        }
                                    }
                                }

                                OutlinedTextField(
                                    value = query,
                                    onValueChange = { setQuery(it) },
                                    label = { Text("🔎 Nachname / Vorname suchen...", fontSize = 11.sp) },
                                    trailingIcon = {
                                        if (query.isNotBlank()) {
                                            Text(
                                                "✕",
                                                color = WarnAmber,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier
                                                    .clickable { setQuery("") }
                                                    .padding(6.dp)
                                            )
                                        }
                                    },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .focusRequester(searchFocusRequester)
                                )

                                AlphabetQuickBar(
                                    selectedLetter = letter,
                                    onSelectLetter = { setLetter(it) },
                                    availableLetters = availableLetters
                                )
                            }

                            HorizontalDivider(color = BorderSlate)

                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f, fill = false)
                            ) {
                                if (allowNone) {
                                    item(key = "none_option") {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    onSelectNone?.invoke()
                                                    internalExpanded = false
                                                }
                                                .padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                noneLabel,
                                                color = if (selectedPersonId == -1L) AccentSteel else TextSecondary,
                                                fontSize = 13.sp,
                                                fontWeight = if (selectedPersonId == -1L) FontWeight.Bold else FontWeight.Normal
                                            )
                                        }
                                        HorizontalDivider(color = BorderSlate.copy(alpha = 0.5f))
                                    }
                                }
                                if (matchingHiddenCount > 0 && onShowHidden != null) {
                                    item(key = "hidden_hint_option") {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .background(BgSlate)
                                                .clickable {
                                                    internalExpanded = false
                                                    onShowHidden()
                                                }
                                                .padding(horizontal = 12.dp, vertical = 9.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                "👁 $matchingHiddenCount ausgeblendet für diesen Filter",
                                                color = WarnAmber,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Text(
                                                "Ausgeblendete zeigen →",
                                                color = AccentSteel,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                        HorizontalDivider(color = WarnAmber.copy(alpha = 0.5f))
                                    }
                                }
                                if (sortedFiltered.isEmpty()) {
                                    item(key = "empty_option") {
                                        Box(modifier = Modifier.padding(14.dp)) {
                                            Text(
                                                "Keine Kontakte für diesen Filter gefunden.",
                                                color = TextMuted,
                                                fontSize = 12.5.sp
                                            )
                                        }
                                    }
                                } else {
                                    items(sortedFiltered, key = { it.id }) { p ->
                                        val isSelected = p.id == selectedPersonId
                                        val isChecked = checkedPersonIds?.contains(p.id) == true
                                        val formattedName = formatLastNameFirst(p.name)
                                        val bdayShort = formatIsoToDdMmYyyy(p.birthdayIso)
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .background(if (isSelected || isChecked) BtnBg else CardSlate)
                                                .clickable {
                                                    if (onToggleCheckedPerson != null) {
                                                        onToggleCheckedPerson(p)
                                                    } else {
                                                        onSelectPerson(p)
                                                        internalExpanded = false
                                                    }
                                                }
                                                .padding(horizontal = 12.dp, vertical = 10.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = when {
                                                    checkedPersonIds != null -> "${if (isChecked) "☑️" else "⬜"} $formattedName"
                                                    isSelected -> "✓ $formattedName"
                                                    else -> formattedName
                                                },
                                                color = if (isSelected || isChecked) AccentSteel else TextPrimary,
                                                fontSize = 13.sp,
                                                fontWeight = if (isSelected || isChecked) FontWeight.Bold else FontWeight.Normal,
                                                modifier = Modifier.weight(1f)
                                            )
                                            if (bdayShort.isNotBlank()) {
                                                Text(
                                                    text = bdayShort,
                                                    color = TextMuted,
                                                    fontSize = 11.sp,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    modifier = Modifier.padding(start = 8.dp)
                                                )
                                            }
                                        }
                                        HorizontalDivider(color = BorderSlate.copy(alpha = 0.45f))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (showInlineAlphabet) {
            AlphabetQuickBar(
                selectedLetter = letter,
                onSelectLetter = { setLetter(it) },
                availableLetters = availableLetters
            )
        }
    }
}

fun formatIsoToDdMmYyyy(iso: String?): String {
    if (iso.isNullOrBlank()) return ""
    val clean = iso.trim()
    if (isRepeatDateSpec(clean)) {
        val rep = parseRepeatDateSpec(clean) ?: return clean
        val dParts = rep.nextDate.toString().split("-")
        val nextFormatted = if (dParts.size == 3) {
            "${dParts[2].padStart(2, '0')}.${dParts[1].padStart(2, '0')}.${dParts[0]}"
        } else rep.nextDate.toString()
        return "🔁 Alle ${formatRhythmTextDe(rep.count, rep.unit)} • Nächster: $nextFormatted"
    }
    if (isWeeklyDateSpec(clean)) {
        val wd = getWeeklyDayNumber(clean) ?: 1
        return "🔁 Jeden ${WEEKDAY_NAMES_DE[wd] ?: "Wochentag"}"
    }
    val norm = ContactResolver.normalizeBirthdayIso(clean) ?: clean
    if (norm.startsWith("--")) {
        val parts = norm.removePrefix("--").split("-")
        if (parts.size == 2) return "${parts[1].padStart(2, '0')}.${parts[0].padStart(2, '0')}."
    }
    val parts = norm.split("-")
    return if (parts.size == 3) {
        "${parts[2].padStart(2, '0')}.${parts[1].padStart(2, '0')}.${parts[0]}"
    } else clean
}

fun normalizeDateInputToIso(input: String): String {
    val clean = input.trim()
    if (clean.isBlank()) return ""
    if (isWeeklyDateSpec(clean) || isRepeatDateSpec(clean)) return clean
    ContactResolver.normalizeBirthdayIso(clean, preferDayFirstForTwoPartDash = true)?.let { return it }
    if (clean.contains(".")) {
        val parts = clean.trimEnd('.').split(".").map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size == 3) {
            return "${parts[2].padStart(4, '0')}-${parts[1].padStart(2, '0')}-${parts[0].padStart(2, '0')}"
        }
        if (parts.size == 2) {
            return "--${parts[1].padStart(2, '0')}-${parts[0].padStart(2, '0')}"
        }
    }
    return clean
}

fun formatCompactBirthdayLine(birthdayIso: String?, today: LocalDate = LocalDate.now()): String? {
    if (birthdayIso.isNullOrBlank()) return null
    val dateStr = formatIsoToDdMmYyyy(birthdayIso)
    val ageStr = ContactResolver.formatUpcomingAge(birthdayIso, today)
    val days = ContactResolver.daysUntilNextBirthday(birthdayIso, today)
    val whenStr = when (days) {
        null -> ""
        0L -> "heute"
        1L -> "in 1 Tag"
        else -> "in $days Tagen"
    }
    return listOf(dateStr, "$ageStr $whenStr".trim()).filter { it.isNotBlank() }.joinToString("  •  ")
}

fun formatPassedBirthdayLine(birthdayIso: String?, today: LocalDate = LocalDate.now()): String? {
    if (birthdayIso.isNullOrBlank()) return null
    val dateStr = formatIsoToDdMmYyyy(birthdayIso)
    val passedAgeStr = ContactResolver.formatPassedAge(birthdayIso, today)
    val negDays = ContactResolver.negativeDaysSinceLastBirthday(birthdayIso, today) ?: return dateStr
    val negLabel = when (negDays) {
        0L -> "0 Tage (heute)"
        -1L -> "-1 Tag"
        else -> "$negDays Tage"
    }
    return "$dateStr  •  $passedAgeStr ($negLabel)"
}

data class OverviewTimelineItem(
    val uniqueKey: String,
    val person: PersonEntity,
    val daysUntil: Long,
    val typePriority: Int, // 0 = Geburtstag, 1 = Erinnerung/Termin, 2 = Melde-Timer, 3 = nur Verknüpfung
    val pillText: String,
    val isUrgent: Boolean,
    val isSoon: Boolean,
    val isRecurring: Boolean,
    val isBirthdayToday: Boolean = false,
    val isCongratulatedToday: Boolean = false,
    val primaryLine: String,
    val secondaryLine: String = "",
    val popupReason: String,
    val meterReminder: MeterReminderEntity? = null
)

@Composable
fun OverviewCountdownPill(
    pillText: String,
    isUrgent: Boolean,
    isSoon: Boolean,
    isRecurring: Boolean = false,
    isBirthdayToday: Boolean = false,
    isCongratulatedToday: Boolean = false
) {
    if (pillText.isBlank()) return
    val festiveGold = Color(0xFFD97706)
    val bgColor = when {
        isBirthdayToday && isCongratulatedToday -> TreeGreen.copy(alpha = 0.16f)
        isBirthdayToday -> festiveGold
        isUrgent -> WarnAmber
        isSoon -> AccentSteel.copy(alpha = 0.16f)
        isRecurring -> TreeGreen.copy(alpha = 0.14f)
        else -> BtnBg
    }
    val borderColor = when {
        isBirthdayToday && isCongratulatedToday -> TreeGreen
        isBirthdayToday -> festiveGold
        isUrgent -> WarnAmber
        isSoon -> AccentSteel
        isRecurring -> TreeGreen
        else -> BorderSlate
    }
    val textColor = when {
        isBirthdayToday && isCongratulatedToday -> TreeGreen
        isBirthdayToday -> Color.White
        isUrgent -> Color.White
        isSoon -> AccentSteel
        isRecurring -> TreeGreen
        else -> TextSecondary
    }
    Box(
        modifier = Modifier
            .background(bgColor, RoundedCornerShape(999.dp))
            .border(1.dp, borderColor, RoundedCornerShape(999.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = pillText,
            color = textColor,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            style = CenteredPillTextStyle,
            maxLines = 1,
            softWrap = false
        )
    }
}

fun buildOverviewTimelineItems(
    filteredPersons: List<PersonEntity>,
    allPersons: List<PersonEntity>,
    specialEvents: List<SpecialEventEntity>,
    relations: List<RelationEntity>,
    showPastDates: Boolean,
    sortMode: String, // "upcoming" | "lastname"
    congratulatedMap: Map<Long, BirthdayCongratulationRecord> = emptyMap(),
    today: LocalDate = LocalDate.now()
): List<OverviewTimelineItem> {
    val entries = mutableListOf<OverviewTimelineItem>()

    if (showPastDates) {
        filteredPersons.forEach { person ->
            if (!person.birthdayIso.isNullOrBlank()) {
                val negDays = ContactResolver.negativeDaysSinceLastBirthday(person.birthdayIso, today)
                if (negDays != null) {
                    val isBdayToday = negDays == 0L
                    val congRec = if (isBdayToday) congratulatedMap[person.id]?.takeIf { it.year == today.year } else null
                    val pill = when {
                        isBdayToday && congRec != null -> "✅ Gratuliert"
                        isBdayToday -> "🎉 Heute!"
                        else -> "🎂 vor ${abs(negDays)}T"
                    }
                    entries += OverviewTimelineItem(
                        uniqueKey = "past_bday_${person.id}",
                        person = person,
                        daysUntil = abs(negDays),
                        typePriority = 0,
                        pillText = pill,
                        isUrgent = isBdayToday && congRec == null,
                        isSoon = abs(negDays) <= 14L,
                        isRecurring = false,
                        isBirthdayToday = isBdayToday,
                        isCongratulatedToday = congRec != null,
                        primaryLine = "🎂 ${formatPassedBirthdayLine(person.birthdayIso, today).orEmpty()}" +
                            if (congRec != null) " • ✅ ${congRec.channel}" else "",
                        popupReason = if (isBdayToday) "🎂 Geburtstag" else "Nachträglich zum Geburtstag"
                    )
                }
            }
            specialEvents.filter { it.personId == person.id }.forEach { ev ->
                if (!isWeeklyDateSpec(ev.dateIso) && !isRepeatDateSpec(ev.dateIso)) {
                    val d = runCatching { LocalDate.parse(ev.dateIso.trim()) }.getOrNull()
                    if (d != null && !d.isAfter(today)) {
                        val ago = ChronoUnit.DAYS.between(d, today)
                        val pill = if (ago == 0L) "🔔 Heute!" else "🔔 vor ${ago}T"
                        entries += OverviewTimelineItem(
                            uniqueKey = "past_ev_${ev.id}",
                            person = person,
                            daysUntil = ago,
                            typePriority = 1,
                            pillText = pill,
                            isUrgent = ago == 0L,
                            isSoon = ago <= 14L,
                            isRecurring = false,
                            primaryLine = "🔔 ${ev.title}  •  ${formatIsoToDdMmYyyy(ev.dateIso)}",
                            secondaryLine = ev.note,
                            popupReason = "Erinnerung: ${ev.title}"
                        )
                    }
                }
            }
        }
        return if (sortMode == "lastname") {
            entries.sortedWith(
                compareBy<OverviewTimelineItem, PersonEntity>(LastNamePersonComparator) { it.person }
                    .thenBy { it.daysUntil }
            )
        } else {
            entries.sortedWith(
                compareBy<OverviewTimelineItem> { it.daysUntil }
                    .thenBy { it.typePriority }
                    .thenBy(LastNamePersonComparator) { it.person }
            )
        }
    }

    // Anstehende Ereignisse inkl. mehrfacher Einträge bei wiederkehrenden Terminen / Timern & mehreren Ereignissen pro Kontakt
    filteredPersons.forEach { person ->
        var hasAnyDatedEntry = false

        val personRelations = relations
            .filter { it.fromPersonId == person.id }
            .mapNotNull { rel -> allPersons.find { it.id == rel.toPersonId }?.let { rel to it } }
        val incomingOnlyRelations = relations
            .filter { inc ->
                inc.toPersonId == person.id &&
                    personRelations.none { it.second.id == inc.fromPersonId }
            }
            .mapNotNull { inc ->
                allPersons.find { it.id == inc.fromPersonId }?.let { inverseRelationLabel(inc.relationLabel) to it }
            }
        val relationSummary = buildList {
            personRelations.forEach { (rel, target) ->
                add("${rel.relationLabel} ${formatLastNameFirst(target.name)}")
            }
            incomingOnlyRelations.forEach { (invLabel, target) ->
                add("$invLabel ${formatLastNameFirst(target.name)}")
            }
        }.joinToString(" • ")

        // 1. Geburtstag
        if (!person.birthdayIso.isNullOrBlank()) {
            val bdayDays = ContactResolver.daysUntilNextBirthday(person.birthdayIso, today)
            if (bdayDays != null) {
                hasAnyDatedEntry = true
                val isBdayToday = bdayDays == 0L
                val congRec = if (isBdayToday) congratulatedMap[person.id]?.takeIf { it.year == today.year } else null
                val pill = when {
                    isBdayToday && congRec != null -> "✅ Gratuliert"
                    isBdayToday -> "🎉 Heute!"
                    bdayDays == 1L -> "🎂 Morgen!"
                    bdayDays in 2L..7L -> "🎂 in ${bdayDays}T"
                    else -> ""
                }
                val ageInfo = ContactResolver.formatUpcomingAge(person.birthdayIso, today)
                val baseBdayLine = formatCompactBirthdayLine(person.birthdayIso, today).orEmpty()
                entries += OverviewTimelineItem(
                    uniqueKey = "bday_${person.id}",
                    person = person,
                    daysUntil = bdayDays,
                    typePriority = 0,
                    pillText = pill,
                    isUrgent = isBdayToday && congRec == null,
                    isSoon = bdayDays in 1L..7L,
                    isRecurring = false,
                    isBirthdayToday = isBdayToday,
                    isCongratulatedToday = congRec != null,
                    primaryLine = (if (isBdayToday && congRec == null) "🎉🎂 " else "🎂 ") +
                        baseBdayLine +
                        (if (congRec != null) " • ✅ ${congRec.channel}" else ""),
                    secondaryLine = if (relationSummary.isNotBlank() && person.hasNoOwnPhone) "🔗 $relationSummary" else "",
                    popupReason = if (ageInfo.isBlank() || ageInfo.equals("Geburtstag", ignoreCase = true)) {
                        "🎂 Geburtstag"
                    } else {
                        "🎂 Geburtstag ($ageInfo)"
                    }
                )
            }
        }

        // 2. Erinnerungen & wiederkehrende Termine (WEEKLY:, REPEAT: und Einzeltermine)
        specialEvents.filter { it.personId == person.id }.forEach { ev ->
            when {
                isRepeatDateSpec(ev.dateIso) -> {
                    val rep = parseRepeatDateSpec(ev.dateIso, today)
                    if (rep != null) {
                        val rhythmStr = formatRhythmTextDe(rep.count, rep.unit)
                        var occDate = rep.nextDate
                        for (occIdx in 0 until 6) {
                            val diff = ChronoUnit.DAYS.between(today, occDate)
                            if (occIdx > 0 && diff > 180L) break
                            hasAnyDatedEntry = true
                            val dateStr = formatIsoToDdMmYyyy(occDate.toString())
                            val pill = when (diff) {
                                0L -> "🔔 Heute!"
                                1L -> "🔔 Morgen!"
                                else -> "🔁 in ${diff}T"
                            }
                            entries += OverviewTimelineItem(
                                uniqueKey = "ev_${ev.id}_$occIdx",
                                person = person,
                                daysUntil = diff,
                                typePriority = 1,
                                pillText = pill,
                                isUrgent = diff == 0L,
                                isSoon = diff in 1L..7L,
                                isRecurring = true,
                                primaryLine = "🔁 ${ev.title}  •  $dateStr (alle $rhythmStr)",
                                secondaryLine = ev.note,
                                popupReason = "Erinnerung: ${ev.title}"
                            )
                            occDate = addIntervalToIsoDate(occDate, rep.count, rep.unit)
                        }
                    }
                }
                isWeeklyDateSpec(ev.dateIso) -> {
                    val wd = getWeeklyDayNumber(ev.dateIso) ?: 1
                    val firstDiff = daysUntilWeeklyDay(wd, today)
                    val dayName = WEEKDAY_NAMES_DE[wd] ?: "Wochentag"
                    for (occIdx in 0 until 6) {
                        val diff = firstDiff + occIdx * 7L
                        if (occIdx > 0 && diff > 60L) break
                        hasAnyDatedEntry = true
                        val occDate = today.plusDays(diff)
                        val dateStr = formatIsoToDdMmYyyy(occDate.toString())
                        val pill = when (diff) {
                            0L -> "🔔 Heute!"
                            1L -> "🔔 Morgen!"
                            else -> "🔁 in ${diff}T"
                        }
                        entries += OverviewTimelineItem(
                            uniqueKey = "ev_${ev.id}_$occIdx",
                            person = person,
                            daysUntil = diff,
                            typePriority = 1,
                            pillText = pill,
                            isUrgent = diff == 0L,
                            isSoon = diff in 1L..7L,
                            isRecurring = true,
                            primaryLine = "🔁 ${ev.title}  •  $dayName, $dateStr",
                            secondaryLine = ev.note,
                            popupReason = "Erinnerung: ${ev.title}"
                        )
                    }
                }
                else -> {
                    val parsed = runCatching { LocalDate.parse(ev.dateIso.trim()) }.getOrNull()
                    if (parsed != null) {
                        val diff = ChronoUnit.DAYS.between(today, parsed)
                        if (diff >= 0L) {
                            hasAnyDatedEntry = true
                            val dateStr = formatIsoToDdMmYyyy(parsed.toString())
                            val pill = when (diff) {
                                0L -> "🔔 Heute!"
                                1L -> "🔔 Morgen!"
                                else -> "🔔 in ${diff}T"
                            }
                            entries += OverviewTimelineItem(
                                uniqueKey = "ev_${ev.id}_0",
                                person = person,
                                daysUntil = diff,
                                typePriority = 1,
                                pillText = pill,
                                isUrgent = diff == 0L,
                                isSoon = diff in 1L..14L,
                                isRecurring = false,
                                primaryLine = "🔔 ${ev.title}  •  $dateStr",
                                secondaryLine = ev.note,
                                popupReason = "Erinnerung: ${ev.title}"
                            )
                        }
                    }
                }
            }
        }

        // 3. Melde-Timer (wiederkehrend oder einmaliger Termin)
        if (person.timerEnabled) {
            val firstTimer = ContactResolver.nextTimerDate(person, today)
            if (firstTimer != null) {
                val isOneTimeTimer = person.timerUnit.equals(TimerUnit.ONCE.name, ignoreCase = true)
                val rhythmStr = formatRhythmTextDe(person.timerInterval, person.timerUnit)
                var curTimer: LocalDate = firstTimer
                val maxOcc = if (isOneTimeTimer) 1 else 5
                for (occIdx in 0 until maxOcc) {
                    val rawDiff = ChronoUnit.DAYS.between(today, curTimer)
                    if (occIdx > 0 && rawDiff > 90L) break
                    hasAnyDatedEntry = true
                    val sortDays = rawDiff.coerceAtLeast(0L)
                    val dateStr = formatIsoToDdMmYyyy(curTimer.toString())
                    val pill = when {
                        rawDiff < 0L -> "⏳ Überfällig!"
                        rawDiff == 0L -> "⏳ Heute!"
                        rawDiff == 1L -> "⏳ Morgen"
                        else -> "⏳ in ${rawDiff}T"
                    }
                    entries += OverviewTimelineItem(
                        uniqueKey = "timer_${person.id}_$occIdx",
                        person = person,
                        daysUntil = sortDays,
                        typePriority = 2,
                        pillText = pill,
                        isUrgent = rawDiff <= 0L,
                        isSoon = rawDiff in 1L..7L,
                        isRecurring = !isOneTimeTimer,
                        primaryLine = if (isOneTimeTimer) {
                            "📅 Einmaliger Termin  •  $dateStr"
                        } else {
                            "⏳ Melde-Timer (alle $rhythmStr)  •  $dateStr"
                        },
                        popupReason = if (isOneTimeTimer) "Termin" else "Melde-Timer"
                    )
                    if (isOneTimeTimer) break
                    val baseForNext = if (curTimer.isBefore(today)) today else curTimer
                    curTimer = addIntervalToIsoDate(baseForNext, person.timerInterval, person.timerUnit)
                }
            }
        }

        // 4. Verknüpfte Kontakte ohne eigenes Datum/Ereignis (am Ende der Liste einreihen)
        if (!hasAnyDatedEntry && relationSummary.isNotBlank()) {
            entries += OverviewTimelineItem(
                uniqueKey = "relonly_${person.id}",
                person = person,
                daysUntil = Long.MAX_VALUE,
                typePriority = 3,
                pillText = "",
                isUrgent = false,
                isSoon = false,
                isRecurring = false,
                primaryLine = "🔗 $relationSummary",
                popupReason = "Nachricht"
            )
        }
    }

    return if (sortMode == "lastname") {
        entries.sortedWith(
            compareBy<OverviewTimelineItem, PersonEntity>(LastNamePersonComparator) { it.person }
                .thenBy { it.daysUntil }
                .thenBy { it.typePriority }
        )
    } else {
        entries.sortedWith(
            compareBy<OverviewTimelineItem> { it.daysUntil }
                .thenBy { it.typePriority }
                .thenBy(LastNamePersonComparator) { it.person }
        )
    }
}

data class WichtelParticipant(
    val id: Long,
    val personId: Long? = null,
    val name: String,
    val phone: String = "",
    val email: String = "",
    val wishText: String = "",
    val noGos: String = "",
    val address: String = "",
    val wishlistUrl: String = "",
    val extraWishUrls: List<String> = emptyList(),
    val drawnTargetId: Long? = null,
    val lastYearTargetId: Long? = null,
    val notifiedVia: String = "",
    val cloudPid: Int = 0,
    val directToken: String = "",
    val cloudOpened: Boolean = false,
    val cloudHasPin: Boolean = false,
    val cloudHasPush: Boolean = false,
    val cloudHasWishlist: Boolean = false
)

data class WichtelGroup(
    val id: Long,
    val groupName: String,
    val adminName: String,
    val motto: String = "🎁 Klassisches Wichteln",
    val budget: String = "25 €",
    val revealDateIso: String = "${LocalDate.now().year}-12-24",
    val revealTime: String = "",
    val reminderDaysBefore: Int = 7,
    val excludeCouples: Boolean = true,
    val excludeLastYear: Boolean = true,
    val forceRevealed: Boolean = false,
    val isDrawn: Boolean = false,
    val cloudRoundId: String = "",
    val cloudSyncedAt: String = "",
    val cloudTotalMessages: Int = 0,
    val cloudUnreadMessages: Int = 0,
    val participants: List<WichtelParticipant> = emptyList()
)

fun parseWichtelGroupsJson(raw: String?): List<WichtelGroup> {
    if (raw.isNullOrBlank()) return emptyList()
    return runCatching {
        val arr = JSONArray(raw)
        (0 until arr.length()).map { i ->
            val obj = arr.getJSONObject(i)
            val pArr = obj.optJSONArray("participants") ?: JSONArray()
            val parts = (0 until pArr.length()).map { j ->
                val pObj = pArr.getJSONObject(j)
                val extraArr = pObj.optJSONArray("extraWishUrls")
                val extras = if (extraArr != null) {
                    (0 until extraArr.length()).mapNotNull { k -> extraArr.optString(k).takeIf { it.isNotBlank() } }
                } else emptyList()
                WichtelParticipant(
                    id = pObj.optLong("id", System.nanoTime()),
                    personId = pObj.optLong("personId", -1L).takeIf { it > 0 },
                    name = pObj.optString("name", ""),
                    phone = pObj.optString("phone", ""),
                    email = pObj.optString("email", ""),
                    wishText = pObj.optString("wishText", ""),
                    noGos = pObj.optString("noGos", ""),
                    address = pObj.optString("address", ""),
                    wishlistUrl = pObj.optString("wishlistUrl", ""),
                    extraWishUrls = extras,
                    drawnTargetId = pObj.optLong("drawnTargetId", -1L).takeIf { it > 0 },
                    lastYearTargetId = pObj.optLong("lastYearTargetId", -1L).takeIf { it > 0 },
                    notifiedVia = pObj.optString("notifiedVia", ""),
                    cloudPid = pObj.optInt("cloudPid", 0),
                    directToken = pObj.optString("directToken", ""),
                    cloudOpened = pObj.optBoolean("cloudOpened", false),
                    cloudHasPin = pObj.optBoolean("cloudHasPin", false),
                    cloudHasPush = pObj.optBoolean("cloudHasPush", false),
                    cloudHasWishlist = pObj.optBoolean("cloudHasWishlist", false)
                )
            }
            WichtelGroup(
                id = obj.optLong("id", System.nanoTime()),
                groupName = obj.optString("groupName", "Wichtelrunde"),
                adminName = obj.optString("adminName", "Admin"),
                motto = obj.optString("motto", "🎁 Klassisches Wichteln"),
                budget = obj.optString("budget", "25 €"),
                revealDateIso = obj.optString("revealDateIso", "${LocalDate.now().year}-12-24"),
                revealTime = obj.optString("revealTime", ""),
                reminderDaysBefore = obj.optInt("reminderDaysBefore", 7),
                excludeCouples = obj.optBoolean("excludeCouples", true),
                excludeLastYear = obj.optBoolean("excludeLastYear", true),
                forceRevealed = obj.optBoolean("forceRevealed", false),
                isDrawn = obj.optBoolean("isDrawn", false),
                cloudRoundId = obj.optString("cloudRoundId", ""),
                cloudSyncedAt = obj.optString("cloudSyncedAt", ""),
                cloudTotalMessages = obj.optInt("cloudTotalMessages", 0),
                cloudUnreadMessages = obj.optInt("cloudUnreadMessages", 0),
                participants = parts
            )
        }
    }.getOrElse { emptyList() }
}

fun serializeWichtelGroupsJson(groups: List<WichtelGroup>): String {
    val arr = JSONArray()
    groups.forEach { g ->
        arr.put(
            JSONObject().apply {
                put("id", g.id)
                put("groupName", g.groupName)
                put("adminName", g.adminName)
                put("motto", g.motto)
                put("budget", g.budget)
                put("revealDateIso", g.revealDateIso)
                put("revealTime", g.revealTime)
                put("reminderDaysBefore", g.reminderDaysBefore)
                put("excludeCouples", g.excludeCouples)
                put("excludeLastYear", g.excludeLastYear)
                put("forceRevealed", g.forceRevealed)
                put("isDrawn", g.isDrawn)
                put("cloudRoundId", g.cloudRoundId)
                put("cloudSyncedAt", g.cloudSyncedAt)
                put("cloudTotalMessages", g.cloudTotalMessages)
                put("cloudUnreadMessages", g.cloudUnreadMessages)
                val pArr = JSONArray()
                g.participants.forEach { p ->
                    pArr.put(
                        JSONObject().apply {
                            put("id", p.id)
                            put("personId", p.personId ?: -1L)
                            put("name", p.name)
                            put("phone", p.phone)
                            put("email", p.email)
                            put("wishText", p.wishText)
                            put("noGos", p.noGos)
                            put("address", p.address)
                            put("wishlistUrl", p.wishlistUrl)
                            put("extraWishUrls", JSONArray(p.extraWishUrls))
                            put("drawnTargetId", p.drawnTargetId ?: -1L)
                            put("lastYearTargetId", p.lastYearTargetId ?: -1L)
                            put("notifiedVia", p.notifiedVia)
                            put("cloudPid", p.cloudPid)
                            put("directToken", p.directToken)
                            put("cloudOpened", p.cloudOpened)
                            put("cloudHasPin", p.cloudHasPin)
                            put("cloudHasPush", p.cloudHasPush)
                            put("cloudHasWishlist", p.cloudHasWishlist)
                        }
                    )
                }
                put("participants", pArr)
            }
        )
    }
    return arr.toString()
}

data class WichtelHistoryPair(
    val giverName: String,
    val giverPersonId: Long? = null,
    val giverPhone: String = "",
    val receiverName: String,
    val receiverPersonId: Long? = null,
    val wishText: String = "",
    val noGos: String = "",
    val address: String = "",
    val wishlistUrl: String = ""
)

data class WichtelHistoryEntry(
    val id: Long,
    val year: Int,
    val groupName: String,
    val adminName: String,
    val motto: String = "🎁 Klassisches Wichteln",
    val budget: String = "25 €",
    val completedDateIso: String = "",
    val pairings: List<WichtelHistoryPair> = emptyList()
)

fun parseWichtelHistoryJson(raw: String?): List<WichtelHistoryEntry> {
    if (raw.isNullOrBlank()) return emptyList()
    return runCatching {
        val arr = JSONArray(raw)
        (0 until arr.length()).map { i ->
            val obj = arr.getJSONObject(i)
            val pairArr = obj.optJSONArray("pairings") ?: JSONArray()
            val pairs = (0 until pairArr.length()).map { j ->
                val pObj = pairArr.getJSONObject(j)
                WichtelHistoryPair(
                    giverName = pObj.optString("giverName", ""),
                    giverPersonId = pObj.optLong("giverPersonId", -1L).takeIf { it > 0 },
                    giverPhone = pObj.optString("giverPhone", ""),
                    receiverName = pObj.optString("receiverName", ""),
                    receiverPersonId = pObj.optLong("receiverPersonId", -1L).takeIf { it > 0 },
                    wishText = pObj.optString("wishText", ""),
                    noGos = pObj.optString("noGos", ""),
                    address = pObj.optString("address", ""),
                    wishlistUrl = pObj.optString("wishlistUrl", "")
                )
            }
            WichtelHistoryEntry(
                id = obj.optLong("id", System.nanoTime() + i),
                year = obj.optInt("year", LocalDate.now().year - 1),
                groupName = obj.optString("groupName", "Wichtelrunde"),
                adminName = obj.optString("adminName", "Admin"),
                motto = obj.optString("motto", "🎁 Klassisches Wichteln"),
                budget = obj.optString("budget", "25 €"),
                completedDateIso = obj.optString("completedDateIso", ""),
                pairings = pairs
            )
        }
    }.getOrElse { emptyList() }
}

fun serializeWichtelHistoryJson(history: List<WichtelHistoryEntry>): String {
    val arr = JSONArray()
    history.forEach { h ->
        arr.put(
            JSONObject().apply {
                put("id", h.id)
                put("year", h.year)
                put("groupName", h.groupName)
                put("adminName", h.adminName)
                put("motto", h.motto)
                put("budget", h.budget)
                put("completedDateIso", h.completedDateIso)
                val pArr = JSONArray()
                h.pairings.forEach { p ->
                    pArr.put(
                        JSONObject().apply {
                            put("giverName", p.giverName)
                            put("giverPersonId", p.giverPersonId ?: -1L)
                            put("giverPhone", p.giverPhone)
                            put("receiverName", p.receiverName)
                            put("receiverPersonId", p.receiverPersonId ?: -1L)
                            put("wishText", p.wishText)
                            put("noGos", p.noGos)
                            put("address", p.address)
                            put("wishlistUrl", p.wishlistUrl)
                        }
                    )
                }
                put("pairings", pArr)
            }
        )
    }
    return arr.toString()
}

val DEFAULT_BIRTHDAY_GREETINGS = listOf(
    "Alles Gute zum Geburtstag, {Name}! Möge heute nicht nur der Sektkorken ordentlich knallen. 🥂😉",
    "Herzlichen Glückwunsch, {Name}! Du bist jetzt in einem Alter, in dem ‚eine heiße Nacht‘ meistens eine Heizdecke beinhaltet. 🔥😏",
    "Happy Birthday, {Name}! Pustest du heute nur Kerzen aus oder wird’s später noch spannender? 🎂😉",
    "Alles Gute, {Name}! Keine Sorge wegen des Alters – im Dunkeln siehst du immer noch verdammt knackig aus. 😏✨",
    "Glückwunsch zum Geburtstag, {Name}! Möge deine Ausdauer im Bett immer länger halten als dein Handyakku. 🔋😉",
    "Happy Birthday, {Name}! Offiziell wieder ein Jahr reifer – inoffiziell immer noch genauso verdorben. 😈🥂",
    "Alles Gute, {Name}! Ab heute knacken morgens zwar die Gelenke, aber hoffentlich abends noch das Lattenrost. 😉🛏️",
    "Herzlichen Glückwunsch, {Name}! Du bist wie guter Wein: schwer zu kriegen, leicht berauschend und am besten flach gelagert. 🍷😏",
    "Happy Birthday, {Name}! Ich wünsche dir heute Geschenke zum Auspacken – und jemanden, der dich danach auspackt. 🎁😉",
    "Alles Gute zum Geburtstag, {Name}! Denk dran: Wer rastet, der rostet – also bleib schön gelenkig. 😏🤸",
    "Glückwunsch, {Name}! Schön, dass wenigstens die Kerzen auf deiner Torte heute zuverlässig stehen. 🕯️😉",
    "Happy Birthday, {Name}! Möge dein Tag kurz im Büro und verdammt lang unter der Bettdecke sein. 🛌😏",
    "Alles Gute, {Name}! Ein Jahr näher an der Rente, aber zum Glück noch weit weg von brav. 😈🎉",
    "Herzlichen Glückwunsch, {Name}! Ab einem gewissen Alter nennt man es nicht mehr ‚wild‘, sondern ‚kreislaufanregend‘. 💓😉",
    "Happy Birthday, {Name}! Lass dich heute ordentlich vernaschen – zur Not tut’s erstmal auch die Torte. 🍰😏",
    "Alles Gute zum Geburtstag, {Name}! Du wirst nicht älter, du steigst nur im Sammlerwert – leichte Gebrauchsspuren inklusive. 😉🏷️",
    "Glückwunsch, {Name}! Ich wünsche dir heute so viel Action, dass morgen der Muskelkater gratuliert. 💪😏",
    "Happy Birthday, {Name}! Möge heute Abend mehr brennen als nur die Deko auf dem Kuchen. 🔥😉",
    "Alles Gute, {Name}! Statistisch gesehen hast du heute Geburtstag. Praktisch gesehen einen Grund zum Eskalieren. 🥂😈",
    "Herzlichen Glückwunsch, {Name}! Bleib sauber – oder noch besser: lass dich heute mal nicht erwischen. 😏🎉",
    "Happy Birthday, {Name}! In deinem Alter sollte man es ruhig angehen lassen… sagte absolut niemand. Gib Gas! 😉🚀",
    "Alles Gute, {Name}! Schön, dass du trotz fortgeschrittenem Baujahr noch ohne Starthilfe auf Touren kommst. 🚗😏",
    "Glückwunsch zum Geburtstag, {Name}! Mögen deine Falten nur vom Lachen kommen – oder von unanständig guten Nächten. 😉✨",
    "Happy Birthday, {Name}! Heute darfst du dir alles wünschen – außer Jugend, der Zug ist abgefahren. 🚂😏",
    "Alles Gute, {Name}! Lass heute die Sau raus, aber denk dran: Ab dreißig dauert die Reha drei Tage. 🐷😉",
    "Herzlichen Glückwunsch, {Name}! Ich hoffe, du wirst heute nach allen Regeln der Kunst verwöhnt – Jugendfreigabe optional. 😏🥂",
    "Happy Birthday, {Name}! Du siehst keinen Tag älter aus als jemand, der dringend einen Schnaps und Zärtlichkeit braucht. 🥃😉",
    "Alles Gute zum Geburtstag, {Name}! Vergiss die Weisheit des Alters – ein bisschen Unvernunft steht dir deutlich besser. 😈🎂",
    "Glückwunsch, {Name}! Wenn dir heute heiß wird, liegt’s hoffentlich nicht nur an den vielen Kerzen im Raum. 🔥😏",
    "Happy Birthday, {Name}! Möge dein Rücken heute alles mitmachen, was dein Kopf sich schmutziges ausdenkt. 😉🛏️",
    "Alles Gute, {Name}! Wieder ein Jahr rum, und du siehst immer noch gefährlich gut aus – zumindest bei gedimmtem Licht. 🕯️😏",
    "Herzlichen Glückwunsch, {Name}! Feier heute so, dass die Nachbarn morgen höflich wegschauen. 😉🍾",
    "Happy Birthday, {Name}! Kuchen macht glücklich, guter Sex verbrennt die Kalorien wieder – ich sag’s ja nur. 🍰😏",
    "Alles Gute zum Geburtstag, {Name}! Du bist nicht alt, du bist einfach schon länger scharf als andere. 🌶️😉",
    "Glückwunsch, {Name}! Heute ist dein Ehrentag – tu nichts, was ich nicht auch genießen würde. 😈🥂",
    "Happy Birthday, {Name}! Ich wünsche dir für das neue Lebensjahr feste Nerven, gute Laune und noch bessere Matratzenfedern. 🛏️😏",
    "Alles Gute, {Name}! Mit jedem Jahr sinkt das Schamgefühl – beste Voraussetzungen für heute Abend! 😉🎉",
    "Herzlichen Glückwunsch, {Name}! Mögest du heute öfter flachgelegt werden als dein Geschenkpapier. 🎁😏",
    "Happy Birthday, {Name}! Keine Panik vor dem Alter – Antiquitäten werden schließlich auch mit Samthandschuhen angefasst. 🧤😉",
    "Alles Gute zum Geburtstag, {Name}! Trink nicht mehr, als mit aller Gewalt reingeht, und bleib unanständig charmant. 🍻😏",
    "Glückwunsch, {Name}! Du hast jetzt das perfekte Alter: erfahren genug für gute Tricks, jung genug zum Wiederholen. 😉✨",
    "Happy Birthday, {Name}! Ich wollte dir erst Vernunft schenken, aber wir wissen beide, dass du damit nichts anfängst. 😈🎁",
    "Alles Gute, {Name}! Möge heute nicht nur die Sahne auf deinem Kuchen steif geschlagen sein. 🍰😉",
    "Herzlichen Glückwunsch, {Name}! Ein weiteres Jahr erfolgreich überlebt – zur Belohnung gibt’s heute hoffentlich Hautkontakt. 😏🥂",
    "Happy Birthday, {Name}! Denk beim Auspusten dran: Tief Luft holen kann heute Abend auch noch nützlich werden. 🎂😉",
    "Alles Gute zum Geburtstag, {Name}! Du hältst dich erstaunlich frisch – liegt bestimmt an den unmoralischen Gedanken. 😈✨",
    "Glückwunsch, {Name}! Ab jetzt zählt jede schlaflose Nacht doppelt – sorg wenigstens dafür, dass sie sich lohnt. 😉🌙",
    "Happy Birthday, {Name}! Möge dein Glas heute immer voll und deine Kleidung heute Abend schnell im Weg sein. 🥂😏",
    "Alles Gute, {Name}! Du bist der lebende Beweis, dass man auch mit Reifeprüfung noch ordentlich Flausen im Kopf hat. 😉🎈",
    "Herzlichen Glückwunsch, {Name}! Lass es heute ordentlich krachen – Ibuprofen legen wir vorsorglich schon mal bereit. 💊😏",
    "Happy Birthday, {Name}! Ich wünsche dir jemanden, der dich heute genauso hungrig anschaut wie du das Buffet. 🍽️😉",
    "Alles Gute zum Geburtstag, {Name}! Schön, dass dein Humor genauso trocken und dein Blick genauso schmutzig geblieben ist. 😏🥃",
    "Glückwunsch, {Name}! Wer braucht schon ewige Jugend, wenn man stattdessen besseren Geschmack und weniger Hemmungen hat? 😈🥂",
    "Happy Birthday, {Name}! Heute wird nicht nach dem Alter gefragt, sondern nur nach ‚oben oder unten?‘ 😉🔥",
    "Alles Gute, {Name}! Möge dein neues Lebensjahr weniger Drama und deutlich mehr horizontale Highlights bieten. 🛏️😏",
    "Herzlichen Glückwunsch, {Name}! Du bist wie ein Klassiker mit ordentlich Hubraum: laut, durstig und schwer zu bändigen. 🏎️😉",
    "Happy Birthday, {Name}! Lass dir heute alle Wünsche von den Lippen ablesen – oder wo auch immer. 😏💋",
    "Alles Gute zum Geburtstag, {Name}! Wieder ein Jahr älter, aber im Kopf immer noch dauerhaft auf Klassenfahrt. 🚌😈",
    "Glückwunsch, {Name}! Die Feuerwehr weiß wegen deiner Kerzen Bescheid – für alles danach bist du selbst verantwortlich. 🚒😉",
    "Happy Birthday, {Name}! Ich wünsche dir ein Jahr voller kleiner Sünden, die du garantiert nicht bereust. 😈🥂",
    "Alles Gute, {Name}! Falls heute jemand sagt ‚Sei vernünftig‘, schick ihn einfach wieder nach Hause. 😉🚪",
    "Herzlichen Glückwunsch, {Name}! Dein Geburtsdatum sagt ‚erwachsen‘, dein Grinsen sagt ‚keine Chance‘. 😏🎂",
    "Happy Birthday, {Name}! Auf dass heute die Hüllen leichter fallen als das Aufstehen morgen früh. 😉🍾",
    "Alles Gute zum Geburtstag, {Name}! Bleib gesund, munter und für jedes unmoralische Angebot offen. 😈✨",
    "Glückwunsch, {Name}! Du hast dich verdammt gut gehalten – irgendwas Verbotenes machst du definitiv richtig. 😏🍀",
    "Happy Birthday, {Name}! Heute darfst du ruhig übertreiben: beim Essen, beim Trinken und erst recht beim Nachtisch. 🍓😉",
    "Alles Gute, {Name}! Möge dein Puls heute nur aus den allerbesten Gründen in die Höhe schießen. 💓😏",
    "Herzlichen Glückwunsch, {Name}! Ein Hoch auf dich – und auf alles, was heute Abend sonst noch hochgeht. 🥂😉",
    "Happy Birthday, {Name}! Alt genug, um es besser zu wissen, und entspannt genug, es trotzdem zu tun. 😈🎉",
    "Alles Gute zum Geburtstag, {Name}! Vergiss Anti-Aging – gute Gesellschaft im Bett sorgt für den besseren Glow. ✨😏",
    "Glückwunsch, {Name}! Ich wünsche dir heute viele zärtliche Hände und null nervige Anrufe. 📵😉",
    "Happy Birthday, {Name}! Wenn das Leben dir ein weiteres Jahr gibt, bestell Salz und Tequila dazu. 🍋😏",
    "Alles Gute, {Name}! Möge deine Kondition heute Abend genauso beeindruckend sein wie dein Durst. 🍻😉",
    "Herzlichen Glückwunsch, {Name}! Noch ein Jahr mehr auf dem Tacho, aber das Fahrwerk sieht immer noch top aus. 😏🛞",
    "Happy Birthday, {Name}! Genieße deinen Ehrentag – brav sein kannst du wieder im nächsten Leben. 😈🎂",
    "Alles Gute zum Geburtstag, {Name}! Hoffentlich bekommst du heute genau das, was man nicht in Geschenkpapier wickeln kann. 😉🔥",
    "Glückwunsch, {Name}! Im Ausweis steht eine neue Zahl, im Herzen bleibt der alte Spieltrieb. 😏🎲",
    "Happy Birthday, {Name}! Lass dich heute feiern, verführen und erst morgen Nachmittag wieder ansprechen. 🛌😉",
    "Alles Gute, {Name}! Du wirst nicht grau, das sind nur Glitzerstreifen vom nächtlichen Übertreiben. ✨😏",
    "Herzlichen Glückwunsch, {Name}! Möge deine Torte süß, dein Sekt kalt und deine Begleitung heute heiß sein. 🥂🔥",
    "Happy Birthday, {Name}! Schon wieder Geburtstag? Gefühlt haben wir doch erst letzte Woche deinen Kater auskuriert. 😉🍺",
    "Alles Gute zum Geburtstag, {Name}! Bleib genau so trocken im Spruch und beweglich in der Hüfte. 😏💃",
    "Glückwunsch, {Name}! Ich wünsche dir heute null Stress, zwei Promille Lebensfreude und jemanden zum Warmhalten. 😉🥂",
    "Happy Birthday, {Name}! Keine Sorge, ab jetzt nennt man deine Macken einfach ‚besondere Ausstattung‘. 😏🎁",
    "Alles Gute, {Name}! Mach dir heute einen unvergesslichen Abend – oder einen, an den du dich kaum noch erinnerst. 😈🍾",
    "Herzlichen Glückwunsch, {Name}! Möge dir im neuen Lebensjahr nichts wehtun – außer vielleicht die Lachmuskeln und die Knie. 😉🔥",
    "Happy Birthday, {Name}! Schön, dass du noch immer weißt, wie man Feste feiert und Betten zum Quietschen bringt. 🛏️😏",
    "Alles Gute zum Geburtstag, {Name}! Ein Jahr weiser? Vielleicht. Ein Jahr braver? Sicher nicht. 😈🎂",
    "Glückwunsch, {Name}! Heute gilt: Kalorien zählen nicht, Uhrzeiten zählen nicht und Ausreden erst recht nicht. 😉🥂",
    "Happy Birthday, {Name}! Du bist im besten Alter – man braucht keinen Ausweis mehr, hat aber noch Puls für Unsinn. 😏💓",
    "Alles Gute, {Name}! Lass dich heute mal ordentlich auf Händen tragen – oder direkt ins Schlafzimmer. 😉✨",
    "Herzlichen Glückwunsch, {Name}! Ich wünsche dir ein pralles Konto, einen flachen Bauch und unverschämt gute Nächte. 😏🍀",
    "Happy Birthday, {Name}! Wer so gut altert wie du, hat entweder gute Gene oder ein sehr aktives Liebesleben. 😉🔥",
    "Alles Gute zum Geburtstag, {Name}! Stoßen wir heute auf dich an – in jeder erdenklichen Bedeutung des Wortes. 🥂😏",
    "Glückwunsch, {Name}! Wieder 365 Tage erfolgreich hinter dich gebracht, ohne seriös zu werden. Respekt! 😈🎉",
    "Happy Birthday, {Name}! Möge dein Kaffee morgens stark und dein Besuch abends ausdauernd sein. ☕😉",
    "Alles Gute, {Name}! Feier heute schön wild – für den Mittagsschlaf morgen hast du jetzt offiziell das richtige Alter. 😴😏",
    "Herzlichen Glückwunsch, {Name}! Du bist wie scharfer Senf: nicht für jeden mild genug, aber verdammt gut. 🌶️😉",
    "Happy Birthday, {Name}! Mach heute genau das, worüber andere morgen nur tuscheln können. 😈🥂",
    "Alles Gute zum Geburtstag, {Name}! Bleib knackig, bleib versaut genug für gute Geschichten und lass es krachen! 🎉😏"
)

val DEFAULT_BELATED_BIRTHDAY_GREETINGS = listOf(
    "Alles Gute nachträglich, {Name}! Ich bin nicht zu spät – ich verlängere nur deinen Höhepunkt. 😉🥂",
    "Herzlichen Glückwunsch nachträglich, {Name}! Die Besten kommen eben immer ein bisschen später. 😏🎂",
    "Happy Birthday nachträglich, {Name}! Ich wollte warten, bis dein Kater weg ist und du wieder aufnahmefähig bist. 🤕😉",
    "Nachträglich alles Gute, {Name}! In unserem Alter dauert eben alles einen Moment länger – auch das Gratulieren. 😏🥂",
    "Alles Gute nachträglich zum Geburtstag, {Name}! Hoffe, es hat ordentlich geknallt – und die Torte war auch gut. 😉🎉"
)

fun parseBirthdayGreetingsJson(raw: String?): List<String> {
    if (raw.isNullOrBlank()) return DEFAULT_BIRTHDAY_GREETINGS
    return runCatching {
        val arr = JSONArray(raw)
        val list = (0 until arr.length()).mapNotNull { idx ->
            arr.optString(idx).trim().takeIf { it.isNotBlank() }
        }
        list.ifEmpty { DEFAULT_BIRTHDAY_GREETINGS }
    }.getOrElse { DEFAULT_BIRTHDAY_GREETINGS }
}

fun serializeBirthdayGreetingsJson(list: List<String>): String {
    val arr = JSONArray()
    list.forEach { arr.put(it) }
    return arr.toString()
}

data class DuplicateSuggestionGroup(
    val key: String,
    val reasonBadge: String,
    val priority: Int,
    val members: List<PersonEntity>
)

data class MergedContactPreview(
    val primaryPerson: PersonEntity,
    val finalName: String,
    val birthdayIso: String?,
    val primaryPhone: String,
    val primaryEmail: String,
    val hasNoOwnPhone: Boolean,
    val timerEnabled: Boolean,
    val timerInterval: Int,
    val timerUnit: String,
    val lastContactedIso: String?,
    val photoBase64: String,
    val notes: String,
    val deduplicatedExtraInfos: List<Pair<String, String>>,
    val removedDuplicatesCount: Int
)

fun sanitizeSingleLineExtraText(raw: String): String =
    raw.replace(Regex("\\s*\\r?\\n\\s*"), ", ").replace("\t", " ").trim()

fun parseExtraInfosPref(raw: String?): List<Pair<String, String>> {
    if (raw.isNullOrBlank()) return emptyList()
    return raw.lines()
        .filter { it.isNotBlank() }
        .mapNotNull { line ->
            val parts = line.split("\t", limit = 2)
            val label = sanitizeSingleLineExtraText(parts.getOrNull(0).orEmpty()).ifBlank { "Info" }
            val value = sanitizeSingleLineExtraText(parts.getOrNull(1).orEmpty())
            if (value.isBlank()) null else (label to value)
        }
}

fun serializeExtraInfosPref(extraInfos: List<Pair<String, String>>): String {
    return extraInfos
        .map { (l, v) -> sanitizeSingleLineExtraText(l) to sanitizeSingleLineExtraText(v) }
        .filter { it.second.isNotBlank() }
        .joinToString("\n") { (label, value) ->
            "${label.ifBlank { "Info" }}\t$value"
        }
}

fun canonicalPersonNameForMerge(fullName: String): String {
    var clean = stripNameRoleSuffix(fullName).trim()
    clean = clean.replace(
        Regex("\\s*\\((mobil|handy|privat|arbeit|festnetz|büro|buero|home|work|tel|telefon|alt|neu)\\)\\s*$", RegexOption.IGNORE_CASE),
        ""
    ).trim()
    val parts = clean.split(Regex("\\s+")).filter { it.isNotBlank() }.toMutableList()
    while (parts.size > 2 && TRAILING_CONTACT_TAGS.contains(parts.last().lowercase())) {
        parts.removeAt(parts.lastIndex)
    }
    val reassembled = if (clean.contains(",")) clean else parts.joinToString(" ")
    return ContactDeduplicator.canonicalTextKey(formatLastNameFirst(reassembled))
}

fun makeDismissedMergePairKey(idA: Long, idB: Long): String {
    val lo = minOf(idA, idB)
    val hi = maxOf(idA, idB)
    return "$lo:$hi"
}

fun buildDismissedMergePairKeysForGroup(ids: Collection<Long>): Set<String> {
    val distinct = ids.distinct().sorted()
    if (distinct.size < 2) return emptySet()
    val out = mutableSetOf<String>()
    for (i in distinct.indices) {
        for (j in i + 1 until distinct.size) {
            out.add(makeDismissedMergePairKey(distinct[i], distinct[j]))
        }
    }
    return out
}

fun splitCandidateBucketExcludingDismissed(
    rawGroup: List<PersonEntity>,
    dismissedPairs: Set<String>
): List<List<PersonEntity>> {
    val distinct = rawGroup.distinctBy { it.id }
    if (distinct.size < 2) return emptyList()
    if (dismissedPairs.isEmpty()) {
        return listOf(distinct.sortedWith(LastNamePersonComparator))
    }
    val remaining = distinct.filter { m ->
        distinct.any { o -> o.id != m.id && !dismissedPairs.contains(makeDismissedMergePairKey(m.id, o.id)) }
    }
    if (remaining.size < 2) return emptyList()

    val nameFreq = remaining.groupingBy { canonicalPersonNameForMerge(it.name) }.eachCount()
    val ordered = remaining.sortedWith(
        compareByDescending<PersonEntity> { nameFreq[canonicalPersonNameForMerge(it.name)] ?: 0 }
            .thenComparator { a, b -> LastNamePersonComparator.compare(a, b) }
    )
    val clusters = mutableListOf<MutableList<PersonEntity>>()
    for (person in ordered) {
        val pNameKey = canonicalPersonNameForMerge(person.name)
        val compatible = clusters.filter { cluster ->
            cluster.all { existing -> !dismissedPairs.contains(makeDismissedMergePairKey(existing.id, person.id)) }
        }
        val bestCluster = compatible.firstOrNull { cluster ->
            canonicalPersonNameForMerge(cluster.first().name) == pNameKey
        } ?: compatible.firstOrNull()
        if (bestCluster != null) {
            bestCluster.add(person)
        } else {
            clusters.add(mutableListOf(person))
        }
    }
    return clusters
        .filter { it.size >= 2 }
        .map { it.sortedWith(LastNamePersonComparator) }
}

fun findDuplicateSuggestionGroups(
    persons: List<PersonEntity>,
    dismissedPairs: Set<String> = emptySet()
): List<DuplicateSuggestionGroup> {
    if (persons.size < 2) return emptyList()
    val result = mutableListOf<DuplicateSuggestionGroup>()
    val seenMemberSets = mutableSetOf<Set<Long>>()

    fun addFilteredGroups(baseKey: String, reasonBadge: String, priority: Int, rawGroup: List<PersonEntity>) {
        splitCandidateBucketExcludingDismissed(rawGroup, dismissedPairs).forEachIndexed { idx, subGroup ->
            val idSet = subGroup.map { it.id }.toSet()
            if (seenMemberSets.add(idSet)) {
                val sig = subGroup.map { it.id }.sorted().joinToString(",")
                result.add(
                    DuplicateSuggestionGroup(
                        key = "$baseKey:$idx:$sig",
                        reasonBadge = reasonBadge,
                        priority = priority,
                        members = subGroup
                    )
                )
            }
        }
    }

    // 1. Gleicher kanonischer Name (z. B. "Hans Müller", "Müller, Hans", "Hans Müller (Mobil)")
    persons
        .groupBy { canonicalPersonNameForMerge(it.name) }
        .forEach { (nameKey, group) ->
            if (nameKey.isNotBlank() && group.size >= 2) {
                addFilteredGroups("name:$nameKey", "👤 Gleicher Name", 1, group)
            }
        }

    // 2. Gleiche E-Mail-Adresse
    persons
        .mapNotNull { p ->
            val ek = ContactDeduplicator.canonicalEmailKey(p.email)
            if (ek.isBlank()) null else (ek to p)
        }
        .groupBy({ it.first }, { it.second })
        .forEach { (emailKey, group) ->
            if (group.size >= 2) {
                addFilteredGroups("mail:$emailKey", "✉️ Gleiche E-Mail", 2, group)
            }
        }

    // 3. Gleiche Telefonnummer (trotz Leerzeichen / +49 / Bindestrich)
    persons
        .mapNotNull { p ->
            val pk = ContactDeduplicator.canonicalPhoneKey(p.phone)
            if (pk.isBlank()) null else (pk to p)
        }
        .groupBy({ it.first }, { it.second })
        .forEach { (phoneKey, group) ->
            if (group.size >= 2) {
                addFilteredGroups("phone:$phoneKey", "📞 Gleiche Nummer", 3, group)
            }
        }

    return result.sortedWith(
        compareBy<DuplicateSuggestionGroup> { it.priority }
            .thenBy { normalizeGermanSortKey(extractLastName(it.members.first().name)) }
            .thenBy { normalizeGermanSortKey(extractFirstName(it.members.first().name)) }
    )
}

fun buildMergedContactPreview(
    selectedPersons: List<PersonEntity>,
    primaryId: Long,
    customName: String,
    localExtraInfosByPersonId: Map<Long, List<Pair<String, String>>>,
    deviceDetailsByContactId: Map<String, DeviceContactFullDetails>
): MergedContactPreview? {
    if (selectedPersons.isEmpty()) return null
    val primary = selectedPersons.find { it.id == primaryId } ?: selectedPersons.first()
    val ordered = listOf(primary) + selectedPersons.filter { it.id != primary.id }

    var removedDuplicatesCount = 0

    val seenPhoneKeys = mutableSetOf<String>()
    val mergedPhones = mutableListOf<Pair<String, String>>()

    val seenEmailKeys = mutableSetOf<String>()
    val mergedEmails = mutableListOf<Pair<String, String>>()

    val seenAddressAndInfoKeys = mutableSetOf<String>()
    val mergedOtherExtras = mutableListOf<Pair<String, String>>()

    val perPersonCleanNotes = mutableListOf<String>()

    ordered.forEach { p ->
        val dev = p.importedFromDeviceContactId?.let { deviceDetailsByContactId[it] } ?: DeviceContactFullDetails()
        val localExtras = localExtraInfosByPersonId[p.id].orEmpty()

        // Innerhalb desselben Kontakts zuerst Room + Device + ExtraInfos bündeln, damit ein identisches Feld aus Room & Device nicht doppelt gezählt wird
        val ownPhoneKeys = mutableSetOf<String>()
        val ownPhones = mutableListOf<Pair<String, String>>()
        fun collectOwnPhone(lbl: String, rawVal: String, countInternalDup: Boolean) {
            val clean = ContactDeduplicator.cleanWhitespace(rawVal)
            if (clean.isBlank()) return
            val pk = ContactDeduplicator.canonicalPhoneKey(clean)
            if (pk.isBlank()) return
            if (ownPhoneKeys.add(pk)) {
                ownPhones.add(lbl to clean)
            } else if (countInternalDup) {
                removedDuplicatesCount++
            }
        }
        collectOwnPhone("Telefon", p.phone, false)
        dev.phones.forEach { (lbl, num) -> collectOwnPhone(lbl, num, false) }
        localExtras.filter { ContactDeduplicator.isPhoneLike(it.second) }
            .forEach { (lbl, num) -> collectOwnPhone(lbl, num, true) }

        ownPhones.forEach { (lbl, num) ->
            val pk = ContactDeduplicator.canonicalPhoneKey(num)
            if (seenPhoneKeys.add(pk)) {
                mergedPhones.add(lbl to num)
            } else {
                removedDuplicatesCount++
            }
        }

        // E-Mails
        val ownEmailKeys = mutableSetOf<String>()
        val ownEmails = mutableListOf<Pair<String, String>>()
        fun collectOwnEmail(lbl: String, rawVal: String, countInternalDup: Boolean) {
            val clean = rawVal.trim()
            val ek = ContactDeduplicator.canonicalEmailKey(clean)
            if (ek.isBlank()) return
            if (ownEmailKeys.add(ek)) {
                ownEmails.add(lbl to clean)
            } else if (countInternalDup) {
                removedDuplicatesCount++
            }
        }
        collectOwnEmail("E-Mail", p.email, false)
        dev.emails.forEach { (lbl, mail) -> collectOwnEmail(lbl, mail, false) }
        localExtras.filter { ContactDeduplicator.isEmailLike(it.second) }
            .forEach { (lbl, mail) -> collectOwnEmail(lbl, mail, true) }

        ownEmails.forEach { (lbl, mail) ->
            val ek = ContactDeduplicator.canonicalEmailKey(mail)
            if (seenEmailKeys.add(ek)) {
                mergedEmails.add(lbl to mail)
            } else {
                removedDuplicatesCount++
            }
        }

        // Adressen & sonstige Zusatzinfos
        val ownTextKeys = mutableSetOf<String>()
        val ownInfos = mutableListOf<Pair<String, String>>()
        dev.addresses.forEach { (lbl, addr) ->
            val clean = ContactDeduplicator.cleanWhitespace(addr)
            val tk = ContactDeduplicator.canonicalTextKey(clean)
            if (tk.isNotBlank() && ownTextKeys.add(tk)) {
                ownInfos.add(lbl.ifBlank { "Adresse" } to clean)
            }
        }
        localExtras.filter { !ContactDeduplicator.isPhoneLike(it.second) && !ContactDeduplicator.isEmailLike(it.second) }
            .forEach { (lbl, value) ->
                val clean = ContactDeduplicator.cleanWhitespace(value)
                val tk = ContactDeduplicator.canonicalTextKey(clean)
                if (tk.isNotBlank()) {
                    if (ownTextKeys.add(tk)) {
                        ownInfos.add(lbl.ifBlank { "Info" } to clean)
                    } else {
                        removedDuplicatesCount++
                    }
                }
            }

        ownInfos.forEach { (lbl, value) ->
            val tk = ContactDeduplicator.canonicalTextKey(value)
            if (seenAddressAndInfoKeys.add(tk)) {
                mergedOtherExtras.add(lbl to value)
            } else {
                removedDuplicatesCount++
            }
        }

        // Notizen dieses Kontakts
        val ownNoteMerged = ContactDeduplicator.deduplicateNotes(listOf(p.notes) + dev.notes)
        if (ownNoteMerged.isNotBlank()) {
            perPersonCleanNotes.add(ownNoteMerged)
        }
    }

    // Geburtstage intelligent zusammenführen
    val rawBirthdays = ordered.mapNotNull { it.birthdayIso?.trim()?.takeIf(String::isNotBlank) }
    var mergedBirthdayIso: String? = rawBirthdays.firstOrNull()
    if (mergedBirthdayIso != null && mergedBirthdayIso.startsWith("--")) {
        val monthDay = mergedBirthdayIso.removePrefix("--")
        val withYear = rawBirthdays.firstOrNull { !it.startsWith("--") && it.endsWith("-$monthDay") }
        if (withYear != null) {
            mergedBirthdayIso = withYear
        }
    }
    rawBirthdays.drop(1).forEach { otherBday ->
        val mainMd = mergedBirthdayIso?.removePrefix("--")?.takeLast(5).orEmpty()
        val otherMd = otherBday.removePrefix("--").takeLast(5)
        if (otherBday == mergedBirthdayIso || (mainMd.isNotBlank() && mainMd == otherMd)) {
            removedDuplicatesCount++
        } else {
            val formattedOther = formatIsoToDdMmYyyy(otherBday)
            val tk = ContactDeduplicator.canonicalTextKey(formattedOther)
            if (tk.isNotBlank() && seenAddressAndInfoKeys.add(tk)) {
                mergedOtherExtras.add("Weiteres Datum" to formattedOther)
            }
        }
    }

    // Notizen über alle ausgewählten Kontakte hinweg deduplizieren
    val seenNoteKeys = mutableSetOf<String>()
    seenNoteKeys.addAll(seenAddressAndInfoKeys)
    val finalNoteLines = mutableListOf<String>()
    perPersonCleanNotes.forEach { block ->
        block.lines().forEach { rawLine ->
            val line = ContactDeduplicator.cleanWhitespace(rawLine)
            if (line.isBlank()) return@forEach
            if (ContactDeduplicator.isEmailLike(line) && seenEmailKeys.contains(ContactDeduplicator.canonicalEmailKey(line))) {
                removedDuplicatesCount++
                return@forEach
            }
            if (ContactDeduplicator.isPhoneLike(line) && seenPhoneKeys.contains(ContactDeduplicator.canonicalPhoneKey(line))) {
                removedDuplicatesCount++
                return@forEach
            }
            val tk = ContactDeduplicator.canonicalTextKey(line)
            if (tk.isNotBlank()) {
                if (seenNoteKeys.add(tk)) {
                    finalNoteLines.add(line)
                } else {
                    removedDuplicatesCount++
                }
            }
        }
    }
    val finalNotes = finalNoteLines.joinToString("\n")

    val primaryPhone = mergedPhones.firstOrNull()?.second.orEmpty()
    val primaryEmail = mergedEmails.firstOrNull()?.second.orEmpty()

    val finalExtraInfos = mutableListOf<Pair<String, String>>()
    mergedPhones.drop(1).forEachIndexed { idx, (lbl, num) ->
        val niceLabel = if (lbl.isBlank() || lbl.equals("Telefon", ignoreCase = true) || lbl.equals("2. Telefon", ignoreCase = true)) {
            "${idx + 2}. Telefon"
        } else {
            lbl
        }
        finalExtraInfos.add(niceLabel to num)
    }
    mergedEmails.drop(1).forEachIndexed { idx, (lbl, mail) ->
        val niceLabel = if (lbl.isBlank() || lbl.equals("E-Mail", ignoreCase = true)) {
            "${idx + 2}. E-Mail"
        } else {
            lbl
        }
        finalExtraInfos.add(niceLabel to mail)
    }
    finalExtraInfos.addAll(mergedOtherExtras)

    // Echtes Kontaktfoto bevorzugen, falls vorhanden
    val primaryRealPhoto = primary.importedFromDeviceContactId?.let { deviceDetailsByContactId[it]?.realPhotoBase64 }.orEmpty()
    val anyRealPhoto = ordered.firstNotNullOfOrNull { p ->
        p.importedFromDeviceContactId?.let { deviceDetailsByContactId[it]?.realPhotoBase64 }?.takeIf { it.isNotBlank() }
    }.orEmpty()
    val finalPhoto = when {
        primaryRealPhoto.isNotBlank() -> primaryRealPhoto
        anyRealPhoto.isNotBlank() -> anyRealPhoto
        primary.photoBase64.isNotBlank() -> primary.photoBase64
        else -> ordered.firstNotNullOfOrNull { it.photoBase64.takeIf(String::isNotBlank) }.orEmpty()
    }

    val timerSource = if (primary.timerEnabled) primary else (ordered.firstOrNull { it.timerEnabled } ?: primary)
    val mergedTimerEnabled = ordered.any { it.timerEnabled }
    val latestContactIso = ordered.mapNotNull { it.lastContactedIso?.takeIf(String::isNotBlank) }.maxOrNull()

    return MergedContactPreview(
        primaryPerson = primary,
        finalName = customName.trim().ifBlank { primary.name },
        birthdayIso = mergedBirthdayIso,
        primaryPhone = primaryPhone,
        primaryEmail = primaryEmail,
        hasNoOwnPhone = primaryPhone.isBlank() && ordered.all { it.hasNoOwnPhone },
        timerEnabled = mergedTimerEnabled,
        timerInterval = timerSource.timerInterval,
        timerUnit = timerSource.timerUnit,
        lastContactedIso = latestContactIso,
        photoBase64 = finalPhoto,
        notes = finalNotes,
        deduplicatedExtraInfos = finalExtraInfos,
        removedDuplicatesCount = removedDuplicatesCount
    )
}

class MainActivity : ComponentActivity() {
    private val pendingPopupRequest = mutableStateOf<Triple<Long, String, Long>?>(null)
    private val pendingOpenHomeSignal = mutableStateOf(0L)
    private val pendingMeterTabRequest = mutableStateOf<Pair<MeterCaptureRequest?, Long>?>(null)

    private fun consumePopupIntent(incoming: Intent?) {
        val openTabExtra = incoming?.getStringExtra("OPEN_TAB")
        if (openTabExtra.equals("Zähler", ignoreCase = true)) {
            val captureType = incoming?.getStringExtra("OPEN_METER_CAPTURE")
            val remId = incoming?.getLongExtra("OPEN_METER_REMINDER_ID", -1L)?.takeIf { it > 0L }
            val req = if (!captureType.isNullOrBlank()) {
                MeterCaptureRequest(meterType = captureType, reminderId = remId)
            } else null
            incoming?.removeExtra("OPEN_TAB")
            incoming?.removeExtra("OPEN_METER_CAPTURE")
            incoming?.removeExtra("OPEN_METER_REMINDER_ID")
            pendingMeterTabRequest.value = req to System.currentTimeMillis()
            return
        }
        val isWidgetHome = incoming?.getBooleanExtra("OPEN_HOME_MAIN", false) == true ||
            incoming?.data?.host.equals("widget", ignoreCase = true)
        if (isWidgetHome) {
            incoming?.removeExtra("OPEN_HOME_MAIN")
            incoming?.removeExtra("POPUP_PERSON_ID")
            incoming?.removeExtra("POPUP_REASON")
            pendingPopupRequest.value = null
            pendingOpenHomeSignal.value = System.currentTimeMillis()
            return
        }
        val pid = incoming?.getLongExtra("POPUP_PERSON_ID", -1L) ?: -1L
        if (pid > 0L) {
            val reason = incoming?.getStringExtra("POPUP_REASON") ?: "Erinnerung"
            incoming?.removeExtra("POPUP_PERSON_ID")
            incoming?.removeExtra("POPUP_REASON")
            pendingPopupRequest.value = Triple(pid, reason, System.currentTimeMillis())
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val initialTheme = getSharedPreferences("remember_me_prefs", MODE_PRIVATE)
            .getString("theme_mode", "warm") ?: "warm"
        appThemeMode = AppThemeRegistry.byId(initialTheme).id
        DailyReminderWorker.schedule(this)
        MeterReminderNotifier.scheduleNextMeterAlarmAsync(this)
        if (BirthdayNotificationHelper.isBirthdayPopupEnabled(this)) {
            BirthdayNotificationHelper.ensureNotificationChannel(this)
            BirthdayNotificationHelper.scheduleDailyBirthdayAlarm(this)
        }
        consumePopupIntent(intent)

        setContent {
            val bgArgb = BgSlate.toArgb()
            val lightBars = isLightMode
            SideEffect {
                @Suppress("DEPRECATION")
                window.statusBarColor = bgArgb
                @Suppress("DEPRECATION")
                window.navigationBarColor = bgArgb
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = lightBars
                    isAppearanceLightNavigationBars = lightBars
                }
            }
            val scheme = if (isLightMode) {
                lightColorScheme(
                    background = BgSlate,
                    surface = CardSlate,
                    primary = AccentSteel,
                    onBackground = TextPrimary,
                    onSurface = TextPrimary
                )
            } else {
                darkColorScheme(
                    background = BgSlate,
                    surface = CardSlate,
                    primary = AccentSteel,
                    onBackground = TextPrimary,
                    onSurface = TextPrimary
                )
            }
            MaterialTheme(colorScheme = scheme) {
                KontaktChronikApp(
                    popupRequest = pendingPopupRequest.value,
                    onConsumePopupRequest = { pendingPopupRequest.value = null },
                    openHomeSignal = pendingOpenHomeSignal.value,
                    onConsumeOpenHomeSignal = { pendingOpenHomeSignal.value = 0L },
                    meterTabRequest = pendingMeterTabRequest.value,
                    onConsumeMeterTabRequest = { pendingMeterTabRequest.value = null }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        RememberMeWidgetUpdater.updateAllAsync(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumePopupIntent(intent)
    }
}

@Composable
fun KontaktChronikApp(
    popupRequest: Triple<Long, String, Long>?,
    onConsumePopupRequest: () -> Unit,
    openHomeSignal: Long = 0L,
    onConsumeOpenHomeSignal: () -> Unit = {},
    meterTabRequest: Pair<MeterCaptureRequest?, Long>? = null,
    onConsumeMeterTabRequest: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val db = remember { AppDatabase.getInstance(context).dao() }
    val syncRepo = remember { ContactsSyncRepository(db) }
    val appPrefs = remember { context.getSharedPreferences("remember_me_prefs", android.content.Context.MODE_PRIVATE) }

    val persons by db.observeAllPersons().collectAsState(initial = emptyList())
    val relations by db.observeAllRelations().collectAsState(initial = emptyList())
    val specialEvents by db.observeAllSpecialEvents().collectAsState(initial = emptyList())
    val meterReadings by db.observeAllMeterReadings().collectAsState(initial = emptyList())
    val meterReminders by db.observeAllMeterReminders().collectAsState(initial = emptyList())

    var activeTab by remember { mutableStateOf("Übersicht") }
    var treeEnabled by remember { mutableStateOf(appPrefs.getBoolean("tree_enabled", true)) }
    var wichtelEnabled by remember { mutableStateOf(appPrefs.getBoolean("wichtel_enabled", true)) }
    var metersEnabled by remember { mutableStateOf(appPrefs.getBoolean("meters_enabled", true)) }
    var meterConfigs by remember { mutableStateOf(parseMeterConfigsJson(appPrefs.getString("meter_configs_json", null))) }
    var pendingMeterCapture by remember { mutableStateOf<MeterCaptureRequest?>(null) }

    fun saveMeterConfigs(updated: Map<String, MeterConfig>) {
        meterConfigs = updated
        appPrefs.edit().putString("meter_configs_json", serializeMeterConfigsJson(updated)).apply()
    }

    LaunchedEffect(meterTabRequest) {
        if (meterTabRequest != null) {
            activeTab = "Zähler"
            pendingMeterCapture = meterTabRequest.first
            onConsumeMeterTabRequest()
        }
    }
    var birthdayPopupEnabled by remember { mutableStateOf(BirthdayNotificationHelper.isBirthdayPopupEnabled(context)) }
    var birthdayPopupHour by remember { mutableStateOf(BirthdayNotificationHelper.getNotificationTime(context).first) }
    var birthdayPopupMinute by remember { mutableStateOf(BirthdayNotificationHelper.getNotificationTime(context).second) }
    var hasNotificationPerm by remember { mutableStateOf(BirthdayNotificationHelper.hasNotificationPermission(context)) }
    var wichtelGroups by remember { mutableStateOf(parseWichtelGroupsJson(appPrefs.getString("wichtel_groups_json", null))) }
    var wichtelHistory by remember { mutableStateOf(parseWichtelHistoryJson(appPrefs.getString("wichtel_history_json", null))) }
    var birthdayGreetings by remember {
        val initialGreetings = if (appPrefs.getInt("birthday_greetings_schema_ver", 1) < 2) {
            appPrefs.edit()
                .putString("birthday_greetings_json", serializeBirthdayGreetingsJson(DEFAULT_BIRTHDAY_GREETINGS))
                .putInt("birthday_greetings_schema_ver", 2)
                .apply()
            DEFAULT_BIRTHDAY_GREETINGS
        } else {
            parseBirthdayGreetingsJson(appPrefs.getString("birthday_greetings_json", null))
        }
        mutableStateOf(initialGreetings)
    }
    var showOptionsDialog by remember { mutableStateOf(false) }
    var showGreetingsEditorDialog by remember { mutableStateOf(false) }

    fun saveBirthdayGreetings(updated: List<String>) {
        val finalList = updated.ifEmpty { DEFAULT_BIRTHDAY_GREETINGS }
        birthdayGreetings = finalList
        appPrefs.edit()
            .putString("birthday_greetings_json", serializeBirthdayGreetingsJson(finalList))
            .putInt("birthday_greetings_schema_ver", 2)
            .apply()
    }

    fun pickRandomBirthdayGreeting(firstName: String, isPastMode: Boolean = false): String {
        val cleanFirst = firstName.trim().ifBlank { "dir" }
        if (isPastMode) {
            val pastTemplate = DEFAULT_BELATED_BIRTHDAY_GREETINGS.random()
            return pastTemplate.replace(Regex("\\{Name\\}", RegexOption.IGNORE_CASE), cleanFirst)
        }
        val pool = birthdayGreetings.ifEmpty { DEFAULT_BIRTHDAY_GREETINGS }
        val template = pool.random()
        return template.replace(Regex("\\{Name\\}", RegexOption.IGNORE_CASE), cleanFirst)
    }

    fun saveWichtelGroups(updated: List<WichtelGroup>) {
        wichtelGroups = updated
        appPrefs.edit().putString("wichtel_groups_json", serializeWichtelGroupsJson(updated)).apply()
    }

    fun saveWichtelHistory(updated: List<WichtelHistoryEntry>) {
        wichtelHistory = updated
        appPrefs.edit().putString("wichtel_history_json", serializeWichtelHistoryJson(updated)).apply()
    }
    var showPastDates by remember { mutableStateOf(false) }
    var overviewSortMode by remember { mutableStateOf("upcoming") } // "upcoming" (Nächstes Ereignis zuerst) | "lastname"
    var contactSortMode by remember { mutableStateOf("lastname") } // "lastname" | "birthday"
    var allContactsFilter by remember { mutableStateOf("all") } // "all" | "hidden"
    var tabSearchQuery by remember { mutableStateOf("") }
    var tabSelectedLetter by remember { mutableStateOf("Alle") }
    var hiddenPersonIds by remember {
        val rawSet = appPrefs.getStringSet("hidden_person_ids", emptySet()).orEmpty()
        mutableStateOf(rawSet.mapNotNull { it.toLongOrNull() }.toSet())
    }
    val visiblePersons = remember(persons, hiddenPersonIds) {
        persons.filter { !it.isHidden && !hiddenPersonIds.contains(it.id) }
    }
    var selectedTreeRootId by remember { mutableStateOf<Long?>(null) }
    var popupPerson by remember { mutableStateOf<PersonEntity?>(null) }
    var initialPhotoSyncDone by remember { mutableStateOf(false) }
    var popupReason by remember { mutableStateOf("Erinnerung") }
    var quickMessageText by remember { mutableStateOf("") }
    var showCreateDialog by remember { mutableStateOf(false) }
    var showTimerEntryDialog by remember { mutableStateOf(false) }
    var editingTimerPerson by remember { mutableStateOf<PersonEntity?>(null) }
    var detailPerson by remember { mutableStateOf<PersonEntity?>(null) }
    var showMergeContactsDialog by remember { mutableStateOf(false) }
    var mergeInitialPersonIds by remember { mutableStateOf<List<Long>>(emptyList()) }

    LaunchedEffect(openHomeSignal) {
        if (openHomeSignal > 0L) {
            onConsumeOpenHomeSignal()
            activeTab = "Übersicht"
            detailPerson = null
            popupPerson = null
            showCreateDialog = false
            showTimerEntryDialog = false
            editingTimerPerson = null
            showMergeContactsDialog = false
            showOptionsDialog = false
            showGreetingsEditorDialog = false
        }
    }
    var mergedAwayDeviceCids by remember {
        mutableStateOf(appPrefs.getStringSet("merged_away_device_cids", emptySet()).orEmpty())
    }
    var dismissedMergePairs by remember {
        mutableStateOf(appPrefs.getStringSet("dismissed_merge_pairs", emptySet()).orEmpty())
    }
    fun dismissMergeCombination(ids: Collection<Long>) {
        val newPairs = buildDismissedMergePairKeysForGroup(ids)
        if (newPairs.isEmpty()) return
        val updated = dismissedMergePairs + newPairs
        dismissedMergePairs = updated
        appPrefs.edit().putStringSet("dismissed_merge_pairs", updated).apply()
    }
    fun resetDismissedMergeCombinations() {
        dismissedMergePairs = emptySet()
        appPrefs.edit().remove("dismissed_merge_pairs").apply()
    }
    val duplicateSuggestionGroups = remember(visiblePersons, dismissedMergePairs) {
        findDuplicateSuggestionGroups(visiblePersons, dismissedMergePairs)
    }
    var syncStatus by remember { mutableStateOf("") }
    var congratsRevision by remember { mutableStateOf(0) }
    val congratulatedRecords = remember(persons, congratsRevision) {
        BirthdayCongratulationTracker.loadAllRecords(context)
    }
    var pendingConfirmMessage by remember { mutableStateOf<String?>(null) }
    var pendingConfirmAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val clipboardManager = LocalClipboardManager.current

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotificationPerm = granted || BirthdayNotificationHelper.hasNotificationPermission(context)
        if (hasNotificationPerm && birthdayPopupEnabled) {
            BirthdayNotificationHelper.ensureNotificationChannel(context)
            BirthdayNotificationHelper.scheduleDailyBirthdayAlarm(context)
            BirthdayNotificationHelper.checkAndNotifyTodaysBirthdaysAsync(context)
            syncStatus = "Geburtstags-Popups aktiviert"
        } else if (!hasNotificationPerm) {
            syncStatus = "Benachrichtigungs-Berechtigung noch nicht erteilt"
        }
    }

    fun openAppNotificationSettings() {
        val settingsIntent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(settingsIntent) }.onFailure {
            val fallback = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.fromParts("package", context.packageName, null)
            ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            runCatching { context.startActivity(fallback) }
        }
    }

    suspend fun syncContactsRespectingMerged(forcePhotoRefresh: Boolean = false): Int {
        val currentIgnored = appPrefs.getStringSet("merged_away_device_cids", emptySet()).orEmpty()
        val count = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            syncRepo.syncDeviceContactsWithBirthdays(
                contentResolver = context.contentResolver,
                forcePhotoRefresh = forcePhotoRefresh,
                ignoredDeviceContactIds = currentIgnored
            )
        }
        if (birthdayPopupEnabled && BirthdayNotificationHelper.hasNotificationPermission(context)) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                BirthdayNotificationHelper.checkAndNotifyTodaysBirthdays(context)
            }
        }
        return count
    }

    fun setPersonHidden(personId: Long, hidden: Boolean) {
        if (hidden && detailPerson?.id == personId) {
            detailPerson = null
        }
        val next = if (hidden) hiddenPersonIds + personId else hiddenPersonIds - personId
        hiddenPersonIds = next
        appPrefs.edit().putStringSet("hidden_person_ids", next.map { it.toString() }.toSet()).apply()
        val p = persons.find { it.id == personId }
        if (p != null && p.isHidden != hidden) {
            scope.launch { db.updatePerson(p.copy(isHidden = hidden)) }
        }
    }

    fun applyThemeMode(mode: String) {
        val normalized = AppThemeRegistry.byId(mode).id
        appThemeMode = normalized
        appPrefs.edit().putString("theme_mode", normalized).commit()
        RememberMeWidgetUpdater.notifyThemeChangedImmediate(context, normalized)
    }

    LaunchedEffect(persons, specialEvents, hiddenPersonIds, appThemeMode) {
        RememberMeWidgetUpdater.updateAllAsync(context)
    }

    LaunchedEffect(Unit) {
        val savedTheme = appPrefs.getString("theme_mode", null)
        appThemeMode = AppThemeRegistry.byId(savedTheme).id
        hasNotificationPerm = BirthdayNotificationHelper.hasNotificationPermission(context)
        // Nicht mehr gültige Beziehungsarten automatisch aus der Datenbank entfernen
        // (nur Ehe-Partner von, Partner von, Kind von / Elternteil von behalten)
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            db.getAllRelationsOnce().forEach { rel ->
                if (!isAllowedRelationLabel(rel.relationLabel)) {
                    db.deleteRelation(rel)
                } else if (rel.relationLabel.startsWith("Mutter", true) || rel.relationLabel.startsWith("Vater", true)) {
                    db.deleteRelation(rel)
                    db.insertRelation(rel.copy(id = 0, relationLabel = "Elternteil von"))
                }
            }
        }
        if (birthdayPopupEnabled) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPerm) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                BirthdayNotificationHelper.scheduleDailyBirthdayAlarm(context)
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    BirthdayNotificationHelper.checkAndNotifyTodaysBirthdays(context)
                }
            }
        }
        val hasRead = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED
        if (hasRead) {
            initialPhotoSyncDone = true
            syncContactsRespectingMerged(forcePhotoRefresh = false)
        }
    }

    LaunchedEffect(persons, popupRequest) {
        // Entferne automatisch evtl. vorhandene Dummy-/Beispieldaten aus früheren Versionen
        val dummyNames = setOf(
            "helga weber (oma)",
            "anna weber",
            "thomas weber",
            "markus weber",
            "leo weber (baby)",
            "sabine wagner",
            "max berger",
            "praxis dr. klein"
        )
        val dummyPhones = setOf(
            "+491701112233",
            "+491712345678",
            "+491719988776",
            "+491605544332",
            "+491609876543",
            "+4915122334455",
            "+4930123456"
        )
        val dummyPersons = persons.filter { p ->
            p.importedFromDeviceContactId.isNullOrBlank() &&
                (dummyNames.contains(p.name.trim().lowercase()) || dummyPhones.contains(p.phone.trim()))
        }
        if (dummyPersons.isNotEmpty()) {
            val dummyIds = dummyPersons.map { it.id }.toSet()
            relations.filter { dummyIds.contains(it.fromPersonId) || dummyIds.contains(it.toPersonId) }
                .forEach { db.deleteRelation(it) }
            specialEvents.filter { dummyIds.contains(it.personId) }
                .forEach { db.deleteSpecialEvent(it) }
            dummyPersons.forEach { db.deletePerson(it) }
        }
        if (wichtelGroups.any { it.id == 1001L }) {
            saveWichtelGroups(wichtelGroups.filterNot { it.id == 1001L })
        }
        if (wichtelHistory.any { it.id == 3001L }) {
            saveWichtelHistory(wichtelHistory.filterNot { it.id == 3001L })
        }

        if (popupRequest != null && persons.isNotEmpty()) {
            val (targetId, reqReason, _) = popupRequest
            onConsumePopupRequest()
            val found = persons.find { it.id == targetId }
            if (found != null && !found.isHidden && !hiddenPersonIds.contains(found.id)) {
                popupReason = reqReason
                val firstName = stripNameRoleSuffix(found.name).substringBefore(" ")
                if (reqReason.contains("Geburtstag", ignoreCase = true) || quickMessageText.isBlank()) {
                    quickMessageText = pickRandomBirthdayGreeting(firstName, false)
                }
                popupPerson = found
            }
        }
        if (selectedTreeRootId == null && visiblePersons.isNotEmpty()) {
            selectedTreeRootId = visiblePersons.first().id
        }
        val remainingPersons = persons.filterNot { dummyPersons.contains(it) }
        if (!initialPhotoSyncDone && remainingPersons.isNotEmpty() && remainingPersons.any { it.photoBase64.isBlank() }) {
            initialPhotoSyncDone = true
            val hasRead = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_CONTACTS
            ) == PackageManager.PERMISSION_GRANTED
            if (hasRead) {
                syncContactsRespectingMerged()
            } else {
                syncRepo.ensureDefaultPhotosForAllPersons()
            }
        }
    }

    var pendingAfterContactsPermission by remember { mutableStateOf<(() -> Unit)?>(null) }

    val contactPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        val hasRead = perms[Manifest.permission.READ_CONTACTS] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        val hasWrite = perms[Manifest.permission.WRITE_CONTACTS] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CONTACTS) == PackageManager.PERMISSION_GRANTED
        val deferred = pendingAfterContactsPermission
        pendingAfterContactsPermission = null
        if (hasWrite && deferred != null) {
            deferred.invoke()
        } else if (hasRead) {
            scope.launch {
                val count = syncContactsRespectingMerged()
                syncStatus = "$count Kontakte synchronisiert"
            }
        } else {
            syncStatus = "Kontakt-Berechtigung verweigert"
        }
    }

    fun deleteContactEverywhere(target: PersonEntity) {
        scope.launch {
            val existingCid = target.importedFromDeviceContactId?.takeIf { it.isNotBlank() }
            if (existingCid != null) {
                val updatedIgnored = mergedAwayDeviceCids + existingCid
                mergedAwayDeviceCids = updatedIgnored
                appPrefs.edit().putStringSet("merged_away_device_cids", updatedIgnored).apply()
            }

            val hasWrite = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_CONTACTS
            ) == PackageManager.PERMISSION_GRANTED
            if (hasWrite) {
                val removedCids = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    syncRepo.deleteDeviceContactForPerson(context.contentResolver, target)
                }
                if (removedCids.isNotEmpty()) {
                    val updatedIgnored = mergedAwayDeviceCids + removedCids
                    mergedAwayDeviceCids = updatedIgnored
                    appPrefs.edit().putStringSet("merged_away_device_cids", updatedIgnored).apply()
                }
            } else {
                val snapshotTarget = target
                pendingAfterContactsPermission = {
                    scope.launch {
                        val removedCids = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            syncRepo.deleteDeviceContactForPerson(context.contentResolver, snapshotTarget)
                        }
                        if (removedCids.isNotEmpty()) {
                            val updatedIgnored = mergedAwayDeviceCids + removedCids
                            mergedAwayDeviceCids = updatedIgnored
                            appPrefs.edit().putStringSet("merged_away_device_cids", updatedIgnored).apply()
                        }
                        syncStatus = "Kontakt auch am Handy gelöscht"
                    }
                }
                contactPermissionLauncher.launch(
                    arrayOf(
                        Manifest.permission.READ_CONTACTS,
                        Manifest.permission.WRITE_CONTACTS
                    )
                )
            }

            // Lokale Verknüpfungen, Erinnerungen, Nachrichten & Widget-Daten restlos aufräumen
            val allRels = db.getAllRelationsOnce()
            allRels.filter { it.fromPersonId == target.id || it.toPersonId == target.id }
                .forEach { db.deleteRelation(it) }
            val allEvs = db.getAllSpecialEventsOnce()
            allEvs.filter { it.personId == target.id }
                .forEach { db.deleteSpecialEvent(it) }
            db.deleteMessagesForPerson(target.id)

            BirthdayCongratulationTracker.clearCongratulated(context, target.id)
            BirthdayNotificationHelper.cancelBirthdayNotificationForPerson(context, target.id)
            congratsRevision++

            val nextHidden = hiddenPersonIds - target.id
            hiddenPersonIds = nextHidden
            val filteredDismissed = dismissedMergePairs.filterNot { raw ->
                val parts = raw.split(":")
                parts.getOrNull(0)?.toLongOrNull() == target.id ||
                    parts.getOrNull(1)?.toLongOrNull() == target.id
            }.toSet()
            dismissedMergePairs = filteredDismissed
            appPrefs.edit()
                .remove("extra_infos_${target.id}")
                .putStringSet("hidden_person_ids", nextHidden.map { it.toString() }.toSet())
                .putStringSet("dismissed_merge_pairs", filteredDismissed)
                .apply()

            if (wichtelGroups.any { g -> g.participants.any { it.personId == target.id } }) {
                saveWichtelGroups(
                    wichtelGroups.map { g ->
                        g.copy(
                            participants = g.participants.map { part ->
                                if (part.personId == target.id) part.copy(personId = null) else part
                            }
                        )
                    }
                )
            }
            if (wichtelHistory.any { h -> h.pairings.any { it.giverPersonId == target.id || it.receiverPersonId == target.id } }) {
                saveWichtelHistory(
                    wichtelHistory.map { h ->
                        h.copy(
                            pairings = h.pairings.map { pair ->
                                pair.copy(
                                    giverPersonId = if (pair.giverPersonId == target.id) null else pair.giverPersonId,
                                    receiverPersonId = if (pair.receiverPersonId == target.id) null else pair.receiverPersonId
                                )
                            }
                        )
                    }
                )
            }

            db.deletePerson(target)

            if (detailPerson?.id == target.id) detailPerson = null
            if (popupPerson?.id == target.id) popupPerson = null
            if (selectedTreeRootId == target.id) {
                selectedTreeRootId = visiblePersons.firstOrNull { it.id != target.id }?.id
            }
            RememberMeWidgetUpdater.updateAllAsync(context)
            syncStatus = "Kontakt in App & am Handy gelöscht"
        }
    }

    fun requestDeleteContactEverywhere(target: PersonEntity) {
        pendingConfirmMessage = "Kontakt „${formatLastNameFirst(target.name)}“ in App & am Handy unwiderruflich löschen?"
        pendingConfirmAction = {
            deleteContactEverywhere(target)
        }
    }

    suspend fun addBidirectionalRelation(fromId: Long, toId: Long, label: String) {
        if (fromId <= 0 || toId <= 0 || fromId == toId) return
        val cleanLabel = label.trim()
        val fresh = db.getAllRelationsOnce()
        val existsForward = fresh.any {
            it.fromPersonId == fromId && it.toPersonId == toId && it.relationLabel.equals(cleanLabel, ignoreCase = true)
        }
        if (!existsForward) {
            db.insertRelation(
                RelationEntity(
                    fromPersonId = fromId,
                    toPersonId = toId,
                    relationLabel = cleanLabel,
                    isFallbackContact = true
                )
            )
        }
        val revLabel = inverseRelationLabel(cleanLabel)
        val existsReverse = fresh.any {
            it.fromPersonId == toId && it.toPersonId == fromId && it.relationLabel.equals(revLabel, ignoreCase = true)
        }
        if (!existsReverse) {
            db.insertRelation(
                RelationEntity(
                    fromPersonId = toId,
                    toPersonId = fromId,
                    relationLabel = revLabel,
                    isFallbackContact = isDirectParentLabel(cleanLabel) || isPartnerRelation(cleanLabel)
                )
            )
        }
    }

    suspend fun deleteBidirectionalRelationPair(personAId: Long, personBId: Long, specificRel: RelationEntity? = null) {
        val fresh = db.getAllRelationsOnce()
        if (specificRel != null) {
            val inv = inverseRelationLabel(specificRel.relationLabel)
            val toDelete = fresh.filter { r ->
                r.id == specificRel.id ||
                    (r.fromPersonId == specificRel.fromPersonId && r.toPersonId == specificRel.toPersonId && r.relationLabel.equals(specificRel.relationLabel, ignoreCase = true)) ||
                    (r.fromPersonId == specificRel.toPersonId && r.toPersonId == specificRel.fromPersonId &&
                        (r.relationLabel.equals(inv, ignoreCase = true) || fresh.count { it.fromPersonId == specificRel.fromPersonId && it.toPersonId == specificRel.toPersonId } <= 1))
            }
            toDelete.forEach { db.deleteRelation(it) }
        } else {
            fresh.filter { r ->
                (r.fromPersonId == personAId && r.toPersonId == personBId) ||
                    (r.fromPersonId == personBId && r.toPersonId == personAId)
            }.forEach { db.deleteRelation(it) }
        }
    }

    suspend fun replaceBidirectionalRelation(
        oldPersonAId: Long,
        oldPersonBId: Long,
        newFromId: Long,
        newToId: Long,
        newLabel: String
    ) {
        if (oldPersonAId > 0 && oldPersonBId > 0) {
            deleteBidirectionalRelationPair(oldPersonAId, oldPersonBId, null)
        }
        if (newFromId > 0 && newToId > 0 && newFromId != newToId) {
            deleteBidirectionalRelationPair(newFromId, newToId, null)
            addBidirectionalRelation(newFromId, newToId, newLabel)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgSlate)
            .padding(12.dp)
    ) {
        // Kompakte Kopfzeile mit Schnell-Design-Umschalter & Optionen oben rechts
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "Remember Me v1.0.87",
                color = TextPrimary,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                CompactButton(getThemeIcon(appThemeMode)) {
                    applyThemeMode(nextThemeMode(appThemeMode))
                }
                CompactButton("Sync") {
                    val hasRead = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.READ_CONTACTS
                    ) == PackageManager.PERMISSION_GRANTED
                    val hasWrite = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.WRITE_CONTACTS
                    ) == PackageManager.PERMISSION_GRANTED
                    if (hasRead && hasWrite) {
                        scope.launch {
                            val count = syncContactsRespectingMerged(forcePhotoRefresh = true)
                            syncStatus = "$count neue Kontakte synchronisiert"
                        }
                    } else {
                        contactPermissionLauncher.launch(
                            arrayOf(
                                Manifest.permission.READ_CONTACTS,
                                Manifest.permission.WRITE_CONTACTS
                            )
                        )
                    }
                }
                CompactButton("Neu") { showCreateDialog = true }
                CompactButton("⚙") { showOptionsDialog = true }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Kompakte Icon-Navigation (Übersicht, Kontakte, Stammbaum, Timer, Erinnerung, Zähler, Wichteln)
        val navTabItems = buildList {
            add(Triple("Übersicht", "🎂", "Übersicht"))
            add(Triple("Alle Kontakte", "👥", "Kontakte"))
            if (treeEnabled) add(Triple("Stammbaum", "🌳", "Stammbaum"))
            add(Triple("Timer", "⏳", "Timer"))
            add(Triple("Erinnerung", "🔔", "Erinnerung"))
            if (metersEnabled) add(Triple("Zähler", "⚡", "Zähler"))
            if (wichtelEnabled) add(Triple("🎄 Wichteln", "🎄", "Wichteln"))
        }
        val compactNav = navTabItems.size >= 7
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(if (compactNav) 3.dp else 4.dp)
        ) {
            navTabItems.forEach { (tabId, iconStr, shortLabel) ->
                val active = activeTab == tabId
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .background(if (active) BtnBg else CardSlate, RoundedCornerShape(10.dp))
                        .border(if (active) 1.5.dp else 1.dp, if (active) AccentSteel else BorderSlate, RoundedCornerShape(10.dp))
                        .clickable { activeTab = tabId }
                        .padding(vertical = 6.dp, horizontal = if (compactNav) 1.dp else 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)
                ) {
                    Text(
                        iconStr,
                        fontSize = if (compactNav) 13.sp else 14.sp,
                        textAlign = TextAlign.Center,
                        style = CenteredPillTextStyle
                    )
                    Text(
                        shortLabel,
                        color = if (active) TextPrimary else TextMuted,
                        fontSize = if (compactNav) 8.2.sp else 9.5.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        style = CenteredPillTextStyle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        if (persons.isEmpty() && activeTab != "Zähler") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CardSlate, RoundedCornerShape(8.dp))
                    .border(1.dp, BorderSlate, RoundedCornerShape(8.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        "Keine Kontakte",
                        color = TextPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                    InfoHintIcon(
                        title = "Kontakte übernehmen",
                        text = "Tippe auf „📲 Sync“, um deine Telefonkontakte samt Geburtstagen und Kontaktfotos zu übernehmen, oder auf „+ Neu“, um manuell einen Kontakt anzulegen."
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    CompactButton("📲 Sync") {
                        val hasRead = ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.READ_CONTACTS
                        ) == PackageManager.PERMISSION_GRANTED
                        val hasWrite = ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.WRITE_CONTACTS
                        ) == PackageManager.PERMISSION_GRANTED
                        if (hasRead && hasWrite) {
                            scope.launch {
                                val count = syncContactsRespectingMerged()
                                syncStatus = "$count Kontakte synchronisiert"
                            }
                        } else {
                            contactPermissionLauncher.launch(
                                arrayOf(
                                    Manifest.permission.READ_CONTACTS,
                                    Manifest.permission.WRITE_CONTACTS
                                )
                            )
                        }
                    }
                    CompactButton("+ Neu") {
                        showCreateDialog = true
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }

        when (activeTab) {
            "Alle Kontakte" -> {
                val hiddenList = remember(persons, hiddenPersonIds) {
                    persons.filter { it.isHidden || hiddenPersonIds.contains(it.id) }
                }
                val hiddenCount = hiddenList.size
                val baseList = remember(hiddenList, visiblePersons, allContactsFilter) {
                    if (allContactsFilter == "hidden") hiddenList else visiblePersons
                }
                val filteredBase = remember(baseList, tabSearchQuery, tabSelectedLetter) {
                    baseList.filter { matchesPersonSearchAndLetter(it, tabSearchQuery, tabSelectedLetter) }
                }
                val isFilteringAllContacts = tabSearchQuery.isNotBlank() || (tabSelectedLetter.isNotBlank() && tabSelectedLetter != "Alle")
                val matchingHiddenInContactsCount = remember(hiddenList, allContactsFilter, tabSearchQuery, tabSelectedLetter, isFilteringAllContacts) {
                    if (allContactsFilter == "hidden" || !isFilteringAllContacts) 0
                    else hiddenList.count { matchesPersonSearchAndLetter(it, tabSearchQuery, tabSelectedLetter) }
                }
                val sortedAll = remember(filteredBase, contactSortMode) {
                    when (contactSortMode) {
                        "birthday" -> filteredBase.sortedWith(
                            compareBy<PersonEntity> {
                                ContactResolver.daysUntilNextBirthday(it.birthdayIso) ?: Long.MAX_VALUE
                            }.then(LastNamePersonComparator)
                        )
                        else -> filteredBase.sortedWith(LastNamePersonComparator)
                    }
                }
                val sortBtnLabel = if (contactSortMode == "birthday") "⇅ Geb." else "⇅ Name"

                Column(modifier = Modifier.fillMaxSize()) {
                    ContactSearchDropdown(
                        persons = baseList,
                        onSelectPerson = { detailPerson = it },
                        placeholderText = "🔎 Suchen",
                        confirmButtonLabel = "✓ OK",
                        externalSearchQuery = tabSearchQuery,
                        onExternalSearchQueryChange = { tabSearchQuery = it },
                        externalSelectedLetter = tabSelectedLetter,
                        onExternalSelectedLetterChange = { tabSelectedLetter = it },
                        showInlineAlphabet = true,
                        hiddenPersons = if (allContactsFilter == "all") hiddenList else emptyList(),
                        onShowHidden = if (allContactsFilter == "all") ({ allContactsFilter = "hidden" }) else null
                    )
                    Spacer(modifier = Modifier.height(6.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CompactButton(sortBtnLabel) {
                            contactSortMode = if (contactSortMode == "lastname") "birthday" else "lastname"
                        }
                        CompactButton(
                            if (duplicateSuggestionGroups.isNotEmpty()) "🔗 Duplikate (${duplicateSuggestionGroups.size})"
                            else "🔗 Duplikate"
                        ) {
                            mergeInitialPersonIds = emptyList()
                            showMergeContactsDialog = true
                        }
                        CompactButton(if (allContactsFilter == "all") "✓ Alle (${visiblePersons.size})" else "Alle (${visiblePersons.size})") {
                            allContactsFilter = "all"
                        }
                        CompactButton(
                            if (allContactsFilter == "hidden") "✓ Ausgebl. ($hiddenCount)"
                            else "Ausgebl. ($hiddenCount)"
                        ) {
                            allContactsFilter = "hidden"
                        }
                    }

                    if (matchingHiddenInContactsCount > 0) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 8.dp)
                                .background(CardSlate, RoundedCornerShape(8.dp))
                                .border(1.dp, WarnAmber, RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "👁 $matchingHiddenInContactsCount ausgeblendet",
                                color = WarnAmber,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            CompactButton("Zeigen") {
                                allContactsFilter = "hidden"
                            }
                        }
                    }

                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(sortedAll, key = { it.id }) { person ->
                            val isHidden = person.isHidden || hiddenPersonIds.contains(person.id)
                            val bdayLine = formatCompactBirthdayLine(person.birthdayIso)
                            val subText = bdayLine ?: person.phone.takeIf { it.isNotBlank() }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(CardSlate, RoundedCornerShape(10.dp))
                                    .border(1.dp, if (isHidden) WarnAmber else BorderSlate, RoundedCornerShape(10.dp))
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable { detailPerson = person }
                                        .padding(end = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    PersonAvatar(name = person.name, photoBase64 = person.photoBase64)
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = formatLastNameFirst(person.name),
                                                color = if (isHidden) TextMuted else TextPrimary,
                                                fontSize = 14.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            val isCongratToday = congratulatedRecords[person.id]?.year == LocalDate.now().year &&
                                                BirthdayCongratulationTracker.isOngoingBirthday(person.birthdayIso)
                                            BirthdayCountdownPill(
                                                birthdayIso = person.birthdayIso,
                                                isPastMode = false,
                                                isCongratulatedToday = isCongratToday
                                            )
                                            if (isHidden) {
                                                Text(
                                                    text = "🙈",
                                                    color = WarnAmber,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 1,
                                                    softWrap = false
                                                )
                                            }
                                        }
                                        if (!subText.isNullOrBlank()) {
                                            Text(
                                                text = subText + if (congratulatedRecords[person.id]?.year == LocalDate.now().year && BirthdayCongratulationTracker.isOngoingBirthday(person.birthdayIso)) " • ✅ ${congratulatedRecords[person.id]?.channel.orEmpty()}" else "",
                                                color = TextSecondary,
                                                fontSize = 11.5.sp,
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (!isHidden) {
                                        CompactButton("💬") {
                                            val relPairs = relations
                                                .filter { it.fromPersonId == person.id }
                                                .mapNotNull { rel -> persons.find { it.id == rel.toPersonId }?.let { rel to it } }
                                            val resolved = ContactResolver.resolveTarget(person, relPairs)
                                            val isBday = BirthdayCongratulationTracker.isOngoingBirthday(person.birthdayIso)
                                            popupReason = if (isBday) "🎂 Geburtstag" else "Nachricht"
                                            quickMessageText = pickRandomBirthdayGreeting(extractFirstName(resolved.targetPersonName), false)
                                            popupPerson = person
                                        }
                                    }
                                    CompactButton(if (isHidden) "Einbl." else "Ausbl.") {
                                        setPersonHidden(person.id, !isHidden)
                                    }
                                    if (isHidden) {
                                        DangerActionButton("🗑️") {
                                            requestDeleteContactEverywhere(person)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            "Stammbaum" -> {
                FamilyTreeScreen(
                    persons = visiblePersons,
                    relations = relations,
                    selectedRootId = selectedTreeRootId?.takeIf { id -> visiblePersons.any { it.id == id } } ?: visiblePersons.sortedByLastName().firstOrNull()?.id,
                    onSelectRoot = { selectedTreeRootId = it },
                    onOpenDetails = { detailPerson = it },
                    onOpenMessage = { p ->
                        val relPairs = relations
                            .filter { it.fromPersonId == p.id }
                            .mapNotNull { rel -> visiblePersons.find { it.id == rel.toPersonId }?.let { rel to it } }
                        val resolved = ContactResolver.resolveTarget(p, relPairs)
                        popupReason = "Nachricht"
                        quickMessageText = pickRandomBirthdayGreeting(extractFirstName(resolved.targetPersonName), false)
                        popupPerson = p
                    },
                    onUpsertRelation = { fromId, toId, label ->
                        scope.launch {
                            replaceBidirectionalRelation(0L, 0L, fromId, toId, label)
                        }
                    },
                    onReplaceRelation = { oldA, oldB, newFrom, newTo, newLabel ->
                        scope.launch {
                            replaceBidirectionalRelation(oldA, oldB, newFrom, newTo, newLabel)
                        }
                    },
                    onDeleteRelationPair = { personA, personB ->
                        scope.launch {
                            deleteBidirectionalRelationPair(personA, personB, null)
                        }
                    }
                )
            }

            "Timer" -> {
                val allTimerPersons = remember(visiblePersons) {
                    visiblePersons.filter { it.timerEnabled }.sortedWith(LastNamePersonComparator)
                }
                val timerPersons = remember(allTimerPersons, tabSearchQuery, tabSelectedLetter) {
                    allTimerPersons.filter { matchesPersonSearchAndLetter(it, tabSearchQuery, tabSelectedLetter) }
                }
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = "⏳ Timer (${allTimerPersons.size})",
                                color = TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false
                            )
                            InfoHintIcon(
                                title = "Melde-Timer",
                                text = "Erinnert dich regelmäßig daran, dich wieder bei ausgewählten Kontakten zu melden."
                            )
                        }
                        CompactButton("+ Timer") {
                            editingTimerPerson = null
                            showTimerEntryDialog = true
                        }
                    }
                    ContactSearchDropdown(
                        persons = allTimerPersons,
                        onSelectPerson = { p ->
                            editingTimerPerson = p
                            showTimerEntryDialog = true
                        },
                        placeholderText = "🔎 Suchen",
                        confirmButtonLabel = "✓ OK",
                        externalSearchQuery = tabSearchQuery,
                        onExternalSearchQueryChange = { tabSearchQuery = it },
                        externalSelectedLetter = tabSelectedLetter,
                        onExternalSelectedLetterChange = { tabSelectedLetter = it },
                        showInlineAlphabet = true
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (timerPersons.isEmpty()) {
                            item {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(CardSlate, RoundedCornerShape(10.dp))
                                        .border(1.dp, BorderSlate, RoundedCornerShape(10.dp))
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = if (allTimerPersons.isEmpty()) "Keine aktiven Timer" else "Keine Treffer",
                                        color = TextSecondary,
                                        fontSize = 12.5.sp,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    CompactButton("+ Timer") {
                                        editingTimerPerson = null
                                        showTimerEntryDialog = true
                                    }
                                }
                            }
                        }
                        items(timerPersons, key = { it.id }) { p ->
                            val nextTimer = ContactResolver.nextTimerDate(p)
                            val diff = nextTimer?.let { ChronoUnit.DAYS.between(LocalDate.now(), it) } ?: 0L
                            val nextTimerStr = formatIsoToDdMmYyyy(nextTimer?.toString())
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(CardSlate, RoundedCornerShape(10.dp))
                                    .border(1.dp, BorderSlate, RoundedCornerShape(10.dp))
                                    .padding(10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                PersonAvatar(name = p.name, photoBase64 = p.photoBase64)
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable {
                                            editingTimerPerson = p
                                            showTimerEntryDialog = true
                                        }
                                ) {
                                    Text(formatLastNameFirst(p.name), color = TextPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                                    val isOneTime = p.timerUnit.equals(TimerUnit.ONCE.name, ignoreCase = true)
                                    val unitDe = when (p.timerUnit.uppercase()) {
                                        "DAYS" -> "T"
                                        "WEEKS" -> "Wo."
                                        "MONTHS" -> "Mon."
                                        "YEARS" -> "J."
                                        else -> p.timerUnit
                                    }
                                    val prefix = if (isOneTime) "📅 Einmalig" else "Alle ${p.timerInterval} $unitDe"
                                    val dueLabel = when {
                                        diff < 0L -> "Überfällig ($nextTimerStr)"
                                        diff == 0L -> "Heute ($nextTimerStr)"
                                        else -> "in ${diff}T ($nextTimerStr)"
                                    }
                                    Text(
                                        "$prefix • $dueLabel",
                                        color = if (diff <= 0L) WarnAmber else TextSecondary,
                                        fontSize = 11.5.sp,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    CompactButton("✏️") {
                                        editingTimerPerson = p
                                        showTimerEntryDialog = true
                                    }
                                    CompactButton("💬") {
                                        val relPairs = relations
                                            .filter { it.fromPersonId == p.id }
                                            .mapNotNull { rel -> visiblePersons.find { it.id == rel.toPersonId }?.let { rel to it } }
                                        val resolved = ContactResolver.resolveTarget(p, relPairs)
                                        popupReason = "Melde-Timer"
                                        quickMessageText = pickRandomBirthdayGreeting(extractFirstName(resolved.targetPersonName), false)
                                        popupPerson = p
                                    }
                                    Text(
                                        "✕",
                                        color = WarnAmber,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier
                                            .clickable {
                                                pendingConfirmMessage = "Melde-Timer für „${formatLastNameFirst(p.name)}“ deaktivieren?"
                                                pendingConfirmAction = {
                                                    scope.launch {
                                                        db.updatePerson(p.copy(timerEnabled = false))
                                                    }
                                                }
                                            }
                                            .padding(horizontal = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            "Erinnerung" -> {
                val filteredRemPersons = remember(visiblePersons, tabSearchQuery, tabSelectedLetter) {
                    visiblePersons
                        .filter { matchesPersonSearchAndLetter(it, tabSearchQuery, tabSelectedLetter) }
                        .sortedWith(LastNamePersonComparator)
                }
                val visibleEvents = remember(specialEvents, filteredRemPersons) {
                    val visIds = filteredRemPersons.map { it.id }.toSet()
                    specialEvents.filter { visIds.contains(it.personId) }
                }
                val visibleMeterRems = remember(meterReminders, metersEnabled, tabSearchQuery) {
                    if (!metersEnabled) emptyList()
                    else {
                        val q = tabSearchQuery.trim().lowercase()
                        meterReminders.filter { rem ->
                            rem.enabled && (q.isBlank() ||
                                rem.title.lowercase().contains(q) ||
                                rem.note.lowercase().contains(q) ||
                                meterLabelForScope(rem.meterType).lowercase().contains(q))
                        }
                    }
                }
                Column(modifier = Modifier.fillMaxSize()) {
                    ContactSearchDropdown(
                        persons = visiblePersons,
                        onSelectPerson = { detailPerson = it },
                        placeholderText = "🔎 Suchen",
                        confirmButtonLabel = "✓ OK",
                        externalSearchQuery = tabSearchQuery,
                        onExternalSearchQueryChange = { tabSearchQuery = it },
                        externalSelectedLetter = tabSelectedLetter,
                        onExternalSelectedLetterChange = { tabSelectedLetter = it },
                        showInlineAlphabet = true
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (visibleMeterRems.isNotEmpty()) {
                            items(visibleMeterRems, key = { "mrem_${it.id}" }) { rem ->
                                val days = MeterReminderMath.daysUntilReminder(rem)
                                val whenTxt = when {
                                    days < 0L -> "Überfällig (${-days}T)"
                                    days == 0L -> "Heute!"
                                    days == 1L -> "Morgen"
                                    else -> "in ${days}T"
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(CardSlate, RoundedCornerShape(10.dp))
                                        .border(if (days <= 0L) 1.5.dp else 1.dp, if (days <= 0L) Color(0xFFF59E0B) else BorderSlate, RoundedCornerShape(10.dp))
                                        .padding(10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(CircleShape)
                                            .background(Color(0xFFF59E0B).copy(alpha = 0.16f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(meterIconForScope(rem.meterType), fontSize = 16.sp)
                                    }
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clickable { activeTab = "Zähler" }
                                    ) {
                                        Text(
                                            "${rem.title} • $whenTxt",
                                            color = TextPrimary,
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            "${formatMeterDateDe(rem.nextDateIso)} • ${MeterReminderMath.formatReminderRhythm(rem)}" +
                                                if (rem.note.isNotBlank()) " • ${rem.note}" else "",
                                            color = AccentSteel,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    CompactButton("📸") {
                                        pendingMeterCapture = MeterCaptureRequest(
                                            meterType = if (rem.meterType == "ALL") MeterType.STROM.id else rem.meterType,
                                            reminderId = rem.id
                                        )
                                        activeTab = "Zähler"
                                    }
                                }
                            }
                        }
                        if (visibleEvents.isEmpty() && visibleMeterRems.isEmpty() && filteredRemPersons.none { !it.birthdayIso.isNullOrBlank() }) {
                            item {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(CardSlate, RoundedCornerShape(8.dp))
                                        .border(1.dp, BorderSlate, RoundedCornerShape(8.dp))
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        "Keine Erinnerungen",
                                        color = TextSecondary,
                                        fontSize = 12.5.sp,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                    InfoHintIcon(
                                        title = "Erinnerungen",
                                        text = "Tippe auf einen Kontakt für persönliche Termine oder wechsle zu „⚡ Zähler“, um wiederkehrende Zähler-Ablesungen zu planen."
                                    )
                                }
                            }
                        }
                        items(visibleEvents, key = { "ev_${it.id}" }) { ev ->
                            val p = visiblePersons.find { it.id == ev.personId }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(CardSlate, RoundedCornerShape(10.dp))
                                    .border(1.dp, BorderSlate, RoundedCornerShape(10.dp))
                                    .padding(10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                PersonAvatar(name = p?.name ?: "?", photoBase64 = p?.photoBase64.orEmpty())
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable { if (p != null) detailPerson = p }
                                ) {
                                    Text(
                                        "${ev.title} – ${if (p != null) formatLastNameFirst(p.name) else "Kontakt"}",
                                        color = TextPrimary,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        formatIsoToDdMmYyyy(ev.dateIso) + if (ev.note.isNotBlank()) " • ${ev.note}" else "",
                                        color = AccentSteel,
                                        fontSize = 11.5.sp,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (p != null) {
                                    CompactButton("💬") {
                                        val relPairs = relations
                                            .filter { it.fromPersonId == p.id }
                                            .mapNotNull { rel -> visiblePersons.find { it.id == rel.toPersonId }?.let { rel to it } }
                                        val resolved = ContactResolver.resolveTarget(p, relPairs)
                                        popupReason = "Erinnerung: ${ev.title}"
                                        quickMessageText = pickRandomBirthdayGreeting(extractFirstName(resolved.targetPersonName), false)
                                        popupPerson = p
                                    }
                                }
                            }
                        }
                        items(filteredRemPersons.filter { !it.birthdayIso.isNullOrBlank() }, key = { "bday_${it.id}" }) { p ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(CardSlate, RoundedCornerShape(10.dp))
                                    .border(1.dp, BorderSlate, RoundedCornerShape(10.dp))
                                    .padding(10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                PersonAvatar(name = p.name, photoBase64 = p.photoBase64)
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable { detailPerson = p }
                                ) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            "🎂 ${formatLastNameFirst(p.name)}",
                                            color = TextPrimary,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        val isCongratToday = congratulatedRecords[p.id]?.year == LocalDate.now().year &&
                                            BirthdayCongratulationTracker.isOngoingBirthday(p.birthdayIso)
                                        BirthdayCountdownPill(
                                            birthdayIso = p.birthdayIso,
                                            isPastMode = false,
                                            isCongratulatedToday = isCongratToday
                                        )
                                    }
                                    Text(
                                        formatCompactBirthdayLine(p.birthdayIso).orEmpty() +
                                            if (congratulatedRecords[p.id]?.year == LocalDate.now().year && BirthdayCongratulationTracker.isOngoingBirthday(p.birthdayIso)) " • ✅ ${congratulatedRecords[p.id]?.channel.orEmpty()}" else "",
                                        color = TextSecondary,
                                        fontSize = 11.5.sp,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                CompactButton("💬") {
                                    val relPairs = relations
                                        .filter { it.fromPersonId == p.id }
                                        .mapNotNull { rel -> visiblePersons.find { it.id == rel.toPersonId }?.let { rel to it } }
                                    val resolved = ContactResolver.resolveTarget(p, relPairs)
                                    popupReason = "Geburtstag"
                                    quickMessageText = pickRandomBirthdayGreeting(extractFirstName(resolved.targetPersonName), false)
                                    popupPerson = p
                                }
                            }
                        }
                    }
                }
            }

            "Zähler" -> {
                MetersScreen(
                    themeSpec = currentThemeSpec,
                    readings = meterReadings,
                    reminders = meterReminders,
                    configs = meterConfigs,
                    initialCaptureRequest = pendingMeterCapture,
                    onConsumeCaptureRequest = { pendingMeterCapture = null },
                    onUpsertReading = { r ->
                        scope.launch {
                            db.upsertMeterReading(r)
                            syncStatus = "${MeterType.fromId(r.meterType).label}-Stand gespeichert"
                        }
                    },
                    onDeleteReading = { r ->
                        scope.launch {
                            db.deleteMeterReading(r)
                            syncStatus = "Zählerstand gelöscht"
                        }
                    },
                    onUpsertReminder = { rem ->
                        scope.launch {
                            db.upsertMeterReminder(rem)
                            MeterReminderNotifier.scheduleNextMeterAlarmAsync(context)
                            RememberMeWidgetUpdater.updateAllAsync(context)
                            syncStatus = "Ablese-Erinnerung gespeichert"
                        }
                    },
                    onDeleteReminder = { rem ->
                        scope.launch {
                            db.deleteMeterReminder(rem)
                            MeterReminderNotifier.scheduleNextMeterAlarmAsync(context)
                            RememberMeWidgetUpdater.updateAllAsync(context)
                            syncStatus = "Ablese-Erinnerung gelöscht"
                        }
                    },
                    onSaveConfigs = { cfg ->
                        saveMeterConfigs(cfg)
                        syncStatus = "Tarife & Zählerdaten gespeichert"
                    },
                    onConfirmDelete = { msg, act ->
                        pendingConfirmMessage = msg
                        pendingConfirmAction = act
                    },
                    onImportReadings = { list ->
                        scope.launch {
                            db.upsertMeterReadings(list)
                            syncStatus = "${list.size} Zählerstände importiert"
                        }
                    }
                )
            }

            "🎄 Wichteln" -> {
                WichtelScreen(
                    groups = wichtelGroups,
                    history = wichtelHistory,
                    persons = persons,
                    relations = relations,
                    onSaveGroups = { saveWichtelGroups(it) },
                    onSaveHistory = { saveWichtelHistory(it) },
                    onConfirmDelete = { msg, act ->
                        pendingConfirmMessage = msg
                        pendingConfirmAction = act
                    }
                )
            }

            else -> {
                val linkedPersonIds = remember(relations) {
                    buildSet {
                        relations.forEach { rel ->
                            add(rel.fromPersonId)
                            add(rel.toPersonId)
                        }
                    }
                }
                val eventPersonIds = remember(specialEvents) {
                    specialEvents.map { it.personId }.toSet()
                }
                val overviewVisiblePersons = remember(visiblePersons, linkedPersonIds, eventPersonIds) {
                    visiblePersons.filter { p ->
                        !p.birthdayIso.isNullOrBlank() ||
                            p.timerEnabled ||
                            eventPersonIds.contains(p.id) ||
                            linkedPersonIds.contains(p.id)
                    }
                }
                val hiddenOverviewList = remember(persons, hiddenPersonIds, linkedPersonIds, eventPersonIds) {
                    persons.filter { p ->
                        (p.isHidden || hiddenPersonIds.contains(p.id)) &&
                            (!p.birthdayIso.isNullOrBlank() ||
                                p.timerEnabled ||
                                eventPersonIds.contains(p.id) ||
                                linkedPersonIds.contains(p.id))
                    }
                }
                val filteredOverview = remember(overviewVisiblePersons, tabSearchQuery, tabSelectedLetter) {
                    overviewVisiblePersons.filter { matchesPersonSearchAndLetter(it, tabSearchQuery, tabSelectedLetter) }
                }
                val isFilteringByLetterOrQuery = tabSearchQuery.isNotBlank() || (tabSelectedLetter.isNotBlank() && tabSelectedLetter != "Alle")
                val matchingHiddenOverviewCount = remember(hiddenOverviewList, tabSearchQuery, tabSelectedLetter, isFilteringByLetterOrQuery) {
                    if (!isFilteringByLetterOrQuery) 0
                    else hiddenOverviewList.count { matchesPersonSearchAndLetter(it, tabSearchQuery, tabSelectedLetter) }
                }
                val timelineItems = remember(filteredOverview, persons, specialEvents, relations, meterReminders, metersEnabled, showPastDates, overviewSortMode, congratulatedRecords, tabSearchQuery) {
                    val baseItems = buildOverviewTimelineItems(
                        filteredPersons = filteredOverview,
                        allPersons = persons,
                        specialEvents = specialEvents,
                        relations = relations,
                        showPastDates = showPastDates,
                        sortMode = overviewSortMode,
                        congratulatedMap = congratulatedRecords
                    )
                    if (showPastDates || !metersEnabled || meterReminders.isEmpty()) {
                        baseItems
                    } else {
                        val q = tabSearchQuery.trim().lowercase()
                        val meterItems = meterReminders
                            .filter { rem ->
                                rem.enabled && (q.isBlank() ||
                                    rem.title.lowercase().contains(q) ||
                                    rem.note.lowercase().contains(q) ||
                                    meterLabelForScope(rem.meterType).lowercase().contains(q) ||
                                    "zähler".contains(q))
                            }
                            .map { rem ->
                                val diff = MeterReminderMath.daysUntilReminder(rem)
                                val pill = when {
                                    diff < 0L -> "⚠️ Überf."
                                    diff == 0L -> "🔔 Heute!"
                                    diff == 1L -> "Morgen!"
                                    else -> "in ${diff}T"
                                }
                                OverviewTimelineItem(
                                    uniqueKey = "meter_rem_${rem.id}",
                                    person = PersonEntity(id = -1000L - rem.id, name = rem.title, birthdayIso = null),
                                    daysUntil = diff.coerceAtLeast(0L),
                                    typePriority = 1,
                                    pillText = pill,
                                    isUrgent = diff <= 0L,
                                    isSoon = diff in 1L..7L,
                                    isRecurring = rem.isRecurring,
                                    primaryLine = "${meterIconForScope(rem.meterType)} ${formatMeterDateDe(rem.nextDateIso)} • ${MeterReminderMath.formatReminderRhythm(rem)}",
                                    secondaryLine = rem.note,
                                    popupReason = rem.title,
                                    meterReminder = rem
                                )
                            }
                        if (overviewSortMode == "lastname") {
                            baseItems + meterItems
                        } else {
                            (baseItems + meterItems).sortedWith(
                                compareBy<OverviewTimelineItem> { it.daysUntil }
                                    .thenBy { it.typePriority }
                                    .thenBy { it.person.name.lowercase() }
                            )
                        }
                    }
                }
                val nextUpcomingDays = remember(timelineItems, showPastDates) {
                    if (showPastDates) null
                    else timelineItems.firstOrNull { it.daysUntil != Long.MAX_VALUE }?.daysUntil
                }

                val sortBtnLabel = if (overviewSortMode == "upcoming") "📅 Termin" else "⇅ Name"

                Column(modifier = Modifier.fillMaxSize()) {
                    ContactSearchDropdown(
                        persons = overviewVisiblePersons,
                        onSelectPerson = { detailPerson = it },
                        placeholderText = "🔎 Suchen",
                        confirmButtonLabel = "✓ OK",
                        externalSearchQuery = tabSearchQuery,
                        onExternalSearchQueryChange = { tabSearchQuery = it },
                        externalSelectedLetter = tabSelectedLetter,
                        onExternalSelectedLetterChange = { tabSelectedLetter = it },
                        showInlineAlphabet = true,
                        hiddenPersons = hiddenOverviewList,
                        onShowHidden = {
                            allContactsFilter = "hidden"
                            activeTab = "Alle Kontakte"
                        }
                    )
                    Spacer(modifier = Modifier.height(6.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CompactButton(sortBtnLabel) {
                            overviewSortMode = if (overviewSortMode == "upcoming") "lastname" else "upcoming"
                        }
                        Box(
                            modifier = Modifier
                                .background(
                                    if (showPastDates) AccentSteel else BtnBg,
                                    RoundedCornerShape(6.dp)
                                )
                                .border(1.dp, if (showPastDates) AccentSteel else BorderSlate, RoundedCornerShape(6.dp))
                                .clickable { showPastDates = !showPastDates }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (showPastDates) "Anstehend" else "Vergangen",
                                color = if (showPastDates) BgSlate else TextPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center,
                                style = CenteredPillTextStyle,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }

                    if (matchingHiddenOverviewCount > 0) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 8.dp)
                                .background(CardSlate, RoundedCornerShape(8.dp))
                                .border(1.dp, WarnAmber, RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "👁 $matchingHiddenOverviewCount ausgeblendet",
                                color = WarnAmber,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            CompactButton("Zeigen") {
                                allContactsFilter = "hidden"
                                activeTab = "Alle Kontakte"
                            }
                        }
                    }

                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (timelineItems.isEmpty()) {
                            item(key = "overview_empty") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(CardSlate, RoundedCornerShape(10.dp))
                                        .border(1.dp, BorderSlate, RoundedCornerShape(10.dp))
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text(
                                            text = if (overviewVisiblePersons.isEmpty()) "Keine Termine" else "Keine Treffer",
                                            color = TextSecondary,
                                            fontSize = 12.5.sp,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                        InfoHintIcon(
                                            title = "Übersicht",
                                            text = "Hier erscheinen automatisch alle Kontakte mit Geburtstag, Melde-Timer, Erinnerung oder Stammbaum-Verknüpfung."
                                        )
                                    }
                                    CompactButton("👥 Kontakte") {
                                        allContactsFilter = "all"
                                        activeTab = "Alle Kontakte"
                                    }
                                }
                            }
                        }
                        items(timelineItems, key = { it.uniqueKey }) { entry ->
                            val meterRem = entry.meterReminder
                            if (meterRem != null) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(CardSlate, RoundedCornerShape(10.dp))
                                        .border(if (entry.isUrgent) 1.5.dp else 1.dp, if (entry.isUrgent) Color(0xFFF59E0B) else BorderSlate, RoundedCornerShape(10.dp))
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clickable { activeTab = "Zähler" }
                                            .padding(end = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(36.dp)
                                                .clip(CircleShape)
                                                .background(Color(0xFFF59E0B).copy(alpha = 0.16f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(meterIconForScope(meterRem.meterType), fontSize = 16.sp)
                                        }
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = meterRem.title,
                                                    color = TextPrimary,
                                                    fontSize = 14.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f, fill = false)
                                                )
                                                OverviewCountdownPill(
                                                    pillText = entry.pillText,
                                                    isUrgent = entry.isUrgent,
                                                    isSoon = entry.isSoon,
                                                    isRecurring = entry.isRecurring
                                                )
                                            }
                                            Text(
                                                text = entry.primaryLine,
                                                color = if (entry.isUrgent) WarnAmber else TextSecondary,
                                                fontSize = 11.5.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (entry.secondaryLine.isNotBlank()) {
                                                Text(
                                                    text = entry.secondaryLine,
                                                    color = TextMuted,
                                                    fontSize = 11.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                    CompactButton("📸") {
                                        pendingMeterCapture = MeterCaptureRequest(
                                            meterType = if (meterRem.meterType == "ALL") MeterType.STROM.id else meterRem.meterType,
                                            reminderId = meterRem.id
                                        )
                                        activeTab = "Zähler"
                                    }
                                }
                                return@items
                            }
                            val person = entry.person
                            val personRelations = relations
                                .filter { it.fromPersonId == person.id }
                                .mapNotNull { rel -> persons.find { it.id == rel.toPersonId }?.let { rel to it } }
                            val resolved = ContactResolver.resolveTarget(person, personRelations)
                            val isNextHighlight = !showPastDates &&
                                overviewSortMode == "upcoming" &&
                                nextUpcomingDays != null &&
                                entry.daysUntil == nextUpcomingDays

                            val festiveGold = Color(0xFFF59E0B)
                            val cardBorder = when {
                                entry.isBirthdayToday && entry.isCongratulatedToday -> TreeGreen
                                entry.isBirthdayToday -> festiveGold
                                entry.isUrgent -> WarnAmber
                                isNextHighlight -> AccentSteel
                                else -> BorderSlate
                            }
                            val cardBg = when {
                                entry.isBirthdayToday && !entry.isCongratulatedToday ->
                                    if (isLightMode) Color(0xFFFFFBEB) else Color(0xFF332411)
                                else -> CardSlate
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(cardBg, RoundedCornerShape(10.dp))
                                    .border(if (isNextHighlight || entry.isUrgent || entry.isBirthdayToday) 1.5.dp else 1.dp, cardBorder, RoundedCornerShape(10.dp))
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable { detailPerson = person }
                                        .padding(end = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    PersonAvatar(name = person.name, photoBase64 = person.photoBase64)
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = formatLastNameFirst(person.name),
                                                color = TextPrimary,
                                                fontSize = 14.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            OverviewCountdownPill(
                                                pillText = entry.pillText,
                                                isUrgent = entry.isUrgent,
                                                isSoon = entry.isSoon,
                                                isRecurring = entry.isRecurring,
                                                isBirthdayToday = entry.isBirthdayToday,
                                                isCongratulatedToday = entry.isCongratulatedToday
                                            )
                                        }
                                        if (entry.primaryLine.isNotBlank()) {
                                            Text(
                                                text = entry.primaryLine,
                                                color = when {
                                                    entry.isBirthdayToday && entry.isCongratulatedToday -> TreeGreen
                                                    entry.isBirthdayToday -> Color(0xFFD97706)
                                                    showPastDates || entry.isUrgent -> WarnAmber
                                                    entry.isRecurring -> TreeGreen
                                                    else -> TextSecondary
                                                },
                                                fontSize = 11.5.sp,
                                                fontWeight = if (entry.isUrgent || entry.isBirthdayToday || isNextHighlight) FontWeight.SemiBold else FontWeight.Normal,
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        if (entry.secondaryLine.isNotBlank()) {
                                            Text(
                                                text = entry.secondaryLine,
                                                color = TextMuted,
                                                fontSize = 11.sp,
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                                CompactButton("💬") {
                                    popupReason = entry.popupReason
                                    quickMessageText = pickRandomBirthdayGreeting(
                                        extractFirstName(resolved.targetPersonName),
                                        showPastDates && !entry.isBirthdayToday
                                    )
                                    popupPerson = person
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (pendingConfirmMessage != null) {
        val isDeletePrompt = pendingConfirmMessage.orEmpty().contains("löschen", ignoreCase = true)
        AlertDialog(
            onDismissRequest = {
                pendingConfirmMessage = null
                pendingConfirmAction = null
            },
            containerColor = CardSlate,
            title = {
                Text(
                    "Sicherheitsabfrage",
                    color = WarnAmber,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false
                )
            },
            text = {
                Text(pendingConfirmMessage.orEmpty(), color = TextPrimary, fontSize = 13.sp)
            },
            dismissButton = {
                CompactButton("Abbrechen") {
                    pendingConfirmMessage = null
                    pendingConfirmAction = null
                }
            },
            confirmButton = {
                if (isDeletePrompt) {
                    DangerActionButton("🗑️ Löschen") {
                        val action = pendingConfirmAction
                        pendingConfirmMessage = null
                        pendingConfirmAction = null
                        action?.invoke()
                    }
                } else {
                    CompactButton("✓ Bestätigen") {
                        val action = pendingConfirmAction
                        pendingConfirmMessage = null
                        pendingConfirmAction = null
                        action?.invoke()
                    }
                }
            }
        )
    }

    // Dialog: Optionen (oben rechts über ⚙)
    if (showOptionsDialog) {
        var backupEmail by remember { mutableStateOf(appPrefs.getString("backup_email", "").orEmpty()) }
        var showRestoreInput by remember { mutableStateOf(false) }
        var restoreJsonText by remember { mutableStateOf("") }
        var backupFeedback by remember { mutableStateOf("") }
        var isRestoringBackup by remember { mutableStateOf(false) }
        var cloudBackupKey by remember { mutableStateOf(appPrefs.getString("cloud_backup_key", "").orEmpty()) }
        var cloudBackups by remember { mutableStateOf<List<CloudBackupEntry>>(emptyList()) }
        var cloudBackupBusy by remember { mutableStateOf(false) }
        var cloudBackupFeedback by remember { mutableStateOf("") }
        var cloudBackupLoadedOnce by remember { mutableStateOf(false) }
        val optionsScrollState = rememberScrollState()

        LaunchedEffect(showOptionsDialog) {
            if (showOptionsDialog && cloudBackupKey.trim().length >= 6 && !cloudBackupLoadedOnce) {
                cloudBackupLoadedOnce = true
                cloudBackupBusy = true
                CloudBackupManager.listBackups(cloudBackupKey).onSuccess { list ->
                    cloudBackups = list
                }.onFailure { err ->
                    cloudBackupFeedback = "⚠️ ${err.message ?: "Backend-Liste nicht erreichbar"}"
                }
                cloudBackupBusy = false
            }
        }

        fun buildBackupJsonObject(
            embedPhotosInline: Boolean = true,
            contactPhotoCollector: MutableMap<String, ByteArray>? = null,
            meterPhotoCollector: MutableMap<String, ByteArray>? = null
        ): JSONObject {
            val dateStr = formatIsoToDdMmYyyy(LocalDate.now().toString())
            return JSONObject().apply {
                put("app", "Remember Me")
                put("version", "1.0.87")
                if (!embedPhotosInline) {
                    put("format", "remember-me-zip-v1")
                }
                put("themeMode", appThemeMode)
                put("treeEnabled", treeEnabled)
                put("metersEnabled", metersEnabled)
                put("meterConfigs", JSONObject(serializeMeterConfigsJson(meterConfigs)))
                put("createdAt", dateStr)
                put("dismissedMergePairs", JSONArray(dismissedMergePairs.toList()))
                put("birthdayCongratulated", BirthdayCongratulationTracker.exportToJsonObject(context))
                put("birthdayPopupEnabled", birthdayPopupEnabled)
                put("birthdayPopupHour", birthdayPopupHour)
                put("birthdayPopupMinute", birthdayPopupMinute)
                put("birthdayGreetings", JSONArray(serializeBirthdayGreetingsJson(birthdayGreetings)))
                put("wichtelGroups", JSONArray(serializeWichtelGroupsJson(wichtelGroups)))
                put("wichtelHistory", JSONArray(serializeWichtelHistoryJson(wichtelHistory)))
                val personsArr = JSONArray()
                persons.forEach { p ->
                    personsArr.put(
                        JSONObject().apply {
                            put("id", p.id)
                            put("name", p.name)
                            put("birthdayIso", p.birthdayIso ?: "")
                            put("hasNoOwnPhone", p.hasNoOwnPhone)
                            put("isHidden", p.isHidden || hiddenPersonIds.contains(p.id))
                            put("phone", p.phone)
                            put("email", p.email)
                            put("appPeerId", p.appPeerId)
                            put("notes", p.notes)
                            if (embedPhotosInline || contactPhotoCollector == null) {
                                put("photoBase64", p.photoBase64)
                            } else {
                                val rawB64 = p.photoBase64.substringAfter("base64,", p.photoBase64).trim()
                                val jpgBytes = if (rawB64.isNotBlank()) {
                                    runCatching { Base64.decode(rawB64, Base64.DEFAULT) }.getOrNull()
                                } else null
                                if (jpgBytes != null && jpgBytes.isNotEmpty()) {
                                    val entryPath = "photos/contacts/contact_${p.id}.jpg"
                                    contactPhotoCollector[entryPath] = jpgBytes
                                    put("photoFile", entryPath)
                                } else {
                                    put("photoBase64", "")
                                }
                            }
                            put("extraInfos", appPrefs.getString("extra_infos_${p.id}", "").orEmpty())
                            put("timerEnabled", p.timerEnabled)
                            put("timerInterval", p.timerInterval)
                            put("timerUnit", p.timerUnit)
                            put("lastContactedIso", p.lastContactedIso ?: "")
                            put("importedFromDeviceContactId", p.importedFromDeviceContactId ?: "")
                        }
                    )
                }
                put("persons", personsArr)
                val relArr = JSONArray()
                relations.forEach { r ->
                    relArr.put(
                        JSONObject().apply {
                            put("id", r.id)
                            put("fromPersonId", r.fromPersonId)
                            put("toPersonId", r.toPersonId)
                            put("relationLabel", r.relationLabel)
                            put("isFallbackContact", r.isFallbackContact)
                        }
                    )
                }
                put("relations", relArr)
                val evArr = JSONArray()
                specialEvents.forEach { ev ->
                    evArr.put(
                        JSONObject().apply {
                            put("id", ev.id)
                            put("personId", ev.personId)
                            put("title", ev.title)
                            put("dateIso", ev.dateIso)
                            put("leadDays", ev.leadDays)
                            put("note", ev.note)
                        }
                    )
                }
                put("specialEvents", evArr)
                val mrArr = JSONArray()
                meterReadings.forEach { mr ->
                    mrArr.put(
                        JSONObject().apply {
                            put("id", mr.id)
                            put("meterType", mr.meterType)
                            put("value", mr.value)
                            put("dateIso", mr.dateIso)
                            put("timeHm", mr.timeHm)
                            put("note", mr.note)
                            put("remarks", JSONArray(parseRemarksJson(mr.remarksJson)))
                            put("isMeterReset", mr.isMeterReset)
                            if (mr.feedInValue != null) {
                                put("feedInValue", mr.feedInValue)
                            }
                            if (mr.plausibilityIgnored) {
                                put("plausibilityIgnored", true)
                            }
                            if (embedPhotosInline || meterPhotoCollector == null) {
                                val b64 = if (mr.photoPath.isNotBlank()) MeterPhotoStorage.readPhotoAsBase64(context, mr.photoPath) else ""
                                put("photoBase64", b64)
                            } else {
                                val jpgBytes = if (mr.photoPath.isNotBlank()) MeterPhotoStorage.readPhotoBytes(context, mr.photoPath) else null
                                if (jpgBytes != null && jpgBytes.isNotEmpty()) {
                                    val entryPath = "photos/meters/meter_${mr.id}.jpg"
                                    meterPhotoCollector[entryPath] = jpgBytes
                                    put("photoFile", entryPath)
                                } else {
                                    put("photoBase64", "")
                                }
                            }
                            put("ocrRawText", mr.ocrRawText)
                            put("createdAtEpochMs", mr.createdAtEpochMs)
                        }
                    )
                }
                put("meterReadings", mrArr)
                val mremArr = JSONArray()
                meterReminders.forEach { rem ->
                    mremArr.put(
                        JSONObject().apply {
                            put("id", rem.id)
                            put("title", rem.title)
                            put("meterType", rem.meterType)
                            put("nextDateIso", rem.nextDateIso)
                            put("anchorDayOfMonth", rem.anchorDayOfMonth)
                            put("isRecurring", rem.isRecurring)
                            put("repeatCount", rem.repeatCount)
                            put("repeatUnit", rem.repeatUnit)
                            put("leadDays", rem.leadDays)
                            put("reminderHour", rem.reminderHour)
                            put("reminderMinute", rem.reminderMinute)
                            put("note", rem.note)
                            put("enabled", rem.enabled)
                            put("lastCompletedIso", rem.lastCompletedIso ?: "")
                        }
                    )
                }
                put("meterReminders", mremArr)
            }
        }

        suspend fun restoreBackupFromJson(
            rawJson: String,
            photoFiles: Map<String, ByteArray> = emptyMap()
        ): Result<String> = runCatching {
            val clean = rawJson.removePrefix("\uFEFF").trim()
            if (clean.isBlank()) throw IllegalArgumentException("Die Sicherungsdaten sind leer.")
            if (!clean.startsWith("{")) throw IllegalArgumentException("Kein gültiges JSON-Backup (muss mit { beginnen).")
            val parsed = JSONObject(clean)
            val stateObj = parsed.optJSONObject("state") ?: parsed
            val knownKeys = listOf("persons", "wichtelGroups", "wichtelHistory", "relations", "specialEvents", "birthdayGreetings", "meterReadings", "meterReminders", "meterConfigs")
            if (knownKeys.none { stateObj.has(it) }) {
                throw IllegalArgumentException("Keine Remember-Me-Sicherungsdaten gefunden.")
            }

            val restoredIdMap = mutableMapOf<Long, Long>()
            val restoredHiddenIds = mutableListOf<Long>()
            var restoredPersonsCount = 0
            var restoredRelsCount = 0
            var restoredEventsCount = 0
            var restoredMeterReadingsCount = 0
            var restoredMeterRemindersCount = 0

            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                // 1. Kontakte (ohne Dubletten zu erzeugen)
                val existingPersons = db.getAllPersonsOnce().toMutableList()
                val pArr = stateObj.optJSONArray("persons")
                if (pArr != null) {
                    val prefsEditor = appPrefs.edit()
                    for (i in 0 until pArr.length()) {
                        val po = pArr.optJSONObject(i) ?: continue
                        val oldId = po.optLong("id", -1L)
                        val name = po.optString("name", "").trim().ifBlank { "Kontakt" }
                        val birthdayIso = po.optString("birthdayIso", "").trim().ifBlank { null }
                        val importedCid = po.optString("importedFromDeviceContactId", "").trim().ifBlank { null }
                        val normName = name.lowercase()
                        val existing = existingPersons.find { ep ->
                            (!importedCid.isNullOrBlank() && ep.importedFromDeviceContactId == importedCid) ||
                                (ep.name.trim().lowercase() == normName &&
                                    (ep.birthdayIso.isNullOrBlank() || birthdayIso.isNullOrBlank() || ep.birthdayIso == birthdayIso))
                        }
                        val isHid = po.optBoolean("isHidden", existing?.isHidden ?: false)
                        val zipContactPhoto = po.optString("photoFile", "").trim().takeIf { it.isNotBlank() }?.let { pf ->
                            photoFiles[pf]?.let { Base64.encodeToString(it, Base64.NO_WRAP) }
                        }.orEmpty()
                        val photo = zipContactPhoto.ifBlank { po.optString("photoBase64", "") }.ifBlank { existing?.photoBase64.orEmpty() }
                        val entity = PersonEntity(
                            id = existing?.id ?: 0L,
                            name = name,
                            birthdayIso = birthdayIso ?: existing?.birthdayIso,
                            hasNoOwnPhone = po.optBoolean("hasNoOwnPhone", existing?.hasNoOwnPhone ?: false),
                            phone = po.optString("phone", existing?.phone.orEmpty()),
                            email = po.optString("email", existing?.email.orEmpty()),
                            appPeerId = po.optString("appPeerId", existing?.appPeerId.orEmpty()),
                            notes = po.optString("notes", existing?.notes.orEmpty()),
                            timerEnabled = po.optBoolean("timerEnabled", existing?.timerEnabled ?: false),
                            timerInterval = po.optInt("timerInterval", existing?.timerInterval ?: 14),
                            timerUnit = po.optString("timerUnit", existing?.timerUnit ?: TimerUnit.DAYS.name),
                            lastContactedIso = po.optString("lastContactedIso", "").trim().ifBlank { existing?.lastContactedIso },
                            importedFromDeviceContactId = importedCid ?: existing?.importedFromDeviceContactId,
                            isHidden = isHid,
                            photoBase64 = photo
                        )
                        val newId = db.upsertPerson(entity)
                        val savedEntity = entity.copy(id = newId)
                        if (existing == null) {
                            existingPersons.add(savedEntity)
                        } else {
                            val idx = existingPersons.indexOfFirst { it.id == existing.id }
                            if (idx >= 0) existingPersons[idx] = savedEntity
                        }
                        if (oldId > 0L) restoredIdMap[oldId] = newId
                        val extraInfos = po.optString("extraInfos", "")
                        if (extraInfos.isNotBlank()) {
                            prefsEditor.putString("extra_infos_$newId", extraInfos)
                        }
                        if (isHid) restoredHiddenIds.add(newId)
                        restoredPersonsCount++
                    }
                    prefsEditor.apply()
                }

                // 2. Stammbaum-Beziehungen (ID-Remapping + nur gültige Labels)
                val relArr = stateObj.optJSONArray("relations")
                if (relArr != null) {
                    val existingRels = db.getAllRelationsOnce().toMutableList()
                    for (i in 0 until relArr.length()) {
                        val ro = relArr.optJSONObject(i) ?: continue
                        val rawFrom = ro.optLong("fromPersonId", -1L)
                        val rawTo = ro.optLong("toPersonId", -1L)
                        val mappedFrom = restoredIdMap[rawFrom] ?: rawFrom
                        val mappedTo = restoredIdMap[rawTo] ?: rawTo
                        val rawLabel = ro.optString("relationLabel", "").trim()
                        val label = when {
                            rawLabel.startsWith("Mutter", true) || rawLabel.startsWith("Vater", true) -> "Elternteil von"
                            else -> rawLabel
                        }
                        if (mappedFrom <= 0L || mappedTo <= 0L || mappedFrom == mappedTo || !isAllowedRelationLabel(label)) continue
                        val duplicate = existingRels.any {
                            it.fromPersonId == mappedFrom && it.toPersonId == mappedTo && it.relationLabel.equals(label, ignoreCase = true)
                        }
                        if (!duplicate) {
                            val newRel = RelationEntity(
                                fromPersonId = mappedFrom,
                                toPersonId = mappedTo,
                                relationLabel = label,
                                isFallbackContact = ro.optBoolean("isFallbackContact", true)
                            )
                            val newRelId = db.insertRelation(newRel)
                            existingRels.add(newRel.copy(id = newRelId))
                            restoredRelsCount++
                        }
                    }
                }

                // 3. Sondertermine
                val evArr = stateObj.optJSONArray("specialEvents")
                if (evArr != null) {
                    val existingEvents = db.getAllSpecialEventsOnce().toMutableList()
                    for (i in 0 until evArr.length()) {
                        val eo = evArr.optJSONObject(i) ?: continue
                        val rawPid = eo.optLong("personId", -1L)
                        val mappedPid = restoredIdMap[rawPid] ?: rawPid
                        val title = eo.optString("title", "").trim()
                        val dateIso = eo.optString("dateIso", "").trim()
                        if (mappedPid <= 0L || title.isBlank() || dateIso.isBlank()) continue
                        val duplicate = existingEvents.any {
                            it.personId == mappedPid && it.title.equals(title, ignoreCase = true) && it.dateIso == dateIso
                        }
                        if (!duplicate) {
                            val newEv = SpecialEventEntity(
                                personId = mappedPid,
                                title = title,
                                dateIso = dateIso,
                                leadDays = eo.optInt("leadDays", 1),
                                note = eo.optString("note", "")
                            )
                            val newEvId = db.insertSpecialEvent(newEv)
                            existingEvents.add(newEv.copy(id = newEvId))
                            restoredEventsCount++
                        }
                    }
                }

                // 3b. Zählerstände (Strom, Gas, Wasser) inkl. Foto
                val mrArr = stateObj.optJSONArray("meterReadings")
                if (mrArr != null) {
                    val existingMr = db.getAllMeterReadingsOnce().toMutableList()
                    for (i in 0 until mrArr.length()) {
                        val mo = mrArr.optJSONObject(i) ?: continue
                        val mType = MeterType.fromId(mo.optString("meterType", "STROM")).id
                        val valNum = mo.optDouble("value", Double.NaN)
                        val dIso = mo.optString("dateIso", "").trim()
                        if (!valNum.isFinite() || valNum < 0.0 || dIso.isBlank()) continue
                        val duplicate = existingMr.any {
                            it.meterType == mType && it.dateIso == dIso && kotlin.math.abs(it.value - valNum) < 0.0001
                        }
                        if (duplicate) continue
                        val zipMeterPhotoFile = mo.optString("photoFile", "").trim()
                        val zipMeterBytes = if (zipMeterPhotoFile.isNotBlank()) photoFiles[zipMeterPhotoFile] else null
                        val photoB64 = mo.optString("photoBase64", "").ifBlank { mo.optString("photoDataUrl", "") }
                        val savedPhotoPath = when {
                            zipMeterBytes != null && zipMeterBytes.isNotEmpty() -> MeterPhotoStorage.saveJpegBytesToPhotoFile(context, zipMeterBytes)
                            photoB64.isNotBlank() -> MeterPhotoStorage.saveBase64ToPhotoFile(context, photoB64)
                            else -> ""
                        }
                        val remArr = mo.optJSONArray("remarks")
                        val remList = if (remArr != null) {
                            (0 until remArr.length()).mapNotNull { idx -> remArr.optString(idx, "").trim().takeIf { it.isNotBlank() } }
                        } else {
                            parseRemarksJson(mo.optString("remarksJson", "[]"))
                        }
                        val feedInVal = if (mo.has("feedInValue") && !mo.isNull("feedInValue")) {
                            mo.optDouble("feedInValue", Double.NaN).takeIf { it.isFinite() && it >= 0.0 }
                        } else null
                        val pIgnored = mo.optBoolean("plausibilityIgnored", false)
                        val noteStr = mo.optString("note", "")
                        val newMr = MeterReadingEntity(
                            meterType = mType,
                            value = valNum,
                            dateIso = dIso,
                            timeHm = mo.optString("timeHm", ""),
                            note = noteStr,
                            remarksJson = serializeRemarksJson(remList),
                            isMeterReset = mo.optBoolean("isMeterReset", false),
                            photoPath = savedPhotoPath,
                            ocrRawText = mo.optString("ocrRawText", ""),
                            createdAtEpochMs = mo.optLong("createdAtEpochMs", System.currentTimeMillis()),
                            feedInValue = if (mType == MeterType.STROM.id) feedInVal else null,
                            plausibilityIgnored = pIgnored
                        )
                        val newId = db.upsertMeterReading(newMr)
                        existingMr.add(newMr.copy(id = newId))
                        restoredMeterReadingsCount++
                    }
                }

                // 3c. Zähler-Ablese-Erinnerungen
                val mremArr = stateObj.optJSONArray("meterReminders")
                if (mremArr != null) {
                    val existingMrem = db.getAllMeterRemindersOnce().toMutableList()
                    for (i in 0 until mremArr.length()) {
                        val ro = mremArr.optJSONObject(i) ?: continue
                        val title = ro.optString("title", "").trim().ifBlank { "Zähler ablesen" }
                        val mType = ro.optString("meterType", "ALL").trim().uppercase().ifBlank { "ALL" }
                        val nextIso = ro.optString("nextDateIso", "").trim()
                        if (nextIso.isBlank()) continue
                        val duplicate = existingMrem.any {
                            it.title.equals(title, ignoreCase = true) && it.meterType == mType && it.nextDateIso == nextIso
                        }
                        if (duplicate) continue
                        val newRem = MeterReminderEntity(
                            title = title,
                            meterType = mType,
                            nextDateIso = nextIso,
                            anchorDayOfMonth = ro.optInt("anchorDayOfMonth", runCatching { LocalDate.parse(nextIso).dayOfMonth }.getOrDefault(1)).coerceIn(1, 31),
                            isRecurring = ro.optBoolean("isRecurring", true),
                            repeatCount = ro.optInt("repeatCount", 1).coerceAtLeast(1),
                            repeatUnit = ro.optString("repeatUnit", "MONTHS").ifBlank { "MONTHS" },
                            leadDays = ro.optInt("leadDays", 0).coerceAtLeast(0),
                            reminderHour = ro.optInt("reminderHour", 9).coerceIn(0, 23),
                            reminderMinute = ro.optInt("reminderMinute", 0).coerceIn(0, 59),
                            note = ro.optString("note", ""),
                            enabled = ro.optBoolean("enabled", true),
                            lastCompletedIso = ro.optString("lastCompletedIso", "").trim().ifBlank { null }
                        )
                        val newId = db.upsertMeterReminder(newRem)
                        existingMrem.add(newRem.copy(id = newId))
                        restoredMeterRemindersCount++
                    }
                }
            }

            // 4. Versteckte Kontakte, Einstellungen, Wichtelrunden & Historie
            restoredHiddenIds.forEach { setPersonHidden(it, true) }

            if (stateObj.has("treeEnabled")) {
                val restoredTree = stateObj.optBoolean("treeEnabled", treeEnabled)
                treeEnabled = restoredTree
                appPrefs.edit().putBoolean("tree_enabled", restoredTree).apply()
            }
            if (stateObj.has("metersEnabled")) {
                val restoredMeters = stateObj.optBoolean("metersEnabled", metersEnabled)
                metersEnabled = restoredMeters
                appPrefs.edit().putBoolean("meters_enabled", restoredMeters).apply()
            }
            val mcObj = stateObj.optJSONObject("meterConfigs")
            if (mcObj != null) {
                saveMeterConfigs(parseMeterConfigsJson(mcObj.toString()))
            }
            MeterReminderNotifier.scheduleNextMeterAlarmAsync(context)
            if (stateObj.has("birthdayPopupEnabled")) {
                val restoredPopup = stateObj.optBoolean("birthdayPopupEnabled", true)
                birthdayPopupEnabled = restoredPopup
                BirthdayNotificationHelper.setBirthdayPopupEnabled(context, restoredPopup)
            }
            if (stateObj.has("birthdayPopupHour") || stateObj.has("birthdayPopupMinute")) {
                val rH = stateObj.optInt("birthdayPopupHour", birthdayPopupHour).coerceIn(0, 23)
                val rM = stateObj.optInt("birthdayPopupMinute", birthdayPopupMinute).coerceIn(0, 59)
                birthdayPopupHour = rH
                birthdayPopupMinute = rM
                BirthdayNotificationHelper.setNotificationTime(context, rH, rM)
            }
            val bgArr = stateObj.optJSONArray("birthdayGreetings")
            if (bgArr != null) {
                saveBirthdayGreetings(parseBirthdayGreetingsJson(bgArr.toString()))
            }

            var restoredWichtelCount = 0
            val wgArr = stateObj.optJSONArray("wichtelGroups")
            if (wgArr != null) {
                val remappedGroups = parseWichtelGroupsJson(wgArr.toString()).map { g ->
                    g.copy(
                        participants = g.participants.map { p ->
                            p.copy(personId = p.personId?.let { restoredIdMap[it] ?: it })
                        }
                    )
                }
                saveWichtelGroups(remappedGroups)
                restoredWichtelCount = remappedGroups.size
            }
            val whArr = stateObj.optJSONArray("wichtelHistory")
            if (whArr != null) {
                val remappedHistory = parseWichtelHistoryJson(whArr.toString()).map { h ->
                    h.copy(
                        pairings = h.pairings.map { pr ->
                            pr.copy(
                                giverPersonId = pr.giverPersonId?.let { restoredIdMap[it] ?: it },
                                receiverPersonId = pr.receiverPersonId?.let { restoredIdMap[it] ?: it }
                            )
                        }
                    )
                }
                saveWichtelHistory(remappedHistory)
            }

            val dmpArr = stateObj.optJSONArray("dismissedMergePairs")
            if (dmpArr != null) {
                val remappedPairs = mutableSetOf<String>()
                for (i in 0 until dmpArr.length()) {
                    val rawPair = dmpArr.optString(i, "")
                    val parts = rawPair.split(":")
                    if (parts.size == 2) {
                        val a = parts[0].toLongOrNull()
                        val b = parts[1].toLongOrNull()
                        if (a != null && b != null) {
                            val na = restoredIdMap[a] ?: a
                            val nb = restoredIdMap[b] ?: b
                            if (na != nb) remappedPairs.add(makeDismissedMergePairKey(na, nb))
                        }
                    }
                }
                val combined = dismissedMergePairs + remappedPairs
                dismissedMergePairs = combined
                appPrefs.edit().putStringSet("dismissed_merge_pairs", combined).apply()
            }
            BirthdayCongratulationTracker.importFromJsonObject(
                context = context,
                json = stateObj.optJSONObject("birthdayCongratulated"),
                idRemap = restoredIdMap
            )
            congratsRevision++
            val restoredTheme = stateObj.optString("themeMode", "")
            if (restoredTheme.isNotBlank()) {
                applyThemeMode(restoredTheme)
            } else {
                RememberMeWidgetUpdater.updateAllAsync(context)
            }

            "✅ Backup geladen: $restoredPersonsCount Kontakte, $restoredRelsCount Beziehungen, $restoredEventsCount Termine, $restoredMeterReadingsCount Zählerstände, $restoredMeterRemindersCount Ablese-Erinnerungen, $restoredWichtelCount Wichtelrunden"
        }

        val backupFilePickerLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocument()
        ) { uri ->
            if (uri != null) {
                isRestoringBackup = true
                backupFeedback = "⏳ Lade Backup-Datei…"
                scope.launch {
                    val readResult = runCatching {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            BackupZipHelper.readBackupPayloadFromUri(context, uri)
                        }
                    }
                    val finalResult = readResult.fold(
                        onSuccess = { payload -> restoreBackupFromJson(payload.jsonText, payload.photoFiles) },
                        onFailure = { err -> Result.failure(err) }
                    )
                    isRestoringBackup = false
                    finalResult.onSuccess { summary ->
                        syncStatus = summary
                        android.widget.Toast.makeText(
                            context,
                            summary,
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                        showRestoreInput = false
                        restoreJsonText = ""
                        showOptionsDialog = false
                    }.onFailure { err ->
                        backupFeedback = "⚠️ Fehler: ${err.message ?: "Datei konnte nicht geladen werden"}"
                        syncStatus = backupFeedback
                    }
                }
            }
        }

        Dialog(onDismissRequest = { showOptionsDialog = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CardSlate, RoundedCornerShape(12.dp))
                    .border(1.dp, BorderSlate, RoundedCornerShape(12.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("⚙ Optionen & Design", color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    CompactButton("✓ Fertig") { showOptionsDialog = false }
                }
                HorizontalDivider(color = BorderSlate)

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(optionsScrollState),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("🌳 Stammbaum", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            CompactButton(if (treeEnabled) "✓ Ein" else "Ein") {
                                treeEnabled = true
                                appPrefs.edit().putBoolean("tree_enabled", true).apply()
                            }
                            CompactButton(if (!treeEnabled) "✓ Aus" else "Aus") {
                                treeEnabled = false
                                if (activeTab == "Stammbaum") activeTab = "Übersicht"
                                appPrefs.edit().putBoolean("tree_enabled", false).apply()
                            }
                        }
                    }

                HorizontalDivider(color = BorderSlate)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("🎄 Wichteln", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        CompactButton(if (wichtelEnabled) "✓ Ein" else "Ein") {
                            wichtelEnabled = true
                            appPrefs.edit().putBoolean("wichtel_enabled", true).apply()
                        }
                        CompactButton(if (!wichtelEnabled) "✓ Aus" else "Aus") {
                            wichtelEnabled = false
                            if (activeTab == "🎄 Wichteln") activeTab = "Übersicht"
                            appPrefs.edit().putBoolean("wichtel_enabled", false).apply()
                        }
                    }
                }

                HorizontalDivider(color = BorderSlate)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("⚡ Zählerstände", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        CompactButton(if (metersEnabled) "✓ Ein" else "Ein") {
                            metersEnabled = true
                            appPrefs.edit().putBoolean("meters_enabled", true).apply()
                            RememberMeWidgetUpdater.updateAllAsync(context)
                        }
                        CompactButton(if (!metersEnabled) "✓ Aus" else "Aus") {
                            metersEnabled = false
                            if (activeTab == "Zähler") activeTab = "Übersicht"
                            appPrefs.edit().putBoolean("meters_enabled", false).apply()
                            RememberMeWidgetUpdater.updateAllAsync(context)
                        }
                    }
                }

                HorizontalDivider(color = BorderSlate)

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                "🔔 Geburtstags-Meldung",
                                color = TextPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                            InfoHintIcon(
                                title = "Geburtstags-Meldung",
                                text = "Sendet täglich zur gewählten Uhrzeit eine Handy-Benachrichtigung, wenn heute jemand Geburtstag hat."
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            CompactButton(if (birthdayPopupEnabled) "✓ Ein" else "Ein") {
                                birthdayPopupEnabled = true
                                BirthdayNotificationHelper.setBirthdayPopupEnabled(context, true)
                                hasNotificationPerm = BirthdayNotificationHelper.hasNotificationPermission(context)
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPerm) {
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            }
                            CompactButton(if (!birthdayPopupEnabled) "✓ Aus" else "Aus") {
                                birthdayPopupEnabled = false
                                BirthdayNotificationHelper.setBirthdayPopupEnabled(context, false)
                            }
                        }
                    }

                    if (birthdayPopupEnabled) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CompactButton(
                                label = "⏰ %02d:%02d".format(birthdayPopupHour, birthdayPopupMinute)
                            ) {
                                TimePickerDialog(
                                    context,
                                    { _, selectedHour, selectedMinute ->
                                        birthdayPopupHour = selectedHour
                                        birthdayPopupMinute = selectedMinute
                                        BirthdayNotificationHelper.setNotificationTime(context, selectedHour, selectedMinute)
                                        syncStatus = "Geburtstags-Popup täglich um %02d:%02d Uhr".format(selectedHour, selectedMinute)
                                    },
                                    birthdayPopupHour,
                                    birthdayPopupMinute,
                                    true
                                ).show()
                            }
                            CompactButton("🔔 Test") {
                                val permOk = BirthdayNotificationHelper.hasNotificationPermission(context)
                                hasNotificationPerm = permOk
                                if (!permOk && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    val today = LocalDate.now()
                                    val sample = visiblePersons.firstOrNull {
                                        ContactResolver.daysUntilNextBirthday(it.birthdayIso, today) == 0L
                                    } ?: visiblePersons.firstOrNull { !it.birthdayIso.isNullOrBlank() }
                                        ?: visiblePersons.firstOrNull()
                                    BirthdayNotificationHelper.sendTestBirthdayPopup(context, sample)
                                    syncStatus = "Test-Geburtstags-Popup gesendet"
                                }
                            }
                            if (!hasNotificationPerm && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                CompactButton("🔓 Recht") {
                                    openAppNotificationSettings()
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = BorderSlate)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            "📱 Widgets",
                            color = TextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false
                        )
                        InfoHintIcon(
                            title = "Homescreen-Widgets",
                            text = "Verfügbar in 4 Größen auf dem Startbildschirm: Mini (2×1), Leiste (4×1), Kompakt (3×2) und Groß (4×3)."
                        )
                    }
                    CompactButton("↻ Sync") {
                        RememberMeWidgetUpdater.updateAllAsync(context)
                        syncStatus = "Alle 4 Homescreen-Widgets aktualisiert"
                    }
                }

                HorizontalDivider(color = BorderSlate)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            "🎂 Grüße (${birthdayGreetings.size})",
                            color = TextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false
                        )
                        InfoHintIcon(
                            title = "Geburtstagsgrüße",
                            text = "Zufällige Glückwunschtexte mit Platzhalter {Name} für schnelle Nachrichten."
                        )
                    }
                    CompactButton("✏️ Öffnen") {
                        showOptionsDialog = false
                        showGreetingsEditorDialog = true
                    }
                }

                HorizontalDivider(color = BorderSlate)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            if (duplicateSuggestionGroups.isNotEmpty()) "🔗 Duplikate (${duplicateSuggestionGroups.size})"
                            else "🔗 Duplikate",
                            color = TextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false
                        )
                        InfoHintIcon(
                            title = "Kontakte zusammenführen",
                            text = "Vereint doppelte Kontakte automatisch ohne doppelte Nummern, E-Mails, Adressen oder Termine."
                        )
                    }
                    CompactButton("🔗 Öffnen") {
                        showOptionsDialog = false
                        mergeInitialPersonIds = emptyList()
                        showMergeContactsDialog = true
                    }
                }

                HorizontalDivider(color = BorderSlate)

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("🎨 Design", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                    InfoHintIcon(
                        title = "App- & Widget-Farbdesign",
                        text = "Wählt das Farbschema der App (4 helle & 6 dunkle Designs inkl. OLED-Schwarz). Alle Homescreen-Widgets übernehmen automatisch exakt dieselbe Farbe."
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    AppThemeRegistry.ALL.chunked(2).forEach { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            pair.forEach { spec ->
                                val selected = appThemeMode == spec.id
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .background(
                                            if (selected) AccentSteel.copy(alpha = 0.16f) else BtnBg,
                                            RoundedCornerShape(8.dp)
                                        )
                                        .border(
                                            if (selected) 1.5.dp else 1.dp,
                                            if (selected) AccentSteel else BorderSlate,
                                            RoundedCornerShape(8.dp)
                                        )
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { applyThemeMode(spec.id) }
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .background(spec.bgSlate, CircleShape)
                                            .border(2.dp, spec.accent, CircleShape)
                                    )
                                    Text(
                                        text = if (selected) "✓ ${spec.icon} ${spec.shortLabel}" else "${spec.icon} ${spec.shortLabel}",
                                        color = if (selected) AccentSteel else TextPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        style = CenteredPillTextStyle,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                            if (pair.size == 1) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }

                HorizontalDivider(color = BorderSlate)

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("💾 Backup", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                    InfoHintIcon(
                        title = "Backup & Wiederherstellung (.zip / .json)",
                        text = "Erstellt ein kompaktes ZIP-Archiv mit backup.json, allen Kontakt-/Zählerfotos als echte JPG-Dateien (photos/) und zaehlerstaende.csv für Excel. Beim Laden werden sowohl .zip als auch ältere .json-Backups unterstützt."
                    )
                }
                OutlinedTextField(
                    value = backupEmail,
                    onValueChange = {
                        backupEmail = it
                        appPrefs.edit().putString("backup_email", it).apply()
                    },
                    label = { Text("E-Mail (optional)", maxLines = 1, softWrap = false) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    CompactButton("📦 Backup (.zip)", modifier = Modifier.weight(1f)) {
                        try {
                            val dateStr = formatIsoToDdMmYyyy(LocalDate.now().toString())
                            val contactPhotos = mutableMapOf<String, ByteArray>()
                            val meterPhotos = mutableMapOf<String, ByteArray>()
                            val rootJson = buildBackupJsonObject(
                                embedPhotosInline = false,
                                contactPhotoCollector = contactPhotos,
                                meterPhotoCollector = meterPhotos
                            )
                            val metersCsv = MeterCsvExporter.buildGermanCsv(meterReadings, meterConfigs)
                            val fileName = "Remember-Me-Sicherung-$dateStr.zip"
                            val backupFile = File(context.cacheDir, fileName)
                            BackupZipHelper.writeBackupZipFile(
                                targetFile = backupFile,
                                rootJson = rootJson,
                                contactPhotos = contactPhotos,
                                meterPhotos = meterPhotos,
                                metersCsvContent = metersCsv
                            )

                            val uri = FileProvider.getUriForFile(
                                context,
                                "${context.packageName}.fileprovider",
                                backupFile
                            )
                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "application/zip"
                                if (backupEmail.isNotBlank()) {
                                    putExtra(Intent.EXTRA_EMAIL, arrayOf(backupEmail.trim()))
                                }
                                putExtra(Intent.EXTRA_SUBJECT, "Remember Me – Sicherung vom $dateStr (.zip)")
                                putExtra(
                                    Intent.EXTRA_TEXT,
                                    "Anbei die Remember Me ZIP-Sicherung ($fileName) vom $dateStr (${persons.size} Kontakte, ${relations.size} Beziehungen, ${meterReadings.size} Zählerstände, ${meterReminders.size} Ablese-Erinnerungen, ${contactPhotos.size + meterPhotos.size} Fotos, ${wichtelGroups.size} Wichtelrunden). Enthält backup.json, photos/ und zaehlerstaende.csv."
                                )
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            backupFeedback = "✅ ZIP-Sicherung erstellt (${(backupFile.length() / 1024L).coerceAtLeast(1L)} KB)"
                            context.startActivity(Intent.createChooser(sendIntent, "ZIP-Sicherung speichern oder senden"))
                        } catch (e: Exception) {
                            backupFeedback = "⚠️ Fehler beim Erstellen: ${e.localizedMessage ?: "unbekannt"}"
                            syncStatus = backupFeedback
                        }
                    }
                    CompactButton("📋 JSON", modifier = Modifier.weight(0.75f)) {
                        runCatching {
                            clipboardManager.setText(AnnotatedString(buildBackupJsonObject(embedPhotosInline = true).toString(2)))
                        }.onSuccess {
                            backupFeedback = "✅ JSON-Backup in Zwischenablage kopiert"
                            syncStatus = "Backup in Zwischenablage kopiert"
                        }.onFailure {
                            backupFeedback = "⚠️ Zu groß für Zwischenablage – bitte „📦 Backup (.zip)“ nutzen"
                            syncStatus = backupFeedback
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    CompactButton(
                        label = if (isRestoringBackup) "⏳ Lädt…" else "📂 .zip/.json laden",
                        modifier = Modifier.weight(1f)
                    ) {
                        if (!isRestoringBackup) {
                            backupFeedback = ""
                            runCatching {
                                backupFilePickerLauncher.launch(arrayOf("*/*"))
                            }.onFailure { err ->
                                backupFeedback = "⚠️ Dateiauswahl fehlgeschlagen: ${err.localizedMessage ?: "unbekannt"}"
                                syncStatus = backupFeedback
                            }
                        }
                    }
                    CompactButton("📋 JSON einfügen", modifier = Modifier.weight(1f)) {
                        showRestoreInput = !showRestoreInput
                        if (showRestoreInput) {
                            backupFeedback = ""
                            scope.launch {
                                kotlinx.coroutines.delay(50)
                                optionsScrollState.animateScrollTo(optionsScrollState.maxValue)
                            }
                        }
                    }
                }

                if (backupFeedback.isNotBlank()) {
                    Text(
                        text = backupFeedback,
                        color = when {
                            backupFeedback.startsWith("✅") -> TreeGreen
                            backupFeedback.startsWith("⚠️") -> WarnAmber
                            else -> TextSecondary
                        },
                        fontSize = 11.5.sp,
                        softWrap = true
                    )
                }

                if (showRestoreInput) {
                    OutlinedTextField(
                        value = restoreJsonText,
                        onValueChange = { restoreJsonText = it },
                        label = { Text("JSON-Backup hier einfügen") },
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        CompactButton("📋 Einfügen", modifier = Modifier.weight(1f)) {
                            val clipText = clipboardManager.getText()?.text.orEmpty()
                            if (clipText.isBlank()) {
                                backupFeedback = "⚠️ Zwischenablage ist leer"
                            } else {
                                restoreJsonText = clipText
                                backupFeedback = "Text eingefügt (${clipText.length} Zeichen) – jetzt auf „Wiederherstellen“ tippen"
                            }
                        }
                        CompactButton(
                            label = if (isRestoringBackup) "⏳ Lädt…" else "📥 Wiederherstellen",
                            modifier = Modifier.weight(1f)
                        ) {
                            if (isRestoringBackup) return@CompactButton
                            if (restoreJsonText.isBlank()) {
                                backupFeedback = "⚠️ Bitte zuerst JSON einfügen oder „📂 Datei laden“ wählen"
                                return@CompactButton
                            }
                            isRestoringBackup = true
                            backupFeedback = "⏳ Stelle Backup wieder her…"
                            scope.launch {
                                val result = restoreBackupFromJson(restoreJsonText)
                                isRestoringBackup = false
                                result.onSuccess { summary ->
                                    syncStatus = summary
                                    android.widget.Toast.makeText(
                                        context,
                                        summary,
                                        android.widget.Toast.LENGTH_LONG
                                    ).show()
                                    showRestoreInput = false
                                    restoreJsonText = ""
                                    showOptionsDialog = false
                                }.onFailure { err ->
                                    backupFeedback = "⚠️ Fehler: ${err.message ?: "Ungültige Backup-Datei"}"
                                    syncStatus = backupFeedback
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = BorderSlate)

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("☁️ Cloud-Backup (Backend)", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                    InfoHintIcon(
                        title = "Verschlüsseltes Backend-Backup",
                        text = "Dein komplettes ZIP-Backup (inkl. Fotos & zaehlerstaende.csv) wird lokal auf dem Gerät mit AES-256-GCM (PBKDF2, 100.000 Runden) verschlüsselt und unter deinem Schlüssel auf dem Backend gespeichert (die letzten 5 Versionen). Ohne den Schlüssel sind die Daten nicht lesbar. Android & Web sind voll kompatibel."
                    )
                }
                Text(
                    text = "Ende-zu-Ende verschlüsselt (AES-256) • bis zu 5 Versionen • Android & Web.",
                    color = TextSecondary,
                    fontSize = 11.sp
                )
                OutlinedTextField(
                    value = cloudBackupKey,
                    onValueChange = {
                        cloudBackupKey = it
                        cloudBackupLoadedOnce = false
                        appPrefs.edit().putString("cloud_backup_key", it).apply()
                    },
                    label = { Text("Backup-Schlüssel (mind. 6 Zeichen)", maxLines = 1, softWrap = false) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    CompactButton("🎲 Neu", modifier = Modifier.weight(1f)) {
                        val gen = CloudBackupManager.generateReadableKey()
                        cloudBackupKey = gen
                        cloudBackups = emptyList()
                        cloudBackupLoadedOnce = false
                        appPrefs.edit().putString("cloud_backup_key", gen).apply()
                        cloudBackupFeedback = "🎲 Neuer Schlüssel erzeugt – bitte sicher aufbewahren!"
                    }
                    CompactButton("📋 Kopieren", modifier = Modifier.weight(1f)) {
                        if (cloudBackupKey.isBlank()) {
                            cloudBackupFeedback = "⚠️ Erst einen Backup-Schlüssel eingeben oder erzeugen."
                        } else {
                            clipboardManager.setText(AnnotatedString(cloudBackupKey.trim()))
                            cloudBackupFeedback = "✅ Backup-Schlüssel in Zwischenablage kopiert"
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    CompactButton(
                        label = if (cloudBackupBusy) "⏳ Bitte warten…" else "☁️ Auf Backend sichern",
                        modifier = Modifier.weight(1.3f)
                    ) {
                        if (cloudBackupBusy || isRestoringBackup) return@CompactButton
                        val key = cloudBackupKey.trim()
                        if (key.length < 6) {
                            cloudBackupFeedback = "⚠️ Backup-Schlüssel muss mindestens 6 Zeichen lang sein."
                            return@CompactButton
                        }
                        cloudBackupBusy = true
                        cloudBackupFeedback = "⏳ Erstelle & verschlüssele Backup…"
                        scope.launch {
                            val uploadResult = runCatching {
                                val contactPhotos = mutableMapOf<String, ByteArray>()
                                val meterPhotos = mutableMapOf<String, ByteArray>()
                                val rootJson = buildBackupJsonObject(
                                    embedPhotosInline = false,
                                    contactPhotoCollector = contactPhotos,
                                    meterPhotoCollector = meterPhotos
                                )
                                val metersCsv = MeterCsvExporter.buildGermanCsv(meterReadings, meterConfigs)
                                val zipBytes = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    BackupZipHelper.writeBackupZipToBytes(
                                        rootJson = rootJson,
                                        contactPhotos = contactPhotos,
                                        meterPhotos = meterPhotos,
                                        metersCsvContent = metersCsv
                                    )
                                }
                                val summary = "${persons.size} Kontakte, ${meterReadings.size} Zähler, ${contactPhotos.size + meterPhotos.size} Fotos"
                                CloudBackupManager.uploadBackup(
                                    rawKey = key,
                                    zipBytes = zipBytes,
                                    version = "1.0.87",
                                    summary = summary,
                                    device = "Android"
                                ).getOrThrow()
                            }
                            uploadResult.onSuccess { saved ->
                                val kb = (saved.sizeBytes / 1024L).coerceAtLeast(1L)
                                cloudBackupFeedback = "✅ Backend-Backup gespeichert ($kb KB)"
                                syncStatus = cloudBackupFeedback
                                CloudBackupManager.listBackups(key).onSuccess { list ->
                                    cloudBackups = list
                                }
                            }.onFailure { err ->
                                cloudBackupFeedback = "⚠️ ${err.message ?: "Upload fehlgeschlagen"}"
                                syncStatus = cloudBackupFeedback
                            }
                            cloudBackupBusy = false
                        }
                    }
                    CompactButton(
                        label = "🔄 Liste",
                        modifier = Modifier.weight(0.7f)
                    ) {
                        if (cloudBackupBusy) return@CompactButton
                        val key = cloudBackupKey.trim()
                        if (key.length < 6) {
                            cloudBackupFeedback = "⚠️ Backup-Schlüssel muss mindestens 6 Zeichen lang sein."
                            return@CompactButton
                        }
                        cloudBackupBusy = true
                        cloudBackupFeedback = "⏳ Lade Backend-Liste…"
                        scope.launch {
                            CloudBackupManager.listBackups(key).onSuccess { list ->
                                cloudBackups = list
                                cloudBackupLoadedOnce = true
                                cloudBackupFeedback = if (list.isEmpty()) {
                                    "Noch keine Backend-Backups für diesen Schlüssel."
                                } else {
                                    "✅ ${list.size} Backend-Backup(s) gefunden."
                                }
                            }.onFailure { err ->
                                cloudBackupFeedback = "⚠️ ${err.message ?: "Liste konnte nicht geladen werden"}"
                            }
                            cloudBackupBusy = false
                        }
                    }
                }

                if (cloudBackupFeedback.isNotBlank()) {
                    Text(
                        text = cloudBackupFeedback,
                        color = when {
                            cloudBackupFeedback.startsWith("✅") -> TreeGreen
                            cloudBackupFeedback.startsWith("⚠️") -> WarnAmber
                            else -> TextSecondary
                        },
                        fontSize = 11.5.sp,
                        softWrap = true
                    )
                }

                cloudBackups.forEach { entry ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(BgSlate, RoundedCornerShape(9.dp))
                            .border(1.dp, BorderSlate, RoundedCornerShape(9.dp))
                            .padding(horizontal = 9.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${CloudBackupManager.formatCloudBackupTimestampDe(entry.createdAt)} • ${(entry.sizeBytes / 1024L).coerceAtLeast(1L)} KB",
                                color = TextPrimary,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val sub = listOfNotNull(
                                entry.version.takeIf { it.isNotBlank() }?.let { "v$it" },
                                entry.device.takeIf { it.isNotBlank() },
                                entry.summary.takeIf { it.isNotBlank() }
                            ).joinToString(" • ")
                            if (sub.isNotBlank()) {
                                Text(
                                    text = sub,
                                    color = TextSecondary,
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        CompactButton("📥 Laden") {
                            if (cloudBackupBusy || isRestoringBackup) return@CompactButton
                            val key = cloudBackupKey.trim()
                            cloudBackupBusy = true
                            isRestoringBackup = true
                            cloudBackupFeedback = "⏳ Lade & entschlüssle Backup…"
                            scope.launch {
                                val res = runCatching {
                                    val zipBytes = CloudBackupManager.downloadBackupZip(key, entry.id).getOrThrow()
                                    val payload = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                        BackupZipHelper.readBackupPayloadFromBytes(zipBytes)
                                    }
                                    restoreBackupFromJson(payload.jsonText, payload.photoFiles).getOrThrow()
                                }
                                isRestoringBackup = false
                                cloudBackupBusy = false
                                res.onSuccess { summary ->
                                    syncStatus = summary
                                    android.widget.Toast.makeText(
                                        context,
                                        summary,
                                        android.widget.Toast.LENGTH_LONG
                                    ).show()
                                    showOptionsDialog = false
                                }.onFailure { err ->
                                    cloudBackupFeedback = "⚠️ ${err.message ?: "Wiederherstellung fehlgeschlagen"}"
                                    syncStatus = cloudBackupFeedback
                                }
                            }
                        }
                        DangerActionButton("🗑️") {
                            if (cloudBackupBusy) return@DangerActionButton
                            val key = cloudBackupKey.trim()
                            cloudBackupBusy = true
                            scope.launch {
                                CloudBackupManager.deleteBackup(key, entry.id).onSuccess {
                                    cloudBackupFeedback = "✅ Backend-Backup gelöscht."
                                    CloudBackupManager.listBackups(key).onSuccess { list ->
                                        cloudBackups = list
                                    }
                                }.onFailure { err ->
                                    cloudBackupFeedback = "⚠️ ${err.message ?: "Löschen fehlgeschlagen"}"
                                }
                                cloudBackupBusy = false
                            }
                        }
                    }
                }

                }

                HorizontalDivider(color = BorderSlate)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    CompactButton("Schließen") { showOptionsDialog = false }
                }
            }
        }
    }

    if (showGreetingsEditorDialog) {
        var searchQuery by remember { mutableStateOf("") }
        var selectedLetter by remember { mutableStateOf("") }
        var greetingDropdownExpanded by remember { mutableStateOf(false) }
        val filteredIndices = remember(birthdayGreetings, searchQuery, selectedLetter) {
            val q = searchQuery.trim().lowercase()
            birthdayGreetings.indices.filter { idx ->
                val text = birthdayGreetings[idx]
                val matchesQ = q.isBlank() ||
                    text.lowercase().contains(q) ||
                    (idx + 1).toString() == q
                val matchesL = selectedLetter.isBlank() ||
                    extractTextInitial(text).equals(selectedLetter, ignoreCase = true)
                matchesQ && matchesL
            }
        }

        Dialog(onDismissRequest = { showGreetingsEditorDialog = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CardSlate, RoundedCornerShape(12.dp))
                    .border(1.dp, BorderSlate, RoundedCornerShape(12.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            "🎂 Grüße (${birthdayGreetings.size})",
                            color = TextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false
                        )
                        InfoHintIcon(
                            title = "Geburtstagsgrüße",
                            text = "Beim Öffnen einer Nachricht wählt die App zufällig einen Spruch aus. {Name} wird automatisch durch den Vornamen ersetzt."
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        CompactButton("🔄 Reset") {
                            pendingConfirmMessage = "Alle Geburtstagsgrüße auf die 100 Standard-Glückwunschtexte zurücksetzen?"
                            pendingConfirmAction = {
                                saveBirthdayGreetings(DEFAULT_BIRTHDAY_GREETINGS)
                            }
                        }
                        CompactButton("✓ Fertig") {
                            showGreetingsEditorDialog = false
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        label = { Text("🔎 Spruch suchen...", fontSize = 11.sp) },
                        modifier = Modifier.weight(1f),
                        singleLine = true
                    )
                    Box {
                        CompactButton("▼ Liste (${filteredIndices.size})") {
                            greetingDropdownExpanded = true
                        }
                        if (greetingDropdownExpanded) {
                            Dialog(
                                onDismissRequest = { greetingDropdownExpanded = false },
                                properties = DialogProperties(usePlatformDefaultWidth = false)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null
                                        ) { greetingDropdownExpanded = false }
                                        .padding(horizontal = 14.dp, vertical = 28.dp),
                                    contentAlignment = Alignment.TopCenter
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(max = 440.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(CardSlate, RoundedCornerShape(12.dp))
                                            .border(1.5.dp, AccentSteel, RoundedCornerShape(12.dp))
                                            .clickable(
                                                interactionSource = remember { MutableInteractionSource() },
                                                indication = null
                                            ) { }
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .background(BgSlate)
                                                .padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    "✓ ${filteredIndices.size} Sprüche",
                                                    color = AccentSteel,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                                CompactButton("✓ Bestätigen") {
                                                    greetingDropdownExpanded = false
                                                }
                                            }
                                            AlphabetQuickBar(
                                                selectedLetter = selectedLetter,
                                                onSelectLetter = { selectedLetter = it }
                                            )
                                        }
                                        HorizontalDivider(color = BorderSlate)
                                        LazyColumn(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .weight(1f, fill = false)
                                        ) {
                                            items(filteredIndices, key = { it }) { gIdx ->
                                                val gText = birthdayGreetings.getOrNull(gIdx).orEmpty()
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clickable {
                                                            searchQuery = (gIdx + 1).toString()
                                                            greetingDropdownExpanded = false
                                                        }
                                                        .padding(horizontal = 12.dp, vertical = 9.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Text(
                                                        "#${gIdx + 1}: $gText",
                                                        color = TextPrimary,
                                                        fontSize = 12.sp,
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                                HorizontalDivider(color = BorderSlate.copy(alpha = 0.45f))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    CompactButton("+ Neu") {
                        saveBirthdayGreetings(
                            listOf("Alles Gute zum Geburtstag, {Name}! Möge heute nicht nur der Sektkorken ordentlich knallen. 🥂😉") + birthdayGreetings
                        )
                        searchQuery = ""
                        selectedLetter = ""
                    }
                }
                AlphabetQuickBar(
                    selectedLetter = selectedLetter,
                    onSelectLetter = { selectedLetter = it }
                )

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(340.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(filteredIndices, key = { it }) { idx ->
                        val currentText = birthdayGreetings.getOrNull(idx).orEmpty()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(BgSlate, RoundedCornerShape(8.dp))
                                .border(1.dp, BorderSlate, RoundedCornerShape(8.dp))
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "#${idx + 1}",
                                color = AccentSteel,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                            OutlinedTextField(
                                value = currentText,
                                onValueChange = { newVal ->
                                    val copy = birthdayGreetings.toMutableList()
                                    if (idx in copy.indices) {
                                        copy[idx] = newVal
                                        saveBirthdayGreetings(copy)
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            )
                            if (birthdayGreetings.size > 1) {
                                Text(
                                    "✕",
                                    color = WarnAmber,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier
                                        .clickable {
                                            val copy = birthdayGreetings.toMutableList()
                                            if (idx in copy.indices) {
                                                copy.removeAt(idx)
                                                saveBirthdayGreetings(copy)
                                            }
                                        }
                                        .padding(horizontal = 4.dp)
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CompactButton("← Optionen") {
                        showGreetingsEditorDialog = false
                        showOptionsDialog = true
                    }
                    CompactButton("Fertig") {
                        showGreetingsEditorDialog = false
                    }
                }
            }
        }
    }

    // Dialog: Manuell Timer-Eintrag erstellen / bearbeiten (über den Plus-Button im Timer-Tab)
    if (showTimerEntryDialog) {
        val sortedCandidates = remember(visiblePersons) { visiblePersons.sortedByLastName() }
        val initialTarget = editingTimerPerson
        var selectedContactId by remember(editingTimerPerson, sortedCandidates.size) {
            mutableStateOf(initialTarget?.id ?: -1L)
        }
        var createNewContactMode by remember(editingTimerPerson, sortedCandidates.isEmpty()) {
            mutableStateOf(editingTimerPerson == null && sortedCandidates.isEmpty())
        }
        var newContactFirstName by remember { mutableStateOf("") }
        var newContactLastName by remember { mutableStateOf("") }
        val newContactName = combineFirstAndLastName(newContactFirstName, newContactLastName)
        var newContactPhone by remember { mutableStateOf("") }
        var intervalText by remember(editingTimerPerson) {
            mutableStateOf((initialTarget?.timerInterval?.takeIf { it > 0 } ?: 14).toString())
        }
        var isOneTimeMode by remember(editingTimerPerson) {
            mutableStateOf(initialTarget?.timerUnit.equals(TimerUnit.ONCE.name, ignoreCase = true))
        }
        var unitVal by remember(editingTimerPerson) {
            val raw = initialTarget?.timerUnit?.ifBlank { TimerUnit.DAYS.name } ?: TimerUnit.DAYS.name
            mutableStateOf(if (raw.equals(TimerUnit.ONCE.name, ignoreCase = true)) TimerUnit.DAYS.name else raw)
        }
        var unitDropdownExpanded by remember { mutableStateOf(false) }
        var startDateText by remember(editingTimerPerson) {
            val baseIso = initialTarget?.lastContactedIso?.takeIf { it.isNotBlank() } ?: LocalDate.now().toString()
            mutableStateOf(formatIsoToDdMmYyyy(baseIso))
        }
        var timerNote by remember(editingTimerPerson) {
            mutableStateOf(initialTarget?.notes.orEmpty())
        }

        val timerUnitOptions = listOf(
            "DAYS" to "Tage",
            "WEEKS" to "Wochen",
            "MONTHS" to "Monate",
            "YEARS" to "Jahre"
        )
        val selectedUnitLabel = timerUnitOptions.find { it.first == unitVal }?.second ?: "Tage"
        val parsedInterval = intervalText.toIntOrNull()?.coerceAtLeast(1) ?: 14
        val parsedBaseDate = runCatching {
            val iso = normalizeDateInputToIso(startDateText)
            if (iso.isNotBlank() && !iso.startsWith("--")) LocalDate.parse(iso) else LocalDate.now()
        }.getOrElse { LocalDate.now() }
        val previewNextDate = if (isOneTimeMode) parsedBaseDate else addIntervalToIsoDate(parsedBaseDate, parsedInterval, unitVal)
        val previewNextFormatted = formatIsoToDdMmYyyy(previewNextDate.toString())

        fun saveTimerEntry() {
            scope.launch {
                val cleanInterval = if (isOneTimeMode) 1 else (intervalText.toIntOrNull()?.coerceAtLeast(1) ?: 14)
                val cleanUnit = if (isOneTimeMode) TimerUnit.ONCE.name else unitVal
                val cleanBaseIso = normalizeDateInputToIso(startDateText)
                    .takeIf { it.isNotBlank() && !it.startsWith("--") }
                    ?: LocalDate.now().toString()
                val hasWrite = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.WRITE_CONTACTS
                ) == PackageManager.PERMISSION_GRANTED

                if (createNewContactMode) {
                    if (newContactName.isNotBlank()) {
                        val baseNew = PersonEntity(
                            name = newContactName.trim(),
                            birthdayIso = null,
                            hasNoOwnPhone = false,
                            phone = newContactPhone.trim(),
                            email = "",
                            notes = timerNote.trim(),
                            timerEnabled = true,
                            timerInterval = cleanInterval,
                            timerUnit = cleanUnit,
                            lastContactedIso = cleanBaseIso
                        )
                        val createdCid = if (hasWrite) {
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                syncRepo.saveOrUpdateDeviceContact(
                                    contentResolver = context.contentResolver,
                                    person = baseNew,
                                    photoSyncMode = PhotoSyncMode.KEEP_DEVICE_PHOTO
                                )
                            }
                        } else null
                        db.upsertPerson(baseNew.copy(importedFromDeviceContactId = createdCid))
                        syncRepo.ensureDefaultPhotosForAllPersons()
                        showTimerEntryDialog = false
                        editingTimerPerson = null
                    }
                } else {
                    val target = visiblePersons.find { it.id == selectedContactId }
                    if (target != null) {
                        val newNotes = if (timerNote.isNotBlank()) timerNote.trim() else target.notes
                        var updatedTarget = target.copy(
                            timerEnabled = true,
                            timerInterval = cleanInterval,
                            timerUnit = cleanUnit,
                            lastContactedIso = cleanBaseIso,
                            notes = newNotes
                        )
                        if (hasWrite && newNotes != target.notes) {
                            val extras = parseExtraInfosPref(appPrefs.getString("extra_infos_${target.id}", null))
                            val cid = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                syncRepo.saveOrUpdateDeviceContact(
                                    contentResolver = context.contentResolver,
                                    person = updatedTarget,
                                    extraInfos = extras,
                                    photoSyncMode = PhotoSyncMode.KEEP_DEVICE_PHOTO,
                                    previousNameForLookup = target.name,
                                    previousPhoneForLookup = target.phone
                                )
                            }
                            if (!cid.isNullOrBlank()) {
                                updatedTarget = updatedTarget.copy(importedFromDeviceContactId = cid)
                            }
                        }
                        db.updatePerson(updatedTarget)
                        showTimerEntryDialog = false
                        editingTimerPerson = null
                    }
                }
            }
        }

        Dialog(
            onDismissRequest = {
                showTimerEntryDialog = false
                editingTimerPerson = null
            }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CardSlate, RoundedCornerShape(10.dp))
                    .border(1.dp, BorderSlate, RoundedCornerShape(10.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Fixierte Kopfzeile oben (kein Scrollen nötig zum Speichern)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (editingTimerPerson != null) "⏳ Timer bearbeiten" else "⏳ Timer-Eintrag erstellen",
                        color = TextPrimary,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        CompactButton("✕") {
                            showTimerEntryDialog = false
                            editingTimerPerson = null
                        }
                        CompactButton("✓ Speichern") { saveTimerEntry() }
                    }
                }
                HorizontalDivider(color = BorderSlate)

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (sortedCandidates.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Kontakt:",
                                color = TextSecondary,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false
                            )
                            CompactButton(if (createNewContactMode) "Aus Liste" else "+ Neu") {
                                createNewContactMode = !createNewContactMode
                            }
                        }
                    }

                    if (createNewContactMode || sortedCandidates.isEmpty()) {
                        FirstAndLastNameFields(
                            firstName = newContactFirstName,
                            onFirstNameChange = { newContactFirstName = it },
                            lastName = newContactLastName,
                            onLastNameChange = { newContactLastName = it }
                        )
                        OutlinedTextField(
                            value = newContactPhone,
                            onValueChange = { newContactPhone = it },
                            label = { Text("Telefon (optional)") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                    } else {
                        ContactSearchDropdown(
                            persons = sortedCandidates,
                            selectedPersonId = selectedContactId.takeIf { it > 0L },
                            onSelectPerson = { p ->
                                selectedContactId = p.id
                                isOneTimeMode = p.timerUnit.equals(TimerUnit.ONCE.name, ignoreCase = true)
                                intervalText = (p.timerInterval.takeIf { it > 0 } ?: 14).toString()
                                val rawU = p.timerUnit.ifBlank { TimerUnit.DAYS.name }
                                unitVal = if (rawU.equals(TimerUnit.ONCE.name, ignoreCase = true)) TimerUnit.DAYS.name else rawU
                                startDateText = formatIsoToDdMmYyyy(
                                    p.lastContactedIso?.takeIf { it.isNotBlank() } ?: LocalDate.now().toString()
                                )
                                timerNote = p.notes
                            },
                            placeholderText = "🔎 Kontakt für Timer wählen",
                            confirmButtonLabel = "✓ Bestätigen",
                            showInlineAlphabet = true
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            CompactButton(if (!isOneTimeMode) "✓ 🔁 Wiederkehrend" else "🔁 Wiederkehrend") {
                                isOneTimeMode = false
                            }
                        }
                        Box(modifier = Modifier.weight(1f)) {
                            CompactButton(if (isOneTimeMode) "✓ 📅 Einmalig" else "📅 Einmalig") {
                                isOneTimeMode = true
                            }
                        }
                    }

                    if (!isOneTimeMode) {
                        Text(
                            text = "Schnellwahl für Melde-Rhythmus:",
                            color = TextSecondary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        val timerPresets = listOf(
                            Triple("7 Tage", "7", "DAYS"),
                            Triple("14 Tage", "14", "DAYS"),
                            Triple("1 Monat", "1", "MONTHS"),
                            Triple("3 Monate", "3", "MONTHS"),
                            Triple("6 Monate", "6", "MONTHS"),
                            Triple("1 Jahr", "1", "YEARS")
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(timerPresets) { (label, countStr, uCode) ->
                                val isSelected = intervalText == countStr && unitVal == uCode
                                CompactButton(if (isSelected) "✓ $label" else label) {
                                    intervalText = countStr
                                    unitVal = uCode
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = intervalText,
                                onValueChange = { intervalText = it.filter { ch -> ch.isDigit() } },
                                label = { Text("Intervall (Zahl)") },
                                modifier = Modifier.weight(0.9f),
                                singleLine = true
                            )
                            Column(modifier = Modifier.weight(1.1f)) {
                                Text("Einheit", color = TextSecondary, fontSize = 11.sp)
                                Spacer(modifier = Modifier.height(3.dp))
                                Box {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(BgSlate, RoundedCornerShape(6.dp))
                                            .border(1.dp, BorderSlate, RoundedCornerShape(6.dp))
                                            .clickable { unitDropdownExpanded = true }
                                            .padding(horizontal = 10.dp, vertical = 12.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(selectedUnitLabel, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                        Text("▼", color = AccentSteel, fontSize = 11.sp)
                                    }
                                    DropdownMenu(
                                        expanded = unitDropdownExpanded,
                                        onDismissRequest = { unitDropdownExpanded = false },
                                        modifier = Modifier.background(CardSlate)
                                    ) {
                                        Column(modifier = Modifier.width(210.dp)) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .background(BgSlate)
                                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    "✓ $selectedUnitLabel",
                                                    color = AccentSteel,
                                                    fontSize = 11.5.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                                CompactButton("✓ Bestätigen") {
                                                    unitDropdownExpanded = false
                                                }
                                            }
                                            HorizontalDivider(color = BorderSlate)
                                            timerUnitOptions.forEach { (uCode, uLabel) ->
                                                DropdownMenuItem(
                                                    text = {
                                                        Text(
                                                            uLabel,
                                                            color = if (uCode == unitVal) AccentSteel else TextPrimary,
                                                            fontSize = 13.sp,
                                                            fontWeight = if (uCode == unitVal) FontWeight.Bold else FontWeight.Normal
                                                        )
                                                    },
                                                    onClick = {
                                                        unitVal = uCode
                                                        unitDropdownExpanded = false
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    DateInputWithCalendar(
                        value = startDateText,
                        onValueChange = { startDateText = it },
                        label = if (isOneTimeMode) "Termin-Datum (TT.MM.JJJJ)" else "Startdatum / Letzter Kontakt (TT.MM.JJJJ)"
                    )

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(BgSlate, RoundedCornerShape(6.dp))
                            .border(1.dp, BorderSlate, RoundedCornerShape(6.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = if (isOneTimeMode) {
                                "📅 Einmaliger Termin am: $previewNextFormatted"
                            } else {
                                "📅 Nächster Melde-Timer: $previewNextFormatted (🔁 Alle ${formatRhythmTextDe(parsedInterval, unitVal)})"
                            },
                            color = TreeGreen,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    OutlinedTextField(
                        value = timerNote,
                        onValueChange = { timerNote = it },
                        label = { Text("Notiz / Anlass (optional)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                HorizontalDivider(color = BorderSlate)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (editingTimerPerson != null) {
                        CompactButton("Ausschalten") {
                            val pToDisable = editingTimerPerson
                            if (pToDisable != null) {
                                scope.launch {
                                    db.updatePerson(pToDisable.copy(timerEnabled = false))
                                    showTimerEntryDialog = false
                                    editingTimerPerson = null
                                }
                            }
                        }
                    } else {
                        CompactButton("Abbrechen") {
                            showTimerEntryDialog = false
                            editingTimerPerson = null
                        }
                    }
                    CompactButton("✓ Speichern") { saveTimerEntry() }
                }
            }
        }
    }

    // Dialog: Neuen Kontakt anlegen (inkl. Beziehungen für den Stammbaum & Kontaktfoto)
    if (showCreateDialog) {
        val prefs = remember { context.getSharedPreferences("remember_me_prefs", android.content.Context.MODE_PRIVATE) }
        var firstName by remember { mutableStateOf("") }
        var lastName by remember { mutableStateOf("") }
        val name = combineFirstAndLastName(firstName, lastName)
        var bday by remember { mutableStateOf("") }
        var noPhone by remember { mutableStateOf(false) }
        var saveInDeviceContacts by remember { mutableStateOf(true) }
        var phone by remember { mutableStateOf("") }
        var email by remember { mutableStateOf("") }
        var notes by remember { mutableStateOf("") }
        var photoVal by remember { mutableStateOf("") }
        var extraInfos by remember { mutableStateOf(listOf<Pair<String, String>>()) }
        var timerInterval by remember { mutableStateOf("") }
        var pendingCreateRelations by remember { mutableStateOf(listOf("Kind von" to -1L)) }
        var createRelExpanded by remember { mutableStateOf(false) }

        val createPhotoPickerLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.GetContent()
        ) { uri ->
            if (uri != null) {
                val encoded = encodeUriToBase64Jpeg(context, uri)
                if (encoded.isNotBlank()) {
                    photoVal = encoded
                }
            }
        }

        fun saveNewContact() {
            if (name.isNotBlank()) {
                scope.launch {
                    val parsedTimerDays = timerInterval.trim().toIntOrNull()?.takeIf { it > 0 }
                    val userPickedPhoto = photoVal.isNotBlank()
                    val basePerson = PersonEntity(
                        name = name.trim(),
                        birthdayIso = normalizeDateInputToIso(bday).ifBlank { null },
                        hasNoOwnPhone = noPhone,
                        phone = phone.trim(),
                        email = email.trim(),
                        notes = notes.trim(),
                        timerEnabled = parsedTimerDays != null,
                        timerInterval = parsedTimerDays ?: 14,
                        timerUnit = TimerUnit.DAYS.name,
                        lastContactedIso = LocalDate.now().toString(),
                        photoBase64 = photoVal
                    )
                    val extrasSnapshot = extraInfos.toList()
                    var deviceCid: String? = null
                    val hasWrite = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.WRITE_CONTACTS
                    ) == PackageManager.PERMISSION_GRANTED

                    if (saveInDeviceContacts && hasWrite) {
                        deviceCid = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            syncRepo.saveOrUpdateDeviceContact(
                                contentResolver = context.contentResolver,
                                person = basePerson,
                                extraInfos = extrasSnapshot,
                                photoSyncMode = if (userPickedPhoto) PhotoSyncMode.UPDATE_OR_CLEAR else PhotoSyncMode.KEEP_DEVICE_PHOTO
                            )
                        }
                        syncStatus = "Kontakt in App & Handykontakten gespeichert"
                    }
                    val newId = db.upsertPerson(
                        basePerson.copy(importedFromDeviceContactId = deviceCid)
                    )
                    syncRepo.ensureDefaultPhotosForAllPersons()
                    if (saveInDeviceContacts && !hasWrite) {
                        pendingAfterContactsPermission = {
                            scope.launch {
                                val createdCid = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    syncRepo.saveOrUpdateDeviceContact(
                                        contentResolver = context.contentResolver,
                                        person = basePerson,
                                        extraInfos = extrasSnapshot,
                                        photoSyncMode = if (userPickedPhoto) PhotoSyncMode.UPDATE_OR_CLEAR else PhotoSyncMode.KEEP_DEVICE_PHOTO
                                    )
                                }
                                if (!createdCid.isNullOrBlank()) {
                                    val currentSaved = db.getAllPersonsOnce().find { it.id == newId }
                                    if (currentSaved != null) {
                                        db.updatePerson(currentSaved.copy(importedFromDeviceContactId = createdCid))
                                    }
                                    syncStatus = "Kontakt in App & Handykontakten gespeichert"
                                }
                            }
                        }
                        contactPermissionLauncher.launch(
                            arrayOf(
                                Manifest.permission.READ_CONTACTS,
                                Manifest.permission.WRITE_CONTACTS
                            )
                        )
                    }
                    for ((lbl, targetId) in pendingCreateRelations) {
                        if (targetId > 0L && lbl.isNotBlank()) {
                            addBidirectionalRelation(newId, targetId, lbl)
                        }
                    }
                    val serializedExtras = extrasSnapshot
                        .map { sanitizeSingleLineExtraText(it.first) to sanitizeSingleLineExtraText(it.second) }
                        .filter { it.first.isNotBlank() || it.second.isNotBlank() }
                        .joinToString("\n") { "${it.first}\t${it.second}" }
                    prefs.edit().putString("extra_infos_$newId", serializedExtras).apply()
                    selectedTreeRootId = newId
                    showCreateDialog = false
                }
            }
        }

        Dialog(
            onDismissRequest = { showCreateDialog = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth(0.94f)
                    .widthIn(max = 435.dp)
                    .background(CardSlate, RoundedCornerShape(18.dp))
                    .border(1.5.dp, BorderSlate, RoundedCornerShape(18.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Fixierte Kopfzeile oben (kein Scrollen nötig zum Bestätigen)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .background(AccentSteel.copy(alpha = 0.16f), RoundedCornerShape(8.dp))
                                .border(1.dp, AccentSteel.copy(alpha = 0.45f), RoundedCornerShape(8.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("✨", fontSize = 13.sp, style = CenteredPillTextStyle)
                        }
                        Text(
                            "Kontakt anlegen",
                            color = TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CompactButton("✕") { showCreateDialog = false }
                        PrimaryActionButton("✓ Speichern") { saveNewContact() }
                    }
                }
                HorizontalDivider(color = BorderSlate)

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ContactHeroBanner(
                        displayName = name,
                        placeholderTitle = "Neuer Kontakt",
                        birthdayText = formatIsoToDdMmYyyy(normalizeDateInputToIso(bday)).ifBlank { bday.trim() },
                        photoBase64 = photoVal,
                        onPickPhoto = { createPhotoPickerLauncher.launch("image/*") },
                        onRemovePhoto = { photoVal = "" }
                    )

                    ContactFormSectionCard(
                        icon = "👤",
                        title = "Persönliche Daten"
                    ) {
                        FirstAndLastNameFields(
                            firstName = firstName,
                            onFirstNameChange = { firstName = it },
                            lastName = lastName,
                            onLastNameChange = { lastName = it }
                        )
                        DateInputWithCalendar(
                            value = bday,
                            onValueChange = { bday = it },
                            label = "Geburtsdatum (TT.MM. / TT.MM.JJJJ)",
                            placeholder = "z. B. 14.05. oder 14.05.1985",
                            allowWithoutYear = true
                        )
                    }

                    ContactFormSectionCard(
                        icon = "📞",
                        title = "Erreichbarkeit & Notizen",
                        badge = extraInfos.size.takeIf { it > 0 }?.let { "+$it" }
                    ) {
                        StyledContactTextField(
                            value = phone,
                            onValueChange = { phone = it },
                            label = "Telefon",
                            leadingSymbol = "📞",
                            placeholder = "+49 170 ..."
                        )
                        StyledContactTextField(
                            value = email,
                            onValueChange = { email = it },
                            label = "E-Mail-Adresse",
                            leadingSymbol = "✉️",
                            placeholder = "name@beispiel.de"
                        )
                        StyledContactTextField(
                            value = timerInterval,
                            onValueChange = { timerInterval = it },
                            label = "Melde-Timer (Tage)",
                            leadingSymbol = "⏱️",
                            placeholder = "Optional (leer = kein Timer)"
                        )
                        StyledContactTextField(
                            value = notes,
                            onValueChange = { notes = it },
                            label = "Notiz",
                            leadingSymbol = "📝",
                            placeholder = "Geschenkideen, Beruf, Hinweise ..."
                        )

                        // Zusätzliche Informationszeilen (immer einzeilig ohne Textumbruch)
                        extraInfos.forEachIndexed { idx, (infoLabel, infoValue) ->
                            SingleLineExtraInfoRow(
                                infoLabel = infoLabel,
                                infoValue = infoValue,
                                onLabelChange = { newL ->
                                    extraInfos = extraInfos.toMutableList().also { it[idx] = newL to infoValue }
                                },
                                onValueChange = { newV ->
                                    extraInfos = extraInfos.toMutableList().also { it[idx] = infoLabel to newV }
                                },
                                onDeleteClick = {
                                    pendingConfirmMessage = "Zusätzliche Info-Zeile wirklich löschen?"
                                    pendingConfirmAction = {
                                        extraInfos = extraInfos.filterIndexed { i, _ -> i != idx }
                                    }
                                }
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Start
                        ) {
                            CompactButton("+ Feld") {
                                val defaultLabel = if (extraInfos.isEmpty()) "2. Telefon" else "Adresse / Info"
                                extraInfos = extraInfos + (defaultLabel to "")
                            }
                        }
                    }

                    ContactFormSectionCard(
                        icon = "⚙️",
                        title = "Kontakt-Optionen"
                    ) {
                        ContactOptionToggleRow(
                            icon = "📱",
                            title = "In Handykontakten speichern",
                            subtitle = "Synchronisiert Name, Nummer, Foto & Infos mit dem Telefonbuch",
                            checked = saveInDeviceContacts,
                            onCheckedChange = { saveInDeviceContacts = it }
                        )
                        ContactOptionToggleRow(
                            icon = "📵",
                            title = "Keine eigene Nummer",
                            subtitle = "Nachrichten gehen über verknüpfte Eltern / Partner",
                            checked = noPhone,
                            onCheckedChange = { noPhone = it }
                        )
                    }

                    if (treeEnabled && persons.isNotEmpty()) {
                        val filledCreateRelCount = pendingCreateRelations.count { it.second > 0L }
                        ContactFormSectionCard(
                            icon = "🌳",
                            title = "Beziehungen",
                            badge = filledCreateRelCount.takeIf { it > 0 }?.toString(),
                            onHeaderClick = { createRelExpanded = !createRelExpanded },
                            trailingHeader = {
                                Box(
                                    modifier = Modifier
                                        .background(CardSlate, RoundedCornerShape(7.dp))
                                        .border(1.dp, BorderSlate, RoundedCornerShape(7.dp))
                                        .padding(horizontal = 8.dp, vertical = 3.dp)
                                ) {
                                    Text(
                                        if (createRelExpanded) "▼ Einklappen" else "▶ Ausklappen",
                                        color = AccentSteel,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        ) {
                            if (createRelExpanded) {
                                MultiRelationDraftEditor(
                                    draftRows = pendingCreateRelations,
                                    onDraftRowsChange = { pendingCreateRelations = it },
                                    candidatePersons = persons
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = BorderSlate)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CompactButton("Abbrechen") { showCreateDialog = false }
                    PrimaryActionButton("✓ Speichern") { saveNewContact() }
                }
            }
        }
    }

    // Dialog: Kontakt-Details (wird geöffnet durch Antippen des Namens in der Übersicht)
    detailPerson?.let { dp ->
        val prefs = remember { context.getSharedPreferences("remember_me_prefs", android.content.Context.MODE_PRIVATE) }
        val initialSplitName = remember(dp) { splitFullNameIntoFirstAndLast(dp.name) }
        var firstNameVal by remember(dp) { mutableStateOf(initialSplitName.first) }
        var lastNameVal by remember(dp) { mutableStateOf(initialSplitName.second) }
        val nameVal = combineFirstAndLastName(firstNameVal, lastNameVal)
        var bdayVal by remember(dp) { mutableStateOf(formatIsoToDdMmYyyy(dp.birthdayIso)) }
        var phoneVal by remember(dp) { mutableStateOf(dp.phone) }
        var noPhoneVal by remember(dp) { mutableStateOf(dp.hasNoOwnPhone) }
        var saveInDeviceVal by remember(dp) {
            mutableStateOf(!prefs.getBoolean("device_sync_disabled_${dp.id}", false))
        }
        var isHiddenVal by remember(dp, hiddenPersonIds) { mutableStateOf(dp.isHidden || hiddenPersonIds.contains(dp.id)) }
        var emailVal by remember(dp) { mutableStateOf(dp.email) }
        var notesVal by remember(dp) { mutableStateOf(dp.notes) }
        var photoVal by remember(dp) { mutableStateOf(dp.photoBase64) }
        var photoModifiedByUser by remember(dp.id) { mutableStateOf(false) }
        val detailPhotoPickerLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.GetContent()
        ) { uri ->
            if (uri != null) {
                val encoded = encodeUriToBase64Jpeg(context, uri)
                if (encoded.isNotBlank()) {
                    photoVal = encoded
                    photoModifiedByUser = true
                }
            }
        }
        var extraInfos by remember(dp) {
            val raw = prefs.getString("extra_infos_${dp.id}", "").orEmpty()
            mutableStateOf(parseExtraInfosPref(raw))
        }
        var deviceDetailsLoaded by remember(dp.id) {
            mutableStateOf(dp.importedFromDeviceContactId.isNullOrBlank())
        }

        fun mergeDeviceDetailsIntoFields(
            details: DeviceContactFullDetails,
            currentPhone: String,
            currentEmail: String,
            currentNotes: String,
            currentExtras: List<Pair<String, String>>
        ): Pair<List<Pair<String, String>>, String> {
            val existingPhoneKeys = buildSet {
                val pk = ContactDeduplicator.canonicalPhoneKey(currentPhone)
                if (pk.isNotBlank()) add(pk)
                currentExtras.forEach { (_, v) ->
                    if (ContactDeduplicator.isPhoneLike(v)) {
                        val k = ContactDeduplicator.canonicalPhoneKey(v)
                        if (k.isNotBlank()) add(k)
                    }
                }
            }.toMutableSet()

            val existingEmailKeys = buildSet {
                val ek = ContactDeduplicator.canonicalEmailKey(currentEmail)
                if (ek.isNotBlank()) add(ek)
                currentExtras.forEach { (_, v) ->
                    if (ContactDeduplicator.isEmailLike(v)) {
                        val k = ContactDeduplicator.canonicalEmailKey(v)
                        if (k.isNotBlank()) add(k)
                    }
                }
            }.toMutableSet()

            val existingAddrKeys = buildSet {
                currentExtras.forEach { (l, v) ->
                    if (ContactDeduplicator.isAddressLabel(l)) {
                        val k = ContactDeduplicator.canonicalTextKey(v)
                        if (k.isNotBlank()) add(k)
                    }
                }
            }.toMutableSet()

            val mergedExtras = currentExtras.toMutableList()
            details.phones.forEach { (lbl, num) ->
                val k = ContactDeduplicator.canonicalPhoneKey(num)
                if (k.isNotBlank() && existingPhoneKeys.add(k)) {
                    val niceLbl = if (lbl.equals("Telefon", ignoreCase = true)) "2. Telefon" else lbl
                    mergedExtras.add(niceLbl to num)
                }
            }
            details.emails.forEach { (lbl, mail) ->
                val k = ContactDeduplicator.canonicalEmailKey(mail)
                if (k.isNotBlank() && existingEmailKeys.add(k)) {
                    val niceLbl = if (lbl.equals("E-Mail", ignoreCase = true)) "2. E-Mail" else lbl
                    mergedExtras.add(niceLbl to mail)
                }
            }
            details.addresses.forEach { (lbl, addr) ->
                val k = ContactDeduplicator.canonicalTextKey(addr)
                if (k.isNotBlank() && existingAddrKeys.add(k)) {
                    mergedExtras.add(lbl.ifBlank { "Adresse" } to addr)
                }
            }
            val mergedNotes = if (currentNotes.isBlank() && details.notes.isNotEmpty()) {
                ContactDeduplicator.deduplicateNotes(
                    rawNotes = details.notes,
                    seenPhoneKeys = existingPhoneKeys,
                    seenEmailKeys = existingEmailKeys,
                    seenAddressKeys = existingAddrKeys
                )
            } else {
                currentNotes
            }
            return mergedExtras to mergedNotes
        }

        LaunchedEffect(dp.id) {
            val cid = dp.importedFromDeviceContactId?.takeIf { it.isNotBlank() }
            if (cid == null || !saveInDeviceVal) {
                deviceDetailsLoaded = true
                return@LaunchedEffect
            }
            val hasRead = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_CONTACTS
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasRead) {
                deviceDetailsLoaded = true
                return@LaunchedEffect
            }
            val details = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                syncRepo.readDeviceContactFullDetails(context.contentResolver, cid)
            }
            val (mergedExtras, mergedNotes) = mergeDeviceDetailsIntoFields(
                details = details,
                currentPhone = phoneVal,
                currentEmail = emailVal,
                currentNotes = notesVal,
                currentExtras = extraInfos
            )
            if (mergedExtras != extraInfos) {
                extraInfos = mergedExtras
            }
            if (notesVal.isBlank() && mergedNotes.isNotBlank()) {
                notesVal = mergedNotes
            }
            deviceDetailsLoaded = true
        }

        var newEvTitle by remember { mutableStateOf("") }
        var newEvCount by remember { mutableStateOf("1") }
        var newEvUnit by remember { mutableStateOf("DAYS") }
        var newEvRepeatChecked by remember { mutableStateOf(false) }
        var evUnitDropdownExpanded by remember { mutableStateOf(false) }

        // Neue Beziehungen (auch mehrere gleichzeitig: z. B. Kind von ... & Bruder von ...)
        val otherPersons = remember(persons, dp.id) { persons.filter { it.id != dp.id }.sortedByLastName() }
        var pendingDetailRelations by remember(dp) { mutableStateOf(listOf("Kind von" to -1L)) }

        val currentRelations = relations
            .filter { it.fromPersonId == dp.id }
            .mapNotNull { rel -> persons.find { it.id == rel.toPersonId }?.let { rel to it } }
        val currentReminders = specialEvents.filter { it.personId == dp.id }
        var detailRelExpanded by remember(dp) { mutableStateOf(false) }

        fun saveDetailChanges() {
            scope.launch {
                var finalExtras = extraInfos
                var finalNotes = notesVal.trim()
                val existingCid = dp.importedFromDeviceContactId?.takeIf { it.isNotBlank() }
                if (!deviceDetailsLoaded && existingCid != null && saveInDeviceVal) {
                    val hasRead = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.READ_CONTACTS
                    ) == PackageManager.PERMISSION_GRANTED
                    if (hasRead) {
                        val details = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            syncRepo.readDeviceContactFullDetails(context.contentResolver, existingCid)
                        }
                        val (mExt, mNot) = mergeDeviceDetailsIntoFields(
                            details = details,
                            currentPhone = phoneVal,
                            currentEmail = emailVal,
                            currentNotes = finalNotes,
                            currentExtras = finalExtras
                        )
                        finalExtras = mExt
                        finalNotes = mNot
                    }
                }

                val photoMode = if (photoModifiedByUser) {
                    PhotoSyncMode.UPDATE_OR_CLEAR
                } else {
                    PhotoSyncMode.KEEP_DEVICE_PHOTO
                }
                var updated = dp.copy(
                    name = nameVal.trim().ifBlank { dp.name },
                    birthdayIso = normalizeDateInputToIso(bdayVal).ifBlank { null },
                    phone = phoneVal.trim(),
                    hasNoOwnPhone = noPhoneVal,
                    email = emailVal.trim(),
                    notes = finalNotes,
                    isHidden = isHiddenVal,
                    photoBase64 = photoVal
                )
                val prevNameSnapshot = dp.name
                val prevPhoneSnapshot = dp.phone
                val extrasSnapshot = finalExtras.toList()

                if (saveInDeviceVal) {
                    val hasWrite = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.WRITE_CONTACTS
                    ) == PackageManager.PERMISSION_GRANTED
                    if (hasWrite) {
                        val cid = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            syncRepo.saveOrUpdateDeviceContact(
                                contentResolver = context.contentResolver,
                                person = updated,
                                extraInfos = extrasSnapshot,
                                photoSyncMode = photoMode,
                                previousNameForLookup = prevNameSnapshot,
                                previousPhoneForLookup = prevPhoneSnapshot
                            )
                        }
                        if (!cid.isNullOrBlank()) {
                            updated = updated.copy(importedFromDeviceContactId = cid)
                        }
                        syncStatus = "Kontakt in App & am Handy aktualisiert"
                    } else {
                        val updatedSnapshot = updated
                        pendingAfterContactsPermission = {
                            scope.launch {
                                val cid = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    syncRepo.saveOrUpdateDeviceContact(
                                        contentResolver = context.contentResolver,
                                        person = updatedSnapshot,
                                        extraInfos = extrasSnapshot,
                                        photoSyncMode = photoMode,
                                        previousNameForLookup = prevNameSnapshot,
                                        previousPhoneForLookup = prevPhoneSnapshot
                                    )
                                }
                                if (!cid.isNullOrBlank()) {
                                    val latest = db.getAllPersonsOnce().find { it.id == dp.id }
                                    if (latest != null) {
                                        db.updatePerson(latest.copy(importedFromDeviceContactId = cid))
                                    }
                                }
                                syncStatus = "Kontakt in App & am Handy aktualisiert"
                            }
                        }
                        contactPermissionLauncher.launch(
                            arrayOf(
                                Manifest.permission.READ_CONTACTS,
                                Manifest.permission.WRITE_CONTACTS
                            )
                        )
                    }
                }
                db.updatePerson(updated)
                if (photoVal.isBlank()) {
                    syncRepo.ensureDefaultPhotosForAllPersons()
                }
                setPersonHidden(dp.id, isHiddenVal)
                for ((lbl, targetId) in pendingDetailRelations) {
                    if (targetId > 0L && lbl.isNotBlank()) {
                        addBidirectionalRelation(dp.id, targetId, lbl)
                    }
                }
                val serializedExtras = serializeExtraInfosPref(extrasSnapshot)
                prefs.edit()
                    .putString("extra_infos_${dp.id}", serializedExtras)
                    .putBoolean("device_sync_disabled_${dp.id}", !saveInDeviceVal)
                    .apply()
                if (newEvTitle.isNotBlank()) {
                    val cCount = newEvCount.toIntOrNull()?.coerceAtLeast(1) ?: 1
                    val nextDateIso = addIntervalToIsoDate(LocalDate.now(), cCount, newEvUnit).toString()
                    val targetDateSpec = if (newEvRepeatChecked) {
                        "REPEAT:$cCount:$newEvUnit:$nextDateIso"
                    } else {
                        nextDateIso
                    }
                    db.insertSpecialEvent(
                        SpecialEventEntity(
                            personId = dp.id,
                            title = newEvTitle.trim(),
                            dateIso = targetDateSpec,
                            leadDays = 1
                        )
                    )
                }
                RememberMeWidgetUpdater.updateAllAsync(context)
                detailPerson = null
            }
        }

        Dialog(
            onDismissRequest = { detailPerson = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth(0.94f)
                    .widthIn(max = 435.dp)
                    .background(CardSlate, RoundedCornerShape(18.dp))
                    .border(1.5.dp, BorderSlate, RoundedCornerShape(18.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Fixierte Leiste oben im Dialog (kein Scrollen nötig zum Bestätigen)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .background(AccentSteel.copy(alpha = 0.16f), RoundedCornerShape(8.dp))
                                .border(1.dp, AccentSteel.copy(alpha = 0.45f), RoundedCornerShape(8.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("🪪", fontSize = 13.sp, style = CenteredPillTextStyle)
                        }
                        Text(
                            "Kontakt bearbeiten",
                            color = TextPrimary,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.horizontalScroll(rememberScrollState())
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CompactButton("✕") { detailPerson = null }
                        PrimaryActionButton("✓ Speichern") { saveDetailChanges() }
                    }
                }
                HorizontalDivider(color = BorderSlate)

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ContactHeroBanner(
                        displayName = nameVal.ifBlank { dp.name },
                        placeholderTitle = dp.name,
                        birthdayText = formatIsoToDdMmYyyy(normalizeDateInputToIso(bdayVal)).ifBlank { bdayVal.trim() },
                        photoBase64 = photoVal,
                        onPickPhoto = { detailPhotoPickerLauncher.launch("image/*") },
                        onRemovePhoto = {
                            photoVal = ""
                            photoModifiedByUser = true
                        },
                        extraActionRow = {
                            val isDpBdayToday = BirthdayCongratulationTracker.isOngoingBirthday(dp.birthdayIso)
                            val dpCongratRec = congratulatedRecords[dp.id]?.takeIf { isDpBdayToday && it.year == LocalDate.now().year }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val msgBtnLabel = when {
                                    isDpBdayToday && dpCongratRec != null -> "✅ Gratuliert (${dpCongratRec.channel})"
                                    isDpBdayToday -> "🎂 Gratulieren"
                                    else -> "💬 Nachricht"
                                }
                                if (isDpBdayToday && dpCongratRec == null) {
                                    PrimaryActionButton(msgBtnLabel) {
                                        val resolved = ContactResolver.resolveTarget(dp, currentRelations)
                                        popupReason = "🎂 Geburtstag"
                                        quickMessageText = pickRandomBirthdayGreeting(extractFirstName(resolved.targetPersonName), false)
                                        detailPerson = null
                                        popupPerson = dp
                                    }
                                } else {
                                    CompactButton(msgBtnLabel) {
                                        val resolved = ContactResolver.resolveTarget(dp, currentRelations)
                                        popupReason = if (isDpBdayToday) "🎂 Geburtstag" else "Nachricht"
                                        quickMessageText = pickRandomBirthdayGreeting(extractFirstName(resolved.targetPersonName), false)
                                        detailPerson = null
                                        popupPerson = dp
                                    }
                                }
                                if (persons.size >= 2) {
                                    CompactButton("🔗 Duplikat") {
                                        mergeInitialPersonIds = listOf(dp.id)
                                        detailPerson = null
                                        showMergeContactsDialog = true
                                    }
                                }
                                if (treeEnabled) {
                                    CompactButton("🌳 Baum") {
                                        selectedTreeRootId = dp.id
                                        detailPerson = null
                                        activeTab = "Stammbaum"
                                    }
                                }
                            }
                        }
                    )

                    ContactFormSectionCard(
                        icon = "👤",
                        title = "Persönliche Daten"
                    ) {
                        FirstAndLastNameFields(
                            firstName = firstNameVal,
                            onFirstNameChange = { firstNameVal = it },
                            lastName = lastNameVal,
                            onLastNameChange = { lastNameVal = it }
                        )
                        DateInputWithCalendar(
                            value = bdayVal,
                            onValueChange = { bdayVal = it },
                            label = "Geburtsdatum (TT.MM. / TT.MM.JJJJ)",
                            placeholder = "z. B. 14.05. oder 14.05.1985",
                            allowWithoutYear = true
                        )
                    }

                    ContactFormSectionCard(
                        icon = "📞",
                        title = "Erreichbarkeit & Notizen",
                        badge = extraInfos.size.takeIf { it > 0 }?.let { "+$it" }
                    ) {
                        StyledContactTextField(
                            value = phoneVal,
                            onValueChange = { phoneVal = it },
                            label = "Telefon",
                            leadingSymbol = "📞",
                            placeholder = "+49 170 ..."
                        )
                        StyledContactTextField(
                            value = emailVal,
                            onValueChange = { emailVal = it },
                            label = "E-Mail-Adresse",
                            leadingSymbol = "✉️",
                            placeholder = "name@beispiel.de"
                        )
                        StyledContactTextField(
                            value = notesVal,
                            onValueChange = { notesVal = it },
                            label = "Notiz",
                            leadingSymbol = "📝",
                            placeholder = "Geschenkideen, Beruf, Hinweise ..."
                        )

                        // Zusätzliche Informationszeilen (immer einzeilig ohne Textumbruch)
                        extraInfos.forEachIndexed { idx, (infoLabel, infoValue) ->
                            SingleLineExtraInfoRow(
                                infoLabel = infoLabel,
                                infoValue = infoValue,
                                onLabelChange = { newL ->
                                    extraInfos = extraInfos.toMutableList().also { it[idx] = newL to infoValue }
                                },
                                onValueChange = { newV ->
                                    extraInfos = extraInfos.toMutableList().also { it[idx] = infoLabel to newV }
                                },
                                onDeleteClick = {
                                    pendingConfirmMessage = "Zusätzliche Info-Zeile wirklich löschen?"
                                    pendingConfirmAction = {
                                        extraInfos = extraInfos.filterIndexed { i, _ -> i != idx }
                                    }
                                }
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Start
                        ) {
                            CompactButton("+ Feld") {
                                val defaultLabel = if (extraInfos.isEmpty()) "2. Telefon" else "Adresse / Info"
                                extraInfos = extraInfos + (defaultLabel to "")
                            }
                        }
                    }

                    ContactFormSectionCard(
                        icon = "⚙️",
                        title = "Kontakt-Optionen"
                    ) {
                        ContactOptionToggleRow(
                            icon = "📱",
                            title = "In Handykontakten speichern",
                            subtitle = "Synchronisiert Änderungen direkt mit dem Telefonbuch",
                            checked = saveInDeviceVal,
                            onCheckedChange = { saveInDeviceVal = it }
                        )
                        ContactOptionToggleRow(
                            icon = "📵",
                            title = "Keine eigene Nummer",
                            subtitle = "Nachrichten laufen über verknüpfte Eltern / Partner",
                            checked = noPhoneVal,
                            onCheckedChange = { noPhoneVal = it }
                        )
                        ContactOptionToggleRow(
                            icon = "🙈",
                            title = "Kontakt ausblenden",
                            subtitle = "Aus Übersicht ausblenden (unter Optionen jederzeit reaktivierbar)",
                            checked = isHiddenVal,
                            onCheckedChange = {
                                isHiddenVal = it
                                setPersonHidden(dp.id, it)
                                if (it) {
                                    detailPerson = null
                                }
                            }
                        )
                    }

                    // Abschnitt: Beziehungen für Stammbaum (standardmäßig eingeklappt)
                    if (treeEnabled) {
                        val queuedRelCount = pendingDetailRelations.count { it.second > 0L }
                        ContactFormSectionCard(
                            icon = "🌳",
                            title = "Beziehungen",
                            badge = if (queuedRelCount > 0) "${currentRelations.size} (+$queuedRelCount)" else "${currentRelations.size}",
                            onHeaderClick = { detailRelExpanded = !detailRelExpanded },
                            trailingHeader = {
                                Box(
                                    modifier = Modifier
                                        .background(CardSlate, RoundedCornerShape(7.dp))
                                        .border(1.dp, BorderSlate, RoundedCornerShape(7.dp))
                                        .padding(horizontal = 8.dp, vertical = 3.dp)
                                ) {
                                    Text(
                                        if (detailRelExpanded) "▼ Einklappen" else "▶ Ausklappen",
                                        color = AccentSteel,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        ) {
                            if (detailRelExpanded) {
                                if (currentRelations.isEmpty()) {
                                    Text("Noch keine Beziehungen verknüpft.", color = TextMuted, fontSize = 11.sp)
                                } else {
                                    Text(
                                        "Bestehende Verknüpfungen (${currentRelations.size}):",
                                        color = TextSecondary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                    currentRelations.sortedWith { a, b -> LastNamePersonComparator.compare(a.second, b.second) }.forEach { (rel, targetPerson) ->
                                        var editRowExpanded by remember(rel.id) { mutableStateOf(false) }
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .background(CardSlate, RoundedCornerShape(8.dp))
                                                .border(1.dp, BorderSlate, RoundedCornerShape(8.dp))
                                                .padding(horizontal = 10.dp, vertical = 7.dp),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                "🔗 ${rel.relationLabel} ${formatLastNameFirst(targetPerson.name)}",
                                                color = TextPrimary,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .horizontalScroll(rememberScrollState())
                                            )
                                            Box {
                                                Box(
                                                    modifier = Modifier
                                                        .size(24.dp)
                                                        .background(AccentSteel.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
                                                        .border(1.dp, AccentSteel.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
                                                        .clip(RoundedCornerShape(6.dp))
                                                        .clickable { editRowExpanded = true },
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Text("✏️", fontSize = 10.5.sp, style = CenteredPillTextStyle, maxLines = 1, softWrap = false)
                                                }
                                                DropdownMenu(
                                                    expanded = editRowExpanded,
                                                    onDismissRequest = { editRowExpanded = false },
                                                    modifier = Modifier.background(CardSlate)
                                                ) {
                                                    Column(modifier = Modifier.width(260.dp)) {
                                                        Text(
                                                            "Beziehung zu ${targetPerson.name} ändern:",
                                                            color = AccentSteel,
                                                            fontSize = 11.5.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            maxLines = 1,
                                                            softWrap = false,
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .background(BgSlate)
                                                                .padding(horizontal = 10.dp, vertical = 7.dp)
                                                        )
                                                        HorizontalDivider(color = BorderSlate)
                                                        Column(
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .heightIn(max = 210.dp)
                                                                .verticalScroll(rememberScrollState())
                                                        ) {
                                                            RELATION_PRESETS.forEach { preset ->
                                                                DropdownMenuItem(
                                                                    text = {
                                                                        Text(
                                                                            preset,
                                                                            color = if (preset.equals(rel.relationLabel, ignoreCase = true)) AccentSteel else TextPrimary,
                                                                            fontSize = 13.sp,
                                                                            fontWeight = if (preset.equals(rel.relationLabel, ignoreCase = true)) FontWeight.Bold else FontWeight.Normal,
                                                                            maxLines = 1,
                                                                            softWrap = false
                                                                        )
                                                                    },
                                                                    onClick = {
                                                                        editRowExpanded = false
                                                                        scope.launch {
                                                                            replaceBidirectionalRelation(
                                                                                oldPersonAId = dp.id,
                                                                                oldPersonBId = targetPerson.id,
                                                                                newFromId = dp.id,
                                                                                newToId = targetPerson.id,
                                                                                newLabel = preset
                                                                            )
                                                                        }
                                                                    }
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .size(24.dp)
                                                    .background(PartnerRose.copy(alpha = 0.12f), RoundedCornerShape(6.dp))
                                                    .border(1.dp, PartnerRose.copy(alpha = 0.4f), RoundedCornerShape(6.dp))
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .clickable {
                                                        pendingConfirmMessage = "Beziehung „${rel.relationLabel} ${targetPerson.name}\" wirklich löschen?"
                                                        pendingConfirmAction = {
                                                            scope.launch {
                                                                deleteBidirectionalRelationPair(dp.id, targetPerson.id, rel)
                                                            }
                                                        }
                                                    },
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text("✕", color = PartnerRose, fontSize = 11.sp, fontWeight = FontWeight.Bold, style = CenteredPillTextStyle)
                                            }
                                        }
                                    }
                                }

                                if (otherPersons.isNotEmpty()) {
                                    HorizontalDivider(color = BorderSlate.copy(alpha = 0.6f))
                                    MultiRelationDraftEditor(
                                        draftRows = pendingDetailRelations,
                                        onDraftRowsChange = { pendingDetailRelations = it },
                                        candidatePersons = otherPersons,
                                        onSaveAllNow = {
                                            val toCommit = pendingDetailRelations.filter { it.second > 0L && it.first.isNotBlank() }
                                            if (toCommit.isNotEmpty()) {
                                                scope.launch {
                                                    for ((lbl, tid) in toCommit) {
                                                        addBidirectionalRelation(dp.id, tid, lbl)
                                                    }
                                                    pendingDetailRelations = listOf("Kind von" to -1L)
                                                }
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }

                    // Abschnitt: Erinnerungen
                    ContactFormSectionCard(
                        icon = "🔔",
                        title = "Erinnerungen & Termine",
                        badge = currentReminders.size.takeIf { it > 0 }?.toString()
                    ) {
                        currentReminders.forEach { ev ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(CardSlate, RoundedCornerShape(8.dp))
                                    .border(1.dp, BorderSlate, RoundedCornerShape(8.dp))
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "📅 ${ev.title} (${formatIsoToDdMmYyyy(ev.dateIso)})",
                                    color = TextPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier
                                        .weight(1f)
                                        .horizontalScroll(rememberScrollState())
                                )
                                Box(
                                    modifier = Modifier
                                        .size(24.dp)
                                        .background(PartnerRose.copy(alpha = 0.12f), RoundedCornerShape(6.dp))
                                        .border(1.dp, PartnerRose.copy(alpha = 0.4f), RoundedCornerShape(6.dp))
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable {
                                            pendingConfirmMessage = "Erinnerung „${ev.title}\" wirklich löschen?"
                                            pendingConfirmAction = {
                                                scope.launch { db.deleteSpecialEvent(ev) }
                                            }
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("✕", color = PartnerRose, fontSize = 11.sp, fontWeight = FontWeight.Bold, style = CenteredPillTextStyle)
                                }
                            }
                        }

                        StyledContactTextField(
                            value = newEvTitle,
                            onValueChange = { newEvTitle = it },
                            label = "Neue Erinnerung",
                            leadingSymbol = "🔔",
                            placeholder = "z. B. Anrufen, Arzttermin, Jubiläum ..."
                        )

                        val parsedEvCount = newEvCount.toIntOrNull()?.coerceAtLeast(1) ?: 1
                        val calculatedNextEvDateIso = addIntervalToIsoDate(LocalDate.now(), parsedEvCount, newEvUnit).toString()
                        val calculatedNextEvDateFormatted = formatIsoToDdMmYyyy(calculatedNextEvDateIso)
                        val unitOptions = listOf(
                            "DAYS" to "Tag",
                            "WEEKS" to "Woche",
                            "MONTHS" to "Monat",
                            "YEARS" to "Jahr"
                        )
                        val selectedUnitLabel = unitOptions.find { it.first == newEvUnit }?.second ?: "Tag"

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Bottom
                        ) {
                            OutlinedTextField(
                                value = newEvCount,
                                onValueChange = { newEvCount = it.filter { ch -> ch.isDigit() } },
                                label = { Text("Rhythmus", maxLines = 1, softWrap = false, fontSize = 11.5.sp) },
                                shape = RoundedCornerShape(10.dp),
                                colors = contactFieldColors(),
                                singleLine = true,
                                maxLines = 1,
                                modifier = Modifier.weight(0.9f)
                            )
                            Column(modifier = Modifier.weight(1.1f)) {
                                Text("Einheit", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                Spacer(modifier = Modifier.height(3.dp))
                                Box {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(CardSlate, RoundedCornerShape(10.dp))
                                            .border(1.dp, BorderSlate, RoundedCornerShape(10.dp))
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable { evUnitDropdownExpanded = true }
                                            .padding(horizontal = 12.dp, vertical = 14.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(selectedUnitLabel, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                        Text("▼", color = AccentSteel, fontSize = 11.sp)
                                    }
                                    DropdownMenu(
                                        expanded = evUnitDropdownExpanded,
                                        onDismissRequest = { evUnitDropdownExpanded = false },
                                        modifier = Modifier.background(CardSlate)
                                    ) {
                                        Column(modifier = Modifier.width(210.dp)) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .background(BgSlate)
                                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    "✓ $selectedUnitLabel",
                                                    color = AccentSteel,
                                                    fontSize = 11.5.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                                CompactButton("✓ Bestätigen") {
                                                    evUnitDropdownExpanded = false
                                                }
                                            }
                                            HorizontalDivider(color = BorderSlate)
                                            unitOptions.forEach { (uCode, uLabel) ->
                                                DropdownMenuItem(
                                                    text = {
                                                        Text(
                                                            uLabel,
                                                            color = if (uCode == newEvUnit) AccentSteel else TextPrimary,
                                                            fontSize = 13.sp,
                                                            fontWeight = if (uCode == newEvUnit) FontWeight.Bold else FontWeight.Normal
                                                        )
                                                    },
                                                    onClick = {
                                                        newEvUnit = uCode
                                                        evUnitDropdownExpanded = false
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        ContactOptionToggleRow(
                            icon = "🔁",
                            title = "Regelmäßig wiederholen",
                            checked = newEvRepeatChecked,
                            onCheckedChange = { newEvRepeatChecked = it }
                        )

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(CardSlate, RoundedCornerShape(10.dp))
                                .border(1.dp, if (newEvRepeatChecked) TreeGreen.copy(alpha = 0.55f) else BorderSlate, RoundedCornerShape(10.dp))
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            val suffixText = if (newEvRepeatChecked) {
                                "🔁 Alle ${formatRhythmTextDe(parsedEvCount, newEvUnit)}"
                            } else {
                                "Einmalig"
                            }
                            Text(
                                text = "📅 Nächster Termin: $calculatedNextEvDateFormatted ($suffixText)",
                                color = if (newEvRepeatChecked) TreeGreen else AccentSteel,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.horizontalScroll(rememberScrollState())
                            )
                        }
                    }
                }

                HorizontalDivider(color = BorderSlate)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    DangerActionButton("🗑️ Löschen") {
                        requestDeleteContactEverywhere(dp)
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CompactButton("Schließen") { detailPerson = null }
                        PrimaryActionButton("✓ Speichern") { saveDetailChanges() }
                    }
                }
            }
        }
    }

    // Dialog: Nachricht & Geburtstags-Gratulation über alle Kanäle (inkl. kanalübergreifender Bestätigung am laufenden Geburtstag)
    popupPerson?.let { p ->
        val relPairs = relations
            .filter { it.fromPersonId == p.id }
            .mapNotNull { rel -> persons.find { it.id == rel.toPersonId }?.let { rel to it } }
        val resolved = ContactResolver.resolveTarget(p, relPairs)
        val prefs = remember { context.getSharedPreferences("remember_me_prefs", android.content.Context.MODE_PRIVATE) }
        var enabledExtras by remember {
            mutableStateOf(
                prefs.getStringSet("enabled_extra_messengers", emptySet())?.toList().orEmpty()
            )
        }
        var showAddMessenger by remember { mutableStateOf(false) }
        val availableExtras = listOf("Telegram", "Signal", "Threema", "Messenger", "Instagram", "Viber")
        val isOngoingBday = remember(p.birthdayIso) {
            BirthdayCongratulationTracker.isOngoingBirthday(p.birthdayIso)
        }
        val ongoingCongrats = remember(p.id, p.birthdayIso, congratulatedRecords) {
            if (isOngoingBday) congratulatedRecords[p.id]?.takeIf { it.year == LocalDate.now().year } else null
        }
        var pendingDuplicateChannel by remember(p.id) { mutableStateOf<Pair<String, () -> Unit>?>(null) }

        fun toggleMessenger(name: String) {
            val next = if (enabledExtras.contains(name)) enabledExtras - name else enabledExtras + name
            enabledExtras = next
            prefs.edit().putStringSet("enabled_extra_messengers", next.toSet()).apply()
        }

        fun recordAndRunChannel(channelLabel: String, launchAction: () -> Unit) {
            if (isOngoingBday) {
                BirthdayCongratulationTracker.markCongratulated(context, p.id, channelLabel)
                BirthdayNotificationHelper.cancelBirthdayNotificationForPerson(context, p.id)
                congratsRevision++
                RememberMeWidgetUpdater.updateAllAsync(context)
            }
            scope.launch {
                val finishOneTime = !isOngoingBday && p.timerEnabled && p.timerUnit.equals(TimerUnit.ONCE.name, ignoreCase = true)
                db.updatePerson(
                    p.copy(
                        lastContactedIso = LocalDate.now().toString(),
                        timerEnabled = if (finishOneTime) false else p.timerEnabled
                    )
                )
            }
            launchAction()
        }

        fun dispatchViaChannel(channelLabel: String, launchAction: () -> Unit) {
            if (isOngoingBday && ongoingCongrats != null) {
                pendingDuplicateChannel = channelLabel to {
                    recordAndRunChannel(channelLabel, launchAction)
                }
            } else {
                recordAndRunChannel(channelLabel, launchAction)
            }
        }

        Dialog(onDismissRequest = { popupPerson = null }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CardSlate, RoundedCornerShape(12.dp))
                    .border(
                        1.5.dp,
                        when {
                            isOngoingBday && ongoingCongrats != null -> TreeGreen
                            isOngoingBday -> Color(0xFFF59E0B)
                            else -> BorderSlate
                        },
                        RoundedCornerShape(12.dp)
                    )
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "💬 ${formatLastNameFirst(p.name)}",
                    color = TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    popupReason,
                    color = AccentSteel,
                    fontSize = 12.5.sp,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )

                // Bestätigungs-Leiste am laufenden aktuellen Geburtstag (kanalübergreifend)
                if (isOngoingBday) {
                    if (ongoingCongrats != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(TreeGreen.copy(alpha = 0.14f), RoundedCornerShape(8.dp))
                                .border(1.dp, TreeGreen, RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = "✅ Gratuliert (${ongoingCongrats.channel})",
                                    color = TreeGreen,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                InfoHintIcon(
                                    title = "Bereits gratuliert",
                                    text = "Am laufenden Geburtstag bereits${if (ongoingCongrats.timeHm.isNotBlank()) " um ${ongoingCongrats.timeHm} Uhr" else ""} über ${ongoingCongrats.channel} gratuliert. Beim erneuten Klick auf einen Kanal fragt die App sicherheitshalber nach."
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            CompactButton("↺ Reset") {
                                BirthdayCongratulationTracker.clearCongratulated(context, p.id)
                                congratsRevision++
                                RememberMeWidgetUpdater.updateAllAsync(context)
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Color(0xFFF59E0B).copy(alpha = 0.14f), RoundedCornerShape(8.dp))
                                .border(1.dp, Color(0xFFF59E0B), RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = "🎉 Heute Geburtstag",
                                    color = Color(0xFFD97706),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                                InfoHintIcon(
                                    title = "Gratulations-Bestätigung",
                                    text = "Wird beim Öffnen eines Kanals (WhatsApp, SMS, Anruf, Mail, App, Teilen) oder per Klick auf ‚✓ Gratuliert‘ automatisch für den heutigen Geburtstag bestätigt."
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            CompactButton("✓ Gratuliert") {
                                BirthdayCongratulationTracker.markCongratulated(context, p.id, "Persönlich")
                                BirthdayNotificationHelper.cancelBirthdayNotificationForPerson(context, p.id)
                                congratsRevision++
                                RememberMeWidgetUpdater.updateAllAsync(context)
                                scope.launch {
                                    db.updatePerson(p.copy(lastContactedIso = LocalDate.now().toString()))
                                }
                            }
                        }
                    }
                }

                resolved.warningNotice?.let { warning ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF3B2F1E), RoundedCornerShape(6.dp))
                            .border(1.dp, WarnAmber, RoundedCornerShape(6.dp))
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "↪ Über ${resolved.targetPersonName}",
                            color = Color(0xFFFDE68A),
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        InfoHintIcon(title = "Weiterleitung", text = warning)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            "😂 Grußtext",
                            color = TextSecondary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false
                        )
                        InfoHintIcon(
                            title = "Witzige Geburtstagsgrüße",
                            text = "100 witzige & trockene Geburtstagsgrüße sind hinterlegt. Tippe auf ‚🎲 Spruch‘ zum Neu-Würfeln oder bearbeite die Liste unter ⚙ Optionen → 🎂 Grüße."
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        CompactButton("📋 Kopie") {
                            dispatchViaChannel("Kopiert") {
                                clipboardManager.setText(AnnotatedString(quickMessageText))
                                syncStatus = "Spruch kopiert"
                            }
                        }
                        CompactButton("🎲 Spruch") {
                            quickMessageText = pickRandomBirthdayGreeting(
                                extractFirstName(resolved.targetPersonName),
                                false
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = quickMessageText,
                    onValueChange = { quickMessageText = it },
                    label = { Text("Nachricht / Gruß", fontSize = 11.sp, maxLines = 1, softWrap = false) },
                    modifier = Modifier.fillMaxWidth()
                )

                // Haupt-Kanäle mit Symbolen: WhatsApp, SMS, Anruf, Mail, Teilen
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ChannelButton(channel = "WhatsApp", isPrimary = true) {
                        dispatchViaChannel("WhatsApp") {
                            QuickActionDispatcher.openWhatsApp(context, resolved.phone, quickMessageText)
                        }
                    }
                    ChannelButton(channel = "SMS") {
                        dispatchViaChannel("SMS") {
                            QuickActionDispatcher.openSms(context, resolved.phone, quickMessageText)
                        }
                    }
                    ChannelButton(channel = "Anruf") {
                        dispatchViaChannel("Anruf") {
                            QuickActionDispatcher.startPhoneCall(context, resolved.phone)
                        }
                    }
                    if (resolved.email.isNotBlank()) {
                        ChannelButton(channel = "Mail") {
                            dispatchViaChannel("Mail") {
                                QuickActionDispatcher.openEmail(context, resolved.email, popupReason, quickMessageText)
                            }
                        }
                    }
                    CompactButton("📤 Teilen") {
                        dispatchViaChannel("Teilen") {
                            QuickActionDispatcher.openSystemShare(context, quickMessageText, popupReason)
                        }
                    }
                }

                // Hinzugefügte Messenger + Button "+ App"
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    enabledExtras.forEach { extra ->
                        ChannelButton(channel = extra) {
                            dispatchViaChannel(extra) {
                                QuickActionDispatcher.openExtraMessenger(context, extra, resolved.phone, quickMessageText)
                            }
                        }
                    }
                    CompactButton("+ App") {
                        showAddMessenger = !showAddMessenger
                    }
                }

                if (showAddMessenger) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(BgSlate, RoundedCornerShape(8.dp))
                            .border(1.dp, BorderSlate, RoundedCornerShape(8.dp))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            "Messenger wählen:",
                            color = TextSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(availableExtras) { m ->
                                val active = enabledExtras.contains(m)
                                ChannelButton(
                                    channel = m,
                                    labelOverride = if (active) "✓ $m" else "+ $m",
                                    isPrimary = active
                                ) {
                                    toggleMessenger(m)
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isOngoingBday) {
                        if (ongoingCongrats == null) {
                            PrimaryActionButton("✓ Gratuliert") {
                                BirthdayCongratulationTracker.markCongratulated(context, p.id, "Persönlich")
                                BirthdayNotificationHelper.cancelBirthdayNotificationForPerson(context, p.id)
                                congratsRevision++
                                RememberMeWidgetUpdater.updateAllAsync(context)
                                scope.launch {
                                    db.updatePerson(p.copy(lastContactedIso = LocalDate.now().toString()))
                                    popupPerson = null
                                }
                            }
                        } else {
                            CompactButton("✅ Erledigt") {
                                popupPerson = null
                            }
                        }
                    } else {
                        CompactButton("✓ Gemeldet") {
                            scope.launch {
                                val finishOneTime = p.timerEnabled && p.timerUnit.equals(TimerUnit.ONCE.name, ignoreCase = true)
                                db.updatePerson(
                                    p.copy(
                                        lastContactedIso = LocalDate.now().toString(),
                                        timerEnabled = if (finishOneTime) false else p.timerEnabled
                                    )
                                )
                                popupPerson = null
                            }
                        }
                    }
                    CompactButton("Schließen") { popupPerson = null }
                }
            }
        }

        pendingDuplicateChannel?.let { (nextChannel, proceedAction) ->
            val prevChannel = ongoingCongrats?.channel ?: "App"
            val prevTime = ongoingCongrats?.timeHm?.takeIf { it.isNotBlank() }?.let { " um $it Uhr" }.orEmpty()
            AlertDialog(
                onDismissRequest = { pendingDuplicateChannel = null },
                containerColor = CardSlate,
                title = {
                    Text(
                        "✅ Bereits gratuliert!",
                        color = TreeGreen,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                text = {
                    Text(
                        "Du hast ${formatLastNameFirst(p.name)} zum aktuellen Geburtstag heute bereits gratuliert (über $prevChannel$prevTime).\n\nTrotzdem erneut über $nextChannel öffnen?",
                        color = TextPrimary,
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    )
                },
                dismissButton = {
                    CompactButton("Abbrechen") {
                        pendingDuplicateChannel = null
                    }
                },
                confirmButton = {
                    PrimaryActionButton("✓ Trotzdem") {
                        pendingDuplicateChannel = null
                        proceedAction()
                    }
                }
            )
        }
    }

    // Dialog: Doppelte oder mehrere Kontakte intelligent zusammenführen (ohne doppelte Nummern / Mails / Adressen)
    if (showMergeContactsDialog) {
        val allCandidates = remember(persons) { persons.sortedWith(LastNamePersonComparator) }
        val allDuplicateGroups = remember(persons, dismissedMergePairs) {
            findDuplicateSuggestionGroups(persons, dismissedMergePairs)
        }
        var selectedIds by remember(mergeInitialPersonIds) { mutableStateOf(mergeInitialPersonIds.toSet()) }
        var primaryId by remember(mergeInitialPersonIds) { mutableStateOf(mergeInitialPersonIds.firstOrNull() ?: -1L) }
        var activeMergeTab by remember(mergeInitialPersonIds) {
            mutableStateOf(
                if (mergeInitialPersonIds.isEmpty() && allDuplicateGroups.isNotEmpty()) "suggestions" else "manual"
            )
        }
        val selectedPersons = remember(persons, selectedIds) {
            persons.filter { selectedIds.contains(it.id) }.sortedWith(LastNamePersonComparator)
        }
        LaunchedEffect(selectedIds, selectedPersons) {
            if (selectedPersons.isNotEmpty() && selectedPersons.none { it.id == primaryId }) {
                primaryId = selectedPersons.first().id
            } else if (selectedPersons.isEmpty()) {
                primaryId = -1L
            }
        }
        var customFirstName by remember { mutableStateOf("") }
        var customLastName by remember { mutableStateOf("") }
        val customTargetName = combineFirstAndLastName(customFirstName, customLastName)
        LaunchedEffect(primaryId) {
            val prim = persons.find { it.id == primaryId }
            if (prim != null) {
                val (fn, ln) = splitFullNameIntoFirstAndLast(prim.name)
                customFirstName = fn
                customLastName = ln
            }
        }
        var mergeInDeviceContacts by remember { mutableStateOf(true) }
        var isMerging by remember { mutableStateOf(false) }
        var lastMergedNotice by remember { mutableStateOf("") }
        var deviceDetailsMap by remember { mutableStateOf<Map<String, DeviceContactFullDetails>>(emptyMap()) }

        LaunchedEffect(selectedPersons) {
            val hasRead = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_CONTACTS
            ) == PackageManager.PERMISSION_GRANTED
            if (hasRead && selectedPersons.isNotEmpty()) {
                val missingCids = selectedPersons
                    .mapNotNull { it.importedFromDeviceContactId?.takeIf(String::isNotBlank) }
                    .filter { !deviceDetailsMap.containsKey(it) }
                if (missingCids.isNotEmpty()) {
                    val loaded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        missingCids.associateWith { cid ->
                            syncRepo.readDeviceContactFullDetails(context.contentResolver, cid)
                        }
                    }
                    deviceDetailsMap = deviceDetailsMap + loaded
                }
            }
        }

        val localExtrasMap = remember(selectedPersons) {
            selectedPersons.associate { p ->
                p.id to parseExtraInfosPref(appPrefs.getString("extra_infos_${p.id}", null))
            }
        }
        val preview = remember(selectedPersons, primaryId, customTargetName, localExtrasMap, deviceDetailsMap) {
            if (selectedPersons.size >= 2) {
                buildMergedContactPreview(
                    selectedPersons = selectedPersons,
                    primaryId = primaryId,
                    customName = customTargetName,
                    localExtraInfosByPersonId = localExtrasMap,
                    deviceDetailsByContactId = deviceDetailsMap
                )
            } else {
                null
            }
        }

        val combinedRelationsCount = remember(relations, selectedIds, primaryId) {
            if (selectedIds.size < 2) 0
            else {
                val targetId = if (primaryId > 0) primaryId else selectedIds.first()
                relations
                    .mapNotNull { rel ->
                        val nf = if (selectedIds.contains(rel.fromPersonId)) targetId else rel.fromPersonId
                        val nt = if (selectedIds.contains(rel.toPersonId)) targetId else rel.toPersonId
                        if (nf == nt) null
                        else if (nf == targetId || nt == targetId) "$nf:$nt:${rel.relationLabel.trim().lowercase()}"
                        else null
                    }
                    .distinct()
                    .count { it.startsWith("$targetId:") }
            }
        }
        val combinedRemindersCount = remember(specialEvents, selectedIds) {
            if (selectedIds.size < 2) 0
            else {
                specialEvents
                    .filter { selectedIds.contains(it.personId) }
                    .distinctBy { "${it.title.trim().lowercase()}:${it.dateIso.trim()}" }
                    .size
            }
        }

        fun executeMerge() {
            val currentPreview = preview ?: return
            if (selectedPersons.size < 2 || isMerging) return
            isMerging = true
            scope.launch {
                try {
                    val targetPrimary = currentPreview.primaryPerson
                    val secondaryPersons = selectedPersons.filter { it.id != targetPrimary.id }
                    val secondaryIds = secondaryPersons.map { it.id }.toSet()
                    val allWereHidden = selectedPersons.all { it.isHidden || hiddenPersonIds.contains(it.id) }

                    var mergedEntity = targetPrimary.copy(
                        name = currentPreview.finalName,
                        birthdayIso = currentPreview.birthdayIso,
                        hasNoOwnPhone = currentPreview.hasNoOwnPhone,
                        phone = currentPreview.primaryPhone,
                        email = currentPreview.primaryEmail,
                        notes = currentPreview.notes,
                        timerEnabled = currentPreview.timerEnabled,
                        timerInterval = currentPreview.timerInterval,
                        timerUnit = currentPreview.timerUnit,
                        lastContactedIso = currentPreview.lastContactedIso,
                        isHidden = allWereHidden,
                        photoBase64 = currentPreview.photoBase64
                    )

                    val secondaryDeviceCids = secondaryPersons
                        .mapNotNull { it.importedFromDeviceContactId?.takeIf(String::isNotBlank) }
                        .filter { it != targetPrimary.importedFromDeviceContactId }
                        .toSet()

                    if (secondaryDeviceCids.isNotEmpty()) {
                        val updatedIgnored = mergedAwayDeviceCids + secondaryDeviceCids
                        mergedAwayDeviceCids = updatedIgnored
                        appPrefs.edit().putStringSet("merged_away_device_cids", updatedIgnored).apply()
                    }

                    if (mergeInDeviceContacts) {
                        val hasWrite = ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.WRITE_CONTACTS
                        ) == PackageManager.PERMISSION_GRANTED
                        if (hasWrite) {
                            val hasRealDevicePhoto = deviceDetailsMap.values.any { it.realPhotoBase64.isNotBlank() }
                            val updatedCid = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                val savedCid = syncRepo.saveOrUpdateDeviceContact(
                                    contentResolver = context.contentResolver,
                                    person = mergedEntity,
                                    extraInfos = currentPreview.deduplicatedExtraInfos,
                                    photoSyncMode = if (hasRealDevicePhoto) PhotoSyncMode.UPDATE_OR_CLEAR else PhotoSyncMode.KEEP_DEVICE_PHOTO
                                )
                                secondaryDeviceCids
                                    .filter { it != savedCid && it != mergedEntity.importedFromDeviceContactId }
                                    .forEach { dupCid ->
                                        syncRepo.deleteDeviceContactById(context.contentResolver, dupCid)
                                    }
                                savedCid
                            }
                            if (!updatedCid.isNullOrBlank()) {
                                mergedEntity = mergedEntity.copy(importedFromDeviceContactId = updatedCid)
                            }
                        }
                    }

                    db.updatePerson(mergedEntity)
                    BirthdayCongratulationTracker.mergeRecords(context, targetPrimary.id, secondaryIds)
                    congratsRevision++

                    val prefsEditor = appPrefs.edit()
                    prefsEditor.putString(
                        "extra_infos_${targetPrimary.id}",
                        serializeExtraInfosPref(currentPreview.deduplicatedExtraInfos)
                    )
                    secondaryIds.forEach { secId ->
                        prefsEditor.remove("extra_infos_$secId")
                    }
                    val nextHiddenIds = (hiddenPersonIds - secondaryIds).let {
                        if (allWereHidden) it + targetPrimary.id else it - targetPrimary.id
                    }
                    hiddenPersonIds = nextHiddenIds
                    prefsEditor.putStringSet("hidden_person_ids", nextHiddenIds.map { it.toString() }.toSet())
                    if (dismissedMergePairs.isNotEmpty()) {
                        val remappedDismissed = dismissedMergePairs.mapNotNull { raw ->
                            val parts = raw.split(":")
                            val a = parts.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
                            val b = parts.getOrNull(1)?.toLongOrNull() ?: return@mapNotNull null
                            val na = if (secondaryIds.contains(a)) targetPrimary.id else a
                            val nb = if (secondaryIds.contains(b)) targetPrimary.id else b
                            if (na == nb) null else makeDismissedMergePairKey(na, nb)
                        }.toSet()
                        dismissedMergePairs = remappedDismissed
                        prefsEditor.putStringSet("dismissed_merge_pairs", remappedDismissed)
                    }
                    prefsEditor.apply()

                    // Beziehungen auf Zielkontakt umhängen & deduplizieren
                    val allRels = db.getAllRelationsOnce()
                    val survivingRelKeys = allRels
                        .filter { !secondaryIds.contains(it.fromPersonId) && !secondaryIds.contains(it.toPersonId) }
                        .map { "${it.fromPersonId}:${it.toPersonId}:${it.relationLabel.trim().lowercase()}" }
                        .toMutableSet()

                    allRels
                        .filter { secondaryIds.contains(it.fromPersonId) || secondaryIds.contains(it.toPersonId) }
                        .forEach { oldRel ->
                            db.deleteRelation(oldRel)
                            val nf = if (secondaryIds.contains(oldRel.fromPersonId)) targetPrimary.id else oldRel.fromPersonId
                            val nt = if (secondaryIds.contains(oldRel.toPersonId)) targetPrimary.id else oldRel.toPersonId
                            if (nf != nt) {
                                val key = "$nf:$nt:${oldRel.relationLabel.trim().lowercase()}"
                                if (survivingRelKeys.add(key)) {
                                    db.insertRelation(
                                        oldRel.copy(
                                            id = 0,
                                            fromPersonId = nf,
                                            toPersonId = nt
                                        )
                                    )
                                }
                            }
                        }

                    // Erinnerungen / Sondertermine auf Zielkontakt umhängen & deduplizieren
                    val allEvs = db.getAllSpecialEventsOnce()
                    val survivingEvKeys = allEvs
                        .filter { !secondaryIds.contains(it.personId) }
                        .map { "${it.personId}:${it.title.trim().lowercase()}:${it.dateIso.trim()}" }
                        .toMutableSet()

                    allEvs
                        .filter { secondaryIds.contains(it.personId) }
                        .forEach { oldEv ->
                            db.deleteSpecialEvent(oldEv)
                            val key = "${targetPrimary.id}:${oldEv.title.trim().lowercase()}:${oldEv.dateIso.trim()}"
                            if (survivingEvKeys.add(key)) {
                                db.insertSpecialEvent(
                                    oldEv.copy(
                                        id = 0,
                                        personId = targetPrimary.id
                                    )
                                )
                            }
                        }

                    // Direktnachrichten übernehmen
                    secondaryIds.forEach { secId ->
                        db.reassignMessagesForPerson(secId, targetPrimary.id)
                    }

                    // Wichtel-Verknüpfungen aktualisieren
                    if (wichtelGroups.any { g -> g.participants.any { it.personId != null && secondaryIds.contains(it.personId) } }) {
                        val updatedGroups = wichtelGroups.map { g ->
                            val seenPersonIdsInGroup = mutableSetOf<Long>()
                            val remappedParts = g.participants.mapNotNull { part ->
                                val newPid = if (part.personId != null && secondaryIds.contains(part.personId)) {
                                    targetPrimary.id
                                } else {
                                    part.personId
                                }
                                if (newPid != null && !g.isDrawn && !seenPersonIdsInGroup.add(newPid)) {
                                    null
                                } else {
                                    part.copy(
                                        personId = newPid,
                                        name = if (newPid == targetPrimary.id) mergedEntity.name else part.name,
                                        phone = if (newPid == targetPrimary.id && part.phone.isBlank()) mergedEntity.phone else part.phone
                                    )
                                }
                            }
                            g.copy(participants = remappedParts)
                        }
                        saveWichtelGroups(updatedGroups)
                    }
                    if (wichtelHistory.any { h ->
                            h.pairings.any {
                                (it.giverPersonId != null && secondaryIds.contains(it.giverPersonId)) ||
                                    (it.receiverPersonId != null && secondaryIds.contains(it.receiverPersonId))
                            }
                        }
                    ) {
                        val updatedHistory = wichtelHistory.map { h ->
                            h.copy(
                                pairings = h.pairings.map { pair ->
                                    pair.copy(
                                        giverPersonId = if (pair.giverPersonId != null && secondaryIds.contains(pair.giverPersonId)) targetPrimary.id else pair.giverPersonId,
                                        receiverPersonId = if (pair.receiverPersonId != null && secondaryIds.contains(pair.receiverPersonId)) targetPrimary.id else pair.receiverPersonId
                                    )
                                }
                            )
                        }
                        saveWichtelHistory(updatedHistory)
                    }

                    // Überzählige Einzelkontakte aus lokaler Datenbank entfernen
                    secondaryPersons.forEach { secPerson ->
                        db.deletePerson(secPerson)
                    }

                    val currentRoot = selectedTreeRootId
                    if (currentRoot != null && secondaryIds.contains(currentRoot)) {
                        selectedTreeRootId = targetPrimary.id
                    }

                    val mergedCount = selectedPersons.size
                    syncStatus = "$mergedCount Kontakte zu „${mergedEntity.name}“ zusammengeführt"
                    lastMergedNotice = "✓ $mergedCount Kontakte erfolgreich zu „${mergedEntity.name}“ zusammengeführt!"

                    val remainingSuggestions = allDuplicateGroups.count { grp ->
                        grp.members.none { it.id == targetPrimary.id || secondaryIds.contains(it.id) }
                    }
                    if (mergeInitialPersonIds.isNotEmpty() || remainingSuggestions == 0) {
                        showMergeContactsDialog = false
                    } else {
                        selectedIds = emptySet()
                        primaryId = -1L
                        activeMergeTab = "suggestions"
                    }
                } finally {
                    isMerging = false
                }
            }
        }

        Dialog(
            onDismissRequest = { if (!isMerging) showMergeContactsDialog = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp, vertical = 20.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fillMaxHeight(0.92f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(CardSlate, RoundedCornerShape(12.dp))
                        .border(1.dp, BorderSlate, RoundedCornerShape(12.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Fixierte Kopfzeile oben
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = "🔗 Duplikate",
                                color = TextPrimary,
                                fontSize = 15.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false
                            )
                            InfoHintIcon(
                                title = "Kontakte zusammenführen",
                                text = "Wähle 2 oder mehr Kontakte aus. Doppelte Nummern, E-Mails, Adressen, Termine und Beziehungen werden automatisch auf jeweils einen Eintrag bereinigt."
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            CompactButton("✕") {
                                if (!isMerging) showMergeContactsDialog = false
                            }
                            if (preview != null) {
                                CompactButton(if (isMerging) "⏳…" else "✓ Vereinen") {
                                    executeMerge()
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = BorderSlate)

                    if (lastMergedNotice.isNotBlank()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(TreeGreen.copy(alpha = 0.14f), RoundedCornerShape(8.dp))
                                .border(1.dp, TreeGreen, RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = lastMergedNotice,
                                color = TreeGreen,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    // Modus-Umschalter: Automatische Duplikat-Vorschläge vs. Manuelle Mehrfachauswahl
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        CompactButton(
                            label = if (activeMergeTab == "suggestions") {
                                "✓ 🔍 Vorschläge (${allDuplicateGroups.size})"
                            } else {
                                "🔍 Vorschläge (${allDuplicateGroups.size})"
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            activeMergeTab = "suggestions"
                        }
                        CompactButton(
                            label = if (activeMergeTab == "manual") {
                                "✓ ☑️ Auswahl (${selectedIds.size})"
                            } else {
                                "☑️ Auswahl (${selectedIds.size})"
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            activeMergeTab = "manual"
                        }
                    }

                    if (activeMergeTab == "suggestions") {
                        if (allDuplicateGroups.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                                    .background(BgSlate, RoundedCornerShape(8.dp))
                                    .border(1.dp, BorderSlate, RoundedCornerShape(8.dp))
                                    .padding(14.dp)
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        "Keine Duplikate gefunden 🎉",
                                        color = TextPrimary,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                    CompactButton("☑️ Manuell wählen") {
                                        activeMergeTab = "manual"
                                    }
                                    if (dismissedMergePairs.isNotEmpty()) {
                                        HorizontalDivider(color = BorderSlate)
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                "🚫 ${dismissedMergePairs.size} ignoriert",
                                                color = TextSecondary,
                                                fontSize = 11.5.sp,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier.weight(1f)
                                            )
                                            CompactButton("Reset") {
                                                resetDismissedMergeCombinations()
                                                lastMergedNotice = "✓ Abgelehnte Vorschläge eingeblendet."
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(allDuplicateGroups, key = { it.key }) { grp ->
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(BgSlate, RoundedCornerShape(10.dp))
                                            .border(1.dp, BorderSlate, RoundedCornerShape(10.dp))
                                            .clickable {
                                                selectedIds = grp.members.map { it.id }.toSet()
                                                primaryId = grp.members.first().id
                                                activeMergeTab = "manual"
                                            }
                                            .padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "${grp.reasonBadge} (${grp.members.size})",
                                                color = AccentSteel,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                CompactButton("✕ Ignorieren") {
                                                    dismissMergeCombination(grp.members.map { it.id })
                                                    lastMergedNotice = "🚫 Ignoriert."
                                                    syncStatus = "Vorschlag ignoriert"
                                                }
                                                CompactButton("Prüfen →") {
                                                    selectedIds = grp.members.map { it.id }.toSet()
                                                    primaryId = grp.members.first().id
                                                    activeMergeTab = "manual"
                                                }
                                            }
                                        }
                                        grp.members.forEach { m ->
                                            val subParts = buildList {
                                                if (!m.birthdayIso.isNullOrBlank()) add("🎂 ${formatIsoToDdMmYyyy(m.birthdayIso)}")
                                                if (m.phone.isNotBlank()) add("📞 ${m.phone}")
                                                if (m.email.isNotBlank()) add("✉️ ${m.email}")
                                            }
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                PersonAvatar(name = m.name, photoBase64 = m.photoBase64, sizeDp = 28)
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = formatLastNameFirst(m.name),
                                                        color = TextPrimary,
                                                        fontSize = 13.5.sp,
                                                        fontWeight = FontWeight.SemiBold
                                                    )
                                                    if (subParts.isNotEmpty()) {
                                                        Text(
                                                            text = subParts.joinToString("  •  "),
                                                            color = TextSecondary,
                                                            fontSize = 11.sp
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                if (dismissedMergePairs.isNotEmpty()) {
                                    item(key = "dismissed_reset_footer") {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .background(BgSlate, RoundedCornerShape(8.dp))
                                                .border(1.dp, BorderSlate, RoundedCornerShape(8.dp))
                                                .padding(horizontal = 10.dp, vertical = 7.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                "🚫 ${dismissedMergePairs.size} abgelehnte Kombination(en) ausgeblendet",
                                                color = TextSecondary,
                                                fontSize = 11.5.sp,
                                                modifier = Modifier.weight(1f)
                                            )
                                            CompactButton("Zurücksetzen") {
                                                resetDismissedMergeCombinations()
                                                lastMergedNotice = "✓ Abgelehnte Vorschläge wurden wieder eingeblendet."
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "1. Kontakte zum Zusammenführen wählen (mind. 2):",
                                color = TextSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            ContactSearchDropdown(
                                persons = allCandidates,
                                onSelectPerson = { p ->
                                    val next = if (selectedIds.contains(p.id)) selectedIds - p.id else selectedIds + p.id
                                    selectedIds = next
                                    if (primaryId <= 0L && next.isNotEmpty()) primaryId = p.id
                                },
                                placeholderText = if (selectedIds.isEmpty()) {
                                    "🔎 Kontakte per Suche / ABCD ankreuzen"
                                } else {
                                    "☑️ ${selectedIds.size} Kontakte ausgewählt – weitere hinzufügen"
                                },
                                confirmButtonLabel = "✓ Auswahl übernehmen",
                                showInlineAlphabet = true,
                                checkedPersonIds = selectedIds,
                                onToggleCheckedPerson = { p ->
                                    val next = if (selectedIds.contains(p.id)) selectedIds - p.id else selectedIds + p.id
                                    selectedIds = next
                                    if (primaryId <= 0L && next.isNotEmpty()) primaryId = p.id
                                }
                            )

                            if (selectedPersons.isNotEmpty()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "2. Ausgewählte Kontakte (${selectedPersons.size}) – Hauptkontakt bestimmen:",
                                        color = TextSecondary,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.weight(1f)
                                    )
                                    CompactButton("Auswahl leeren") {
                                        selectedIds = emptySet()
                                        primaryId = -1L
                                    }
                                }

                                selectedPersons.forEach { sp ->
                                    val isMain = sp.id == primaryId
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(
                                                if (isMain) AccentSteel.copy(alpha = 0.12f) else BgSlate,
                                                RoundedCornerShape(8.dp)
                                            )
                                            .border(
                                                1.dp,
                                                if (isMain) AccentSteel else BorderSlate,
                                                RoundedCornerShape(8.dp)
                                            )
                                            .clickable { primaryId = sp.id }
                                            .padding(horizontal = 10.dp, vertical = 7.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            modifier = Modifier.weight(1f),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            PersonAvatar(name = sp.name, photoBase64 = sp.photoBase64, sizeDp = 30)
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = formatLastNameFirst(sp.name),
                                                    color = TextPrimary,
                                                    fontSize = 13.5.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                                val detailsLine = buildList {
                                                    if (!sp.birthdayIso.isNullOrBlank()) add("🎂 ${formatIsoToDdMmYyyy(sp.birthdayIso)}")
                                                    if (sp.phone.isNotBlank()) add("📞 ${sp.phone}")
                                                    if (sp.email.isNotBlank()) add("✉️ ${sp.email}")
                                                }.joinToString(" • ")
                                                if (detailsLine.isNotBlank()) {
                                                    Text(
                                                        text = detailsLine,
                                                        color = TextSecondary,
                                                        fontSize = 11.sp
                                                    )
                                                }
                                            }
                                        }
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            CompactButton(if (isMain) "⭐ Haupt" else "Als Haupt") {
                                                primaryId = sp.id
                                            }
                                            Text(
                                                text = "✕",
                                                color = WarnAmber,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier
                                                    .clickable {
                                                        selectedIds = selectedIds - sp.id
                                                    }
                                                    .padding(horizontal = 4.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            if (selectedPersons.size < 2) {
                                Text(
                                    text = "Mindestens 2 Kontakte auswählen.",
                                    color = TextSecondary,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }

                            preview?.let { pv ->
                                HorizontalDivider(color = BorderSlate)
                                Text(
                                    text = "3. Bereinigte Vorschau des zusammengeführten Kontakts:",
                                    color = AccentSteel,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold
                                )

                                if (pv.removedDuplicatesCount > 0) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(TreeGreen.copy(alpha = 0.13f), RoundedCornerShape(8.dp))
                                            .border(1.dp, TreeGreen, RoundedCornerShape(8.dp))
                                            .padding(horizontal = 10.dp, vertical = 6.dp)
                                    ) {
                                        Text(
                                            text = "✨ ${pv.removedDuplicatesCount} doppelte Einträge (Nummern/Mails/Adressen/Notizen) erkannt & automatisch auf je 1 Eintrag bereinigt!",
                                            color = TreeGreen,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }

                                FirstAndLastNameFields(
                                    firstName = customFirstName,
                                    onFirstNameChange = { customFirstName = it },
                                    lastName = customLastName,
                                    onLastNameChange = { customLastName = it }
                                )

                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(BgSlate, RoundedCornerShape(10.dp))
                                        .border(1.dp, AccentSteel, RoundedCornerShape(10.dp))
                                        .padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        PersonAvatar(name = pv.finalName, photoBase64 = pv.photoBase64, sizeDp = 40)
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = formatLastNameFirst(pv.finalName),
                                                color = TextPrimary,
                                                fontSize = 15.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                            if (!pv.birthdayIso.isNullOrBlank()) {
                                                Text(
                                                    text = "🎂 Geburtstag: ${formatIsoToDdMmYyyy(pv.birthdayIso)}",
                                                    color = TextSecondary,
                                                    fontSize = 12.sp
                                                )
                                            }
                                        }
                                    }

                                    if (pv.primaryPhone.isNotBlank()) {
                                        Text(
                                            text = "📞 Hauptnummer: ${pv.primaryPhone}",
                                            color = TextPrimary,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                    if (pv.primaryEmail.isNotBlank()) {
                                        Text(
                                            text = "✉️ Haupt-E-Mail: ${pv.primaryEmail}",
                                            color = TextPrimary,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                    pv.deduplicatedExtraInfos.forEach { (lbl, value) ->
                                        val icon = when {
                                            ContactDeduplicator.isPhoneLike(value) -> "📞"
                                            ContactDeduplicator.isEmailLike(value) -> "✉️"
                                            ContactDeduplicator.isAddressLabel(lbl) -> "🏠"
                                            else -> "ℹ️"
                                        }
                                        val cleanSingleLine = "$icon ${sanitizeSingleLineExtraText(lbl)}: ${sanitizeSingleLineExtraText(value)}"
                                        Text(
                                            text = cleanSingleLine,
                                            color = TextSecondary,
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.horizontalScroll(rememberScrollState())
                                        )
                                    }
                                    if (pv.notes.isNotBlank()) {
                                        Text(
                                            text = "📝 Notiz: ${pv.notes}",
                                            color = TextSecondary,
                                            fontSize = 12.sp
                                        )
                                    }
                                    if (combinedRelationsCount > 0 || combinedRemindersCount > 0 || pv.timerEnabled) {
                                        val metaItems = buildList {
                                            if (combinedRelationsCount > 0) add("🔗 $combinedRelationsCount Beziehungen")
                                            if (combinedRemindersCount > 0) add("🔔 $combinedRemindersCount Erinnerungen")
                                            if (pv.timerEnabled) add("⏳ Melde-Timer aktiv")
                                        }
                                        Text(
                                            text = metaItems.joinToString("  •  "),
                                            color = AccentSteel,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.clickable { mergeInDeviceContacts = !mergeInDeviceContacts }
                                ) {
                                    Checkbox(
                                        checked = mergeInDeviceContacts,
                                        onCheckedChange = { mergeInDeviceContacts = it }
                                    )
                                    Text(
                                        text = "Auch im Telefonbuch vereinen",
                                        color = TextSecondary,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = BorderSlate)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CompactButton("Schließen") {
                            if (!isMerging) showMergeContactsDialog = false
                        }
                        if (preview != null) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CompactButton("✕ Ignorieren") {
                                    if (!isMerging) {
                                        val dismissedIds = selectedIds
                                        dismissMergeCombination(dismissedIds)
                                        val newDismissed = dismissedMergePairs + buildDismissedMergePairKeysForGroup(dismissedIds)
                                        val remaining = findDuplicateSuggestionGroups(persons, newDismissed)
                                        selectedIds = emptySet()
                                        primaryId = -1L
                                        lastMergedNotice = "🚫 Ignoriert."
                                        syncStatus = "Vorschlag ignoriert"
                                        if (mergeInitialPersonIds.isNotEmpty() || remaining.isEmpty()) {
                                            showMergeContactsDialog = false
                                        } else {
                                            activeMergeTab = "suggestions"
                                        }
                                    }
                                }
                                CompactButton(
                                    if (isMerging) "⏳…"
                                    else "✓ Vereinen (${selectedPersons.size})"
                                ) {
                                    executeMerge()
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private enum class TreeEdgeKind {
    PARENT_CHILD,
    PARTNER,
    SIBLING,
    EXTENDED
}

private data class CanonicalTreeEdge(
    val personAId: Long,
    val personBId: Long,
    val fromId: Long,
    val toId: Long,
    val label: String,
    val kind: TreeEdgeKind,
    val parentId: Long? = null,
    val childId: Long? = null
)

private data class TreeNodeCoords(
    val person: PersonEntity,
    val genLevel: Int,
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val roleText: String
) {
    val right: Float get() = left + width
    val bottom: Float get() = top + height
    val centerX: Float get() = left + width / 2f
    val centerY: Float get() = top + height / 2f
}

private data class TreeBadgeHotspot(
    val key: String,
    val centerX: Float,
    val centerY: Float,
    val personAId: Long,
    val personBId: Long,
    val fromId: Long,
    val toId: Long,
    val label: String,
    val badgeText: String,
    val accentColor: Color,
    val alwaysVisible: Boolean
)

private data class TreeEditModalState(
    val originalAId: Long,
    val originalBId: Long,
    val fromId: Long,
    val toId: Long,
    val label: String,
    val isExisting: Boolean
)

/**
 * Präziser 2D-Stammbaum-Generator mit direkten Beziehungslinien, interaktiver Verbindungsbearbeitung
 * und modernem Genealogie-Karten-Design.
 */
@Composable
fun FamilyTreeScreen(
    persons: List<PersonEntity>,
    relations: List<RelationEntity>,
    selectedRootId: Long?,
    onSelectRoot: (Long) -> Unit,
    onOpenDetails: (PersonEntity) -> Unit,
    onOpenMessage: (PersonEntity) -> Unit,
    onUpsertRelation: (Long, Long, String) -> Unit,
    onReplaceRelation: (Long, Long, Long, Long, String) -> Unit,
    onDeleteRelationPair: (Long, Long) -> Unit
) {
    val ExtendedFamilyViolet = if (isLightMode) Color(0xFF7C3AED) else Color(0xFFA78BFA)

    if (persons.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(CardSlate, RoundedCornerShape(12.dp))
                .border(1.dp, BorderSlate, RoundedCornerShape(12.dp))
                .padding(16.dp)
        ) {
            Text(
                "Lege Kontakte und Beziehungen an, um den Stammbaum zu sehen.",
                color = TextSecondary,
                fontSize = 12.5.sp
            )
        }
        return
    }

    val sortedPersons = remember(persons) { persons.sortedByLastName() }
    val rootPerson = sortedPersons.find { it.id == selectedRootId } ?: sortedPersons.first()
    val personMap = remember(sortedPersons) { sortedPersons.associateBy { it.id } }

    // 1. Kanonische Kanten zwischen sichtbaren Personen extrahieren (exakt wie hinterlegt!)
    val canonicalEdgesResult = remember(persons, relations) {
        val validIds = personMap.keys
        val byPair = relations
            .filter { it.fromPersonId in validIds && it.toPersonId in validIds && it.fromPersonId != it.toPersonId }
            .groupBy { r -> minOf(r.fromPersonId, r.toPersonId) to maxOf(r.fromPersonId, r.toPersonId) }

        val initialEdges = byPair.mapNotNull { (pair, pairRels) ->
            val (idA, idB) = pair
            val parentRel = pairRels.firstOrNull { isDirectParentLabel(it.relationLabel) }
            val childRel = pairRels.firstOrNull { isDirectChildLabel(it.relationLabel) }
            val partnerRel = pairRels.firstOrNull { isPartnerRelation(it.relationLabel) }

            when {
                parentRel != null -> {
                    val pId = parentRel.fromPersonId
                    val cId = parentRel.toPersonId
                    CanonicalTreeEdge(
                        personAId = idA,
                        personBId = idB,
                        fromId = pId,
                        toId = cId,
                        label = "Elternteil von",
                        kind = TreeEdgeKind.PARENT_CHILD,
                        parentId = pId,
                        childId = cId
                    )
                }
                childRel != null -> {
                    val cId = childRel.fromPersonId
                    val pId = childRel.toPersonId
                    CanonicalTreeEdge(
                        personAId = idA,
                        personBId = idB,
                        fromId = childRel.fromPersonId,
                        toId = childRel.toPersonId,
                        label = childRel.relationLabel,
                        kind = TreeEdgeKind.PARENT_CHILD,
                        parentId = pId,
                        childId = cId
                    )
                }
                partnerRel != null -> {
                    val eheRel = pairRels.firstOrNull { it.relationLabel.startsWith("Ehe", true) } ?: partnerRel
                    CanonicalTreeEdge(
                        personAId = idA,
                        personBId = idB,
                        fromId = eheRel.fromPersonId,
                        toId = eheRel.toPersonId,
                        label = eheRel.relationLabel,
                        kind = TreeEdgeKind.PARTNER
                    )
                }
                else -> null
            }
        }.toMutableList()

        // Konsistenz-Normalisierung für Partner-Eltern-Dreiecke:
        // Wenn A und B als Partner verknüpft sind und BEIDE eine Eltern-Kind-Kante zu derselben
        // dritten Person C haben, müssen A und B gemeinsam die Eltern von C sein (auch wenn eine
        // der beiden Kanten versehentlich andersherum gespeichert wurde).
        val partnerPairs = initialEdges
            .filter { it.kind == TreeEdgeKind.PARTNER }
            .map { it.personAId to it.personBId }
        val correctedEdges = mutableListOf<CanonicalTreeEdge>()

        for ((pA, pB) in partnerPairs) {
            val edgesA = initialEdges.withIndex().filter { (_, e) ->
                e.kind == TreeEdgeKind.PARENT_CHILD &&
                    (e.personAId == pA || e.personBId == pA) &&
                    e.personAId != pB && e.personBId != pB
            }
            for ((idxA, eA) in edgesA) {
                val thirdId = if (eA.personAId == pA) eA.personBId else eA.personAId
                val matchB = initialEdges.withIndex().firstOrNull { (_, e) ->
                    e.kind == TreeEdgeKind.PARENT_CHILD &&
                        ((e.personAId == pB && e.personBId == thirdId) || (e.personAId == thirdId && e.personBId == pB))
                } ?: continue
                val (idxB, eB) = matchB
                val aIsParent = eA.parentId == pA && eA.childId == thirdId
                val bIsParent = eB.parentId == pB && eB.childId == thirdId
                if (aIsParent && !bIsParent) {
                    val fixed = eB.copy(
                        fromId = pB,
                        toId = thirdId,
                        label = "Elternteil von",
                        parentId = pB,
                        childId = thirdId
                    )
                    initialEdges[idxB] = fixed
                    correctedEdges.add(fixed)
                } else if (bIsParent && !aIsParent) {
                    val fixed = eA.copy(
                        fromId = pA,
                        toId = thirdId,
                        label = "Elternteil von",
                        parentId = pA,
                        childId = thirdId
                    )
                    initialEdges[idxA] = fixed
                    correctedEdges.add(fixed)
                }
            }
        }
        initialEdges.toList() to correctedEdges.distinctBy { it.personAId to it.personBId }
    }
    val (allCanonicalEdges, autoCorrectedEdges) = canonicalEdgesResult

    // 2. Relative Generationen-Ebenen per 0-1-Breitensuche:
    //    Partner und Geschwister erhalten Priorität 0 (addFirst), damit Paare & Geschwister IMMER
    //    auf derselben Generationsebene nebeneinander bleiben, Eltern darüber und Kinder darunter!
    val generationByPersonId = remember(persons, allCanonicalEdges, rootPerson.id) {
        val genMap = mutableMapOf<Long, Int>()
        val queue = ArrayDeque<Long>()
        genMap[rootPerson.id] = 0
        queue.addLast(rootPerson.id)

        val prioritizedEdges = allCanonicalEdges.sortedBy {
            when (it.kind) {
                TreeEdgeKind.PARTNER -> 0
                TreeEdgeKind.SIBLING -> 1
                TreeEdgeKind.PARENT_CHILD -> 2
                TreeEdgeKind.EXTENDED -> 3
            }
        }

        while (queue.isNotEmpty()) {
            val currentId = queue.removeFirst()
            val currentGen = genMap[currentId] ?: 0
            for (edge in prioritizedEdges) {
                val neighborId = when {
                    edge.fromId == currentId && !genMap.containsKey(edge.toId) -> edge.toId
                    edge.toId == currentId && !genMap.containsKey(edge.fromId) -> edge.fromId
                    else -> null
                } ?: continue

                val step = when (edge.kind) {
                    TreeEdgeKind.PARTNER, TreeEdgeKind.SIBLING -> 0
                    TreeEdgeKind.PARENT_CHILD -> if (edge.parentId == currentId) 1 else -1
                    TreeEdgeKind.EXTENDED -> if (edge.fromId == currentId) {
                        relationGenerationStep(edge.label)
                    } else {
                        -relationGenerationStep(edge.label)
                    }
                }
                genMap[neighborId] = currentGen + step
                if (edge.kind == TreeEdgeKind.PARTNER || edge.kind == TreeEdgeKind.SIBLING) {
                    queue.addFirst(neighborId)
                } else {
                    queue.addLast(neighborId)
                }
            }
        }
        genMap
    }

    val treeEdges = remember(allCanonicalEdges, generationByPersonId) {
        allCanonicalEdges.filter {
            generationByPersonId.containsKey(it.personAId) && generationByPersonId.containsKey(it.personBId)
        }
    }

    fun shortRelationName(rawLabel: String): String {
        val l = rawLabel.trim().lowercase()
        return when {
            l.startsWith("mutter") -> "Mutter"
            l.startsWith("vater") -> "Vater"
            l.startsWith("elternteil") || l.startsWith("eltern") -> "Elternteil"
            l.startsWith("ehe-partner") || l.startsWith("ehepartner") -> "Ehe-Partner"
            l.startsWith("partner") -> "Partner"
            l.startsWith("bruder") -> "Bruder"
            l.startsWith("schwester") -> "Schwester"
            l.startsWith("geschwister") -> "Geschwister"
            l.startsWith("kind") -> "Kind"
            l.startsWith("oma") || l.startsWith("opa") || l.startsWith("großelter") -> "Oma/Opa"
            l.startsWith("enkel") -> "Enkelkind"
            l.startsWith("onkel") || l.startsWith("tante") -> "Onkel/Tante"
            l.startsWith("neffe") || l.startsWith("nichte") -> "Neffe/Nichte"
            l.startsWith("cousin") -> "Cousin/Cousine"
            else -> rawLabel.replace(Regex("\\s+von$", RegexOption.IGNORE_CASE), "").trim().ifBlank { "Familie" }
        }
    }

    fun explicitPartners(idA: Long, idB: Long): Boolean =
        treeEdges.any {
            it.kind == TreeEdgeKind.PARTNER &&
                ((it.personAId == idA && it.personBId == idB) || (it.personAId == idB && it.personBId == idA))
        }

    fun explicitMarried(idA: Long, idB: Long): Boolean =
        treeEdges.any {
            it.kind == TreeEdgeKind.PARTNER &&
                it.label.startsWith("Ehe", true) &&
                ((it.personAId == idA && it.personBId == idB) || (it.personAId == idB && it.personBId == idA))
        }

    fun explicitSiblings(idA: Long, idB: Long): Boolean =
        treeEdges.any {
            it.kind == TreeEdgeKind.SIBLING &&
                ((it.personAId == idA && it.personBId == idB) || (it.personAId == idB && it.personBId == idA))
        }

    fun directParentsOf(childId: Long): List<Long> =
        treeEdges.filter { it.kind == TreeEdgeKind.PARENT_CHILD && it.childId == childId }
            .mapNotNull { it.parentId }

    fun directChildrenOf(parentId: Long): List<Long> =
        treeEdges.filter { it.kind == TreeEdgeKind.PARENT_CHILD && it.parentId == parentId }
            .mapNotNull { it.childId }

    // Präzise Rollen-Bezeichnung relativ zur Fokus-Person (unterscheidet echte Eltern vs. Schwiegereltern, Kinder vs. Neffen usw.)
    fun roleRelativeToRoot(p: PersonEntity): String {
        if (p.id == rootPerson.id) return "Fokus"
        val directEdge = treeEdges.firstOrNull {
            (it.personAId == p.id && it.personBId == rootPerson.id) ||
                (it.personAId == rootPerson.id && it.personBId == p.id)
        }
        val directPairRels = relations.filter {
            (it.fromPersonId == p.id && it.toPersonId == rootPerson.id) ||
                (it.fromPersonId == rootPerson.id && it.toPersonId == p.id)
        }
        if (directEdge != null && directEdge.kind == TreeEdgeKind.PARENT_CHILD) {
            if (directEdge.parentId == p.id && directEdge.childId == rootPerson.id) {
                val spec = directPairRels.firstOrNull {
                    it.fromPersonId == p.id &&
                        (it.relationLabel.startsWith("Mutter", true) || it.relationLabel.startsWith("Vater", true))
                }
                return if (spec != null) shortRelationName(spec.relationLabel) else "Elternteil"
            }
            if (directEdge.parentId == rootPerson.id && directEdge.childId == p.id) {
                return "Kind"
            }
        }
        if (directPairRels.isNotEmpty()) {
            val outRel = directPairRels.firstOrNull {
                it.fromPersonId == p.id &&
                    !it.relationLabel.startsWith("Elternteil", true) &&
                    !it.relationLabel.startsWith("Geschwister", true)
            } ?: directPairRels.firstOrNull { it.fromPersonId == p.id }
            if (outRel != null) return shortRelationName(outRel.relationLabel)
            val inRel = directPairRels.first()
            return shortRelationName(inverseRelationLabel(inRel.relationLabel))
        }

        val rootParents = directParentsOf(rootPerson.id).toSet()
        val rootChildren = directChildrenOf(rootPerson.id).toSet()
        val rootPartners = treeEdges
            .filter { it.kind == TreeEdgeKind.PARTNER && (it.personAId == rootPerson.id || it.personBId == rootPerson.id) }
            .map { if (it.personAId == rootPerson.id) it.personBId else it.personAId }
            .toSet()
        val rootSiblings = (
            treeEdges
                .filter { it.kind == TreeEdgeKind.SIBLING && (it.personAId == rootPerson.id || it.personBId == rootPerson.id) }
                .map { if (it.personAId == rootPerson.id) it.personBId else it.personAId } +
                rootParents.flatMap { directChildrenOf(it) }.filter { it != rootPerson.id }
            ).toSet()

        if (p.id in rootSiblings) return "Geschwister"
        if (rootPartners.any { p.id in directParentsOf(it) }) return "Schwiegereltern"
        if (rootParents.any { p.id in directParentsOf(it) }) return "Oma/Opa"

        val parentSiblings = rootParents.flatMap { parId ->
            directParentsOf(parId).flatMap { gp -> directChildrenOf(gp) }.filter { it != parId }
        }.toSet()
        if (p.id in parentSiblings || parentSiblings.any { explicitPartners(p.id, it) }) {
            return "Onkel/Tante"
        }
        if (parentSiblings.any { p.id in directChildrenOf(it) } && p.id !in rootSiblings) {
            return "Cousin/Cousine"
        }
        if (rootParents.any { explicitPartners(p.id, it) }) return "Partner v. Eltern"
        val partnerSiblings = rootPartners.flatMap { rp ->
            directParentsOf(rp).flatMap { pp -> directChildrenOf(pp) }.filter { it != rp }
        }.toSet()
        if (p.id in partnerSiblings || rootPartners.any { explicitSiblings(p.id, it) } || rootSiblings.any { explicitPartners(p.id, it) }) {
            return "Schwager/in"
        }
        if (rootSiblings.any { p.id in directChildrenOf(it) }) return "Neffe/Nichte"
        if (rootChildren.any { explicitPartners(p.id, it) }) return "Schwiegerkind"
        if (rootChildren.any { p.id in directChildrenOf(it) }) return "Enkelkind"

        return "Familie"
    }

    var treeZoom by remember { mutableStateOf(1.0f) }
    var treePanX by remember { mutableStateOf(0f) }
    var treePanY by remember { mutableStateOf(0f) }
    var editConnectionsMode by remember { mutableStateOf(false) }
    var firstPickedPersonId by remember { mutableStateOf<Long?>(null) }
    var editModalState by remember { mutableStateOf<TreeEditModalState?>(null) }
    var showAllEdgesDialog by remember { mutableStateOf(false) }

    val zoomPct = (treeZoom * 100f).roundToInt()

    fun openConnectionEditorForPair(person1Id: Long, person2Id: Long) {
        if (person1Id <= 0L || person2Id <= 0L || person1Id == person2Id) return
        val existingRel = relations.firstOrNull {
            it.fromPersonId == person1Id && it.toPersonId == person2Id &&
                !it.relationLabel.startsWith("Elternteil", true) &&
                !it.relationLabel.startsWith("Geschwister", true)
        } ?: relations.firstOrNull {
            it.fromPersonId == person1Id && it.toPersonId == person2Id
        } ?: relations.firstOrNull {
            it.fromPersonId == person2Id && it.toPersonId == person1Id
        }

        editModalState = if (existingRel != null) {
            TreeEditModalState(
                originalAId = person1Id,
                originalBId = person2Id,
                fromId = existingRel.fromPersonId,
                toId = existingRel.toPersonId,
                label = existingRel.relationLabel,
                isExisting = true
            )
        } else {
            TreeEditModalState(
                originalAId = 0L,
                originalBId = 0L,
                fromId = person1Id,
                toId = person2Id,
                label = "Kind von",
                isExisting = false
            )
        }
    }

    // 3. Exaktes 2D-Koordinaten-Layout berechnen (Eltern strikt über ihren EIGENEN Kindern, Partner nebeneinander)
    val layoutResult = remember(generationByPersonId, treeEdges, rootPerson.id, treeZoom, editConnectionsMode) {
        val z = treeZoom
        val nodeW = 142f * z
        val nodeH = 92f * z
        val partnerGap = 44f * z
        val siblingGap = 28f * z
        val groupGap = 56f * z
        val levelStepY = 144f * z
        val canvasPadX = 26f * z
        val canvasPadY = 24f * z

        val rawMembersByGen = generationByPersonId.entries
            .mapNotNull { (pid, gen) -> personMap[pid]?.let { gen to it } }
            .groupBy({ it.first }, { it.second })
            .toSortedMap()

        val xCenter = mutableMapOf<Long, Float>()

        fun parentFootprintHalfWidth(personId: Long): Float {
            val g = generationByPersonId[personId] ?: return nodeW / 2f
            val parentsInUpperRow = directParentsOf(personId).filter { generationByPersonId[it] == g - 1 }
            return when {
                parentsInUpperRow.size >= 2 -> (2f * nodeW + partnerGap) / 2f
                parentsInUpperRow.size == 1 -> {
                    val p = parentsInUpperRow.first()
                    val hasPartner = rawMembersByGen[g - 1].orEmpty().any { it.id != p && explicitPartners(p, it.id) }
                    if (hasPartner) (2f * nodeW + partnerGap) / 2f else nodeW / 2f
                }
                else -> nodeW / 2f
            }
        }

        // A) Generation 0 (Fokus-Ebene) strukturieren:
        //    Partner-Paare bleiben IMMER untrennbar nebeneinander; Geschwister zeigen nach innen, Partner nach außen!
        val gen0Members = rawMembersByGen[0].orEmpty()
        if (gen0Members.isNotEmpty()) {
            val placedGen0 = LinkedHashSet<Long>()
            val orderedGen0 = mutableListOf<PersonEntity>()

            fun areSiblingsInGen0(aId: Long, bId: Long): Boolean =
                explicitSiblings(aId, bId) || directParentsOf(aId).any { pId -> pId in directParentsOf(bId) }

            fun collectSiblingCluster(seedId: Long): List<PersonEntity> {
                val visited = LinkedHashSet<Long>()
                val q = ArrayDeque<Long>()
                visited.add(seedId)
                q.addLast(seedId)
                while (q.isNotEmpty()) {
                    val cur = q.removeFirst()
                    for (cand in gen0Members) {
                        if (cand.id !in visited && !explicitPartners(cur, cand.id) && areSiblingsInGen0(cur, cand.id)) {
                            visited.add(cand.id)
                            q.addLast(cand.id)
                        }
                    }
                }
                visited.remove(seedId)
                return gen0Members
                    .filter { it.id in visited && it.id !in placedGen0 }
                    .sortedWith(
                        compareBy<PersonEntity> { cand ->
                            // Geschwister ohne eigenen Partner näher an die Mitte, Paare nach außen
                            gen0Members.any { other -> other.id != cand.id && explicitPartners(cand.id, other.id) }
                        }.then(LastNamePersonComparator)
                    )
            }

            fun addCoupleOrSingle(primary: PersonEntity, partnerOnLeft: Boolean) {
                if (primary.id in placedGen0) return
                val partners = gen0Members
                    .filter { it.id != primary.id && it.id !in placedGen0 && explicitPartners(primary.id, it.id) }
                    .sortedWith(LastNamePersonComparator)
                if (partnerOnLeft) {
                    for (pt in partners) {
                        if (placedGen0.add(pt.id)) orderedGen0.add(pt)
                    }
                    if (placedGen0.add(primary.id)) orderedGen0.add(primary)
                } else {
                    if (placedGen0.add(primary.id)) orderedGen0.add(primary)
                    for (pt in partners) {
                        if (placedGen0.add(pt.id)) orderedGen0.add(pt)
                    }
                }
            }

            val rootPartners = gen0Members
                .filter { it.id != rootPerson.id && explicitPartners(rootPerson.id, it.id) }
                .sortedWith(LastNamePersonComparator)
            val rootSibs = collectSiblingCluster(rootPerson.id)
                .filter { cand -> rootPartners.none { it.id == cand.id } }

            // 1. Geschwister der Fokus-Person links platzieren (Partner jeweils links außen)
            for (sib in rootSibs.reversed()) {
                addCoupleOrSingle(sib, partnerOnLeft = true)
            }

            // 2. Fokus-Person + Partner als festes Paar in der Mitte
            if (placedGen0.add(rootPerson.id)) orderedGen0.add(rootPerson)
            for (rp in rootPartners) {
                if (placedGen0.add(rp.id)) orderedGen0.add(rp)
            }

            // 3. Geschwister des Partners rechts platzieren (Geschwister links innen, deren Partner rechts außen!)
            for (rp in rootPartners) {
                val rpSibs = collectSiblingCluster(rp.id)
                for (rps in rpSibs) {
                    addCoupleOrSingle(rps, partnerOnLeft = false)
                }
            }

            // 4. Übrige Personen auf Ebene 0 paarweise untrennbar anhängen
            for (rem in gen0Members.sortedWith(LastNamePersonComparator)) {
                addCoupleOrSingle(rem, partnerOnLeft = false)
            }

            var cursorX = 0f
            orderedGen0.forEachIndexed { idx, p ->
                if (idx == 0) {
                    xCenter[p.id] = 0f
                    cursorX = 0f
                } else {
                    val prev = orderedGen0[idx - 1]
                    val baseGap = when {
                        explicitMarried(prev.id, p.id) -> 0f
                        explicitPartners(prev.id, p.id) -> partnerGap
                        explicitSiblings(prev.id, p.id) || directParentsOf(prev.id).any { it in directParentsOf(p.id) } -> siblingGap
                        else -> groupGap
                    }
                    val shareSameParent = directParentsOf(prev.id).any { it in directParentsOf(p.id) }
                    val minCenterDist = if (!shareSameParent && directParentsOf(prev.id).isNotEmpty() && directParentsOf(p.id).isNotEmpty()) {
                        maxOf(nodeW + baseGap, parentFootprintHalfWidth(prev.id) + parentFootprintHalfWidth(p.id) + groupGap)
                    } else {
                        nodeW + baseGap
                    }
                    cursorX += minCenterDist
                    xCenter[p.id] = cursorX
                }
            }
            val rootShift = xCenter[rootPerson.id] ?: 0f
            orderedGen0.forEach { p -> xCenter[p.id] = (xCenter[p.id] ?: 0f) - rootShift }
            rawMembersByGen[0] = orderedGen0
        }

        fun pairGapOf(idA: Long, idB: Long): Float =
            if (explicitMarried(idA, idB)) 0f else partnerGap

        data class RowUnit(
            val members: List<PersonEntity>,
            var centerX: Float,
            val hasVerticalAnchor: Boolean
        ) {
            val width: Float
                get() = if (members.size == 2) 2f * nodeW + pairGapOf(members[0].id, members[1].id) else nodeW
            val halfW: Float get() = width / 2f
        }

        fun resolveUnitOverlaps(units: List<RowUnit>, minGap: Float) {
            if (units.size <= 1) return
            for (pass in 0 until 4) {
                for (i in 0 until units.size - 1) {
                    val leftU = units[i]
                    val rightU = units[i + 1]
                    val overlap = (leftU.centerX + leftU.halfW + minGap) - (rightU.centerX - rightU.halfW)
                    if (overlap > 0.1f) {
                        when {
                            leftU.hasVerticalAnchor && !rightU.hasVerticalAnchor -> rightU.centerX += overlap
                            !leftU.hasVerticalAnchor && rightU.hasVerticalAnchor -> leftU.centerX -= overlap
                            else -> {
                                leftU.centerX -= overlap / 2f
                                rightU.centerX += overlap / 2f
                            }
                        }
                    }
                }
            }
        }

        // B) Aufwärts-Pass (Eltern gen -1, Großeltern gen -2, ...):
        //    Eltern werden EXAKT über dem Mittelpunkt ihrer EIGENEN Kinder positioniert!
        val upperGens = rawMembersByGen.keys.filter { it < 0 }.sortedDescending()
        for (g in upperGens) {
            val rowMembers = rawMembersByGen[g].orEmpty()
            val used = mutableSetOf<Long>()
            val rawUnits = mutableListOf<List<PersonEntity>>()

            val sortedCandidates = rowMembers.sortedWith(LastNamePersonComparator)
            for (m in sortedCandidates) {
                if (!used.add(m.id)) continue
                val partner = sortedCandidates.firstOrNull { !used.contains(it.id) && explicitPartners(m.id, it.id) }
                if (partner != null) {
                    used.add(partner.id)
                    rawUnits.add(listOf(m, partner))
                } else {
                    rawUnits.add(listOf(m))
                }
            }

            val unitAnchorMap = mutableMapOf<Int, Pair<Float, Boolean>>()
            rawUnits.forEachIndexed { idx, uMembers ->
                val childPositions = uMembers
                    .flatMap { pm -> directChildrenOf(pm.id) }
                    .distinct()
                    .mapNotNull { xCenter[it] }
                if (childPositions.isNotEmpty()) {
                    unitAnchorMap[idx] = childPositions.average().toFloat() to true
                } else {
                    val jumpTargets = treeEdges.filter { e ->
                        uMembers.any { um -> e.personAId == um.id || e.personBId == um.id }
                    }.map { e ->
                        if (uMembers.any { it.id == e.personAId }) e.personBId else e.personAId
                    }.filter { (generationByPersonId[it] ?: g) > g }
                        .mapNotNull { xCenter[it] }

                    if (jumpTargets.isNotEmpty()) {
                        unitAnchorMap[idx] = jumpTargets.average().toFloat() to false
                    }
                }
            }

            rawUnits.forEachIndexed { idx, uMembers ->
                if (!unitAnchorMap.containsKey(idx)) {
                    val linkedSiblingUnitIdx = rawUnits.indices.firstOrNull { otherIdx ->
                        otherIdx != idx && unitAnchorMap.containsKey(otherIdx) &&
                            uMembers.any { um ->
                                rawUnits[otherIdx].any { om ->
                                    explicitSiblings(um.id, om.id) ||
                                        directParentsOf(um.id).any { pId -> pId in directParentsOf(om.id) }
                                }
                            }
                    }
                    if (linkedSiblingUnitIdx != null) {
                        val refX = unitAnchorMap[linkedSiblingUnitIdx]!!.first
                        val offset = if (refX <= 0f) -(nodeW + siblingGap) else (nodeW + siblingGap)
                        unitAnchorMap[idx] = (refX + offset) to false
                    } else {
                        unitAnchorMap[idx] = 0f to false
                    }
                }
            }

            val positionedUnits = rawUnits.mapIndexed { idx, uMembers ->
                val (desX, anchored) = unitAnchorMap[idx] ?: (0f to false)
                RowUnit(uMembers, desX, anchored)
            }.sortedBy { it.centerX }

            resolveUnitOverlaps(positionedUnits, groupGap)

            val finalRowOrder = mutableListOf<PersonEntity>()
            for (u in positionedUnits) {
                if (u.members.size == 2) {
                    val leftP = u.members[0]
                    val rightP = u.members[1]
                    val pGap = pairGapOf(leftP.id, rightP.id)
                    xCenter[leftP.id] = u.centerX - (nodeW + pGap) / 2f
                    xCenter[rightP.id] = u.centerX + (nodeW + pGap) / 2f
                    finalRowOrder.add(leftP)
                    finalRowOrder.add(rightP)
                } else {
                    val single = u.members[0]
                    xCenter[single.id] = u.centerX
                    finalRowOrder.add(single)
                }
            }
            rawMembersByGen[g] = finalRowOrder
        }

        // C) Abwärts-Pass (Kinder gen +1, Enkel gen +2, ...):
        //    Kinder werden EXAKT unter ihren EIGENEN Eltern (bzw. dem ❤️-Mittelpunkt beider Eltern) zentriert!
        val lowerGens = rawMembersByGen.keys.filter { it > 0 }.sorted()
        for (g in lowerGens) {
            val rowMembers = rawMembersByGen[g].orEmpty()
            val used = mutableSetOf<Long>()
            val childUnits = mutableListOf<Pair<List<PersonEntity>, List<Long>>>()

            val sortedCandidates = rowMembers.sortedWith(LastNamePersonComparator)
            val rawParentsById = rowMembers.associate { member ->
                member.id to directParentsOf(member.id).filter { xCenter.containsKey(it) }.sorted()
            }
            fun effectiveParentsOf(memberId: Long): List<Long> {
                val direct = rawParentsById[memberId].orEmpty()
                if (direct.isNotEmpty()) return direct
                val sibWithParents = rowMembers.firstOrNull { other ->
                    other.id != memberId && explicitSiblings(memberId, other.id) && rawParentsById[other.id].orEmpty().isNotEmpty()
                }
                return sibWithParents?.let { rawParentsById[it.id].orEmpty() }.orEmpty()
            }
            val withParentsFirst = sortedCandidates.sortedByDescending { c ->
                effectiveParentsOf(c.id).count { generationByPersonId[it] == g - 1 }
            }
            for (m in withParentsFirst) {
                if (!used.add(m.id)) continue
                val mParents = effectiveParentsOf(m.id)
                val partner = withParentsFirst.firstOrNull { cand ->
                    !used.contains(cand.id) && explicitPartners(m.id, cand.id)
                }
                if (partner != null) {
                    used.add(partner.id)
                    val combinedParents = (mParents + effectiveParentsOf(partner.id)).distinct().sorted()
                    childUnits.add(listOf(m, partner) to combinedParents)
                } else {
                    childUnits.add(listOf(m) to mParents)
                }
            }

            val groupedByParentSet = LinkedHashMap<String, MutableList<Pair<List<PersonEntity>, List<Long>>>>()
            childUnits.forEachIndexed { uIdx, unitPair ->
                val key = if (unitPair.second.isNotEmpty()) {
                    "P:" + unitPair.second.joinToString(",")
                } else {
                    "OTHER:$uIdx"
                }
                groupedByParentSet.getOrPut(key) { mutableListOf() }.add(unitPair)
            }

            val positionedUnits = mutableListOf<RowUnit>()
            for ((_, groupList) in groupedByParentSet) {
                val sampleParents = groupList.first().second
                val anchorX = if (sampleParents.isNotEmpty()) {
                    sampleParents.mapNotNull { xCenter[it] }.average().toFloat()
                } else {
                    val sampleMembers = groupList.flatMap { it.first }
                    val connectedUpper = treeEdges.filter { e ->
                        sampleMembers.any { sm -> e.personAId == sm.id || e.personBId == sm.id }
                    }.map { e ->
                        if (sampleMembers.any { it.id == e.personAId }) e.personBId else e.personAId
                    }.mapNotNull { xCenter[it] }
                    if (connectedUpper.isNotEmpty()) connectedUpper.average().toFloat() else 0f
                }

                val widths = groupList.map { (mList, _) ->
                    if (mList.size == 2) 2f * nodeW + pairGapOf(mList[0].id, mList[1].id) else nodeW
                }
                val totalGroupW = widths.sum() + siblingGap * (groupList.size - 1).coerceAtLeast(0)
                var curLeft = anchorX - totalGroupW / 2f
                groupList.forEachIndexed { i, (mList, pIds) ->
                    val w = widths[i]
                    positionedUnits.add(RowUnit(mList, curLeft + w / 2f, pIds.isNotEmpty()))
                    curLeft += w + siblingGap
                }
            }

            val sortedPositioned = positionedUnits.sortedBy { it.centerX }
            resolveUnitOverlaps(sortedPositioned, siblingGap)

            val finalRowOrder = mutableListOf<PersonEntity>()
            for (u in sortedPositioned) {
                if (u.members.size == 2) {
                    val leftP = u.members[0]
                    val rightP = u.members[1]
                    val pGap = pairGapOf(leftP.id, rightP.id)
                    xCenter[leftP.id] = u.centerX - (nodeW + pGap) / 2f
                    xCenter[rightP.id] = u.centerX + (nodeW + pGap) / 2f
                    finalRowOrder.add(leftP)
                    finalRowOrder.add(rightP)
                } else {
                    val single = u.members[0]
                    xCenter[single.id] = u.centerX
                    finalRowOrder.add(single)
                }
            }
            rawMembersByGen[g] = finalRowOrder
        }

        // D) Koordinaten auf positive Canvas-Fläche normieren
        val levelList = rawMembersByGen.keys.toList()
        val rawNodes = mutableListOf<TreeNodeCoords>()
        levelList.forEachIndexed { rowIdx, genLevel ->
            val topY = canvasPadY + rowIdx * levelStepY
            for (person in rawMembersByGen[genLevel].orEmpty()) {
                val cx = xCenter[person.id] ?: 0f
                rawNodes.add(
                    TreeNodeCoords(
                        person = person,
                        genLevel = genLevel,
                        left = cx - nodeW / 2f,
                        top = topY,
                        width = nodeW,
                        height = nodeH,
                        roleText = roleRelativeToRoot(person)
                    )
                )
            }
        }

        val minLeft = rawNodes.minOfOrNull { it.left } ?: 0f
        val shiftX = canvasPadX - minLeft
        val normalizedNodes = rawNodes.map { it.copy(left = it.left + shiftX) }
        val nodeById = normalizedNodes.associateBy { it.person.id }
        val totalW = ((normalizedNodes.maxOfOrNull { it.right } ?: nodeW) + canvasPadX).coerceAtLeast(260f * z)
        val totalH = ((normalizedNodes.maxOfOrNull { it.bottom } ?: nodeH) + canvasPadY).coerceAtLeast(150f * z)

        // E) Interaktive Badge-Positionen auf den direkten Verbindungslinien berechnen
        val badges = mutableListOf<TreeBadgeHotspot>()
        for (edge in treeEdges) {
            val nA = nodeById[edge.personAId] ?: continue
            val nB = nodeById[edge.personBId] ?: continue
            when (edge.kind) {
                TreeEdgeKind.PARTNER -> {
                    val leftN = if (nA.centerX <= nB.centerX) nA else nB
                    val rightN = if (leftN.person.id == nA.person.id) nB else nA
                    val sameRow = leftN.genLevel == rightN.genLevel
                    val betweenExists = sameRow && normalizedNodes.any {
                        it.genLevel == leftN.genLevel &&
                            it.person.id != leftN.person.id &&
                            it.person.id != rightN.person.id &&
                            it.centerX > leftN.centerX && it.centerX < rightN.centerX
                    }
                    val bx = (leftN.right + rightN.left) / 2f
                    val by = if (sameRow && !betweenExists) leftN.centerY else maxOf(leftN.bottom, rightN.bottom) + 14f * z
                    badges.add(
                        TreeBadgeHotspot(
                            key = "partner_${edge.personAId}_${edge.personBId}",
                            centerX = bx,
                            centerY = by,
                            personAId = edge.personAId,
                            personBId = edge.personBId,
                            fromId = edge.fromId,
                            toId = edge.toId,
                            label = edge.label,
                            badgeText = if (edge.label.startsWith("Ehe", true)) "💍" else "❤️",
                            accentColor = if (edge.label.startsWith("Ehe", true)) TreeGreen else AccentSteel,
                            alwaysVisible = true
                        )
                    )
                }
                TreeEdgeKind.PARENT_CHILD -> {
                    val pNode = edge.parentId?.let { nodeById[it] } ?: continue
                    val cNode = edge.childId?.let { nodeById[it] } ?: continue
                    val otherParents = directParentsOf(cNode.person.id).filter { it != pNode.person.id }
                    val xOffset = if (otherParents.isNotEmpty()) {
                        val otherNode = nodeById[otherParents.first()]
                        if (otherNode != null && pNode.centerX < otherNode.centerX) -14f * z else 14f * z
                    } else 0f
                    badges.add(
                        TreeBadgeHotspot(
                            key = "pc_${pNode.person.id}_${cNode.person.id}",
                            centerX = cNode.centerX + xOffset,
                            centerY = cNode.top - 14f * z,
                            personAId = edge.personAId,
                            personBId = edge.personBId,
                            fromId = edge.fromId,
                            toId = edge.toId,
                            label = edge.label,
                            badgeText = "✏️ ${shortRelationName(edge.label)}",
                            accentColor = AccentSteel,
                            alwaysVisible = false
                        )
                    )
                }
                TreeEdgeKind.SIBLING -> {
                    val sharedParentExists = directParentsOf(edge.personAId).any { it in directParentsOf(edge.personBId) }
                    val leftN = if (nA.centerX <= nB.centerX) nA else nB
                    val rightN = if (leftN.person.id == nA.person.id) nB else nA
                    val betweenExists = leftN.genLevel == rightN.genLevel && normalizedNodes.any {
                        it.genLevel == leftN.genLevel &&
                            it.person.id != leftN.person.id &&
                            it.person.id != rightN.person.id &&
                            it.centerX > leftN.centerX && it.centerX < rightN.centerX
                    }
                    val bx = if (!betweenExists && leftN.genLevel == rightN.genLevel) {
                        (leftN.right + rightN.left) / 2f
                    } else {
                        (leftN.centerX + rightN.centerX) / 2f
                    }
                    val by = if (!betweenExists && leftN.genLevel == rightN.genLevel) {
                        leftN.centerY - 14f * z
                    } else {
                        minOf(leftN.top, rightN.top) - 13f * z
                    }
                    badges.add(
                        TreeBadgeHotspot(
                            key = "sib_${edge.personAId}_${edge.personBId}",
                            centerX = bx,
                            centerY = by,
                            personAId = edge.personAId,
                            personBId = edge.personBId,
                            fromId = edge.fromId,
                            toId = edge.toId,
                            label = edge.label,
                            badgeText = if (editConnectionsMode) "✏️ 🤝" else "🤝",
                            accentColor = TreeGreen,
                            alwaysVisible = !sharedParentExists
                        )
                    )
                }
                TreeEdgeKind.EXTENDED -> {
                    badges.add(
                        TreeBadgeHotspot(
                            key = "ext_${edge.personAId}_${edge.personBId}",
                            centerX = (nA.centerX + nB.centerX) / 2f,
                            centerY = (nA.centerY + nB.centerY) / 2f,
                            personAId = edge.personAId,
                            personBId = edge.personBId,
                            fromId = edge.fromId,
                            toId = edge.toId,
                            label = edge.label,
                            badgeText = if (editConnectionsMode) "✏️ ${shortRelationName(edge.label)}" else shortRelationName(edge.label),
                            accentColor = ExtendedFamilyViolet,
                            alwaysVisible = true
                        )
                    )
                }
            }
        }

        Triple(normalizedNodes, totalW to totalH, badges)
    }

    val (positionedNodes, canvasDims, badgeHotspots) = layoutResult
    val (canvasWidthDp, canvasHeightDp) = canvasDims
    val nodeCoordsById = remember(positionedNodes) { positionedNodes.associateBy { it.person.id } }
    val levelCount = remember(positionedNodes) { positionedNodes.map { it.genLevel }.distinct().size.coerceAtLeast(1) }
    val maxRowCount = remember(positionedNodes) {
        positionedNodes.groupBy { it.genLevel }.values.maxOfOrNull { it.size } ?: 1
    }

    LaunchedEffect(rootPerson.id) {
        treePanX = 0f
        treePanY = 0f
        treeZoom = if (maxRowCount > 2 || levelCount > 3) {
            val widthScale = if (maxRowCount > 2) 2.35f / maxRowCount else 1.0f
            val heightScale = if (levelCount > 3) 3.2f / levelCount else 1.0f
            minOf(1.0f, widthScale, heightScale).coerceIn(0.45f, 1.0f)
        } else {
            1.0f
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        // 1. Aufgewertete Stammbaum-Steuerkarte
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            AccentSteel.copy(alpha = if (isLightMode) 0.08f else 0.14f),
                            CardSlate
                        )
                    ),
                    RoundedCornerShape(14.dp)
                )
                .border(1.dp, BorderSlate, RoundedCornerShape(14.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .background(TreeGreen.copy(alpha = 0.16f), RoundedCornerShape(8.dp))
                            .border(1.dp, TreeGreen.copy(alpha = 0.45f), RoundedCornerShape(8.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("🌳", fontSize = 14.sp, style = CenteredPillTextStyle)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "Familien-Stammbaum",
                                color = TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                            InfoHintIcon(
                                title = "Stammbaum",
                                text = "Farben:\n• Grün: Ehe-Partner\n• Blau: Partner & Eltern → Kind\n\nBedienung:\n• Mit 1 Finger verschieben, mit 2 Fingern zoomen.\n• Über „+ Neu“ oder „📋“ Verbindungen anlegen, ändern oder trennen."
                            )
                        }
                        Text(
                            text = "${positionedNodes.size} Pers. · $levelCount Ebenen · ${treeEdges.size} Linien",
                            color = TextSecondary,
                            fontSize = 10.5.sp,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            ContactSearchDropdown(
                persons = sortedPersons,
                selectedPersonId = rootPerson.id,
                onSelectPerson = { p ->
                    onSelectRoot(p.id)
                    treePanX = 0f
                    treePanY = 0f
                },
                showInlineAlphabet = true
            )

            // Kompakte 1-Zeilen-Werkzeugleiste (Zoomen per 2-Finger-Geste)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CompactButton("+ Neu") {
                    editModalState = TreeEditModalState(
                        originalAId = 0L,
                        originalBId = 0L,
                        fromId = -1L,
                        toId = -1L,
                        label = "Kind von",
                        isExisting = false
                    )
                }

                if (treeEdges.isNotEmpty()) {
                    CompactButton("📋 (${treeEdges.size})") {
                        showAllEdgesDialog = true
                    }
                }

                CompactButton("⛶") {
                    val widthScale = if (maxRowCount > 2) 2.35f / maxRowCount else 0.95f
                    val heightScale = if (levelCount > 3) 3.2f / levelCount else 1.0f
                    treeZoom = minOf(1.0f, widthScale, heightScale).coerceIn(0.42f, 1.0f)
                    treePanX = 0f
                    treePanY = 0f
                }
            }
        }

        if (editConnectionsMode) {
            val pickedFirst = firstPickedPersonId?.let { personMap[it] }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(AccentSteel.copy(alpha = 0.14f), RoundedCornerShape(8.dp))
                    .border(1.dp, AccentSteel, RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (pickedFirst == null) {
                        "✏️ Linie oder 2 Personen nacheinander antippen"
                    } else {
                        "1.: ${pickedFirst.name} → 2. Person wählen"
                    },
                    color = TextPrimary,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (pickedFirst != null) {
                    Spacer(modifier = Modifier.width(6.dp))
                    CompactButton("✕") { firstPickedPersonId = null }
                }
            }
        }

        // 2. Zoombarer & frei verschiebbarer 2D-Stammbaum mit Vektor-Canvas & echten Direkt-Linien
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 250.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(CardSlate, RoundedCornerShape(14.dp))
                .border(
                    width = if (editConnectionsMode) 1.5.dp else 1.dp,
                    color = if (editConnectionsMode) AccentSteel else BorderSlate,
                    shape = RoundedCornerShape(14.dp)
                )
                .pointerInput(Unit) {
                    val touchSlop = viewConfiguration.touchSlop
                    awaitEachGesture {
                        var pastTouchSlop = false
                        var panAccumulated = Offset.Zero
                        do {
                            val event = awaitPointerEvent()
                            val pressedCount = event.changes.count { it.pressed }
                            if (pressedCount >= 2) {
                                pastTouchSlop = true
                                val zoomChange = event.calculateZoom()
                                val panChange = event.calculatePan()
                                if (zoomChange != 1f || panChange != Offset.Zero) {
                                    treeZoom = (treeZoom * zoomChange).coerceIn(0.35f, 2.0f)
                                    treePanX += panChange.x
                                    treePanY += panChange.y
                                    event.changes.forEach { it.consume() }
                                }
                            } else if (pressedCount == 1) {
                                val panChange = event.calculatePan()
                                if (panChange != Offset.Zero) {
                                    if (!pastTouchSlop) {
                                        panAccumulated += panChange
                                        if (panAccumulated.getDistance() > touchSlop * 0.6f) {
                                            pastTouchSlop = true
                                            treePanX += panAccumulated.x
                                            treePanY += panAccumulated.y
                                            event.changes.forEach { it.consume() }
                                        }
                                    } else {
                                        treePanX += panChange.x
                                        treePanY += panChange.y
                                        event.changes.forEach { it.consume() }
                                    }
                                }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            val dotColor = BorderSlate.copy(alpha = if (isLightMode) 0.55f else 0.35f)
            Canvas(modifier = Modifier.matchParentSize()) {
                val stepPx = 22.dp.toPx()
                val rPx = 1.2.dp.toPx()
                var gx = stepPx / 2f
                while (gx < size.width) {
                    var gy = stepPx / 2f
                    while (gy < size.height) {
                        drawCircle(color = dotColor, radius = rPx, center = Offset(gx, gy))
                        gy += stepPx
                    }
                    gx += stepPx
                }
            }

            Box(
                modifier = Modifier
                    .padding(vertical = 8.dp)
                    .graphicsLayer(
                        translationX = treePanX,
                        translationY = treePanY
                    )
                    .width(canvasWidthDp.dp)
                    .height(canvasHeightDp.dp)
            ) {
                val z = treeZoom

                // 2A. Vektor-Beziehungslinien exakt gemäß den gespeicherten Beziehungen zeichnen
                Canvas(modifier = Modifier.matchParentSize()) {
                    val strokeMain = (2.5f * z).coerceIn(1.4f, 4.5f).dp.toPx()
                    val strokeSubtle = (2.0f * z).coerceIn(1.2f, 3.8f).dp.toPx()
                    val dotRadius = (3.4f * z).coerceIn(2.0f, 6.0f).dp.toPx()
                    val dashEffect = PathEffect.dashPathEffect(
                        floatArrayOf((7f * z).coerceAtLeast(4f).dp.toPx(), (5f * z).coerceAtLeast(3f).dp.toPx()),
                        0f
                    )

                    fun drawRoundedOrthogonalDrop(
                        startX: Float,
                        startY: Float,
                        endX: Float,
                        endY: Float,
                        midY: Float,
                        lineColor: Color,
                        strokePx: Float
                    ) {
                        val sx = startX.dp.toPx()
                        val sy = startY.dp.toPx()
                        val ex = endX.dp.toPx()
                        val ey = endY.dp.toPx()
                        val my = midY.dp.toPx()

                        if (abs(sx - ex) < 1.5f) {
                            drawLine(
                                color = lineColor,
                                start = Offset(sx, sy),
                                end = Offset(ex, ey),
                                strokeWidth = strokePx,
                                cap = StrokeCap.Round
                            )
                            return
                        }

                        val maxR = minOf(
                            abs(ex - sx) / 2f,
                            abs(my - sy) / 2f,
                            abs(ey - my) / 2f,
                            (10f * z).coerceAtLeast(4f).dp.toPx()
                        )
                        val dirX = if (ex > sx) 1f else -1f
                        val dirY1 = if (my >= sy) 1f else -1f
                        val dirY2 = if (ey >= my) 1f else -1f

                        val path = Path().apply {
                            moveTo(sx, sy)
                            lineTo(sx, my - dirY1 * maxR)
                            cubicTo(sx, my, sx, my, sx + dirX * maxR, my)
                            lineTo(ex - dirX * maxR, my)
                            cubicTo(ex, my, ex, my, ex, my + dirY2 * maxR)
                            lineTo(ex, ey)
                        }
                        drawPath(
                            path = path,
                            color = lineColor,
                            style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )
                    }

                    // 1) PARTNER- / EHE-PARTNER-Linien (Ehe-Partner grün, Partner blau)
                    for (edge in treeEdges.filter { it.kind == TreeEdgeKind.PARTNER }) {
                        val nA = nodeCoordsById[edge.personAId] ?: continue
                        val nB = nodeCoordsById[edge.personBId] ?: continue
                        val pairCol = if (edge.label.startsWith("Ehe", true)) TreeGreen else AccentSteel
                        val leftN = if (nA.centerX <= nB.centerX) nA else nB
                        val rightN = if (leftN.person.id == nA.person.id) nB else nA
                        val betweenExists = leftN.genLevel == rightN.genLevel && positionedNodes.any {
                            it.genLevel == leftN.genLevel &&
                                it.person.id != leftN.person.id &&
                                it.person.id != rightN.person.id &&
                                it.centerX > leftN.centerX && it.centerX < rightN.centerX
                        }
                        if (leftN.genLevel == rightN.genLevel && !betweenExists) {
                            if (rightN.left - leftN.right > 2f) {
                                val p1 = Offset(leftN.right.dp.toPx(), leftN.centerY.dp.toPx())
                                val p2 = Offset(rightN.left.dp.toPx(), rightN.centerY.dp.toPx())
                                drawLine(
                                    color = pairCol,
                                    start = p1,
                                    end = p2,
                                    strokeWidth = strokeMain,
                                    cap = StrokeCap.Round
                                )
                                drawCircle(pairCol, radius = dotRadius, center = p1)
                                drawCircle(pairCol, radius = dotRadius, center = p2)
                            }
                        } else {
                            val archY = (maxOf(leftN.bottom, rightN.bottom) + 14f * z).dp.toPx()
                            val sx = leftN.centerX.dp.toPx()
                            val sy = leftN.bottom.dp.toPx()
                            val ex = rightN.centerX.dp.toPx()
                            val ey = rightN.bottom.dp.toPx()
                            val p = Path().apply {
                                moveTo(sx, sy)
                                lineTo(sx, archY)
                                lineTo(ex, archY)
                                lineTo(ex, ey)
                            }
                            drawPath(p, pairCol, style = Stroke(width = strokeMain, cap = StrokeCap.Round, join = StrokeJoin.Round))
                        }
                    }

                    // 2) ELTERN -> KIND Linien (exakt gruppiert nach tatsächlichem Eltern-Set jedes Kindes!)
                    val childIdsWithParents = positionedNodes
                        .map { it.person.id }
                        .filter { directParentsOf(it).any { pId -> nodeCoordsById.containsKey(pId) } }

                    val childrenByParentKey = childIdsWithParents.groupBy { cId ->
                        directParentsOf(cId)
                            .filter { nodeCoordsById.containsKey(it) }
                            .sorted()
                            .joinToString(",")
                    }

                    val groupList = childrenByParentKey.entries.toList()
                    groupList.forEachIndexed { groupIdx, (_, groupChildren) ->
                        val cNodes = groupChildren.mapNotNull { nodeCoordsById[it] }.sortedBy { it.centerX }
                        if (cNodes.isEmpty()) return@forEachIndexed
                        val pNodes = directParentsOf(groupChildren.first())
                            .mapNotNull { nodeCoordsById[it] }
                            .sortedBy { it.centerX }
                        if (pNodes.isEmpty()) return@forEachIndexed

                        val laneShift = ((groupIdx % 3) - 1) * (5f * z)

                        if (pNodes.size == 2 && pNodes[0].genLevel == pNodes[1].genLevel && cNodes.all { it.genLevel > pNodes[0].genLevel }) {
                            val pLeft = pNodes[0]
                            val pRight = pNodes[1]
                            val originX = (pLeft.centerX + pRight.centerX) / 2f
                            val originY = pLeft.bottom + 12f * z
                            val joinY = originY.dp.toPx()
                            // Von JEDEM Elternteil führt eine eigene Linie nach unten und läuft mittig zusammen
                            listOf(pLeft, pRight).forEach { pn ->
                                val px = pn.centerX.dp.toPx()
                                val py = pn.bottom.dp.toPx()
                                val pPath = Path().apply {
                                    moveTo(px, py)
                                    lineTo(px, joinY)
                                    lineTo(originX.dp.toPx(), joinY)
                                }
                                drawPath(pPath, AccentSteel, style = Stroke(width = strokeMain, cap = StrokeCap.Round, join = StrokeJoin.Round))
                                drawCircle(AccentSteel, radius = dotRadius, center = Offset(px, py))
                            }
                            drawCircle(AccentSteel, radius = dotRadius * 0.85f, center = Offset(originX.dp.toPx(), joinY))

                            val targetMinTop = cNodes.minOf { it.top }
                            val minChannel = originY + 8f * z
                            val channelY = ((originY + targetMinTop) / 2f + laneShift)
                                .coerceIn(minChannel, (targetMinTop - 8f * z).coerceAtLeast(minChannel))

                            for (cn in cNodes) {
                                drawRoundedOrthogonalDrop(
                                    startX = originX,
                                    startY = originY,
                                    endX = cn.centerX,
                                    endY = cn.top,
                                    midY = channelY,
                                    lineColor = AccentSteel,
                                    strokePx = strokeMain
                                )
                                drawCircle(
                                    color = AccentSteel,
                                    radius = dotRadius,
                                    center = Offset(cn.centerX.dp.toPx(), cn.top.dp.toPx())
                                )
                            }
                        } else {
                            for (pn in pNodes) {
                                for (cn in cNodes) {
                                    if (pn.genLevel == cn.genLevel) {
                                        val topArchY = (minOf(pn.top, cn.top) - 10f * z)
                                        drawRoundedOrthogonalDrop(
                                            startX = pn.centerX,
                                            startY = pn.top,
                                            endX = cn.centerX,
                                            endY = cn.top,
                                            midY = topArchY,
                                            lineColor = AccentSteel,
                                            strokePx = strokeMain
                                        )
                                        drawCircle(AccentSteel, radius = dotRadius, center = Offset(pn.centerX.dp.toPx(), pn.top.dp.toPx()))
                                        drawCircle(AccentSteel, radius = dotRadius, center = Offset(cn.centerX.dp.toPx(), cn.top.dp.toPx()))
                                    } else {
                                        val upper = if (pn.centerY <= cn.centerY) pn else cn
                                        val lower = if (upper.person.id == pn.person.id) cn else pn
                                        val channelY = ((upper.bottom + lower.top) / 2f + laneShift)
                                            .coerceIn(upper.bottom + 8f * z, (lower.top - 8f * z).coerceAtLeast(upper.bottom + 8f * z))

                                        drawCircle(
                                            color = AccentSteel,
                                            radius = dotRadius,
                                            center = Offset(upper.centerX.dp.toPx(), upper.bottom.dp.toPx())
                                        )
                                        drawRoundedOrthogonalDrop(
                                            startX = upper.centerX,
                                            startY = upper.bottom,
                                            endX = lower.centerX,
                                            endY = lower.top,
                                            midY = channelY,
                                            lineColor = AccentSteel,
                                            strokePx = strokeMain
                                        )
                                        drawCircle(
                                            color = AccentSteel,
                                            radius = dotRadius,
                                            center = Offset(lower.centerX.dp.toPx(), lower.top.dp.toPx())
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 3) GESCHWISTER-Linien
                    for (edge in treeEdges.filter { it.kind == TreeEdgeKind.SIBLING }) {
                        val sharedParentExists = directParentsOf(edge.personAId).any { it in directParentsOf(edge.personBId) }
                        if (sharedParentExists && !editConnectionsMode) continue
                        val nA = nodeCoordsById[edge.personAId] ?: continue
                        val nB = nodeCoordsById[edge.personBId] ?: continue
                        val leftN = if (nA.centerX <= nB.centerX) nA else nB
                        val rightN = if (leftN.person.id == nA.person.id) nB else nA
                        val betweenExists = leftN.genLevel == rightN.genLevel && positionedNodes.any {
                            it.genLevel == leftN.genLevel &&
                                it.person.id != leftN.person.id &&
                                it.person.id != rightN.person.id &&
                                it.centerX > leftN.centerX && it.centerX < rightN.centerX
                        }
                        if (leftN.genLevel == rightN.genLevel && !betweenExists) {
                            val lineY = (leftN.centerY - 14f * z).dp.toPx()
                            val p1 = Offset(leftN.right.dp.toPx(), lineY)
                            val p2 = Offset(rightN.left.dp.toPx(), lineY)
                            drawLine(
                                color = TreeGreen,
                                start = p1,
                                end = p2,
                                strokeWidth = strokeSubtle,
                                cap = StrokeCap.Round,
                                pathEffect = if (sharedParentExists) dashEffect else null
                            )
                            drawCircle(TreeGreen, radius = dotRadius * 0.85f, center = p1)
                            drawCircle(TreeGreen, radius = dotRadius * 0.85f, center = p2)
                        } else {
                            val archTopY = (minOf(leftN.top, rightN.top) - 13f * z).dp.toPx()
                            val sx = leftN.centerX.dp.toPx()
                            val sy = leftN.top.dp.toPx()
                            val ex = rightN.centerX.dp.toPx()
                            val ey = rightN.top.dp.toPx()
                            val sibPath = Path().apply {
                                moveTo(sx, sy)
                                lineTo(sx, archTopY)
                                lineTo(ex, archTopY)
                                lineTo(ex, ey)
                            }
                            drawPath(
                                path = sibPath,
                                color = TreeGreen,
                                style = Stroke(
                                    width = strokeSubtle,
                                    cap = StrokeCap.Round,
                                    join = StrokeJoin.Round,
                                    pathEffect = dashEffect
                                )
                            )
                        }
                    }

                    // 4) WEITERE DIREKTE FAMILIEN-VERBINDUNGEN
                    for (edge in treeEdges.filter { it.kind == TreeEdgeKind.EXTENDED }) {
                        val nA = nodeCoordsById[edge.personAId] ?: continue
                        val nB = nodeCoordsById[edge.personBId] ?: continue
                        val upper = if (nA.centerY <= nB.centerY) nA else nB
                        val lower = if (upper.person.id == nA.person.id) nB else nA

                        val start = if (upper.genLevel == lower.genLevel) {
                            Offset(
                                if (upper.centerX <= lower.centerX) upper.right.dp.toPx() else upper.left.dp.toPx(),
                                upper.centerY.dp.toPx()
                            )
                        } else {
                            Offset(upper.centerX.dp.toPx(), upper.bottom.dp.toPx())
                        }
                        val end = if (upper.genLevel == lower.genLevel) {
                            Offset(
                                if (upper.centerX <= lower.centerX) lower.left.dp.toPx() else lower.right.dp.toPx(),
                                lower.centerY.dp.toPx()
                            )
                        } else {
                            Offset(lower.centerX.dp.toPx(), lower.top.dp.toPx())
                        }

                        val midY = (start.y + end.y) / 2f
                        val curve = Path().apply {
                            moveTo(start.x, start.y)
                            cubicTo(start.x, midY, end.x, midY, end.x, end.y)
                        }
                        drawPath(
                            path = curve,
                            color = ExtendedFamilyViolet,
                            style = Stroke(width = strokeSubtle, cap = StrokeCap.Round, pathEffect = dashEffect)
                        )
                        drawCircle(ExtendedFamilyViolet, radius = dotRadius * 0.85f, center = start)
                        drawCircle(ExtendedFamilyViolet, radius = dotRadius * 0.85f, center = end)
                    }
                }

                // 2B. Aufgewertete Genealogie-Knotenkarten
                val cornerRad = (12f * z).coerceAtLeast(5f).dp
                val padH = (7f * z).coerceAtLeast(3f).dp
                val padV = (5f * z).coerceAtLeast(2f).dp
                val avatarSize = (24f * z).roundToInt().coerceIn(13, 42)
                val nameFontSize = (11.5f * z).coerceIn(6.5f, 21f).sp
                val nameLineHeight = (13.2f * z).coerceIn(7.5f, 24f).sp
                val roleFontSize = (9.5f * z).coerceIn(5.5f, 17f).sp
                val subDateFontSize = (8.8f * z).coerceIn(5f, 15f).sp

                for (node in positionedNodes) {
                    val member = node.person
                    val isRoot = member.id == rootPerson.id
                    val isPickedFirst = firstPickedPersonId == member.id
                    val roleText = node.roleText
                    val isMarriedNode = treeEdges.any {
                        it.kind == TreeEdgeKind.PARTNER &&
                            (it.personAId == member.id || it.personBId == member.id) &&
                            it.label.startsWith("Ehe", true)
                    }
                    val isUnmarriedPartnerNode = !isMarriedNode && treeEdges.any {
                        it.kind == TreeEdgeKind.PARTNER &&
                            (it.personAId == member.id || it.personBId == member.id)
                    }

                    val accentCol = when {
                        isPickedFirst -> WarnAmber
                        isMarriedNode -> TreeGreen
                        isUnmarriedPartnerNode -> AccentSteel
                        isRoot -> AccentSteel
                        roleText == "Mutter" || roleText == "Vater" || roleText == "Elternteil" || roleText == "Oma/Opa" -> AccentSteel
                        else -> TreeGreen
                    }
                    val cardBorderCol = when {
                        isPickedFirst -> WarnAmber
                        isMarriedNode -> TreeGreen
                        isUnmarriedPartnerNode -> AccentSteel
                        isRoot -> AccentSteel
                        else -> BorderSlate
                    }
                    val cardBorderWidth = when {
                        isRoot || isPickedFirst -> (2.2f * z).coerceAtLeast(1.3f).dp
                        isMarriedNode || isUnmarriedPartnerNode -> (1.7f * z).coerceAtLeast(1.1f).dp
                        else -> (1.1f * z).coerceAtLeast(0.8f).dp
                    }

                    val birthYearLabel = remember(member.birthdayIso) {
                        val b = member.birthdayIso?.trim().orEmpty()
                        if (b.length >= 10 && !b.startsWith("--") && !b.startsWith("WEEKLY:") && !b.startsWith("REPEAT:")) {
                            runCatching {
                                val bd = LocalDate.parse(b.substring(0, 10))
                                val age = java.time.Period.between(bd, LocalDate.now()).years
                                if (age in 0..130) "$age Jahre" else null
                            }.getOrNull()
                        } else null
                    }

                    Box(
                        modifier = Modifier
                            .offset(x = node.left.dp, y = node.top.dp)
                            .width(node.width.dp)
                            .height(node.height.dp)
                            .clip(RoundedCornerShape(cornerRad))
                            .background(
                                Brush.verticalGradient(
                                    listOf(
                                        if (isRoot) RootNodeBg else BgSlate,
                                        CardSlate
                                    )
                                ),
                                RoundedCornerShape(cornerRad)
                            )
                            .border(
                                width = cardBorderWidth,
                                color = cardBorderCol,
                                shape = RoundedCornerShape(cornerRad)
                            )
                            .clickable {
                                if (editConnectionsMode) {
                                    val first = firstPickedPersonId
                                    when {
                                        first == null -> firstPickedPersonId = member.id
                                        first == member.id -> firstPickedPersonId = null
                                        else -> {
                                            openConnectionEditorForPair(first, member.id)
                                            firstPickedPersonId = null
                                        }
                                    }
                                } else {
                                    onOpenDetails(member)
                                }
                            }
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height((3.2f * z).coerceAtLeast(2f).dp)
                                .background(accentCol)
                                .align(Alignment.TopCenter)
                        )

                        if (!isRoot && !editConnectionsMode && z >= 0.65f) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(top = (4f * z).dp, end = (4f * z).dp)
                                    .size((18f * z).coerceAtLeast(13f).dp)
                                    .clip(CircleShape)
                                    .background(BtnBg.copy(alpha = 0.85f), CircleShape)
                                    .clickable {
                                        onSelectRoot(member.id)
                                        treePanX = 0f
                                        treePanY = 0f
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "🎯",
                                    fontSize = (8.5f * z).coerceAtLeast(6f).sp,
                                    style = CenteredPillTextStyle,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = padH, vertical = padV),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            PersonAvatar(
                                name = member.name,
                                photoBase64 = member.photoBase64,
                                sizeDp = avatarSize
                            )
                            Spacer(modifier = Modifier.height((2.5f * z).coerceAtLeast(1f).dp))

                            Text(
                                text = member.name,
                                color = TextPrimary,
                                fontSize = nameFontSize,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center,
                                lineHeight = nameLineHeight,
                                maxLines = 2
                            )

                            if (birthYearLabel != null && z >= 0.45f) {
                                Text(
                                    text = birthYearLabel,
                                    color = TextMuted,
                                    fontSize = subDateFontSize,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }

                            Spacer(modifier = Modifier.height((2f * z).coerceAtLeast(1f).dp))
                            Box(
                                modifier = Modifier
                                    .background(accentCol.copy(alpha = 0.14f), RoundedCornerShape((6f * z).coerceAtLeast(3f).dp))
                                    .padding(horizontal = (6f * z).coerceAtLeast(3f).dp, vertical = (1.5f * z).coerceAtLeast(1f).dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (isRoot) "⭐ Fokus" else roleText,
                                    color = accentCol,
                                    fontSize = roleFontSize,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center,
                                    style = CenteredPillTextStyle,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }

                // 2C. Antippbare Verbindungs-Badges direkt auf den Linien
                val visibleBadges = badgeHotspots.filter { it.alwaysVisible || editConnectionsMode }
                for (badge in visibleBadges) {
                    val pillW = (if (badge.badgeText.length > 3) 68f else 28f) * z
                    val pillH = 20f * z
                    Box(
                        modifier = Modifier
                            .offset(
                                x = (badge.centerX - pillW / 2f).dp,
                                y = (badge.centerY - pillH / 2f).dp
                            )
                            .widthIn(min = (24f * z).dp)
                            .height(pillH.dp)
                            .clip(RoundedCornerShape((10f * z).coerceAtLeast(5f).dp))
                            .background(CardSlate, RoundedCornerShape((10f * z).coerceAtLeast(5f).dp))
                            .border(
                                width = (1.2f * z).coerceAtLeast(0.9f).dp,
                                color = badge.accentColor,
                                shape = RoundedCornerShape((10f * z).coerceAtLeast(5f).dp)
                            )
                            .clickable {
                                openConnectionEditorForPair(badge.fromId, badge.toId)
                            }
                            .padding(horizontal = (5f * z).coerceAtLeast(2f).dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = badge.badgeText,
                            color = badge.accentColor,
                            fontSize = (9.5f * z).coerceIn(6f, 16f).sp,
                            fontWeight = FontWeight.Bold,
                            style = CenteredPillTextStyle,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }

        // 3. Nicht verbundene Kontakte anzeigen (1-Tipp zum Verknüpfen)
        val unconnected = remember(sortedPersons, generationByPersonId) {
            sortedPersons.filter { !generationByPersonId.containsKey(it.id) }
        }
        if (unconnected.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CardSlate, RoundedCornerShape(12.dp))
                    .border(1.dp, BorderSlate, RoundedCornerShape(12.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        "🔗 Nicht verknüpft (${unconnected.size})",
                        color = TextSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false
                    )
                    InfoHintIcon(
                        title = "Direkt verknüpfen",
                        text = "Tippe auf einen Namen, um ihn direkt mit ${rootPerson.name} im Stammbaum zu verbinden."
                    )
                }
                ContactSearchDropdown(
                    persons = unconnected,
                    selectedPersonId = null,
                    onSelectPerson = { up -> openConnectionEditorForPair(up.id, rootPerson.id) },
                    placeholderText = "🔎 Verknüpfen",
                    showInlineAlphabet = true
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(unconnected, key = { it.id }) { up ->
                        Box(
                            modifier = Modifier
                                .background(BgSlate, RoundedCornerShape(8.dp))
                                .border(1.dp, BorderSlate, RoundedCornerShape(8.dp))
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { openConnectionEditorForPair(up.id, rootPerson.id) }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "➕ ${formatLastNameFirst(up.name)}",
                                color = AccentSteel,
                                fontSize = 12.sp,
                                textAlign = TextAlign.Center,
                                style = CenteredPillTextStyle,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }
        }
    }

    // Dialog A: Manuelle Verbindungs-Bearbeitung direkt im Stammbaum
    editModalState?.let { modal ->
        var selFromId by remember(modal) { mutableStateOf(modal.fromId) }
        var selToId by remember(modal) { mutableStateOf(modal.toId) }
        var selLabel by remember(modal) { mutableStateOf(modal.label) }
        var alsoLinkCoParent by remember(modal) { mutableStateOf(!modal.isExisting) }
        val fromPerson = personMap[selFromId]
        val toPerson = personMap[selToId]

        fun extractBirthYear(birthdayIso: String?): Int? {
            val b = birthdayIso?.trim().orEmpty()
            if (b.length < 4 || b.startsWith("--") || b.startsWith("WEEKLY:") || b.startsWith("REPEAT:")) return null
            return b.substring(0, 4).toIntOrNull()?.takeIf { it in 1850..2100 }
        }

        val isParentRel = isDirectParentLabel(selLabel)
        val isChildRel = isDirectChildLabel(selLabel)
        val parentPerson = when {
            isParentRel -> fromPerson
            isChildRel -> toPerson
            else -> null
        }
        val childPerson = when {
            isParentRel -> toPerson
            isChildRel -> fromPerson
            else -> null
        }
        val coParentCandidate = remember(parentPerson?.id, childPerson?.id, allCanonicalEdges) {
            val pId = parentPerson?.id ?: return@remember null
            val cId = childPerson?.id ?: return@remember null
            val partnerId = allCanonicalEdges
                .firstOrNull { it.kind == TreeEdgeKind.PARTNER && (it.personAId == pId || it.personBId == pId) }
                ?.let { if (it.personAId == pId) it.personBId else it.personAId }
                ?: return@remember null
            if (partnerId == cId) return@remember null
            val alreadyLinked = allCanonicalEdges.any {
                it.kind == TreeEdgeKind.PARENT_CHILD && it.parentId == partnerId && it.childId == cId
            }
            if (alreadyLinked) null else personMap[partnerId]
        }
        val parentYear = extractBirthYear(parentPerson?.birthdayIso)
        val childYear = extractBirthYear(childPerson?.birthdayIso)
        val ageWarning = parentPerson != null && childPerson != null &&
            parentYear != null && childYear != null && childYear <= parentYear

        Dialog(
            onDismissRequest = { editModalState = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth(0.94f)
                    .widthIn(max = 420.dp)
                    .background(CardSlate, RoundedCornerShape(16.dp))
                    .border(1.5.dp, AccentSteel, RoundedCornerShape(16.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (modal.isExisting) "✏️ Verbindung im Stammbaum ändern" else "➕ Neue Stammbaum-Verbindung",
                        color = TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState())
                    )
                    CompactButton("✕") { editModalState = null }
                }
                HorizontalDivider(color = BorderSlate)

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    Text("1. Person:", color = TextSecondary, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                    ContactSearchDropdown(
                        persons = sortedPersons,
                        selectedPersonId = selFromId.takeIf { it > 0L },
                        onSelectPerson = { p ->
                            if (p.id == selToId) selToId = selFromId
                            selFromId = p.id
                        },
                        placeholderText = "🔎 1. Person wählen",
                        showInlineAlphabet = false
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Beziehung:", color = TextSecondary, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                        CompactButton("⇄ Tauschen") {
                            val tmp = selFromId
                            selFromId = selToId
                            selToId = tmp
                        }
                    }

                    RelationPresetDropdownBox(
                        selectedLabel = selLabel,
                        onSelectLabel = { selLabel = it }
                    )

                    Text("2. Person:", color = TextSecondary, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                    ContactSearchDropdown(
                        persons = sortedPersons.filter { it.id != selFromId },
                        selectedPersonId = selToId.takeIf { it > 0L },
                        onSelectPerson = { p -> selToId = p.id },
                        placeholderText = "🔎 2. Person wählen",
                        showInlineAlphabet = false
                    )

                    if (fromPerson != null && toPerson != null) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(AccentSteel.copy(alpha = 0.12f), RoundedCornerShape(10.dp))
                                .border(1.dp, AccentSteel.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            when {
                                parentPerson != null && childPerson != null -> {
                                    Text(
                                        text = "⬆️ Oben (Eltern): ${parentPerson.name}",
                                        color = AccentSteel,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "⬇️ Unten (Kind): ${childPerson.name}",
                                        color = TreeGreen,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                isPartnerRelation(selLabel) -> {
                                    Text(
                                        text = "❤️ Paar (gleiche Ebene): ${fromPerson.name} ❤️ ${toPerson.name}",
                                        color = PartnerRose,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                isSiblingRelation(selLabel) -> {
                                    Text(
                                        text = "🤝 Geschwister (nebeneinander): ${fromPerson.name} ↔ ${toPerson.name}",
                                        color = TreeGreen,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                else -> {
                                    Text(
                                        text = "Vorschau: ${fromPerson.name} ist „$selLabel“ ${toPerson.name}",
                                        color = TextPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }

                        if (ageWarning && parentPerson != null && childPerson != null && parentYear != null && childYear != null) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(WarnAmber.copy(alpha = 0.14f), RoundedCornerShape(10.dp))
                                    .border(1.dp, WarnAmber.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                                    .padding(horizontal = 10.dp, vertical = 7.dp)
                            ) {
                                Text(
                                    text = "⚠️ ${childPerson.name} ($childYear) ist älter als ${parentPerson.name} ($parentYear) – Richtung evtl. mit „⇄ Tauschen“ drehen!",
                                    color = WarnAmber,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        if (coParentCandidate != null && childPerson != null) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(PartnerRose.copy(alpha = 0.10f), RoundedCornerShape(10.dp))
                                    .border(1.dp, PartnerRose.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                                    .clickable { alsoLinkCoParent = !alsoLinkCoParent }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = if (alsoLinkCoParent) "☑" else "☐",
                                    color = PartnerRose,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Auch als Kind von Partner (${coParentCandidate.name}) verknüpfen",
                                    color = TextPrimary,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = BorderSlate)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (modal.isExisting && modal.originalAId > 0L && modal.originalBId > 0L) {
                        DangerActionButton("🗑️ Trennen") {
                            onDeleteRelationPair(modal.originalAId, modal.originalBId)
                            editModalState = null
                        }
                    } else {
                        CompactButton("Abbrechen") { editModalState = null }
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    PrimaryActionButton("✓ Speichern") {
                        if (selFromId > 0L && selToId > 0L && selFromId != selToId) {
                            if (modal.isExisting && modal.originalAId > 0L && modal.originalBId > 0L) {
                                onReplaceRelation(modal.originalAId, modal.originalBId, selFromId, selToId, selLabel)
                            } else {
                                onUpsertRelation(selFromId, selToId, selLabel)
                            }
                            if (alsoLinkCoParent && coParentCandidate != null && childPerson != null) {
                                onUpsertRelation(coParentCandidate.id, childPerson.id, "Elternteil von")
                            }
                            editModalState = null
                        }
                    }
                }
            }
        }
    }

    // Dialog B: Übersicht aller Linien im aktuellen Stammbaum zum schnellen Ändern oder Trennen
    if (showAllEdgesDialog) {
        Dialog(
            onDismissRequest = { showAllEdgesDialog = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth(0.94f)
                    .widthIn(max = 430.dp)
                    .heightIn(max = 520.dp)
                    .background(CardSlate, RoundedCornerShape(16.dp))
                    .border(1.5.dp, BorderSlate, RoundedCornerShape(16.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "📋 Alle Stammbaum-Verbindungen (${treeEdges.size})",
                        color = TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState())
                    )
                    CompactButton("✕") { showAllEdgesDialog = false }
                }
                HorizontalDivider(color = BorderSlate)

                if (autoCorrectedEdges.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(9.dp))
                            .background(WarnAmber.copy(alpha = 0.14f), RoundedCornerShape(9.dp))
                            .border(1.dp, WarnAmber.copy(alpha = 0.55f), RoundedCornerShape(9.dp))
                            .clickable {
                                autoCorrectedEdges.forEach { edge ->
                                    val pId = edge.parentId ?: return@forEach
                                    val cId = edge.childId ?: return@forEach
                                    onReplaceRelation(edge.personAId, edge.personBId, pId, cId, "Elternteil von")
                                }
                            }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "🔧 ${autoCorrectedEdges.size} verdrehte Eltern-Kind-Linie(n) erkannt – hier tippen zum dauerhaften Korrigieren",
                            color = WarnAmber,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    treeEdges.forEach { edge ->
                        val pFrom = personMap[edge.fromId]
                        val pTo = personMap[edge.toId]
                        if (pFrom != null && pTo != null) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(BgSlate, RoundedCornerShape(9.dp))
                                    .border(1.dp, BorderSlate, RoundedCornerShape(9.dp))
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${pFrom.name} ➔ ${edge.label} ${pTo.name}",
                                    color = TextPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier
                                        .weight(1f)
                                        .horizontalScroll(rememberScrollState())
                                )
                                CompactButton("✏️") {
                                    showAllEdgesDialog = false
                                    openConnectionEditorForPair(edge.fromId, edge.toId)
                                }
                                Box(
                                    modifier = Modifier
                                        .size(26.dp)
                                        .background(PartnerRose.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
                                        .border(1.dp, PartnerRose.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable {
                                            onDeleteRelationPair(edge.personAId, edge.personBId)
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("🗑️", fontSize = 11.sp, style = CenteredPillTextStyle, maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = BorderSlate)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CompactButton("+ Neu") {
                        showAllEdgesDialog = false
                        editModalState = TreeEditModalState(
                            originalAId = 0L,
                            originalBId = 0L,
                            fromId = -1L,
                            toId = -1L,
                            label = "Kind von",
                            isExisting = false
                        )
                    }
                    PrimaryActionButton("Fertig") { showAllEdgesDialog = false }
                }
            }
        }
    }
}

@Composable
fun ChannelButton(
    channel: String,
    labelOverride: String? = null,
    isPrimary: Boolean = false,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .background(if (isPrimary) Color(0xFF0284C7) else BtnBg, RoundedCornerShape(6.dp))
            .border(1.dp, if (isPrimary) AccentSteel else BorderSlate, RoundedCornerShape(6.dp))
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)
    ) {
        ChannelSymbolIcon(channel)
        Text(
            text = labelOverride ?: channel,
            color = if (isPrimary) Color.White else TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            style = CenteredPillTextStyle,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
fun ChannelSymbolIcon(channel: String) {
    val iconColor = when (channel) {
        "WhatsApp" -> Color(0xFF25D366)
        "SMS" -> Color(0xFF38BDF8)
        "Anruf" -> Color(0xFF22C55E)
        "Mail" -> Color(0xFFF59E0B)
        "Telegram" -> Color(0xFF2AABEE)
        "Signal" -> Color(0xFF3A76F0)
        "Threema" -> Color(0xFF05A63F)
        "Messenger" -> Color(0xFF00B2FF)
        "Instagram" -> Color(0xFFE1306C)
        "Viber" -> Color(0xFF7360F2)
        else -> AccentSteel
    }

    Canvas(modifier = Modifier.size(14.dp)) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = 2.2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (channel) {
            "WhatsApp", "Signal", "Viber" -> {
                // Sprechblasen-Symbol
                drawCircle(color = iconColor, radius = w * 0.42f, center = Offset(w * 0.52f, h * 0.48f), style = stroke)
                val tail = Path().apply {
                    moveTo(w * 0.25f, h * 0.72f)
                    lineTo(w * 0.12f, h * 0.92f)
                    lineTo(w * 0.42f, h * 0.82f)
                }
                drawPath(tail, color = iconColor, style = stroke)
            }
            "SMS" -> {
                // Eckige Nachrichtenblase
                drawRoundRect(
                    color = iconColor,
                    topLeft = Offset(w * 0.1f, h * 0.15f),
                    size = Size(w * 0.8f, h * 0.58f),
                    style = stroke
                )
                drawLine(iconColor, Offset(w * 0.25f, h * 0.73f), Offset(w * 0.15f, h * 0.92f), strokeWidth = 2.2f)
            }
            "Anruf" -> {
                // Telefonhörer-Symbol
                val phonePath = Path().apply {
                    moveTo(w * 0.2f, h * 0.25f)
                    lineTo(w * 0.38f, h * 0.25f)
                    lineTo(w * 0.45f, h * 0.45f)
                    lineTo(w * 0.35f, h * 0.55f)
                    lineTo(w * 0.45f, h * 0.65f)
                    lineTo(w * 0.55f, h * 0.55f)
                    lineTo(w * 0.75f, h * 0.62f)
                    lineTo(w * 0.75f, h * 0.8f)
                    lineTo(w * 0.5f, h * 0.8f)
                    lineTo(w * 0.2f, h * 0.5f)
                    close()
                }
                drawPath(phonePath, color = iconColor, style = stroke)
            }
            "Mail" -> {
                // Briefumschlag-Symbol
                drawRect(
                    color = iconColor,
                    topLeft = Offset(w * 0.1f, h * 0.22f),
                    size = Size(w * 0.8f, h * 0.56f),
                    style = stroke
                )
                val flap = Path().apply {
                    moveTo(w * 0.1f, h * 0.25f)
                    lineTo(w * 0.5f, h * 0.55f)
                    lineTo(w * 0.9f, h * 0.25f)
                }
                drawPath(flap, color = iconColor, style = stroke)
            }
            "Telegram" -> {
                // Papierflieger-Symbol
                val plane = Path().apply {
                    moveTo(w * 0.9f, h * 0.15f)
                    lineTo(w * 0.1f, h * 0.5f)
                    lineTo(w * 0.45f, h * 0.62f)
                    lineTo(w * 0.65f, h * 0.88f)
                    close()
                }
                drawPath(plane, color = iconColor, style = stroke)
            }
            else -> {
                drawCircle(color = iconColor, radius = w * 0.4f, style = stroke)
            }
        }
    }
}

private val BIRTHDAY_MONTH_NAMES_DE = listOf(
    "Januar", "Februar", "März", "April", "Mai", "Juni",
    "Juli", "August", "September", "Oktober", "November", "Dezember"
)

@Composable
fun BirthdayCalendarPickerDialog(
    initialValue: String,
    initialIncludeYear: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val today = remember { LocalDate.now() }
    val normIso = remember(initialValue) {
        ContactResolver.normalizeBirthdayIso(initialValue, preferDayFirstForTwoPartDash = true)
    }
    val initParts = remember(normIso) {
        when {
            normIso != null && normIso.startsWith("--") -> {
                val p = normIso.removePrefix("--").split("-")
                Triple(1990, p.getOrNull(0)?.toIntOrNull() ?: today.monthValue, p.getOrNull(1)?.toIntOrNull() ?: today.dayOfMonth)
            }
            normIso != null -> {
                val p = normIso.split("-")
                Triple(
                    p.getOrNull(0)?.toIntOrNull() ?: 1990,
                    p.getOrNull(1)?.toIntOrNull() ?: today.monthValue,
                    p.getOrNull(2)?.toIntOrNull() ?: today.dayOfMonth
                )
            }
            else -> Triple(1990, today.monthValue, today.dayOfMonth)
        }
    }

    var includeYear by remember { mutableStateOf(initialIncludeYear) }
    var selectedYear by remember { mutableStateOf(initParts.first.coerceIn(1900, today.year)) }
    var selectedMonth by remember { mutableStateOf(initParts.second.coerceIn(1, 12)) }
    var selectedDay by remember { mutableStateOf(initParts.third.coerceIn(1, 31)) }
    var monthMenuExpanded by remember { mutableStateOf(false) }
    var yearMenuExpanded by remember { mutableStateOf(false) }

    val maxDaysInMonth = remember(selectedMonth, selectedYear, includeYear) {
        val isLeap = !includeYear || java.time.Year.isLeap(selectedYear.toLong())
        java.time.Month.of(selectedMonth).length(isLeap)
    }
    val clampedDay = selectedDay.coerceIn(1, maxDaysInMonth)
    if (selectedDay != clampedDay) {
        selectedDay = clampedDay
    }

    val previewFormatted = remember(clampedDay, selectedMonth, selectedYear, includeYear) {
        val dStr = clampedDay.toString().padStart(2, '0')
        val mStr = selectedMonth.toString().padStart(2, '0')
        if (includeYear) "$dStr.$mStr.$selectedYear" else "$dStr.$mStr."
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 370.dp)
                .background(CardSlate, RoundedCornerShape(16.dp))
                .border(1.5.dp, BorderSlate, RoundedCornerShape(16.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "🎂 Geburtstag",
                    color = TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CompactButton(if (!includeYear) "✓ Ohne Jahr" else "Ohne Jahr") {
                        includeYear = false
                    }
                    CompactButton(if (includeYear) "✓ Mit Jahr" else "Mit Jahr") {
                        includeYear = true
                    }
                }
            }

            HorizontalDivider(color = BorderSlate)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CompactButton("◀") {
                    if (selectedMonth == 1) {
                        selectedMonth = 12
                        if (includeYear && selectedYear > 1900) selectedYear -= 1
                    } else {
                        selectedMonth -= 1
                    }
                }
                Box(modifier = Modifier.weight(1.2f)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(BgSlate, RoundedCornerShape(8.dp))
                            .border(1.dp, BorderSlate, RoundedCornerShape(8.dp))
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { monthMenuExpanded = true }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            BIRTHDAY_MONTH_NAMES_DE[selectedMonth - 1],
                            color = TextPrimary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text("▼", color = AccentSteel, fontSize = 10.sp, maxLines = 1, softWrap = false)
                    }
                    DropdownMenu(
                        expanded = monthMenuExpanded,
                        onDismissRequest = { monthMenuExpanded = false },
                        modifier = Modifier
                            .heightIn(max = 280.dp)
                            .background(CardSlate)
                    ) {
                        BIRTHDAY_MONTH_NAMES_DE.forEachIndexed { idx, mName ->
                            val mNum = idx + 1
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        mName,
                                        color = if (mNum == selectedMonth) AccentSteel else TextPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = if (mNum == selectedMonth) FontWeight.Bold else FontWeight.Normal,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                },
                                onClick = {
                                    selectedMonth = mNum
                                    monthMenuExpanded = false
                                }
                            )
                        }
                    }
                }
                if (includeYear) {
                    Box(modifier = Modifier.weight(0.85f)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(BgSlate, RoundedCornerShape(8.dp))
                                .border(1.dp, BorderSlate, RoundedCornerShape(8.dp))
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { yearMenuExpanded = true }
                                .padding(horizontal = 9.dp, vertical = 7.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                selectedYear.toString(),
                                color = TextPrimary,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false
                            )
                            Text("▼", color = AccentSteel, fontSize = 10.sp, maxLines = 1, softWrap = false)
                        }
                        DropdownMenu(
                            expanded = yearMenuExpanded,
                            onDismissRequest = { yearMenuExpanded = false },
                            modifier = Modifier
                                .heightIn(max = 280.dp)
                                .background(CardSlate)
                        ) {
                            for (yr in today.year downTo 1900) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            yr.toString(),
                                            color = if (yr == selectedYear) AccentSteel else TextPrimary,
                                            fontSize = 13.sp,
                                            fontWeight = if (yr == selectedYear) FontWeight.Bold else FontWeight.Normal,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    },
                                    onClick = {
                                        selectedYear = yr
                                        yearMenuExpanded = false
                                    }
                                )
                            }
                        }
                    }
                }
                CompactButton("▶") {
                    if (selectedMonth == 12) {
                        selectedMonth = 1
                        if (includeYear && selectedYear < today.year) selectedYear += 1
                    } else {
                        selectedMonth += 1
                    }
                }
            }

            if (includeYear) {
                Row(modifier = Modifier.fillMaxWidth()) {
                    listOf("Mo", "Di", "Mi", "Do", "Fr", "Sa", "So").forEach { wd ->
                        Text(
                            text = wd,
                            color = TextMuted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            val startOffset = if (includeYear) {
                LocalDate.of(selectedYear, selectedMonth, 1).dayOfWeek.value - 1
            } else {
                0
            }
            val totalSlots = startOffset + maxDaysInMonth
            val rowCount = (totalSlots + 6) / 7

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (r in 0 until rowCount) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        for (c in 0 until 7) {
                            val cellIndex = r * 7 + c
                            val dayNum = cellIndex - startOffset + 1
                            if (dayNum in 1..maxDaysInMonth) {
                                val isSel = dayNum == clampedDay
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(34.dp)
                                        .background(
                                            if (isSel) AccentSteel else BgSlate,
                                            RoundedCornerShape(8.dp)
                                        )
                                        .border(
                                            1.dp,
                                            if (isSel) AccentSteel else BorderSlate,
                                            RoundedCornerShape(8.dp)
                                        )
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { selectedDay = dayNum },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = dayNum.toString(),
                                        color = if (isSel) Color.White else TextPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                                        style = CenteredPillTextStyle,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            } else {
                                Spacer(modifier = Modifier.weight(1f).height(34.dp))
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = BorderSlate)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "🎂 $previewFormatted",
                    color = AccentSteel,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (initialValue.isNotBlank()) {
                        DangerActionButton("🗑️") {
                            onConfirm("")
                        }
                    }
                    CompactButton("Abbrechen") { onDismiss() }
                    PrimaryActionButton("✓ OK") {
                        onConfirm(previewFormatted)
                    }
                }
            }
        }
    }
}

@Composable
fun DateInputWithCalendar(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String? = null,
    allowWithoutYear: Boolean = false
) {
    val context = LocalContext.current
    var showBirthdayPicker by remember { mutableStateOf(false) }
    var pickerInitialIncludeYear by remember { mutableStateOf(true) }

    val normalizedBday = remember(value, allowWithoutYear) {
        if (allowWithoutYear) {
            ContactResolver.normalizeBirthdayIso(value, preferDayFirstForTwoPartDash = true)
        } else null
    }

    fun openCalendar(forceYearMode: Boolean? = null) {
        if (allowWithoutYear) {
            pickerInitialIncludeYear = forceYearMode ?: when {
                normalizedBday != null && normalizedBday.startsWith("--") -> false
                normalizedBday != null -> true
                else -> false
            }
            showBirthdayPicker = true
        } else {
            val iso = normalizeDateInputToIso(value)
            val parsed = runCatching {
                val clean = if (iso.startsWith("--")) "${LocalDate.now().year}-${iso.removePrefix("--")}" else iso
                LocalDate.parse(clean)
            }.getOrElse { LocalDate.now() }

            DatePickerDialog(
                context,
                { _, y, m, d ->
                    val dayStr = d.toString().padStart(2, '0')
                    val monthStr = (m + 1).toString().padStart(2, '0')
                    onValueChange("$dayStr.$monthStr.$y")
                },
                parsed.year,
                parsed.monthValue - 1,
                parsed.dayOfMonth
            ).show()
        }
    }

    if (showBirthdayPicker && allowWithoutYear) {
        BirthdayCalendarPickerDialog(
            initialValue = value,
            initialIncludeYear = pickerInitialIncludeYear,
            onDismiss = { showBirthdayPicker = false },
            onConfirm = { chosen ->
                onValueChange(chosen)
                showBirthdayPicker = false
            }
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        OutlinedTextField(
            value = value.replace("\n", " ").replace("\r", " "),
            onValueChange = { onValueChange(it.replace("\n", " ").replace("\r", " ")) },
            label = { Text(label, maxLines = 1, softWrap = false, fontSize = 11.5.sp) },
            placeholder = placeholder?.let { ph ->
                { Text(ph, maxLines = 1, softWrap = false, fontSize = 12.sp) }
            },
            leadingIcon = {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .background(BgSlate, RoundedCornerShape(7.dp))
                        .border(1.dp, BorderSlate, RoundedCornerShape(7.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text("🎂", fontSize = 13.sp, style = CenteredPillTextStyle)
                }
            },
            trailingIcon = {
                Row(
                    modifier = Modifier.padding(end = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (value.isNotBlank()) {
                        Box(
                            modifier = Modifier
                                .background(CardSlate, RoundedCornerShape(8.dp))
                                .border(1.dp, BorderSlate, RoundedCornerShape(8.dp))
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onValueChange("") }
                                .padding(horizontal = 7.dp, vertical = 5.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "✕",
                                color = TextMuted,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                style = CenteredPillTextStyle
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .background(BtnBg, RoundedCornerShape(8.dp))
                            .border(1.dp, BorderSlate, RoundedCornerShape(8.dp))
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { openCalendar() }
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "📅",
                            fontSize = 13.sp,
                            style = CenteredPillTextStyle
                        )
                    }
                }
            },
            shape = RoundedCornerShape(10.dp),
            colors = contactFieldColors(),
            singleLine = true,
            maxLines = 1,
            modifier = Modifier.fillMaxWidth()
        )

        if (allowWithoutYear) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                when {
                    normalizedBday != null && !normalizedBday.startsWith("--") -> {
                        CompactButton("Ohne Jahr") {
                            val parts = normalizedBday.split("-")
                            if (parts.size == 3) {
                                onValueChange("${parts[2]}.${parts[1]}.")
                            }
                        }
                        CompactButton("📅 Ändern") {
                            openCalendar(forceYearMode = true)
                        }
                    }
                    normalizedBday != null && normalizedBday.startsWith("--") -> {
                        Box(
                            modifier = Modifier
                                .background(TreeGreen.copy(alpha = 0.14f), RoundedCornerShape(7.dp))
                                .border(1.dp, TreeGreen.copy(alpha = 0.6f), RoundedCornerShape(7.dp))
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "✓ Ohne Jahr",
                                color = TreeGreen,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                style = CenteredPillTextStyle,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        CompactButton("+ Jahr") {
                            openCalendar(forceYearMode = true)
                        }
                    }
                    else -> {
                        CompactButton("📅 Ohne Jahr") {
                            openCalendar(forceYearMode = false)
                        }
                        CompactButton("📅 Mit Jahr") {
                            openCalendar(forceYearMode = true)
                        }
                    }
                }
                InfoHintIcon(
                    title = "Geburtstag mit oder ohne Jahr",
                    text = "Du kannst Geburtstage auch ohne Jahreszahl eintragen – einfach z. B. „14.05.“ eintippen oder über „📅 Ohne Jahr“ im Kalender wählen. Auch im Telefonbuch am Handy wird das Datum ohne Jahr gespeichert."
                )
            }
        }
    }
}

@Composable
fun WichtelScreen(
    groups: List<WichtelGroup>,
    history: List<WichtelHistoryEntry>,
    persons: List<PersonEntity>,
    relations: List<RelationEntity>,
    onSaveGroups: (List<WichtelGroup>) -> Unit,
    onSaveHistory: (List<WichtelHistoryEntry>) -> Unit,
    onConfirmDelete: (String, () -> Unit) -> Unit
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val latestGroups by rememberUpdatedState(groups)

    val mottos = listOf(
        "🎁 Klassisches Wichteln",
        "♻️ Schrottwichteln",
        "📖 Buch-Wichteln",
        "🛠️ Selbstgemachtes",
        "🎲 Würfel-/Räuberwichteln"
    )
    var selectedGroupId by remember(groups) {
        mutableStateOf(groups.firstOrNull()?.id)
    }

    // Cloud- & Einladungs-States
    var isCloudBusy by remember { mutableStateOf(false) }
    var cloudStatusBanner by remember { mutableStateOf("") }
    var pendingSmsGroup by remember { mutableStateOf<WichtelGroup?>(null) }

    // Dialog-States
    var editingGroup by remember { mutableStateOf<WichtelGroup?>(null) }
    var isCreatingGroup by remember { mutableStateOf(false) }
    var isReusingHistory by remember { mutableStateOf(false) }
    var checklistGroup by remember { mutableStateOf<WichtelGroup?>(null) }
    var editingParticipantGroup by remember { mutableStateOf<WichtelGroup?>(null) }
    var editingParticipant by remember { mutableStateOf<WichtelParticipant?>(null) }
    var secretPeekPair by remember { mutableStateOf<Triple<WichtelGroup, WichtelParticipant, WichtelParticipant>?>(null) }
    var anonQuestionTarget by remember { mutableStateOf<Pair<WichtelGroup, WichtelParticipant>?>(null) }
    var showImportHistoryDialog by remember { mutableStateOf(false) }
    var showDecodeSecretDialog by remember { mutableStateOf(false) }
    var quickSendDialogGroupId by remember { mutableStateOf<Long?>(null) }
    var expandedParticipantsGroupIds by remember { mutableStateOf(setOf<Long>()) }
    val wichtelPrefs = remember { context.getSharedPreferences("remember_me_prefs", android.content.Context.MODE_PRIVATE) }

    fun resolveDefaultAdminName(): String {
        val saved = wichtelPrefs.getString("wichtel_last_admin_name", null)?.trim().orEmpty()
        if (saved.isNotBlank()) return saved
        val fromGroup = groups.lastOrNull {
            it.adminName.isNotBlank() && !it.adminName.equals("Admin", true) && !it.adminName.equals("Ich (Admin)", true)
        }?.adminName?.trim().orEmpty()
        if (fromGroup.isNotBlank()) return fromGroup
        val fromHistory = history.firstOrNull {
            it.adminName.isNotBlank() && !it.adminName.equals("Admin", true) && !it.adminName.equals("Ich (Admin)", true)
        }?.adminName?.trim().orEmpty()
        if (fromHistory.isNotBlank()) return fromHistory
        return persons.firstOrNull()?.name ?: "Ich (Admin)"
    }

    val activeGroup = groups.find { it.id == selectedGroupId } ?: groups.firstOrNull()

    fun executeBulkAutoSms(g: WichtelGroup) {
        if (g.cloudRoundId.isBlank()) {
            cloudStatusBanner = "⚠️ Bitte zuerst mit der Appwrite-Cloud synchronisieren."
            return
        }
        val invites = g.participants.map { p ->
            val resolvedPhone = p.phone.ifBlank {
                persons.find { (p.personId != null && it.id == p.personId) || it.name.equals(p.name, ignoreCase = true) }?.phone.orEmpty()
            }
            WichtelCloudSync.SmsInviteItem(
                name = p.name,
                phone = resolvedPhone,
                cloudPid = p.cloudPid,
                directToken = p.directToken
            )
        }
        val (sent, skipped) = WichtelCloudSync.sendAutomaticBulkSmsInvites(
            context = context,
            groupName = g.groupName,
            cloudRoundId = g.cloudRoundId,
            invites = invites
        )
        val updatedParts = g.participants.map { p ->
            val resolvedPhone = p.phone.ifBlank {
                persons.find { (p.personId != null && it.id == p.personId) || it.name.equals(p.name, ignoreCase = true) }?.phone.orEmpty()
            }
            val cleaned = resolvedPhone.trim().replace(Regex("[^0-9+]"), "")
            if (cleaned.length >= 6 && p.cloudPid > 0 && p.directToken.isNotBlank()) {
                p.copy(notifiedVia = "Auto-SMS")
            } else p
        }
        val nextGroup = g.copy(participants = updatedParts)
        onSaveGroups(latestGroups.map { if (it.id == g.id) nextGroup else it })
        cloudStatusBanner = if (sent > 0) {
            "✓ $sent persönliche Wichtel-SMS automatisch im Hintergrund versendet!" +
                if (skipped > 0) " ($skipped ohne Nummer übersprungen)" else ""
        } else {
            "⚠️ Keine gültigen Telefonnummern für den automatischen SMS-Versand gefunden."
        }
    }

    val smsPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val targetG = pendingSmsGroup
        pendingSmsGroup = null
        if (granted && targetG != null) {
            executeBulkAutoSms(targetG)
        } else if (!granted) {
            cloudStatusBanner = "⚠️ SMS-Berechtigung wurde abgelehnt – nutze alternativ den 1-Klick WhatsApp-Gruppen-Link!"
        }
    }

    fun syncRoundLiveFromCloud(g: WichtelGroup, showBanner: Boolean = false) {
        if (!g.isDrawn || g.cloudRoundId.isBlank()) return
        scope.launch {
            if (showBanner) isCloudBusy = true
            val live = WichtelCloudSync.fetchRoundLiveStatus(g.cloudRoundId)
            isCloudBusy = false
            if (live != null) {
                val nowTime = java.time.LocalTime.now().let { "%02d:%02d".format(it.hour, it.minute) }
                val nextGroups = latestGroups.map { grp ->
                    if (grp.id != g.id) grp
                    else {
                        val mergedParts = grp.participants.map { p ->
                            val st = live.participantStatuses[p.cloudPid]
                            val isAdminSelf = p.name.trim().equals(grp.adminName.trim(), ignoreCase = true)
                            if (st == null) p
                            else if (isAdminSelf) {
                                p.copy(
                                    cloudOpened = st.isOpened,
                                    cloudHasPin = st.hasPin,
                                    cloudHasPush = st.hasPush,
                                    cloudHasWishlist = st.hasWishlist,
                                    wishText = st.wishText.ifBlank { p.wishText },
                                    noGos = st.noGos.ifBlank { p.noGos },
                                    address = st.address.ifBlank { p.address },
                                    wishlistUrl = st.wishlistUrl.ifBlank { p.wishlistUrl },
                                    extraWishUrls = if (st.extraWishUrls.isNotEmpty()) st.extraWishUrls else p.extraWishUrls
                                )
                            } else {
                                // Admin-blind: Geschenkwünsche anderer Teilnehmer bleiben streng geheim!
                                p.copy(
                                    cloudOpened = st.isOpened,
                                    cloudHasPin = st.hasPin,
                                    cloudHasPush = st.hasPush,
                                    cloudHasWishlist = st.hasWishlist,
                                    wishText = "",
                                    noGos = "",
                                    address = "",
                                    wishlistUrl = "",
                                    extraWishUrls = emptyList()
                                )
                            }
                        }
                        grp.copy(
                            cloudSyncedAt = nowTime,
                            cloudTotalMessages = live.totalAnonMessages,
                            cloudUnreadMessages = live.unreadAnonMessages,
                            participants = mergedParts
                        )
                    }
                }
                onSaveGroups(nextGroups)
                if (showBanner) {
                    val openedCount = live.participantStatuses.values.count { it.isOpened }
                    val pushCount = live.participantStatuses.values.count { it.hasPush }
                    cloudStatusBanner = "☁️ Live-Status ($nowTime): $openedCount/${g.participants.size} geöffnet, $pushCount mit 🔔 Handy-Meldung, ${live.totalAnonMessages} Nachrichten."
                }
            } else if (showBanner) {
                cloudStatusBanner = "⚠️ Appwrite-Cloud momentan nicht erreichbar – bitte Internetverbindung prüfen."
            }
        }
    }

    fun publishDrawnGroupToCloud(g: WichtelGroup, oldCloudRoundId: String = "") {
        if (!g.isDrawn || g.cloudRoundId.isBlank()) return
        scope.launch {
            isCloudBusy = true
            cloudStatusBanner = "☁️ Versiegele Lose & veröffentliche Wichtelportal in Appwrite…"
            val slots = g.participants.mapNotNull { p ->
                val target = g.participants.find { it.id == p.drawnTargetId } ?: return@mapNotNull null
                WichtelCloudSync.ParticipantSlotSetup(
                    localParticipantId = p.id,
                    cloudPid = p.cloudPid,
                    name = p.name,
                    directToken = p.directToken,
                    targetCloudPid = target.cloudPid,
                    targetName = target.name,
                    wishText = p.wishText,
                    noGos = p.noGos,
                    address = p.address,
                    wishlistUrl = p.wishlistUrl,
                    extraWishUrls = p.extraWishUrls
                )
            }
            val ok = WichtelCloudSync.publishRoundToCloud(
                oldCloudRoundId = oldCloudRoundId,
                newCloudRoundId = g.cloudRoundId,
                groupName = g.groupName,
                adminName = g.adminName,
                motto = g.motto,
                budget = g.budget,
                revealDateIso = g.revealDateIso,
                revealTime = g.revealTime,
                forceRevealed = g.forceRevealed,
                slots = slots
            )
            isCloudBusy = false
            if (ok) {
                val nowTime = LocalTime.now().let { "%02d:%02d".format(it.hour, it.minute) }
                onSaveGroups(
                    latestGroups.map {
                        if (it.id == g.id) it.copy(cloudSyncedAt = nowTime) else it
                    }
                )
                cloudStatusBanner = "✓ Online-Wichtelportal aktiv! Alle Lose sind 100 % Admin-blind & verschlüsselt bereit."
            } else {
                cloudStatusBanner = "⚠️ Cloud-Upload fehlgeschlagen (offline?). Tippe auf „☁️ Cloud-Sync“ zum Wiederholen."
            }
        }
    }

    LaunchedEffect(activeGroup?.id, activeGroup?.cloudRoundId) {
        if (activeGroup != null && activeGroup.isDrawn && activeGroup.cloudRoundId.isNotBlank()) {
            syncRoundLiveFromCloud(activeGroup, showBanner = false)
        }
    }

    fun normalizeRevealTime(raw: String): String {
        val m = Regex("^(\\d{1,2}):(\\d{2})$").matchEntire(raw.trim()) ?: return ""
        val h = m.groupValues[1].toIntOrNull() ?: return ""
        val min = m.groupValues[2].toIntOrNull() ?: return ""
        if (h !in 0..23 || min !in 0..59) return ""
        return "%02d:%02d".format(h, min)
    }

    fun formatRevealDateTime(dateIso: String, timeStr: String): String {
        val deDate = formatIsoToDdMmYyyy(dateIso)
        if (deDate.isBlank()) return "Weihnachten"
        val cleanTime = normalizeRevealTime(timeStr)
        return if (cleanTime.isNotBlank()) "$deDate, $cleanTime Uhr" else deDate
    }

    fun isGroupRevealed(g: WichtelGroup): Boolean {
        if (g.forceRevealed) return true
        val dateStr = g.revealDateIso.trim().take(10)
        if (dateStr.length < 10) return false
        return runCatching {
            val date = LocalDate.parse(dateStr)
            val time = LocalTime.parse(normalizeRevealTime(g.revealTime).ifBlank { "00:00" })
            !LocalDateTime.now().isBefore(LocalDateTime.of(date, time))
        }.getOrDefault(false)
    }

    fun getHistoricalTargetsForParticipant(part: WichtelParticipant): List<Pair<Int, String>> {
        val normName = part.name.trim().lowercase()
        val result = mutableListOf<Pair<Int, String>>()
        for (h in history) {
            for (pr in h.pairings) {
                val matchById = part.personId != null && pr.giverPersonId != null && part.personId == pr.giverPersonId
                val matchByName = pr.giverName.trim().lowercase() == normName
                if (matchById || matchByName) {
                    result.add(h.year to pr.receiverName)
                }
            }
        }
        return result
    }

    fun hasDrawnTargetInHistory(giver: WichtelParticipant, receiver: WichtelParticipant): Boolean {
        val giverNorm = giver.name.trim().lowercase()
        val recvNorm = receiver.name.trim().lowercase()
        for (h in history) {
            for (pr in h.pairings) {
                val giverMatch = (giver.personId != null && pr.giverPersonId != null && giver.personId == pr.giverPersonId) ||
                    pr.giverName.trim().lowercase() == giverNorm
                val recvMatch = (receiver.personId != null && pr.receiverPersonId != null && receiver.personId == pr.receiverPersonId) ||
                    pr.receiverName.trim().lowercase() == recvNorm
                if (giverMatch && recvMatch) return true
            }
        }
        return false
    }

    fun archiveGroupToHistory(g: WichtelGroup): WichtelHistoryEntry? {
        if (!g.isDrawn) return null
        val yearMatch = Regex("20\\d{2}").find("${g.groupName} ${g.revealDateIso}")
        val year = yearMatch?.value?.toIntOrNull() ?: LocalDate.now().year
        val pairings = g.participants.mapNotNull { p ->
            val t = g.participants.find { it.id == p.drawnTargetId } ?: return@mapNotNull null
            WichtelHistoryPair(
                giverName = p.name,
                giverPersonId = p.personId,
                giverPhone = p.phone,
                receiverName = t.name,
                receiverPersonId = t.personId,
                wishText = p.wishText,
                noGos = p.noGos,
                address = p.address,
                wishlistUrl = p.wishlistUrl
            )
        }
        val existingIdx = history.indexOfFirst {
            it.groupName.equals(g.groupName, ignoreCase = true) && it.year == year
        }
        val entry = WichtelHistoryEntry(
            id = if (existingIdx >= 0) history[existingIdx].id else System.currentTimeMillis(),
            year = year,
            groupName = g.groupName,
            adminName = g.adminName,
            motto = g.motto,
            budget = g.budget,
            completedDateIso = g.revealDateIso.ifBlank { LocalDate.now().toString() },
            pairings = pairings
        )
        val nextHistory = if (existingIdx >= 0) {
            history.mapIndexed { idx, item -> if (idx == existingIdx) entry else item }
        } else {
            listOf(entry) + history
        }
        onSaveHistory(nextHistory)
        return entry
    }

    fun shareHistoryEntry(entry: WichtelHistoryEntry) {
        val payloadObj = JSONObject().apply {
            put("groupName", entry.groupName)
            put("year", entry.year)
            put("adminName", entry.adminName)
            put("motto", entry.motto)
            put("budget", entry.budget)
            put("completedDateIso", entry.completedDateIso)
            val arr = JSONArray()
            entry.pairings.forEach { pr ->
                arr.put(
                    JSONObject().apply {
                        put("giverName", pr.giverName)
                        put("receiverName", pr.receiverName)
                        put("phone", pr.giverPhone)
                        put("wishText", pr.wishText)
                        put("wishlistUrl", pr.wishlistUrl)
                        put("noGos", pr.noGos)
                        put("address", pr.address)
                    }
                )
            }
            put("pairings", arr)
        }
        val msg = buildString {
            append("📜🎄 *Wichtel-Historie abgeschlossen: ${entry.groupName} (${entry.year})*\n")
            append("👑 Admin: ${entry.adminName} • ${entry.motto} • Budget: ${entry.budget}\n\n")
            append("🎁 *Auflösung – Wer hat wen beschenkt:*\n")
            entry.pairings.forEach { p ->
                append("• ${p.giverName} ➔ ${p.receiverName}\n")
            }
            append("\n♻️ *Für deine eigene Wichtel-Historie in Remember Me:*\n")
            append("Jeder Teilnehmer kann diesen Eintrag unter „🎄 Wichteln ➔ 📜 Wichtel-Historie ➔ 📥 Importieren“ einfügen und künftig selbst als Admin wiederverwenden (inkl. „Keine Wiederholungen“), einsehen oder löschen:\n\n")
            append("WICHTEL_HISTORY_JSON:$payloadObj")
        }
        runCatching {
            val url = "https://wa.me/?text=${android.net.Uri.encode(msg)}"
            context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
        }
    }

    fun reuseHistoryEntry(entry: WichtelHistoryEntry) {
        val nextYear = maxOf(LocalDate.now().year, entry.year + 1)
        val baseName = entry.groupName.replace(Regex("\\b20\\d{2}\\b"), "").trim().ifBlank { "Familien-Wichteln" }
        val newParticipants = entry.pairings.mapIndexed { idx, pr ->
            val matchedPerson = persons.find { p ->
                (pr.giverPersonId != null && p.id == pr.giverPersonId) ||
                    p.name.equals(pr.giverName.trim(), ignoreCase = true)
            }
            WichtelParticipant(
                id = System.currentTimeMillis() + idx + 10L,
                personId = matchedPerson?.id ?: pr.giverPersonId,
                name = matchedPerson?.name ?: pr.giverName,
                phone = matchedPerson?.phone?.ifBlank { pr.giverPhone } ?: pr.giverPhone,
                email = matchedPerson?.email.orEmpty(),
                wishText = pr.wishText,
                wishlistUrl = pr.wishlistUrl,
                noGos = pr.noGos,
                address = pr.address
            )
        }
        isCreatingGroup = true
        isReusingHistory = true
        editingGroup = WichtelGroup(
            id = System.currentTimeMillis(),
            groupName = "$baseName $nextYear",
            adminName = entry.adminName.ifBlank { "Ich (Admin)" },
            motto = entry.motto.ifBlank { "🎁 Klassisches Wichteln" },
            budget = entry.budget.ifBlank { "25 €" },
            revealDateIso = "$nextYear-12-24",
            revealTime = "18:00",
            reminderDaysBefore = 7,
            excludeCouples = true,
            excludeLastYear = true,
            isDrawn = false,
            forceRevealed = false,
            participants = newParticipants
        )
    }

    fun getCouplePartnerForPerson(personId: Long?): PersonEntity? {
        if (personId == null || personId <= 0L) return null
        val directRel = relations.find { r ->
            (r.fromPersonId == personId || r.toPersonId == personId) &&
                isPartnerRelation(r.relationLabel)
        }
        if (directRel != null) {
            val partnerId = if (directRel.fromPersonId == personId) directRel.toPersonId else directRel.fromPersonId
            return persons.find { it.id == partnerId }
        }
        val childIds = relations
            .filter { r -> r.toPersonId == personId && relationGenerationStep(r.relationLabel) == -1 }
            .map { it.fromPersonId }
        for (cid in childIds) {
            val coParentRel = relations.find { r ->
                r.fromPersonId == cid && r.toPersonId != personId && relationGenerationStep(r.relationLabel) == -1
            }
            if (coParentRel != null) {
                return persons.find { it.id == coParentRel.toPersonId }
            }
        }
        return null
    }

    fun areCouplesInTree(idA: Long?, idB: Long?): Boolean {
        if (idA == null || idB == null || idA <= 0L || idB <= 0L) return false
        val partner = getCouplePartnerForPerson(idA)
        return partner?.id == idB
    }

    fun solveMatchingBacktrack(
        parts: List<WichtelParticipant>,
        excludeCouples: Boolean,
        excludeHistory: Boolean
    ): Map<Long, Long>? {
        val n = parts.size
        if (n < 2) return null
        val givers = parts.shuffled()
        val usedReceivers = BooleanArray(n)
        val assignment = mutableMapOf<Long, Long>()

        fun isAllowed(giver: WichtelParticipant, receiver: WichtelParticipant): Boolean {
            if (giver.id == receiver.id) return false
            if (excludeCouples && n > 2 && areCouplesInTree(giver.personId, receiver.personId)) return false
            if (excludeHistory && n > 2) {
                val sameAsLast = giver.lastYearTargetId != null && giver.lastYearTargetId == receiver.id
                val sameInHistory = hasDrawnTargetInHistory(giver, receiver)
                if (sameAsLast || sameInHistory) return false
            }
            return true
        }

        fun backtrack(idx: Int): Boolean {
            if (idx == n) return true
            val giver = givers[idx]
            val candidateIndices = (0 until n).shuffled()
            for (rIdx in candidateIndices) {
                if (usedReceivers[rIdx]) continue
                val receiver = parts[rIdx]
                if (!isAllowed(giver, receiver)) continue
                usedReceivers[rIdx] = true
                assignment[giver.id] = receiver.id
                if (backtrack(idx + 1)) return true
                usedReceivers[rIdx] = false
                assignment.remove(giver.id)
            }
            return false
        }

        return if (backtrack(0)) assignment else null
    }

    fun rollGroup(g: WichtelGroup) {
        val parts = g.participants.map { p ->
            if (p.drawnTargetId != null) p.copy(lastYearTargetId = p.drawnTargetId) else p
        }
        if (parts.size < 2) return
        // Deterministischer Backtracking-Solver (Stufe 1: Paar-Sperre + Historie -> Stufe 2: Paar-Sperre -> Stufe 3: Derangement)
        val chosenMap = solveMatchingBacktrack(parts, g.excludeCouples, g.excludeLastYear)
            ?: solveMatchingBacktrack(parts, g.excludeCouples, false)
            ?: solveMatchingBacktrack(parts, false, false)
            ?: return
        val newCloudId = WichtelCloudSync.generateRandomCode(10)
        val updatedGroup = g.copy(
            isDrawn = true,
            forceRevealed = false,
            cloudRoundId = newCloudId,
            cloudSyncedAt = "",
            cloudTotalMessages = 0,
            cloudUnreadMessages = 0,
            participants = parts.mapIndexed { idx, p ->
                p.copy(
                    drawnTargetId = chosenMap[p.id],
                    notifiedVia = "",
                    cloudPid = idx + 1,
                    directToken = WichtelCloudSync.generateRandomCode(12),
                    cloudOpened = false,
                    cloudHasPin = false,
                    cloudHasWishlist = p.wishText.isNotBlank() || p.wishlistUrl.isNotBlank() || p.extraWishUrls.isNotEmpty()
                )
            }
        )
        onSaveGroups(latestGroups.map { if (it.id == g.id) updatedGroup else it })
        publishDrawnGroupToCloud(updatedGroup, oldCloudRoundId = g.cloudRoundId)
        quickSendDialogGroupId = updatedGroup.id
    }

    fun resolveMemberPhone(member: WichtelParticipant): String {
        return member.phone.ifBlank {
            persons.find {
                (member.personId != null && it.id == member.personId) ||
                    it.name.equals(member.name, ignoreCase = true)
            }?.phone.orEmpty()
        }.trim()
    }

    fun resolveMemberEmail(member: WichtelParticipant): String {
        return member.email.ifBlank {
            persons.find {
                (member.personId != null && it.id == member.personId) ||
                    it.name.equals(member.name, ignoreCase = true)
            }?.email.orEmpty()
        }.trim()
    }

    fun normalizeWhatsAppPhone(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return ""
        val digitsOnly = trimmed.replace(Regex("[^0-9]"), "")
        if (digitsOnly.length < 6) return ""
        return when {
            trimmed.startsWith("+") -> digitsOnly
            trimmed.startsWith("00") -> digitsOnly.removePrefix("00")
            digitsOnly.startsWith("0") -> "49" + digitsOnly.removePrefix("0")
            else -> digitsOnly
        }
    }

    fun buildWhatsAppGroupPortalInvite(g: WichtelGroup): String {
        val link = WichtelCloudSync.buildGroupPortalUrl(g.cloudRoundId)
        val revealStr = formatRevealDateTime(g.revealDateIso, g.revealTime)
        return buildString {
            append("🎄🎁 *Unsere Wichtelrunde „${g.groupName}“ ist ausgelost!*\n")
            append("🎭 Motto: ${g.motto}" + if (g.budget.isNotBlank()) " • 💶 Budget: ${g.budget}" else "")
            append("\n📅 Geheimhaltung bis: $revealStr\n\n")
            append("🌐 *Hier ist der gemeinsame Familien-Link für ALLE (ganz ohne App!):*\n")
            append("$link\n\n")
            append("✨ *So funktioniert's in 10 Sekunden:*\n")
            append("1️⃣ Link im Browser antippen & deinen Namen wählen\n")
            append("2️⃣ Eigene geheime 4-stellige PIN vergeben & dein Los samt Wunschliste sehen\n")
            append("3️⃣ Eigene Wünsche / No-Gos eintragen & bei Bedarf 100 % *anonym* Fragen stellen!\n")
            append("🤫 Selbst Admin ${g.adminName} sieht nicht, wer wen gezogen hat!")
        }
    }

    fun buildDirectMemberInviteSubject(g: WichtelGroup): String {
        return "🎄 Dein persönlicher Wichtel-Zugang: ${g.groupName}"
    }

    fun buildDirectMemberWhatsAppInvite(g: WichtelGroup, member: WichtelParticipant, plainText: Boolean = false): String {
        val link = WichtelCloudSync.buildDirectMemberPortalUrl(g.cloudRoundId, member.cloudPid, member.directToken)
        val revealStr = formatRevealDateTime(g.revealDateIso, g.revealTime)
        val firstName = member.name.trim().substringBefore(" ").ifBlank { member.name }
        val b = if (plainText) "" else "*"
        return buildString {
            append("🎄🎁 Hallo $firstName!\n")
            append("Unsere Wichtelrunde „${g.groupName}“ ist ausgelost!\n")
            append("🎭 ${g.motto}" + (if (g.budget.isNotBlank()) " • 💶 ${g.budget}" else "") + " • 📅 $revealStr\n\n")
            append("👉 ${b}Tippe einfach auf deinen persönlichen Link:${b}\n")
            append("$link\n\n")
            append("1️⃣ Du siehst auf einer einfachen Seite sofort, wen du gezogen hast & den Wunschzettel.\n")
            append("2️⃣ Tippe dort oben einmal auf „🔔 Handy-Meldungen einschalten“ – dann klingelt dein Handy automatisch bei Neuigkeiten!")
        }
    }

    fun markParticipantNotified(g: WichtelGroup, memberId: Long, channelLabel: String) {
        val current = latestGroups.find { it.id == g.id } ?: g
        val updatedGroup = current.copy(
            participants = current.participants.map {
                if (it.id == memberId) it.copy(notifiedVia = channelLabel) else it
            }
        )
        onSaveGroups(latestGroups.map { if (it.id == g.id) updatedGroup else it })
    }

    fun ensureCloudPublishedForInvite(g: WichtelGroup): WichtelGroup {
        var current = latestGroups.find { it.id == g.id } ?: g
        if (current.cloudRoundId.isBlank() || current.participants.any { it.cloudPid <= 0 || it.directToken.isBlank() }) {
            current = current.copy(
                cloudRoundId = current.cloudRoundId.ifBlank { WichtelCloudSync.generateRandomCode(10) },
                participants = current.participants.mapIndexed { idx, p ->
                    p.copy(
                        cloudPid = if (p.cloudPid > 0) p.cloudPid else idx + 1,
                        directToken = p.directToken.ifBlank { WichtelCloudSync.generateRandomCode(12) }
                    )
                }
            )
            onSaveGroups(latestGroups.map { if (it.id == current.id) current else it })
            publishDrawnGroupToCloud(current)
        } else if (current.cloudSyncedAt.isBlank() && !isCloudBusy) {
            publishDrawnGroupToCloud(current)
        }
        return current
    }

    fun sendDirectInviteWhatsApp(g: WichtelGroup, member: WichtelParticipant) {
        val readyGroup = ensureCloudPublishedForInvite(g)
        val readyMember = readyGroup.participants.find { it.id == member.id } ?: member
        val msg = buildDirectMemberWhatsAppInvite(readyGroup, readyMember, plainText = false)
        markParticipantNotified(readyGroup, readyMember.id, "WhatsApp")
        val waPhone = normalizeWhatsAppPhone(resolveMemberPhone(readyMember))
        if (waPhone.isNotBlank()) {
            runCatching {
                val url = "https://wa.me/$waPhone?text=${android.net.Uri.encode(msg)}"
                context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
            }
        } else {
            val openedDirect = runCatching {
                val waIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    setPackage("com.whatsapp")
                    putExtra(Intent.EXTRA_TEXT, msg)
                }
                context.startActivity(waIntent)
                true
            }.getOrDefault(false)
            if (!openedDirect) {
                runCatching {
                    val url = "https://wa.me/?text=${android.net.Uri.encode(msg)}"
                    context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
                }
            }
        }
    }

    fun sendDirectInviteEmail(g: WichtelGroup, member: WichtelParticipant) {
        val readyGroup = ensureCloudPublishedForInvite(g)
        val readyMember = readyGroup.participants.find { it.id == member.id } ?: member
        val email = resolveMemberEmail(readyMember)
        val subj = buildDirectMemberInviteSubject(readyGroup)
        val body = buildDirectMemberWhatsAppInvite(readyGroup, readyMember, plainText = true)
        markParticipantNotified(readyGroup, readyMember.id, "E-Mail")
        val openedMailto = runCatching {
            val uri = android.net.Uri.parse(
                "mailto:${android.net.Uri.encode(email)}?subject=${android.net.Uri.encode(subj)}&body=${android.net.Uri.encode(body)}"
            )
            context.startActivity(Intent(Intent.ACTION_SENDTO, uri))
            true
        }.getOrDefault(false)
        if (!openedMailto) {
            runCatching {
                val fallback = Intent(Intent.ACTION_SEND).apply {
                    type = "message/rfc822"
                    if (email.isNotBlank()) putExtra(Intent.EXTRA_EMAIL, arrayOf(email))
                    putExtra(Intent.EXTRA_SUBJECT, subj)
                    putExtra(Intent.EXTRA_TEXT, body)
                }
                context.startActivity(Intent.createChooser(fallback, "E-Mail an ${readyMember.name} senden"))
            }
        }
    }

    fun sendDirectInviteShareApp(g: WichtelGroup, member: WichtelParticipant) {
        val readyGroup = ensureCloudPublishedForInvite(g)
        val readyMember = readyGroup.participants.find { it.id == member.id } ?: member
        val subj = buildDirectMemberInviteSubject(readyGroup)
        val body = buildDirectMemberWhatsAppInvite(readyGroup, readyMember, plainText = true)
        markParticipantNotified(readyGroup, readyMember.id, "App-Link")
        runCatching {
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, subj)
                putExtra(Intent.EXTRA_TEXT, body)
            }
            context.startActivity(Intent.createChooser(shareIntent, "Zugangs-Link an ${readyMember.name} senden"))
        }
    }

    fun copyDirectInviteLink(g: WichtelGroup, member: WichtelParticipant) {
        val readyGroup = ensureCloudPublishedForInvite(g)
        val readyMember = readyGroup.participants.find { it.id == member.id } ?: member
        val directUrl = WichtelCloudSync.buildDirectMemberPortalUrl(
            readyGroup.cloudRoundId,
            readyMember.cloudPid,
            readyMember.directToken
        )
        clipboardManager.setText(AnnotatedString(directUrl))
        markParticipantNotified(readyGroup, readyMember.id, "Link kopiert")
        cloudStatusBanner = "✓ Persönlicher Zugangs-Link für ${readyMember.name} kopiert."
    }

    fun buildNeutralAnonInboxNudge(g: WichtelGroup): String {
        val link = WichtelCloudSync.buildGroupPortalUrl(g.cloudRoundId)
        return buildString {
            append("🕵️🎄 *Anonymer Wichtel-Postbote für „${g.groupName}“:*\n\n")
            append("Im Wichtel-Portal liegen ungelesene *anonyme Fragen oder Antworten* vor! 💬\n")
            append("Damit niemand verraten wird, schaut bitte alle kurz mit eurer PIN ins Portal, ob euer Wichtel oder Wichtelkind geschrieben hat:\n")
            append(link)
        }
    }

    var showRoundDropdown by remember { mutableStateOf(false) }
    var showRoundMenu by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (groups.size > 1 && activeGroup != null) {
                Box(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(CardSlate, RoundedCornerShape(8.dp))
                            .border(1.dp, BorderSlate, RoundedCornerShape(8.dp))
                            .clickable { showRoundDropdown = true }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = activeGroup.groupName,
                            color = TextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "▼ ${groups.size}",
                            color = TextSecondary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    DropdownMenu(
                        expanded = showRoundDropdown,
                        onDismissRequest = { showRoundDropdown = false },
                        modifier = Modifier.background(CardSlate)
                    ) {
                        groups.forEach { g ->
                            val isSel = g.id == activeGroup.id
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = (if (isSel) "✓ " else "") + "${g.groupName} (${g.participants.size})",
                                        color = if (isSel) AccentSteel else TextPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                onClick = {
                                    selectedGroupId = g.id
                                    showRoundDropdown = false
                                }
                            )
                        }
                    }
                }
            } else {
                Text(
                    text = "Wichteln",
                    color = TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            CompactButton("+ Neue Runde") {
                isCreatingGroup = true
                isReusingHistory = false
                editingGroup = WichtelGroup(
                    id = System.currentTimeMillis(),
                    groupName = "Wichteln ${LocalDate.now().year}",
                    adminName = resolveDefaultAdminName(),
                    motto = "🎁 Klassisches Wichteln",
                    budget = "25 €",
                    revealDateIso = "${LocalDate.now().year}-12-24",
                    revealTime = "18:00",
                    reminderDaysBefore = 7,
                    excludeCouples = true,
                    excludeLastYear = true
                )
            }
        }

        if (cloudStatusBanner.isNotBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp)
                    .background(BgSlate, RoundedCornerShape(8.dp))
                    .border(1.dp, if (cloudStatusBanner.startsWith("⚠️")) WarnAmber else TreeGreen, RoundedCornerShape(8.dp))
                    .padding(horizontal = 9.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    cloudStatusBanner,
                    color = if (cloudStatusBanner.startsWith("⚠️")) WarnAmber else TreeGreen,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    "✕",
                    color = TextMuted,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable { cloudStatusBanner = "" }
                )
            }
        }

        val revealed = activeGroup?.let { isGroupRevealed(it) } ?: false
        val revealDateFormatted = activeGroup?.let { formatRevealDateTime(it.revealDateIso, it.revealTime) } ?: "24.12."

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            if (activeGroup == null) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(CardSlate, RoundedCornerShape(8.dp))
                            .border(1.dp, BorderSlate, RoundedCornerShape(8.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                "🎄 Keine Wichtelrunde",
                                color = TextPrimary,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                            InfoHintIcon(
                                title = "Online-Wichteln",
                                text = "Erstelle eine Wichtelrunde, kreuze Kontakte (inkl. Paar-Sperre) an und sende die geheimen Lose mit 1 Klick über das Online-Portal – ohne App-Zwang und 100 % Admin-blind!"
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        CompactButton("+ Starten") {
                            isCreatingGroup = true
                            isReusingHistory = false
                            editingGroup = WichtelGroup(
                                id = System.currentTimeMillis(),
                                groupName = "Wichteln ${LocalDate.now().year}",
                                adminName = resolveDefaultAdminName(),
                                motto = "🎁 Klassisches Wichteln",
                                budget = "25 €",
                                revealDateIso = "${LocalDate.now().year}-12-24",
                                revealTime = "18:00",
                                reminderDaysBefore = 7,
                                excludeCouples = true,
                                excludeLastYear = true
                            )
                        }
                    }
                }
            } else {
                item {
                    val openedCount = activeGroup.participants.count { it.cloudOpened }
                    val pushCount = activeGroup.participants.count { it.cloudHasPush }
                    val wishCount = activeGroup.participants.count {
                        it.cloudHasWishlist || it.wishText.isNotBlank() || it.wishlistUrl.isNotBlank() || it.extraWishUrls.isNotEmpty()
                    }
                    val sentCount = activeGroup.participants.count { it.notifiedVia.isNotBlank() }
                    val phoneCount = activeGroup.participants.count {
                        resolveMemberPhone(it).replace(Regex("[^0-9]"), "").length >= 6
                    }
                    val emailList = activeGroup.participants.mapNotNull { p ->
                        resolveMemberEmail(p).takeIf { it.contains("@") }
                    }.distinct()

                    fun triggerSync() {
                        if (activeGroup.cloudRoundId.isBlank()) {
                            val upgraded = activeGroup.copy(
                                cloudRoundId = WichtelCloudSync.generateRandomCode(10),
                                participants = activeGroup.participants.mapIndexed { idx, p ->
                                    p.copy(
                                        cloudPid = if (p.cloudPid > 0) p.cloudPid else idx + 1,
                                        directToken = p.directToken.ifBlank { WichtelCloudSync.generateRandomCode(12) }
                                    )
                                }
                            )
                            onSaveGroups(latestGroups.map { if (it.id == activeGroup.id) upgraded else it })
                            publishDrawnGroupToCloud(upgraded)
                        } else if (activeGroup.cloudSyncedAt.isBlank()) {
                            publishDrawnGroupToCloud(activeGroup)
                        } else {
                            syncRoundLiveFromCloud(activeGroup, showBanner = true)
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(CardSlate, RoundedCornerShape(10.dp))
                            .border(1.dp, BorderSlate, RoundedCornerShape(10.dp))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // Kopfzeile: Titel, schlichte Infos & ⋯-Menü für alle weiteren Aktionen
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = activeGroup.groupName,
                                    color = TextPrimary,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = buildString {
                                        append(activeGroup.adminName)
                                        if (activeGroup.budget.isNotBlank()) append(" · ${activeGroup.budget}")
                                        append(" · $revealDateFormatted")
                                    },
                                    color = TextSecondary,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Box {
                                CompactButton("⋯") { showRoundMenu = true }
                                DropdownMenu(
                                    expanded = showRoundMenu,
                                    onDismissRequest = { showRoundMenu = false },
                                    modifier = Modifier.background(CardSlate)
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("Teilnehmer auswählen (${activeGroup.participants.size})", color = TextPrimary, fontSize = 13.sp) },
                                        onClick = {
                                            showRoundMenu = false
                                            checklistGroup = activeGroup
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Runde bearbeiten", color = TextPrimary, fontSize = 13.sp) },
                                        onClick = {
                                            showRoundMenu = false
                                            isCreatingGroup = false
                                            isReusingHistory = false
                                            editingGroup = activeGroup
                                        }
                                    )
                                    if (activeGroup.isDrawn) {
                                        DropdownMenuItem(
                                            text = { Text("Status aktualisieren", color = TextPrimary, fontSize = 13.sp) },
                                            onClick = {
                                                showRoundMenu = false
                                                triggerSync()
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Gruppen-Link kopieren", color = TextPrimary, fontSize = 13.sp) },
                                            onClick = {
                                                showRoundMenu = false
                                                val ready = ensureCloudPublishedForInvite(activeGroup)
                                                val link = WichtelCloudSync.buildGroupPortalUrl(ready.cloudRoundId)
                                                clipboardManager.setText(AnnotatedString(link))
                                                cloudStatusBanner = "✓ Link kopiert"
                                            }
                                        )
                                        if (phoneCount > 0) {
                                            DropdownMenuItem(
                                                text = { Text("SMS an alle ($phoneCount)", color = TextPrimary, fontSize = 13.sp) },
                                                onClick = {
                                                    showRoundMenu = false
                                                    onConfirmDelete(
                                                        "An alle $phoneCount Teilnehmer mit Telefonnummer automatisch eine persönliche Wichtel-SMS mit Direkt-Link senden?"
                                                    ) {
                                                        val hasPerm = ContextCompat.checkSelfPermission(
                                                            context,
                                                            Manifest.permission.SEND_SMS
                                                        ) == PackageManager.PERMISSION_GRANTED
                                                        if (hasPerm) {
                                                            executeBulkAutoSms(activeGroup)
                                                        } else {
                                                            pendingSmsGroup = activeGroup
                                                            smsPermissionLauncher.launch(Manifest.permission.SEND_SMS)
                                                        }
                                                    }
                                                }
                                            )
                                        }
                                        if (emailList.isNotEmpty()) {
                                            DropdownMenuItem(
                                                text = { Text("E-Mail an alle (${emailList.size})", color = TextPrimary, fontSize = 13.sp) },
                                                onClick = {
                                                    showRoundMenu = false
                                                    val ready = ensureCloudPublishedForInvite(activeGroup)
                                                    runCatching {
                                                        val subj = "Unsere Wichtelrunde: ${ready.groupName}"
                                                        val body = buildWhatsAppGroupPortalInvite(ready).replace("*", "")
                                                        val uri = android.net.Uri.parse(
                                                            "mailto:?bcc=${android.net.Uri.encode(emailList.joinToString(","))}&subject=${android.net.Uri.encode(subj)}&body=${android.net.Uri.encode(body)}"
                                                        )
                                                        context.startActivity(Intent(Intent.ACTION_SENDTO, uri))
                                                    }
                                                }
                                            )
                                        }
                                        DropdownMenuItem(
                                            text = { Text("Erinnerung in Gruppe senden", color = TextPrimary, fontSize = 13.sp) },
                                            onClick = {
                                                showRoundMenu = false
                                                runCatching {
                                                    val portalPart = if (activeGroup.cloudRoundId.isNotBlank()) {
                                                        "\nWunschzettel & Chat: ${WichtelCloudSync.buildGroupPortalUrl(activeGroup.cloudRoundId)}"
                                                    } else ""
                                                    val msg = "Erinnerung zur Wichtelrunde „${activeGroup.groupName}“: Bis zum $revealDateFormatted ist es nicht mehr weit – Budget: ${activeGroup.budget}.$portalPart"
                                                    val url = "https://wa.me/?text=${android.net.Uri.encode(msg)}"
                                                    context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
                                                }
                                            }
                                        )
                                        HorizontalDivider(color = BorderSlate)
                                        DropdownMenuItem(
                                            text = { Text("Neu auslosen", color = TextPrimary, fontSize = 13.sp) },
                                            onClick = {
                                                showRoundMenu = false
                                                onConfirmDelete("Wirklich komplett neu auslosen? Alle bisherigen Online-Lose & PINs dieser Runde werden ersetzt!") {
                                                    rollGroup(activeGroup)
                                                }
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text(if (revealed) "Auflösung verbergen" else "Runde auflösen", color = TextPrimary, fontSize = 13.sp) },
                                            onClick = {
                                                showRoundMenu = false
                                                if (!revealed) {
                                                    onConfirmDelete("ACHTUNG: Wenn du vorzeitig auflöst, werden alle geheimen Paarungen sichtbar! Wirklich auflösen?") {
                                                        val toggled = activeGroup.copy(forceRevealed = true)
                                                        onSaveGroups(latestGroups.map { if (it.id == activeGroup.id) toggled else it })
                                                        archiveGroupToHistory(toggled)
                                                        if (activeGroup.cloudRoundId.isNotBlank()) {
                                                            scope.launch { WichtelCloudSync.updateForceRevealInCloud(activeGroup.cloudRoundId, true) }
                                                        }
                                                    }
                                                } else {
                                                    val toggled = activeGroup.copy(forceRevealed = false)
                                                    onSaveGroups(latestGroups.map { if (it.id == activeGroup.id) toggled else it })
                                                    if (activeGroup.cloudRoundId.isNotBlank()) {
                                                        scope.launch { WichtelCloudSync.updateForceRevealInCloud(activeGroup.cloudRoundId, false) }
                                                    }
                                                }
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Abschließen & Ergebnis teilen", color = TextPrimary, fontSize = 13.sp) },
                                            onClick = {
                                                showRoundMenu = false
                                                val finishAction = {
                                                    val revealedGroup = activeGroup.copy(forceRevealed = true)
                                                    onSaveGroups(latestGroups.map { if (it.id == activeGroup.id) revealedGroup else it })
                                                    if (activeGroup.cloudRoundId.isNotBlank()) {
                                                        scope.launch { WichtelCloudSync.updateForceRevealInCloud(activeGroup.cloudRoundId, true) }
                                                    }
                                                    val entry = archiveGroupToHistory(revealedGroup)
                                                    if (entry != null) shareHistoryEntry(entry)
                                                }
                                                if (!revealed) {
                                                    onConfirmDelete("Runde jetzt auflösen, in der Historie speichern und Auflösung teilen?") { finishAction() }
                                                } else {
                                                    finishAction()
                                                }
                                            }
                                        )
                                    }
                                    HorizontalDivider(color = BorderSlate)
                                    DropdownMenuItem(
                                        text = { Text("Runde löschen", color = WarnAmber, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) },
                                        onClick = {
                                            showRoundMenu = false
                                            onConfirmDelete("Wichtelrunde „${activeGroup.groupName}“ wirklich löschen (inkl. Online-Portal-Daten)?") {
                                                val roundToDelete = activeGroup.cloudRoundId
                                                onSaveGroups(latestGroups.filter { it.id != activeGroup.id })
                                                if (roundToDelete.isNotBlank()) {
                                                    scope.launch { WichtelCloudSync.deleteRoundFromCloud(roundToDelete) }
                                                }
                                            }
                                        }
                                    )
                                }
                            }
                        }

                        // Schlichter Status-Bereich (keine verschachtelten bunten Boxen)
                        if (!activeGroup.isDrawn) {
                            Text(
                                text = "Noch nicht ausgelost · ${activeGroup.participants.size} Teilnehmer",
                                color = TextSecondary,
                                fontSize = 12.sp
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (activeGroup.participants.size < 2) {
                                    Box(modifier = Modifier.weight(1f)) {
                                        PrimaryActionButton("Teilnehmer auswählen") {
                                            checklistGroup = activeGroup
                                        }
                                    }
                                } else {
                                    Box(modifier = Modifier.weight(1f)) {
                                        PrimaryActionButton("Jetzt auslosen") {
                                            rollGroup(activeGroup)
                                        }
                                    }
                                    CompactButton("Teilnehmer (${activeGroup.participants.size})") {
                                        checklistGroup = activeGroup
                                    }
                                }
                            }
                        } else if (!revealed) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(BgSlate, RoundedCornerShape(8.dp))
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "$openedCount/${activeGroup.participants.size} geöffnet · $wishCount Wünsche · $pushCount Meldungen",
                                    color = TextSecondary,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = if (isCloudBusy) "Lädt…" else "Aktualisieren",
                                    color = AccentSteel,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.clickable { triggerSync() }
                                )
                            }

                            // EIN klarer Haupt-Button
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(AccentSteel, RoundedCornerShape(8.dp))
                                    .clickable {
                                        val ready = ensureCloudPublishedForInvite(activeGroup)
                                        quickSendDialogGroupId = ready.id
                                    }
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "Lose versenden ($sentCount/${activeGroup.participants.size})",
                                    color = Color.White,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }

                            // Zwei ruhige Neben-Aktionen
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(BtnBg, RoundedCornerShape(8.dp))
                                        .border(1.dp, BorderSlate, RoundedCornerShape(8.dp))
                                        .clickable {
                                            val ready = ensureCloudPublishedForInvite(activeGroup)
                                            val msg = buildWhatsAppGroupPortalInvite(ready).replace("*", "")
                                            runCatching {
                                                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                                    type = "text/plain"
                                                    putExtra(Intent.EXTRA_SUBJECT, "Unsere Wichtelrunde: ${ready.groupName}")
                                                    putExtra(Intent.EXTRA_TEXT, msg)
                                                }
                                                context.startActivity(Intent.createChooser(shareIntent, "Gruppen-Link teilen"))
                                            }
                                        }
                                        .padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("Gruppen-Link teilen", color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
                                }
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(BtnBg, RoundedCornerShape(8.dp))
                                        .border(1.dp, BorderSlate, RoundedCornerShape(8.dp))
                                        .clickable {
                                            runCatching {
                                                val targetUrl = if (activeGroup.cloudRoundId.isNotBlank()) {
                                                    WichtelCloudSync.buildGroupPortalUrl(activeGroup.cloudRoundId)
                                                } else {
                                                    WichtelCloudSync.PORTAL_BASE_URL
                                                }
                                                context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(targetUrl)))
                                            }
                                        }
                                        .padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("Portal öffnen", color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
                                }
                            }
                        } else {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(BgSlate, RoundedCornerShape(10.dp))
                                    .border(1.dp, WarnAmber, RoundedCornerShape(10.dp))
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "🎉 Ziehungsergebnisse ($revealDateFormatted)",
                                    color = WarnAmber,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    softWrap = true
                                )
                                activeGroup.participants
                                    .sortedBy { it.name.lowercase() }
                                    .forEachIndexed { idx, p ->
                                        val t = activeGroup.participants.find { it.id == p.drawnTargetId }
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .background(CardSlate, RoundedCornerShape(8.dp))
                                                .border(1.dp, BorderSlate, RoundedCornerShape(8.dp))
                                                .padding(8.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.Top
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(22.dp)
                                                    .clip(CircleShape)
                                                    .background(WarnAmber.copy(alpha = 0.2f))
                                                    .border(1.dp, WarnAmber, CircleShape),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = "${idx + 1}",
                                                    color = WarnAmber,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                            Column(
                                                modifier = Modifier.weight(1f),
                                                verticalArrangement = Arrangement.spacedBy(2.dp)
                                            ) {
                                                Text(
                                                    text = "🎅 ${p.name}",
                                                    color = TextPrimary,
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    softWrap = true
                                                )
                                                Text(
                                                    text = "↓ beschenkt",
                                                    color = TextMuted,
                                                    fontSize = 11.sp,
                                                    modifier = Modifier.padding(start = 18.dp)
                                                )
                                                Text(
                                                    text = "🎁 ${t?.name ?: "?"}",
                                                    color = WarnAmber,
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    softWrap = true
                                                )
                                            }
                                        }
                                    }
                            }
                        }
                    }
                }

                val participantsExpanded = activeGroup.id in expandedParticipantsGroupIds
                item(key = "participants_toggle_${activeGroup.id}") {
                    val openedCount = activeGroup.participants.count { it.cloudOpened }
                    val wishCount = activeGroup.participants.count {
                        it.cloudHasWishlist || it.wishText.isNotBlank() || it.wishlistUrl.isNotBlank() || it.extraWishUrls.isNotEmpty()
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(CardSlate, RoundedCornerShape(10.dp))
                            .border(1.dp, BorderSlate, RoundedCornerShape(10.dp))
                            .clickable {
                                expandedParticipantsGroupIds = if (participantsExpanded) {
                                    expandedParticipantsGroupIds - activeGroup.id
                                } else {
                                    expandedParticipantsGroupIds + activeGroup.id
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Teilnehmer (${activeGroup.participants.size})",
                                color = TextPrimary,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false
                            )
                            if (activeGroup.isDrawn) {
                                Text(
                                    text = "$openedCount/${activeGroup.participants.size} geöffnet · $wishCount Wünsche",
                                    color = TextSecondary,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Text(
                            text = if (participantsExpanded) "Einklappen ▲" else "Aufklappen ▼",
                            color = TextSecondary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }

                if (participantsExpanded) {
                items(activeGroup.participants) { part ->
                    val target = activeGroup.participants.find { it.id == part.drawnTargetId }
                    val partnerContact = getCouplePartnerForPerson(part.personId)
                    val partnerInGroup = if (partnerContact != null) {
                        activeGroup.participants.find { it.personId == partnerContact.id }
                    } else null
                    val pastDraws = getHistoricalTargetsForParticipant(part)
                    val allUrls = (listOf(part.wishlistUrl) + part.extraWishUrls).filter { it.isNotBlank() }
                    val isAdminSelf = part.name.trim().equals(activeGroup.adminName.trim(), ignoreCase = true)

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(CardSlate, RoundedCornerShape(8.dp))
                            .border(
                                1.dp,
                                if (partnerInGroup != null && activeGroup.excludeCouples) PartnerRose else BorderSlate,
                                RoundedCornerShape(8.dp)
                            )
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val contactPhoto = persons.find {
                            (part.personId != null && it.id == part.personId) ||
                                it.name.equals(part.name, ignoreCase = true)
                        }?.photoBase64.orEmpty()
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable {
                                        editingParticipantGroup = activeGroup
                                        editingParticipant = part
                                    }
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                PersonAvatar(name = part.name, photoBase64 = contactPhoto, sizeDp = 30)
                                Spacer(modifier = Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        part.name,
                                        color = TextPrimary,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (isAdminSelf) {
                                        Text("👑", fontSize = 11.sp, maxLines = 1, softWrap = false)
                                    }
                                    if (part.notifiedVia.isNotBlank()) {
                                        Text("✓ ${part.notifiedVia}", color = TreeGreen, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                                    }
                                    if (partnerInGroup != null && activeGroup.excludeCouples) {
                                        Text("💑 ${partnerInGroup.name.substringBefore(" ")}", color = PartnerRose, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                                    }
                                    if (activeGroup.excludeLastYear && pastDraws.isNotEmpty()) {
                                        InfoHintIcon(
                                            title = "Historie-Sperre (${part.name})",
                                            text = "Bereits beschenkt:\n" + pastDraws.joinToString("\n") { "• ${it.second} (${it.first})" }
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (!activeGroup.isDrawn) {
                                        Text("⏳ Offen", color = TextMuted, fontSize = 10.5.sp, maxLines = 1, softWrap = false)
                                    } else if (revealed && target != null) {
                                        Text("🎁 ➔ ${target.name}", color = WarnAmber, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                                    } else {
                                        Text(
                                            if (part.cloudOpened) "✅ Offen" else "⏳ Ungeöffnet",
                                            color = if (part.cloudOpened) TreeGreen else TextMuted,
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                        if (part.cloudHasPush) {
                                            Text("🔔 Aktiv", color = TreeGreen, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                                        }
                                        if (part.cloudHasPin) {
                                            Text("🔒 PIN", color = AccentSteel, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                                        }
                                        if (part.cloudHasWishlist || part.wishText.isNotBlank() || allUrls.isNotEmpty()) {
                                            Text("📝 Wunsch", color = TreeGreen, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                                        }
                                    }
                                    if (isAdminSelf) {
                                        allUrls.forEachIndexed { idx, u ->
                                            Text(
                                                "🛒 Link ${idx + 1}",
                                                color = AccentSteel,
                                                fontSize = 10.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier.clickable {
                                                    runCatching {
                                                        val url = if (u.startsWith("http")) u else "https://$u"
                                                        context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
                                                    }
                                                }
                                            )
                                        }
                                    }
                                }
                                if (isAdminSelf && part.wishText.isNotBlank()) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            "🎁 ${part.wishText}",
                                            color = TextSecondary,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        Text(
                                            "🔎",
                                            color = AccentSteel,
                                            fontSize = 11.sp,
                                            modifier = Modifier.clickable {
                                                runCatching {
                                                    val url = "https://www.amazon.de/s?k=${android.net.Uri.encode(part.wishText)}"
                                                    context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
                                                }
                                            }
                                        )
                                    }
                                }
                                }
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                CompactButton(if (isAdminSelf) "🎁" else "✏️") {
                                    editingParticipantGroup = activeGroup
                                    editingParticipant = part
                                }
                                Text(
                                    "✕",
                                    color = WarnAmber,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier
                                        .clickable {
                                            onConfirmDelete("Teilnehmer „${part.name}“ aus der Runde entfernen?") {
                                                val oldCloud = activeGroup.cloudRoundId
                                                val updated = activeGroup.copy(
                                                    isDrawn = false,
                                                    cloudRoundId = "",
                                                    cloudSyncedAt = "",
                                                    participants = activeGroup.participants
                                                        .filter { it.id != part.id }
                                                        .map { it.copy(drawnTargetId = null, notifiedVia = "", cloudPid = 0, directToken = "", cloudOpened = false, cloudHasPin = false) }
                                                )
                                                onSaveGroups(latestGroups.map { if (it.id == activeGroup.id) updated else it })
                                                if (oldCloud.isNotBlank()) {
                                                    scope.launch { WichtelCloudSync.deleteRoundFromCloud(oldCloud) }
                                                }
                                            }
                                        }
                                        .padding(horizontal = 4.dp)
                                )
                            }
                        }

                        if (activeGroup.isDrawn && activeGroup.cloudRoundId.isNotBlank() && part.cloudPid > 0) {
                            HorizontalDivider(color = BorderSlate, modifier = Modifier.padding(vertical = 2.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                if (isAdminSelf) {
                                    CompactButton("🌐 Los") {
                                        markParticipantNotified(activeGroup, part.id, "Eigenes Los")
                                        runCatching {
                                            val myUrl = WichtelCloudSync.buildDirectMemberPortalUrl(
                                                activeGroup.cloudRoundId,
                                                part.cloudPid,
                                                part.directToken
                                            )
                                            context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(myUrl)))
                                        }
                                    }
                                }
                                CompactButton("💬 WA") {
                                    sendDirectInviteWhatsApp(activeGroup, part)
                                }
                                CompactButton("✉️ Mail") {
                                    sendDirectInviteEmail(activeGroup, part)
                                }
                                CompactButton("📤 App") {
                                    sendDirectInviteShareApp(activeGroup, part)
                                }
                                CompactButton("📋 Link") {
                                    copyDirectInviteLink(activeGroup, part)
                                }
                                if (part.cloudHasPin) {
                                    CompactButton("🔑 PIN") {
                                        onConfirmDelete("4-stellige Portal-PIN für ${part.name} zurücksetzen? (Das Los bleibt geheim!)") {
                                            scope.launch {
                                                val ok = WichtelCloudSync.resetParticipantPin(activeGroup.cloudRoundId, part.cloudPid)
                                                if (ok) {
                                                    val nextG = activeGroup.copy(
                                                        participants = activeGroup.participants.map {
                                                            if (it.id == part.id) it.copy(cloudHasPin = false) else it
                                                        }
                                                    )
                                                    onSaveGroups(latestGroups.map { if (it.id == activeGroup.id) nextG else it })
                                                    cloudStatusBanner = "✓ PIN für ${part.name} zurückgesetzt."
                                                } else {
                                                    cloudStatusBanner = "⚠️ PIN-Reset fehlgeschlagen."
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                }
            }

            // 📜 Wichtel-Historie unter dem Wichteln
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp)
                        .background(CardSlate, RoundedCornerShape(8.dp))
                        .border(1.dp, BorderSlate, RoundedCornerShape(8.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                "📜 Historie (${history.size})",
                                color = TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                            InfoHintIcon(
                                title = "Wichtel-Historie",
                                text = "Vergangene Jahre werden bei „🔄 Keine Wiederholungen“ automatisch berücksichtigt. Alte Runden können fürs neue Jahr wiederverwendet, geteilt oder importiert werden."
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        CompactButton("📥 Import") {
                            showImportHistoryDialog = true
                        }
                    }

                    if (history.isEmpty()) {
                        Text(
                            "Keine Einträge.",
                            color = TextMuted,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            softWrap = false
                        )
                    } else {
                        history.sortedByDescending { it.year }.forEach { h ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(BgSlate, RoundedCornerShape(8.dp))
                                    .border(1.dp, BorderSlate, RoundedCornerShape(8.dp))
                                    .padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            "🎄 ${h.groupName} (${h.year})",
                                            color = TextPrimary,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            "👑 ${h.adminName} · ${h.motto}" +
                                                if (h.budget.isNotBlank()) " · 💶 ${h.budget}" else "",
                                            color = TextSecondary,
                                            fontSize = 10.5.sp,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                    CompactButton("🗑️") {
                                        onConfirmDelete("Wichtel-Historie „${h.groupName} (${h.year})“ wirklich löschen?") {
                                            onSaveHistory(history.filter { it.id != h.id })
                                        }
                                    }
                                }

                                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    h.pairings.forEachIndexed { idx, pr ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .background(CardSlate, RoundedCornerShape(6.dp))
                                                .padding(horizontal = 8.dp, vertical = 3.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                "🎁 ${pr.giverName} ➔ ${pr.receiverName}",
                                                color = TextPrimary,
                                                fontSize = 11.5.sp,
                                                softWrap = true,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Text(
                                                "✕",
                                                color = WarnAmber,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier
                                                    .clickable {
                                                        onConfirmDelete("Eintrag „${pr.giverName} ➔ ${pr.receiverName}“ (${h.year}) löschen?") {
                                                            val nextPairings = h.pairings.filterIndexed { i, _ -> i != idx }
                                                            val nextHist = if (nextPairings.isEmpty()) {
                                                                history.filter { it.id != h.id }
                                                            } else {
                                                                history.map { if (it.id == h.id) it.copy(pairings = nextPairings) else it }
                                                            }
                                                            onSaveHistory(nextHist)
                                                        }
                                                    }
                                                    .padding(horizontal = 4.dp)
                                            )
                                        }
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    CompactButton("♻️ Nutzen") {
                                        reuseHistoryEntry(h)
                                    }
                                    CompactButton("📤 Teilen") {
                                        shareHistoryEntry(h)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Dialog: Schnellversand persönlicher Wichtel-Zugangslinks an alle Teilnehmer
    val qGroup = quickSendDialogGroupId?.let { qid -> groups.find { it.id == qid } }
    if (qGroup != null && qGroup.isDrawn) {
        val sentCount = qGroup.participants.count { it.notifiedVia.isNotBlank() }
        val nextOpenMember = qGroup.participants.firstOrNull { it.notifiedVia.isBlank() }

        Dialog(onDismissRequest = { quickSendDialogGroupId = null }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CardSlate, RoundedCornerShape(10.dp))
                    .border(1.dp, TreeGreen, RoundedCornerShape(10.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            "🚀 Links ($sentCount/${qGroup.participants.size})",
                            color = TextPrimary,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                        InfoHintIcon(
                            title = "Persönliche Zugangs-Links",
                            text = "Beim Antippen öffnet sich beim Teilnehmer direkt sein persönliches Fenster mit der gezogenen Person, Wunschliste, Handy-Meldung und anonymem Chat – 100 % geheim & Admin-blind!"
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    CompactButton("✓ Fertig") { quickSendDialogGroupId = null }
                }

                if (isCloudBusy) {
                    Text(
                        "⏳ Verbinde mit Online-Portal…",
                        color = WarnAmber,
                        fontSize = 11.sp,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (nextOpenMember != null) {
                    val isNextAdmin = nextOpenMember.name.trim().equals(qGroup.adminName.trim(), ignoreCase = true)
                    val nextPhone = resolveMemberPhone(nextOpenMember)
                    val nextEmail = resolveMemberEmail(nextOpenMember)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(TreeGreen.copy(alpha = 0.16f), RoundedCornerShape(8.dp))
                            .border(1.5.dp, TreeGreen, RoundedCornerShape(8.dp))
                            .padding(9.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "👉 ${nextOpenMember.name}",
                                color = TextPrimary,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                "⏭️ Abhaken",
                                color = TextSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.clickable {
                                    markParticipantNotified(qGroup, nextOpenMember.id, "Erledigt")
                                }
                            )
                        }
                        if (nextPhone.isNotBlank() || nextEmail.isNotBlank()) {
                            Text(
                                listOfNotNull(
                                    nextPhone.takeIf { it.isNotBlank() }?.let { "📱 $it" },
                                    nextEmail.takeIf { it.isNotBlank() }?.let { "✉️ $it" }
                                ).joinToString(" · "),
                                color = TextSecondary,
                                fontSize = 10.5.sp,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            if (isNextAdmin) {
                                CompactButton("🌐 Los") {
                                    val ready = ensureCloudPublishedForInvite(qGroup)
                                    val mePart = ready.participants.find { it.id == nextOpenMember.id } ?: nextOpenMember
                                    markParticipantNotified(ready, mePart.id, "Eigenes Los")
                                    runCatching {
                                        val myUrl = WichtelCloudSync.buildDirectMemberPortalUrl(ready.cloudRoundId, mePart.cloudPid, mePart.directToken)
                                        context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(myUrl)))
                                    }
                                }
                            }
                            CompactButton("💬 WA") {
                                sendDirectInviteWhatsApp(qGroup, nextOpenMember)
                            }
                            CompactButton("✉️ Mail") {
                                sendDirectInviteEmail(qGroup, nextOpenMember)
                            }
                            CompactButton("📤 App") {
                                sendDirectInviteShareApp(qGroup, nextOpenMember)
                            }
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(TreeGreen.copy(alpha = 0.16f), RoundedCornerShape(8.dp))
                            .border(1.dp, TreeGreen, RoundedCornerShape(8.dp))
                            .padding(horizontal = 9.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "🎉 Alle ${qGroup.participants.size} gesendet",
                            color = TreeGreen,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            "↺ Reset",
                            color = TextSecondary,
                            fontSize = 11.sp,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.clickable {
                                val resetG = qGroup.copy(participants = qGroup.participants.map { it.copy(notifiedVia = "") })
                                onSaveGroups(latestGroups.map { if (it.id == qGroup.id) resetG else it })
                            }
                        )
                    }
                }

                HorizontalDivider(color = BorderSlate)

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    qGroup.participants.forEach { member ->
                        val isMemberAdmin = member.name.trim().equals(qGroup.adminName.trim(), ignoreCase = true)
                        val isSent = member.notifiedVia.isNotBlank()
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(BgSlate, RoundedCornerShape(8.dp))
                                .border(1.dp, if (isSent) TreeGreen.copy(alpha = 0.6f) else BorderSlate, RoundedCornerShape(8.dp))
                                .padding(7.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    member.name + if (isMemberAdmin) " 👑" else "",
                                    color = TextPrimary,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    if (isSent) "✅ ${member.notifiedVia}" else "⏳ Offen",
                                    color = if (isSent) TreeGreen else TextMuted,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                if (isMemberAdmin) {
                                    CompactButton("🌐 Los") {
                                        val ready = ensureCloudPublishedForInvite(qGroup)
                                        val mePart = ready.participants.find { it.id == member.id } ?: member
                                        markParticipantNotified(ready, mePart.id, "Eigenes Los")
                                        runCatching {
                                            val myUrl = WichtelCloudSync.buildDirectMemberPortalUrl(ready.cloudRoundId, mePart.cloudPid, mePart.directToken)
                                            context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(myUrl)))
                                        }
                                    }
                                }
                                CompactButton("💬 WA") {
                                    sendDirectInviteWhatsApp(qGroup, member)
                                }
                                CompactButton("✉️ Mail") {
                                    sendDirectInviteEmail(qGroup, member)
                                }
                                CompactButton("📤 App") {
                                    sendDirectInviteShareApp(qGroup, member)
                                }
                                CompactButton("📋") {
                                    copyDirectInviteLink(qGroup, member)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Dialog: Wichtel-Historie importieren
    if (showImportHistoryDialog) {
        var rawImport by remember { mutableStateOf("") }
        Dialog(onDismissRequest = { showImportHistoryDialog = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CardSlate, RoundedCornerShape(10.dp))
                    .border(1.dp, BorderSlate, RoundedCornerShape(10.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        "📥 Historie-Import",
                        color = TextPrimary,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false
                    )
                    InfoHintIcon(
                        title = "Historie importieren",
                        text = "Füge hier die vom Admin geteilte Nachricht (mit WICHTEL_HISTORY_JSON:...) ein, um vergangene Paarungen zu übernehmen."
                    )
                }
                OutlinedTextField(
                    value = rawImport,
                    onValueChange = { rawImport = it },
                    label = { Text("WICHTEL_HISTORY_JSON einfügen", maxLines = 1, softWrap = false) },
                    modifier = Modifier.fillMaxWidth()
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    CompactButton("Abbrechen") { showImportHistoryDialog = false }
                    Spacer(modifier = Modifier.width(6.dp))
                    CompactButton("✓ Import") {
                        runCatching {
                            val marker = "WICHTEL_HISTORY_JSON:"
                            val jsonPart = if (rawImport.contains(marker)) {
                                rawImport.substringAfter(marker).trim()
                            } else {
                                rawImport.trim()
                            }
                            val obj = JSONObject(jsonPart)
                            val pairingsArr = obj.optJSONArray("pairings") ?: JSONArray()
                            val pairings = mutableListOf<WichtelHistoryPair>()
                            for (i in 0 until pairingsArr.length()) {
                                val p = pairingsArr.optJSONObject(i) ?: continue
                                pairings.add(
                                    WichtelHistoryPair(
                                        giverName = p.optString("giverName", ""),
                                        giverPhone = p.optString("phone", p.optString("giverPhone", "")),
                                        receiverName = p.optString("receiverName", ""),
                                        wishText = p.optString("wishText", ""),
                                        wishlistUrl = p.optString("wishlistUrl", ""),
                                        noGos = p.optString("noGos", ""),
                                        address = p.optString("address", "")
                                    )
                                )
                            }
                            if (pairings.isNotEmpty()) {
                                val imported = WichtelHistoryEntry(
                                    id = System.currentTimeMillis(),
                                    year = obj.optInt("year", LocalDate.now().year - 1),
                                    groupName = obj.optString("groupName", "Importierte Wichtelrunde"),
                                    adminName = obj.optString("adminName", "Admin"),
                                    motto = obj.optString("motto", "🎁 Klassisches Wichteln"),
                                    budget = obj.optString("budget", "25 €"),
                                    completedDateIso = obj.optString("completedDateIso", obj.optString("completedAtIso", LocalDate.now().toString())),
                                    pairings = pairings
                                )
                                onSaveHistory(listOf(imported) + history)
                                showImportHistoryDialog = false
                            }
                        }
                    }
                }
            }
        }
    }

    // Dialog: Wichtelrunde erstellen / bearbeiten / aus Historie wiederverwenden
    editingGroup?.let { eg ->
        var gName by remember(eg) { mutableStateOf(eg.groupName) }
        var gAdmin by remember(eg) { mutableStateOf(eg.adminName) }
        var gMotto by remember(eg) { mutableStateOf(eg.motto) }
        var gBudget by remember(eg) { mutableStateOf(eg.budget) }
        var gReveal by remember(eg) { mutableStateOf(formatIsoToDdMmYyyy(eg.revealDateIso)) }
        var gRevealTime by remember(eg) { mutableStateOf(eg.revealTime) }
        var gReminder by remember(eg) { mutableStateOf(eg.reminderDaysBefore.toString()) }
        var gCouples by remember(eg) { mutableStateOf(eg.excludeCouples) }
        var gLastYear by remember(eg) { mutableStateOf(eg.excludeLastYear) }

        fun saveGroupChanges() {
            val finalGroup = eg.copy(
                groupName = gName.trim().ifBlank { "Wichtelrunde" },
                adminName = gAdmin.trim().ifBlank { "Admin" },
                motto = gMotto,
                budget = gBudget.trim(),
                revealDateIso = normalizeDateInputToIso(gReveal).ifBlank { "${LocalDate.now().year}-12-24" },
                revealTime = normalizeRevealTime(gRevealTime),
                reminderDaysBefore = gReminder.toIntOrNull() ?: 7,
                excludeCouples = gCouples,
                excludeLastYear = gLastYear,
                participants = if (isCreatingGroup && eg.participants.isEmpty()) {
                    val adminContact = persons.find { it.name.equals(gAdmin.trim(), ignoreCase = true) }
                    listOf(
                        WichtelParticipant(
                            id = System.currentTimeMillis() + 1,
                            personId = adminContact?.id,
                            name = gAdmin.trim().ifBlank { "Admin" },
                            phone = adminContact?.phone.orEmpty(),
                            email = adminContact?.email.orEmpty()
                        )
                    )
                } else eg.participants
            )
            val nextList = if (isCreatingGroup) latestGroups + finalGroup else latestGroups.map { if (it.id == eg.id) finalGroup else it }
            if (finalGroup.adminName.isNotBlank() && !finalGroup.adminName.equals("Admin", true)) {
                wichtelPrefs.edit().putString("wichtel_last_admin_name", finalGroup.adminName).apply()
            }
            onSaveGroups(nextList)
            if (!isCreatingGroup && finalGroup.isDrawn && finalGroup.cloudRoundId.isNotBlank()) {
                scope.launch {
                    WichtelCloudSync.updateRoundMetaInCloud(
                        cloudRoundId = finalGroup.cloudRoundId,
                        groupName = finalGroup.groupName,
                        adminName = finalGroup.adminName,
                        motto = finalGroup.motto,
                        budget = finalGroup.budget,
                        revealDateIso = finalGroup.revealDateIso,
                        revealTime = finalGroup.revealTime,
                        forceRevealed = finalGroup.forceRevealed
                    )
                }
            }
            selectedGroupId = finalGroup.id
            isReusingHistory = false
            editingGroup = null
        }

        Dialog(onDismissRequest = { editingGroup = null }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CardSlate, RoundedCornerShape(10.dp))
                    .border(1.dp, BorderSlate, RoundedCornerShape(10.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            when {
                                isReusingHistory -> "♻️ Runde übernehmen"
                                isCreatingGroup -> "🎄 Neue Runde"
                                else -> "🎄 Runde bearbeiten"
                            },
                            color = TextPrimary,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (isReusingHistory) {
                            InfoHintIcon(
                                title = "Historie übernommen",
                                text = "${eg.participants.size} Teilnehmer & Wunschzettel aus der Historie wurden übernommen und können vor dem Start frei angepasst werden."
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        CompactButton("✕") { editingGroup = null }
                        CompactButton("✓ Speichern") { saveGroupChanges() }
                    }
                }
                HorizontalDivider(color = BorderSlate)

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    OutlinedTextField(value = gName, onValueChange = { gName = it }, label = { Text("Rundenname", maxLines = 1, softWrap = false) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = gAdmin, onValueChange = { gAdmin = it }, label = { Text("👑 Admin", maxLines = 1, softWrap = false) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (persons.isNotEmpty()) {
                        ContactSearchDropdown(
                            persons = persons,
                            selectedPersonId = persons.find { it.name.equals(gAdmin.trim(), ignoreCase = true) }?.id,
                            onSelectPerson = { p ->
                                gAdmin = p.name
                                wichtelPrefs.edit().putString("wichtel_last_admin_name", p.name).apply()
                            },
                            placeholderText = "🔎 Admin wählen"
                        )
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        items(mottos) { m ->
                            CompactButton(if (gMotto == m) "✓ $m" else m) { gMotto = m }
                        }
                    }
                    OutlinedTextField(value = gBudget, onValueChange = { gBudget = it }, label = { Text("💶 Budget", maxLines = 1, softWrap = false) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    DateInputWithCalendar(
                        value = gReveal,
                        onValueChange = { gReveal = it },
                        label = "📅 Auflösung (TT.MM.JJJJ)"
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            "🕒 Auflösungs-Uhrzeit:",
                            color = TextSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                        CompactButton(
                            label = "🕒 ${normalizeRevealTime(gRevealTime).ifBlank { "00:00" }} Uhr"
                        ) {
                            val parts = normalizeRevealTime(gRevealTime).ifBlank { "18:00" }.split(":")
                            val initHour = parts.getOrNull(0)?.toIntOrNull() ?: 18
                            val initMinute = parts.getOrNull(1)?.toIntOrNull() ?: 0
                            TimePickerDialog(
                                context,
                                { _, selectedHour, selectedMinute ->
                                    gRevealTime = "%02d:%02d".format(selectedHour, selectedMinute)
                                },
                                initHour,
                                initMinute,
                                true
                            ).show()
                        }
                    }
                    OutlinedTextField(value = gReminder, onValueChange = { gReminder = it }, label = { Text("⏰ Wecker (Tage vorher)", maxLines = 1, softWrap = false) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = gCouples, onCheckedChange = { gCouples = it })
                        Text(
                            "💑 Paar-Sperre (Stammbaum)",
                            color = TextSecondary,
                            fontSize = 12.sp,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        InfoHintIcon(
                            title = "Paar-Sperre",
                            text = "Ehe- und Lebenspartner aus dem Stammbaum werden automatisch erkannt und ziehen sich beim Auslosen nicht gegenseitig."
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = gLastYear, onCheckedChange = { gLastYear = it })
                        Text(
                            "🔄 Keine Wiederholung (Historie)",
                            color = TextSecondary,
                            fontSize = 12.sp,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        InfoHintIcon(
                            title = "Keine Wiederholung",
                            text = "Teilnehmer ziehen nicht dieselbe Person, die sie bereits in einer gespeicherten Vorjahres-Historie beschenkt haben."
                        )
                    }
                }

                HorizontalDivider(color = BorderSlate)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    CompactButton("Abbrechen") { editingGroup = null }
                    Spacer(modifier = Modifier.width(6.dp))
                    CompactButton("✓ Speichern") {
                        saveGroupChanges()
                    }
                }
            }
        }
    }

    // Dialog: Teilnehmer per Ankreuzliste (Multi-Select) einladen
    checklistGroup?.let { cg ->
        var checkedIds by remember(cg) {
            mutableStateOf(cg.participants.mapNotNull { it.personId }.toSet())
        }
        var checklistSearchQuery by remember(cg) { mutableStateOf("") }
        var checklistSelectedLetter by remember(cg) { mutableStateOf("") }
        var customFirstName by remember(cg) { mutableStateOf("") }
        var customLastName by remember(cg) { mutableStateOf("") }
        val customName = combineFirstAndLastName(customFirstName, customLastName)
        var customPhone by remember(cg) { mutableStateOf("") }

        val sortedWichtelPersons = remember(persons) { persons.sortedByLastName() }

        val groupedContacts = remember(sortedWichtelPersons, relations, checklistSearchQuery, checklistSelectedLetter) {
            val filtered = sortedWichtelPersons.filter {
                matchesPersonSearchAndLetter(it, checklistSearchQuery, checklistSelectedLetter)
            }
            val filteredIds = filtered.map { it.id }.toSet()
            val result = mutableListOf<List<PersonEntity>>()
            val visited = mutableSetOf<Long>()
            for (p in filtered) {
                if (visited.contains(p.id)) continue
                val partner = getCouplePartnerForPerson(p.id)
                if (partner != null && !visited.contains(partner.id) && filteredIds.contains(partner.id)) {
                    visited.add(p.id)
                    visited.add(partner.id)
                    result.add(listOf(p, partner))
                } else {
                    visited.add(p.id)
                    result.add(listOf(p))
                }
            }
            result
        }

        fun confirmChecklistParticipants() {
            val keptCustom = cg.participants.filter { it.personId == null }
            val nextParticipants = mutableListOf<WichtelParticipant>()
            nextParticipants.addAll(keptCustom)

            sortedWichtelPersons.filter { checkedIds.contains(it.id) }.forEach { contact ->
                val existing = cg.participants.find { it.personId == contact.id }
                if (existing != null) {
                    nextParticipants.add(existing.copy(email = existing.email.ifBlank { contact.email }))
                } else {
                    nextParticipants.add(
                        WichtelParticipant(
                            id = System.currentTimeMillis() + contact.id,
                            personId = contact.id,
                            name = contact.name,
                            phone = contact.phone,
                            email = contact.email,
                            wishText = contact.notes
                        )
                    )
                }
            }

            if (customName.isNotBlank()) {
                nextParticipants.add(
                    WichtelParticipant(
                        id = System.currentTimeMillis() + 999L,
                        personId = null,
                        name = customName.trim(),
                        phone = customPhone.trim()
                    )
                )
            }

            val oldCloudRoundId = cg.cloudRoundId
            val updatedGroup = cg.copy(
                isDrawn = false,
                cloudRoundId = "",
                cloudSyncedAt = "",
                participants = nextParticipants.map {
                    it.copy(drawnTargetId = null, notifiedVia = "", cloudPid = 0, directToken = "", cloudOpened = false, cloudHasPin = false)
                }
            )
            onSaveGroups(latestGroups.map { if (it.id == cg.id) updatedGroup else it })
            if (oldCloudRoundId.isNotBlank()) {
                scope.launch { WichtelCloudSync.deleteRoundFromCloud(oldCloudRoundId) }
            }
            checklistGroup = null
        }

        Dialog(onDismissRequest = { checklistGroup = null }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CardSlate, RoundedCornerShape(10.dp))
                    .border(1.dp, BorderSlate, RoundedCornerShape(10.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "☑️ Teilnehmer (${checkedIds.size})",
                        color = TextPrimary,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        CompactButton("Alle") { checkedIds = persons.map { it.id }.toSet() }
                        CompactButton("Keine") { checkedIds = emptySet() }
                        CompactButton("✕") { checklistGroup = null }
                        CompactButton("✓ OK") { confirmChecklistParticipants() }
                    }
                }
                ContactSearchDropdown(
                    persons = sortedWichtelPersons,
                    selectedPersonId = null,
                    onSelectPerson = { p ->
                        checkedIds = if (checkedIds.contains(p.id)) checkedIds - p.id else checkedIds + p.id
                    },
                    placeholderText = "🔎 Teilnehmer suchen",
                    confirmButtonLabel = "✓ OK",
                    onConfirmAction = { confirmChecklistParticipants() },
                    showInlineAlphabet = true,
                    externalSearchQuery = checklistSearchQuery,
                    onExternalSearchQueryChange = { checklistSearchQuery = it },
                    externalSelectedLetter = checklistSelectedLetter,
                    onExternalSelectedLetterChange = { checklistSelectedLetter = it },
                    checkedPersonIds = checkedIds,
                    onToggleCheckedPerson = { p ->
                        checkedIds = if (checkedIds.contains(p.id)) checkedIds - p.id else checkedIds + p.id
                    }
                )
                HorizontalDivider(color = BorderSlate)

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    groupedContacts.forEach { groupMembers ->
                        if (groupMembers.size == 2) {
                            val p1 = groupMembers[0]
                            val p2 = groupMembers[1]
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(BgSlate, RoundedCornerShape(8.dp))
                                    .border(1.5.dp, PartnerRose, RoundedCornerShape(8.dp))
                                    .padding(7.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        "💑 Paar-Sperre",
                                        color = PartnerRose,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                    InfoHintIcon(
                                        title = "Paar-Sperre",
                                        text = "${p1.name} & ${p2.name} sind im Stammbaum als Paar verknüpft und ziehen sich nicht gegenseitig."
                                    )
                                }
                                listOf(p1 to p2, p2 to p1).forEach { (member, _) ->
                                    val isChecked = checkedIds.contains(member.id)
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                checkedIds = if (isChecked) checkedIds - member.id else checkedIds + member.id
                                            },
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Checkbox(
                                            checked = isChecked,
                                            onCheckedChange = { ch ->
                                                checkedIds = if (ch) checkedIds + member.id else checkedIds - member.id
                                            }
                                        )
                                        Text(
                                            formatLastNameFirst(member.name),
                                            color = TextPrimary,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }
                        } else {
                            val member = groupMembers.first()
                            val isChecked = checkedIds.contains(member.id)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(BgSlate, RoundedCornerShape(6.dp))
                                    .border(1.dp, BorderSlate, RoundedCornerShape(6.dp))
                                    .clickable {
                                        checkedIds = if (isChecked) checkedIds - member.id else checkedIds + member.id
                                    }
                                    .padding(horizontal = 6.dp, vertical = 1.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = isChecked,
                                    onCheckedChange = { ch ->
                                        checkedIds = if (ch) checkedIds + member.id else checkedIds - member.id
                                    }
                                )
                                Text(
                                    formatLastNameFirst(member.name),
                                    color = TextPrimary,
                                    fontSize = 12.5.sp,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = BorderSlate)
                    Text("Weitere Person frei ergänzen:", color = TextSecondary, fontSize = 11.sp, maxLines = 1, softWrap = false)
                    FirstAndLastNameFields(
                        firstName = customFirstName,
                        onFirstNameChange = { customFirstName = it },
                        lastName = customLastName,
                        onLastNameChange = { customLastName = it }
                    )
                    OutlinedTextField(value = customPhone, onValueChange = { customPhone = it }, label = { Text("Telefon", maxLines = 1, softWrap = false) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }

                HorizontalDivider(color = BorderSlate)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    CompactButton("Abbrechen") { checklistGroup = null }
                    Spacer(modifier = Modifier.width(6.dp))
                    CompactButton("✓ OK") { confirmChecklistParticipants() }
                }
            }
        }
    }

    // Dialog: Teilnehmerdaten (und für den Admin selbst auch eigene Wunschliste) bearbeiten
    val pGroup = editingParticipantGroup
    val pItem = editingParticipant
    if (pGroup != null && pItem != null) {
        val isEditingAdminSelf = pItem.name.trim().equals(pGroup.adminName.trim(), ignoreCase = true)
        val initialPSplit = remember(pItem) { splitFullNameIntoFirstAndLast(pItem.name) }
        var pFirstName by remember(pItem) { mutableStateOf(initialPSplit.first) }
        var pLastName by remember(pItem) { mutableStateOf(initialPSplit.second) }
        val pName = combineFirstAndLastName(pFirstName, pLastName)
        var pPhone by remember(pItem) { mutableStateOf(pItem.phone) }
        var pEmail by remember(pItem) { mutableStateOf(pItem.email) }
        var pWish by remember(pItem) { mutableStateOf(pItem.wishText) }
        var pNoGos by remember(pItem) { mutableStateOf(pItem.noGos) }
        var pAddress by remember(pItem) { mutableStateOf(pItem.address) }
        var pUrl by remember(pItem) { mutableStateOf(pItem.wishlistUrl) }
        var pExtraUrls by remember(pItem) { mutableStateOf(pItem.extraWishUrls) }

        fun saveParticipantWishes() {
            if (pName.isNotBlank()) {
                val cleanedExtras = pExtraUrls.map { it.trim() }.filter { it.isNotBlank() }
                val updatedPart = if (isEditingAdminSelf) {
                    pItem.copy(
                        name = pName.trim(),
                        phone = pPhone.trim(),
                        email = pEmail.trim(),
                        wishText = pWish.trim(),
                        noGos = pNoGos.trim(),
                        address = pAddress.trim(),
                        wishlistUrl = pUrl.trim(),
                        extraWishUrls = cleanedExtras,
                        cloudHasWishlist = pWish.isNotBlank() || pUrl.isNotBlank() || cleanedExtras.isNotEmpty()
                    )
                } else {
                    pItem.copy(
                        name = pName.trim(),
                        phone = pPhone.trim(),
                        email = pEmail.trim()
                    )
                }
                val updatedGroup = pGroup.copy(
                    participants = pGroup.participants.map { if (it.id == pItem.id) updatedPart else it }
                )
                onSaveGroups(latestGroups.map { if (it.id == pGroup.id) updatedGroup else it })
                if (isEditingAdminSelf && pGroup.isDrawn && pGroup.cloudRoundId.isNotBlank() && pItem.cloudPid > 0) {
                    scope.launch {
                        WichtelCloudSync.updateParticipantWishesInCloud(
                            cloudRoundId = pGroup.cloudRoundId,
                            cloudPid = pItem.cloudPid,
                            name = updatedPart.name,
                            wishText = updatedPart.wishText,
                            noGos = updatedPart.noGos,
                            address = updatedPart.address,
                            wishlistUrl = updatedPart.wishlistUrl,
                            extraWishUrls = cleanedExtras
                        )
                    }
                }
                editingParticipantGroup = null
                editingParticipant = null
            }
        }

        Dialog(
            onDismissRequest = {
                editingParticipantGroup = null
                editingParticipant = null
            }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CardSlate, RoundedCornerShape(10.dp))
                    .border(1.dp, BorderSlate, RoundedCornerShape(10.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "🎁 ${pItem.name}",
                        color = TextPrimary,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        CompactButton("✕") {
                            editingParticipantGroup = null
                            editingParticipant = null
                        }
                        CompactButton("✓ Speichern") { saveParticipantWishes() }
                    }
                }
                HorizontalDivider(color = BorderSlate)

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    FirstAndLastNameFields(
                        firstName = pFirstName,
                        onFirstNameChange = { pFirstName = it },
                        lastName = pLastName,
                        onLastNameChange = { pLastName = it }
                    )
                    OutlinedTextField(value = pPhone, onValueChange = { pPhone = it }, label = { Text("Telefon", maxLines = 1, softWrap = false) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = pEmail, onValueChange = { pEmail = it }, label = { Text("E-Mail", maxLines = 1, softWrap = false) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (isEditingAdminSelf) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = pWish,
                                onValueChange = { pWish = it },
                                label = { Text("🎁 Wünsche", maxLines = 1, softWrap = false) },
                                modifier = Modifier.weight(1f)
                            )
                            CompactButton("🔎") {
                                runCatching {
                                    val q = pWish.trim()
                                    val url = if (q.isNotBlank()) "https://www.amazon.de/s?k=${android.net.Uri.encode(q)}" else "https://www.amazon.de"
                                    context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
                                }
                            }
                        }
                        OutlinedTextField(
                            value = pNoGos,
                            onValueChange = { pNoGos = it },
                            label = { Text("🚫 Nicht schenken / Größen", maxLines = 1, softWrap = false) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = pAddress,
                            onValueChange = { pAddress = it },
                            label = { Text("📦 Post-Adresse", maxLines = 1, softWrap = false) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = pUrl,
                            onValueChange = { pUrl = it },
                            label = { Text("🛒 Wunsch-Link (z. B. Amazon)", maxLines = 1, softWrap = false) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        pExtraUrls.forEachIndexed { idx, extraUrl ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = extraUrl.replace("\n", "").replace("\r", ""),
                                    onValueChange = { newVal ->
                                        pExtraUrls = pExtraUrls.toMutableList().also { it[idx] = newVal.replace("\n", "").replace("\r", "") }
                                    },
                                    label = { Text("🔗 Link ${idx + 2}", maxLines = 1, softWrap = false, fontSize = 11.sp) },
                                    modifier = Modifier.weight(1f),
                                    singleLine = true,
                                    maxLines = 1
                                )
                                Text(
                                    "✕",
                                    color = WarnAmber,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.clickable {
                                        pExtraUrls = pExtraUrls.toMutableList().also { it.removeAt(idx) }
                                    }
                                )
                            }
                        }
                        CompactButton("+ Link") {
                            pExtraUrls = pExtraUrls + ""
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(BgSlate, RoundedCornerShape(8.dp))
                                .border(1.dp, BorderSlate, RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = "🔒 Die Geschenkwünsche von ${pItem.name} sind privat und nur für den jeweiligen geheimen Wichtel im Portal sichtbar.",
                                color = TextSecondary,
                                fontSize = 11.5.sp
                            )
                        }
                    }
                }

                HorizontalDivider(color = BorderSlate)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    CompactButton("Abbrechen") {
                        editingParticipantGroup = null
                        editingParticipant = null
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    CompactButton("✓ Speichern") { saveParticipantWishes() }
                }
            }
        }
    }

    // Dialog: Anonyme Wichtel-Frage
    anonQuestionTarget?.let { (g, target) ->
        var qText by remember(target) { mutableStateOf("") }
        Dialog(onDismissRequest = { anonQuestionTarget = null }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CardSlate, RoundedCornerShape(10.dp))
                    .border(1.dp, BorderSlate, RoundedCornerShape(10.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        "🕵️ Anonyme Frage",
                        color = TextPrimary,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false
                    )
                    InfoHintIcon(
                        title = "Geheimer Bote",
                        text = "Stelle ${target.name} über den Gruppenadmin eine Frage (z. B. nach Größe oder Farbe), ohne deine Identität zu verraten."
                    )
                }
                OutlinedTextField(
                    value = qText,
                    onValueChange = { qText = it },
                    label = { Text("Frage an ${target.name.substringBefore(" ")}", maxLines = 1, softWrap = false) },
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    CompactButton("Abbrechen") { anonQuestionTarget = null }
                    Spacer(modifier = Modifier.width(6.dp))
                    CompactButton("💬 Fragen") {
                        if (qText.isNotBlank()) {
                            runCatching {
                                val msg = "🕵️🎄 *Geheime Wichtel-Frage* aus der Runde „${g.groupName}“:\n\nDein geheimer Wichtel lässt über Gruppenadmin ${g.adminName} fragen:\n„${qText.trim()}“\n\nAntworte einfach hier – deine Antwort wird anonym weitergeleitet! 🤫"
                                val cleanPhone = target.phone.replace(Regex("[^0-9]"), "")
                                val url = if (cleanPhone.isNotBlank()) {
                                    "https://wa.me/$cleanPhone?text=${android.net.Uri.encode(msg)}"
                                } else {
                                    "https://wa.me/?text=${android.net.Uri.encode(msg)}"
                                }
                                context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
                            }
                            anonQuestionTarget = null
                        }
                    }
                }
            }
        }
    }

    // Dialog: Geheimes Einzel-Los für einen Teilnehmer
    secretPeekPair?.let { (g, giver, target) ->
        val allUrls = (listOf(target.wishlistUrl) + target.extraWishUrls).filter { it.isNotBlank() }
        Dialog(onDismissRequest = { secretPeekPair = null }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CardSlate, RoundedCornerShape(10.dp))
                    .border(1.dp, TreeGreen, RoundedCornerShape(10.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    "🤫 Los: ${giver.name}",
                    color = TextPrimary,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    "${g.groupName} · ${g.budget}",
                    color = TextSecondary,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(BgSlate, RoundedCornerShape(8.dp))
                        .border(1.dp, TreeGreen, RoundedCornerShape(8.dp))
                        .padding(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text("Du beschenkst:", color = TextMuted, fontSize = 11.sp, maxLines = 1, softWrap = false)
                    Text("🎁 ${target.name}", color = TreeGreen, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                    if (target.wishText.isNotBlank()) {
                        Text("📝 ${target.wishText}", color = TextPrimary, fontSize = 12.sp, textAlign = TextAlign.Center)
                    }
                    if (target.noGos.isNotBlank()) {
                        Text("🚫 ${target.noGos}", color = WarnAmber, fontSize = 11.5.sp, textAlign = TextAlign.Center)
                    }
                    if (target.address.isNotBlank()) {
                        Text("📦 ${target.address}", color = TextSecondary, fontSize = 11.sp, textAlign = TextAlign.Center)
                    }
                    allUrls.forEachIndexed { idx, u ->
                        CompactButton("🛒 Link ${idx + 1}") {
                            runCatching {
                                val url = if (u.startsWith("http")) u else "https://$u"
                                context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CompactButton("🕵️ Frage") {
                        secretPeekPair = null
                        anonQuestionTarget = g to target
                    }
                    CompactButton("✓ OK") { secretPeekPair = null }
                }
            }
        }
    }

    // Dialog: Verschlüsselten Wichtel-Los-Code entschlüsseln
    if (showDecodeSecretDialog) {
        var rawCodeInput by remember { mutableStateOf("") }
        var decodedObj by remember { mutableStateOf<JSONObject?>(null) }
        var decodeError by remember { mutableStateOf(false) }

        Dialog(onDismissRequest = { showDecodeSecretDialog = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CardSlate, RoundedCornerShape(10.dp))
                    .border(1.dp, AccentSteel, RoundedCornerShape(10.dp))
                    .padding(12.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        "🔐 Code öffnen",
                        color = TextPrimary,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false
                    )
                    InfoHintIcon(
                        title = "Geheim-Code öffnen",
                        text = "Füge hier den Code (WICHTEL_SECRET:...) ein, um dein Offline-Los anzuzeigen."
                    )
                }
                OutlinedTextField(
                    value = rawCodeInput,
                    onValueChange = {
                        rawCodeInput = it
                        decodeError = false
                    },
                    label = { Text("WICHTEL_SECRET:...", maxLines = 1, softWrap = false) },
                    modifier = Modifier.fillMaxWidth()
                )
                if (decodeError) {
                    Text(
                        "⚠️ Ungültiger Code.",
                        color = WarnAmber,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
                decodedObj?.let { d ->
                    val targetName = d.optString("t", "?")
                    val giverName = d.optString("f", "")
                    val groupName = d.optString("g", "Wichtelrunde")
                    val budget = d.optString("b", "")
                    val wish = d.optString("w", "")
                    val noGos = d.optString("n", "")
                    val addr = d.optString("d", "")
                    val urlsArr = d.optJSONArray("u") ?: JSONArray()
                    val urls = (0 until urlsArr.length()).mapNotNull { idx ->
                        urlsArr.optString(idx).takeIf { it.isNotBlank() }
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(BgSlate, RoundedCornerShape(8.dp))
                            .border(1.5.dp, TreeGreen, RoundedCornerShape(8.dp))
                            .padding(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            "🎄 $groupName" + if (budget.isNotBlank()) " · $budget" else "",
                            color = TextSecondary,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            "$giverName beschenkt:",
                            color = TextMuted,
                            fontSize = 11.sp,
                            maxLines = 1,
                            softWrap = false
                        )
                        Text(
                            "🎁 $targetName",
                            color = TreeGreen,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (wish.isNotBlank()) {
                            Text("📝 $wish", color = TextPrimary, fontSize = 12.sp, textAlign = TextAlign.Center)
                        }
                        if (noGos.isNotBlank()) {
                            Text("🚫 $noGos", color = WarnAmber, fontSize = 11.5.sp, textAlign = TextAlign.Center)
                        }
                        if (addr.isNotBlank()) {
                            Text("📦 $addr", color = TextSecondary, fontSize = 11.sp, textAlign = TextAlign.Center)
                        }
                        urls.forEachIndexed { idx, u ->
                            CompactButton("🛒 Link ${idx + 1}") {
                                runCatching {
                                    val url = if (u.startsWith("http")) u else "https://$u"
                                    context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
                                }
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    CompactButton("Schließen") { showDecodeSecretDialog = false }
                    Spacer(modifier = Modifier.width(6.dp))
                    CompactButton("🔓 Öffnen") {
                        val match = Regex("WICHTEL_SECRET:([A-Za-z0-9+/=_\\-]+)").find(rawCodeInput.trim())
                        val b64Part = match?.groupValues?.getOrNull(1) ?: rawCodeInput.trim()
                        val parsed = runCatching {
                            val jsonStr = String(android.util.Base64.decode(b64Part, android.util.Base64.DEFAULT), Charsets.UTF_8)
                            JSONObject(jsonStr)
                        }.getOrNull()
                        if (parsed != null && parsed.optString("t").isNotBlank()) {
                            decodedObj = parsed
                            decodeError = false
                        } else {
                            decodedObj = null
                            decodeError = true
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CompactButton(
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .background(BtnBg, RoundedCornerShape(6.dp))
            .border(1.dp, BorderSlate, RoundedCornerShape(6.dp))
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            style = CenteredPillTextStyle,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}
