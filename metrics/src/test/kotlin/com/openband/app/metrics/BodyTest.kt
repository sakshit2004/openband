package com.openband.app.metrics

import com.openband.app.metrics.Synthetic.at
import com.openband.app.metrics.Synthetic.date
import com.openband.app.metrics.Synthetic.zone
import com.openband.app.model.CaloriesInput
import com.openband.app.model.DailyMetrics
import com.openband.app.model.HeartSample
import com.openband.app.model.Measurement
import com.openband.app.model.MeasurementKind
import com.openband.app.model.MetricsEngine
import com.openband.app.model.RecordingGap
import com.openband.app.model.Sex
import com.openband.app.model.SleepSession
import com.openband.app.model.Trip
import com.openband.app.model.UserProfile
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BodyTest {
    private val engine: MetricsEngine = HeartMetricsEngine()

    // Calories

    private val profile = UserProfile(birthYear = date.year - 25, sex = Sex.MALE, heightCm = 180.0, maxHr = 190)
    private val midnight = at(date, 0)

    private fun calories(samples: List<HeartSample>, p: UserProfile = profile, weight: Double? = 75.0, now: Long = at(date.plusDays(1), 3)) =
        engine.calories(CaloriesInput(date, zone, samples, DailyMetrics(date, restingHr = 55.0, coverage = 1.0), p, weight, now))

    @Test fun `resting calories follow the published equations`() {
        // 10 * 75 + 6.25 * 180 - 5 * 25 + 5, and 16.0 * 75 + 545.
        assertEquals(1755.0, calories(emptyList())!!.restingKcal, 0.1)
        assertEquals(1745.0, calories(emptyList(), profile.copy(heightCm = null))!!.restingKcal, 0.1)
        assertEquals(1589.0, calories(emptyList(), profile.copy(sex = Sex.FEMALE))!!.restingKcal, 0.1)
        assertEquals(1755.0 / 2, calories(emptyList(), now = at(date, 12))!!.restingKcal, 0.1)
    }

    @Test fun `only effort adds active calories`() {
        fun hour(bpm: Int) = calories(Synthetic.rate(at(date, 10), at(date, 11), bpm))!!
        assertEquals(0.0, hour(80).activeKcal)
        // (-55.0969 + 0.6309 * 150 + 0.1988 * 75 + 0.2017 * 25) / 4.184 a minute, less the resting part.
        assertEquals(60 * (14.2 - 1755 / 1440.0), hour(150).activeKcal, 5.0)
        val rising = (90..130 step 2).map { hour(it).activeKcal }
        assertTrue(rising.zipWithNext().all { (a, b) -> b >= a && b - a < 70 }, "$rising")
        assertEquals(3_600_000.0, hour(150).measuredMs.toDouble(), 5_000.0)
    }

    @Test fun `no calories without age, sex or weight`() {
        assertNull(calories(emptyList(), weight = null))
        assertNull(calories(emptyList(), profile.copy(sex = null)))
        assertNull(calories(emptyList(), profile.copy(birthYear = null)))
        assertNull(calories(emptyList(), profile.copy(birthYear = date.year - 12)), "equations are for adults")
        assertNull(calories(emptyList(), now = midnight))
    }

    // Body clock

    private fun nights(count: Long, weekendLate: Int = 0) = (0 until count).map { i ->
        val d = date.minusDays(i)
        val start = at(d.minusDays(1), 23) + (if (Regularity.isWeekend(d)) weekendLate else 0) * MINUTE
        DailyMetrics(d, sleep = SleepSession(start, start + 480 * MINUTE, confidence = 0.5), coverage = 1.0)
    }

    private val clock = engine.bodyClock(nights(28), date, zone)!!

    @Test fun `the body clock is read from usual nights`() {
        val c = engine.bodyClock(nights(28, weekendLate = 120), date, zone)!!
        assertEquals(LocalTime.of(5, 0), c.midSleep)
        assertEquals(LocalTime.of(23, 0) to LocalTime.of(7, 0), c.usualAsleep to c.usualWake)
        assertEquals(LocalTime.of(7, 0) to LocalTime.of(9, 0), c.lightFrom to c.lightTo)
        assertEquals(LocalTime.of(20, 0), c.dimFrom)
        assertEquals(LocalTime.of(14, 12), c.caffeineUntil)
        assertEquals(28, c.nights)
        assertNull(engine.bodyClock(nights(6), date, zone))
    }

    private val arrival: LocalDate = LocalDate.of(2026, 1, 20)
    private fun plan(from: String, to: String) = engine.jetLag(clock, Trip(arrival, ZoneId.of(from), ZoneId.of(to)))

    @Test fun `flying east moves the clock earlier, starting before the trip`() {
        val p = plan("America/New_York", "Europe/Berlin") // 6 hours ahead
        assertEquals(6, p.size)
        assertEquals(arrival.minusDays(3), p.first().date)
        assertEquals(LocalTime.of(22, 0), p.first().asleep)
        // On arrival the clock has moved 4 of 6 hours, so the night is still 2 hours late there.
        val first = p.single { it.date == arrival }
        assertEquals(LocalTime.of(1, 0) to LocalTime.of(9, 0), first.asleep to first.wake)
        assertEquals(LocalTime.of(9, 0) to LocalTime.of(12, 0), first.lightFrom to first.lightTo)
        assertEquals(LocalTime.of(0, 0) to LocalTime.of(6, 0), first.avoidFrom to first.avoidTo)
        assertEquals(clock.usualWake, p.last().wake)
    }

    @Test fun `flying west moves the clock later with evening light`() {
        val p = plan("Europe/Berlin", "America/New_York")
        assertEquals(4, p.size)
        val first = p.single { it.date == arrival }
        assertEquals(LocalTime.of(20, 0) to LocalTime.of(4, 0), first.asleep to first.wake)
        assertEquals(LocalTime.of(17, 0) to LocalTime.of(20, 0), first.lightFrom to first.lightTo)
        assertEquals(LocalTime.of(1, 0) to LocalTime.of(7, 0), first.avoidFrom to first.avoidTo)
        assertEquals(clock.usualAsleep, p.last().asleep)
    }

    @Test fun `every plan ends at the usual night and never asks for light and dark at once`() {
        fun minutes(from: LocalTime, to: LocalTime) = Math.floorMod(to.toSecondOfDay() - from.toSecondOfDay(), 86_400) / 60
        for (h in -12..14) {
            val p = engine.jetLag(clock, Trip(arrival, ZoneId.of("UTC"), ZoneOffset.ofHours(h)))
            if (h in -1..1) { assertTrue(p.isEmpty()); continue }
            assertTrue(p.size in 2..10, "$h: ${p.size} days")
            assertEquals(clock.usualAsleep to clock.usualWake, p.last().asleep to p.last().wake, "$h")
            assertTrue(p.zipWithNext().all { (a, b) -> b.date == a.date.plusDays(1) })
            for (d in p) {
                val gap = minutes(d.lightFrom, d.avoidFrom)
                assertTrue(gap >= minutes(d.lightFrom, d.lightTo) && gap + minutes(d.avoidFrom, d.avoidTo) <= 1440, "$h $d")
                val sleep = minutes(d.lightFrom, d.asleep)
                assertTrue(sleep >= minutes(d.lightFrom, d.lightTo) && sleep + minutes(d.asleep, d.wake) <= 1440, "$h $d")
            }
        }
        assertTrue(plan("Europe/Berlin", "Europe/Athens").isEmpty())
    }

    @Test fun `a short stay isn't worth moving the clock for`() {
        fun plan(days: Long?) =
            engine.jetLag(clock, Trip(arrival, ZoneId.of("Europe/Berlin"), ZoneId.of("America/New_York"), days?.let(arrival::plusDays)))
        assertTrue(plan(2).isEmpty())
        assertEquals(plan(null), plan(3))
        assertEquals(4, plan(3).size)
    }

    // Phone use before the night

    private val asleep = at(date.minusDays(1), 23)
    private val today = DailyMetrics(date, sleep = SleepSession(asleep, asleep + 480 * MINUTE, confidence = 0.5), coverage = 1.0)
    private fun phone(minutesBefore: Int, on: Boolean) =
        Measurement(asleep - minutesBefore * MINUTE, MeasurementKind.PHONE_IN_USE, if (on) 1.0 else 0.0, "phone")

    private fun screen(vararg phone: Measurement, gaps: List<RecordingGap> = emptyList()) = engine.screenTime(today, phone.toList(), gaps)
    private fun gap(from: Int, to: Int) = RecordingGap(asleep - from * MINUTE, asleep - to * MINUTE)

    @Test fun `phone use before sleep is added up`() {
        val s = screen(phone(150, true), phone(100, false), phone(60, true), phone(25, false))!!
        assertEquals(20 + 35 to 25, s.minutes to s.lastUseToSleepMin)
        assertEquals(0 to null, screen(phone(300, false))!!.run { minutes to lastUseToSleepMin })
        assertEquals(30 to 0, screen(phone(300, false), phone(30, true))!!.run { minutes to lastUseToSleepMin })
    }

    @Test fun `phone use is unknown where nothing was recorded`() {
        assertNull(screen())
        assertNull(screen(phone(50, false)), "first known 50 minutes before")
        assertNull(screen(phone(300, false), gaps = listOf(gap(110, 40))))
        // Use that runs into a gap counts up to it, and the last use isn't known any more.
        val s = screen(phone(300, false), phone(60, true), phone(20, false), gaps = listOf(gap(50, 20)))!!
        assertEquals(10 to null, s.minutes to s.lastUseToSleepMin)
        assertNull(engine.screenTime(DailyMetrics(date, coverage = 1.0), listOf(phone(300, false)), emptyList()))
    }
}
