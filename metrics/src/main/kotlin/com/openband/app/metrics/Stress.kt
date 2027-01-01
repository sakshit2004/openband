package com.openband.app.metrics

import com.openband.app.model.HeartSample
import com.openband.app.model.StressGap
import com.openband.app.model.StressPoint
import kotlin.math.ln

/** The person's usual overnight HRV and resting heart rate. */
data class Baseline(val hrvMs: Double, val restingHr: Double)

/**
 * Our own 0..3 index, not fitted to any reference: half from heart rate above resting, half from
 * HRV below the usual night. Useful for comparing moments with each other, not a clinical reading.
 */
object Stress {
    /** Above this many bpm over resting the person is probably moving, so stress can't be read. */
    private const val ACTIVE_BPM = 40.0

    /** Null without two measured minutes and enough clean beats, or while the person is active. */
    fun window(samples: List<HeartSample>, usual: Baseline): Double? {
        val s = clean(samples)
        if (measuredMs(s) < 2 * MINUTE) return null
        val heart = ((meanBpm(s) - usual.restingHr) / ACTIVE_BPM).coerceAtLeast(0.0)
        if (heart >= 1) return null
        val hrv = Hrv.rmssd(s) ?: return null
        val beats = (ln(usual.hrvMs / hrv) / ln(3.0)).coerceIn(0.0, 1.0)
        return 3 * (0.5 * heart + 0.5 * beats)
    }

    /** Average of the readable five-minute windows. Null with under an hour of them. */
    fun average(samples: List<HeartSample>, usual: Baseline): Double? {
        val s = clean(samples)
        if (s.isEmpty()) return null
        val values = ArrayList<Double>()
        var start = s.first().timeMs
        while (start <= s.last().timeMs) {
            window(s.between(start, start + Hrv.WINDOW_MS), usual)?.let(values::add)
            start += Hrv.WINDOW_MS
        }
        return if (values.size >= 12) values.average() else null
    }

    /**
     * The day in steps of [STEP_MS] on the clock, from the first sample to the last. A step's level comes
     * from the five-minute parts of it that could be read.
     */
    fun timeline(
        samples: List<HeartSample>,
        usual: Baseline?,
        asleep: List<Pair<Long, Long>>,
        active: List<Pair<Long, Long>>,
    ): List<StressPoint> {
        val s = clean(samples)
        if (s.isEmpty()) return emptyList()
        val first = Math.floorDiv(s.first().timeMs, STEP_MS) * STEP_MS
        return (first..s.last().timeMs step STEP_MS).map { from ->
            val to = from + STEP_MS
            if (usual == null) return@map StressPoint(from, to, null, StressGap.NO_BASELINE)
            val parts = (from until to step Hrv.WINDOW_MS).map { start ->
                val end = start + Hrv.WINDOW_MS
                val part = s.between(start, end)
                when {
                    asleep.any { (a, b) -> a < end && b > start } -> null to StressGap.ASLEEP
                    active.any { (a, b) -> a < end && b > start } -> null to StressGap.ACTIVE
                    else -> window(part, usual).let { it to if (it == null) gap(part, usual) else null }
                }
            }
            val levels = parts.mapNotNull { it.first }
            if (levels.isNotEmpty()) StressPoint(from, to, levels.average())
            else StressPoint(from, to, null, parts.groupingBy { it.second }.eachCount().maxBy { it.value }.key)
        }
    }

    /** Why [window] gave nothing. */
    private fun gap(part: List<HeartSample>, usual: Baseline): StressGap =
        if (measuredMs(part) >= 2 * MINUTE && meanBpm(part) - usual.restingHr >= ACTIVE_BPM) StressGap.ACTIVE
        else StressGap.NOT_MEASURED

    private fun meanBpm(samples: List<HeartSample>): Double {
        var sum = 0.0
        samples.forEachHeld { x, hold -> sum += x.bpm.toDouble() * hold }
        return sum / measuredMs(samples)
    }

    const val STEP_MS = 15 * MINUTE
}
