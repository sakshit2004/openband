package com.openband.app

import com.openband.app.model.Goal
import com.openband.app.model.GoalKind
import com.openband.app.model.Habit
import com.openband.app.model.HabitAnswer
import com.openband.app.model.PersonalItem
import com.openband.app.model.PersonalKind
import com.openband.app.model.RestPeriod
import com.openband.app.model.Trip
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SavedPlansTest {
    private val rows = FakeRows()
    private val changed = mutableListOf<LocalDate>()
    private val plans = SavedPlans(rows) { changed += it }
    private val day = LocalDate.of(2026, 3, 1)

    @Test fun `there is one trip at a time`() = runBlocking {
        val trip = Trip(day, ZoneId.of("America/Denver"), ZoneId.of("Asia/Kolkata"), day.plusDays(9))
        plans.saveTrip(trip.copy(back = null))
        assertEquals(trip.copy(back = null), plans.trip().first())
        plans.saveTrip(trip)
        assertEquals(trip, plans.trip().first())
        assertEquals(1, rows.rows.value.size)
        plans.saveTrip(null)
        assertEquals(emptyList<PersonalItem>(), rows.rows.value)
    }

    @Test fun `habits are answered once a day, and go with their answers and goals`() = runBlocking {
        val id = plans.saveHabit(Habit("Stretch \"well\"", 5))
        assertEquals(Habit("Stretch \"well\"", 5, id = id), plans.habits().first().single())
        plans.answerHabit(id, day, false)
        plans.answerHabit(id, day, true)
        plans.answerHabit(id, day.plusDays(1), false)
        assertEquals(listOf(HabitAnswer(id, day, true)), plans.habitAnswers(day.minusDays(9), day).first())
        plans.answerHabit(id, day.plusDays(1), null)
        assertEquals(1, plans.habitAnswers(day, day.plusDays(9)).first().size)

        val goal = Goal(GoalKind.HABIT, 1.0, 4, 6, id)
        assertEquals(goal.copy(id = plans.saveGoal(goal)), plans.goals().first().single())
        val steps = Goal(GoalKind.STEPS, 8000.0, 5, 7)
        plans.saveGoal(steps)
        plans.deleteHabit(id)
        assertEquals(listOf(steps), plans.goals().first().map { it.copy(id = 0) })
        assertEquals(1, rows.rows.value.size)
    }

    @Test fun `only a rest that changes what is usual rescores days`() = runBlocking {
        val id = plans.saveRest(RestPeriod(day, null))
        assertEquals(RestPeriod(day, null, id = id), plans.rests().first().single())
        assertEquals(emptyList<LocalDate>(), changed)
        plans.saveRest(RestPeriod(day.plusDays(2), day.plusDays(4), true, id))
        plans.saveRest(RestPeriod(day.plusDays(3), day.plusDays(4), true, id))
        plans.deleteRest(id)
        assertEquals(listOf(2L, 2L, 3L).map(day::plusDays), changed)
        assertEquals(emptyList<RestPeriod>(), plans.rests().first())
    }

    @Test fun `rows that can't be read are skipped and kept`() = runBlocking {
        rows.savePersonal(PersonalItem(PersonalKind.GOAL, 1, """{"kind":"SOMETHING_NEW","target":1,"days":1}"""))
        assertEquals(emptyList<Goal>(), plans.goals().first())
        assertEquals(1, rows.rows.value.size)
    }
}
