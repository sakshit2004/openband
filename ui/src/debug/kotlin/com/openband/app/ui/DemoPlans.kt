package com.openband.app.ui

import com.openband.app.model.Goal
import com.openband.app.model.GoalKind
import com.openband.app.model.Habit
import com.openband.app.model.HabitAnswer
import com.openband.app.model.HomeWidget
import com.openband.app.model.PlanStore
import com.openband.app.model.ReminderSettings
import com.openband.app.model.Reminders
import com.openband.app.model.RestPeriod
import com.openband.app.model.Trip
import java.time.LocalDate
import kotlin.math.sin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

internal class DemoPlans(start: Plans = Plans()) : PlanStore {
    val all = MutableStateFlow(start)
    private var ids = 100L
    override fun habits() = all.map { it.habits }
    override suspend fun saveHabit(habit: Habit): Long {
        val kept = if (habit.id == 0L) habit.copy(id = ++ids) else habit
        all.value = all.value.run { copy(habits = habits.filter { it.id != kept.id } + kept) }
        return kept.id
    }
    override suspend fun deleteHabit(id: Long) { all.value = all.value.run { copy(habits.filter { it.id != id }, answers.filter { it.habitId != id }, goals.filter { it.habitId != id }) } }
    override fun habitAnswers(from: LocalDate, to: LocalDate) = all.map { p -> p.answers.filter { it.date in from..to } }
    override suspend fun answerHabit(habitId: Long, date: LocalDate, done: Boolean?) {
        all.value = all.value.run { copy(answers = answers.filter { it.habitId != habitId || it.date != date } + listOfNotNull(done?.let { HabitAnswer(habitId, date, it) })) }
    }
    override fun goals() = all.map { it.goals }
    override suspend fun saveGoal(goal: Goal): Long {
        val kept = if (goal.id == 0L) goal.copy(id = ++ids) else goal
        all.value = all.value.run { copy(goals = goals.filter { it.id != kept.id } + kept) }
        return kept.id
    }
    override suspend fun deleteGoal(id: Long) { all.value = all.value.run { copy(goals = goals.filter { it.id != id }) } }
    override fun rests() = all.map { it.rests }
    override suspend fun saveRest(rest: RestPeriod): Long {
        val kept = if (rest.id == 0L) rest.copy(id = ++ids) else rest
        all.value = all.value.run { copy(rests = (rests.filter { it.id != kept.id } + kept).sortedBy { it.from }) }
        return kept.id
    }
    val kept = MutableStateFlow<Trip?>(null)
    override fun trip() = kept
    override suspend fun saveTrip(trip: Trip?) { kept.value = trip }
    override suspend fun deleteRest(id: Long) { all.value = all.value.run { copy(rests = rests.filter { it.id != id }) } }
}

/** Two habits, four goals and a rest that is over. */
internal val demoPlans = Plans(
    listOf(Habit("No phone in bed", 0, id = 1), Habit("Read before sleep", 0, id = 2)),
    (0L..40L).filter { it % 6 != 4L }.map { HabitAnswer(1, demoToday.minusDays(it), sin(it * 1.3) > -0.4) } + (1L..20L).filter { it % 5 != 0L }.map { HabitAnswer(2, demoToday.minusDays(it), it % 3 != 0L) },
    listOf(Goal(GoalKind.SLEEP_MIN, 435.0, 2, 0, id = 11), Goal(GoalKind.STEPS, 8000.0, 5, 0, id = 12), Goal(GoalKind.WORKOUT, 1.0, 3, 0, id = 13), Goal(GoalKind.HABIT, 1.0, 5, 0, 1, 14)),
    listOf(RestPeriod(demoToday.minusDays(24), demoToday.minusDays(20), true, 21)),
)

internal class DemoReminders(settings: ReminderSettings = ReminderSettings(), allowed: Boolean = true) : Reminders {
    override val settings = MutableStateFlow(settings)
    override fun save(settings: ReminderSettings) { this.settings.value = settings }
    override val allowed = MutableStateFlow(allowed)
    override fun askPermission() { allowed.value = true }
}

internal class DemoWidget(override val canOffer: Boolean = true) : HomeWidget {
    var offered = 0
    override fun offer() { offered++ }
}

/** Three months of weighing in once a week, and two weeks of water with a day left out. */
internal fun demoBody(): DemoMeasurements = DemoMeasurements().apply {
    all.value = (12L downTo 0L).map { weight(78.4 - (12 - it) * 0.21 + sin(it * 2.0) / 3, demoToday.minusDays(it * 7).time(7, 20)) } +
        (13L downTo 0L).filter { it != 5L }.flatMap { d -> (0..(3 + d % 3).toInt()).map { water(if (it == 1) 500 else 250, demoToday.minusDays(d).time(9 + 2 * it, 0)) } }
}
