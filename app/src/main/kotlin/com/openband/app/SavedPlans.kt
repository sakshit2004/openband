package com.openband.app

import com.openband.app.model.Goal
import com.openband.app.model.GoalKind
import com.openband.app.model.Habit
import com.openband.app.model.HabitAnswer
import com.openband.app.model.PersonalItem
import com.openband.app.model.PersonalKind
import com.openband.app.model.PersonalStore
import com.openband.app.model.PlanStore
import com.openband.app.model.RestPeriod
import com.openband.app.model.Trip
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Keeps plans as rows of the general store. */
class SavedPlans(
    private val store: PersonalStore,
    /** Called when what counts as usual has changed from that date on. */
    private val onUsualChanged: (LocalDate) -> Unit,
) : PlanStore {
    private val lock = Mutex()

    override fun habits() = store.all(PersonalKind.HABIT, ::habit)
    override suspend fun saveHabit(habit: Habit) =
        store.save(PersonalKind.HABIT, habit.addedMs, habit.id) { put("name", habit.name).put("archived", habit.archived) }

    override suspend fun deleteHabit(id: Long) = lock.withLock {
        store.personal(PersonalKind.HABIT_ANSWER).first().filter { answer(it)?.habitId == id }.forEach { store.deletePersonal(it.id) }
        store.personal(PersonalKind.GOAL).first().filter { goal(it)?.habitId == id }.forEach { store.deletePersonal(it.id) }
        store.deletePersonal(id)
    }

    override fun habitAnswers(from: LocalDate, to: LocalDate): Flow<List<HabitAnswer>> =
        store.onDates(PersonalKind.HABIT_ANSWER, from, to, ::answer)

    override suspend fun answerHabit(habitId: Long, date: LocalDate, done: Boolean?) = lock.withLock {
        val before = store.personal(PersonalKind.HABIT_ANSWER, date.asTime(), date.plusDays(1).asTime()).first().filter { answer(it)?.habitId == habitId }
        if (done == null) before.forEach { store.deletePersonal(it.id) }
        else store.save(PersonalKind.HABIT_ANSWER, date.asTime(), before.firstOrNull()?.id ?: 0) { put("habit", habitId).put("done", done) }
        Unit
    }

    override fun goals() = store.all(PersonalKind.GOAL, ::goal)
    override suspend fun saveGoal(goal: Goal) = store.save(PersonalKind.GOAL, goal.addedMs, goal.id) {
        put("kind", goal.kind.name).put("target", goal.target).put("days", goal.daysPerWeek).putOpt("habit", goal.habitId)
    }
    override suspend fun deleteGoal(id: Long) = store.deletePersonal(id)

    override fun rests() = store.all(PersonalKind.REST, ::rest)

    override suspend fun saveRest(rest: RestPeriod): Long {
        val before = rests().first().find { it.id == rest.id && rest.id != 0L }
        val id = store.save(PersonalKind.REST, rest.from.asTime(), rest.id) { put("to", rest.to?.toEpochDay()).put("leaveOut", rest.leaveOutOfUsual) }
        listOfNotNull(before, rest).filter { it.leaveOutOfUsual }.minOfOrNull { it.from }?.let(onUsualChanged)
        return id
    }

    override suspend fun deleteRest(id: Long) {
        val before = rests().first().find { it.id == id }
        store.deletePersonal(id)
        if (before?.leaveOutOfUsual == true) onUsualChanged(before.from)
    }

    override fun trip() = store.all(PersonalKind.TRIP, ::trip).map { it.lastOrNull() }

    override suspend fun saveTrip(trip: Trip?): Unit = lock.withLock {
        store.personal(PersonalKind.TRIP).first().forEach { store.deletePersonal(it.id) }
        if (trip != null) store.save(PersonalKind.TRIP, trip.arrival.asTime(), 0) {
            put("from", trip.from.id).put("to", trip.to.id).putOpt("back", trip.back?.toEpochDay())
        }
    }

    private fun habit(item: PersonalItem) = item.read { Habit(getString("name"), item.timeMs, optBoolean("archived"), item.id) }
    private fun answer(item: PersonalItem) = item.read { HabitAnswer(getLong("habit"), item.date(), getBoolean("done")) }
    private fun goal(item: PersonalItem) = item.read {
        Goal(GoalKind.valueOf(getString("kind")), getDouble("target"), getInt("days"), item.timeMs, longOrNull("habit"), item.id)
    }
    private fun rest(item: PersonalItem) = item.read {
        RestPeriod(item.date(), longOrNull("to")?.let(LocalDate::ofEpochDay), optBoolean("leaveOut"), item.id)
    }

    private fun trip(item: PersonalItem) = item.read {
        Trip(item.date(), ZoneId.of(getString("from")), ZoneId.of(getString("to")), longOrNull("back")?.let(LocalDate::ofEpochDay))
    }
}
