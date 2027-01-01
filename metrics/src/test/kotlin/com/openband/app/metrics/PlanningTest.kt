package com.openband.app.metrics

import com.openband.app.metrics.Synthetic.at
import com.openband.app.metrics.Synthetic.date
import com.openband.app.metrics.Synthetic.zone
import com.openband.app.model.DailyMetrics
import com.openband.app.model.Fitness
import com.openband.app.model.MetricsEngine
import com.openband.app.model.PeriodReport
import com.openband.app.model.ReportInput
import com.openband.app.model.ReportValue
import com.openband.app.model.SleepNeed
import com.openband.app.model.SleepSession
import com.openband.app.model.SleepStage
import com.openband.app.model.StageSpan
import com.openband.app.model.StressGap
import com.openband.app.model.StressInput
import com.openband.app.model.Trend
import com.openband.app.model.UserProfile
import com.openband.app.model.Workout
import java.time.LocalDate
import java.time.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlanningTest {
    private val engine: MetricsEngine = HeartMetricsEngine()

    private fun sleep(start: Long, minutes: Int, awake: Int = 0): SleepSession {
        val end = start + (minutes + awake) * MINUTE
        val split = end - awake * MINUTE
        val stages = listOf(StageSpan(start, split, SleepStage.ASLEEP)) +
            if (awake > 0) listOf(StageSpan(split, end, SleepStage.AWAKE)) else emptyList()
        return SleepSession(start, end, stages, 0.6)
    }

    private fun day(d: LocalDate, asleep: Int?, strain: Double? = 0.0, nap: Int = 0, bedShift: Int = 0, awake: Int = 0, rhr: Double? = null) = DailyMetrics(
        date = d, strain = strain, restingHr = rhr, coverage = 1.0,
        sleep = asleep?.let { sleep(at(d.minusDays(1), 23) + bedShift * MINUTE, it, awake) },
        naps = if (nap > 0) listOf(sleep(at(d, 14), nap)) else emptyList(),
    )

    private fun need(vararg days: DailyMetrics) = engine.sleepNeed(days.toList(), days.last().date, UserProfile(), zone)!!

    // Sleep need

    @Test fun `enough sleep and an easy day need only the base`() {
        val n = need(day(date.minusDays(1), 500), day(date, 490))
        assertEquals(SleepNeed(480, 0, 0, 0), n)
        assertEquals(480, n.totalMin)
    }

    @Test fun `strain adds sleep`() {
        assertEquals(0.0, SleepNeeds.strainPart(4.0))
        assertEquals(33.9, SleepNeeds.strainPart(15.0), 0.1)
        assertEquals(34, need(day(date.minusDays(1), 480), day(date, 480, strain = 15.0)).strainMin)
        assertNull(need(day(date.minusDays(1), 480), day(date, 480, strain = null)).strainMin)
    }

    @Test fun `debt builds up over short nights and has a ceiling`() {
        // 60 short: debt 36. Then need 516, 96 short: debt 57.6.
        assertEquals(58, need(day(date.minusDays(1), 420), day(date, 420)).debtMin)
        assertEquals(127, need(day(date.minusDays(2), 200), day(date.minusDays(1), 200), day(date, 200)).debtMin)
    }

    @Test fun `a nap counts once`() {
        val rested = need(day(date.minusDays(1), 480), day(date, 420))
        val napped = need(day(date.minusDays(1), 480), day(date, 420, nap = 60))
        assertEquals(rested.debtMin, napped.debtMin)
        assertEquals(rested.totalMin - 60, napped.totalMin)
    }

    @Test fun `debt is unknown after a missing night, not zero`() {
        assertNull(need(day(date, 400)).debtMin)
        assertNull(need(day(date.minusDays(2), 400), day(date, 400)).debtMin, "a day without a row")
        assertNull(need(day(date.minusDays(2), 400), day(date.minusDays(1), null), day(date, 400)).debtMin, "a night not found")
        assertNull(need(day(date.minusDays(1), 400), day(date, null)).debtMin, "last night missing")
        assertNotNull(need(day(date.minusDays(3), null), day(date.minusDays(1), 400), day(date, 400)).debtMin)
    }

    @Test fun `bedtime leaves room for time awake`() {
        val nights = (6 downTo 0).map { day(date.minusDays(it.toLong()), 460, awake = 20) }
        val wake = at(date.plusDays(1), 7)
        val n = need(*nights.toTypedArray()).copy(debtMin = null)
        assertEquals(at(date, 22, 40), n.bedtimeMs(wake))
        assertEquals(at(date, 22, 40) + 144 * MINUTE, n.bedtimeMs(wake, 0.7))
        assertEquals(LocalTime.of(7, 0), n.usualWake)
        assertNull(need(*nights.take(4).toTypedArray()).run { usualWake ?: usualAwakeMin })
    }

    @Test fun `without any data the need is the person's own number`() {
        val n = engine.sleepNeed(emptyList(), date, UserProfile(sleepNeedMin = 450), zone)
        assertEquals(SleepNeed(450, null, null, 0), n)
    }

    // Stress through the day

    @Test fun `the timeline has no holes and says why a level is missing`() {
        val h = 60 * MINUTE
        val s = Synthetic.beats(0, 3600, 60.0, 40.0) + Synthetic.beats(h, 3600, 80.0, 20.0) +
            Synthetic.beats(2 * h, 3600, 130.0, 10.0) + Synthetic.beats(4 * h, 7199, 80.0, 20.0)
        val today = DailyMetrics(date, sleep = SleepSession(0, h, confidence = 0.5), coverage = 1.0)
        val history = (1L..8L).map { DailyMetrics(date.minusDays(it), restingHr = 55.0, hrvMs = 70.0, coverage = 1.0) }
        val input = StressInput(s, history, today, listOf(Workout(5 * h, 6 * h, 80, 90, 1.0)))
        val steps = engine.stressTimeline(input)
        assertEquals(24, steps.size)
        assertTrue(steps.zipWithNext().all { (a, b) -> a.endMs == b.startMs && a.endMs - a.startMs == 15 * MINUTE })
        for (p in steps) when (p.startMs / h) {
            0L -> assertEquals(StressGap.ASLEEP, p.gap)
            1L, 4L -> assertTrue(p.level!! in 1.0..3.0, "$p")
            2L, 5L -> assertEquals(StressGap.ACTIVE, p.gap, "$p")
            3L -> assertEquals(StressGap.NOT_MEASURED, p.gap)
        }
        assertTrue(engine.stressTimeline(input.copy(history = history.take(6))).run { size == 24 && all { it.gap == StressGap.NO_BASELINE } })
        val tonight = DailyMetrics(date.plusDays(1), sleep = SleepSession(4 * h, 12 * h, confidence = 0.5), coverage = 1.0)
        assertTrue(engine.stressTimeline(input.copy(nextDay = tonight)).filter { it.startMs >= 4 * h }.all { it.gap == StressGap.ASLEEP })
        assertEquals(emptyList(), engine.stressTimeline(input.copy(samples = emptyList())))
    }

    // Reports

    private fun report(days: List<DailyMetrics>, workouts: List<Workout> = emptyList(), steps: Map<LocalDate, Int> = emptyMap()): PeriodReport? =
        engine.report(ReportInput(date.minusDays(6), date, zone, days, workouts, steps))

    private fun workout(d: LocalDate) = Workout(at(d, 12), at(d, 13), 120, 150, 9.0)

    @Test fun `a week with the week before`() {
        val days = (0L..13L).map { day(date.minusDays(it), if (it < 7) 480 else 420, strain = it.toDouble()) }
        val r = report(days, listOf(workout(date), workout(date.minusDays(8)), workout(date.minusDays(9))), mapOf(date to 9000, date.minusDays(7) to 1))!!
        val s = r.lines.getValue(ReportValue.SLEEP_MIN)
        assertEquals(480.0 to 60.0, s.average to s.change)
        assertEquals(7, s.days)
        assertEquals(date.minusDays(6) to date, r.lines.getValue(ReportValue.STRAIN).run { highest.date to lowest.date })
        assertFalse(ReportValue.RECOVERY in r.lines)
        assertEquals(1 to 9000.0, r.lines.getValue(ReportValue.STEPS).run { this.days to average })
        assertEquals(1 to 2, r.workouts to r.workoutsBefore)
        assertNull(r.zoneMs)
        assertEquals(0, r.bedtimeSpreadMin)
    }

    @Test fun `no change is claimed from too few days`() {
        val few = report((0L..2L).map { day(date.minusDays(it), 480) } + (7L..13L).map { day(date.minusDays(it), 420) })!!
        assertNull(few.lines.getValue(ReportValue.SLEEP_MIN).change)
        assertNull(few.bedtimeSpreadMin)
        val fewBefore = report((0L..9L).map { day(date.minusDays(it), 480) })!!
        assertNull(fewBefore.lines.getValue(ReportValue.SLEEP_MIN).change)
        assertNull(fewBefore.workoutsBefore)
        assertNull(report(emptyList()))
    }

    @Test fun `bedtimes around midnight are close together`() {
        val days = (0L..5L).map { day(date.minusDays(it), 480, bedShift = if (it % 2 == 0L) 45 else 75) }
        assertEquals(16, report(days)!!.bedtimeSpreadMin)
    }

    // Fitness

    private fun nights(rhr: (Long) -> Double?, days: LongRange = 0L..60L) = days.map { day(date.minusDays(it), null, rhr = rhr(it)) }

    private val measuredMax = UserProfile(maxHr = 190)

    @Test fun `fitness direction needs a clear change`() {
        val wobble = { i: Long -> if (i % 2 == 0L) 1.5 else -1.5 }
        val better = nights({ (if (it < 20) 54.0 else 60.0) + wobble(it) })
        val f = engine.fitness(better, date, measuredMax)!!
        assertEquals(Trend.FALLING, f.restingHrTrend)
        assertEquals(-6.0, f.restingHrChange!!, 0.1)
        assertEquals(15 * 190 / 54.0, (f.vo2MaxLow!! + f.vo2MaxHigh!!) / 2, 0.1)
        assertEquals(date to 54.0, f.points.last().run { this.date to restingHr })
        assertEquals(61 - 6, f.points.size)
        assertEquals(Trend.STEADY, engine.fitness(nights({ (if (it < 20) 59.5 else 60.0) + wobble(it) }), date, measuredMax)!!.restingHrTrend)
    }

    @Test fun `fitness says nothing it can't know`() {
        assertNull(engine.fitness(nights({ 60.0 }), date, UserProfile(birthYear = 2000))!!.vo2MaxLow)
        assertEquals(Fitness(emptyList(), 6, 7), engine.fitness(nights({ 60.0 }, 0L..5L), date, measuredMax))
        assertNull(engine.fitness(nights({ 60.0 }, 0L..20L), date, measuredMax)!!.run { restingHrChange ?: restingHrTrend })
    }
}
