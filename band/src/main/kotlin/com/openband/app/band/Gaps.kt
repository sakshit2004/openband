package com.openband.app.band

import com.openband.app.model.RecordingGap

/** A silence longer than this counts as missing data. Shorter ones are ordinary Bluetooth jitter. */
internal const val GAP_AFTER_MS = 10_000L

/**
 * Finds the stretches of [fromMs, toMs) without samples. Gaps are worked out from the samples themselves,
 * so one caused by a crash or a flat phone battery shows up too.
 */
internal fun findGaps(sortedTimesMs: Sequence<Long>, fromMs: Long, toMs: Long): List<RecordingGap> {
    val gaps = mutableListOf<RecordingGap>()
    var previous = fromMs
    for (time in sortedTimesMs + toMs) {
        if (time - previous > GAP_AFTER_MS) gaps += RecordingGap(previous, time)
        previous = time
    }
    return gaps
}
