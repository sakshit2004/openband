package com.openband.app.model

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/*
 * Estimates from general knowledge about people, not fitted to this person. The screens should say so.
 */

/** Everything a day's calories are worked out from. */
data class CaloriesInput(
    val date: LocalDate,
    val zone: ZoneId,
    /** Of [date], oldest first. */
    val samples: List<HeartSample>,
    /** That day's row. null when it isn't scored. */
    val day: DailyMetrics?,
    val profile: UserProfile,
    /** The entry that was valid on [date], so that a new weight doesn't change earlier days. null without any. */
    val weightKg: Double?,
    /** Limits a day that is still running. */
    val nowMs: Long,
)

data class DayCalories(
    /** What the body needs at rest, up to now for a day that is still running. */
    val restingKcal: Double,
    /** On top of that, from heart rate. Only for [measuredMs], so it is too low when much is missing. */
    val activeKcal: Double,
    val measuredMs: Long,
) {
    val totalKcal: Double get() = restingKcal + activeKcal
}

/** What a person's body clock can be read from here: only when they sleep. */
data class BodyClock(
    /** Usual middle of the night, on days without an early start if there are enough of them. */
    val midSleep: LocalTime,
    val usualAsleep: LocalTime,
    val usualWake: LocalTime,
    /** Nights this is based on. */
    val nights: Int,
    /** Daylight in this part of the day helps most to keep the clock where it is. */
    val lightFrom: LocalTime,
    val lightTo: LocalTime,
    /** From here on, dim light. */
    val dimFrom: LocalTime,
    /** The last coffee that should not disturb the usual night. People differ a lot. */
    val caffeineUntil: LocalTime,
)

/** One day of getting used to another time zone. All times are local times of the place the person is in that day. */
data class JetLagDay(
    val date: LocalDate,
    val asleep: LocalTime,
    val wake: LocalTime,
    val lightFrom: LocalTime,
    val lightTo: LocalTime,
    /** Light in this part would push the clock the wrong way. */
    val avoidFrom: LocalTime,
    val avoidTo: LocalTime,
)

data class Trip(
    /** The first day in the other zone. */
    val arrival: LocalDate,
    val from: ZoneId,
    val to: ZoneId,
    /** The first day back home, if they said. A short stay isn't worth changing the clock for. */
    val back: LocalDate? = null,
)

/** Phone use in the two hours before falling asleep. */
data class ScreenTime(
    val date: LocalDate,
    val minutes: Int,
    /** From the last time the phone was put down until falling asleep. */
    val lastUseToSleepMin: Int?,
)
