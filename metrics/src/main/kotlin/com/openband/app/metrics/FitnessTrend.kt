package com.openband.app.metrics

import com.openband.app.model.DailyMetrics
import com.openband.app.model.Fitness
import com.openband.app.model.FitnessPoint
import com.openband.app.model.Trend
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.sqrt

/** Where resting heart rate is going. Falling usually means fitter. */
internal object FitnessTrend {
    private const val WINDOW_DAYS = 14L
    private const val MIN_NIGHTS = 7
    private const val COMPARE_DAYS = 28L

    /** Uth et al. 2004: 15 * maximum / resting. In 66 men the factor varied by about 18% between people. */
    private const val FACTOR = 15.0
    private const val BETWEEN_PEOPLE = 0.18

    fun of(history: List<DailyMetrics>, date: LocalDate, measuredMaxHr: Int?): Fitness {
        val nights = history.filter { it.date <= date }.mapNotNull { d -> d.restingHr?.let { d.date to it } }.toMap()
        val now = window(nights, date)
        if (now.size < MIN_NIGHTS) return Fitness(emptyList(), now.size, MIN_NIGHTS)
        val points = nights.keys.sorted().mapNotNull { d ->
            window(nights, d).takeIf { it.size >= MIN_NIGHTS }?.let { FitnessPoint(d, median(it)) }
        }
        val resting = median(now)
        val estimate = measuredMaxHr?.let { FACTOR * it / resting }
        val before = window(nights, date.minusDays(COMPARE_DAYS)).takeIf { it.size >= MIN_NIGHTS }
        return Fitness(
            points, now.size, MIN_NIGHTS,
            vo2MaxLow = estimate?.let { it * (1 - BETWEEN_PEOPLE) },
            vo2MaxHigh = estimate?.let { it * (1 + BETWEEN_PEOPLE) },
            restingHrChange = before?.let { resting - median(it) },
            restingHrTrend = before?.let { trend(it, now) },
        )
    }

    /** Nights scatter, so a change that scatter alone would often give is STEADY. */
    private fun trend(then: List<Double>, now: List<Double>): Trend {
        val noise = 1.25 * sqrt(variance(now) / now.size + variance(then) / then.size)
        val moved = median(now) - median(then)
        return when {
            abs(moved) < maxOf(1.0, 2 * noise) -> Trend.STEADY
            moved > 0 -> Trend.RISING
            else -> Trend.FALLING
        }
    }

    private fun window(nights: Map<LocalDate, Double>, end: LocalDate): List<Double> =
        (0 until WINDOW_DAYS).mapNotNull { nights[end.minusDays(it)] }

    private fun variance(v: List<Double>): Double = stdDev(v).let { it * it }
}
