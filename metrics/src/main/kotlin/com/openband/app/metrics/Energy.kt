package com.openband.app.metrics

import com.openband.app.model.EnergyPoint
import com.openband.app.model.HeartSample
import kotlin.math.exp

/**
 * Energy left through the day, 0..100. Our own index, not fitted or tested against how people feel.
 * It starts from the morning's recovery and falls with hours awake, effort and stress; a nap gives
 * some back. Its use is the shape of the day, not the number.
 */
internal class EnergyModel(private val strain: StrainModel) {

    /**
     * Steps of 15 minutes from [wokeMs] to the last sample. A step without heart rate is null, and once
     * more than an hour and a half is missing so is the rest, because effort may have gone unseen.
     */
    fun day(
        samples: List<HeartSample>,
        wokeMs: Long,
        recovery: Double,
        range: HeartRange,
        usual: Baseline,
        naps: List<Pair<Long, Long>>,
    ): List<EnergyPoint> {
        val s = clean(samples).filter { it.timeMs >= wokeMs }
        if (s.isEmpty()) return emptyList()
        // Even a poor morning isn't empty, and only a perfect one is full.
        val start = 40 + 0.6 * recovery
        var energy = start
        var missing = 0
        val stress = Stress.timeline(s, usual, naps, emptyList()).associate { it.startMs to it.level }
        val first = Math.floorDiv(wokeMs, STEP) * STEP
        return (first..s.last().timeMs step STEP).map { from ->
            val part = s.between(from, from + STEP)
            val due = minOf(from + STEP, s.last().timeMs) - maxOf(from, wokeMs)
            val measured = measuredMs(part) * 2 >= due
            if (!measured) missing++
            if (naps.any { (a, b) -> a < from + STEP / 2 && b > from + STEP / 2 }) {
                energy += (start - energy) * NAP_PER_STEP
            } else {
                val load = bins(part, MINUTE).sumOf { strain.activeLoad(it, range) }
                val tension = (stress[from] ?: 0.0) / 3
                energy *= exp(-AWAKE_PER_STEP * (1 + tension) - load / LOAD_SCALE)
            }
            EnergyPoint(from, from + STEP, energy.takeIf { measured && missing <= MAX_MISSING })
        }
    }

    private companion object {
        const val STEP = Stress.STEP_MS
        /** A quiet day of 16 hours halves the energy. */
        const val AWAKE_PER_STEP = 0.693 / 64
        /** A hard workout, a load of about 100, takes nearly half. */
        const val LOAD_SCALE = 160.0
        const val NAP_PER_STEP = 0.06
        const val MAX_MISSING = 6
    }
}
