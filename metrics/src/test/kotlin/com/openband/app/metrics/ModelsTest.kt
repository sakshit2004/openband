package com.openband.app.metrics

import com.openband.app.model.HeartSample
import com.openband.app.model.SleepSession
import com.openband.app.metrics.Synthetic.without
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ModelsTest {
    private val range = HeartRange(60.0, 190.0)
    private val strain = StrainModel()
    private val h = 3_600_000L

    @Test fun `strain follows the fitted formula`() {
        assertEquals(0.0, strain.strain(0.0))
        // 40 minutes at half of reserve: T = 40 * 0.5 * 0.64 * e^0.96 = 33.43
        assertEquals(33.43, strain.load(40.0, 0.5), 0.01)
        assertEquals(8.92, strain.strain(33.43), 0.01)
        assertEquals(21.0, strain.strain(1e6))
    }

    @Test fun `finds one workout with a short dip and ignores a short burst`() {
        val s = Synthetic.rate(0, h, 75) + Synthetic.rate(h, h + 20 * MINUTE, 140) +
            Synthetic.rate(h + 20 * MINUTE, h + 22 * MINUTE, 85) +
            Synthetic.rate(h + 22 * MINUTE, h + 40 * MINUTE, 140) +
            Synthetic.rate(h + 40 * MINUTE, 2 * h, 75) +
            Synthetic.rate(2 * h, 2 * h + 5 * MINUTE, 130) + Synthetic.rate(2 * h + 5 * MINUTE, 3 * h, 75)
        val w = strain.detect(s, range).single()
        assertEquals(h, w.startMs)
        assertEquals(h + 40 * MINUTE, w.endMs)
        assertEquals(137.0, w.avgBpm, 1.0)
    }

    @Test fun `a dropped connection lowers strain`() {
        val full = Synthetic.rate(0, h, 140)
        val holed = full.without(10 * MINUTE, 12 * MINUTE)
        val a = strain.detect(full, range).single()
        val b = strain.detect(holed, range).single()
        assertEquals(58.0 / 60, b.load / a.load, 0.01)
    }

    @Test fun `quiet day adds no strain`() {
        assertEquals(0.0, strain.dayLoad(Synthetic.rate(0, 10 * h, 80), emptyList(), range))
    }

    @Test fun `recovery follows the fitted formula`() {
        val past = List(10) { Night(if (it % 2 == 0) 80.0 else 60.0, if (it % 2 == 0) 58.0 else 54.0) }
        val usual = Night(kotlin.math.sqrt(80.0 * 60.0), 56.0)
        assertEquals(31.78 + 4.30 * 7, RecoveryModel().score(usual, past, 7.0)!!, 0.001)
        assertTrue(RecoveryModel().score(Night(90.0, 52.0), past, 7.0)!! > 70)
        assertTrue(RecoveryModel().score(Night(40.0, 64.0), past, 5.0)!! < 34)
        assertNull(RecoveryModel().score(usual, past.take(6), 7.0))
    }

    @Test fun `recovery stays in range`() {
        val past = List(10) { Night(70.0, 56.0) }
        assertEquals(99.0, RecoveryModel().score(Night(200.0, 40.0), past, 10.0))
        assertEquals(1.0, RecoveryModel().score(Night(10.0, 90.0), past, 1.0))
    }

    @Test fun `sleep only counts as usual around midnight when clocks are compared correctly`() {
        val sleep = SleepSpan(0, 8 * h, emptyList(), 0.5)
        val minute = { ms: Long -> Math.floorMod(ms / MINUTE, 1440L).toInt() }
        fun shifted(by: Long) = List(4) { SleepSession(by - (it + 1) * 24 * h, 8 * h + by - (it + 1) * 24 * h, confidence = 0.5) }
        val steady = SleepModel().score(sleep, 480.0, shifted(-10 * MINUTE), minute)
        val erratic = SleepModel().score(sleep, 480.0, shifted(-4 * h), minute)
        assertTrue(steady > erratic + 10)
        assertTrue(steady in 80.0..100.0)
    }

    @Test fun `sleep with an awake spell and a recording gap`() {
        val start = 5 * h
        val s = Synthetic.rate(0, start, 76) + Synthetic.rate(start, start + 3 * h, 54) +
            Synthetic.rate(start + 3 * h, start + 3 * h + 20 * MINUTE, 78) +
            Synthetic.rate(start + 3 * h + 20 * MINUTE, start + 8 * h, 54) + Synthetic.rate(start + 8 * h, start + 10 * h, 78)
        val sleep = assertNotNull(SleepModel().detect(s.without(start + 6 * h, start + 6 * h + 30 * MINUTE), 53.0))
        assertEquals(start.toDouble(), sleep.startMs.toDouble(), 5.0 * MINUTE)
        assertEquals(start + 8.0 * h, sleep.endMs.toDouble(), 5.0 * MINUTE)
        assertEquals(20.0, sleep.awake.sumOf { it.endMs - it.startMs } / 60_000.0, 5.0)
        val whole = assertNotNull(SleepModel().detect(s, 53.0))
        assertTrue(whole.confidence > sleep.confidence)
    }

    @Test fun `flat heart rate is not called sleep without a baseline`() {
        assertNull(SleepModel().detect(Synthetic.rate(0, 8 * h, 58)))
        assertNotNull(SleepModel().detect(Synthetic.rate(0, 8 * h, 58), usualResting = 55.0))
        assertNull(SleepModel().detect(Synthetic.rate(0, 8 * h, 75), usualResting = 55.0))
    }

    @Test fun `stress rises with heart rate and falls with HRV, and is null when active`() {
        val usual = Baseline(70.0, 55.0)
        val calm = Stress.window(Synthetic.beats(0, 300, 58.0, 80.0), usual)!!
        val tense = Stress.window(Synthetic.beats(0, 300, 85.0, 20.0), usual)!!
        assertTrue(calm < 0.5 && tense > 2.0, "$calm $tense")
        assertNull(Stress.window(Synthetic.beats(0, 300, 120.0, 20.0), usual))
    }

    @Test fun `drop in the first minute after stopping`() {
        // Falls from 160 by 30 in the first minute, then more slowly.
        val stop = h + 30 * MINUTE
        val fall = List(600) { i ->
            val bpm = if (i <= 60) 160 - i / 2 else maxOf(80, 130 - (i - 60) / 4)
            HeartSample(stop + i * 1000L, bpm)
        }
        val s = List(3600) { HeartSample(it * 1000L, 75) } + List(1800) { HeartSample(h + it * 1000L, 160) } + fall
        val w = strain.detect(s, range).single()
        assertEquals(30.0, strain.dropInFirstMinute(s, w, range)!!.toDouble(), 1.0)
        assertNull(strain.dropInFirstMinute(s.without(stop - 5_000, stop + 10 * MINUTE), w, range))
        val light = List(3600) { HeartSample(it * 1000L, if (it < 1800) 105 else 75) }
        assertNull(strain.dropInFirstMinute(light, strain.detect(light, range).single(), range))
    }

    @Test fun `without a baseline only the night hours count as sleep`() {
        val s = Synthetic.rate(0, 5 * h, 76) + Synthetic.rate(5 * h, 12 * h, 58) + Synthetic.rate(12 * h, 14 * h, 76)
        assertNull(SleepModel().detect(s) { false })
        assertNotNull(SleepModel().detect(s) { it in 6 * h until 12 * h })
        assertNull(SleepModel().detect(s) { it in 11 * h until 14 * h })
    }

    @Test fun `the slower early night belongs to the sleep once bedtime is known`() {
        // 14 over resting at first, then settling: too high for a single strict limit.
        val s = Synthetic.rate(0, 3 * h, 85) + Synthetic.rate(3 * h, 5 * h, 68) +
            Synthetic.rate(5 * h, 11 * h, 56) + Synthetic.rate(11 * h, 12 * h, 85)
        val sleep = assertNotNull(SleepModel().detect(s, 54.0, listOf(PhoneUse(h, 3 * h))))
        // Some minutes to fall asleep are expected.
        assertEquals(3.0 * h, sleep.startMs.toDouble(), 25.0 * MINUTE)
        assertEquals(11.0 * h, sleep.endMs.toDouble(), 5.0 * MINUTE)
    }

    @Test fun `a quiet afternoon is not sleep`() {
        val s = Synthetic.rate(0, 2 * h, 85) + Synthetic.rate(2 * h, 7 * h, 67) + Synthetic.rate(7 * h, 9 * h, 85)
        assertNull(SleepModel().detect(s, 54.0))
    }
}
