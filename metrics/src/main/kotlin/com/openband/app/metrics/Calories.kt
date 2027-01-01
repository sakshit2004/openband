package com.openband.app.metrics

import com.openband.app.model.CaloriesInput
import com.openband.app.model.DayCalories
import com.openband.app.model.Sex

/** General equations for adults, not fitted to this person. */
internal object Calories {
    private const val KJ_PER_KCAL = 4.184
    private const val DAY_MIN = 1440.0
    private const val ADULT = 18

    /** The equation from heart rate was made from exercise above about this share of the maximum. */
    private const val EXERCISE = 0.57

    /** Below this share of the reserve, raised heart rate says little about effort. The same limit as for strain. */
    private const val EFFORT = 0.30

    fun of(input: CaloriesInput): DayCalories? {
        val (date, zone, samples, day, profile, weight, nowMs) = input
        val sex = profile.sex ?: return null
        val age = date.year - (profile.birthYear ?: return null)
        if (weight == null || weight <= 0 || age < ADULT) return null
        val max = (MaxHr.of(profile, date.year) ?: return null).bpm.toDouble()
        val start = date.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = minOf(date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(), nowMs)
        if (end <= start) return null

        val resting = restingPerDay(sex, age, weight, profile.heightCm) / DAY_MIN
        val exercise = EXERCISE * max
        val effort = day?.restingHr?.let { it + EFFORT * (max - it) }?.coerceAtMost(exercise) ?: exercise
        val today = clean(samples).between(start, end)
        val active = bins(today, MINUTE).sumOf { b ->
            // Light effort is where neither end is known well, so it rises evenly from nothing to the equation.
            val share = when {
                b.bpm >= exercise -> 1.0
                b.bpm <= effort -> 0.0
                else -> (b.bpm - effort) / (exercise - effort)
            }
            share * (whileExercising(sex, age, weight, maxOf(b.bpm, exercise)) - resting).coerceAtLeast(0.0) * b.measured
        }
        return DayCalories((end - start) / 60_000.0 * resting, active, measuredMs(today))
    }

    /**
     * Mifflin et al. 1990, Am J Clin Nutr 51:241, with a height. Without one, the Oxford equations from
     * weight alone: Henry 2005, Public Health Nutr 8:1133, table 12. Single people often differ by 10%.
     */
    internal fun restingPerDay(sex: Sex, age: Int, weightKg: Double, heightCm: Double?): Double = when {
        heightCm != null -> 10 * weightKg + 6.25 * heightCm - 5 * age + if (sex == Sex.MALE) 5 else -161
        sex == Sex.MALE -> when {
            age < 30 -> 16.0 * weightKg + 545
            age < 60 -> 14.2 * weightKg + 593
            else -> 13.5 * weightKg + 514
        }
        else -> when {
            age < 30 -> 13.1 * weightKg + 558
            age < 60 -> 9.74 * weightKg + 694
            else -> 10.1 * weightKg + 569
        }
    }

    /**
     * Whole use in kcal a minute, the resting part included. Keytel et al. 2005, J Sports Sci 23:289, the
     * form without fitness, made from steady exercise of people aged 18 to 45. In another test of 17
     * people single results were between 3 kcal a minute too low and 6 too high.
     */
    private fun whileExercising(sex: Sex, age: Int, weightKg: Double, bpm: Double): Double = when (sex) {
        Sex.MALE -> -55.0969 + 0.6309 * bpm + 0.1988 * weightKg + 0.2017 * age
        Sex.FEMALE -> -20.4022 + 0.4472 * bpm - 0.1263 * weightKg + 0.074 * age
    } / KJ_PER_KCAL
}
