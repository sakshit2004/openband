package com.openband.app.ui

import com.openband.app.model.DayCalories
import com.openband.app.model.JetLagDay
import com.openband.app.model.JournalEntry
import com.openband.app.model.JournalKind
import com.openband.app.model.Measurement
import com.openband.app.model.MeasurementKind
import com.openband.app.model.RouteAccess
import com.openband.app.model.RoutePoint
import com.openband.app.model.Sex
import com.openband.app.model.Trip
import com.openband.app.model.UserProfile
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OutsideTextTest {
    private fun point(s: Int, east: Double, accuracy: Double = 5.0) = RoutePoint(s * 1000L, 0.0, east, accuracy)

    @Test fun `a route breaks where the signal was lost and leaves rough positions out`() {
        val lines = routeLines(listOf(point(0, 0.0), point(5, 0.001), point(10, 0.5, 200.0), point(15, 0.002), point(90, 0.01), point(95, 0.011)))
        assertEquals(listOf(3, 2), lines.map { it.size })
        assertEquals(111.3, lines[0][1].east, 0.1)
        assertEquals(emptyList<Any>(), routeLines(emptyList()))
    }

    @Test fun `pace on foot and speed on a bike`() {
        assertEquals("5:30" to "per km", paceText(330_400.0, "Running"))
        assertEquals("24.0" to "km/h", paceText(150_000.0, "Cycling"))
        assertNull(paceText(null, "Running"))
        assertEquals("640 m", distanceText(640.4))
        assertEquals("5.42 km", distanceText(5420.0))
    }

    @Test fun `says why there is no route`() {
        assertNull(routeStatus(RouteAccess.ALLOWED, false, false))
        assertEquals("Recording your route.", routeStatus(RouteAccess.ALLOWED, true, true))
        assertTrue(routeStatus(RouteAccess.NEEDS_PERMISSION, true, false)!!.contains("doesn't allow"))
    }

    @Test fun `a new weight does not change earlier days`() {
        val entries = listOf(weight(80.0, demoToday.minusDays(10).time(8, 0)), weight(76.0, demoToday.time(8, 0)))
        val profile = UserProfile(weightKg = 70.0)
        assertEquals(76.0, weightOn(demoToday, entries, profile, demoZone))
        assertEquals(80.0, weightOn(demoToday.minusDays(1), entries, profile, demoZone))
        assertEquals("Before the first entry that one counts", 80.0, weightOn(demoToday.minusDays(30), entries, profile, demoZone))
        assertEquals(70.0, weightOn(demoToday, emptyList(), profile, demoZone))
        assertNull(weightOn(demoToday, emptyList(), UserProfile(), demoZone))
    }

    @Test fun `calories name only what is missing`() {
        assertEquals("your birth year, sex and weight", caloriesNeed(UserProfile(), null))
        assertEquals("your weight", caloriesNeed(UserProfile(birthYear = 1990, sex = Sex.MALE), null))
        assertNull(caloriesNeed(UserProfile(birthYear = 1990, sex = Sex.MALE), 70.0))
    }

    @Test fun `a night on the strip is in one piece and noon splits`() {
        assertEquals(1, stripParts(LocalTime.of(23, 0), LocalTime.of(7, 0)).size)
        assertEquals(listOf(0.875f to 1f, 0f to 0.125f), stripParts(LocalTime.of(9, 0), LocalTime.of(15, 0)))
    }

    @Test fun `taps close together are one mark until an entry explains them`() {
        fun tap(ms: Long) = Measurement(ms, MeasurementKind.TAP, 1.0, "band")
        val taps = listOf(tap(0), tap(3_000), tap(10 * MINUTE))
        assertEquals(listOf(2, 1), marks(taps, emptyList()).map { it.size })
        assertEquals(listOf(1), marks(taps, listOf(JournalEntry(0, JournalKind.NOTE, 1.0, "x"))).map { it.size })
    }

    @Test fun `home times are hidden only while away`() {
        val trip = Trip(demoToday, ZoneId.of("America/Denver"), ZoneId.of("Asia/Tokyo"))
        val plan = listOf(LocalTime.NOON.let { JetLagDay(demoToday.plusDays(3), it, it, it, it, it, it) })
        assertEquals(listOf(false, true, true, false), listOf(-1L, 0L, 3L, 4L).map { isAway(trip, plan, demoToday.plusDays(it)) })
        val back = trip.copy(back = demoToday.plusDays(2))
        assertEquals(listOf(true, false), listOf(1L, 2L).map { isAway(back, emptyList(), demoToday.plusDays(it)) })
        assertEquals(false, isAway(trip.copy(to = trip.from), plan, demoToday))
        assertEquals(false, isAway(null, plan, demoToday))
    }

    @Test fun `calories say when much of the day is missing`() {
        val low = DayCalories(1100.0, 100.0, 60 * MINUTE)
        assertEquals("At least 1,200", caloriesTile(low, 180 * MINUTE, null) {}.value)
        assertEquals("1,200", caloriesTile(low, 120 * MINUTE, null) {}.value)
    }

    @Test fun `half a blood pressure reading is left out`() {
        fun m(ms: Long, kind: String, v: Double) = Measurement(ms, kind, v, HEALTH_CONNECT)
        assertEquals(listOf(Triple(1L, 120, 80)), pressures(listOf(m(1, MeasurementKind.BLOOD_PRESSURE_UPPER, 120.0), m(1, MeasurementKind.BLOOD_PRESSURE_LOWER, 80.0), m(2, MeasurementKind.BLOOD_PRESSURE_UPPER, 130.0))).map { Triple(it.timeMs, it.upper, it.lower) })
    }

    @Test fun `time difference follows summer time`() {
        val home = ZoneId.of("America/Denver")
        val india = ZoneId.of("Asia/Kolkata")
        assertEquals("12.5 hours ahead of home.", aheadText(Trip(LocalDate.of(2026, 1, 10), home, india)))
        assertEquals("11.5 hours ahead of home.", aheadText(Trip(LocalDate.of(2026, 7, 10), home, india)))
        assertEquals("The same time as at home.", aheadText(Trip(LocalDate.of(2026, 7, 10), home, home)))
    }

    @Test fun `finds cities first and countries too`() {
        val all = listOf(ZoneChoice("a", "Kolkata", "India"), ZoneChoice("b", "Indiana", "United States"), ZoneChoice("c", "Tokyo", "Japan"))
        assertEquals(listOf("b", "a"), findZones(all, "ind").map { it.id })
        assertEquals(emptyList<Any>(), findZones(all, "i"))
    }
}
