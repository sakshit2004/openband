package com.openband.app

import com.openband.app.model.PersonalItem
import com.openband.app.model.PersonalKind
import com.openband.app.model.PersonalStore
import com.openband.app.model.PlanChoice
import com.openband.app.model.PlannedSession
import com.openband.app.model.Routine
import com.openband.app.model.RoutineExercise
import com.openband.app.model.TrainingPlan
import com.openband.app.model.TrainingStore
import java.time.DayOfWeek
import java.time.LocalDate
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

class SavedTraining(private val store: PersonalStore, private val nowMs: () -> Long = System::currentTimeMillis) : TrainingStore {
    private val lock = Mutex()

    override fun routines() = store.all(PersonalKind.ROUTINE, ::routine)

    override suspend fun saveRoutine(routine: Routine) = store.save(PersonalKind.ROUTINE, routine.addedMs, routine.id) {
        put("name", routine.name).put("archived", routine.archived)
        put("exercises", JSONArray(routine.exercises.map { JSONObject().put("name", it.name).put("sets", it.sets).put("reps", it.reps).putOpt("kg", it.weightKg) }))
    }

    override suspend fun deleteRoutine(id: Long) = lock.withLock {
        store.personal(PersonalKind.ROUTINE_START).first().filter { start(it)?.second == id }.forEach { store.deletePersonal(it.id) }
        store.deletePersonal(id)
    }

    override fun routineOf(workoutId: Long) = combine(store.all(PersonalKind.ROUTINE_START, ::start), routines()) { starts, routines ->
        val id = starts.lastOrNull { it.first == workoutId }?.second
        routines.find { it.id == id }
    }

    override suspend fun startRoutine(workoutId: Long, routineId: Long): Unit = lock.withLock {
        store.personal(PersonalKind.ROUTINE_START).first().filter { start(it)?.first == workoutId }.forEach { store.deletePersonal(it.id) }
        store.save(PersonalKind.ROUTINE_START, nowMs(), 0) { put("workout", workoutId).put("routine", routineId) }
    }

    override fun trainingPlan() = store.all(PersonalKind.TRAINING_PLAN, ::plan).map { it.lastOrNull() }

    override suspend fun saveTrainingPlan(plan: TrainingPlan?): Unit = lock.withLock {
        listOf(PersonalKind.TRAINING_PLAN, PersonalKind.PLAN_CHOICE).forEach { kind -> store.personal(kind).first().forEach { store.deletePersonal(it.id) } }
        if (plan != null) store.save(PersonalKind.TRAINING_PLAN, plan.start.asTime(), 0) {
            put("name", plan.name).put("weeks", plan.weeks)
            put("sessions", JSONArray(plan.sessions.map {
                JSONObject().put("week", it.week).put("weekday", it.weekday.value).putOpt("routine", it.routineId).putOpt("type", it.type).putOpt("minutes", it.minutes).putOpt("note", it.note)
            }))
        }
    }

    override fun planChoices() = store.all(PersonalKind.PLAN_CHOICE, ::choice).map { it.toMap() }

    override suspend fun choose(date: LocalDate, choice: PlanChoice?): Unit = lock.withLock {
        val before = store.personal(PersonalKind.PLAN_CHOICE, date.asTime(), date.plusDays(1).asTime()).first()
        if (choice == null) before.forEach { store.deletePersonal(it.id) }
        else store.save(PersonalKind.PLAN_CHOICE, date.asTime(), before.firstOrNull()?.id ?: 0) { put("choice", choice.name) }
    }

    private fun routine(item: PersonalItem) = item.read {
        Routine(getString("name"), getJSONArray("exercises").objects { RoutineExercise(getString("name"), getInt("sets"), getInt("reps"), doubleOrNull("kg")) }, item.timeMs, optBoolean("archived"), item.id)
    }
    private fun start(item: PersonalItem) = item.read { getLong("workout") to getLong("routine") }
    private fun choice(item: PersonalItem) = item.read { item.date() to PlanChoice.valueOf(getString("choice")) }
    private fun plan(item: PersonalItem) = item.read {
        TrainingPlan(getString("name"), item.date(), getInt("weeks"), getJSONArray("sessions").objects {
            PlannedSession(getInt("week"), DayOfWeek.of(getInt("weekday")), longOrNull("routine"), textOrNull("type"), longOrNull("minutes")?.toInt(), textOrNull("note"))
        })
    }

    private fun <T> JSONArray.objects(read: JSONObject.() -> T): List<T> = (0 until length()).map { getJSONObject(it).read() }
}
