package com.openband.app.metrics

import com.openband.app.model.DailyMetrics
import com.openband.app.model.SleepNeed
import com.openband.app.model.SleepSession
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Fitted to one person's exported year, so it may suit others less. Worked out night after night from
 * sleep and strain alone, it missed the exported need by 9 minutes on average on the newest 30%. That
 * was with the export's own sleep and strain; ours differ, so expect more.
 */
internal object SleepNeeds {
    private const val DEBT_CARRIED = 0.6
    private const val MAX_DEBT = 127.0

    /** With a single night the debt from before it is missing, and the need reads about 50 minutes low. */
    private const val NIGHTS_FOR_DEBT = 2
    private const val MIN_NIGHTS = 5

    /** Need for the night after [today]. [history] may hold any earlier days. */
    fun tonight(history: List<DailyMetrics>, today: DailyMetrics, baseMin: Int, zone: ZoneId): SleepNeed {
        val days = (history.filter { it.date < today.date } + today).associateBy { it.date }
        // Back to the first of the nights in a row that end with last night.
        var first = today.date
        while (days[first]?.asleepMin() != null) first = first.minusDays(1)
        var date = first.plusDays(1)
        var nights = 0
        var debt = 0.0
        // What the first of these nights needed can't be known in full, so it starts from the day before it, without debt.
        var need = baseMin + strainPart(days[first]?.strain) - (days[first]?.napMin() ?: 0.0)
        while (date <= today.date) {
            val day = days.getValue(date)
            debt = (DEBT_CARRIED * (need - day.asleepMin()!!)).coerceIn(0.0, MAX_DEBT)
            // A nap shortens the next night's need. The debt is about the night itself, or it would count twice.
            need = (baseMin + strainPart(day.strain) + debt - day.napMin()).coerceAtLeast(0.0)
            nights++
            date = date.plusDays(1)
        }
        return SleepNeed(
            baseMin,
            today.strain?.let { strainPart(it).roundToInt() },
            debt.roundToInt().takeIf { nights >= NIGHTS_FOR_DEBT },
            today.napMin().roundToInt(),
            usualWake(history + today, zone),
            usualAwakeMin(history + today),
        )
    }

    /** Sleep that a day's strain adds. Nothing on easy days, about 34 minutes at a strain of 15. */
    internal fun strainPart(strain: Double?): Double =
        if (strain == null || strain < 4.83) 0.0 else (8.2 - 3.10 * strain + 0.321 * strain * strain).coerceAtLeast(0.0)

    /** Null with a hole in the night too: what was slept in it would look like debt. */
    private fun DailyMetrics.asleepMin(): Double? = sleep?.takeIf { it.isWhole() }?.asleepMs?.let { it / 60_000.0 }

    /** Every minute of it is known. */
    private fun SleepSession.isWhole(): Boolean = stages.isNotEmpty() && inBedMs - stages.sumOf { it.durationMs } < MINUTE

    private fun DailyMetrics.napMin(): Double = naps.sumOf { it.asleepMs ?: it.inBedMs } / 60_000.0

    /** From at least five of the last 14 nights. */
    private fun usualWake(days: List<DailyMetrics>, zone: ZoneId): LocalTime? {
        val nights = recentNights(days)
        if (nights.size < MIN_NIGHTS) return null
        // Counted from the middle of the day before, so times around midnight stay together.
        val fromNoon = median(nights.map { Math.floorMod(minuteOfDay(it.endMs, zone) - 720, 1440).toDouble() })
        return LocalTime.MIN.plusMinutes(fromNoon.roundToLong() + 720)
    }

    /** During the night. The time it takes to fall asleep isn't measured. */
    private fun usualAwakeMin(days: List<DailyMetrics>): Int? =
        recentNights(days).filter { it.isWhole() }.map { n -> (n.inBedMs - n.asleepMs!!) / 60_000.0 }
            .takeIf { it.size >= MIN_NIGHTS }?.let { median(it).roundToInt() }

    private fun recentNights(history: List<DailyMetrics>): List<SleepSession> {
        val last: LocalDate = history.maxOfOrNull { it.date } ?: return emptyList()
        return history.filter { it.date > last.minusDays(14) }.mapNotNull { it.sleep }
    }

    internal fun minuteOfDay(ms: Long, zone: ZoneId): Int =
        Instant.ofEpochMilli(ms).atZone(zone).run { hour * 60 + minute }
}
