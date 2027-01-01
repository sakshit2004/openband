package com.openband.app.model

import java.time.LocalTime

/*
 * Our own indexes. They compare the person with their own usual days and aren't fitted to or tested against any
 * reference, so the screens should say that they are estimates.
 */

/** A strain to aim for today, 0..21. Taken from the person's own last days and this morning's recovery. */
data class StrainTarget(val low: Double, val high: Double)

/** Says nothing about injury. */
data class TrainingLoad(
    /** The last 7 days compared with the last 28: 0.2 is 20% more than usual. null until [daysNeeded] are measured. */
    val change: Double?,
    /** Hours until the strain of the last days has faded to what an ordinary day leaves behind. 0 when it has. */
    val recoveryHours: Double?,
    /** Of the 28 days before this one. */
    val daysMeasured: Int,
    val daysNeeded: Int,
)

/** Energy left at one step of the day. Its use is the shape of the day, not the number. */
data class EnergyPoint(
    val startMs: Long,
    val endMs: Long,
    /** 0..100. null when it wasn't measured, or too much before it was missed. */
    val level: Double?,
) {
    init { requireRange(startMs, endMs) }
}

data class UsualNight(val asleep: LocalTime, val wake: LocalTime, val nights: Int)

data class SleepRhythm(
    /** Nights that end on Monday to Friday. null with too few of them. */
    val weekdays: UsualNight?,
    /** Nights that end on Saturday or Sunday. null with too few of them. */
    val weekend: UsualNight?,
    /** How much later the middle of the sleep is at weekends; negative is earlier. null unless both are known. */
    val weekendShiftMin: Int?,
)
