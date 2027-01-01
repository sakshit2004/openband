package com.openband.app.ui

import com.openband.app.model.PlanChoice
import com.openband.app.model.PlannedSession
import com.openband.app.model.Routine
import com.openband.app.model.RoutineExercise
import com.openband.app.model.StrengthSet
import com.openband.app.model.TrainingPlan
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.math.roundToInt

/** Below this the app says that recovery is low and that an easier day is possible. A rule of these screens. */
internal const val LOW_RECOVERY = 34.0

internal const val START_RUNNING = "Start running"
internal const val STRENGTH_THREE = "Strength three days a week"

/** One week of [START_RUNNING]: how long to run and walk, and how often. The last one is a single run. */
private data class RunWeek(val runMin: Int, val walkMin: Int, val times: Int)

private val runWeeks = listOf(RunWeek(1, 2, 8), RunWeek(2, 2, 6), RunWeek(3, 2, 5), RunWeek(5, 2, 4), RunWeek(7, 2, 3), RunWeek(10, 2, 2), RunWeek(12, 2, 2), RunWeek(25, 0, 1))

private const val WARM_UP_MIN = 5

private fun minuteWord(n: Int) = "$n ${if (n == 1) "minute" else "minutes"}"

/** Eight weeks from walking with short runs to 25 minutes in one go. */
internal fun runningPlan(start: LocalDate, days: Set<DayOfWeek>): TrainingPlan = TrainingPlan(
    START_RUNNING, start, runWeeks.size,
    runWeeks.flatMapIndexed { i, w ->
        val note = "Walk 5 minutes first. Then " + if (w.times == 1) "run ${minuteWord(w.runMin)} without a break." else "run ${minuteWord(w.runMin)}, walk ${minuteWord(w.walkMin)}, ${w.times} times."
        days.sorted().map { PlannedSession(i + 1, it, type = "Running", minutes = WARM_UP_MIN + (w.runMin + w.walkMin) * w.times, note = note) }
    },
)

/** Without weights: what is right only the person can tell. */
internal fun startingRoutines(now: Long): List<Routine> = listOf(
    Routine("Full body A", listOf(RoutineExercise("Squat", 3, 8), RoutineExercise("Bench press", 3, 8), RoutineExercise("Row", 3, 10)), now),
    Routine("Full body B", listOf(RoutineExercise("Deadlift", 3, 6), RoutineExercise("Overhead press", 3, 8), RoutineExercise("Lat pulldown", 3, 10)), now),
)

/** Eight weeks in which the two routines take turns, so that one week has A twice and the next B. */
internal fun strengthPlan(start: LocalDate, days: Set<DayOfWeek>, a: Long, b: Long): TrainingPlan {
    val all = (1..8).flatMap { week -> days.sorted().map { week to it } }
    return TrainingPlan(STRENGTH_THREE, start, 8, all.mapIndexed { i, (week, day) -> PlannedSession(week, day, routineId = if (i % 2 == 0) a else b) })
}

/** What one weekday holds in a plan of the person's own, the same in every week. */
internal data class DayPick(val routineId: Long? = null, val type: String? = null, val minutes: Int? = null) : java.io.Serializable

internal fun ownPlan(name: String, start: LocalDate, weeks: Int, days: Map<DayOfWeek, DayPick>): TrainingPlan =
    TrainingPlan(name, start, weeks, (1..weeks).flatMap { week -> days.toSortedMap().map { (day, p) -> PlannedSession(week, day, p.routineId, p.type, p.minutes) } })

/** The days of a plan that is the same every week, or null for one that isn't, which can't be changed as such. */
internal fun picksOf(plan: TrainingPlan): Map<DayOfWeek, DayPick>? {
    val weeks = (1..plan.weeks).map { w -> plan.sessions.filter { it.week == w }.sortedBy { it.weekday }.map { it.weekday to DayPick(it.routineId, it.type, it.minutes) } }
    val first = weeks.firstOrNull() ?: return null
    return first.toMap().takeIf { plan.sessions.all { it.note == null } && first.map { it.first }.distinct().size == first.size && weeks.all { it == first } }
}

