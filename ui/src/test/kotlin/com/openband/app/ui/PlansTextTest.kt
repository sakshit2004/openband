package com.openband.app.ui

import com.openband.app.model.DailyMetrics
import com.openband.app.model.Draft
import com.openband.app.model.Goal
import com.openband.app.model.GoalKind
import com.openband.app.model.Habit
import com.openband.app.model.HabitAnswer
import com.openband.app.model.RestPeriod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The sample day is a Wednesday. */
class PlansTextTest {
    private val today = demoToday
    private val monday = today.minusDays(2)
    private fun row(back: Long, strain: Double? = null, coverage: Double = 1.0) = DailyMetrics(today.minusDays(back), strain = strain, coverage = coverage)
    private fun facts(vararg rows: DailyMetrics) = DayFacts(rows.associateBy { it.date }, mapOf(monday to 9000, monday.plusDays(1) to 500), setOf(monday))

    @Test fun `a goal tells missed days from unknown ones`() {
        assertEquals(monday, weekStart(today))
        val open = List(4) { DayMark.OPEN }
        assertEquals(listOf(DayMark.REACHED, DayMark.MISSED, DayMark.OPEN) + open, marks(Goal(GoalKind.STEPS, 8000.0, 5, 0), Plans(), facts(), today))
        assertEquals(listOf(DayMark.UNKNOWN, DayMark.MISSED, DayMark.REACHED) + open, marks(Goal(GoalKind.STRAIN, 10.0, 5, 0), Plans(), facts(row(1, 4.0), row(0, 12.0)), today))
        val workout = Goal(GoalKind.WORKOUT, 1.0, 5, 0)
        assertEquals("Logged counts, and nothing recorded is not a miss", listOf(DayMark.REACHED, DayMark.UNKNOWN, DayMark.OPEN) + open, marks(workout, Plans(), facts(), today))
        assertEquals(DayMark.MISSED, marks(workout, Plans(), facts(row(1)), today)[1])
        assertEquals(DayMark.UNKNOWN, marks(workout, Plans(), facts(row(1, coverage = 0.3)), today)[1])
        assertEquals(DayMark.UNKNOWN, marks(Goal(GoalKind.STRAIN, 10.0, 5, 0), Plans(), facts(row(1, 4.0, 0.3)), today)[1])
    }

    @Test fun `resting days are not missed, and reached ones still count`() {
        val plans = Plans(rests = listOf(RestPeriod(monday, null)))
        assertEquals(listOf(DayMark.REACHED) + List(6) { DayMark.REST }, marks(Goal(GoalKind.STEPS, 8000.0, 5, 0), plans, facts(), today))
    }

    @Test fun `a habit counts its own answers only`() {
        val plans = Plans(listOf(Habit("Read", 0, id = 1)), listOf(HabitAnswer(1, monday, true), HabitAnswer(2, monday.plusDays(1), true), HabitAnswer(1, today, false)))
        val goal = Goal(GoalKind.HABIT, 1.0, 1, 0, habitId = 1)
        assertEquals(listOf(DayMark.REACHED, DayMark.UNKNOWN, DayMark.OPEN), marks(goal, plans, facts(), today).take(3))
        assertEquals("Reached: 1 day, and you wanted 1", goalNote(goal, marks(goal, plans, facts(), today), false))
        assertEquals("1 of 1", planTile(plans, facts(), today) {}.value)
    }

    @Test fun `the streak ends at the first day that was not recorded`() {
        assertEquals(2, streak(listOf(row(4), row(3, coverage = 0.3), row(2), row(1), row(0)), today))
        assertEquals(0, streak(listOf(row(0), row(2)), today))
    }

    @Test fun `water and weight in words`() {
        assertEquals(listOf("250 ml", "1 l", "1.25 l"), listOf(250.0, 1000.0, 1250.0).map(::waterText))
        val then = weight(80.0, today.minusDays(28).time(8, 0))
        val now = weight(78.5, today.time(8, 0))
        assertEquals("1.5 kg less than on 18 Feb 2026", weightChange(listOf(then, now), WeightUnit.KG, demoZone))
        assertNull("Too close together", weightChange(listOf(weight(80.0, today.minusDays(3).time(8, 0)), now), WeightUnit.KG, demoZone))
    }

    @Test fun `what the assistant wants to save`() {
        assertEquals(DraftText("Water", "250 ml", "18:04 today, \"a glass\""), draftText(Draft.Measured(water(250, today.time(18, 4)), "a glass"), demoNow, demoZone))
        assertEquals(DraftText("Weight", "72.4 kg", "08:00 yesterday"), draftText(Draft.Measured(weight(72.4, today.minusDays(1).time(8, 0)), ""), demoNow, demoZone))
        assertEquals(DraftText("Read", "No", "Habit, yesterday"), draftText(Draft.HabitDone(Habit("Read", 0, id = 1), HabitAnswer(1, today.minusDays(1), false)), demoNow, demoZone))
    }
}
