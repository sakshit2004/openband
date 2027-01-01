package com.openband.app.ai

import com.openband.app.model.BandHaptics
import com.openband.app.model.Goal
import com.openband.app.model.GoalKind
import com.openband.app.model.Habit
import com.openband.app.model.LoggedWorkout
import com.openband.app.model.Measurement
import com.openband.app.model.MeasurementKind
import com.openband.app.model.MeasurementStore
import com.openband.app.model.PlanChoice
import com.openband.app.model.PlanStore
import com.openband.app.model.PlannedSession
import com.openband.app.model.ReminderKind
import com.openband.app.model.Reminders
import com.openband.app.model.RestPeriod
import com.openband.app.model.Routine
import com.openband.app.model.RoutineExercise
import com.openband.app.model.SampleStore
import com.openband.app.model.Sex
import com.openband.app.model.TrainingPlan
import com.openband.app.model.TrainingStore
import com.openband.app.model.Trip
import com.openband.app.model.UserProfile
import com.openband.app.model.WakeAlarm
import com.openband.app.model.WorkoutLogStore
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * One thing that is set up, changed or taken away. [now] and [was] are what its [slot] holds after and before, as text
 * that only [Setup] reads, so that a card from another version of the app still shows its [title] and [detail].
 */
@Serializable
internal data class StoredChange(val title: String, val detail: String, val key: String, val slot: String, val id: Long = 0, /** null takes it away. */ val now: String? = null, val was: String? = null)

/** A question about a change that is still open. */
@Serializable
internal data class StoredPending(
    val question: String,
    val choices: List<String> = emptyList(),
    /** What they said about it so far. */
    val words: String = "",
    /** Ready, and only waiting for a yes. */
    val changes: List<StoredChange> = emptyList(),
    val asked: Int = 1,
)

@Serializable internal data class GoalText(val kind: String, val target: Double, val days: Int, val added: Long, val habit: Long? = null, /** For a habit that is added together with its goal. */ val habitName: String? = null)
@Serializable internal data class HabitText(val name: String, val added: Long, val archived: Boolean = false)
@Serializable internal data class RestText(val from: String, val to: String? = null, val leaveOut: Boolean = false)
@Serializable internal data class TripText(val arrival: String, val from: String, val to: String, val back: String? = null)
@Serializable internal data class AlarmText(val time: String, val days: List<String> = emptyList(), val window: Int = 0, val backup: Boolean = true, val on: Boolean = true)
@Serializable internal data class ReminderText(val on: Boolean, val at: String? = null, val bpm: Int? = null)
@Serializable internal data class ExerciseText(val name: String, val sets: Int, val reps: Int, val kg: Double? = null)
@Serializable internal data class RoutineText(val name: String, val exercises: List<ExerciseText>, val added: Long, val archived: Boolean = false)
@Serializable internal data class SessionText(val week: Int, val day: String, val routine: Long? = null, val routineName: String? = null, val type: String? = null, val minutes: Int? = null, val note: String? = null)
@Serializable internal data class PlanText(val name: String, val start: String, val weeks: Int, val sessions: List<SessionText>, /** Date to choice. */ val choices: Map<String, String> = emptyMap(),
    /** The same plan with changes, so what they chose for its days still holds. Only on the way in. */ val keep: Boolean = false)
@Serializable internal data class WorkoutText(val start: Long, val end: Long? = null, val type: String? = null)

/** Why something could not be set up, in words for the person. */
internal class SetupRefused(override val message: String) : Exception(message)

