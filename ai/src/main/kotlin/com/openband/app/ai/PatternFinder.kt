package com.openband.app.ai

import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.math.abs

/** Does [cause] go along with [effect], [lagDays] later? */
internal data class SeriesPair(
    val cause: Series,
    val effect: Series,
    val lagDays: Int,
    /** 1 or -1 when studies or a year of one person's data support one direction. 0 when nothing is known. */
    val expected: Int = 0,
    val minDays: Int = 125,
)

internal enum class Verdict { LINKED, NO_CLEAR_LINK, TOO_FEW_DAYS, LINKED_BY_FORMULA }

internal data class Pattern(
    val pair: SeriesPair,
    val verdict: Verdict,
    val days: Int,
    val needed: Int,
    val correlation: Double? = null,
    val pValue: Double = 1.0,
    /** Average effect on days when the cause was above, and not above, its own middle value. */
    val whenHigh: Double? = null,
    val whenLow: Double? = null,
    val highDays: Int = 0,
    val lowDays: Int = 0,
)

/**
 * Looks for links between two signals in one person's own days.
 *
 * It is strict on purpose, because testing many pairs on one person finds flukes easily. Weekends, the value the day
 * before and the average of the 28 days before are taken out first, so a habit that lasted for months can't be mistaken
 * for a cause of something that slowly drifted. The direction must hold in both halves, the days with more of the cause
 * must come and go, and [findAll] corrects for how many pairs were tried. A link is still no proof of a cause.
 */
internal class PatternFinder(private val history: History, private val lookbackDays: Int = 400) {

    fun findAll(): List<Pattern> {
        val tested = (KNOWN + history.habits.flatMap { h -> OUTCOMES.map { SeriesPair(h, it, 1, minDays = HABIT_DAYS) } }).map(::evaluate).filter { it.correlation != null }
        val adjusted = Stats.adjust(tested.map { it.pValue })
        return tested.zip(adjusted)
            .map { (p, q) -> p.copy(pValue = q, verdict = if (p.verdict == Verdict.LINKED && q > MAX_FALSE_DISCOVERY) Verdict.NO_CLEAR_LINK else p.verdict) }
            .sortedByDescending { if (it.verdict == Verdict.LINKED) abs(it.correlation!!) else -1.0 }
    }

    fun evaluate(pair: SeriesPair): Pattern {
        if (Series.linkedByFormula(pair.cause, pair.effect)) return Pattern(pair, Verdict.LINKED_BY_FORMULA, 0, 0)
        val rows = (lookbackDays downTo 0).mapNotNull { back ->
            val d = history.today.minusDays(back.toLong())
            val from = d.minusDays(pair.lagDays.toLong())
            if (history.leftOut(d) || history.leftOut(from)) return@mapNotNull null
            Row(d, history.comparable(pair.cause, from) ?: return@mapNotNull null, history.comparable(pair.effect, d) ?: return@mapNotNull null,
                usual(pair.cause, from) ?: return@mapNotNull null, usual(pair.effect, d) ?: return@mapNotNull null,
                history.comparable(pair.effect, d.minusDays(1)))
        }
        val n = rows.size
        val middle = if (rows.isEmpty()) 0.0 else Stats.median(rows.map { it.x })
        var (high, low) = rows.partition { it.x > middle }
        if (high.isEmpty()) rows.partition { it.x >= middle }.let { high = it.first; low = it.second }
        val side = if (pair.cause.isJournal) MIN_LOGGED_SIDE else MIN_SIDE
        val enough = n >= pair.minDays && high.size >= side && low.size >= side
        if (!enough) return Pattern(pair, Verdict.TOO_FEW_DAYS, n, maxOf(pair.minDays, n + maxOf(0, side - minOf(high.size, low.size))))

        val none = Pattern(pair, Verdict.NO_CLEAR_LINK, n, pair.minDays)
        val controls = listOf<(Row) -> Double>({ 1.0 }, { if (it.date.dayOfWeek in WEEKEND) 1.0 else 0.0 }, { it.usualX }, { it.usualY }, { it.yesterdayY ?: it.usualY })
        val x = Stats.residuals(rows.map { it.x }, controls.map(rows::map))
        val y = Stats.residuals(rows.map { it.y }, controls.map(rows::map))
        val rho = Stats.pearson(Stats.ranks(x), Stats.ranks(y)) ?: return none
        val carry = (carryover(rows, x) * carryover(rows, y)).coerceIn(0.0, 0.95)
        val p = Stats.correlationP(rho, (n - controls.size) * (1 - carry) / (1 + carry))
        val result = none.copy(correlation = rho, pValue = p, whenHigh = high.map { it.y }.average(), whenLow = low.map { it.y }.average(),
            highDays = high.size, lowDays = low.size)

        val half = n / 2
        val holds = listOf(0 until half, half until n).all { r ->
            val part = Stats.pearson(Stats.ranks(x.slice(r)), Stats.ranks(y.slice(r)))
            part != null && part * rho > 0
        }
        val runs = rows.indices.count { rows[it] in high && (it == 0 || rows[it - 1] !in high) }
        val visible = (result.whenHigh!! - result.whenLow!!) * rho > 0
        val direction = pair.expected == 0 || pair.expected * rho > 0
        return if (p <= MAX_P && abs(rho) >= MIN_CORRELATION && holds && runs >= MIN_RUNS && visible && direction) result.copy(verdict = Verdict.LINKED) else result
    }

