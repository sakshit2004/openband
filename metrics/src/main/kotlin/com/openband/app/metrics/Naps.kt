package com.openband.app.metrics

import com.openband.app.model.HeartSample

/**
 * Short sleeps by day. Resting quietly looks almost the same to a heart rate sensor, so this asks for
 * much more than the night does and misses many naps: at least 45 minutes close to the usual resting
 * heart rate, with the phone known to be untouched.
 */
internal object Naps {

    /** [free] are the times to look in. Without [usualResting] or [phoneKnown] there is nothing to go by. */
    fun find(
        samples: List<HeartSample>,
        free: List<Pair<Long, Long>>,
        usualResting: Double?,
        phoneKnown: Boolean,
        phone: List<PhoneUse>,
    ): List<SleepSpan> {
        if (usualResting == null || !phoneKnown) return emptyList()
        return free.flatMap { (from, to) ->
            val calm = bins(samples.between(from, to), SleepModel.BIN_MS).filter { b ->
                b.bpm <= usualResting + CALM_ABOVE && phone.none { it.startMs < b.startMs + SleepModel.BIN_MS && it.endMs > b.startMs }
            }
            val out = ArrayList<SleepSpan>()
            var first = 0
            for (i in calm.indices) {
                if (i < calm.lastIndex && calm[i + 1].startMs - calm[i].startMs == SleepModel.BIN_MS) continue
                val start = calm[first].startMs
                val end = calm[i].startMs + SleepModel.BIN_MS
                first = i + 1
                if (end - start in MIN_MS..MAX_MS) out += SleepSpan(start, end, emptyList(), CONFIDENCE)
            }
            out
        }
    }

    private const val CALM_ABOVE = 4.0
    private const val MIN_MS = 45 * MINUTE
    private const val MAX_MS = 240 * MINUTE
    private const val CONFIDENCE = 0.3
}
