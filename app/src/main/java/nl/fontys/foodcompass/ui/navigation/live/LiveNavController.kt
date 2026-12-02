package nl.fontys.foodcompass.ui.navigation.live

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import nl.fontys.foodcompass.domain.navigation.RoutePolyline
import nl.fontys.foodcompass.domain.navigation.StepProgress
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin

enum class ViewMode(val label: String) {
    /** Tilted camera behind the customer, heading-up (car navigation style). */
    FOLLOW("3D"),
    /** Eye-level, first-person view along the walking direction. */
    POV("POV"),
    /** Aerial view of the whole store with the full route. */
    OVERVIEW("Map");

    fun next(): ViewMode = entries[(ordinal + 1) % entries.size]
}

/**
 * State of the live navigation camera: where the customer is along the current leg, the
 * smoothed position/heading, view mode, free-look offsets from gestures and the route preview.
 * All fields are Compose state so the Canvas redraws every frame without recomposing the UI.
 *
 * The dot follows the customer's real movement (steps, beacon passes, zone changes). "Preview"
 * flies the dot along the route to the next stop and then back to where the customer really is;
 * the real movement keeps being tracked meanwhile.
 */
class LiveNavController(private val scene: StoreScene) {
    var mode by mutableStateOf(ViewMode.FOLLOW)
        private set
    /** Where the dot is drawn along the leg: the customer's own position, or the preview. */
    var progress by mutableFloatStateOf(0f)
        private set
    /** Where the customer really is along the leg (steps, beacons), also during a preview. */
    var customerProgress by mutableFloatStateOf(0f)
        private set
    /** The route preview is running: the dot shows the way ahead, not the customer. */
    var previewing by mutableStateOf(false)
        private set
    var seconds by mutableFloatStateOf(0f)
        private set
    var userX by mutableFloatStateOf(0f)
        private set
    var userY by mutableFloatStateOf(0f)
        private set
    var heading by mutableFloatStateOf((-PI / 2).toFloat())
        private set
    var pose by mutableStateOf<CameraPose?>(null)
        private set
    var leg by mutableStateOf<RoutePolyline?>(null)
        private set
    /** Direction of the route just ahead of the customer (map radians). */
    var routeHeading by mutableFloatStateOf((-PI / 2).toFloat())
        private set
    /**
     * Where the phone points on the map (radians, from the calibrated compass), or null when the
     * compass is off. While set, the 3D view and the arrow follow the phone instead of the route.
     */
    var compassHeading by mutableStateOf<Float?>(null)

    /** Steps counted by the phone in this navigation (real movement, not the preview). */
    var steps by mutableIntStateOf(0)
        private set
    /** [seconds] at the last step or beacon pass; the dot counts as "live" for a while after it. */
    var lastMovementAt by mutableFloatStateOf(-100f)
        private set
    /** Beacon passes that corrected the dot. */
    var beaconFixes by mutableIntStateOf(0)
        private set
    private val stepProgress = StepProgress()
    /** Recent steps on this leg: (wall-clock time, metres the dot moved), to place late beacon passes. */
    private val recentSteps = ArrayDeque<Pair<Long, Float>>()

    /** The dot was moved by real steps or a beacon pass recently. */
    val tracking: Boolean get() = seconds - lastMovementAt < TRACKING_SECONDS

    /** How far the customer must turn to face the route: negative = left, positive = right. */
    val turnToRoute: Float? get() = compassHeading?.let { angleDelta(heading, routeHeading) }

    private var yawOffset by mutableFloatStateOf(0f)
    private var pitchOffset by mutableFloatStateOf(0f)
    private var zoom by mutableFloatStateOf(1f)
    private var recentering = false
    private var previewHold = 0f
    private var legKey: String? = null
    private var blendFrom: CameraPose? = null
    private var blendT = 0f

    val freeLook: Boolean get() = abs(yawOffset) > 0.03f || abs(pitchOffset) > 0.03f || abs(zoom - 1f) > 0.03f

    val arrived: Boolean get() = leg?.let { customerProgress >= it.length - ARRIVE_METRES } ?: false

    /** Moves the customer's own position; the drawn dot follows unless a preview is running. */
    private fun setCustomer(value: Float) {
        customerProgress = value
        if (!previewing) progress = value
    }

