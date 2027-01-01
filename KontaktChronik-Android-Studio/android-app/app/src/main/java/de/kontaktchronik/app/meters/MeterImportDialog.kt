package de.kontaktchronik.app.meters

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import de.kontaktchronik.app.ui.AppThemeSpec
import de.kontaktchronik.app.ui.CompactButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
private fun ImportPill(
    label: String,
    selected: Boolean,
    accent: Color,
    theme: AppThemeSpec,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .background(
                if (selected) accent.copy(alpha = if (theme.isLight) 0.16f else 0.24f) else theme.btnBg,
                RoundedCornerShape(8.dp)
            )
            .border(if (selected) 1.5.dp else 1.dp, if (selected) accent else theme.borderSlate, RoundedCornerShape(8.dp))
            .clip(RoundedCornerShape(8.dp))
            .clickable { onClick() }
            .padding(horizontal = 9.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) (if (theme.isLight) accent else theme.textPrimary) else theme.textSecondary,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun MeterImportDialog(
    themeSpec: AppThemeSpec,
    existingReadings: List<MeterReadingEntity>,
    configs: Map<String, MeterConfig>,
    defaultMeterType: String,
    onDismiss: () -> Unit,
    onImportReadings: (List<MeterReadingEntity>) -> Unit,
    onUpdateExistingReading: (MeterReadingEntity) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var modeTab by remember { mutableStateOf("IMPORT") } // "IMPORT" | "AUDIT"
    var selectedDefaultMeter by remember { mutableStateOf(defaultMeterType) }
    var showPasteArea by remember { mutableStateOf(false) }
    var pastedText by remember { mutableStateOf("") }
    var detectedFormat by remember { mutableStateOf("") }
    var skippedLines by remember { mutableStateOf<List<String>>(emptyList()) }
    var showSkipped by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf("") }
    var onlyIssuesFilter by remember { mutableStateOf(false) }
    var showIgnoredFilter by remember { mutableStateOf(false) }
    var editingCandidate by remember { mutableStateOf<ImportCandidateRow?>(null) }

    var candidateRows by remember { mutableStateOf<List<ImportCandidateRow>>(emptyList()) }
    var auditRows by remember {
        mutableStateOf(MeterPlausibilityChecker.evaluateExisting(existingReadings))
    }

    LaunchedEffect(existingReadings, modeTab) {
        if (modeTab == "AUDIT") {
            auditRows = MeterPlausibilityChecker.evaluateExisting(existingReadings)
        }
    }

    fun applyParseResult(res: MeterImportParseResult) {
        detectedFormat = res.detectedFormat
        skippedLines = res.skippedLines
        val evaluated = MeterPlausibilityChecker.evaluate(res.rows, existingReadings)
        // Exakte DB-Duplikate automatisch abwählen
        val withDupDefaults = evaluated.map { row ->
            val isDbDup = row.issues.any { it.kind == PlausibilityKind.DUPLICATE }
            if (isDbDup) row.copy(selected = false) else row
        }
        candidateRows = MeterPlausibilityChecker.evaluate(withDupDefaults, existingReadings)
        showIgnoredFilter = false
        onlyIssuesFilter = false
        val warnCnt = candidateRows.count { it.issues.any { iss -> iss.severity == PlausibilitySeverity.WARNING } }
        statusMsg = if (candidateRows.isEmpty()) {
            "⚠️ Keine gültigen Zeilen erkannt."
        } else {
            "✅ ${candidateRows.size} Einträge aus ${res.detectedFormat} geladen ($warnCnt auffällig)."
        }
    }

    fun reevaluateCandidates(updated: List<ImportCandidateRow>) {
        candidateRows = MeterPlausibilityChecker.evaluate(updated, existingReadings)
    }

    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            statusMsg = "⏳ Lese Datei…"
            scope.launch {
                val result = runCatching {
                    withContext(Dispatchers.IO) {
                        MeterFileImporter.parseFromUri(context, uri, selectedDefaultMeter)
                    }
                }
                result.onSuccess { applyParseResult(it) }
                    .onFailure { statusMsg = "⚠️ Fehler: ${it.localizedMessage ?: "Datei nicht lesbar"}" }
            }
        }
    }

    val activeList = if (modeTab == "IMPORT") candidateRows else auditRows
    val warnCount = activeList.count { it.issues.any { iss -> iss.severity == PlausibilitySeverity.WARNING } }
    val dupCount = activeList.count { it.issues.any { iss -> iss.kind == PlausibilityKind.DUPLICATE } }
    val ignoredCount = activeList.count { it.plausibilityIgnored }
    val okCount = activeList.count { it.issues.isEmpty() && !it.plausibilityIgnored }
    val suggestedCount = activeList.count { it.issues.any { iss -> iss.suggestedValue != null } }
    val selectedCount = candidateRows.count { it.selected }

    val displayedRows = remember(activeList, onlyIssuesFilter, showIgnoredFilter, modeTab) {
        when {
            showIgnoredFilter -> activeList.filter { it.plausibilityIgnored }
            onlyIssuesFilter -> activeList.filter { it.issues.isNotEmpty() }
            modeTab == "AUDIT" -> activeList.filter { it.issues.isNotEmpty() }
            else -> activeList
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.96f)
                .widthIn(max = 460.dp)
                .heightIn(max = 760.dp)
                .background(themeSpec.cardSlate, RoundedCornerShape(16.dp))
                .border(1.5.dp, themeSpec.borderSlate, RoundedCornerShape(16.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "📥 Import, Export & Prüfung",
                    color = themeSpec.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
                CompactButton("✕") { onDismiss() }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ImportPill("📥 Importieren", modeTab == "IMPORT", themeSpec.accent, themeSpec) {
                    modeTab = "IMPORT"
                    showIgnoredFilter = false
                    onlyIssuesFilter = false
                }
                ImportPill(
                    "🔍 Bestand prüfen (${auditRows.count { it.issues.isNotEmpty() }})",
                    modeTab == "AUDIT",
                    themeSpec.accent,
                    themeSpec
                ) {
                    modeTab = "AUDIT"
                    showIgnoredFilter = false
                    onlyIssuesFilter = false
                }
                Spacer(modifier = Modifier.weight(1f))
                CompactButton("📤 CSV") {
                    MeterCsvExporter.shareCsvFile(context, existingReadings, configs)
                        .onSuccess { statusMsg = "📤 Export erstellt: $it" }
                        .onFailure { statusMsg = "⚠️ Export fehlgeschlagen: ${it.localizedMessage}" }
                }
            }

            HorizontalDivider(color = themeSpec.borderSlate)

            if (modeTab == "IMPORT") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Standard:", color = themeSpec.textMuted, fontSize = 10.5.sp)
                    MeterType.values().forEach { mt ->
                        ImportPill("${mt.icon} ${mt.label}", selectedDefaultMeter == mt.id, Color(mt.colorHex), themeSpec) {
                            selectedDefaultMeter = mt.id
                        }
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CompactButton("📂 Datei (CSV/XLSX/ODS/JSON)", modifier = Modifier.weight(1.3f)) {
                        runCatching { filePicker.launch(arrayOf("*/*")) }
                            .onFailure { statusMsg = "⚠️ Dateiauswahl fehlgeschlagen" }
                    }
                    CompactButton(if (showPasteArea) "▲ Text zu" else "📋 Text", modifier = Modifier.weight(0.7f)) {
                        showPasteArea = !showPasteArea
                    }
                }

                if (showPasteArea) {
                    OutlinedTextField(
                        value = pastedText,
                        onValueChange = { pastedText = it },
                        label = { Text("CSV / Excel-Tabelle hier einfügen") },
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth()
                    )
                    CompactButton("🔍 Text auswerten", modifier = Modifier.fillMaxWidth()) {
                        if (pastedText.isNotBlank()) {
                            applyParseResult(MeterFileImporter.parseCsvOrText(pastedText, "Eingefügter Text", selectedDefaultMeter))
                        }
                    }
                }
            }

            if (statusMsg.isNotBlank()) {
                Text(
                    text = statusMsg,
                    color = if (statusMsg.startsWith("⚠️")) Color(0xFFD97706) else themeSpec.treeGreen,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            if (activeList.isNotEmpty() || modeTab == "AUDIT") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (detectedFormat.isNotBlank() && modeTab == "IMPORT") {
                        ImportPill(detectedFormat, true, themeSpec.accent, themeSpec) {}
                    }
                    ImportPill("✅ $okCount OK", !onlyIssuesFilter && !showIgnoredFilter && modeTab == "IMPORT", themeSpec.treeGreen, themeSpec) {
                        onlyIssuesFilter = false
                        showIgnoredFilter = false
                    }
                    ImportPill("⚠️ $warnCount Auffällig", onlyIssuesFilter && !showIgnoredFilter, Color(0xFFD97706), themeSpec) {
                        showIgnoredFilter = false
                        onlyIssuesFilter = !onlyIssuesFilter
                    }
                    if (dupCount > 0) {
                        ImportPill("ℹ️ $dupCount Duplikat", false, themeSpec.accent, themeSpec) {
                            showIgnoredFilter = false
                            onlyIssuesFilter = true
                        }
                    }
                    if (ignoredCount > 0) {
                        ImportPill("🙈 $ignoredCount Ignoriert", showIgnoredFilter, themeSpec.textSecondary, themeSpec) {
                            onlyIssuesFilter = false
                            showIgnoredFilter = !showIgnoredFilter
                        }
                    }
                }

                if (suggestedCount > 0) {
                    CompactButton("✨ Alle $suggestedCount Korrekturvorschläge anwenden", modifier = Modifier.fillMaxWidth()) {
                        if (modeTab == "IMPORT") {
                            val updated = candidateRows.map { row ->
                                val sug = row.issues.firstNotNullOfOrNull { it.suggestedValue }
                                if (sug != null) row.copy(value = sug) else row
                            }
                            reevaluateCandidates(updated)
                            statusMsg = "✨ $suggestedCount Vorschläge übernommen – bitte kurz prüfen."
                        } else {
                            auditRows.forEach { row ->
                                val sug = row.issues.firstNotNullOfOrNull { it.suggestedValue }
                                val ex = existingReadings.find { it.id == row.existingReadingId }
                                if (sug != null && ex != null) {
                                    onUpdateExistingReading(ex.copy(value = sug))
                                }
                            }
                            statusMsg = "✨ $suggestedCount gespeicherte Stände korrigiert."
                        }
                    }
                }
            }

            LazyColumn(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (modeTab == "AUDIT" && displayedRows.isEmpty()) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(themeSpec.bgSlate, RoundedCornerShape(10.dp))
                                .padding(14.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (existingReadings.isEmpty()) {
                                    "Noch keine Zählerstände zum Prüfen vorhanden."
                                } else {
                                    "✅ Alle ${existingReadings.size} gespeicherten Zählerstände wirken plausibel!"
                                },
                                color = themeSpec.treeGreen,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                } else if (modeTab == "IMPORT" && candidateRows.isEmpty()) {
                    item {
                        Text(
                            text = "Unterstützte Formate: CSV (; / , / Tab), TXT, Excel (.xlsx), LibreOffice (.ods) und JSON. Sowohl Einzelspalten (Datum;Zählerart;Stand;Bemerkung) als auch breite Tabellen (Datum;Strom;Gas;Wasser) werden automatisch erkannt.",
                            color = themeSpec.textSecondary,
                            fontSize = 11.5.sp
                        )
                    }
                }

                items(displayedRows, key = { "${modeTab}_${it.localId}_${it.existingReadingId ?: 0}" }) { row ->
                    val mt = MeterType.fromId(row.meterType)
                    val cfg = configs[mt.id] ?: MeterConfig(meterType = mt.id, unit = mt.defaultUnit)
                    val hasWarn = row.issues.any { it.severity == PlausibilitySeverity.WARNING }
                    val hasDup = row.issues.any { it.kind == PlausibilityKind.DUPLICATE }
                    val borderCol = when {
                        hasWarn -> Color(0xFFF59E0B)
                        hasDup -> themeSpec.accent.copy(alpha = 0.6f)
                        else -> themeSpec.borderSlate
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(themeSpec.bgSlate, RoundedCornerShape(9.dp))
                            .border(if (hasWarn) 1.5.dp else 1.dp, borderCol, RoundedCornerShape(9.dp))
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (modeTab == "IMPORT") {
                                Checkbox(
                                    checked = row.selected,
                                    onCheckedChange = { checked ->
                                        reevaluateCandidates(candidateRows.map { if (it.localId == row.localId) it.copy(selected = checked) else it })
                                    },
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${mt.icon} ${formatMeterNumberDe(row.value, 2)} ${cfg.effectiveUnit()} • ${formatMeterDateDe(row.dateIso)}",
                                    color = if (row.selected) themeSpec.textPrimary else themeSpec.textMuted,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val sub = buildList {
                                    if (mt == MeterType.STROM && row.feedInValue != null) {
                                        add("☀️ Rückspeisung: ${formatMeterNumberDe(row.feedInValue, 2)} ${cfg.effectiveUnit()}")
                                    }
                                    if (row.isMeterReset) add("🔄 Zählerwechsel")
                                    if (row.remarks.isNotEmpty()) add(row.remarks.joinToString(" • "))
                                }.joinToString(" | ")
                                if (sub.isNotBlank()) {
                                    Text(sub, color = themeSpec.textSecondary, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            CompactButton("✏️") { editingCandidate = row }
                        }

                        if (row.plausibilityIgnored) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(themeSpec.cardSlate, RoundedCornerShape(7.dp))
                                    .border(1.dp, themeSpec.borderSlate, RoundedCornerShape(7.dp))
                                    .padding(horizontal = 7.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "🙈 Prüfung ignoriert",
                                    color = themeSpec.textSecondary,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                CompactButton("↩️ Wieder prüfen") {
                                    if (modeTab == "IMPORT") {
                                        reevaluateCandidates(candidateRows.map {
                                            if (it.localId == row.localId) it.copy(plausibilityIgnored = false) else it
                                        })
                                    } else {
                                        existingReadings.find { it.id == row.existingReadingId }?.let { ex ->
                                            onUpdateExistingReading(ex.copy(plausibilityIgnored = false))
                                        }
                                    }
                                }
                            }
                        }

                        row.issues.forEach { issue ->
                            val issueCol = if (issue.severity == PlausibilitySeverity.WARNING) Color(0xFFD97706) else themeSpec.accent
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(issueCol.copy(alpha = 0.12f), RoundedCornerShape(7.dp))
                                    .padding(horizontal = 7.dp, vertical = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "${if (issue.severity == PlausibilitySeverity.WARNING) "⚠️" else "ℹ️"} ${issue.message}",
                                    color = issueCol,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    if (issue.suggestedValue != null && issue.suggestedActionLabel != null) {
                                        CompactButton(issue.suggestedActionLabel) {
                                            if (modeTab == "IMPORT") {
                                                reevaluateCandidates(candidateRows.map {
                                                    if (it.localId == row.localId) it.copy(value = issue.suggestedValue, selected = true, plausibilityIgnored = false) else it
                                                })
                                            } else {
                                                existingReadings.find { it.id == row.existingReadingId }?.let { ex ->
                                                    onUpdateExistingReading(ex.copy(value = issue.suggestedValue, plausibilityIgnored = false))
                                                }
                                            }
                                        }
                                    }
                                    if (issue.kind == PlausibilityKind.BACKWARDS || issue.kind == PlausibilityKind.SPIKE) {
                                        CompactButton("🔄 Zählerwechsel") {
                                            if (modeTab == "IMPORT") {
                                                val newRems = (row.remarks + "Zählerwechsel").distinct()
                                                reevaluateCandidates(candidateRows.map {
                                                    if (it.localId == row.localId) it.copy(isMeterReset = true, remarks = newRems) else it
                                                })
                                            } else {
                                                existingReadings.find { it.id == row.existingReadingId }?.let { ex ->
                                                    val newRems = (allRemarksForReading(ex) + "Zählerwechsel").distinct()
                                                    onUpdateExistingReading(ex.copy(isMeterReset = true, remarksJson = serializeRemarksJson(newRems)))
                                                }
                                            }
                                        }
                                    }
                                    CompactButton("🙈 Ignorieren") {
                                        if (modeTab == "IMPORT") {
                                            reevaluateCandidates(candidateRows.map {
                                                if (it.localId == row.localId) it.copy(plausibilityIgnored = true) else it
                                            })
                                            statusMsg = "🙈 Hinweis für ${formatMeterDateDe(row.dateIso)} ignoriert."
                                        } else {
                                            existingReadings.find { it.id == row.existingReadingId }?.let { ex ->
                                                onUpdateExistingReading(ex.copy(plausibilityIgnored = true))
                                                statusMsg = "🙈 Prüfung für ${formatMeterDateDe(ex.dateIso)} ignoriert."
                                            }
                                        }
                                    }
                                    if (modeTab == "IMPORT" && row.selected) {
                                        CompactButton("⏭ Weglassen") {
                                            reevaluateCandidates(candidateRows.map {
                                                if (it.localId == row.localId) it.copy(selected = false) else it
                                            })
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (modeTab == "IMPORT" && skippedLines.isNotEmpty()) {
                    item {
                        Text(
                            text = if (showSkipped) "▲ Übersprungene Zeilen (${skippedLines.size}) ausblenden" else "▼ Übersprungene Zeilen (${skippedLines.size}) anzeigen",
                            color = themeSpec.accent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clickable { showSkipped = !showSkipped }
                        )
                        if (showSkipped) {
                            skippedLines.take(15).forEach { msg ->
                                Text("• $msg", color = themeSpec.textMuted, fontSize = 10.sp)
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = themeSpec.borderSlate)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CompactButton("Schließen") { onDismiss() }
                if (modeTab == "IMPORT" && candidateRows.isNotEmpty()) {
                    CompactButton("📥 $selectedCount Stände importieren") {
                        val toSave = candidateRows.filter { it.selected }.map { c ->
                            MeterReadingEntity(
                                meterType = c.meterType,
                                value = c.value,
                                dateIso = c.dateIso,
                                timeHm = c.timeHm,
                                remarksJson = serializeRemarksJson(c.remarks),
                                isMeterReset = c.isMeterReset || c.remarks.any { it.equals("Zählerwechsel", true) },
                                createdAtEpochMs = System.currentTimeMillis(),
                                feedInValue = if (c.meterType == MeterType.STROM.id) c.feedInValue else null,
                                plausibilityIgnored = c.plausibilityIgnored
                            )
                        }
                        if (toSave.isNotEmpty()) {
                            onImportReadings(toSave)
                            onDismiss()
                        }
                    }
                }
            }
        }
    }

    editingCandidate?.let { editRow ->
        var valInput by remember(editRow.localId) { mutableStateOf(formatInputNumberDe(editRow.value)) }
        var feedInInput by remember(editRow.localId) { mutableStateOf(editRow.feedInValue?.let { formatInputNumberDe(it) }.orEmpty()) }
        var mTypeInput by remember(editRow.localId) { mutableStateOf(editRow.meterType) }
        var resetInput by remember(editRow.localId) { mutableStateOf(editRow.isMeterReset) }
        Dialog(onDismissRequest = { editingCandidate = null }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(themeSpec.cardSlate, RoundedCornerShape(12.dp))
                    .border(1.dp, themeSpec.borderSlate, RoundedCornerShape(12.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("✏️ Zeile korrigieren (${formatMeterDateDe(editRow.dateIso)})", color = themeSpec.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    MeterType.values().forEach { mt ->
                        ImportPill("${mt.icon} ${mt.label}", mTypeInput == mt.id, Color(mt.colorHex), themeSpec) {
                            mTypeInput = mt.id
                        }
                    }
                }
                OutlinedTextField(
                    value = valInput,
                    onValueChange = { valInput = it },
                    label = { Text("Zählerstand") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (mTypeInput == MeterType.STROM.id) {
                    OutlinedTextField(
                        value = feedInInput,
                        onValueChange = { feedInInput = it },
                        label = { Text("☀️ Rückspeisung (optional, kWh)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Checkbox(checked = resetInput, onCheckedChange = { resetInput = it })
                    Text("Zählerwechsel / Neuer Startwert", color = themeSpec.textPrimary, fontSize = 12.sp)
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)) {
                    CompactButton("Abbrechen") { editingCandidate = null }
                    CompactButton("✓ OK") {
                        val parsed = parseGermanDecimal(valInput)
                        val parsedFeedIn = if (mTypeInput == MeterType.STROM.id && feedInInput.isNotBlank()) {
                            parseGermanDecimal(feedInInput)?.takeIf { it >= 0.0 }
                        } else null
                        if (parsed != null && parsed >= 0.0) {
                            if (modeTab == "IMPORT") {
                                reevaluateCandidates(candidateRows.map {
                                    if (it.localId == editRow.localId) {
                                        it.copy(
                                            value = parsed,
                                            meterType = mTypeInput,
                                            isMeterReset = resetInput,
                                            feedInValue = parsedFeedIn
                                        )
                                    } else it
                                })
                            } else {
                                existingReadings.find { it.id == editRow.existingReadingId }?.let { ex ->
                                    onUpdateExistingReading(
                                        ex.copy(
                                            value = parsed,
                                            meterType = mTypeInput,
                                            isMeterReset = resetInput,
                                            feedInValue = parsedFeedIn
                                        )
                                    )
                                }
                            }
                        }
                        editingCandidate = null
                    }
                }
            }
        }
    }
}
