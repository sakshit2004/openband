package com.openband.app.ui

import com.openband.app.model.Bleeding
import com.openband.app.model.CycleDay
import com.openband.app.model.CycleEstimate
import com.openband.app.model.CycleLog
import com.openband.app.model.DoseAnswer
import com.openband.app.model.FoodEntry
import com.openband.app.model.FoodLog
import com.openband.app.model.FoodNumbers
import com.openband.app.model.Medicine
import com.openband.app.model.MedicineLog
import com.openband.app.model.NumbersFrom
import com.openband.app.model.PlanChoice
import com.openband.app.model.Routine
import com.openband.app.model.RoutineExercise
import com.openband.app.model.TrainingPlan
import com.openband.app.model.TrainingStore
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

private fun <T> List<T>.nextId(id: (T) -> Long) = (maxOfOrNull(id) ?: 0) + 1

internal class DemoFood(vararg entries: FoodEntry) : FoodLog {
    val all = MutableStateFlow(entries.toList().mapIndexed { i, e -> e.copy(id = i + 1L) })
    override fun foods(startMs: Long, endMs: Long) = all.map { l -> l.filter { it.timeMs in startMs until endMs }.sortedBy { it.timeMs } }
    override suspend fun saveFood(entry: FoodEntry): Long {
        // Like the real one, where a changed entry gets a new id.
        val id = all.value.nextId { it.id }
        all.value = all.value.filter { entry.id == 0L || it.id != entry.id } + entry.copy(id = id)
        return id
    }
    override suspend fun deleteFood(id: Long) { all.value = all.value.filter { it.id != id } }
}

/** Two weeks of made-up meals. Today holds one of each: from a label, estimated, and without numbers. */
internal fun demoFood() = DemoFood(
    *(1L..13L).filter { it != 5L }.flatMap { d ->
        listOf(
            FoodEntry(demoToday.minusDays(d).time(8, 0), "Oats with berries", FoodNumbers(380.0, 14.0, 60.0, 9.0)),
            FoodEntry(demoToday.minusDays(d).time(13, 0), "Lentil soup and bread", FoodNumbers(520.0 + d * 20, 24.0, 78.0, 11.0)),
            FoodEntry(demoToday.minusDays(d).time(19, 0), "Pasta with vegetables", FoodNumbers(700.0 - d * 15, 22.0, 104.0, 18.0, NumbersFrom.ESTIMATE)),
        )
    }.toTypedArray(),
    FoodEntry(demoToday.time(8, 5), "Oats with berries", FoodNumbers(380.0, 14.0, 60.0, 9.0)),
    FoodEntry(demoToday.time(12, 40), "Two slices of pizza, eaten on the way", FoodNumbers(kcal = 560.0, from = NumbersFrom.ESTIMATE)),
    FoodEntry(demoToday.time(15, 10), "A handful of nuts"),
)

internal class DemoMedicines(medicines: List<Medicine> = emptyList(), answers: List<DoseAnswer> = emptyList()) : MedicineLog {
    val all = MutableStateFlow(medicines)
    val answers = MutableStateFlow(answers)
    override fun medicines() = all
    override suspend fun saveMedicine(medicine: Medicine): Long {
        val id = if (medicine.id != 0L) medicine.id else all.value.nextId { it.id }
        all.value = (all.value.filter { it.id != id } + medicine.copy(id = id)).sortedBy { it.id }
        return id
    }
    override suspend fun deleteMedicine(id: Long) { all.value = all.value.filter { it.id != id }; answers.value = answers.value.filter { it.medicineId != id } }
    override fun doses(from: LocalDate, to: LocalDate) = answers.map { l -> l.filter { it.date in from..to }.sortedWith(compareBy({ it.date }, { it.time })) }
    override suspend fun answerDose(medicineId: Long, date: LocalDate, time: LocalTime, taken: Boolean?) {
        answers.value = answers.value.filter { it.medicineId != medicineId || it.date != date || it.time != time } + listOfNotNull(taken?.let { DoseAnswer(medicineId, date, time, it) })
    }
}

internal fun demoMedicines(): DemoMedicines {
    val added = demoToday.minusDays(200).time(9, 0)
    return DemoMedicines(
        listOf(
            Medicine("Vitamin D", "1 capsule", listOf(LocalTime.of(8, 0)), addedMs = added, id = 1),
            Medicine("Example tablets", "half a tablet with food", listOf(LocalTime.of(8, 0), LocalTime.of(20, 0)), addedMs = added, id = 2),
            Medicine("Nose spray", null, emptyList(), addedMs = added, id = 3),
            Medicine("Old tablets", null, listOf(LocalTime.of(9, 0)), addedMs = added, archived = true, id = 4),
        ),
        (1L..12L).flatMap { d -> listOf(DoseAnswer(1, demoToday.minusDays(d), LocalTime.of(8, 0), true), DoseAnswer(2, demoToday.minusDays(d), LocalTime.of(20, 0), d != 3L)) } +
            DoseAnswer(1, demoToday, LocalTime.of(8, 0), true) + DoseAnswer(3, demoToday, LocalTime.of(11, 20), true),
    )
}

