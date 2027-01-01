package com.openband.app.metrics

import com.openband.app.metrics.Synthetic.at
import com.openband.app.metrics.Synthetic.date
import com.openband.app.metrics.Synthetic.without
import com.openband.app.metrics.Synthetic.zone
import com.openband.app.model.DailyMetrics
import com.openband.app.model.HeartSample
import com.openband.app.model.MetricsEngine
import com.openband.app.model.SleepSession
import com.openband.app.model.UserProfile
import com.openband.app.model.UsualNight
import java.time.DayOfWeek
import java.time.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TrainingTest {
    private val engine: MetricsEngine = HeartMetricsEngine()
    private val evening = at(date, 20)

    private fun days(range: IntRange, coverage: Double = 1.0, strain: (Int) -> Double?) =
        range.map { DailyMetrics(date.minusDays(it.toLong()), strain = strain(it), coverage = coverage) }

    private fun target(recovery: Double?, history: List<DailyMetrics>) =
        engine.strainTarget(history + DailyMetrics(date, recovery = recovery, coverage = 1.0), date)

    @Test fun `load is the inverse of strain`() {
        for (s in listOf(0.0, 5.0, 12.0, 18.0)) assertEquals(s, StrainModel().run { strain(loadOf(s)) }, 1e-9)
    }

    @Test fun `the goal rises with recovery and stays within the person's own days`() {
        val history = days(1..28) { 4.0 + it % 14 }
        val (red, yellow, green) = listOf(20.0, 50.0, 80.0).map { target(it, history)!! }
        assertTrue(red.high <= yellow.low && yellow.low < green.low && yellow.high < green.high)
        assertTrue(red.low >= 4.0 && green.high <= 17.0)
        assertNull(target(null, history))
        assertNull(target(50.0, history.take(13)))
        assertNull(target(50.0, days(1..28, coverage = 0.3) { 8.0 }), "days hardly recorded")
    }

    @Test fun `an ordinary month has no change and nothing to recover from`() {
        val t = engine.trainingLoad(days(0..28) { 9.0 }, date, evening, zone)!!
        assertEquals(0.0, t.change!!, 1e-9)
        assertEquals(0.0, t.recoveryHours!!, 0.5)
        assertEquals(28, t.daysMeasured)
    }

    @Test fun `a harder week and a hard day show, and the hard day fades with time`() {
        assertTrue(engine.trainingLoad(days(0..28) { if (it in 1..7) 12.0 else 8.0 }, date, evening, zone)!!.change!! > 0.4)
        val hard = days(0..28) { if (it == 0) 17.0 else 8.0 }
        val now = engine.trainingLoad(hard, date, evening, zone)!!.recoveryHours!!
        assertTrue(now in 12.0..60.0, "$now")
        assertEquals(now - 2, engine.trainingLoad(hard, date, evening + 2 * 60 * MINUTE, zone)!!.recoveryHours!!, 0.01)
    }

    @Test fun `load waits for enough days`() {
        val t = engine.trainingLoad(days(0..12) { 9.0 }, date, evening, zone)!!
        assertNull(t.change)
        assertNull(t.recoveryHours)
        assertEquals(12 to 20, t.daysMeasured to t.daysNeeded)
        assertNull(engine.trainingLoad(days(0..28) { if (it in 1..4) null else 9.0 }, date, evening, zone)!!.change, "week mostly missing")
        assertNotNull(engine.trainingLoad(days(0..20) { 9.0 }, date, evening, zone)!!.change)
        assertEquals(0, engine.trainingLoad(emptyList(), date, evening, zone)!!.daysMeasured)
    }

    // Energy

    private val h = 60 * MINUTE
    private val quiet = Synthetic.beats(0, 16 * 3600, 70.0, 40.0)
    private val weeks = (1L..10L).map { DailyMetrics(date.minusDays(it), restingHr = 54.0, hrvMs = 70.0, coverage = 1.0) }

    private fun energy(
        s: List<HeartSample>,
        recovery: Double? = 60.0,
        naps: List<Pair<Long, Long>> = emptyList(),
        profile: UserProfile = UserProfile(maxHr = 190),
    ) = engine.energyTimeline(
        s,
        DailyMetrics(
            date, recovery, restingHr = 54.0, sleep = SleepSession(-8 * h, 0, confidence = 0.5), coverage = 1.0,
            naps = naps.map { (a, b) -> SleepSession(a, b, confidence = 0.5) },
        ),
        weeks, profile,
    )

    @Test fun `energy falls through the day, faster with effort, and a nap gives some back`() {
        val calm = energy(quiet)
        assertTrue(calm.zipWithNext().all { (a, b) -> b.level!! < a.level!! })
        assertTrue(calm.first().level!! in 70.0..76.0 && calm.last().level!! in 20.0..45.0, "${calm.last()}")
        val worked = energy((quiet.without(4 * h, 5 * h) + Synthetic.rate(4 * h, 5 * h, 150)).sortedBy { it.timeMs })
        assertTrue(worked.last().level!! < calm.last().level!! - 5)
        assertTrue(energy(quiet, naps = listOf(8 * h to 9 * h)).last().level!! > calm.last().level!!)
        assertTrue(energy(quiet, recovery = 20.0).first().level!! < calm.first().level!!)
        assertTrue(calm.all { it.level!! in 0.0..100.0 })
    }

    @Test fun `energy is unknown in a gap, and stays so after a long one`() {
        val short = energy(quiet.without(5 * h, 6 * h))
        assertNull(short.single { it.startMs == 5 * h + 30 * MINUTE }.level)
        assertNotNull(short.last().level)
        assertNull(energy(quiet.without(5 * h, 8 * h)).last().level)
        assertEquals(emptyList(), energy(emptyList()))
        assertEquals(emptyList(), energy(quiet, recovery = null))
        assertEquals(emptyList(), energy(quiet, profile = UserProfile()))
    }

    // Sleep times

    @Test fun `weekend nights are compared with weekday nights`() {
        val nights = (0L until 28L).map { i ->
            val d = date.minusDays(i)
            val late = if (d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY) 90 else 0
            // Weekdays 23:30 to 7:00, weekends 1:00 to 8:30.
            val start = at(d.minusDays(1), 23, 30) + late * MINUTE
            DailyMetrics(d, sleep = SleepSession(start, start + 450 * MINUTE, confidence = 0.5), coverage = 1.0)
        }
        val r = engine.sleepRhythm(nights, date, zone)!!
        assertEquals(UsualNight(LocalTime.of(23, 30), LocalTime.of(7, 0), 20), r.weekdays)
        assertEquals(UsualNight(LocalTime.of(1, 0), LocalTime.of(8, 30), 8), r.weekend)
        assertEquals(90, r.weekendShiftMin)
        val few = engine.sleepRhythm(nights.take(6), date, zone)!!
        assertNull(few.weekendShiftMin)
    }
}
