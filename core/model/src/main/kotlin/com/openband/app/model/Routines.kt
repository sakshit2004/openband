package com.openband.app.model

import java.time.DayOfWeek
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow

data class RoutineExercise(
    /** The same free text as [StrengthSet.exercise]. */
    val name: String,
    val sets: Int,
    val reps: Int,
    /** null for body weight, or when the person decides on the day. */
    val weightKg: Double? = null,
)

data class Routine(
    val name: String,
    val exercises: List<RoutineExercise>,
    val addedMs: Long,
    /** No longer offered. Plans and workouts that use it still show it. */
    val archived: Boolean = false,
    /** 0 until stored. */
    val id: Long = 0,
)

/** What a plan has for one day: a [routineId], or a [type] of workout such as "Running". */
data class PlannedSession(
    /** From 1. */
    val week: Int,
    val weekday: DayOfWeek,
    val routineId: Long? = null,
    /** Like [LoggedWorkout.type]. */
    val type: String? = null,
    val minutes: Int? = null,
    /** For example "Run 1 minute, walk 2 minutes, 8 times". */
    val note: String? = null,
) {
    init { require(week >= 1) { "week must be 1 or more, was $week" } }
}

data class TrainingPlan(
    val name: String,
    /** The Monday of week 1. */
    val start: LocalDate,
    val weeks: Int,
    /** Every week is written out, so that weeks can differ. */
    val sessions: List<PlannedSession>,
) {
    init { require(start.dayOfWeek == DayOfWeek.MONDAY) { "start must be a Monday, was $start" } }

    fun sessionsOn(date: LocalDate): List<PlannedSession> {
        val days = date.toEpochDay() - start.toEpochDay()
        return if (days < 0 || days >= weeks * 7L) emptyList() else sessions.filter { it.week == (days / 7 + 1).toInt() && it.weekday == date.dayOfWeek }
    }
}

/** What the person chose for a planned day. The app may offer it, for example after a poor recovery, but never picks it. */
enum class PlanChoice { EASIER, SKIPPED }

/** Implemented by :app. Covered by backups and [SampleStore.deleteEverything]. */
interface TrainingStore {
    /** Archived ones too, oldest first. */
    fun routines(): Flow<List<Routine>>
    /** Adds it, or replaces the one with the same id. Returns the stored id. */
    suspend fun saveRoutine(routine: Routine): Long
    suspend fun deleteRoutine(id: Long)

    /** The routine that the workout was started with, or null. Its sets only count once they are saved as [StrengthSet]. */
    fun routineOf(workoutId: Long): Flow<Routine?>
    suspend fun startRoutine(workoutId: Long, routineId: Long)

    /** The one the person follows, or null. */
    fun trainingPlan(): Flow<TrainingPlan?>
    /** Replaces it, with the choices made for it. null ends it. */
    suspend fun saveTrainingPlan(plan: TrainingPlan?)
    fun planChoices(): Flow<Map<LocalDate, PlanChoice>>
    /** null takes it back. */
    suspend fun choose(date: LocalDate, choice: PlanChoice?)
}
