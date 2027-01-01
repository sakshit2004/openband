package com.openband.app.metrics

import com.openband.app.model.HeartSample
import kotlin.math.abs

/**
 * The first rule for finding sleep, from heart rate alone, kept exactly as it was for nights without
 * phone data. On public lab nights it is less accurate than [SleepModel], but it fit
 * the first night recorded with a band well, and a night must not change when it is scored again.
 */
internal object CalmSleep {

    /**
     * Longest stretch of at least three hours with a low heart rate. "Low" comes from the day/night
     * contrast in the recording or, when only the night was recorded, from [usualResting].
     */
    fun detect(samples: List<HeartSample>, usualResting: Double? = null): SleepSpan? {
        val s = clean(samples)
        val raw = bins(s, SleepModel.BIN_MS)
        if (raw.size < SleepModel.MIN_SLEEP_MS / SleepModel.BIN_MS) return null
        val smooth = raw.mapIndexed { i, b ->
            val near = raw.subList(maxOf(0, i - 1), minOf(raw.size, i + 2))
                .filter { abs(it.startMs - b.startMs) <= SleepModel.BIN_MS }
            b.copy(bpm = median(near.map { it.bpm }))
        }
        val low = quantile(smooth.map { it.bpm }, 0.10)
        val high = quantile(smooth.map { it.bpm }, 0.90)
        val contrast = high - low
        val limit = when {
            contrast >= MIN_CONTRAST -> low + 0.40 * contrast
            usualResting != null -> usualResting + 10
            else -> return null
        }.let { if (usualResting != null) it.coerceIn(usualResting + 6, usualResting + 16) else it }

        val calm = smooth.filter { it.bpm <= limit }
        var best: Pair<Long, Long>? = null
        var from = 0
        for (i in calm.indices) {
            val ends = i == calm.lastIndex || calm[i + 1].startMs - calm[i].startMs > SleepModel.MAX_BREAK_MS + SleepModel.BIN_MS
            if (!ends) continue
            val span = calm[from].startMs to calm[i].startMs + SleepModel.BIN_MS
            if (best == null || span.second - span.first > best.second - best.first) best = span
            from = i + 1
        }
        val (start, end) = best ?: return null
        if (end - start < SleepModel.MIN_SLEEP_MS) return null

        val share = measuredMs(s.between(start, end)).toDouble() / (end - start)
        if (share < 0.5) return null
        val awake = ArrayList<AwakeSpan>()
        for (b in smooth) {
            if (b.startMs < start || b.startMs >= end || b.bpm <= limit) continue
            val last = awake.lastOrNull()
            if (last != null && last.endMs == b.startMs) awake[awake.lastIndex] = last.copy(endMs = b.startMs + SleepModel.BIN_MS)
            else awake += AwakeSpan(b.startMs, b.startMs + SleepModel.BIN_MS)
        }
        // Heart rate alone never earns full confidence.
        var confidence = 0.7 * share.coerceAtMost(1.0) * (contrast / 25).coerceIn(0.5, 1.0)
        // With no recording just before or after, the real bedtime or wake time is unknown.
        if (s.between(start - SleepModel.EDGE_MS, start).isEmpty()) confidence *= 0.8
        if (s.between(end, end + SleepModel.EDGE_MS).isEmpty()) confidence *= 0.8
        return SleepSpan(start, end, awake, confidence)
    }

    private const val MIN_CONTRAST = 12.0
}
