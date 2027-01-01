package com.openband.app.metrics

import com.openband.app.model.DailyMetrics
import com.openband.app.model.HEART_ZONES
import com.openband.app.model.PeriodReport
import com.openband.app.model.ReportDay
import com.openband.app.model.ReportInput
import com.openband.app.model.ReportLine
import com.openband.app.model.ReportValue
import java.time.Instant
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt

internal object Reports {
    fun of(input: ReportInput): PeriodReport? {
        val (from, to, zone) = input
        val length = to.toEpochDay() - from.toEpochDay() + 1
        if (length <= 0) return null
        val enough = if (length <= 7) 4 else 12
        val period = from..to
        val periodBefore = from.minusDays(length)..from.minusDays(1)
        val now = input.days.filter { it.date in period }.sortedBy { it.date }
        val before = input.days.filter { it.date in periodBefore }

        val lines = ReportValue.entries.mapNotNull { v ->
            val measured = values(v, now, input, period)
            if (measured.isEmpty()) return@mapNotNull null
            val average = measured.map { it.value }.average()
            val earlier = values(v, before, input, periodBefore).map { it.value }
            v to ReportLine(
                average,
                highest = measured.maxBy { it.value },
                lowest = measured.minBy { it.value },
                days = measured.size,
                change = if (measured.size >= enough && earlier.size >= enough) average - earlier.average() else null,
            )
        }.toMap()
        val nights = now.mapNotNull { it.sleep }
        val zones = now.mapNotNull { it.zoneMs }
        val workoutDays = input.workouts.map { Instant.ofEpochMilli(it.startMs).atZone(zone).toLocalDate() }
        val workouts = workoutDays.count { it in period }
        if (lines.isEmpty() && nights.isEmpty() && zones.isEmpty() && workouts == 0) return null
        return PeriodReport(
            from, to, lines,
            bedtimeSpreadMin = spread(nights.map { SleepNeeds.minuteOfDay(it.startMs, zone) }),
            wakeSpreadMin = spread(nights.map { SleepNeeds.minuteOfDay(it.endMs, zone) }),
            zoneMs = if (zones.isEmpty()) null else List(HEART_ZONES) { i -> zones.sumOf { it[i] } },
            workouts = workouts,
            // On a day that was hardly recorded a workout can have gone unseen.
            workoutsBefore = if (before.count { it.coverage >= 0.5 } < enough) null else workoutDays.count { it in periodBefore },
        )
    }

    private fun values(v: ReportValue, days: List<DailyMetrics>, input: ReportInput, period: ClosedRange<LocalDate>): List<ReportDay> =
        if (v == ReportValue.STEPS) {
            input.steps.filterKeys { it in period }.map { (date, steps) -> ReportDay(date, steps.toDouble()) }.sortedBy { it.date }
        } else days.mapNotNull { d -> of(v, d)?.let { ReportDay(d.date, it) } }

    private fun of(v: ReportValue, d: DailyMetrics): Double? = when (v) {
        ReportValue.SLEEP_MIN -> d.sleep?.asleepMs?.let { it / 60_000.0 }
        ReportValue.SLEEP_SCORE -> d.sleepScore
        ReportValue.RECOVERY -> d.recovery
        ReportValue.STRAIN -> d.strain
        ReportValue.RESTING_HR -> d.restingHr
        ReportValue.HRV -> d.hrvMs
        ReportValue.STRESS -> d.stress
        ReportValue.BREATHING -> d.breathsPerMin
        ReportValue.STEPS -> null
    }

    private fun spread(minutes: List<Int>): Int? =
        if (minutes.size < 4) null else stdDev(aroundTheClock(minutes)).roundToInt()

    /** The same times counted from the one that is closest to all the others, so midnight splits nothing. */
    private fun aroundTheClock(minutes: List<Int>): List<Double> {
        val middle = minutes.minBy { m -> minutes.sumOf { abs(Regularity.gap(it, m)) } }
        return minutes.map { Regularity.gap(it, middle).toDouble() }
    }
}
