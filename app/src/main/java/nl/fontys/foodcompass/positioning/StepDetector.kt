package nl.fontys.foodcompass.positioning

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlin.math.sqrt

/**
 * Step detection from the accelerometer (pure Kotlin, unit-tested).
 * Android's own step sensor needs the "physical activity" permission and on some phones reports
 * steps late, so the steps are detected here from the acceleration instead:
 *  1. the size of the acceleration minus a slowly following baseline (gravity) = the bounce of
 *     the body at every step, smoothed a little;
 *  2. a step is a rise above [highThreshold] after a dip below [lowThreshold], at least
 *     [minStepMillis] after the previous step (no double counting);
 *  3. a single bump (picking up a product, turning the phone) is not walking: the first step is
 *     only counted once a second step follows within [maxStepMillis].
 */
class StepDetectionAlgorithm(
    private val highThreshold: Float = 1.0f,
    private val lowThreshold: Float = -0.5f,
    private val minStepMillis: Long = 300,
    private val maxStepMillis: Long = 2_000,
) {
    private var baseline = Float.NaN
    private var smoothed = 0f
    private var armed = false
    private var lastStepAt = Long.MIN_VALUE / 2
    private var walking = false

    /** One accelerometer sample (m/s², any orientation). Returns how many steps it completes (0–2). */
    fun onSample(timestampMillis: Long, ax: Float, ay: Float, az: Float): Int {
        val magnitude = sqrt(ax * ax + ay * ay + az * az)
        baseline = if (baseline.isNaN()) magnitude else baseline + (magnitude - baseline) * BASELINE_RATE
        smoothed += (magnitude - baseline - smoothed) * SMOOTHING
        if (smoothed < lowThreshold) armed = true
        if (!armed || smoothed < highThreshold) return 0
        val sinceLast = timestampMillis - lastStepAt
        if (sinceLast < minStepMillis) return 0
        armed = false
        lastStepAt = timestampMillis
        return when {
            walking && sinceLast <= maxStepMillis -> 1
            !walking && sinceLast <= maxStepMillis -> { walking = true; 2 } // the held first step + this one
            else -> { walking = false; 0 } // first step after standing still: wait for a second one
        }
    }

    private companion object {
        /** Baseline follows over about 1 s at 50 samples per second. */
        const val BASELINE_RATE = 0.02f
        const val SMOOTHING = 0.35f
    }
}

/** Android wrapper: emits once per detected step while collected. */
class StepDetector(context: Context) {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val sensor: Sensor? = sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    val available: Boolean get() = sensor != null

    fun steps(): Flow<Unit> = callbackFlow {
        val manager = sensors
        val s = sensor
        if (manager == null || s == null) {
            close()
            return@callbackFlow
        }
        val algorithm = StepDetectionAlgorithm()
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val steps = algorithm.onSample(event.timestamp / 1_000_000, event.values[0], event.values[1], event.values[2])
                repeat(steps) { trySend(Unit) }
            }

            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
        }
        manager.registerListener(listener, s, SensorManager.SENSOR_DELAY_GAME)
        awaitClose { manager.unregisterListener(listener) }
    }
}
