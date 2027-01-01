package com.openband.app.ui

import com.openband.app.model.DailyMetrics
import com.openband.app.model.HeartSample
import com.openband.app.model.JournalEntry
import com.openband.app.model.JournalKind
import com.openband.app.model.RecordingGap
import com.openband.app.model.SleepSession
import com.openband.app.model.UserProfile
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Shown wherever a value was not measured. */
internal const val NONE = "–"

internal const val MINUTE = 60_000L

internal fun duration(ms: Long): String {
    val minutes = (ms.toDouble() / MINUTE).roundToLong()
    return if (minutes < 60) "$minutes min" else "%dh %02dm".format(Locale.ROOT, minutes / 60, minutes % 60)
}

internal fun whole(value: Double?): String = value?.roundToInt()?.toString() ?: NONE

internal fun decimal(value: Double?): String = value?.let { "%.1f".format(Locale.ROOT, it) } ?: NONE

private val clockFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

internal fun clock(ms: Long, zone: ZoneId): String = Instant.ofEpochMilli(ms).atZone(zone).format(clockFormat)

internal fun dayOf(ms: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

internal fun LocalDate.show(pattern: String): String = format(DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH))

/** One day of a chart, in words. */
internal fun dayText(date: LocalDate, year: Boolean = false): String = date.show(if (year) "d MMM yyyy" else "EEE d MMM")

internal fun List<Double>.meanOrNull(): Double? = if (isEmpty()) null else average()

/** Total length of [gaps] inside a range. */
internal fun missingMs(gaps: List<RecordingGap>, startMs: Long, endMs: Long): Long =
    gaps.sumOf { (minOf(it.endMs, endMs) - maxOf(it.startMs, startMs)).coerceAtLeast(0) }

internal const val PARTIAL_NIGHT_MS = 30 * MINUTE

internal fun isPartial(night: SleepSession, gaps: List<RecordingGap>) =
    missingMs(gaps, night.startMs, night.endMs) >= PARTIAL_NIGHT_MS

/** How far a hole may be from the night. Falling asleep again after one takes a while to show. */
private const val HOLE_REACH_MS = 20 * MINUTE
/** Longer, and the other side is another night, as with a band worn only at night. */
private const val LONGEST_HOLE_MS = 6 * 60 * MINUTE
private const val HOLE_SIDE_MS = 30 * MINUTE
private const val HOLE_SIDE_MINUTES = 10
private const val CALM_BPM = 5

/**
 * Holes just before or after [night] with a heart rate as low as in it on their other side, because then
 * only one part of the night was found. Putting the band on at bedtime is no such hole.
 *
 * @param samples from the evening before on
 */
internal fun holesAround(night: SleepSession, gaps: List<RecordingGap>, samples: List<HeartSample>): List<RecordingGap> {
    fun median(from: Long, to: Long): Int? = samples.filter { it.timeMs in from until to }
        .takeIf { l -> l.distinctBy { it.timeMs / MINUTE }.size >= HOLE_SIDE_MINUTES }?.map { it.bpm }?.sorted()?.let { it[it.size / 2] }
    val near = gaps.filter { it.endMs - it.startMs in PARTIAL_NIGHT_MS..LONGEST_HOLE_MS }
    if (near.isEmpty()) return emptyList()
    val calm = (median(night.startMs, night.endMs) ?: return emptyList()) + CALM_BPM
    return near.filter { g ->
        val beyond = when {
            g.endMs in night.startMs - HOLE_REACH_MS..night.startMs + HOLE_REACH_MS -> median(g.startMs - HOLE_SIDE_MS, g.startMs)
            g.startMs in night.endMs - HOLE_REACH_MS..night.endMs + HOLE_REACH_MS -> median(g.endMs, g.endMs + HOLE_SIDE_MS)
            else -> null
        }
        beyond != null && beyond <= calm
    }
}

/** [at] is 0..1 across the range. */
internal data class HeartPoint(val at: Float, val bpm: Float)

/** At most [max] slots and none shorter than a minute, so a slow band does not turn a line into dots. */
internal fun slots(startMs: Long, endMs: Long, max: Int): Int = ((endMs - startMs) / MINUTE).coerceIn(1, max.toLong()).toInt()

/**
 * Averages samples into [buckets] equal slots and splits them into runs wherever a slot is empty,
 * so a chart breaks at missing data and never draws a line across it.
 */
