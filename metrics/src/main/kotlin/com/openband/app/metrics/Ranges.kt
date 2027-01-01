package com.openband.app.metrics

import com.openband.app.model.DailyMetrics
import com.openband.app.model.HealthValue
import com.openband.app.model.UsualRange
import kotlin.math.exp
import kotlin.math.ln

/** Two standard deviations either side of the person's own recent nights, so about one night in twenty falls outside. */
internal object Ranges {
    private const val SPREAD = 2.0

    fun of(history: List<DailyMetrics>): Map<HealthValue, UsualRange> {
        val days = history.sortedBy { it.date }
        return buildMap {
            put(HealthValue.RESTING_HR, range(days.mapNotNull { it.restingHr }, 1.0))
            // HRV varies in proportion to itself, so its range is worked out on a log scale.
            put(HealthValue.HRV, range(days.mapNotNull { it.hrvMs }.filter { it > 0 }.map(::ln), 0.05).let {
                it.copy(low = it.low?.let(::exp), high = it.high?.let(::exp))
            })
            // Absent until it was ever measured: for some people the beats never show it.
            val breaths = days.mapNotNull { it.breathsPerMin }
            if (breaths.isNotEmpty()) put(HealthValue.BREATHING, range(breaths, 0.3))
        }
    }

    private fun range(values: List<Double>, minSd: Double): UsualRange {
        val recent = values.takeLast(RecoveryModel.BASELINE_NIGHTS)
        val need = RecoveryModel.MIN_NIGHTS
        if (recent.size < need) return UsualRange(null, null, recent.size, need)
        val mean = recent.average()
        val reach = SPREAD * maxOf(stdDev(recent), minSd)
        return UsualRange(mean - reach, mean + reach, recent.size, need)
    }
}