/** Everything besides the journal that the assistant can fill in. Each slot holds one thing, which can be read, replaced and put back. */
internal class Setup(
    private val store: SampleStore,
    private val workoutLog: WorkoutLogStore,
    private val measurements: MeasurementStore?,
    val plans: PlanStore?,
    val training: TrainingStore?,
    val haptics: BandHaptics?,
    val reminders: Reminders?,
    private val nowMs: () -> Long,
) {
    /** Stores it and returns what undoing needs. */
    suspend fun apply(c: StoredChange): StoredChange {
        val was = read(c.slot, c.id)
        val id = write(c.slot, c.id, c.now)
        return c.copy(id = id, was = was, now = if (c.now == null) null else read(c.slot, id))
    }

    /** False when the person has changed it since. Then it is left alone. */
    suspend fun undo(c: StoredChange): Boolean {
        if (read(c.slot, c.id) != c.now) return false
        // A habit that was answered in the meantime only stops being asked about.
        val answered = c.slot == HABIT && c.was == null && c.now != null && plans!!.habitAnswers(LocalDate.of(2020, 1, 1), LocalDate.of(2200, 1, 1)).first().any { it.habitId == c.id }
        write(c.slot, c.id, if (answered) text(HabitText.serializer(), parse(HabitText.serializer(), c.now!!).copy(archived = true)) else c.was)
        return true
    }

    suspend fun read(slot: String, id: Long = 0): String? {
        val name = slot.substringBefore(':'); val of = slot.substringAfter(':', "")
        return when (name) {
            GOAL -> plans?.goals()?.first()?.find { it.id == id }?.let { text(GoalText.serializer(), GoalText(it.kind.name, it.target, it.daysPerWeek, it.addedMs, it.habitId)) }
            HABIT -> plans?.habits()?.first()?.find { it.id == id }?.let { text(HabitText.serializer(), HabitText(it.name, it.addedMs, it.archived)) }
            REST -> plans?.rests()?.first()?.find { it.id == id }?.let { text(RestText.serializer(), RestText(it.from.toString(), it.to?.toString(), it.leaveOutOfUsual)) }
            TRIP -> plans?.trip()?.first()?.let { text(TripText.serializer(), TripText(it.arrival.toString(), it.from.id, it.to.id, it.back?.toString())) }
            ALARM -> haptics?.alarm?.value?.let { a -> text(AlarmText.serializer(), AlarmText(a.time.toString(), a.days.sorted().map { it.name }, a.windowMin, a.phoneBackup, a.enabled)) }
            REMINDER -> reminders?.settings?.value?.let { s ->
                val kind = ReminderKind.valueOf(of)
                text(ReminderText.serializer(), ReminderText(kind in s.on, s.journalAt.toString().takeIf { kind == ReminderKind.JOURNAL }, when (kind) { ReminderKind.HIGH_HEART_RATE -> s.highBpm; ReminderKind.LOW_HEART_RATE -> s.lowBpm; else -> null }))
            }
            PROFILE -> store.profile().first().let { p -> when (of) {
                BIRTH_YEAR -> p.birthYear; SEX -> p.sex?.name; HEIGHT -> p.heightCm; MAX_HR -> p.maxHr; SLEEP_NEED -> p.sleepNeedMin; else -> null
            } }?.toString()
            READING -> of.split('@').let { (kind, at) -> kinds(kind).mapNotNull { k -> own(k, at.toLong())?.value }.takeIf { it.isNotEmpty() }?.joinToString("/") }
            ROUTINE -> training?.routines()?.first()?.find { it.id == id }?.let { r -> text(RoutineText.serializer(), RoutineText(r.name, r.exercises.map { ExerciseText(it.name, it.sets, it.reps, it.weightKg) }, r.addedMs, r.archived)) }
            PLAN -> training?.trainingPlan()?.first()?.let { p ->
                text(PlanText.serializer(), PlanText(p.name, p.start.toString(), p.weeks, p.sessions.map { SessionText(it.week, it.weekday.name, it.routineId, null, it.type, it.minutes, it.note) },
                    training.planChoices().first().toSortedMap().entries.associate { (d, c) -> d.toString() to c.name }))
            }
            RUNNING -> workout(id)?.let { text(WorkoutText.serializer(), WorkoutText(it.startMs, it.endMs, it.type)) }
            else -> error("unknown slot $slot")
        }
    }

    private fun kinds(reading: String) = if (reading == SetupReader.PRESSURE) listOf(MeasurementKind.BLOOD_PRESSURE_UPPER, MeasurementKind.BLOOD_PRESSURE_LOWER) else listOf(reading)
    private suspend fun own(kind: String, at: Long) = measurements?.measurements(kind, at, at + 1)?.first()?.find { it.source == StoredDraft.PERSON }

    private suspend fun workout(id: Long) = workoutLog.loggedWorkouts(nowMs() - 3 * 86_400_000L, nowMs() + 1).first().find { it.id == id }

    /** Returns the id it has now. */
    private suspend fun write(slot: String, id: Long, value: String?): Long {
        val name = slot.substringBefore(':'); val of = slot.substringAfter(':', "")
        // Something that was deleted comes back as new.
        suspend fun there() = if (id != 0L && read(slot, id) != null) id else 0L
        when (name) {
            GOAL -> if (value == null) plans!!.deleteGoal(id) else parse(GoalText.serializer(), value).let { g ->
                val habit = g.habit ?: g.habitName?.let { n -> plans!!.habits().first().first { !it.archived && it.name.equals(n, ignoreCase = true) }.id }
                return plans!!.saveGoal(Goal(GoalKind.valueOf(g.kind), g.target, g.days, g.added, habit, there()))
            }
            HABIT -> if (value == null) plans!!.deleteHabit(id) else parse(HabitText.serializer(), value).let { return plans!!.saveHabit(Habit(it.name, it.added, it.archived, there())) }
            REST -> if (value == null) plans!!.deleteRest(id) else parse(RestText.serializer(), value).let { return plans!!.saveRest(RestPeriod(LocalDate.parse(it.from), it.to?.let(LocalDate::parse), it.leaveOut, there())) }
            TRIP -> plans!!.saveTrip(value?.let { parse(TripText.serializer(), it) }?.let { Trip(LocalDate.parse(it.arrival), ZoneId.of(it.from), ZoneId.of(it.to), it.back?.let(LocalDate::parse)) })
            ALARM -> {
                val alarm = value?.let { parse(AlarmText.serializer(), it) }?.let { a -> WakeAlarm(LocalTime.parse(a.time), a.days.map(DayOfWeek::valueOf).toSet(), a.window, a.backup, a.on) }
                if (!haptics!!.saveAlarm(alarm)) throw SetupRefused("Android doesn't let the app set exact alarms yet. You can allow that on the wake alarm's page.")
            }
            REMINDER -> {
                val r = parse(ReminderText.serializer(), value!!); val kind = ReminderKind.valueOf(of); val s = reminders!!.settings.value
                reminders.save(s.copy(on = if (r.on) s.on + kind else s.on - kind, journalAt = r.at?.let(LocalTime::parse) ?: s.journalAt,
                    highBpm = r.bpm?.takeIf { kind == ReminderKind.HIGH_HEART_RATE } ?: s.highBpm, lowBpm = r.bpm?.takeIf { kind == ReminderKind.LOW_HEART_RATE } ?: s.lowBpm))
            }
            PROFILE -> store.profile().first().let { p -> store.saveProfile(p.with(of, value)) }
            READING -> of.split('@').let { (kind, at) ->
                if (value != null) measurements!!.addMeasurements(value.split('/').zip(kinds(kind)) { v, k -> Measurement(at.toLong(), k, v.toDouble(), StoredDraft.PERSON) })
                else kinds(kind).mapNotNull { own(it, at.toLong()) }.forEach { measurements!!.deleteMeasurement(it) }
            }
            ROUTINE -> if (value == null) training!!.deleteRoutine(id) else parse(RoutineText.serializer(), value).let { r ->
                return training!!.saveRoutine(Routine(r.name, r.exercises.map { RoutineExercise(it.name, it.sets, it.reps, it.kg) }, r.added, r.archived, there()))
            }
            PLAN -> if (value == null) training!!.saveTrainingPlan(null) else parse(PlanText.serializer(), value).let { p ->
                val choices = if (p.keep) training!!.planChoices().first().entries.associate { (d, c) -> d.toString() to c.name } else p.choices
                val routines = training!!.routines().first().filter { !it.archived }
                training.saveTrainingPlan(TrainingPlan(p.name, LocalDate.parse(p.start), p.weeks, p.sessions.map { s ->
                    PlannedSession(s.week, DayOfWeek.valueOf(s.day), s.routine ?: s.routineName?.let { n -> routines.last { it.name.equals(n, ignoreCase = true) }.id }, s.type, s.minutes, s.note)
                }))
                choices.forEach { (d, c) -> training.choose(LocalDate.parse(d), PlanChoice.valueOf(c)) }
            }
            RUNNING -> if (value == null) workoutLog.deleteLoggedWorkout(id) else parse(WorkoutText.serializer(), value).let { return workoutLog.saveLoggedWorkout(LoggedWorkout(it.start, it.end, it.type, id = there())) }
            else -> error("unknown slot $slot")
        }
        return id
    }

    private fun UserProfile.with(field: String, value: String?) = when (field) {
        BIRTH_YEAR -> copy(birthYear = value?.toInt()); SEX -> copy(sex = value?.let(Sex::valueOf)); HEIGHT -> copy(heightCm = value?.toDouble())
        MAX_HR -> copy(maxHr = value?.toInt()); SLEEP_NEED -> copy(sleepNeedMin = value?.toInt()); else -> error("unknown field $field")
    }

    /** What there is now, for a change to be about. Medicine isn't read. */
    suspend fun state(): SetupState {
        val now = nowMs()
        suspend fun last(kind: String) = measurements?.measurements(kind, now - 60 * 86_400_000L, now + 1)?.first()?.lastOrNull { it.source == StoredDraft.PERSON }?.timeMs
        return SetupState(
            plans?.goals()?.first().orEmpty(), plans?.habits()?.first().orEmpty(), plans?.rests()?.first().orEmpty(), plans?.trip()?.first(),
            haptics?.alarm?.value, reminders?.settings?.value?.on, training?.routines()?.first().orEmpty(), training?.trainingPlan()?.first(),
            workoutLog.runningWorkout().first(), listOfNotNull(last(MeasurementKind.BLOOD_PRESSURE_UPPER)?.let { "blood_pressure" to it }, last(MeasurementKind.GLUCOSE)?.let { "glucose" to it }).toMap(), store.profile().first(),
            setOf("profile", "workout") + (if (plans != null) setOf("goal", "habit", "rest", "trip") else emptySet()) + (if (haptics != null) setOf("alarm") else emptySet()) + (if (reminders != null) setOf("reminder") else emptySet()) +
                (if (training != null) setOf("routine", "plan") else emptySet()) + if (measurements != null) setOf("blood_pressure", "glucose") else emptySet(),
        )
    }

    companion object {
        const val GOAL = "goal"; const val HABIT = "habit"; const val REST = "rest"; const val TRIP = "trip"; const val ALARM = "alarm"; const val REMINDER = "reminder"
        const val PROFILE = "profile"; const val READING = "reading"; const val ROUTINE = "routine"; const val PLAN = "plan"; const val RUNNING = "running"
        const val BIRTH_YEAR = "birth_year"; const val SEX = "sex"; const val HEIGHT = "height"; const val MAX_HR = "max_hr"; const val SLEEP_NEED = "sleep_need"
        private val json = Json { ignoreUnknownKeys = true }
        fun <T> text(s: KSerializer<T>, value: T) = json.encodeToString(s, value)
        fun <T> parse(s: KSerializer<T>, value: String) = json.decodeFromString(s, value)
    }
}
