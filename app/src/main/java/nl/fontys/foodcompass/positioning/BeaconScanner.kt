package nl.fontys.foodcompass.positioning

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flow
import nl.fontys.foodcompass.data.model.Store
import java.util.Random
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.roundToInt

enum class ScannerAvailability { READY, BLUETOOTH_OFF, UNSUPPORTED, MISSING_PERMISSION }

/** Source of beacon readings: real BLE radio or a simulation for the emulator / classroom. */
interface BeaconScanner {
    fun availability(): ScannerAvailability
    fun readings(): Flow<BeaconReading>
}

/**
 * Scans for the Food Compass iBeacons (DFRobot TEL0168) with Android's BLE scanner.
 * The scan runs continuously while the navigation screen is open: Android blocks apps that
 * start a scan more than 5 times in 30 seconds, so we never restart it per window.
 */
class BleBeaconScanner(
    private val context: Context,
    private val store: Store,
    /** Only process beacons registered for this store. */
    private val uuid: String? = store.beacons.firstOrNull()?.uuid,
) : BeaconScanner {

    private val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter

    override fun availability(): ScannerAvailability = when {
        adapter == null || !context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE) ->
            ScannerAvailability.UNSUPPORTED
        !hasPermissions(context) -> ScannerAvailability.MISSING_PERMISSION
        adapter?.isEnabled != true -> ScannerAvailability.BLUETOOTH_OFF
        else -> ScannerAvailability.READY
    }

    @SuppressLint("MissingPermission") // checked in availability() before readings() is collected
    override fun readings(): Flow<BeaconReading> = callbackFlow {
        val scanner = adapter?.bluetoothLeScanner
        if (scanner == null) {
            close(IllegalStateException("Bluetooth LE scanner not available"))
            return@callbackFlow
        }
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val data = result.scanRecord?.getManufacturerSpecificData(IBeaconParser.APPLE_COMPANY_ID)
                val beacon = IBeaconParser.parse(data) ?: return
                // Check whether this beacon belongs to the selected store
                val isRegistered = store.beacons.any {
                    it.uuid.equals(beacon.uuid, ignoreCase = true) &&
                            it.major == beacon.major &&
                            it.minor == beacon.minor
                }
                // Ignore beacons that are not registered
                if (!isRegistered) return
                trySend(
                    BeaconReading(beacon.uuid, beacon.major, beacon.minor, result.rssi, System.currentTimeMillis(), beacon.txPower),
                )
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) = results.forEach { onScanResult(0, it) }

            override fun onScanFailed(errorCode: Int) {
                Log.w(TAG, "BLE scan failed: $errorCode")
                close(IllegalStateException("BLE scan failed ($errorCode)"))
            }
        }
        val (data, mask) = if (uuid != null) IBeaconParser.filterData(uuid) else IBeaconParser.anyIBeaconFilterData()
        val filter = ScanFilter.Builder()
            .setManufacturerData(IBeaconParser.APPLE_COMPANY_ID, data, mask)
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        scanner.startScan(listOf(filter), settings, callback)
        awaitClose { runCatching { scanner.stopScan(callback) } }
    }

    companion object {
        private const val TAG = "BleBeaconScanner"

        /** Runtime permissions needed to receive iBeacon advertisements on this Android version. */
        fun requiredPermissions(): Array<String> =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.ACCESS_FINE_LOCATION)
            } else {
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
            }

        fun hasPermissions(context: Context): Boolean = requiredPermissions().all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }
    }
}

/**
 * Simulated beacons for development and demos without hardware (the advice notes that this
 * supports development but does NOT validate real BLE performance).
 * RSSI follows the log-distance path-loss model with random noise, so the real
 * [ZoneEstimator] logic (median, margin, hysteresis) is exercised.
 */
class SimulatedBeaconScanner(private val store: Store, seed: Long = 42L) : BeaconScanner {

    @Volatile
    var position: Pair<Float, Float> = store.pointsById[store.entrancePointId]?.let { it.x to it.y } ?: (0f to 0f)

    private val random = Random(seed)

    override fun availability() = ScannerAvailability.READY

    override fun readings(): Flow<BeaconReading> = flow {
        while (true) {
            val (x, y) = position
            for (beacon in store.beacons) {
                val point = store.pointsById[beacon.pointId] ?: continue
                val distance = max(0.5f, hypot(point.x - x, point.y - y))
                val rssi = TX_POWER_AT_1M - 10 * PATH_LOSS_EXPONENT * log10(distance) + random.nextGaussian() * NOISE_DB
                emit(BeaconReading(beacon.uuid, beacon.major, beacon.minor, rssi.roundToInt(), System.currentTimeMillis()))
            }
            delay(400)
        }
    }

    private companion object {
        const val TX_POWER_AT_1M = -59.0
        const val PATH_LOSS_EXPONENT = 3.0
        const val NOISE_DB = 2.5
    }
}
