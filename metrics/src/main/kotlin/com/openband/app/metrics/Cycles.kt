package com.openband.app.metrics

import com.openband.app.model.Bleeding
import com.openband.app.model.CycleDay
import com.openband.app.model.CycleEstimate
import java.time.LocalDate
import java.time.temporal.ChronoUnit.DAYS
import kotlin.math.roundToLong
import kotlin.math.sqrt

/**
 * Counts from logged bleeding only, so it knows nothing about ovulation.
 *
 * Sources: FIGO's normal values as in the MSD Manual (24 to 38 days, shortest and longest at most 7 to 9
 * days apart); Bull et al. 2019, npj Digit Med 2:83 (612,613 cycles, one person's cycles vary by a
 * standard deviation of 2 to 3 days); Li et al. 2020, npj Digit Med 3:79 (cycles over 90 days left out,
 * much longer ones than usual are mostly forgotten entries).
 */
internal object Cycles {
    private const val CYCLES_NEEDED = 3
    /** The newest ones, because cycles change over the years. */
    private const val RECENT = 6

    /** Up to two days without bleeding belong to the same one. */
    private const val MAX_PAUSE = 2L
    /** Bleeding sooner than this after a first day isn't a new cycle, whatever its strength. */
    private const val SHORTEST = 15L
    private const val LONGEST = 90L
    /** Only light bleeding this close to another first day is taken as bleeding between cycles. */
    private const val LIGHT_APART = 20L

    /** So much longer than the person's shorter cycles means that a first day in between wasn't logged. */
    private const val FORGOTTEN = 1.6
    private const val MAX_DIFFERENCE = 9
    /** Days. Stands in for the person's own spread while there are few cycles, with the weight of four. */
    private const val USUAL_SPREAD = 2.7
    private const val USUAL_WEIGHT = 4
    /** Standard deviations each way, to catch about four starts out of five. */
    private const val WIDTH = 1.3

    private class Episode(val start: LocalDate, val onlyLight: Boolean)

    fun of(days: List<CycleDay>, today: LocalDate): CycleEstimate? {
        val starts = starts(episodes(days.filter { it.bleeding != null && it.date <= today }.sortedBy { it.date }))
        if (starts.isEmpty()) return null
        val between = starts.zipWithNext { a, b -> DAYS.between(a, b) }.filter { it <= LONGEST }.map { it.toDouble() }
        val whole = if (between.isEmpty()) between else quantile(between, 0.25).let { short -> between.filter { it < FORGOTTEN * short } }
        val estimate = CycleEstimate(starts, whole.size, CYCLES_NEEDED)

        val recent = whole.takeLast(RECENT)
        if (recent.size < CYCLES_NEEDED || recent.max() - recent.min() > MAX_DIFFERENCE) return estimate
        val mean = recent.average()
        val squares = recent.sumOf { (it - mean) * (it - mean) } + USUAL_WEIGHT * USUAL_SPREAD * USUAL_SPREAD
        val spread = sqrt(squares / (recent.size - 1 + USUAL_WEIGHT) * (1 + 1.0 / recent.size))
        val from = starts.last().plusDays((mean - WIDTH * spread).roundToLong())
        val to = starts.last().plusDays((mean + WIDTH * spread).roundToLong())
        // Past it, the start was late or wasn't logged, and there is nothing to count from.
        return if (to < today) estimate else estimate.copy(nextFrom = maxOf(from, today), nextTo = to)
    }

    /** [days] all have bleeding. */
    private fun episodes(days: List<CycleDay>): List<Episode> {
        val out = ArrayList<Episode>()
        var last: LocalDate? = null
        for (d in days) {
            val light = d.bleeding == Bleeding.LIGHT
            if (last != null && DAYS.between(last, d.date) <= MAX_PAUSE + 1) {
                out[out.lastIndex] = out.last().let { Episode(it.start, it.onlyLight && light) }
            } else out += Episode(d.date, light)
            last = d.date
        }
        return out
    }

    private fun starts(episodes: List<Episode>): List<LocalDate> {
        val out = ArrayList<LocalDate>()
        for ((i, e) in episodes.withIndex()) {
            val sinceLast = out.lastOrNull()?.let { DAYS.between(it, e.start) } ?: Long.MAX_VALUE
            if (sinceLast < SHORTEST) continue
            val strongerSoon = episodes.drop(i + 1).any { !it.onlyLight && DAYS.between(e.start, it.start) < LIGHT_APART }
            if (e.onlyLight && (sinceLast < LIGHT_APART || strongerSoon)) continue
            out += e.start
        }
        return out
    }
}
