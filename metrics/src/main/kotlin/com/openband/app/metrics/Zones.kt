package com.openband.app.metrics

import com.openband.app.model.HEART_ZONES
import com.openband.app.model.HeartSample
import com.openband.app.model.HeartZones
import kotlin.math.ceil

internal object Zones {
    /** Shares of heart rate reserve where each zone begins. Matches the zones in one person's exported workouts. */
    private val FROM = listOf(0.40, 0.60, 0.70, 0.80, 0.90)

    fun of(range: HeartRange, estimated: Boolean): HeartZones = HeartZones(
        FROM.map { ceil(range.resting + it * (range.max - range.resting) - 1e-9).toInt() }, range.max.toInt(), estimated,
    )

    /** Measured time in each zone. Expects clean samples. */
    fun time(samples: List<HeartSample>, zones: HeartZones): List<Long> {
        val out = LongArray(HEART_ZONES)
        samples.forEachHeld { s, hold -> zones.zoneOf(s.bpm)?.let { out[it - 1] += hold } }
        return out.toList()
    }
}