internal class DemoCycle(on: Boolean = false, days: List<CycleDay> = emptyList()) : CycleLog {
    override val on = MutableStateFlow(on)
    val all = MutableStateFlow(days)
    override fun setOn(on: Boolean) { this.on.value = on }
    override fun cycleDays(from: LocalDate, to: LocalDate) = all.map { l -> l.filter { it.date in from..to }.sortedBy { it.date } }
    override suspend fun saveCycleDay(day: CycleDay) { all.value = all.value.filter { it.date != day.date } + listOfNotNull(day.takeIf { it.bleeding != null || it.symptoms.isNotEmpty() }) }
    override suspend fun deleteCycle() { all.value = emptyList() }
}

/** First days 28 or 29 days apart, the last one 12 days ago. */
internal fun demoCycle(on: Boolean = true): DemoCycle = DemoCycle(
    on,
    listOf(125L, 96L, 68L, 40L, 12L).flatMap { ago ->
        val first = demoToday.minusDays(ago)
        listOf(
            CycleDay(first, Bleeding.MEDIUM, setOf("Cramps")), CycleDay(first.plusDays(1), Bleeding.HEAVY, setOf("Cramps", "Tired")),
            CycleDay(first.plusDays(2), Bleeding.MEDIUM), CycleDay(first.plusDays(3), Bleeding.LIGHT), CycleDay(first.plusDays(9), null, setOf("Dizzy")),
        )
    },
)

/** Counts first days in the simplest way. The real one is in the engine. */
internal fun demoCycleEstimate(days: List<CycleDay>): CycleEstimate? {
    val bled = days.filter { it.bleeding != null }.map { it.date }.toSortedSet()
    val starts = bled.filter { it.minusDays(1) !in bled }
    if (starts.isEmpty()) return null
    val enough = starts.size > 3
    return CycleEstimate(starts, starts.size - 1, 3, if (enough) starts.last().plusDays(26) else null, if (enough) starts.last().plusDays(31) else null)
}

internal class DemoTraining(data: TrainingData = TrainingData(), started: Map<Long, Long> = emptyMap()) : TrainingStore {
    val routines = MutableStateFlow(data.routines)
    val plan = MutableStateFlow(data.plan)
    val choices = MutableStateFlow(data.choices)
    val started = MutableStateFlow(started)
    override fun routines() = routines
    override suspend fun saveRoutine(routine: Routine): Long {
        val id = if (routine.id != 0L) routine.id else routines.value.nextId { it.id }
        routines.value = (routines.value.filter { it.id != id } + routine.copy(id = id)).sortedBy { it.id }
        return id
    }
    override suspend fun deleteRoutine(id: Long) { routines.value = routines.value.filter { it.id != id } }
    override fun routineOf(workoutId: Long) = started.map { s -> routines.value.firstOrNull { it.id == s[workoutId] } }
    override suspend fun startRoutine(workoutId: Long, routineId: Long) { started.value += workoutId to routineId }
    override fun trainingPlan() = plan
    override suspend fun saveTrainingPlan(plan: TrainingPlan?) { this.plan.value = plan; choices.value = emptyMap() }
    override fun planChoices() = choices
    override suspend fun choose(date: LocalDate, choice: PlanChoice?) { choices.value = if (choice == null) choices.value - date else choices.value + (date to choice) }
}

internal val demoRoutines = listOf(
    Routine("Full body A", listOf(RoutineExercise("Squat", 3, 8, 80.0), RoutineExercise("Bench press", 3, 8, 52.5), RoutineExercise("Row", 3, 10)), 0, id = 1),
    Routine("Full body B", listOf(RoutineExercise("Deadlift", 3, 6, 100.0), RoutineExercise("Overhead press", 3, 8, 35.0), RoutineExercise("Pull-up", 3, 6)), 0, id = 2),
    Routine("Old legs", listOf(RoutineExercise("Leg press", 4, 12, 120.0)), 0, archived = true, id = 3),
)

/** In its second week. [demoToday] is a Wednesday. */
internal fun demoTraining(running: Boolean = false, choices: Map<LocalDate, PlanChoice> = emptyMap(), started: Map<Long, Long> = emptyMap()): DemoTraining {
    val start = weekStart(demoToday).minusWeeks(1)
    val days = setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY)
    return DemoTraining(TrainingData(demoRoutines, if (running) runningPlan(start, days) else strengthPlan(start, days, 1, 2), choices), started)
}