    /** New leg from the planner (after Picked/Skip or a beacon update). The customer is at its start. */
    fun setLeg(key: String, polyline: RoutePolyline) {
        if (key == legKey) return
        val first = legKey == null
        legKey = key
        leg = polyline
        progress = 0f
        customerProgress = 0f
        previewing = false
        stepProgress.onNewLeg()
        recentSteps.clear()
        val (x, y) = polyline.pointAt(0f)
        if (first) {
            userX = x
            userY = y
            polyline.headingAt(0f)?.let { heading = it; routeHeading = it }
        }
    }

    fun clearLeg() {
        leg = null
        legKey = null
    }

    /** Starts the route preview (from where the customer is to the next stop), or stops it. */
    fun togglePreview() {
        if (previewing) {
            endPreview()
            return
        }
        val current = leg ?: return
        if (customerProgress >= current.length - ARRIVE_METRES) return
        progress = customerProgress
        previewHold = 0f
        previewing = true
    }

    private fun endPreview() {
        previewing = false
        progress = customerProgress // the dot glides back to the customer
    }

    /**
     * The phone detected a real step: the dot moves along the leg (forward, back or not at all,
     * depending on where the phone points). Also counted during a preview.
     */
    fun onStep(nowMillis: Long = System.currentTimeMillis()) {
        val current = leg ?: return
        val before = customerProgress
        setCustomer(stepProgress.onStep(customerProgress, current, compassHeading))
        recentSteps.addLast(nowMillis to (customerProgress - before))
        while (recentSteps.size > 1 && nowMillis - recentSteps.first().first > STEP_HISTORY_MILLIS) recentSteps.removeFirst()
        steps++
        lastMovementAt = seconds
    }

    /**
     * The customer walked right past a beacon at ([x], [y]) at [atMillis]: put the dot there
     * (removes drift), plus the steps taken since that moment – the pass is detected a little late.
     */
    fun onBeaconPass(x: Float, y: Float, atMillis: Long = System.currentTimeMillis()) {
        val current = leg ?: return
        val later = recentSteps.filter { it.first > atMillis }
        setCustomer(stepProgress.onFix(
            current, x, y,
            stepsAfter = later.size,
            advanceAfter = later.sumOf { it.second.toDouble() }.toFloat(),
        ) ?: return)
        beaconFixes++
        lastMovementAt = seconds
    }

    /**
     * The beacons place the customer in an area ([inArea], e.g. "fits zone B2" or "between B1 and
     * B2") while the dot is outside it: move the dot to the nearest spot of this leg inside the
     * area – its near edge, not the beacon itself, because the zone is confirmed a little late and
     * the customer is usually just across the border. Coarser than a beacon pass, so it is not used
     * to learn the step length. Returns true when the dot moved.
     */
    fun onAreaConfirmed(inArea: (x: Float, y: Float) -> Boolean): Boolean {
        val current = leg ?: return false
        val (x, y) = current.pointAt(customerProgress)
        if (inArea(x, y)) return false
        var best: Float? = null
        var d = 0f
        while (true) {
            val (px, py) = current.pointAt(d)
            if (inArea(px, py) && (best == null || abs(d - customerProgress) < abs(best - customerProgress))) best = d
            if (d >= current.length) break
            d = (d + AREA_SAMPLE_METRES).coerceAtMost(current.length)
        }
        val target = best ?: return false
        setCustomer(target)
        stepProgress.onNewLeg() // the step count since the last beacon pass no longer matches
        recentSteps.clear()
        lastMovementAt = seconds
        return true
    }

    fun changeMode(to: ViewMode = mode.next()) {
        if (to == mode) return
        blendFrom = pose
        blendT = 0f
        mode = to
        yawOffset = 0f
        pitchOffset = 0f
        zoom = 1f
    }

    fun recenter() {
        recentering = true
    }

    /** Drag = look around / orbit, pinch = zoom, two-finger twist = rotate. */
    fun onGesture(panX: Float, panY: Float, zoomChange: Float, rotationDegrees: Float, width: Float) {
        recentering = false
        val k = 2.6f / width.coerceAtLeast(1f)
        yawOffset -= panX * k + Math.toRadians(rotationDegrees.toDouble()).toFloat()
        pitchOffset = (pitchOffset - panY * k * 0.7f).coerceIn(-0.9f, 0.9f)
        if (zoomChange > 0f && mode != ViewMode.POV) zoom = (zoom / zoomChange).coerceIn(0.35f, 2.6f)
    }

