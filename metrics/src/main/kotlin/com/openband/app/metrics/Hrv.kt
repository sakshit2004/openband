package com.openband.app.metrics

import com.openband.app.model.HeartSample
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** HRV (RMSSD, in ms) from beat intervals that have holes and false beats in them. */
object Hrv {
    /** Beat pairs needed before a five-minute window counts. About 300 beats arrive in a full one. */
    const val MIN_PAIRS = 60

    /** Pairs needed for a live reading, about a minute of clean beats. */
    const val MIN_LIVE_PAIRS = 40

    internal const val WINDOW_MS = 5 * MINUTE
    private const val MIN_NIGHT_WINDOWS = 3

    /** RMSSD over all samples, or null when there are too few clean, neighbouring beats. */
    fun rmssd(samples: List<HeartSample>, minPairs: Int = MIN_PAIRS): Double? {
        val diffs = cleanDiffs(clean(samples))
        if (diffs.size < minPairs) return null
        return sqrt(diffs.sumOf { it * it } / diffs.size)
    }

    /** Median of the five-minute windows, so a few restless ones don't decide the night. */
    fun night(samples: List<HeartSample>): Double? {
        val s = clean(samples)
        if (s.isEmpty()) return null
        val values = ArrayList<Double>()
        var start = s.first().timeMs
        while (start <= s.last().timeMs) {
            rmssd(s.between(start, start + WINDOW_MS))?.let(values::add)
            start += WINDOW_MS
        }
        return if (values.size >= MIN_NIGHT_WINDOWS) median(values) else null
    }

    internal fun cleanDiffs(samples: List<HeartSample>): List<Double> =
        runs(samples).flatMap { run ->
            val ok = accepted(run)
            (1 until run.size).mapNotNull { i ->
                if (ok[i] && ok[i - 1]) (run[i].rr - run[i - 1].rr).toDouble() else null
            }
        }

    /** [sampleMs] is when the reading holding the beat arrived. */
    internal class Beat(val rr: Int, val bpm: Int, val sampleMs: Long)

    /**
     * Splits beats where one went missing. Seconds without intervals are normal, because a slow
     * heart can go a second without a beat, so elapsed time is compared with the sum of the
     * intervals: a beat is reported at most about a second late, and any larger drift is a hole.
     */
    internal fun runs(samples: List<HeartSample>): List<List<Beat>> {
        val out = ArrayList<List<Beat>>()
        var run = ArrayList<Beat>()
        var last = 0L
        var drift = 0L
        var lowest = 0L
        var highest = 0L
        for (s in samples) {
            if (s.rrMs.isEmpty()) continue
            val step = s.timeMs - last - s.rrMs.sum()
            if (run.isNotEmpty()) {
                drift += step
                lowest = min(lowest, drift)
                highest = max(highest, drift)
            }
            if (run.isEmpty() || step > MAX_STEP_MS || highest - lowest > MAX_DRIFT_MS) {
                if (run.isNotEmpty()) out += run
                run = ArrayList()
                drift = 0L
                lowest = 0L
                highest = 0L
            }
            s.rrMs.forEach { run += Beat(it, s.bpm, s.timeMs) }
            last = s.timeMs
        }
        if (run.isNotEmpty()) out += run
        return out
    }

    internal fun accepted(run: List<Beat>): BooleanArray = BooleanArray(run.size) { i ->
        val b = run[i]
        if (b.rr !in 300..2000) return@BooleanArray false
        // Doubled and halved beats disagree with the heart rate the band reports itself.
        if (relativeDiff(b.rr.toDouble(), 60_000.0 / b.bpm) > MAX_FROM_BPM) return@BooleanArray false
        val around = IntArray(min(run.size, i + 4) - max(0, i - 3)) { run[max(0, i - 3) + it].rr }
        abs(b.rr - median(around)) <= MAX_FROM_NEIGHBOURS * median(around)
    }

    private const val MAX_STEP_MS = 1_000L
    private const val MAX_DRIFT_MS = 1_250L
    private const val MAX_FROM_BPM = 0.40
    private const val MAX_FROM_NEIGHBOURS = 0.25
}
