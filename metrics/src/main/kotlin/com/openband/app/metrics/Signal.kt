package com.openband.app.metrics

import com.openband.app.model.HeartSample
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sqrt

internal const val MINUTE = 60_000L

/** One sample stands for the time until the next one, but never for longer than this. */
internal const val MAX_HOLD_MS = 5_000L

internal val BPM_RANGE = 25..230

/** Sorted, de-duplicated by time, with impossible heart rates removed. */
internal fun clean(samples: List<HeartSample>): List<HeartSample> {
    val valid = samples.filter { it.bpm in BPM_RANGE }
    val sorted = if (valid.zipWithNext().all { (a, b) -> a.timeMs < b.timeMs }) valid
    else valid.sortedBy { it.timeMs }.distinctBy { it.timeMs }
    return sorted
}

/** Calls [use] with each sample and the milliseconds it accounts for. */
internal inline fun List<HeartSample>.forEachHeld(use: (HeartSample, Long) -> Unit) {
    for (i in indices) {
        val hold = if (i + 1 < size) this[i + 1].timeMs - this[i].timeMs else 1_000L
        use(this[i], hold.coerceIn(0L, MAX_HOLD_MS))
    }
}

internal fun measuredMs(samples: List<HeartSample>): Long {
    var total = 0L
    samples.forEachHeld { _, ms -> total += ms }
    return total
}

/** Samples with start <= time < end. Expects a sorted list; does not copy. */
internal fun List<HeartSample>.between(start: Long, end: Long): List<HeartSample> {
    if (end <= start) return emptyList()
    return subList(lowerBound(start), lowerBound(end))
}

private fun List<HeartSample>.lowerBound(time: Long): Int {
    var lo = 0
    var hi = size
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (this[mid].timeMs < time) lo = mid + 1 else hi = mid
    }
    return lo
}

/** Average heart rate of one stretch of time, with the share of it that was measured. */
internal data class Bin(val startMs: Long, val bpm: Double, val measured: Double)

/** Bins of [widthMs], counted from [origin]. Bins less than a third measured are left out. */
internal fun bins(samples: List<HeartSample>, widthMs: Long, origin: Long = 0L): List<Bin> {
    val out = ArrayList<Bin>()
    var key = Long.MIN_VALUE
    var ms = 0L
    var sum = 0.0
    fun flush() {
        val share = ms.toDouble() / widthMs
        if (ms > 0 && share >= 1.0 / 3) out += Bin(origin + key * widthMs, sum / ms, share.coerceAtMost(1.0))
        ms = 0L
        sum = 0.0
    }
    samples.forEachHeld { s, hold ->
        val k = Math.floorDiv(s.timeMs - origin, widthMs)
        if (k != key) {
            flush()
            key = k
        }
        ms += hold
        sum += s.bpm.toDouble() * hold
    }
    flush()
    return out
}

internal fun median(values: List<Double>): Double = quantile(values, 0.5)

internal fun quantile(values: List<Double>, q: Double): Double {
    require(values.isNotEmpty())
    val s = values.sorted()
    val pos = (s.size - 1) * q
    val lo = floor(pos).toInt()
    val hi = minOf(lo + 1, s.lastIndex)
    return s[lo] + (s[hi] - s[lo]) * (pos - lo)
}

/** Sample standard deviation (divides by n - 1). */
internal fun stdDev(values: List<Double>): Double {
    require(values.size >= 2)
    val mean = values.average()
    return sqrt(values.sumOf { (it - mean) * (it - mean) } / (values.size - 1))
}

internal fun median(a: IntArray): Double {
    val s = a.sortedArray()
    val m = s.size / 2
    return if (s.size % 2 == 1) s[m].toDouble() else (s[m - 1] + s[m]) / 2.0
}

internal fun relativeDiff(a: Double, b: Double): Double = abs(a - b) / b