    private data class Row(val date: LocalDate, val x: Double, val y: Double, val usualX: Double, val usualY: Double, val yesterdayY: Double?)

    private fun usual(s: Series, date: LocalDate): Double? =
        history.window(s, date.minusDays(1), 28).takeIf { it.size >= 3 }?.map { it.second }?.average()

    /** Lag-1 autocorrelation, using only pairs of days that really follow each other. */
    private fun carryover(rows: List<Row>, v: List<Double>): Double {
        val idx = (1 until rows.size).filter { rows[it - 1].date.plusDays(1) == rows[it].date }
        if (idx.size < 10) return 0.0
        return Stats.pearson(idx.map { v[it - 1] }, idx.map { v[it] }) ?: 0.0
    }

    companion object {
        const val MIN_SIDE = 10
        const val MIN_LOGGED_SIDE = 14
        const val MIN_RUNS = 5
        const val MIN_CORRELATION = 0.12
        const val MAX_P = 0.05
        const val MAX_FALSE_DISCOVERY = 0.10
        private const val HABIT_DAYS = 42
        /** What a habit is held against. Nothing is known about it beforehand, so there are few, and [findAll] allows for them all. */
        private val OUTCOMES = listOf(Series.SLEEP, Series.RESTING_HR, Series.HRV)
        private val WEEKEND = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)

        /** From the metrics research: pairs with real support, and how many days each needs to show up. */
        val KNOWN: List<SeriesPair> = buildList {
            fun log(kind: String) = Series.journal.first { it.id == Series.JOURNAL_PREFIX + kind }
            add(SeriesPair(Series.STRAIN, Series.RESTING_HR, 1, 1, 125))
            add(SeriesPair(Series.STRAIN, Series.HRV, 1, -1, 290))
            add(SeriesPair(Series.BEDTIME, Series.SLEEP, 0, -1, 30))
            add(SeriesPair(log("alcohol"), Series.RESTING_HR, 1, 1, 28))
            add(SeriesPair(log("alcohol"), Series.HRV, 1, -1, 28))
            add(SeriesPair(log("caffeine"), Series.SLEEP, 1, -1, 28))
            add(SeriesPair(Series.SLEEP, log("focus"), 0, 1, 270))
            add(SeriesPair(Series.SLEEP, log("energy"), 0, 1, 270))
        }

        /** A night belongs to the date it ends on, so what happens by day can only affect the next date's night. */
        fun pair(a: Series, b: Series): SeriesPair =
            KNOWN.find { it.cause.id == a.id && it.effect.id == b.id } ?: KNOWN.find { it.cause.id == b.id && it.effect.id == a.id }
            ?: listOf(a to b, b to a).find { it.first.isHabit && it.second.timing == Timing.OVERNIGHT }?.let { (h, o) -> SeriesPair(h, o, 1, minDays = HABIT_DAYS) }
            ?: SeriesPair(a, b, if (a.timing == Timing.DAYTIME && b.timing == Timing.OVERNIGHT) 1 else 0)
    }
}
