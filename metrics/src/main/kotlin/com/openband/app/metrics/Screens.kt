package com.openband.app.metrics

import com.openband.app.model.DailyMetrics
import com.openband.app.model.Measurement
import com.openband.app.model.MeasurementKind
import com.openband.app.model.RecordingGap
import com.openband.app.model.ScreenTime
import kotlin.math.roundToInt

internal object Screens {
    private const val BEFORE_MS = 120 * MINUTE
    /** More than this unknown after the last use seen could hide a later one. */
    private const val MAX_UNKNOWN_MS = 10 * MINUTE

    fun of(day: DailyMetrics, phone: List<Measurement>, gaps: List<RecordingGap>): ScreenTime? {
        val asleep = day.sleep?.startMs ?: return null
        val from = asleep - BEFORE_MS
        val changes = phone.filter { it.kind == MeasurementKind.PHONE_IN_USE && it.timeMs < asleep }.sortedBy { it.timeMs }
        if (changes.isEmpty()) return null
        // Nothing is known before the first change, nor in a gap.
        val known = without(maxOf(from, changes.first().timeMs), asleep, gaps)
        if (known.sumOf { (a, b) -> b - a } * 2 <= BEFORE_MS) return null
        val used = changes.indices.filter { changes[it].value >= 0.5 }.flatMap { i ->
            val until = changes.getOrNull(i + 1)?.timeMs ?: asleep
            known.mapNotNull { (a, b) -> (maxOf(a, changes[i].timeMs) to minOf(b, until)).takeIf { it.second > it.first } }
        }
        val last = used.maxOfOrNull { it.second }
        val unknownAfter = last?.let { asleep - it - known.sumOf { (a, b) -> (b - maxOf(a, last)).coerceAtLeast(0) } }
        return ScreenTime(
            day.date,
            minutes = (used.sumOf { (a, b) -> b - a } / 60_000.0).roundToInt(),
            lastUseToSleepMin = if (last == null || unknownAfter!! > MAX_UNKNOWN_MS) null else ((asleep - last) / 60_000.0).roundToInt(),
        )
    }

    /** What is left of [from] to [to] outside the gaps. */
    private fun without(from: Long, to: Long, gaps: List<RecordingGap>): List<Pair<Long, Long>> {
        val out = ArrayList<Pair<Long, Long>>()
        var at = from
        for (g in gaps.sortedBy { it.startMs }) {
            if (g.startMs > at) out += at to minOf(g.startMs, to)
            at = maxOf(at, g.endMs)
            if (at >= to) break
        }
        if (at < to) out += at to to
        return out.filter { it.second > it.first }
    }
}
