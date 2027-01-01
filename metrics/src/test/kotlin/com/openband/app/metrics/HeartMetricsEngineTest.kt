package com.openband.app.metrics

import com.openband.app.metrics.Synthetic.at
import com.openband.app.metrics.Synthetic.date
import com.openband.app.metrics.Synthetic.without
import com.openband.app.metrics.Synthetic.zone
import com.openband.app.model.DailyMetrics
import com.openband.app.model.DayInput
import com.openband.app.model.HeartSample
import com.openband.app.model.Measurement
import com.openband.app.model.MeasurementKind
import com.openband.app.model.SleepStage
import com.openband.app.model.UserProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HeartMetricsEngineTest {
    private val engine = HeartMetricsEngine()
    private val profile = UserProfile(maxHr = 190, sleepNeedMin = 480)

    private fun daily(
        samples: List<HeartSample>,
        history: List<DailyMetrics> = Synthetic.history(14),
        profile: UserProfile = this.profile,
        now: Long = at(date, 20),
    ) = engine.daily(date, zone, samples, history, profile, now)

    @Test fun `a full day fills every metric`() {
        val d = daily(Synthetic.day())
        assertEquals(at(date.minusDays(1), 23).toDouble(), d.sleep!!.startMs.toDouble(), 10.0 * MINUTE)
        assertEquals(at(date, 7).toDouble(), d.sleep!!.endMs.toDouble(), 10.0 * MINUTE)
        assertEquals(Synthetic.expectedRmssd(60.0), d.hrvMs!!, 2.0)
        assertEquals(54.0, d.restingHr!!, 1.0)
        assertTrue(d.recovery!! in 1.0..99.0)
        assertTrue(d.sleepScore!! in 0.0..100.0)
        assertTrue(d.stress!! in 0.0..3.0)
        assertEquals(0.0, d.strain)
        assertEquals(1.0, d.coverage, 0.01)
        assertTrue(d.sleep!!.stages.all { it.stage == SleepStage.ASLEEP || it.stage == SleepStage.AWAKE })
        assertEquals(d.sleep!!.inBedMs, d.sleep!!.stages.sumOf { it.durationMs })
    }

    @Test fun `no samples means nothing measured`() {
        assertEquals(DailyMetrics(date, coverage = 0.0), daily(emptyList()))
    }

    @Test fun `no history gives no recovery or stress but keeps the night`() {
        val d = daily(Synthetic.day(), history = emptyList())
        assertNotNull(d.hrvMs)
        assertNull(d.recovery)
        assertNull(d.stress)
    }

    @Test fun `no beat timing gives no HRV or recovery but keeps strain and sleep`() {
        val d = daily(Synthetic.day().map { it.copy(rrMs = emptyList()) })
        assertNull(d.hrvMs)
        assertNull(d.recovery)
        assertNotNull(d.sleep)
        assertNotNull(d.strain)
    }

    @Test fun `no maximum heart rate or age gives no strain`() {
        assertNull(daily(Synthetic.day(), profile = UserProfile()).strain)
        assertNotNull(daily(Synthetic.day(), profile = UserProfile(birthYear = 2000)).strain)
    }

    @Test fun `today's own row and later rows never feed the baseline`() {
        val odd = listOf(0L, 1L).map { DailyMetrics(date.plusDays(it), hrvMs = 5.0, restingHr = 99.0, coverage = 1.0) }
        assertEquals(daily(Synthetic.day()), daily(Synthetic.day(), history = Synthetic.history(14) + odd))
    }

    @Test fun `a sleep still going on is not scored`() {
        val night = Synthetic.day().filter { it.timeMs < at(date, 4) }
        val d = daily(night, now = at(date, 4))
        assertNull(d.sleep)
        assertNull(d.recovery)
    }

    @Test fun `half a day of recording shows in coverage`() {
        val d = daily(Synthetic.day().without(at(date, 10), at(date, 20)))
        assertEquals(0.5, d.coverage, 0.01)
    }

    @Test fun `a workout raises strain and is reported`() {
        val from = at(date, 12)
        val to = at(date, 12, 40)
        val s = (Synthetic.day().without(from, to) + Synthetic.rate(from, to, 145)).sortedBy { it.timeMs }
        assertTrue(daily(s).strain!! in 9.0..13.0)
        val w = engine.workouts(s, 54.0, profile).single()
        assertEquals(145, w.avgBpm)
        assertEquals(daily(s).strain!!, w.strain, 0.3)
        assertEquals(emptyList(), engine.workouts(s, null, profile))
    }

    @Test fun `order, duplicates and impossible values do not matter`() {
        val s = Synthetic.day()
        val messy = (s + s.take(500) + HeartSample(s[1000].timeMs + 500, 0)).shuffled(kotlin.random.Random(3))
        assertEquals(daily(s), daily(messy))
    }

    @Test fun `live readings`() {
        val s = Synthetic.beats(0, 120, 60.0, 40.0)
        assertEquals(Synthetic.expectedRmssd(40.0), engine.liveHrv(s)!!, 2.0)
        assertNotNull(engine.liveStress(s, Synthetic.history(10)))
        assertNull(engine.liveStress(s, Synthetic.history(3)))
        assertNull(engine.liveHrv(emptyList()))
    }

    @Test fun `estimated maximum says so`() {
        assertEquals(MaxHr(194, true), MaxHr.of(UserProfile(birthYear = 2010), 2030))
        assertEquals(MaxHr(190, false), MaxHr.of(profile, 2030))
        assertNull(MaxHr.of(UserProfile(), 2030))
    }

    @Test fun `a full day is scored quickly`() {
        val s = Synthetic.day(until = 23)
        assertTrue(s.size > 100_000)
        val history = Synthetic.history(60)
        repeat(3) { daily(s, history, now = at(date, 23)) }
        val started = System.nanoTime()
        daily(s, history, now = at(date, 23))
        val ms = (System.nanoTime() - started) / 1_000_000
        println("daily() took $ms ms for ${s.size} samples")
        // Generous, so a busy build machine doesn't fail it; it catches quadratic slips.
        assertTrue(ms < 1_000, "took $ms ms")
    }

    @Test fun `a calm first day with no night recorded has no sleep`() {
        val s = Synthetic.rate(at(date, 8), at(date, 14), 62) + Synthetic.rate(at(date, 14), at(date, 20), 80)
        val phone = Measurement(at(date, 8), MeasurementKind.PHONE_IN_USE, 0.0, "phone")
        val d = engine.daily(DayInput(date, zone, s, emptyList(), profile, at(date, 20), listOf(phone)))
        assertNull(d.sleep)
        assertNull(d.restingHr)
    }
}
