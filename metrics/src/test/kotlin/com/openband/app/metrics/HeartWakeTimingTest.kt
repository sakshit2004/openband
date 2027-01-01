package com.openband.app.metrics

import com.openband.app.metrics.Synthetic.without
import com.openband.app.model.HeartSample
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HeartWakeTimingTest {
    private val timing = HeartWakeTiming()
    private val now = 9 * 3_600_000L

    /** An evening, then sleep around 54 bpm, with the last [minutes] at [bpm]. */
    private fun night(minutes: Int, bpm: Int): List<HeartSample> {
        val rise = now - minutes * MINUTE
        return Synthetic.rate(0, 2 * 3_600_000L, 76) + Synthetic.rate(2 * 3_600_000L, rise, 54) +
            Synthetic.rate(rise, now, bpm)
    }

    @Test fun `awake for a few minutes or for half an hour`() {
        assertTrue(timing.isGoodMoment(night(4, 68), now))
        assertTrue(timing.isGoodMoment(night(30, 68), now))
    }

    @Test fun `steady sleep, a small rise or a short surge is not enough`() {
        assertFalse(timing.isGoodMoment(night(0, 54), now))
        assertFalse(timing.isGoodMoment(night(10, 59), now))
        assertFalse(timing.isGoodMoment(night(2, 75), now))
    }

    @Test fun `a surge that has passed is not enough`() {
        val s = night(6, 72).filter { it.timeMs < now - MINUTE } + Synthetic.rate(now - MINUTE, now, 55)
        assertFalse(timing.isGoodMoment(s, now))
    }

    @Test fun `ordinary sleep never triggers across a whole window`() {
        // Slow rise towards morning, noise, and a two-minute surge of 12 bpm every 20 minutes.
        for (seed in 1..10) {
            val r = Random(seed)
            val s = List((now / 1000).toInt()) { i ->
                val surge = if (i / 60 % 20 < 2) 12 else 0
                HeartSample(i * 1000L, 52 + i / 5400 + surge + r.nextInt(-3, 4))
            }
            for (m in 0..60) assertFalse(timing.isGoodMoment(s, now - m * MINUTE), "seed $seed, $m min before")
        }
    }

    @Test fun `beat intervals make no difference and scattered missing seconds are fine`() {
        val r = Random(4)
        assertTrue(timing.isGoodMoment(night(5, 68).filter { r.nextInt(4) != 0 }, now))
        assertTrue(timing.isGoodMoment(night(5, 68).map { it.copy(rrMs = listOf(880)) }, now))
    }

    @Test fun `false when the data does not say`() {
        val awake = night(5, 68)
        assertFalse(timing.isGoodMoment(emptyList(), now))
        assertFalse(timing.isGoodMoment(awake, now + MINUTE), "old data")
        assertFalse(timing.isGoodMoment(awake.without(now - 2 * MINUTE, now - MINUTE), now), "gap just now")
        assertFalse(timing.isGoodMoment(awake.filter { it.timeMs > now - 60 * MINUTE }, now), "too short a night")
    }

    @Test fun `later samples are ignored`() {
        assertFalse(timing.isGoodMoment(night(4, 68), now - 4 * MINUTE))
    }
}