internal fun heartRuns(samples: List<HeartSample>, startMs: Long, endMs: Long, buckets: Int): List<List<HeartPoint>> {
    if (endMs <= startMs || buckets <= 0) return emptyList()
    val sum = LongArray(buckets)
    val count = IntArray(buckets)
    for (s in samples) {
        if (s.timeMs < startMs || s.timeMs >= endMs) continue
        val i = ((s.timeMs - startMs) * buckets / (endMs - startMs)).toInt()
        sum[i] += s.bpm.toLong()
        count[i]++
    }
    val runs = mutableListOf<MutableList<HeartPoint>>()
    var open = false
    for (i in 0 until buckets) {
        if (count[i] == 0) {
            open = false
            continue
        }
        if (!open) runs += mutableListOf<HeartPoint>()
        open = true
        runs.last() += HeartPoint((i + 0.5f) / buckets, sum[i].toFloat() / count[i])
    }
    return runs
}

internal data class Headline(val title: String, val detail: String)

/** Plain statements of what was measured. Advice is left to the coach. */
internal fun headline(day: DayData, history: List<DailyMetrics>, zone: ZoneId): Headline {
    val night = day.night
    val partial = night != null && day.partial
    val workout = when (day.workouts.size) {
        0 -> null
        1 -> "worked out"
        else -> "did ${day.workouts.size} workouts"
    }
    val today = day.isToday
    val title = when {
        partial -> if (today) "Part of last night is missing." else "Part of this night is missing."
        night != null -> {
            val asleep = night.asleepMs
            when {
                asleep == null -> "Your night lasted ${duration(night.inBedMs)}." + if (workout == null) "" else " You $workout."
                workout == null -> "You slept ${duration(asleep)}."
                else -> "You slept ${duration(asleep)} and $workout."
            }
        }
        workout != null -> "You $workout${if (today) " today" else ""}."
        day.samples.isNotEmpty() -> if (today) "Your band is recording." else "No night was recorded."
        else -> if (today) "Nothing recorded yet today." else "Nothing was recorded."
    }
    val resting = day.metrics?.restingHr
    val usual = history.mapNotNull { it.restingHr }.takeIf { it.size >= 3 }?.average()
    val detail = when {
        partial -> {
            val hole = (day.holesAround.map { it.startMs to it.endMs } + day.gaps
                .mapNotNull { g ->
                    val a = maxOf(g.startMs, night.startMs)
                    val b = minOf(g.endMs, night.endMs)
                    if (b > a) a to b else null
                })
                .maxBy { it.second - it.first }
            "The band was not connected from ${clock(hole.first, zone)} to ${clock(hole.second, zone)}" +
                if (day.recovery == null) ". Recovery is not scored." else "."
        }
        resting != null && usual != null -> {
            val diff = resting.roundToInt() - usual.roundToInt()
            "Resting heart rate is ${resting.roundToInt()}, " + when {
                diff == 0 -> "right at your average."
                diff > 0 -> "$diff above your average."
                else -> "${-diff} below your average."
            }
        }
        resting != null -> "Resting heart rate is ${resting.roundToInt()}. Your average needs a few more nights."
        day.samples.isNotEmpty() -> "Sleep shows up after a night with the band on and the phone nearby."
        else -> "Keep the band on and the phone nearby to record."
    }
    return Headline(title, detail)
}

internal const val RECOVERY_NIGHTS = 7

internal fun UserProfile.canScoreStrain() = maxHr != null || birthYear != null

/** Short reasons for an empty value, in the order the person can act on them. */
internal fun strainReason(profile: UserProfile?, nights: Int): String = when {
    profile == null -> "Not measured"
    !profile.canScoreStrain() -> "Needs your birth year"
    nights == 0 -> "Needs one night"
    else -> "Not measured"
}

internal fun recoveryReason(nights: Int): String =
    if (nights < RECOVERY_NIGHTS) "$nights of $RECOVERY_NIGHTS nights" else if (nights == RECOVERY_NIGHTS) "Starts tomorrow" else "Not measured"

internal val JournalKind.label: String
    get() = name.lowercase(Locale.ROOT).replaceFirstChar { it.uppercase(Locale.ROOT) }

internal fun journalValue(entry: JournalEntry): String = when (entry.kind) {
    JournalKind.FOCUS, JournalKind.MOOD, JournalKind.ENERGY, JournalKind.STRESS, JournalKind.SORENESS ->
        "${entry.value.roundToInt()} of 5"
    JournalKind.CAFFEINE -> "${entry.value.roundToInt()} mg"
    JournalKind.ALCOHOL -> {
        val n = if (entry.value % 1.0 == 0.0) entry.value.toInt().toString() else decimal(entry.value)
        if (entry.value == 1.0) "$n drink" else "$n drinks"
    }
    JournalKind.MEAL, JournalKind.ILLNESS, JournalKind.NOTE -> entry.note.orEmpty()
}
