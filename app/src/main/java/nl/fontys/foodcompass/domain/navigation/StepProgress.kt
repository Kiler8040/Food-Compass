package nl.fontys.foodcompass.domain.navigation

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max

/**
 * Real movement along the current leg (pedestrian dead reckoning, pure Kotlin, unit-tested).
 *
 * The beacons alone only tell the zone. Between beacons, the customer's own steps move the dot:
 *  - every detected step moves the dot [stepLength] metres along the route, but only when the
 *    phone points along the route (within 60°); pointing back moves it back, sideways not at all;
 *  - without a compass every step counts as a step forward on the route;
 *  - the dot never leaves the walkways: it can only be on the route line;
 *  - when the customer passes close to a beacon, the dot is put at that beacon ([onFix]), which
 *    removes the drift of the step counting. The distance walked between two such fixes is used
 *    to learn the customer's own step length.
 * Leaving the route is still detected by the zone (the route is then recalculated).
 */
class StepProgress(stepLength: Float = DEFAULT_STEP_METRES) {

    /** Metres per step; learned from the beacon fixes. */
    var stepLength: Float = stepLength
        private set

    private var stepsSinceFix = 0
    private var allForwardSinceFix = true
    private var progressAtFix: Float? = null

    /**
     * One detected step. [heading] is where the phone points on the map (radians, map convention
     * of [RoutePolyline.headingAt]) or null without a compass. Returns the new progress.
     */
    fun onStep(progress: Float, leg: RoutePolyline, heading: Float?): Float {
        if (leg.length <= 0f) return progress
        val factor = if (heading == null) 1f else directionFactor(progress, leg, heading)
        stepsSinceFix++
        if (factor <= 0f) allForwardSinceFix = false
        return (progress + factor * stepLength).coerceIn(0f, leg.length)
    }

    /**
     * The customer was next to a known point ([x], [y]), e.g. a beacon. Returns the new progress,
     * or null when the point is more than [maxOffset] metres away from the leg.
     *
     * The pass is detected a little late (the signal is smoothed): [stepsAfter] steps that moved the
     * dot [advanceAfter] metres were taken after the customer was at the point. They are added on
     * top of the point, so the dot is not pulled back, and they count for the next fix instead.
     * With [learn] the step length is updated from the steps between the previous fix and this one.
     */
    fun onFix(
        leg: RoutePolyline,
        x: Float,
        y: Float,
        maxOffset: Float = MAX_FIX_OFFSET,
        learn: Boolean = true,
        stepsAfter: Int = 0,
        advanceAfter: Float = 0f,
    ): Float? {
        val (along, offset) = leg.project(x, y)
        if (offset > maxOffset) return null
        val after = stepsAfter.coerceIn(0, stepsSinceFix)
        val stepsBefore = stepsSinceFix - after
        val from = progressAtFix
        if (learn && from != null && allForwardSinceFix && stepsBefore >= MIN_STEPS_TO_LEARN) {
            val measured = abs(along - from) / stepsBefore
            if (measured in MIN_STEP_METRES..MAX_STEP_METRES) {
                stepLength = stepLength * (1f - LEARN_RATE) + measured * LEARN_RATE
            }
        }
        if (learn) progressAtFix = along
        stepsSinceFix = after
        allForwardSinceFix = true
        return (along + advanceAfter).coerceIn(0f, leg.length)
    }

    /** A new leg starts where the customer stands: earlier fixes belong to the old leg. */
    fun onNewLeg() {
        progressAtFix = null
        stepsSinceFix = 0
        allForwardSinceFix = true
    }

    /**
     * +1 walking along the route, −1 walking back, 0 sideways. The route direction is taken both
     * here and a little ahead, so a customer who already turns into the next aisle keeps moving.
     */
    private fun directionFactor(progress: Float, leg: RoutePolyline, heading: Float): Float {
        val here = leg.headingAt(progress)
        val ahead = leg.headingAt((progress + LOOK_AHEAD_METRES).coerceAtMost(leg.length))
        val c = max(
            here?.let { cos(RoutePolyline.normalize(heading - it)) } ?: -1f,
            ahead?.let { cos(RoutePolyline.normalize(heading - it)) } ?: -1f,
        )
        return when {
            c >= COS_60 -> 1f
            c <= -COS_60 -> -1f
            else -> 0f
        }
    }

    companion object {
        /** Average adult step while shopping (slower than normal walking). */
        const val DEFAULT_STEP_METRES = 0.65f
        const val MIN_STEP_METRES = 0.35f
        const val MAX_STEP_METRES = 0.95f
        const val MIN_STEPS_TO_LEARN = 3
        const val LEARN_RATE = 0.3f
        /** A beacon further than this from the route is not used to correct the dot. */
        const val MAX_FIX_OFFSET = 1.5f
        const val LOOK_AHEAD_METRES = 0.8f
        private const val COS_60 = 0.5f
    }
}
