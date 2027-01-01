package com.openband.app.ui

import com.openband.app.model.HEART_ZONES
import com.openband.app.model.HeartZones
import com.openband.app.model.LoggedWorkout
import com.openband.app.model.StrengthStore
import com.openband.app.model.Workout
import com.openband.app.model.WorkoutLogStore
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.flow.first

/** Suggestions. The type is stored as free text, so any other name shows as it is. */
internal val activities = listOf("Running", "Walking", "Cycling", "Strength", "Football", "Racket sport", "Hiking", "Rowing", "Yoga", "Dancing", "Something else")

/** A workout as shown: what the person said, what was worked out from the heart rate, or both. */
internal data class WorkoutItem(val startMs: Long, val endMs: Long, val type: String?, val logged: LoggedWorkout?, val result: Workout?) {
    val durationMs: Long get() = endMs - startMs
}

/**
 * Joins results with the log. The log is newer than the results until the app has scored the day again, so a
 * result that no longer matches it is left out instead of being shown with old numbers.
 */
internal fun workoutItems(results: List<Workout>, log: List<LoggedWorkout>?): List<WorkoutItem> {
    if (log == null) return results.map { WorkoutItem(it.startMs, it.endMs, it.type, null, it) }
    val said = log.mapNotNull { l ->
        val end = l.endMs ?: return@mapNotNull null
        if (l.dismissed) return@mapNotNull null
        WorkoutItem(l.startMs, end, l.type, l, results.firstOrNull { it.loggedId == l.id && it.startMs == l.startMs && it.endMs == end })
    }
    val found = results.filter { r -> r.loggedId == null && log.none { overlaps(it, r.startMs, r.endMs) } }
        .map { WorkoutItem(it.startMs, it.endMs, it.type, null, it) }
    return (said + found).sortedBy { it.startMs }
}

/** Why a logged workout has no numbers. The app needs a moment to score one that just ended. */
internal fun unscoredText(item: WorkoutItem, day: DayData): String {
    val readings = day.samples.filter { it.timeMs in item.startMs until item.endMs }
    val minutes = readings.map { it.timeMs / MINUTE }.distinct().size
    return if (minutes * MINUTE * 2 < item.durationMs) "Strain is not measured, because too little heart rate was recorded in this time."
    else "Strain is not worked out yet."
}

/** After this long, a running workout was most likely never stopped. */
internal const val FORGOTTEN_MS = 4 * 60 * MINUTE

/** A running one covers no more than [FORGOTTEN_MS], so a forgotten one does not hide the workouts of later days. */
private fun overlaps(l: LoggedWorkout, startMs: Long, endMs: Long) = l.startMs < endMs && (l.endMs ?: (l.startMs + FORGOTTEN_MS)) > startMs

/** Saves the change. When the time moved away entirely, the old time is closed off, or the app would find it again. */
internal suspend fun WorkoutLogStore.change(item: WorkoutItem, type: String?, startMs: Long, endMs: Long) {
    val new = LoggedWorkout(startMs, endMs, type, id = item.logged?.id ?: 0)
    saveLoggedWorkout(new)
    // One that was still running had no old time of its own.
    if (item.logged != null && item.logged.endMs == null) return
    if (!overlaps(new, item.startMs, item.endMs)) saveLoggedWorkout(LoggedWorkout(item.startMs, item.endMs, dismissed = true))
}

/** Kept as dismissed rather than deleted, or the app would find it again. One still running is only deleted. Returns how to undo it. */
internal suspend fun WorkoutLogStore.dismiss(item: WorkoutItem, strength: StrengthStore? = null): suspend () -> Unit {
    val before = item.logged
    if (before != null && before.endMs == null) {
        // Its time runs up to now, which may be days that hold other workouts.
        val sets = strength?.setsOf(before.id)?.first().orEmpty()
        deleteLoggedWorkout(before.id)
        return {
            val id = saveLoggedWorkout(before.copy(id = 0))
            // The sets went with the workout.
            sets.forEach { strength?.saveSet(it.copy(workoutId = id, id = 0)) }
        }
    }
    val id = saveLoggedWorkout(LoggedWorkout(item.startMs, item.endMs, item.type, dismissed = true, id = before?.id ?: 0))
    return { if (before != null) saveLoggedWorkout(before) else deleteLoggedWorkout(id) }
}

internal fun HeartZones.text(zone: Int): String =
    if (zone == HEART_ZONES) "${fromBpm.last()} bpm and up" else "${fromBpm[zone - 1]} to ${fromBpm[zone] - 1} bpm"

/** Time spent in zones 1 to 5, below them, and without any heart rate. */
internal data class ZoneTime(val zoneMs: List<Long>, val belowMs: Long, val missingMs: Long)

internal fun zoneTime(zoneMs: List<Long>?, measuredMs: Long?, wholeMs: Long): ZoneTime? {
    if (zoneMs == null) return null
    // Without knowing how much was measured, nothing is said about the rest.
    if (measuredMs == null) return ZoneTime(zoneMs, 0, 0)
    return ZoneTime(zoneMs, (measuredMs - zoneMs.sum()).coerceAtLeast(0), (wholeMs - measuredMs).coerceAtLeast(0))
}

internal val zoneNames = listOf("Very light", "Light", "Moderate", "Hard", "Maximum")

/** Elapsed time as a running clock. */
internal fun elapsed(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s < 3600) "%d:%02d".format(Locale.ROOT, s / 60, s % 60) else "%d:%02d:%02d".format(Locale.ROOT, s / 3600, s / 60 % 60, s % 60)
}

/**
 * Turns two clock times into a range. The start stays on the day it had, and an end before the start
 * means the workout ran past midnight. null when it would be empty or end in the future.
 */
internal fun editedRange(originalStartMs: Long, start: LocalTime, end: LocalTime, nowMs: Long, zone: ZoneId): LongRange? {
    val day = Instant.ofEpochMilli(originalStartMs).atZone(zone).toLocalDate()
    if (start == end) return null
    val from = day.atTime(start).atZone(zone).toInstant().toEpochMilli()
    val to = (if (end < start) day.plusDays(1) else day).atTime(end).atZone(zone).toInstant().toEpochMilli()
    return if (to in (from + 1)..nowMs) from..to else null
}
