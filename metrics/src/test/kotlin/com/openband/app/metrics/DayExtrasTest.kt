package com.openband.app.metrics

import com.openband.app.metrics.Synthetic.at
import com.openband.app.metrics.Synthetic.date
import com.openband.app.metrics.Synthetic.without
import com.openband.app.metrics.Synthetic.zone
import com.openband.app.model.DayInput
import com.openband.app.model.HealthValue
import com.openband.app.model.HeartSample
import com.openband.app.model.LoggedWorkout
import com.openband.app.model.Measurement
import com.openband.app.model.MeasurementKind
import com.openband.app.model.UserProfile
import com.openband.app.model.WorkoutInput
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DayExtrasTest {
    private val engine = HeartMetricsEngine()
    private val profile = UserProfile(maxHr = 190)
    private val from = at(date, 12)
    private val to = at(date, 12, 40)

    private fun with(start: Long, end: Long, bpm: Int, base: List<HeartSample> = Synthetic.day()) =
        (base.without(start, end) + Synthetic.rate(start, end, bpm)).sortedBy { it.timeMs }

    private val active = with(from, to, 145)

    private fun day(samples: List<HeartSample>, logged: List<LoggedWorkout> = emptyList(), signals: List<Measurement> = emptyList(), now: Long = at(date, 20)) =
        engine.daily(DayInput(date, zone, samples, Synthetic.history(14), profile, now, signals, logged = logged))

    private fun workouts(vararg logged: LoggedWorkout, samples: List<HeartSample> = active) =
        engine.workouts(WorkoutInput(samples, 54.0, profile, logged.toList()))

    // Workouts

    @Test fun `a logged workout replaces the detected one and counts once`() {
        val l = LoggedWorkout(from - 5 * MINUTE, to + 5 * MINUTE, "Run", id = 7)
        val w = workouts(l).single()
        assertEquals(listOf<Any?>(l.startMs, l.endMs, "Run", 7L), listOf(w.startMs, w.endMs, w.type, w.loggedId))
        assertEquals(50.0 * MINUTE, w.measuredMs!!.toDouble(), 2_000.0)
        assertEquals(day(active).strain!!, day(active, listOf(l)).strain!!, 0.7)
    }

    @Test fun `the same workout logged twice counts once`() {
        val l = LoggedWorkout(from, to, id = 1)
        assertEquals(day(active, listOf(l)).strain!!, day(active, listOf(l, l.copy(id = 2))).strain!!, 1e-9)
        val half = LoggedWorkout(from + 20 * MINUTE, to, id = 2)
        assertEquals(day(active, listOf(l)).strain!!, day(active, listOf(l, half)).strain!!, 1e-9)
    }

    @Test fun `dismissed and running workouts return nothing and hide detected ones`() {
        assertEquals(emptyList(), workouts(LoggedWorkout(from, to, dismissed = true)))
        assertEquals(emptyList(), workouts(LoggedWorkout(from, null)))
        assertEquals(1, workouts(LoggedWorkout(from - 13 * 60 * MINUTE, null)).size, "never stopped")
        assertEquals(1, workouts(LoggedWorkout(at(date, 15), at(date, 16), dismissed = true)).size)
    }

    @Test fun `a logged workout without heart rate returns nothing`() {
        assertEquals(emptyList(), workouts(LoggedWorkout(from, to), samples = active.without(from, to)))
    }

    // Zones

    @Test fun `zones come from heart rate reserve`() {
        val z = engine.zones(profile, 50.0, date)!!
        assertEquals(listOf(106, 134, 148, 162, 176), z.fromBpm)
        assertFalse(z.maxHrEstimated)
        assertTrue(engine.zones(UserProfile(birthYear = 2000), 50.0, date)!!.maxHrEstimated)
        assertNull(engine.zones(UserProfile(), 50.0, date))
        assertNull(engine.zones(profile, null, date))
    }

    @Test fun `zone time counts measured seconds only`() {
        val s = active.without(from, from + 10 * MINUTE)
        // 145 is in the second zone, give or take the noise.
        assertEquals(30.0 * MINUTE, day(s).zoneMs!!.sum().toDouble(), 10_000.0)
        assertEquals(40.0 * MINUTE, workouts().single().zoneMs!!.sum().toDouble(), 10_000.0)
        assertNull(engine.daily(DayInput(date, zone, active, emptyList(), UserProfile(), at(date, 20))).zoneMs)
    }

    // Naps

    private val phoneIdle = listOf(Measurement(at(date.minusDays(1), 18), MeasurementKind.PHONE_IN_USE, 0.0, "phone"))
    private val napFrom = at(date, 14)
    private val napTo = at(date, 15, 10)
    private val nap = with(napFrom, napTo, 56)

    @Test fun `a long calm hour with the phone untouched is a nap`() {
        val n = day(nap, signals = phoneIdle).naps.single()
        assertEquals(napFrom.toDouble(), n.startMs.toDouble(), 5.0 * MINUTE)
        assertEquals(napTo.toDouble(), n.endMs.toDouble(), 5.0 * MINUTE)
        assertTrue(n.confidence <= 0.3)
    }

    @Test fun `no nap when the phone was used, unknown, or the calm was short or not deep`() {
        val used = phoneIdle + Measurement(napFrom + 30 * MINUTE, MeasurementKind.PHONE_IN_USE, 1.0, "phone") +
            Measurement(napFrom + 35 * MINUTE, MeasurementKind.PHONE_IN_USE, 0.0, "phone")
        assertEquals(emptyList(), day(nap, signals = used).naps)
        assertEquals(emptyList(), day(nap).naps)
        assertEquals(emptyList(), day(with(napFrom, napFrom + 30 * MINUTE, 56), signals = phoneIdle).naps)
        assertEquals(emptyList(), day(with(napFrom, napTo, 64), signals = phoneIdle).naps)
    }

    @Test fun `going to bed tonight is not a nap today`() {
        val evening = with(at(date, 22), at(date, 23, 59), 55, Synthetic.day(until = 22))
        assertEquals(emptyList(), day(evening, signals = phoneIdle, now = at(date.plusDays(1), 8)).naps)
        assertEquals(emptyList(), day(nap.filter { it.timeMs < napTo }, signals = phoneIdle, now = napTo).naps)
    }

    // Usual ranges

    @Test fun `ranges need seven nights and say how many there are`() {
        val few = engine.usualRanges(Synthetic.history(5))
        assertEquals(5, few[HealthValue.HRV]!!.nights)
        assertNull(few[HealthValue.HRV]!!.low)
        assertEquals(7, few[HealthValue.HRV]!!.nightsNeeded)
        assertFalse(HealthValue.BREATHING in few)

        val r = engine.usualRanges(Synthetic.history(20))
        assertTrue(r[HealthValue.HRV]!!.low!! < 62 && r[HealthValue.HRV]!!.high!! > 78)
        assertTrue(r[HealthValue.RESTING_HR]!!.run { low!! in 48.0..53.0 && high!! in 57.0..62.0 })
        val breathing = engine.usualRanges(Synthetic.history(8).map { it.copy(breathsPerMin = 15.0) })
        assertNotNull(breathing[HealthValue.BREATHING]!!.low)
        assertEquals(0, engine.usualRanges(emptyList())[HealthValue.HRV]!!.nights)
    }
}
