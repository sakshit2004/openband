package com.openband.app.metrics

import com.openband.app.model.HeartSample
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class BreathingTest {
    /** Beats that quicken with each breath. Breaths drift in length, and [noiseMs] is added to every beat. */
    private fun night(breaths: Double, hours: Int, swingMs: Double, noiseMs: Double, r: Random, bpm: Double = 55.0): List<HeartSample> {
        val bySecond = HashMap<Int, MutableList<Int>>()
        var t = 0.0
        var phase = 0.0
        var pace = breaths
        val seconds = hours * 3600
        while (t < seconds) {
            val rr = 60_000 / bpm + swingMs * sin(phase) + r.nextDouble(-noiseMs, noiseMs)
            t += rr / 1000
            pace += (breaths - pace) * 0.05 + r.nextDouble(-0.3, 0.3)
            phase += 2 * PI * pace / 60 * rr / 1000
            bySecond.getOrPut(t.toInt()) { ArrayList() } += rr.roundToInt()
        }
        return List(seconds) { HeartSample((it + 1) * 1000L, bpm.roundToInt(), bySecond[it].orEmpty()) }
    }

    private fun List<HeartSample>.holed(r: Random) = map { if (r.nextInt(3) == 0) it.copy(rrMs = emptyList()) else it }

    @Test fun `known rates with a third of the beats missing`() {
        for (rate in listOf(11.0, 14.0, 16.5, 19.0)) for (seed in 1..3) {
            val r = Random(seed)
            val s = night(rate, 4, swingMs = 50.0, noiseMs = 40.0, r).holed(r)
            assertEquals(rate, assertNotNull(Breathing.night(s), "$rate seed $seed"), 0.75, "$rate seed $seed")
        }
    }

    @Test fun `beats without a breathing rhythm give no answer`() {
        for (seed in 1..10) {
            val r = Random(seed)
            assertNull(Breathing.night(night(15.0, 4, swingMs = 0.0, noiseMs = 80.0, r).holed(r)), "seed $seed")
        }
    }

    @Test fun `too little data gives no answer`() {
        assertNull(Breathing.night(emptyList()))
        assertNull(Breathing.night(Synthetic.beats(0, 1800, 55.0)))
        assertNull(Breathing.night(Synthetic.rate(0, 60 * MINUTE, 55)))
    }
}
