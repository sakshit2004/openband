package com.openband.app.ui

import com.openband.app.model.CycleEstimate
import com.openband.app.model.DoseAnswer
import com.openband.app.model.FoodEntry
import com.openband.app.model.FoodNumbers
import com.openband.app.model.Medicine
import com.openband.app.model.NumbersFrom
import com.openband.app.model.PlanChoice
import com.openband.app.model.sumOf
import java.time.DayOfWeek
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogsTextTest {
    private val eight = LocalTime.of(8, 0)
    private val days = setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY)
    private val monday = weekStart(demoToday)

    @Test fun `a sum says what it leaves out`() {
        val label = FoodEntry(1, "Oats", FoodNumbers(380.0, 14.0))
        val guess = FoodEntry(2, "Pizza", FoodNumbers(560.0, from = NumbersFrom.ESTIMATE))
        val words = FoodEntry(3, "Nuts")
        assertNull(sumNote(listOf(label).sumOf(FoodNumbers::kcal), listOf(label)))
        val all = listOf(label, guess, words)
        assertEquals("1 of 3 meals has no calories, so the real sum is higher. Some of it is an estimate.", sumNote(all.sumOf(FoodNumbers::kcal), all))
        assertEquals("380 kcal, 14 g protein", foodNumbers(label.numbers))
        assertEquals("About 560 kcal. An estimate", foodNumbers(guess.numbers))
        assertNull(foodNumbers(null))
        assertEquals("1 meal", foodTile(listOf(words)) {}.value)
        assertEquals(NONE, foodTile(emptyList()) {}.value)
    }

    @Test fun `a dose without an answer is not called missed`() {
        val m = Medicine("A", null, listOf(eight, LocalTime.of(20, 0)), addedMs = demoToday.minusDays(3).time(12, 0), id = 1)
        val answers = listOf(DoseAnswer(1, demoToday, eight, true), DoseAnswer(1, demoToday.minusDays(1), LocalTime.of(7, 0), false))
        assertEquals(listOf(true, null), dosesOn(demoToday, listOf(m), answers, demoZone).map { it.taken })
        assertEquals("An answer stays after its time was changed", listOf(false, true, true), dosesOn(demoToday.minusDays(1), listOf(m), answers, demoZone).map { it.planned })
        assertEquals("Nothing is expected from before it was added", emptyList<Dose>(), dosesOn(demoToday.minusDays(4), listOf(m), answers, demoZone))
        assertEquals("Only the answers of one no longer taken", 1, dosesOn(demoToday, listOf(m.copy(archived = true)), answers, demoZone).size)
        assertEquals("Last two weeks: taken 1, skipped 1", answersText(m, answers))
        assertEquals("Every day at 08:00, 20:00", scheduleText(m))
        assertEquals("When needed", scheduleText(m.copy(times = emptyList())))
        val tile = medicineTile(dosesOn(demoToday, listOf(m), answers, demoZone), true, LocalTime.of(10, 0)) {}
        assertEquals("1 of 2" to "Answered today. Next at 20:00", tile.value to tile.note)
    }

    @Test fun `the next start is a range or says why not`() {
        val start = demoToday.minusDays(11)
        fun line(e: CycleEstimate?) = cycleLine(e)
        assertEquals("An estimate of the next start needs 3 whole cycles. 1 so far.", line(CycleEstimate(listOf(start), 1, 3)))
        assertTrue(line(CycleEstimate(listOf(start), 4, 3)).startsWith("No estimate right now."))
        assertEquals("Next start: likely between 2 Apr and 8 Apr. An estimate from 4 logged cycles.", line(CycleEstimate(listOf(start), 4, 3, demoToday.plusDays(15), demoToday.plusDays(21))))
        assertEquals("Day 12", cycleHeadline(CycleEstimate(listOf(start), 1, 3), demoToday))
        assertEquals("Last start: 8 Dec 2025", cycleHeadline(CycleEstimate(listOf(demoToday.minusDays(100)), 1, 3), demoToday))
        assertEquals("Tap a day to log it.", cycleHeadline(null, demoToday))
    }

    @Test fun `the running plan grows to 25 minutes in one go`() {
        val plan = runningPlan(monday, days)
        assertEquals(24, plan.sessions.size)
        assertEquals("Walk 5 minutes first. Then run 1 minute, walk 2 minutes, 8 times.", plan.sessionsOn(monday).single().note)
        assertEquals(29, plan.sessionsOn(monday).single().minutes)
        val last = plan.sessionsOn(monday.plusWeeks(7)).single()
        assertEquals("Walk 5 minutes first. Then run 25 minutes without a break." to 30, last.note to last.minutes)
        assertTrue(plan.sessions.all { it.minutes!! <= 35 })
        assertNull("Its weeks differ, so it can't be changed as one week", picksOf(plan))
        assertNull(weekOf(plan, monday.minusDays(1)))
        assertEquals(1, weekOf(plan, monday.plusDays(6)))
        assertNull(weekOf(plan, monday.plusWeeks(8)))
    }

    @Test fun `the two strength routines take turns`() {
        val plan = strengthPlan(monday, days, 1, 2)
        assertEquals(listOf(1L, 2L, 1L, 2L, 1L, 2L), plan.sessions.take(6).map { it.routineId })
        assertNull(picksOf(plan))
    }

    @Test fun `an own plan can be read back`() {
        val picks = mapOf(DayOfWeek.TUESDAY to DayPick(routineId = 1), DayOfWeek.SUNDAY to DayPick(type = "Running", minutes = 40))
        val plan = ownPlan("Mine", monday, 5, picks)
        assertEquals(10, plan.sessions.size)
        assertEquals(picks, picksOf(plan))
    }

    @Test fun `an easier day is offered, never taken`() {
        val data = TrainingData(demoRoutines, strengthPlan(monday, days, 1, 2))
        assertTrue(offersEasier(data, demoToday, 20.0, false, emptySet()))
        assertFalse("Good enough", offersEasier(data, demoToday, 34.0, false, emptySet()))
        assertFalse("Not measured", offersEasier(data, demoToday, null, false, emptySet()))
        assertFalse("Resting", offersEasier(data, demoToday, 20.0, true, emptySet()))
        assertFalse("Done already", offersEasier(data, demoToday, 20.0, false, setOf(demoToday)))
        assertFalse("Chosen already", offersEasier(data.copy(choices = mapOf(demoToday to PlanChoice.SKIPPED)), demoToday, 20.0, false, emptySet()))
        assertFalse("Nothing planned", offersEasier(data, demoToday.plusDays(1), 20.0, false, emptySet()))
        assertEquals("Recovery is low. An easier day is possible", trainingTile(data, demoToday, 20.0, false, emptySet()) {}.note)
        assertEquals("Paused, you are resting", dayState(demoToday, null, true, emptySet()))
        assertNull("A day without a workout is not judged", dayState(demoToday.minusDays(2), null, false, emptySet()))
        assertEquals(listOf(2, 2, 2), easier(demoRoutines[0]).exercises.map { it.sets })
        assertEquals(listOf(5, 15, 15), listOf(5, 29, 30).map(::easierMinutes))
        assertEquals("Squat, 3 x 8 at 80 kg", exerciseText(demoRoutines[0].exercises[0], WeightUnit.KG))
        assertEquals("Row, 3 x 10", exerciseText(demoRoutines[0].exercises[2], WeightUnit.LB))
    }
}