    fun zoomIn() {
        recentering = false
        if (mode != ViewMode.POV) zoom = (zoom * 0.7f).coerceAtLeast(0.35f)
    }

    /** One animation frame. */
    fun step(dt: Float) {
        seconds += dt
        val current = leg
        if (current != null) {
            if (previewing) {
                if (progress < current.length - 0.01f) {
                    progress = (progress + dt * PREVIEW_SPEED).coerceAtMost(current.length)
                } else {
                    previewHold += dt // stay at the stop for a moment, then back to the customer
                    if (previewHold >= PREVIEW_HOLD_SECONDS) endPreview()
                }
            }
            val (tx, ty) = current.pointAt(progress)
            val follow = 1f - exp(-dt * 8f)
            userX += (tx - userX) * follow
            userY += (ty - userY) * follow
            val look = current.headingAt((progress + 0.45f).coerceAtMost(current.length))
            if (look != null) routeHeading = look
        }
        // Heading-up: follow the phone when the compass is on, otherwise the route direction.
        val compass = compassHeading
        if (compass != null) heading += angleDelta(heading, compass) * (1f - exp(-dt * 7f))
        else if (current != null) heading += angleDelta(heading, routeHeading) * (1f - exp(-dt * 4.5f))
        if (recentering) {
            val decay = exp(-dt * 6f)
            yawOffset *= decay
            pitchOffset *= decay
            zoom = 1f + (zoom - 1f) * decay
            if (!freeLook) {
                yawOffset = 0f; pitchOffset = 0f; zoom = 1f; recentering = false
            }
        }
        val target = targetPose()
        val from = blendFrom
        pose = if (from != null) {
            blendT = (blendT + dt / BLEND_SECONDS).coerceAtMost(1f)
            if (blendT >= 1f) blendFrom = null
            val t = blendT
            from.lerp(target, t * t * (3f - 2f * t))
        } else target
    }

    private fun targetPose(): CameraPose = when (mode) {
        ViewMode.FOLLOW -> {
            val yaw = heading + yawOffset
            val pitch = (0.68f + pitchOffset).coerceIn(0.22f, 1.5f)
            val dist = 4.6f * zoom
            val tx = userX + cos(yaw) * 1.2f
            val ty = userY + sin(yaw) * 1.2f
            CameraPose(
                x = tx - dist * cos(pitch) * cos(yaw),
                y = ty - dist * cos(pitch) * sin(yaw),
                z = dist * sin(pitch),
                yaw = yaw, pitch = pitch, fovDegrees = 58f,
            )
        }
        ViewMode.POV -> {
            val yaw = heading + yawOffset
            CameraPose(
                x = userX - cos(yaw) * 0.45f,
                y = userY - sin(yaw) * 0.45f,
                z = StoreScene.EYE_HEIGHT,
                yaw = yaw,
                pitch = (0.36f + pitchOffset).coerceIn(-0.4f, 1.3f),
                fovDegrees = 66f,
            )
        }
        ViewMode.OVERVIEW -> {
            val yaw = (-PI / 2).toFloat() + yawOffset
            val pitch = (1.02f + pitchOffset).coerceIn(0.45f, 1.56f)
            val dist = max(scene.width, scene.depth) * 1.3f * zoom
            val tx = scene.width / 2f
            val ty = scene.depth / 2f + 0.6f
            CameraPose(
                x = tx - dist * cos(pitch) * cos(yaw),
                y = ty - dist * cos(pitch) * sin(yaw),
                z = dist * sin(pitch),
                yaw = yaw, pitch = pitch, fovDegrees = 50f,
            )
        }
    }

    companion object {
        /** Route preview speed in m/s. */
        const val PREVIEW_SPEED = 1.8f
        const val PREVIEW_HOLD_SECONDS = 1.2f
        const val ARRIVE_METRES = 0.35f
        const val BLEND_SECONDS = 0.9f
        const val TRACKING_SECONDS = 4f
        /** Spacing of the leg samples when looking for the nearest spot inside a zone. */
        const val AREA_SAMPLE_METRES = 0.2f
        const val STEP_HISTORY_MILLIS = 10_000L
    }
}
