@file:OptIn(ExperimentalMaterial3Api::class)

package nl.fontys.foodcompass.ui.calibration

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import java.text.SimpleDateFormat
import java.util.Date
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.fontys.foodcompass.positioning.BeaconSignal
import nl.fontys.foodcompass.positioning.BleBeaconScanner
import nl.fontys.foodcompass.positioning.PositioningStatus
import nl.fontys.foodcompass.positioning.ScannerAvailability
import nl.fontys.foodcompass.positioning.ZoneEstimate
import nl.fontys.foodcompass.ui.components.SectionTitle
import nl.fontys.foodcompass.ui.components.ZoneProofPanel
import nl.fontys.foodcompass.positioning.ZoneTestResult
import nl.fontys.foodcompass.positioning.ZoneTester
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import java.util.Locale

/** Same thresholds as [nl.fontys.foodcompass.positioning.ZoneEstimator]. */
private const val MIN_RSSI = -90
private const val MIN_MARGIN_DB = 4

@Composable
fun BeaconCheckScreen(viewModel: BeaconCheckViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var saveResult by remember { mutableStateOf<String?>(null) }
    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        saveResult = runCatching {
            context.contentResolver.openOutputStream(uri)?.use { it.write(viewModel.csv().toByteArray(Charsets.UTF_8)) }
                ?: error("Could not open the file")
            "Saved ${state.recordedReadings} readings and ${state.marks} marks."
        }.getOrElse { "Could not save: ${it.message}" }
    }
    val saveTestsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        saveResult = runCatching {
            context.contentResolver.openOutputStream(uri)?.use { it.write(viewModel.zoneTestCsv().toByteArray(Charsets.UTF_8)) }
                ?: error("Could not open the file")
            "Saved ${state.zoneTestResults.size} zone tests."
        }.getOrElse { "Could not save: ${it.message}" }
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        viewModel.start()
    }
    LaunchedEffect(Unit) {
        if (state.availability == ScannerAvailability.MISSING_PERMISSION) {
            permissionLauncher.launch(BleBeaconScanner.requiredPermissions())
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Beacon check", fontWeight = FontWeight.Bold)
                        Text(
                            if (state.simulated) "Simulated beacons" else "Live RSSI · ${state.storeName}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    IconButton(onClick = { viewModel.start() }) { Icon(Icons.Default.Refresh, contentDescription = "Restart scan") }
                },
            )
        },
    ) { padding ->
        val storeSignals = state.signals.filter { it.beacon != null }
        val otherSignals = state.signals.filter { it.beacon == null }

        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                ScannerBanner(
                    availability = state.availability,
                    simulated = state.simulated,
                    error = state.scanError,
                    onAllow = { permissionLauncher.launch(BleBeaconScanner.requiredPermissions()) },
                    onRetry = { viewModel.start() },
                    onSimulate = { viewModel.start(simulate = it) },
                )
            }
            item { ZoneDecisionCard(state.estimate, state.zones.mapValues { it.value.name }) }
            item {
                Card {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Signal proof (what the customer sees)", fontWeight = FontWeight.SemiBold)
                        ZoneProofPanel(state.proof, state.zones, simulated = state.simulated)
                    }
                }
            }
            item {
                ZoneTestCard(
                    state = state,
                    onCondition = viewModel::setZoneTestCondition,
                    onStart = viewModel::startZoneTest,
                    onCancel = viewModel::cancelZoneTest,
                    onClear = viewModel::clearZoneTests,
                    onSave = {
                        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
                        saveTestsLauncher.launch("zone-tests-$stamp.csv")
                    },
                )
            }
            item {
                RecorderCard(
                    state = state,
                    onLabel = viewModel::setRecordLabel,
                    onStart = viewModel::startRecording,
                    onStop = viewModel::stopRecording,
                    onMark = viewModel::mark,
                    onSave = {
                        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                        saveLauncher.launch("foodcompass-rssi-$stamp.csv")
                    },
                    saveResult = saveResult,
                )
            }
            item {
                SectionTitle(
                    "Store beacons · ${storeSignals.count { it.heard }}/${storeSignals.size} heard",
                    subtitle = "Expected: UUID ${state.storeUuid ?: "–"}, major ${state.storeMajor}",
                )
            }
            items(storeSignals, key = { it.key }) { signal ->
                val zone = signal.beacon?.zoneId?.let { state.zones[it] }
                BeaconCard(
                    signal = signal,
                    title = zone?.let { "${it.id} · ${it.name}" } ?: "Minor ${signal.minor}",
                    accent = zone?.let { Color(it.color) },
                    onMeasure = { viewModel.measureAtOneMetre(signal) },
                    measuring = state.measurement?.running == true,
                )
            }
            if (otherSignals.isNotEmpty()) {
                item {
                    SectionTitle(
                        "Other iBeacons nearby",
                        subtitle = "Not in the store data. If one of these is yours, its UUID, major or minor is wrong.",
                    )
                }
                items(otherSignals, key = { it.key }) { signal ->
                    val ownUuid = signal.uuid.equals(state.storeUuid, ignoreCase = true)
                    BeaconCard(
                        signal = signal,
                        title = if (ownUuid) "Food Compass UUID, unknown major/minor" else "Unknown iBeacon",
                        accent = null,
                        onMeasure = null,
                        measuring = false,
                        showUuid = true,
                    )
                }
            }
            item { CalibrationTips() }
        }
    }

    state.measurement?.let { m ->
        AlertDialog(
            onDismissRequest = { if (!m.running) viewModel.dismissMeasurement() },
            title = { Text("Measured power · ${m.label}") },
            text = {
                if (m.running) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text("Hold the phone 1 m from the beacon, screen up… ${m.secondsLeft} s")
                    }
                } else if (m.averageRssi != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "${m.averageRssi} dBm",
                            style = MaterialTheme.typography.displaySmall,
                            fontWeight = FontWeight.Bold,
                        )
                        Text("Average of ${m.samples} readings. Enter this value as the iBeacon “Measured power” (RSSI at 1 m) in the NanoBeacon Config Tool.")
                    }
                } else {
                    Text("No readings from this beacon in the last 10 seconds. Check that it is powered and advertising.")
                }
            },
            confirmButton = {
                if (!m.running) TextButton(onClick = viewModel::dismissMeasurement) { Text("Done") }
            },
            dismissButton = {
                if (m.running) TextButton(onClick = viewModel::dismissMeasurement) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun RecorderCard(
    state: BeaconCheckUiState,
    onLabel: (String) -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onMark: () -> Unit,
    onSave: () -> Unit,
    saveResult: String?,
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Accuracy test recording", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                "Static test: type the distance (e.g. “2 m”) and record ~30 s per distance. " +
                    "Walk test: tape a mark on the floor every metre and tap Mark at each one.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = state.recordLabel,
                onValueChange = onLabel,
                label = { Text("Label (distance, phone position…)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (state.recording) {
                    Button(onClick = onMark) { Text("Mark ${state.marks + 1}") }
                    OutlinedButton(onClick = onStop) { Text("Stop") }
                } else {
                    Button(onClick = onStart, enabled = state.availability == ScannerAvailability.READY || state.simulated) {
                        Text(if (state.hasRecording) "New recording" else "Start recording")
                    }
                    OutlinedButton(onClick = onSave, enabled = state.hasRecording) { Text("Save CSV") }
                }
            }
            if (state.recording || state.hasRecording) {
                Text(
                    (if (state.recording) "Recording… " else "Recorded: ") + "${state.recordedReadings} readings · ${state.marks} marks",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            saveResult?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun ScannerBanner(
    availability: ScannerAvailability?,
    simulated: Boolean,
    error: String?,
    onAllow: () -> Unit,
    onRetry: () -> Unit,
    onSimulate: (Boolean) -> Unit,
) {
    val (text, action) = when {
        error != null -> "Scan failed: $error" to ("Retry" to onRetry)
        simulated -> "Showing simulated beacons. These do not test the real hardware." to ("Use Bluetooth" to { onSimulate(false) })
        availability == ScannerAvailability.MISSING_PERMISSION ->
            "Allow nearby devices to scan for beacons." to ("Allow" to onAllow)
        availability == ScannerAvailability.BLUETOOTH_OFF ->
            "Bluetooth is off. Turn it on and tap ↻, or simulate." to ("Simulate" to { onSimulate(true) })
        availability == ScannerAvailability.UNSUPPORTED ->
            "This device has no Bluetooth LE (e.g. the emulator)." to ("Simulate" to { onSimulate(true) })
        else -> "Scanning for all iBeacons nearby…" to ("Simulate" to { onSimulate(true) })
    }
    val warning = error != null || (availability != ScannerAvailability.READY && !simulated)
    Surface(
        color = if (warning) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
        shape = MaterialTheme.shapes.medium,
    ) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!warning && !simulated) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
            }
            Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            action?.let { (label, onClick) -> TextButton(onClick = onClick) { Text(label) } }
        }
    }
}