/** The week of the plan that [date] is in, from 1, or null before and after it. */
internal fun weekOf(plan: TrainingPlan, date: LocalDate): Int? = ((date.toEpochDay() - plan.start.toEpochDay()).floorDiv(7L) + 1).toInt().takeIf { it in 1..plan.weeks }

internal fun sessionName(s: PlannedSession, routines: List<Routine>): String =
    s.routineId?.let { id -> routines.firstOrNull { it.id == id }?.name ?: "A deleted routine" } ?: s.type ?: "Workout"

/** About half the time, in steps of five minutes. */
internal fun easierMinutes(minutes: Int): Int = ((minutes / 10.0).roundToInt() * 5).coerceAtLeast(5)

/** One set less of each, but never none. */
internal fun easier(routine: Routine): Routine = routine.copy(exercises = routine.exercises.map { it.copy(sets = (it.sets - 1).coerceAtLeast(1)) })

internal fun exerciseText(e: RoutineExercise, unit: WeightUnit): String = "${e.name}, ${e.sets} x ${e.reps}" + (e.weightKg?.let { " at ${plain(it / unit.kg)} ${unit.word}" } ?: "")

/** What to do in a session, with the easier version when that was chosen. */
internal fun sessionNote(s: PlannedSession, routines: List<Routine>, unit: WeightUnit, choice: PlanChoice?): String? {
    val lighter = choice == PlanChoice.EASIER
    val routine = routines.firstOrNull { it.id == s.routineId }?.let { if (lighter) easier(it) else it }
    val minutes = s.minutes
    return when {
        routine != null -> routine.exercises.joinToString("\n") { exerciseText(it, unit) }
        lighter && minutes != null -> "About ${easierMinutes(minutes)} min instead of $minutes, at a pace at which you could talk."
        lighter -> "Go gently, for about half as long."
        else -> listOfNotNull(minutes?.let { "About $it min." }, s.note).joinToString(" ").ifEmpty { null }
    }
}

/** What a day of the plan says about itself. It never says that something was missed. */
internal fun dayState(date: LocalDate, choice: PlanChoice?, resting: Boolean, workouts: Set<LocalDate>): String? = when {
    date in workouts -> "Workout recorded"
    resting -> "Paused, you are resting"
    choice == PlanChoice.SKIPPED -> "Skipped"
    choice == PlanChoice.EASIER -> "Easier day"
    else -> null
}

/** Everything about training, as stored. */
internal data class TrainingData(val routines: List<Routine> = emptyList(), val plan: TrainingPlan? = null, val choices: Map<LocalDate, PlanChoice> = emptyMap())

/** Whether to offer an easier day: something is planned, nothing was chosen or done yet, and recovery is low. */
internal fun offersEasier(data: TrainingData, today: LocalDate, recovery: Double?, resting: Boolean, workouts: Set<LocalDate>): Boolean =
    recovery != null && recovery < LOW_RECOVERY && !resting && today !in workouts && data.choices[today] == null && data.plan?.sessionsOn(today).orEmpty().isNotEmpty()

internal fun trainingTile(data: TrainingData, today: LocalDate, recovery: Double?, resting: Boolean, workouts: Set<LocalDate>, onOpen: () -> Unit): Tile {
    val plan = data.plan
    val own = data.routines.count { !it.archived }
    if (plan == null || weekOf(plan, today) == null && today > plan.start) return Tile("Training", if (own == 0) NONE else "$own ${if (own == 1) "routine" else "routines"}", "Plans and routines", onOpen)
    val week = weekOf(plan, today) ?: return Tile("Training", "From ${plan.start.show("d MMM")}", plan.name, onOpen)
    val sessions = plan.sessionsOn(today)
    if (sessions.isEmpty()) return Tile("Training", "Nothing today", "Week $week of ${plan.weeks}", onOpen)
    val note = if (offersEasier(data, today, recovery, resting, workouts)) "Recovery is low. An easier day is possible" else dayState(today, data.choices[today], resting, workouts) ?: "Planned today"
    return Tile("Training", sessions.joinToString { sessionName(it, data.routines) }, note, onOpen)
}

/** How many sets of an exercise a workout already has. */
internal fun doneOf(e: RoutineExercise, sets: List<StrengthSet>): Int = sets.count { sameExercise(it.exercise, e.name) }
