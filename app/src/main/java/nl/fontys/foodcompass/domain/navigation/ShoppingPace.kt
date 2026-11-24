package nl.fontys.foodcompass.domain.navigation

import nl.fontys.foodcompass.data.model.ShoppingItem
import kotlin.math.abs

/**
 * How fast this customer shops: seconds per walked metre and seconds per product picked.
 * Starts from typical values and is learned from the customer's own completed stops.
 */
data class ShoppingPace(
    val secondsPerMetre: Float = DEFAULT_SECONDS_PER_METRE,
    val secondsPerProduct: Float = DEFAULT_SECONDS_PER_PRODUCT,
    /** Number of measured stops behind these values (0 = defaults). */
    val samples: Int = 0,
) {
    val walkingSpeed: Float get() = 1f / secondsPerMetre

    companion object {
        /** 0.9 m/s: average walking speed with a trolley. */
        const val DEFAULT_SECONDS_PER_METRE = 1f / 0.9f
        const val DEFAULT_SECONDS_PER_PRODUCT = 20f
    }
}

/**
 * Learns [ShoppingPace] from measured legs (walk from one shelf to the next + picking there),
 * modelled as `seconds = secondsPerMetre × metres + secondsPerProduct × products`.
 *
 * It is a small ridge regression: the default pace acts as a prior worth [PRIOR_LEGS] typical
 * legs, and older legs fade out ([FORGET]) so the estimate follows the current shopper.
 * Implausible measurements (app in background, faster than 3 m/s, over 10 minutes) are ignored.
 */
data class PaceLearner(
    val sumDD: Double = 0.0,
    val sumDN: Double = 0.0,
    val sumNN: Double = 0.0,
    val sumDT: Double = 0.0,
    val sumNT: Double = 0.0,
    val samples: Int = 0,
) {
    fun record(metres: Float, products: Int, seconds: Float): PaceLearner {
        if (!accepts(metres, products, seconds)) return this
        val d = metres.toDouble()
        val n = products.toDouble()
        val t = seconds.toDouble()
        return PaceLearner(
            sumDD = sumDD * FORGET + d * d,
            sumDN = sumDN * FORGET + d * n,
            sumNN = sumNN * FORGET + n * n,
            sumDT = sumDT * FORGET + d * t,
            sumNT = sumNT * FORGET + n * t,
            samples = samples + 1,
        )
    }

    fun pace(): ShoppingPace {
        if (samples == 0) return ShoppingPace()
        val a0 = ShoppingPace.DEFAULT_SECONDS_PER_METRE.toDouble()
        val p0 = ShoppingPace.DEFAULT_SECONDS_PER_PRODUCT.toDouble()
        // Prior: PRIOR_LEGS legs of TYPICAL_METRES metres and one product each.
        val lambdaA = PRIOR_LEGS * TYPICAL_METRES * TYPICAL_METRES
        val lambdaP = PRIOR_LEGS * 1.0
        val m11 = sumDD + lambdaA
        val m12 = sumDN
        val m22 = sumNN + lambdaP
        val r1 = sumDT + lambdaA * a0
        val r2 = sumNT + lambdaP * p0
        val det = m11 * m22 - m12 * m12
        if (abs(det) < 1e-9) return ShoppingPace(samples = samples)
        val a = ((r1 * m22 - m12 * r2) / det).coerceIn(MIN_SECONDS_PER_METRE, MAX_SECONDS_PER_METRE)
        val p = ((m11 * r2 - m12 * r1) / det).coerceIn(MIN_SECONDS_PER_PRODUCT, MAX_SECONDS_PER_PRODUCT)
        return ShoppingPace(a.toFloat(), p.toFloat(), samples)
    }

    companion object {
        const val PRIOR_LEGS = 2.0
        const val TYPICAL_METRES = 6.0
        const val FORGET = 0.85
        const val MIN_SECONDS_PER_METRE = 0.5  // 2 m/s
        const val MAX_SECONDS_PER_METRE = 3.0  // 0.33 m/s
        const val MIN_SECONDS_PER_PRODUCT = 3.0
        const val MAX_SECONDS_PER_PRODUCT = 120.0

        fun accepts(metres: Float, products: Int, seconds: Float): Boolean =
            products >= 1 && metres >= 0f && seconds in 2f..600f && seconds >= metres / 3f
    }
}

/**
 * Time to collect the remaining products and reach the checkout: walking + picking.
 * Waiting at the checkout is not included, because the app cannot know the queue.
 */
object ShoppingTimeEstimator {
    const val SECONDS_PER_EXTRA_UNIT = 4f

    fun estimateSeconds(distanceMetres: Float, items: List<ShoppingItem>, pace: ShoppingPace = ShoppingPace()): Int {
        val walking = distanceMetres * pace.secondsPerMetre
        val picking = items.sumOf { (pace.secondsPerProduct + (it.quantity - 1).coerceAtLeast(0) * SECONDS_PER_EXTRA_UNIT).toDouble() }
        return (walking + picking).toInt()
    }
}
