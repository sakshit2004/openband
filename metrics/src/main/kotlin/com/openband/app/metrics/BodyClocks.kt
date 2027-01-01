package com.openband.app.metrics

import com.openband.app.model.BodyClock
import com.openband.app.model.DailyMetrics
import com.openband.app.model.JetLagDay
import com.openband.app.model.Trip
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * General rules about light and sleep, applied to the person's usual nights. The clock itself isn't measured.
 *
 * Sources: Eastman and Burgess 2009, "How to travel the world without jet lag", Sleep Med Clin 4:241
 * (PMC2829880); CDC Yellow Book, jet lag disorder; Brown et al. 2022, PLoS Biol 20:e3001571 (evening
 * light); Gardiner et al. 2023, Sleep Med Rev 69:101764 (coffee); AASM 2007, practice parameters for
 * circadian rhythm disorders, 3.2.2.2 (short stays).
 */
internal object BodyClocks {
    private const val DAYS = 28L
    private const val MIN_NIGHTS = 7

    /** The body's low point, 3 hours before waking for someone who sleeps 7.5 hours. Light before it moves the clock later, light after it earlier. */
    private const val LOW_BEFORE_WAKE_MIN = 180
    /** Light helps most close to the low point; how long to take it is our own choice. */
    private const val LIGHT_MIN = 180
    private const val MORNING_LIGHT_MIN = 120
    private const val AVOID_MIN = 360
    /** Brown et al.: dim light from at least 3 hours before bed. */
    private const val DIM_MIN = 180
    /** Gardiner et al.: a cup with 107 mg at least 8.8 hours before bed. */
    private const val COFFEE_MIN = 528

    /** What the clock moves in a day: CDC averages of 1 hour earlier after flying east and 1.5 later after flying west. */
    private const val EARLIER_PER_DAY = 60
    private const val LATER_PER_DAY = 90
    /** Going to bed earlier is the harder way, so it starts sooner. Our own choice, within what the sources try. */
    private const val EARLIER_DAYS_AHEAD = 3
    private const val LATER_DAYS_AHEAD = 1
    /** Jet lag starts at two time zones. */
    private const val MIN_DIFFERENCE = 120
    /** For two days or less, the AASM suggests keeping the sleep times of home, on weak evidence. */
    private const val SHORT_STAY_DAYS = 2L
    /** In the new place, sleep stays this close to its usual time by the clock on the wall. Our own choice. */
    private const val MAX_OFF_MIN = 180

    fun of(days: List<DailyMetrics>, today: LocalDate, zone: ZoneId): BodyClock? {
        val nights = days.filter { it.date <= today && it.date > today.minusDays(DAYS) && it.sleep != null }
        if (nights.size < MIN_NIGHTS) return null
        val usual = Regularity.times(nights, zone)
        val free = nights.filter { Regularity.isWeekend(it.date) }.takeIf { it.size >= Regularity.MIN_WEEKEND } ?: nights
        return BodyClock(
            midSleep = Regularity.usual(free.map { SleepNeeds.minuteOfDay((it.sleep!!.startMs + it.sleep!!.endMs) / 2, zone) }),
            usualAsleep = usual.asleep,
            usualWake = usual.wake,
            nights = nights.size,
            lightFrom = usual.wake,
            lightTo = usual.wake.plusMinutes(MORNING_LIGHT_MIN.toLong()),
            dimFrom = usual.asleep.minusMinutes(DIM_MIN.toLong()),
            caffeineUntil = usual.asleep.minusMinutes(COFFEE_MIN.toLong()),
        )
    }

    fun jetLag(clock: BodyClock, trip: Trip): List<JetLagDay> {
        if (trip.back?.let { it <= trip.arrival.plusDays(SHORT_STAY_DAYS) } == true) return emptyList()
        val noon = trip.arrival.atTime(12, 0)
        val ahead = (noon.atZone(trip.to).offset.totalSeconds - noon.atZone(trip.from).offset.totalSeconds) / 60
        val earlier = Math.floorMod(ahead, 1440)
        val later = 1440 - earlier
        if (minOf(earlier, later) < MIN_DIFFERENCE) return emptyList()
        // Whichever way gets there sooner. The first source turns to the later way from 8 hours east,
        // with 2 hours a day; at the slower pace used here that is from 10.
        val moveEarlier = earlier * LATER_PER_DAY <= later * EARLIER_PER_DAY
        val total = if (moveEarlier) earlier else later
        val perDay = if (moveEarlier) EARLIER_PER_DAY else LATER_PER_DAY
        val days = (total + perDay - 1) / perDay
        // A short way is finished on the day of arrival, not before.
        val daysAhead = minOf(if (moveEarlier) EARLIER_DAYS_AHEAD else LATER_DAYS_AHEAD, days - 1)

        return (1..days).map { n ->
            val date = trip.arrival.plusDays(n - 1L - daysAhead)
            val moved = minOf(n * perDay, total)
            // How much later than usual the body's night is, by the clock on the wall.
            val off = if (date < trip.arrival) (if (moveEarlier) -moved else moved)
            else if (moveEarlier) total - moved else moved - total
            val shift = off.coerceIn(-MAX_OFF_MIN, MAX_OFF_MIN)
            val asleep = clock.usualAsleep.plusMinutes(shift.toLong())
            val wake = clock.usualWake.plusMinutes(shift.toLong())
            val low = clock.usualWake.plusMinutes(off.toLong() - LOW_BEFORE_WAKE_MIN)
            val asleepAtLow = after(asleep, low) < after(asleep, wake)
            if (moveEarlier) {
                val from = if (asleepAtLow) wake else low
                JetLagDay(date, asleep, wake, from, from.plusMinutes(LIGHT_MIN.toLong()), low.minusMinutes(AVOID_MIN.toLong()), low)
            } else {
                val to = if (asleepAtLow) asleep else low
                JetLagDay(date, asleep, wake, to.minusMinutes(LIGHT_MIN.toLong()), to, low, low.plusMinutes(AVOID_MIN.toLong()))
            }
        }
    }

    /** Seconds from [from] to the next [time]. */
    private fun after(from: LocalTime, time: LocalTime): Int = Math.floorMod(time.toSecondOfDay() - from.toSecondOfDay(), 86_400)
}
