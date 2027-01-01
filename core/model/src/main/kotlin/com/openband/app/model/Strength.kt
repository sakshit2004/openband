package com.openband.app.model

import kotlinx.coroutines.flow.Flow

/** One set of a lift, as the person logged it. */
data class StrengthSet(
    /** The [LoggedWorkout.id] it belongs to. */
    val workoutId: Long,
    /** Free text, for example "Bench press". */
    val exercise: String,
    val reps: Int,
    /** null for body weight. */
    val weightKg: Double? = null,
    val timeMs: Long,
    /** 0 until stored. */
    val id: Long = 0,
)

/**
 * Implemented by :band. Kept like the journal, and covered by backups and [SampleStore.deleteEverything].
 * [WorkoutLogStore.deleteLoggedWorkout] deletes the sets of that workout too. Dismissing a workout keeps them.
 */
interface StrengthStore {
    /** Adds it, or replaces the one with the same id. Returns the stored id. */
    suspend fun saveSet(set: StrengthSet): Long
    suspend fun deleteSet(id: Long)
    /** Oldest first. */
    fun setsOf(workoutId: Long): Flow<List<StrengthSet>>
    /** startMs included, endMs excluded, oldest first. For the last weights, bests and weekly volume. */
    fun sets(startMs: Long, endMs: Long): Flow<List<StrengthSet>>
}
