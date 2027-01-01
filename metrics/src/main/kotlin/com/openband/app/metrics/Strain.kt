package com.openband.app.metrics

import com.openband.app.model.HeartSample
import com.openband.app.model.LoggedWorkout
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt

/** Heart rate limits of the person: resting and maximum, in bpm. */
data class HeartRange(val resting: Double, val max: Double) {
    init {
        require(max - resting >= MIN_SPAN) { "Implausible heart range: $resting..$max" }
    }

    /** 0 at rest, 1 at maximum. */
    fun reserve(bpm: Double): Double = ((bpm - resting) / (max - resting)).coerceIn(0.0, 1.0)

    companion object {
        const val MIN_SPAN = 40.0
    }
}

data class WorkoutSpan(
    val startMs: Long,
    val endMs: Long,
    val avgBpm: Double,
    val maxBpm: Int,
    val load: Double,
    val strain: Double,
    val kcal: Double,
)

/** Cardio load (Banister TRIMP) and the 0..21 strain scale built on it. */
class StrainModel(private val c: Calibration = Calibration()) {

    fun strain(load: Double): Double =
        (c.strainScale * ln(1 + load / c.strainKnee)).coerceIn(0.0, 21.0)

    /** The load behind a strain. Days can be added up in load, not in strain, which flattens out. */
    fun loadOf(strain: Double): Double = c.strainKnee * (exp(strain / c.strainScale) - 1)

    fun load(minutes: Double, reserve: Double): Double =
        minutes * reserve * 0.64 * exp(1.92 * reserve)

    /** Scores a known start and end, such as a workout the user started. Null if nothing was measured. */
    fun score(samples: List<HeartSample>, startMs: Long, endMs: Long, range: HeartRange): WorkoutSpan? {
        val s = clean(samples).between(startMs, endMs)
        val ms = measuredMs(s)
        if (ms < MINUTE) return null
        var sum = 0.0
        s.forEachHeld { x, hold -> sum += x.bpm.toDouble() * hold }
        val avg = sum / ms
        // Only measured minutes count, so a dropped connection lowers strain and never invents it.
        val minutes = ms / 60_000.0
        val load = load(minutes, range.reserve(avg))
        val kcal = minutes * (c.kcalPerBeat * avg + c.kcalPerMinute) + c.kcalIntercept
        return WorkoutSpan(startMs, endMs, avg, s.maxOf { it.bpm }, load, strain(load), kcal.coerceAtLeast(0.0))
    }

    /**
     * Finds stretches of at least ten minutes with a raised heart rate, allowing three-minute dips.
     * It has no motion data, so stress, heat or illness can look like a light workout.
     */
    fun detect(samples: List<HeartSample>, range: HeartRange): List<WorkoutSpan> {
        val s = clean(samples)
        val active = bins(s, MINUTE).filter { range.reserve(it.bpm) >= c.activeReserve }
        val out = ArrayList<WorkoutSpan>()
        var from = 0
        for (i in active.indices) {
            val ends = i == active.lastIndex || active[i + 1].startMs - active[i].startMs > MAX_DIP_MS + MINUTE
            if (!ends) continue
            val start = active[from].startMs
            val end = active[i].startMs + MINUTE
            if (end - start >= MIN_WORKOUT_MS) score(s, start, end, range)?.let(out::add)
            from = i + 1
        }
        return out
    }

    /**
     * Largest fall in heart rate over one minute, starting in the last five minutes of the workout.
     * The end found by [detect] comes after the heart has already slowed, so the moment the person
     * stopped has to be searched for. A gentle cool-down gives a smaller figure than a sudden stop.
     * Null after a light effort, or when that minute was not recorded.
     */
    fun dropInFirstMinute(samples: List<HeartSample>, workout: WorkoutSpan, range: HeartRange): Int? {
        val s = clean(samples).between(workout.endMs - 5 * MINUTE, workout.endMs + MINUTE + 5_000)
        var best = 0.0
        for (x in s) {
            val t = x.timeMs
            if (t < workout.startMs || t >= workout.endMs) continue
            val minute = s.between(t, t + MINUTE)
            if (measuredMs(minute) < 50_000L) continue
            val from = s.between(t - 2_000, t + 3_000).map { it.bpm }.average()
            if (range.reserve(from) < 0.5) continue
            val after = s.between(t + MINUTE - 2_000, t + MINUTE + 3_000)
            if (after.isNotEmpty()) best = maxOf(best, from - after.map { it.bpm }.average())
        }
        return best.roundToInt().takeIf { it > 0 }
    }

    /**
     * The person's own workouts, plus the detected ones that touch none of them. A running one has no
     * end yet and a dismissed one is no workout, but both keep detected ones away. One that was never
     * stopped does so for twelve hours.
     */
    fun workouts(samples: List<HeartSample>, range: HeartRange, logged: List<LoggedWorkout>): List<Pair<WorkoutSpan, LoggedWorkout?>> {
        val own = logged.filter { !it.dismissed }.mapNotNull { l ->
            l.endMs?.let { end -> score(samples, l.startMs, end, range) }?.let { it to l }
        }
        val found = detect(samples, range).filter { d ->
            logged.none { it.startMs < d.endMs && (it.endMs ?: (it.startMs + FORGOTTEN_AFTER_MS)) > d.startMs }
        }.map { it to null }
        return (own + found).sortedBy { it.first.startMs }
    }

    /** Whole workouts, plus any other time spent above the active threshold. */
    fun dayLoad(samples: List<HeartSample>, workouts: List<WorkoutSpan>, range: HeartRange): Double {
        var other = 0.0
        val s = clean(samples)
        for (b in bins(s, MINUTE)) {
            val mid = b.startMs + MINUTE / 2
            if (workouts.any { mid >= it.startMs && mid < it.endMs }) continue
            other += activeLoad(b, range)
        }
        var until = Long.MIN_VALUE
        for (w in workouts.sortedBy { it.startMs }) {
            // Two workouts entered over each other count their shared time once.
            if (w.startMs >= until) other += w.load
            else if (w.endMs > until) other += score(s, until, w.endMs, range)?.load ?: 0.0
            until = maxOf(until, w.endMs)
        }
        return other
    }

    /** Load of one minute outside a workout. */
    internal fun activeLoad(minute: Bin, range: HeartRange): Double =
        range.reserve(minute.bpm).let { if (it >= c.activeReserve) load(minute.measured, it) else 0.0 }

    private companion object {
        const val MIN_WORKOUT_MS = 10 * MINUTE
        const val FORGOTTEN_AFTER_MS = 12 * 60 * MINUTE
        const val MAX_DIP_MS = 3 * MINUTE
    }
}
