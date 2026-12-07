package nl.fontys.foodcompass.ui.calibration

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import nl.fontys.foodcompass.AppContainer
import nl.fontys.foodcompass.data.model.Store
import nl.fontys.foodcompass.data.model.Zone
import nl.fontys.foodcompass.data.model.beaconKey
import nl.fontys.foodcompass.positioning.BeaconScanner
import nl.fontys.foodcompass.positioning.BeaconSignal
import nl.fontys.foodcompass.positioning.BeaconSignalTracker
import nl.fontys.foodcompass.positioning.BleBeaconScanner
import nl.fontys.foodcompass.positioning.ScannerAvailability
import nl.fontys.foodcompass.positioning.SimulatedBeaconScanner
import nl.fontys.foodcompass.positioning.ZoneEstimate
import nl.fontys.foodcompass.positioning.ZoneEstimator
import nl.fontys.foodcompass.positioning.RssiRecorder
import nl.fontys.foodcompass.positioning.ZoneProof
import nl.fontys.foodcompass.positioning.ZoneProofResult
import nl.fontys.foodcompass.positioning.ZoneTestResult
import nl.fontys.foodcompass.positioning.ZoneTester

/** 1 m measurement: average RSSI over [MEASURE_MILLIS], to enter as "Measured power" in the Config Tool. */
data class OneMetreMeasurement(
    val key: String,
    val label: String,
    val startedAtMillis: Long,
    val secondsLeft: Int,
    val averageRssi: Int? = null,
    val samples: Int = 0,
) {
    val running: Boolean get() = secondsLeft > 0
}

data class BeaconCheckUiState(
    val storeName: String,
    val storeMajor: Int,
    val storeUuid: String?,
    val zones: Map<String, Zone>,
    val availability: ScannerAvailability? = null,
    val simulated: Boolean = false,
    val scanError: String? = null,
    val signals: List<BeaconSignal> = emptyList(),
    val estimate: ZoneEstimate? = null,
    val measurement: OneMetreMeasurement? = null,
    val recording: Boolean = false,
    val recordedReadings: Int = 0,
    val marks: Int = 0,
    val recordLabel: String = "",
    /** A finished recording is waiting to be saved. */
    val hasRecording: Boolean = false,
    /** Evidence for the decided zone (same as the customer sees in navigation). */
    val proof: ZoneProofResult? = null,
    /** Zone the tester stands in during a running zone test; null = no test running. */
    val zoneTestExpected: String? = null,
    val zoneTestProgress: Float = 0f,
    val zoneTestCondition: String = "clear",
    val zoneTestResults: List<ZoneTestResult> = emptyList(),
)

/**
 * Beacon check (calibration) screen for the team: shows the live RSSI of every store beacon,
 * any other iBeacon nearby (wrong UUID / major / minor), the zone the real [ZoneEstimator]
 * would decide, and a 1 m measurement. Used while placing and configuring the TEL0168 beacons,
 * and for the accuracy tests: it records every reading (plus tape marks) to a CSV file.
 */
class BeaconCheckViewModel(container: AppContainer, private val store: Store) : ViewModel() {
    private val realScanner = BleBeaconScanner(container.appContext, store = store,uuid = null)
    private val simulatedScanner = SimulatedBeaconScanner(store)
    private val tracker = BeaconSignalTracker(store.beacons)
    private val estimator = ZoneEstimator(store.beacons)
    private val recorder = RssiRecorder()
    private val proof = ZoneProof()
    private val tester = ZoneTester()
    private val zoneByKey = store.beacons.associate { it.key to it.zoneId }

    private var scanJob: Job? = null
    private var tickJob: Job? = null

    private val _state = MutableStateFlow(
        BeaconCheckUiState(
            storeName = store.name,
            storeMajor = store.beaconMajor,
            storeUuid = store.beacons.firstOrNull()?.uuid,
            zones = store.zonesById,
        ),
    )
    val state: StateFlow<BeaconCheckUiState> = _state.asStateFlow()

    init { start() }

