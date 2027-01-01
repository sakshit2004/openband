package com.openband.app.metrics

import com.openband.app.model.HeartSample
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HrvTest {
    private val swing = 60.0
    private val truth = Synthetic.expectedRmssd(swing)
    private val clean = Synthetic.beats(0, 300, 60.0, swing)

    private fun assertClose(value: Double?, tolerance: Double) =
        assertEquals(truth, assertNotNull(value), truth * tolerance)

    @Test fun `clean beats give the known value`() = assertClose(Hrv.rmssd(clean), 0.02)

    @Test fun `slow heart with beatless seconds is not treated as gaps`() {
        val slow = Synthetic.beats(0, 300, 48.0, swing)
        assertTrue(slow.any { it.rrMs.isEmpty() })
        assertClose(Hrv.rmssd(slow), 0.02)
        assertEquals(1, Hrv.runs(slow).size)
    }

    @Test fun `a third of the beat timing missing`() {
        for (seed in 1..20) {
            val r = Random(seed)
            val holes = clean.map { if (r.nextInt(3) == 0) it.copy(rrMs = emptyList()) else it }
            assertClose(Hrv.rmssd(holes, 40), 0.20)
        }
    }

    @Test fun `false beats are dropped`() {
        for (seed in 1..20) {
            val r = Random(seed)
            val factors = listOf(0.5, 2.0, 1.45, 0.6)
            val noisy = clean.map { s ->
                s.copy(rrMs = s.rrMs.map { if (r.nextInt(100) < 12) (it * factors.random(r)).toInt() else it })
            }
            assertClose(Hrv.rmssd(noisy, 40), 0.15)
        }
    }

    @Test fun `no difference is taken across a hole`() {
        val a = HeartSample(1_000, 60, listOf(1000))
        val b = HeartSample(2_000, 60, listOf(1000))
        val later = HeartSample(9_000, 60, listOf(900))
        assertEquals(listOf(0.0), Hrv.cleanDiffs(listOf(a, b, later)))
    }

    @Test fun `too little data is null`() {
        assertNull(Hrv.rmssd(emptyList()))
        assertNull(Hrv.rmssd(clean.take(20)))
        assertNull(Hrv.rmssd(clean.map { it.copy(rrMs = emptyList()) }))
        assertNull(Hrv.night(clean))
    }
}
