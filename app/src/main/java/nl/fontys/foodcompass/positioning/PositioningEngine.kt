package nl.fontys.foodcompass.positioning

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import nl.fontys.foodcompass.data.model.Store

/**
 * Runs the zone determination loop while the navigation screen is open:
 * check Bluetooth/permissions → collect RSSI → evaluate a window every [windowMillis] →
 * publish the zone + status → report it to the backend.
 * Everything runs on the caller's scope (main thread), so the estimator needs no locking.
 */
class PositioningEngine(
    private val store: Store,
    private val realScanner: BeaconScanner,
    private val simulatedScanner: SimulatedBeaconScanner,
    private val reporter: ZoneReporter,
    private val scope: CoroutineScope,
    /** One decision per second; two winning windows in a row confirm a new zone. */
    private val windowMillis: Long = 1_000,
) {
    private val estimator = ZoneEstimator(store.beacons)
    private val _state = MutableStateFlow(ZoneEstimate(PositioningStatus.NO_SIGNAL, zoneId = null))
    val state: StateFlow<ZoneEstimate> = _state.asStateFlow()

    private val zoneProof = ZoneProof()
    private val _proof = MutableStateFlow<ZoneProofResult?>(null)
    /** Why the app thinks the customer is in this zone (signal strength, lead, stability). */
    val proof: StateFlow<ZoneProofResult?> = _proof.asStateFlow()

    private val proximity = BeaconProximity(store.beacons)
    private val _nearBeacon = MutableSharedFlow<BeaconPass>(extraBufferCapacity = 8)
    /** The customer just walked past this beacon (about 1 m), used to correct the step tracking. */
    val nearBeacon: SharedFlow<BeaconPass> = _nearBeacon.asSharedFlow()

    private var scanJob: Job? = null
    private var windowJob: Job? = null
    private var manualZone: String? = null

    var simulate: Boolean = false
        private set

    /** (Re)start scanning. Safe to call repeatedly, e.g. after a permission was granted. */
    fun start(simulate: Boolean = this.simulate) {
        stop()
        if (simulate != this.simulate) zoneProof.reset()
        this.simulate = simulate
        val scanner: BeaconScanner = if (simulate) simulatedScanner else realScanner

        val availability = scanner.availability()
        if (availability != ScannerAvailability.READY) {
            publish(
                ZoneEstimate(
                    status = if (manualZone != null) PositioningStatus.MANUAL else PositioningStatus.UNAVAILABLE,
                    zoneId = manualZone ?: estimator.lastConfirmedZone,
                    timestampMillis = System.currentTimeMillis(),
                    reason = when (availability) {
                        ScannerAvailability.BLUETOOTH_OFF -> "Bluetooth is off"
                        ScannerAvailability.UNSUPPORTED -> "This device has no Bluetooth LE"
                        ScannerAvailability.MISSING_PERMISSION -> "Permission for nearby devices is missing"
                        ScannerAvailability.READY -> null
                    },
                ),
            )
            return
        }

        scanJob = scope.launch {
            scanner.readings()
                .catch { e -> Log.w(TAG, "Scanning stopped", e) }
                .collect { reading ->
                    estimator.add(reading)
                    proximity.add(reading)?.let { _nearBeacon.tryEmit(it) }
                }
        }
        windowJob = scope.launch {
            while (isActive) {
                delay(windowMillis)
                onWindow(estimator.evaluate(System.currentTimeMillis()))
            }
        }
    }

    fun stop() {
        proximity.reset()
        scanJob?.cancel(); scanJob = null
        windowJob?.cancel(); windowJob = null
    }

    /** Customer tapped a zone on the map (status Manual). */
    fun pickZoneManually(zoneId: String) {
        manualZone = zoneId
        estimator.overrideZone(zoneId)
        publish(ZoneEstimate(PositioningStatus.MANUAL, zoneId, timestampMillis = System.currentTimeMillis()))
    }

    /** Move the simulated customer (only used when [simulate] is on). */
    fun setSimulatedPosition(x: Float, y: Float) {
        simulatedScanner.position = x to y
    }

    private fun onWindow(estimate: ZoneEstimate) {
        // A manual pick stays until automatic detection confirms a zone again.
        val result = if (manualZone != null && estimate.status != PositioningStatus.CONFIRMED) {
            estimate.copy(status = PositioningStatus.MANUAL, zoneId = manualZone)
        } else {
            if (estimate.status == PositioningStatus.CONFIRMED) manualZone = null
            estimate
        }
        publish(result)
    }

    private fun publish(estimate: ZoneEstimate) {
        _state.value = estimate
        _proof.value = zoneProof.add(estimate)
        scope.launch {
            runCatching { reporter.report(store.id, estimate) }
                .onFailure { Log.w(TAG, "Zone report failed", it) }
        }
    }

    private companion object {
        const val TAG = "PositioningEngine"
    }
}

/** Sends "zone + time + status" to the navigation backend (BLE design, system architecture). */
fun interface ZoneReporter {
    suspend fun report(storeId: Int, estimate: ZoneEstimate)
}

/**
 * Development reporter: logs the message in the same JSON shape that Node-RED / the backend
 * will receive, e.g. {"storeId":1,"zoneId":"Z3","status":"CONFIRMED","timestamp":1731230000000}.
 *
 * TODO(network & cloud + cyber security): replace with an HTTPS reporter (authenticated, TLS,
 *  no personal data – only store, zone, status and time).
 */
class LogZoneReporter : ZoneReporter {
    override suspend fun report(storeId: Int, estimate: ZoneEstimate) {
        Log.d(
            "ZoneReporter",
            """{"storeId":$storeId,"zoneId":${estimate.zoneId?.let { "\"$it\"" }},""" +
                """"status":"${estimate.status}","timestamp":${estimate.timestampMillis}}""",
        )
    }
}