    /** (Re)start scanning; also called after a permission was granted or Bluetooth was turned on. */
    fun start(simulate: Boolean = _state.value.simulated) {
        stop()
        tracker.clear(); estimator.reset(); proof.reset(); tester.cancel()
        val scanner: BeaconScanner = if (simulate) simulatedScanner else realScanner
        val availability = scanner.availability()
        _state.update {
            it.copy(
                availability = availability, simulated = simulate, scanError = null,
                signals = tracker.snapshot(now()), estimate = null, measurement = null,
                proof = null, zoneTestExpected = null, zoneTestProgress = 0f,
            )
        }
        if (availability != ScannerAvailability.READY) return

        scanJob = viewModelScope.launch {
            scanner.readings()
                .catch { e ->
                    Log.w(TAG, "Scanning stopped", e)
                    _state.update { it.copy(scanError = e.message ?: "Scanning stopped") }
                }
                .collect { reading ->
                    tracker.add(reading)
                    estimator.add(reading)
                    recorder.add(reading, zoneByKey[beaconKey(reading.uuid, reading.major, reading.minor)])
                }
        }
        tickJob = viewModelScope.launch {
            var tick = 0
            while (isActive) {
                delay(TICK_MILLIS)
                tick++
                val now = now()
                val estimate = if (tick % TICKS_PER_WINDOW == 0) estimator.evaluate(now) else null
                val proofResult = estimate?.let(proof::add)
                val finished = estimate?.let { tester.add(it, now) }
                finished?.let {
                    recorder.note(now, "zone test ${it.number} end · ${if (it.passed) "PASS" else "FAIL"} · ${it.accuracyPercent} %")
                }
                _state.update { s ->
                    s.copy(
                        signals = tracker.snapshot(now),
                        estimate = estimate ?: s.estimate,
                        proof = proofResult ?: s.proof,
                        zoneTestExpected = if (tester.running) s.zoneTestExpected else null,
                        zoneTestProgress = tester.progress(now),
                        zoneTestResults = tester.results.toList(),
                        measurement = s.measurement?.let { updateMeasurement(it, now) },
                        recordedReadings = recorder.readings,
                    )
                }
            }
        }
    }

    fun measureAtOneMetre(signal: BeaconSignal) {
        val label = signal.beacon?.zoneId?.let { "Zone $it" } ?: "Minor ${signal.minor}"
        _state.update {
            it.copy(measurement = OneMetreMeasurement(signal.key, label, now(), secondsLeft = (MEASURE_MILLIS / 1000).toInt()))
        }
    }

    fun dismissMeasurement() = _state.update { it.copy(measurement = null) }

    // --- Recording for the accuracy tests ---------------------------------------------------------

    fun setRecordLabel(label: String) {
        recorder.label = label
        _state.update { it.copy(recordLabel = label) }
    }

    fun startRecording() {
        recorder.start(now())
        _state.update { it.copy(recording = true, recordedReadings = 0, marks = 0, hasRecording = false) }
    }

    fun stopRecording() {
        recorder.stop()
        _state.update { it.copy(recording = false, recordedReadings = recorder.readings, hasRecording = !recorder.isEmpty) }
    }

    /** Tapped at every tape mark on the floor during the walk test. */
    fun mark() {
        val n = recorder.mark(now())
        _state.update { it.copy(marks = n) }
    }

    fun csv(): String = recorder.csv()

    // --- Zone test (BLE positioning accuracy) ------------------------------------------------------

    fun setZoneTestCondition(condition: String) = _state.update { it.copy(zoneTestCondition = condition) }

    /** The tester stands on the tape mark of [zoneId]; the next 15 windows are scored. */
    fun startZoneTest(zoneId: String) {
        val now = now()
        val condition = _state.value.zoneTestCondition
        tester.start(zoneId, condition, now)
        // Simulation: put the simulated customer on that zone's beacon.
        if (_state.value.simulated) {
            store.beaconPointFor(zoneId)?.let(store.pointsById::get)?.let { simulatedScanner.position = it.x to it.y }
        }
        recorder.note(now, "zone test ${tester.results.size + 1} start · expected $zoneId · $condition")
        _state.update { it.copy(zoneTestExpected = zoneId, zoneTestProgress = 0f) }
    }

    fun cancelZoneTest() {
        tester.cancel()
        _state.update { it.copy(zoneTestExpected = null, zoneTestProgress = 0f) }
    }

    fun clearZoneTests() {
        tester.clearResults()
        _state.update { it.copy(zoneTestResults = emptyList()) }
    }

    fun zoneTestCsv(): String = ZoneTester.csv(tester.results)

    private fun updateMeasurement(m: OneMetreMeasurement, now: Long): OneMetreMeasurement {
        if (!m.running) return m
        val left = ((m.startedAtMillis + MEASURE_MILLIS - now + 999) / 1000).toInt().coerceAtLeast(0)
        if (left > 0) return m.copy(secondsLeft = left)
        val result = tracker.average(m.key, m.startedAtMillis)
        return m.copy(secondsLeft = 0, averageRssi = result?.first, samples = result?.second ?: 0)
    }

    private fun stop() {
        scanJob?.cancel(); scanJob = null
        tickJob?.cancel(); tickJob = null
    }

    override fun onCleared() = stop()

    private fun now() = System.currentTimeMillis()

    private companion object {
        const val TAG = "BeaconCheck"
        const val TICK_MILLIS = 500L
        /** 2 × 500 ms = the same 1 s window as the navigation screen (PositioningEngine). */
        const val TICKS_PER_WINDOW = 2
        const val MEASURE_MILLIS = 10_000L
    }
}
