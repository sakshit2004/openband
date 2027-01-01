package com.openband.app.metrics

import com.openband.app.model.HeartSample
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Splits a night into awake and asleep minutes. Awake, the heart is a little faster than in the
 * surrounding hours and its rate moves around more from one moment to the next.
 *
 * Fitted on 31 public lab-scored nights of healthy adults, measured with another device (PhysioNet
 * sleep-accel). It finds about half of the awake minutes there, so time awake reads low.
 */
internal object AwakeMinutes {
    private const val RISE_BPM = 8.0
    private const val RISE_MINUTES = 10

    /** One entry per whole minute from [start], true when awake. [bedtimeKnown] expects some time to fall asleep. */
    fun find(samples: List<HeartSample>, start: Long, end: Long, bedtimeKnown: Boolean): BooleanArray {
        val n = ((end - start) / MINUTE).toInt()
        if (n <= 0) return BooleanArray(0)
        val pieces = Array(n) { DoubleArray(12) { Double.NaN } }
        val bpm = DoubleArray(n) { Double.NaN }
        for (b in bins(samples.between(start, start + n * MINUTE), 5_000L, start)) {
            val piece = ((b.startMs - start) / 5_000L).toInt()
            pieces[piece / 12][piece % 12] = b.bpm
        }
        for (i in 0 until n) pieces[i].filterNot(Double::isNaN).let { if (it.size >= 4) bpm[i] = it.average() }

        val swing = DoubleArray(n) { i ->
            val v = (maxOf(0, i - 2)..minOf(n - 1, i + 2)).flatMap { m -> pieces[m].filterNot(Double::isNaN) }
            if (v.size < 20) Double.NaN else v.average().let { mean -> sqrt(v.sumOf { (it - mean) * (it - mean) } / v.size) }
        }
        val evidence = DoubleArray(n) { i ->
            val near = bpm.known(i, 2)
            val around = bpm.known(i, 60)
            val swings = swing.known(i, 7)
            // Nothing measured says nothing, and the state before it carries on.
            if (bpm[i].isNaN() || swings.isEmpty()) return@DoubleArray 0.0
            val raised = median(near) - quantile(around, 0.25)
            val restless = ln(0.3 + median(swings))
            val early = if (bedtimeKnown) exp(-i / 20.0) else 0.0
            0.3 * (1.482 - 0.063 * raised - 0.7467 * restless - 7.5711 * early) + 0.3
        }
        val awake = likeliest(evidence)
        // A clear and lasting rise counts even when the heart is steady, as it is when lying awake.
        val high = BooleanArray(n) { i ->
            !bpm[i].isNaN() && median(bpm.known(i, 2)) > median(bpm.known(i, 90)) + RISE_BPM
        }
        var from = 0
        while (from < n) {
            var to = from
            while (to < n && high[to] == high[from]) to++
            if (high[from] && to - from >= RISE_MINUTES) awake.fill(true, from, to)
            from = to
        }
        return awake
    }

    private fun DoubleArray.known(i: Int, reach: Int): List<Double> =
        (maxOf(0, i - reach)..minOf(size - 1, i + reach)).map { this[it] }.filterNot(Double::isNaN)

    /** Viterbi over two states, so a single odd minute doesn't flip the answer. Positive evidence means asleep. */
    private fun likeliest(evidence: DoubleArray): BooleanArray {
        val stayAsleep = ln(0.98)
        val fallAwake = ln(0.02)
        val stayAwake = ln(0.90)
        val fallAsleep = ln(0.10)
        var awake = -evidence[0] / 2
        var asleep = -3 + evidence[0] / 2
        val awakeFromAsleep = BooleanArray(evidence.size)
        val asleepFromAwake = BooleanArray(evidence.size)
        for (i in 1 until evidence.size) {
            awakeFromAsleep[i] = asleep + fallAwake > awake + stayAwake
            asleepFromAwake[i] = awake + fallAsleep > asleep + stayAsleep
            val a = maxOf(asleep + fallAwake, awake + stayAwake) - evidence[i] / 2
            asleep = maxOf(awake + fallAsleep, asleep + stayAsleep) + evidence[i] / 2
            awake = a
        }
        val out = BooleanArray(evidence.size)
        var now = awake > asleep
        for (i in evidence.indices.reversed()) {
            out[i] = now
            now = if (now) !awakeFromAsleep[i] else asleepFromAwake[i]
        }
        return out
    }
}
