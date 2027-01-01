package com.openband.app.ui

import com.openband.app.model.DailyMetrics
import com.openband.app.model.HealthValue
import com.openband.app.model.UsualRange
import kotlin.math.abs

internal val HealthValue.label: String
    get() = when (this) {
        HealthValue.RESTING_HR -> "Resting heart rate"
        HealthValue.HRV -> "Heart rate variability"
        HealthValue.BREATHING -> "Breathing rate"
    }

/** Where there is little room. */
internal val HealthValue.shortUnit: String get() = if (this == HealthValue.BREATHING) "a minute" else unit

internal val HealthValue.unit: String
    get() = when (this) {
        HealthValue.RESTING_HR -> "bpm"
        HealthValue.HRV -> "ms"
        HealthValue.BREATHING -> "breaths a minute"
    }

/**
 * Every value keeps its place, also before it was ever measured.
 *
 * @param ranges from the nights before, which last night is compared with
 * @param counted with last night, so that progress is what the person would count
 */
internal fun vitalReadings(day: DailyMetrics?, ranges: Map<HealthValue, UsualRange>, counted: Map<HealthValue, UsualRange> = ranges): List<VitalReading> =
    listOf(HealthValue.RESTING_HR to day?.restingHr, HealthValue.HRV to day?.hrvMs, HealthValue.BREATHING to day?.breathsPerMin).map { (vital, value) ->
        val r = ranges[vital]
        val low = r?.low
        val high = r?.high
        VitalReading(vital, value, if (low != null && high != null) low..high else null, counted[vital]?.nights ?: 0, counted[vital]?.nightsNeeded ?: RECOVERY_NIGHTS)
    }

/**
 * Counts only the direction that strain on the body moves a value, so a very good night raises no question.
 * One value off its range happens by chance now and then. Two together are worth asking about.
 */
internal fun looksUnusual(readings: List<VitalReading>): Boolean =
    readings.count { it.side == if (it.vital == HealthValue.HRV) -1 else 1 } >= 2

/** One night's value next to what is usual for this person. */
internal data class VitalReading(
    val vital: HealthValue,
    val value: Double?,
    /** null until there are enough nights. */
    val usual: ClosedFloatingPointRange<Double>?,
    val nights: Int,
    val nightsNeeded: Int,
) {
    /** Compared as shown, so "57" is never called above a range that ends at 57. */
    val side: Int?
        get() {
            val v = value ?: return null
            val range = usual ?: return null
            return when {
                shown(v) < shown(range.start) -> -1
                shown(v) > shown(range.endInclusive) -> 1
                else -> 0
            }
        }

    /** Breathing moves by less than one breath, so it keeps a decimal. */
    fun shown(v: Double): Double = if (vital == HealthValue.BREATHING) Math.round(v * 10) / 10.0 else Math.round(v).toDouble()

    fun show(v: Double): String = if (vital == HealthValue.BREATHING) decimal(v) else whole(v)
}

internal fun vitalNote(r: VitalReading, hasNight: Boolean): String {
    val value = r.value
    val usual = r.usual
    if (value == null) {
        return when {
            !hasNight -> "Not measured, because no night was recorded."
            r.vital == HealthValue.RESTING_HR -> "Not measured. Too little of the night was recorded."
            else -> "Not measured. This needs the exact time between beats, and too little of it arrived."
        }
    }
    if (usual == null && r.nights >= r.nightsNeeded) return "Your usual range is ready from tomorrow."
    if (usual == null) return "Not enough nights yet to know what is usual for you. ${r.nights} of ${r.nightsNeeded} so far."
    val range = "${r.show(usual.start)} to ${r.show(usual.endInclusive)}"
    val edge = if (r.side == 1) usual.endInclusive else usual.start
    val off = r.show(abs(r.shown(value) - r.shown(edge)))
    return when (r.side) {
        1 -> "$off above your usual range of $range."
        -1 -> "$off below your usual range of $range."
        else -> "In your usual range of $range."
    }
}

internal fun healthHeadline(readings: List<VitalReading>): String {
    val compared = readings.filter { it.side != null }
    val outside = compared.filter { it.side != 0 }
    return when {
        readings.all { it.value == null } -> "Nothing was measured last night."
        compared.isEmpty() -> "Still learning what is usual for you."
        outside.size == 1 -> outside.single().let { "${it.vital.label} is ${if (it.side == 1) "higher" else "lower"} than usual." }
        outside.isNotEmpty() -> "${outside.size} of ${compared.size} are outside your usual range."
        compared.size == readings.size -> "Everything is in your usual range."
        else -> "What could be compared is in your usual range."
    }
}
