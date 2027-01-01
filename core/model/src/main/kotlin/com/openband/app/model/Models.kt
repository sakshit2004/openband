package com.openband.app.model

import java.time.LocalDate

/*
 * Shared data contract. Rules for every module:
 *  - Times are Unix epoch milliseconds in UTC. Ranges include startMs and exclude endMs.
 *  - null means "not measured". Never replace it with a guess, a zero or a default.
 */

/** One live reading. [rrMs] holds the beat-to-beat intervals in it and is empty when the band sent none. */
data class HeartSample(
    val timeMs: Long,
    val bpm: Int,
    val rrMs: List<Int> = emptyList(),
)

/** A stretch with no recording, for example while the phone was out of range. */
data class RecordingGap(
    val startMs: Long,
    val endMs: Long,
) {
    init { requireRange(startMs, endMs) }
    val durationMs: Long get() = endMs - startMs
}

/** ASLEEP means asleep with the stage unknown, which is all that heart rate alone can support. */
enum class SleepStage { AWAKE, ASLEEP, LIGHT, DEEP, REM }

data class StageSpan(
    val startMs: Long,
    val endMs: Long,
    val stage: SleepStage,
) {
    init { requireRange(startMs, endMs) }
    val durationMs: Long get() = endMs - startMs
}

/** [stages] is empty when the night was detected but could not be staged. */
data class SleepSession(
    val startMs: Long,
    val endMs: Long,
    val stages: List<StageSpan> = emptyList(),
    /** 0..1, how far to trust the detection and the stages. */
    val confidence: Double,
) {
    init {
        requireRange(startMs, endMs)
        requireFraction("confidence", confidence)
    }
    val inBedMs: Long get() = endMs - startMs

    /** null when the night could not be staged. */
    val asleepMs: Long?
        get() = if (stages.isEmpty()) null else stages.filter { it.stage != SleepStage.AWAKE }.sumOf { it.durationMs }
}

data class Workout(
    val startMs: Long,
    val endMs: Long,
    val avgBpm: Int,
    val maxBpm: Int,
    /** 0..21. */
    val strain: Double,
    val kcal: Double? = null,
    /** Largest one-minute fall in bpm around the end. A gentle cool-down lowers it, so never rate a single value. */
    val hrDropFirstMinute: Int? = null,
    /** Time in each of [HEART_ZONES] heart rate zones, lowest first. null without a maximum heart rate. */
    val zoneMs: List<Long>? = null,
    /** How much of it has heart rate data. The rest, and time below the lowest zone, is missing from [zoneMs]. */
    val measuredMs: Long? = null,
    /** As in [LoggedWorkout]. */
    val type: String? = null,
    /** The [LoggedWorkout.id] this comes from, or null when it was detected. */
    val loggedId: Long? = null,
) {
    init { requireRange(startMs, endMs) }
    val durationMs: Long get() = endMs - startMs
}

const val HEART_ZONES = 5

data class HeartZones(
    /** Where each zone begins, in bpm, lowest first. */
    val fromBpm: List<Int>,
    val maxHr: Int,
    /** True when [maxHr] only comes from the person's age. */
    val maxHrEstimated: Boolean,
) {
    init { require(fromBpm.size == HEART_ZONES && fromBpm == fromBpm.sorted()) { "Bad zones: $fromBpm" } }

    /** 1..[HEART_ZONES], or null below the lowest zone. */
    fun zoneOf(bpm: Int): Int? = fromBpm.indexOfLast { bpm >= it }.takeIf { it >= 0 }?.plus(1)
}

enum class HealthValue { BREATHING, RESTING_HR, HRV }

/** What is usual for this person. [low] and [high] are null until [nights] reaches [nightsNeeded]. */
data class UsualRange(val low: Double?, val high: Double?, val nights: Int, val nightsNeeded: Int)

/**
 * A workout the person started, added, or changed. Unlike [Workout] it holds only what they said, and can't be
 * calculated again. Strain and heart rate are worked out from the recording, like for a detected one.
 */
data class LoggedWorkout(
    val startMs: Long,
    /** null while it is still running. At most one is. */
    val endMs: Long?,
    /** For example "Run". Free text. */
    val type: String? = null,
    /** True when the person removed a detected workout. Nothing detected in this time is shown again. */
    val dismissed: Boolean = false,
    /** 0 until stored. */
    val id: Long = 0,
) {
    init { if (endMs != null) requireRange(startMs, endMs) }
}

