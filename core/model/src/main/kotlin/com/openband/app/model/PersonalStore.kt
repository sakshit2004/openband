package com.openband.app.model

import kotlinx.coroutines.flow.Flow

/**
 * One row of a list the person keeps, such as a habit, a goal or a routine. Whoever owns the [kind] decides what [body]
 * holds, as JSON with a format number in it, and must cope with rows it can't read. Kinds are listed in [PersonalKind].
 */
data class PersonalItem(
    val kind: String,
    /** When it happened, or when it was added. */
    val timeMs: Long,
    val body: String,
    /** 0 until stored. */
    val id: Long = 0,
)

/** So that no two features use the same name. */
object PersonalKind {
    /** Lasting things the person told the assistant about themselves. Owned by :ai. */
    const val ABOUT_ME = "about_me"
    /** Written only by :app, for [PlanStore]. */
    const val HABIT = "habit"
    const val HABIT_ANSWER = "habit_answer"
    const val GOAL = "goal"
    const val REST = "rest"
    const val TRIP = "trip"
    /** A stretch of a workout's route. Written only by :app, for [RouteStore]. */
    const val ROUTE = "route"
    /** The numbers of a meal. Written only by :app, for [FoodLog]. */
    const val FOOD = "food"
    /** Written only by :app, for [MedicineLog]. Never sent anywhere. */
    const val MEDICINE = "medicine"
    const val DOSE = "dose"
    /** Written only by :app, for [CycleLog]. Never sent anywhere. */
    const val CYCLE = "cycle"
    /** Written only by :app, for [TrainingStore]. */
    const val ROUTINE = "routine"
    const val ROUTINE_START = "routine_start"
    const val TRAINING_PLAN = "training_plan"
    const val PLAN_CHOICE = "plan_choice"
}

/**
 * Implemented by :band. For what the person writes down and nothing else fits, so that a new list needs no database
 * change. Kept like the journal, and covered by backups and [SampleStore.deleteEverything]. Not for single measured
 * values, which belong in [MeasurementStore].
 */
interface PersonalStore {
    /** Adds it, or replaces the one with the same id. Returns the stored id. Ids are never used again. */
    suspend fun savePersonal(item: PersonalItem): Long
    suspend fun deletePersonal(id: Long)
    /** startMs included, endMs excluded, oldest first. */
    fun personal(kind: String, startMs: Long = Long.MIN_VALUE, endMs: Long = Long.MAX_VALUE): Flow<List<PersonalItem>>
}
