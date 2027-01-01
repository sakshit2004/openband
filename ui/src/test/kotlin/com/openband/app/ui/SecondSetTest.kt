package com.openband.app.ui

import com.openband.app.model.TrainingLoad
import com.openband.app.model.StrainTarget
import com.openband.app.model.EnergyPoint
import com.openband.app.model.DailyMetrics
import com.openband.app.model.ImportResult
import com.openband.app.model.ImportedDay
import com.openband.app.model.ImportedSleep
import com.openband.app.model.LoggedWorkout
import com.openband.app.model.Measurement
import com.openband.app.model.MeasurementKind
import com.openband.app.model.StrengthSet
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SecondSetTest {
    private val zone = ZoneId.of("America/Denver")
    private val day = LocalDate.of(2026, 11, 2)
    private fun at(date: LocalDate, hour: Int) = date.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
    private fun steps(date: LocalDate, hour: Int, n: Double) = Measurement(at(date, hour), MeasurementKind.STEPS, n, "phone")

    @Test fun `a day without steps is absent and a day of zero is not`() {
        val days = stepDays(listOf(steps(day, 8, 400.0), steps(day, 23, 12.0), steps(day.plusDays(1), 0, 0.0)), zone)
        assertEquals(mapOf(day to 412, day.plusDays(1) to 0), days)
        assertEquals(listOf(null, 400, null), stepHours(listOf(steps(day, 8, 400.0)), day, zone).subList(7, 10))
    }

    @Test fun `the best set is the heaviest, then the one with most reps`() {
        fun set(name: String, kg: Double?, reps: Int, id: Long) = StrengthSet(1, name, reps, kg, id, id)
        val sets = listOf(set("Squat", 100.0, 3, 1), set("squat ", 100.0, 5, 2), set("Squat", 90.0, 12, 3), set("Pull-up", null, 9, 4), set("Pull-up", 5.0, 2, 5))
        assertEquals(2L, best(sets, "Squat")?.id)
        assertEquals(5L, best(sets, "Pull-up")?.id)
        assertEquals(listOf("Pull-up", "Squat"), exercises(sets))
        assertEquals(100.0 * 3 + 100 * 5 + 90 * 12 + 10, volumeKg(sets), 0.001)
        assertNull(best(sets, "Row"))
    }

    @Test fun `weights keep their size in both units`() {
        assertEquals("225 lb x 5", setText(StrengthSet(1, "Squat", 5, readWeight("225", WeightUnit.LB).getOrThrow(), 0), WeightUnit.LB))
        assertEquals(62.5, readWeight("62,5", WeightUnit.KG).getOrThrow()!!, 0.0)
        assertNull(readWeight(" ", WeightUnit.KG).getOrThrow())
        listOf("0", "-5", "x", "NaN", "1e9").forEach { assertTrue(it, readWeight(it, WeightUnit.KG).isFailure) }
        listOf("0", "", "1.5", "1000").forEach { assertNull(readReps(it)) }
    }

    @Test fun `a date with two entries counts once`() {
        fun entry(startMs: Long, asleep: Int?) = ImportedDay("Whoop", day, startMs, sleep = asleep?.let { ImportedSleep(startMs, startMs + 1, asleepMin = it) })
        assertEquals(420, mainDays(listOf(entry(1, null), entry(2, 420), entry(3, 60))).getValue(day).sleep?.asleepMin)
    }

    @Test fun `the step average leaves out today and days without a record`() {
        assertEquals("5,000 a day on average, over 3 full days.", stepsAverage(listOf(4000, null, 5000, 6000, 100)))
        assertEquals("An average appears after three full days.", stepsAverage(listOf(4000, 5000, 100)))
    }

    @Test fun `all days start at the oldest one`() {
        assertEquals(14, allDays(null, day))
        assertEquals(14, allDays(day.minusDays(2), day))
        assertEquals(481, allDays(day.minusDays(480), day))
    }

    @Test fun `an import says what came in and what is missing`() {
        assertNull(importText(null))
        val some = ImportResult.Imported("Whoop", day, day, 1, 0, 2, 0, 1)
        assertEquals("Brought in 1 day, 2 workouts. From 2 Nov 2026 to 2 Nov 2026. 1 row was left out, because the times made no sense.", importText(some))
        assertTrue(importText(some.copy(from = null, to = null, days = 0))!!.endsWith("pick all of them together."))
        assertEquals("The files held nothing to bring in.", importText(ImportResult.Imported("Whoop", null, null, 0, 0, 0, 0, 0)))
    }

    @Test fun `undoing the delete of a running workout brings its sets back`() = runBlocking {
        val running = LoggedWorkout(1_000, null, STRENGTH, id = 7)
        val log = DemoLog(running)
        val sets = DemoStrength(StrengthSet(7, "Squat", 5, 60.0, 2_000, 1))
        val undo = log.dismiss(WorkoutItem(1_000, 9_000, STRENGTH, running, null), sets)
        sets.all.value = emptyList() // what the store does with the workout
        undo()
        assertEquals(log.all.value.single().id, sets.all.value.single().workoutId)
    }

    @Test fun `energy is only called current when it is`() {
        val points = energyDay(14)
        val end = points.last().endMs
        assertNull(energyNow(points, end + 30 * MINUTE)!!.since)
        assertEquals(end, energyNow(points, end + 31 * MINUTE)!!.since)
        fun missing(n: Int) = points.mapIndexed { i, p -> if (i >= points.size - n) p.copy(level = null) else p }
        assertNull(energyNow(missing(1), end)!!.since)
        assertEquals(end - 90 * MINUTE, energyNow(missing(6), end)!!.since)
        assertNull("The engine stops here", energyNow(missing(7), end))
        assertNull(energyNow(emptyList(), end))
    }

    @Test fun `no range to aim for when both ends are the same`() {
        assertTrue(targetText(StrainTarget(0.0, 0.04)).startsWith("Your usual days are easy"))
        assertTrue(targetText(StrainTarget(8.0, 8.0)).startsWith("Your usual days are too much alike"))
        assertTrue(targetText(StrainTarget(0.0, 2.1)).startsWith("Aim for 0.0 to 2.1 today."))
    }

    @Test fun `training load says what is missing`() {
        val rows = listOf(DailyMetrics(day, strain = 8.0, coverage = 1.0))
        assertEquals("12 of 20 days", loadNeeds(TrainingLoad(null, null, 12, 20), rows))
        assertEquals("Needs 5 of the last 7 days", loadNeeds(TrainingLoad(null, null, 22, 20), rows))
        assertEquals("No strain to compare yet", loadNeeds(TrainingLoad(null, null, 22, 20), rows.map { it.copy(strain = 0.0) }))
        assertNull(loadNeeds(TrainingLoad(0.1, 0.0, 22, 20), rows))
        assertEquals("You are back to your usual level.", recoveryText(0.4))
    }
}

/** From 7:00 until [hour], falling slowly. */
internal fun energyDay(hour: Int): List<EnergyPoint> = (demoToday.time(7, 0) until demoToday.time(hour, 0) step 15 * MINUTE).mapIndexed { i, t -> EnergyPoint(t, t + 15 * MINUTE, 92.0 - i * 0.6) }
