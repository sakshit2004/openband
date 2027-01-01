package com.openband.app.metrics

import com.openband.app.model.HeartSample
import com.openband.app.model.WakeTiming

/**
 * Says yes only when heart rate has stayed clearly above this night's own level for three minutes,
 * as it does when someone is awake or stirring. Short surges are normal in sleep and don't count.
 *
 * The limits are cautious ASSUMPTIONS, not fitted to recorded nights. Beat intervals are not used,
 * because they go missing too often to decide this.
 */
class HeartWakeTiming : WakeTiming {

    override fun isGoodMoment(samples: List<HeartSample>, nowMs: Long): Boolean {
        val s = clean(samples).between(nowMs - RECENT_MS - REFERENCE_MS, nowMs + 1)
        if (s.isEmpty() || nowMs - s.last().timeMs > MAX_AGE_MS) return false

        val recentFrom = nowMs - RECENT_MS
        val night = bins(s.between(recentFrom - REFERENCE_MS, recentFrom), MINUTE).map { it.bpm }
        if (night.size < MIN_REFERENCE_MINUTES) return false
        // The upper fifth covers the livelier parts of sleep and a slow rise towards morning.
        val limit = maxOf(median(night) + ABOVE_MEDIAN, quantile(night, 0.8) + ABOVE_LIVELY)

        return (0 until RECENT_MS / MINUTE).all { i ->
            val minute = s.between(recentFrom + i * MINUTE, recentFrom + (i + 1) * MINUTE)
            // The median ignores a few false readings; every minute has to pass by itself.
            measuredMs(minute) >= MIN_MINUTE_MS && median(minute.map { it.bpm.toDouble() }) >= limit
        }
    }

    private companion object {
        const val RECENT_MS = 3 * MINUTE
        const val REFERENCE_MS = 180 * MINUTE
        const val MIN_REFERENCE_MINUTES = 90
        const val MIN_MINUTE_MS = 40_000L
        const val MAX_AGE_MS = 15_000L
        const val ABOVE_MEDIAN = 8.0
        const val ABOVE_LIVELY = 4.0
    }
}