@Composable
private fun ZoneDecisionCard(estimate: ZoneEstimate?, zoneNames: Map<String, String>) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Zone decision", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (estimate == null) {
                Text("First window in 1 s…", style = MaterialTheme.typography.titleMedium)
                return@Column
            }
            val zone = estimate.zoneId?.let { "${it} · ${zoneNames[it] ?: ""}" } ?: "No zone yet"
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(zone, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                StatusChip(estimate.status)
            }
            val figures = listOfNotNull(
                estimate.strongestRssi?.let { "strongest $it dBm" },
                estimate.marginDb?.let { "lead $it dB" },
            ).joinToString(" · ")
            if (figures.isNotEmpty()) Text(figures, style = MaterialTheme.typography.bodyMedium)
            estimate.reason?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            estimate.between?.let { pair ->
                Text(
                    "Between " + pair.joinToString(" and ") { zoneNames[it] ?: it } + " (e.g. the pickup row between their beacons)",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Text(
                "Confirmed needs ≥ $MIN_RSSI dBm, a $MIN_MARGIN_DB dB lead over the next zone and 2 windows in a row.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun StatusChip(status: PositioningStatus) {
    val (label, container) = when (status) {
        PositioningStatus.CONFIRMED -> "Confirmed" to MaterialTheme.colorScheme.primaryContainer
        PositioningStatus.UNCERTAIN -> "Uncertain" to MaterialTheme.colorScheme.secondaryContainer
        PositioningStatus.NO_SIGNAL -> "No signal" to MaterialTheme.colorScheme.errorContainer
        PositioningStatus.MANUAL -> "Manual" to MaterialTheme.colorScheme.surfaceVariant
        PositioningStatus.UNAVAILABLE -> "Unavailable" to MaterialTheme.colorScheme.errorContainer
    }
    Surface(color = container, shape = RoundedCornerShape(50)) {
        Text(label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
    }
}

@Composable
private fun BeaconCard(
    signal: BeaconSignal,
    title: String,
    accent: Color?,
    onMeasure: (() -> Unit)?,
    measuring: Boolean,
    showUuid: Boolean = false,
) {
    val tooWeak = signal.medianRssi != null && signal.medianRssi < MIN_RSSI
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (accent != null) {
                    Box(Modifier.size(12.dp).clip(CircleShape).background(accent))
                    Spacer(Modifier.width(8.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "major ${signal.major} · minor ${signal.minor}" +
                            (signal.txPower?.let { " · measured power $it dBm" } ?: ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    signal.medianRssi?.let { "$it dBm" } ?: "—",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = if (tooWeak) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                )
            }
            if (showUuid) {
                Text(signal.uuid, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            }
            SignalBar(signal.medianRssi, tooWeak)
            if (signal.heard) {
                Text(
                    "last ${signal.lastRssi} · range ${signal.minRssi}…${signal.maxRssi} dBm · " +
                        String.format(Locale.US, "%.1f ads/s · seen %.1f s ago", signal.perSecond, (signal.lastSeenAgoMillis ?: 0) / 1000f),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (tooWeak) {
                    Text(
                        "Below $MIN_RSSI dBm: the app ignores this beacon here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            } else {
                Text(
                    "Not heard. Check the battery, the UUID / major / minor, or move closer.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (onMeasure != null) {
                OutlinedButton(onClick = onMeasure, enabled = signal.heard && !measuring) { Text("Measure at 1 m") }
            }
        }
    }
}

/** Bar from −100 dBm (empty) to −40 dBm (full), with a tick at the −90 dBm threshold. */
@Composable
private fun SignalBar(rssi: Int?, tooWeak: Boolean) {
    val fraction = rssi?.let { ((it + 100) / 60f).coerceIn(0f, 1f) } ?: 0f
    val threshold = (MIN_RSSI + 100) / 60f
    Box(
        Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Box(
            Modifier.fillMaxWidth(fraction).fillMaxHeight()
                .background(if (tooWeak) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary),
        )
        Box(
            Modifier.fillMaxWidth(threshold).fillMaxHeight(),
            contentAlignment = Alignment.CenterEnd,
        ) { Box(Modifier.width(2.dp).fillMaxHeight().background(MaterialTheme.colorScheme.onSurfaceVariant)) }
    }
}

@Composable
private fun CalibrationTips() {
    Column(Modifier.padding(top = 8.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("How to use", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        listOf(
            "Stand in the middle of each zone: its own beacon should be strongest, with a lead of at least $MIN_MARGIN_DB dB.",
            "Walk across zone borders and check that the zone decision follows within 1–3 seconds.",
            "Repeat with the phone in a hand and in a pocket. RSSI gives zones, not exact positions.",
            "Aim for about 3 ads/s or more per beacon. Fewer means the advertising interval is too long.",
            "Save a recording after each test and keep the CSV files for the realisation report.",
        ).forEach {
            Text("• $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * Zone test (#155 / #191): stand on the tape mark of a zone, tap the zone, stay 15 s.
 * PASS = the app confirmed that zone in ≥ 80 % of the 1 s windows with a median lead ≥ 4 dB.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ZoneTestCard(
    state: BeaconCheckUiState,
    onCondition: (String) -> Unit,
    onStart: (String) -> Unit,
    onCancel: () -> Unit,
    onClear: () -> Unit,
    onSave: () -> Unit,
) {
    val conditions = listOf("clear", "person in between", "behind shelf", "phone in pocket", "walking")
    val zoneIds = state.zones.keys.sorted()
    Card {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Zone test", fontWeight = FontWeight.SemiBold)
            Text(
                "Stand on a zone's tape mark, pick the condition, tap the zone and stay 15 s. " +
                    "PASS: that zone confirmed in ≥ 80 % of the seconds and ≥ 4 dB ahead.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val expected = state.zoneTestExpected
            if (expected != null) {
                Text("Testing ${state.zones[expected]?.name ?: expected} · ${state.zoneTestCondition} – stay still")
                LinearProgressIndicator(progress = { state.zoneTestProgress }, modifier = Modifier.fillMaxWidth())
                OutlinedButton(onClick = onCancel) { Text("Cancel") }
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    conditions.forEach { c ->
                        FilterChip(selected = state.zoneTestCondition == c, onClick = { onCondition(c) }, label = { Text(c) })
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    zoneIds.forEach { id ->
                        Button(
                            onClick = { onStart(id) },
                            enabled = state.availability == ScannerAvailability.READY || state.simulated,
                        ) { Text("I'm in ${state.zones[id]?.name ?: id}") }
                    }
                }
            }
            val results = state.zoneTestResults
            if (results.isNotEmpty()) {
                Text(
                    "${results.count { it.passed }} of ${results.size} passed · overall ${ZoneTester.overallAccuracy(results)} % of seconds correct",
                    fontWeight = FontWeight.SemiBold,
                )
                results.asReversed().forEach { ZoneTestRow(it, state.zones.mapValues { z -> z.value.name }) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onSave) { Text("Save CSV") }
                    TextButton(onClick = onClear) { Text("Clear") }
                }
            }
        }
    }
}

@Composable
private fun ZoneTestRow(r: ZoneTestResult, zoneNames: Map<String, String>) {
    val color = if (r.passed) Color(0xFF1E8E3E) else Color(0xFFD93025)
    val wrong = r.answers.filterKeys { it != r.expectedZone }.entries.sortedByDescending { it.value }
        .joinToString(", ") { (k, v) -> "${zoneNames[k] ?: k} $v s" }
    Row(verticalAlignment = Alignment.Top) {
        Surface(color = color, shape = RoundedCornerShape(6.dp)) {
            Text(
                if (r.passed) "PASS" else "FAIL",
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        Spacer(Modifier.width(8.dp))
        Column {
            Text(
                "#${r.number} ${zoneNames[r.expectedZone] ?: r.expectedZone} · ${r.condition} · ${r.accuracyPercent} %",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                listOfNotNull(
                    r.medianOwnRssi?.let { "$it dBm" },
                    r.medianMarginDb?.let { "lead ${it} dB" },
                    r.firstCorrectAfterMillis?.let { String.format(Locale.US, "found after %.1f s", it / 1000.0) } ?: "never found",
                    wrong.takeIf { it.isNotEmpty() }?.let { "other: $it" },
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
