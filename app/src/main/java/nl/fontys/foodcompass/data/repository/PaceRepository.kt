package nl.fontys.foodcompass.data.repository

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import nl.fontys.foodcompass.domain.navigation.PaceLearner
import nl.fontys.foodcompass.domain.navigation.ShoppingPace

/** The customer's learned shopping pace, kept on the phone only (like the shopping list). */
class PaceRepository(context: Context) {
    private val prefs = context.getSharedPreferences("shopping_pace", Context.MODE_PRIVATE)
    private var learner = read()
    private val _pace = MutableStateFlow(learner.pace())
    val pace: StateFlow<ShoppingPace> = _pace.asStateFlow()

    /** One completed stop: walked [metres] from the previous stop, handled [products] there in [seconds]. */
    @Synchronized
    fun record(metres: Float, products: Int, seconds: Float) {
        val updated = learner.record(metres, products, seconds)
        if (updated === learner) return
        learner = updated
        _pace.value = updated.pace()
        prefs.edit()
            .putString(KEY, listOf(updated.sumDD, updated.sumDN, updated.sumNN, updated.sumDT, updated.sumNT).joinToString(","))
            .putInt(KEY_SAMPLES, updated.samples)
            .apply()
    }

    private fun read(): PaceLearner {
        val values = prefs.getString(KEY, null)?.split(",")?.mapNotNull { it.toDoubleOrNull() }
        if (values == null || values.size != 5) return PaceLearner()
        return PaceLearner(values[0], values[1], values[2], values[3], values[4], prefs.getInt(KEY_SAMPLES, 0))
    }

    private companion object {
        const val KEY = "sums"
        const val KEY_SAMPLES = "samples"
    }
}
