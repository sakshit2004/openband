package com.openband.app.metrics

import com.openband.app.model.DailyMetrics
import com.openband.app.model.SleepRhythm
import com.openband.app.model.UsualNight
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.roundToLong

internal object Regularity {
    private const val DAYS = 28L
    private const val MIN_WEEKDAYS = 5
    const val MIN_WEEKEND = 3

    fun of(days: List<DailyMetrics>, today: LocalDate, zone: ZoneId): SleepRhythm {
        val nights = days.filter { it.date <= today && it.date > today.minusDays(DAYS) && it.sleep != null }
        val (free, work) = nights.partition { isWeekend(it.date) }
        val weekdays = if (work.size < MIN_WEEKDAYS) null else times(work, zone)
        val weekend = if (free.size < MIN_WEEKEND) null else times(free, zone)
        val shift = if (weekdays == null || weekend == null) null else {
            (gap(minute(weekend.asleep), minute(weekdays.asleep)) + gap(minute(weekend.wake), minute(weekdays.wake))) / 2
        }
        return SleepRhythm(weekdays, weekend, shift)
    }

    /** The night that ends on [date] is usually free of an alarm. */
    fun isWeekend(date: LocalDate): Boolean = date.dayOfWeek == DayOfWeek.SATURDAY || date.dayOfWeek == DayOfWeek.SUNDAY

    /** Of nights that all have a sleep. */
    fun times(days: List<DailyMetrics>, zone: ZoneId): UsualNight {
        val sleeps = days.mapNotNull { it.sleep }
        return UsualNight(
            usual(sleeps.map { SleepNeeds.minuteOfDay(it.startMs, zone) }),
            usual(sleeps.map { SleepNeeds.minuteOfDay(it.endMs, zone) }),
            days.size,
        )
    }

    /** Median counted around the first of them, so times on both sides of midnight stay together. */
    fun usual(minutes: List<Int>): LocalTime =
        LocalTime.MIN.plusMinutes(minutes.first() + median(minutes.map { gap(it, minutes.first()).toDouble() }).roundToLong())

    private fun minute(time: LocalTime): Int = time.toSecondOfDay() / 60

    /** From [b] to [a] the short way around the clock, -720 until 720. */
    internal fun gap(a: Int, b: Int): Int = Math.floorMod(a - b + 720, 1440) - 720
}
