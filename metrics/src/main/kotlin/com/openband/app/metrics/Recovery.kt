package com.openband.app.metrics

import kotlin.math.ln

data class Night(val hrvMs: Double, val restingHr: Double)

/** Recovery, 1..99, from how last night compares with the person's own recent nights. */
class RecoveryModel(private val c: Calibration = Calibration()) {

    /** [previous] holds earlier nights, newest last. Null until seven are known. */
    fun score(tonight: Night, previous: List<Night>, hoursAsleep: Double): Double? {
        val past = previous.takeLast(BASELINE_NIGHTS)
        if (past.size < MIN_NIGHTS) return null
        val hrv = z(ln(tonight.hrvMs), past.map { ln(it.hrvMs) }, 0.05)
        val rhr = z(tonight.restingHr, past.map { it.restingHr }, 1.0)
        return (c.recoveryIntercept + c.recoveryHrv * hrv + c.recoveryRhr * rhr + c.recoveryPerHourAsleep * hoursAsleep)
            .coerceIn(1.0, 99.0)
    }

    /** The floor keeps a run of near-identical nights from turning a tiny change into a huge one. */
    private fun z(value: Double, past: List<Double>, minSd: Double): Double =
        ((value - past.average()) / maxOf(stdDev(past), minSd)).coerceIn(-3.0, 3.0)

    companion object {
        const val MIN_NIGHTS = 7
        const val BASELINE_NIGHTS = 30
    }
}