data class DailyMetrics(
    /** The local day, in the time zone passed to [MetricsEngine.daily]. A night belongs to the day it ends on. */
    val date: LocalDate,
    /** 0..100. */
    val recovery: Double? = null,
    /** 0..21. */
    val strain: Double? = null,
    val restingHr: Double? = null,
    /** RMSSD in milliseconds. */
    val hrvMs: Double? = null,
    val sleep: SleepSession? = null,
    /** 0..100. */
    val sleepScore: Double? = null,
    /** 0..3, averaged over the measured part of the day. */
    val stress: Double? = null,
    /** 0..1, the share of the day so far that has heart rate data. */
    val coverage: Double,
    /** Shorter sleeps outside the main one, oldest first. */
    val naps: List<SleepSession> = emptyList(),
    /** Breathing rate during the main sleep. */
    val breathsPerMin: Double? = null,
    /** Time in each of [HEART_ZONES] heart rate zones over the day, lowest first. null without a maximum heart rate. */
    val zoneMs: List<Long>? = null,
) {
    init { requireFraction("coverage", coverage) }
}

/** The main sleep of [date] as the person says it was. It wins over anything detected. */
data class SleepCorrection(
    val date: LocalDate,
    val startMs: Long,
    val endMs: Long,
) {
    init { requireRange(startMs, endMs) }
}

enum class JournalKind { FOCUS, MOOD, ENERGY, STRESS, SORENESS, CAFFEINE, ALCOHOL, MEAL, ILLNESS, NOTE }

/**
 * Something the person logged. Scale of [value]:
 * FOCUS, MOOD, ENERGY, STRESS, SORENESS 1..5; CAFFEINE milligrams; ALCOHOL standard drinks;
 * MEAL, ILLNESS and NOTE 1.0, with the detail in [note].
 */
data class JournalEntry(
    val timeMs: Long,
    val kind: JournalKind,
    val value: Double,
    val note: String? = null,
    /** 0 until stored. [SampleStore.addJournalEntry] assigns it. */
    val id: Long = 0,
)

/** One value from the band, the phone or anywhere else. See [MeasurementKind] for the kinds and their units. */
data class Measurement(
    val timeMs: Long,
    val kind: String,
    val value: Double,
    /** Where it came from, for example "band" or "phone". */
    val source: String,
)

/** Known kinds. Text rather than an enum, so data from a newer version of the app stays readable. */
object MeasurementKind {
    /** 1.0 when the band was put on, 0.0 when it was taken off. */
    const val ON_WRIST = "on_wrist"
    /** Always 1.0. */
    const val TAP = "tap"
    /** Always 1.0. The alarm went off before its set time, because the person seemed to be stirring. */
    const val EARLY_WAKE = "early_wake"
    /**
     * From "phone": 1.0 when the person unlocked it, 0.0 when its screen went off. Only the moment, never what they did.
     * The current state is also stored whenever recording starts. A state is known only while recording runs, so where
     * there is no heart rate either, phone use is unknown, not zero.
     */
    const val PHONE_IN_USE = "phone_in_use"

    /**
     * The person said the detected times of a night are right. The time is when that night ended and the value its
     * length in milliseconds, or 0.0 when they took it back. The source is "person". Doesn't affect any score.
     */
    const val SLEEP_CONFIRMED = "sleep_confirmed"

    /** From "phone": steps in the hour that starts at the time. An hour that wasn't measured is absent, not 0. */
    const val STEPS = "steps"

    /** From "person": millilitres drunk at that time. */
    const val WATER_ML = "water_ml"
    /** From "person" or "health_connect": body weight in kilograms. The newest is also kept in [UserProfile.weightKg]. No score uses it so far. */
    const val WEIGHT_KG = "weight_kg"

    /** From "health_connect", in mmHg. The upper and the lower value of one reading have the same time. */
    const val BLOOD_PRESSURE_UPPER = "blood_pressure_upper"
    const val BLOOD_PRESSURE_LOWER = "blood_pressure_lower"
    /** From "health_connect", in mmol/l. */
    const val GLUCOSE = "glucose"
}

/** Facts the person gives about themselves. The formulas need them, and each may be missing. */
data class UserProfile(
    val birthYear: Int? = null,
    val sex: Sex? = null,
    val weightKg: Double? = null,
    val heightCm: Double? = null,
    /** Measured maximum. When null, an engine may estimate it from age and must say so. */
    val maxHr: Int? = null,
    /** Before any catching up. [SleepNeed] adds what a day's strain and a short night ask for. */
    val sleepNeedMin: Int? = null,
)

enum class Sex { FEMALE, MALE }

enum class InsightConfidence { LOW, MEDIUM, HIGH }

/** One statement for the person, with the numbers that back it. */
data class Insight(
    /** Stable for the same finding on the same day, so the UI can deduplicate. */
    val id: String,
    val createdMs: Long,
    val title: String,
    val body: String,
    val confidence: InsightConfidence,
    /** For example "HRV 62 ms, 14-day average 71 ms". Never empty. */
    val evidence: List<String>,
    val suggestion: String? = null,
) {
    init { require(evidence.isNotEmpty()) { "An insight needs evidence" } }
}

internal fun requireRange(startMs: Long, endMs: Long) =
    require(endMs >= startMs) { "endMs ($endMs) is before startMs ($startMs)" }

private fun requireFraction(name: String, value: Double) =
    require(value in 0.0..1.0) { "$name must be 0..1, was $value" }
