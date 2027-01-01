package com.openband.app.model

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.roundToInt

/** How much sleep the person needs tonight. An estimate, fitted on one person's earlier data. */
data class SleepNeed(
    /** [UserProfile.sleepNeedMin] or the default, before any catching up. */
    val baseMin: Int,
    /** Extra for the day's strain. null when strain wasn't measured. */
    val strainMin: Int?,
    /** Carried over from last night. null when last night wasn't measured, which is not the same as no debt. */
    val debtMin: Int?,
    /** Slept in naps today, taken off the need. */
    val napMin: Int,
    /** When the person usually wakes up. null until enough nights are known. */
    val usualWake: LocalTime? = null,
    /** How long they usually lie awake in bed. null until enough nights are known. */
    val usualAwakeMin: Int? = null,
) {
    /** At least this much when [strainMin] or [debtMin] is null. */
    val totalMin: Int get() = (baseMin + (strainMin ?: 0) + (debtMin ?: 0) - napMin).coerceAtLeast(0)

    /** When to go to bed to get [share] (0..1) of the need by [wakeMs]. */
    fun bedtimeMs(wakeMs: Long, share: Double = 1.0): Long =
        wakeMs - ((totalMin * share).roundToInt() + (usualAwakeMin ?: 0)) * 60_000L
}

enum class StressGap {
    /** The usual night isn't known yet. [MetricsEngine.usualRanges] says how many nights are missing. */
    NO_BASELINE,
    ASLEEP, ACTIVE, NOT_MEASURED,
}

/** One step of the day. Exactly one of [level] and [gap] is set. */
data class StressPoint(
    val startMs: Long,
    val endMs: Long,
    /** 0..3. */
    val level: Double?,
    val gap: StressGap? = null,
) {
    init {
        requireRange(startMs, endMs)
        require((level == null) != (gap == null)) { "Set either level or gap" }
    }
}

data class StressInput(
    /** Of the day asked about, oldest first. */
    val samples: List<HeartSample>,
    /** Earlier days for the baseline, oldest first. */
    val history: List<DailyMetrics>,
    /** The day itself, for its sleep and naps. null when it has no scores yet. */
    val day: DailyMetrics?,
    val workouts: List<Workout>,
    /** The day after, once it has scores, for a night that began before midnight. */
    val nextDay: DailyMetrics? = null,
)

enum class ReportValue { SLEEP_MIN, SLEEP_SCORE, RECOVERY, STRAIN, RESTING_HR, HRV, STRESS, BREATHING, STEPS }

data class ReportDay(val date: LocalDate, val value: Double)

data class ReportLine(
    val average: Double,
    /** Which of the two is good depends on the value, and for strain neither is. */
    val highest: ReportDay,
    val lowest: ReportDay,
    /** Days with a value. */
    val days: Int,
    /** Difference from the average of the period before. null when either period has too few days to compare. */
    val change: Double?,
)

data class ReportInput(
    /** Both included. The period before has the same number of days and ends the day before [from]. */
    val from: LocalDate,
    val to: LocalDate,
    val zone: ZoneId,
    /** Of both periods, oldest first. */
    val days: List<DailyMetrics>,
    /** Of both periods, oldest first. */
    val workouts: List<Workout>,
    /** Of both periods. A day that wasn't measured is absent. */
    val steps: Map<LocalDate, Int> = emptyMap(),
)

/** A week or a month at a glance. */
data class PeriodReport(
    val from: LocalDate,
    val to: LocalDate,
    /** A value that was never measured in the period is absent. */
    val lines: Map<ReportValue, ReportLine>,
    /** How far the times of falling asleep and waking up usually are from their average. null with too few nights. */
    val bedtimeSpreadMin: Int?,
    val wakeSpreadMin: Int?,
    /** Time in each of [HEART_ZONES] zones, lowest first. null when no day has zones. */
    val zoneMs: List<Long>?,
    val workouts: Int,
    /** null when the period before has too few measured days to compare. */
    val workoutsBefore: Int?,
)

data class FitnessPoint(
    val date: LocalDate,
    /** Median of the 14 nights up to [date]. */
    val restingHr: Double,
)

enum class Trend { RISING, STEADY, FALLING }

/** Lead with the direction. The VO2max is only a rough guess and must never be compared with other people. */
data class Fitness(
    /** At most one a day, oldest first. Empty until [nights] reaches [nightsNeeded]. */
    val points: List<FitnessPoint>,
    /** Nights with a resting heart rate in the last 14. */
    val nights: Int,
    val nightsNeeded: Int,
    /** ml/kg/min. Both null without enough nights or a measured [UserProfile.maxHr]; an age-based one isn't enough. */
    val vo2MaxLow: Double? = null,
    val vo2MaxHigh: Double? = null,
    /** Change of the resting heart rate in bpm over four weeks or more. null until that much is known. */
    val restingHrChange: Double? = null,
    /** Where the resting heart rate is going; falling is the good way. null until [restingHrChange] is known. */
    val restingHrTrend: Trend? = null,
)
