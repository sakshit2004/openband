package com.openband.app.metrics

import com.openband.app.model.HeartSample
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Breaths per minute during sleep. The heart speeds up a little on each breath in, so the beat
 * intervals carry the rhythm. Some people show it only faintly, and then there is no answer.
 *
 * A wave of each possible rate is fitted to every half minute, and the fits are added up over the
 * night. Checked on 20 people lying awake for two hours with a breathing belt (PhysioNet Fantasia):
 * it answered for 8 of them, at worst 1.2 breaths off, and for 3 with a third of the beats missing.
 * Every interval keeps the time it was measured at, so holes stay holes: nothing is filled in.
 */
object Breathing {
    internal class Estimate(val perMinute: Double, val clarity: Double, val pieces: Int)

    fun night(samples: List<HeartSample>): Double? =
        estimate(clean(samples))?.takeIf { it.pieces >= MIN_PIECES && it.clarity >= MIN_CLARITY }?.perMinute

    internal fun estimate(samples: List<HeartSample>): Estimate? {
        val times = ArrayList<Double>()
        val values = ArrayList<Double>()
        for (run in Hrv.runs(samples)) {
            val ok = Hrv.accepted(run)
            // Within a run the intervals place the beats exactly. Arrival times only anchor the run.
            val at = DoubleArray(run.size)
            var t = 0.0
            for (i in run.indices) {
                t += run[i].rr
                at[i] = t
            }
            val anchor = run.indices.sumOf { run[it].sampleMs - samples.first().timeMs - at[it] } / run.size
            for (i in run.indices) if (ok[i]) {
                times += (anchor + at[i] - run[i].rr / 2.0) / 1000
                values += run[i].rr.toDouble()
            }
        }
        if (times.isEmpty()) return null
        val x = DoubleArray(times.size) { i ->
            var sum = 0.0
            var n = 0
            var j = i
            while (j >= 0 && times[i] - times[j] <= TREND_S) sum += values[j--].also { n++ }
            j = i + 1
            while (j < times.size && times[j] - times[i] <= TREND_S) sum += values[j++].also { n++ }
            values[i] - sum / n
        }
        // Breathing faster than half the heart rate can't be told apart from slower breathing.
        val fastest = minOf(MAX_RATE, 0.5 * 60_000 / median(values) - 1)
        val rates = generateSequence(MIN_RATE) { it + STEP }.takeWhile { it <= fastest }.toList()
        if (rates.size < 20) return null
        val fits = DoubleArray(rates.size)
        var pieces = 0
        var from = 0
        while (from < x.size) {
            var to = from
            while (to < x.size && times[to] - times[from] < PIECE_S) to++
            if (to - from >= MIN_PIECE_BEATS) {
                var total = 0.0
                for (i in from until to) total += x[i] * x[i]
                if (total > 0) {
                    pieces++
                    for (r in rates.indices) fits[r] += explained(times, x, from, to, 2 * PI * rates[r] / 60) / total
                }
            }
            from = to
        }
        if (pieces == 0) return null
        // Slow changes push the low rates up, so breathing is a hump on a slope: take the peak that
        // stands out most from the dips on both sides of it. One at the edge is no peak.
        var best = -1
        var most = 0.0
        for (i in 1 until fits.lastIndex) {
            if (fits[i] < fits[i - 1] || fits[i] < fits[i + 1]) continue
            val rise = fits[i] - maxOf(dip(fits, i, -1), dip(fits, i, 1))
            if (rise > most) {
                most = rise
                best = i
            }
        }
        return if (best < 0) null else Estimate(rates[best], most / pieces, pieces)
    }

    /** Lowest value from [peak] in direction [step], as far as the first value above the peak. */
    private fun dip(v: DoubleArray, peak: Int, step: Int): Double {
        var low = v[peak]
        var i = peak + step
        while (i in v.indices && v[i] <= v[peak]) {
            low = minOf(low, v[i])
            i += step
        }
        return low
    }

    /** Sum of squares in [from] until [to] explained by the best sine of angular speed [w]. */
    private fun explained(t: List<Double>, x: DoubleArray, from: Int, to: Int, w: Double): Double {
        var cc = 0.0
        var ss = 0.0
        var cs = 0.0
        var xc = 0.0
        var xs = 0.0
        for (i in from until to) {
            val c = cos(w * t[i])
            val s = sin(w * t[i])
            cc += c * c
            ss += s * s
            cs += c * s
            xc += x[i] * c
            xs += x[i] * s
        }
        val det = cc * ss - cs * cs
        if (abs(det) < 1e-6) return 0.0
        return (xc * xc * ss - 2 * xc * xs * cs + xs * xs * cc) / det
    }

    private const val PIECE_S = 30.0
    private const val MIN_PIECE_BEATS = 10
    private const val TREND_S = 8.0
    private const val MIN_RATE = 7.0
    private const val MAX_RATE = 26.0
    private const val STEP = 0.25
    internal const val MIN_PIECES = 120
    internal const val MIN_CLARITY = 0.06
}
