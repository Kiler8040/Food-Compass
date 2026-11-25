package nl.fontys.foodcompass.positioning

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2

/** One compass reading: where the phone points, clockwise from magnetic north, in radians. */
data class CompassReading(val azimuth: Float, val reliable: Boolean)

/**
 * Phone heading from the rotation-vector sensor (gyroscope + accelerometer + magnetometer fused
 * by Android, much steadier than the raw magnetometer). Works both with the phone held flat or
 * tilted (the top of the phone points the way) and held upright like a camera (the back points
 * the way), so the 3D view follows the customer however they hold it.
 */
class Compass(context: Context) {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val sensor: Sensor? = sensors?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        ?: sensors?.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)

    val available: Boolean get() = sensor != null

    fun readings(): Flow<CompassReading> = callbackFlow {
        val manager = sensors
        val s = sensor
        if (manager == null || s == null) {
            close()
            return@callbackFlow
        }
        val matrix = FloatArray(9)
        var accuracy = SensorManager.SENSOR_STATUS_ACCURACY_HIGH
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                SensorManager.getRotationMatrixFromVector(matrix, event.values)
                trySend(CompassReading(azimuthOf(matrix), accuracy >= SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM))
            }

            override fun onAccuracyChanged(sensor: Sensor, value: Int) {
                accuracy = value
            }
        }
        manager.registerListener(listener, s, SensorManager.SENSOR_DELAY_GAME)
        awaitClose { manager.unregisterListener(listener) }
    }

    companion object {
        /**
         * Azimuth of the direction the customer looks at. [r] maps phone axes to world axes
         * (x = east, y = north, z = up). Normally that is the top edge of the phone (phone axis y);
         * when the phone is held almost upright that axis points at the ceiling, so the back of
         * the phone (−z, where the camera looks) is used instead.
         */
        fun azimuthOf(r: FloatArray): Float {
            val topUp = r[7] // z (up) component of the phone's top edge
            val (east, north) = if (abs(topUp) < UPRIGHT) r[1] to r[4] else -r[2] to -r[5]
            var a = atan2(east, north)
            if (a < 0) a += (2 * PI).toFloat()
            return a
        }

        /** sin(~55°): above this the phone counts as held upright. */
        private const val UPRIGHT = 0.82f
    }
}

/**
 * Links compass directions to the store map. The map's y axis does not point north, so one
 * calibration per store is needed: the customer points the phone along a known map direction
 * (the blue route line) and the difference is stored on the phone.
 *
 * Map headings use the same convention as the route: atan2(dy, dx) with y towards the front of
 * the store, which turns clockwise on screen – like a compass.
 */
class CompassCalibration(context: Context) {
    private val prefs = context.getSharedPreferences("compass_calibration", Context.MODE_PRIVATE)

    fun offsetFor(storeId: Int): Float? =
        if (prefs.contains(key(storeId))) prefs.getFloat(key(storeId), 0f) else null

    /** The phone points at [azimuth] while the customer faces map direction [mapHeading]. */
    fun calibrate(storeId: Int, azimuth: Float, mapHeading: Float): Float {
        val offset = normalize(mapHeading - azimuth)
        prefs.edit().putFloat(key(storeId), offset).apply()
        return offset
    }

    private fun key(storeId: Int) = "offset_store_$storeId"

    companion object {
        fun mapHeading(azimuth: Float, offset: Float): Float = normalize(azimuth + offset)

        fun normalize(radians: Float): Float {
            var a = radians
            while (a <= -PI) a += (2 * PI).toFloat()
            while (a > PI) a -= (2 * PI).toFloat()
            return a
        }
    }
}
