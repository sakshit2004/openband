package com.openband.app.model

import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** Something the person wants to keep an eye on, in their own words. Answered with yes or no each day. */
data class Habit(
    val name: String,
    val addedMs: Long,
    /** No longer asked about. Its earlier answers stay. */
    val archived: Boolean = false,
    /** 0 until stored. */
    val id: Long = 0,
)

/** A day without one wasn't answered, which is not a no. */
data class HabitAnswer(val habitId: Long, val date: LocalDate, val done: Boolean)

enum class GoalKind {
    /** Minutes asleep. */
    SLEEP_MIN,
    /** Strain of the day, 0..21. */
    STRAIN,
    STEPS,
    /** Any workout that day. [Goal.target] is 1. */
    WORKOUT,
    /** [Goal.habitId] answered with yes. [Goal.target] is 1. */
    HABIT,
}

/** Reaching [target] on [daysPerWeek] days from Monday to Sunday. */
data class Goal(
    val kind: GoalKind,
    val target: Double,
    val daysPerWeek: Int,
    val addedMs: Long,
    val habitId: Long? = null,
    /** 0 until stored. */
    val id: Long = 0,
) {
    init {
        require(daysPerWeek in 1..7) { "daysPerWeek must be 1..7, was $daysPerWeek" }
        require((kind == GoalKind.HABIT) == (habitId != null)) { "Only a habit goal has a habit" }
    }
}

/** Ill, injured or on holiday. Goals, strain targets and their reminders pause. Recording and scores go on. */
data class RestPeriod(
    val from: LocalDate,
    /** Included. null while it goes on. */
    val to: LocalDate?,
    /** Only when the person asks for it. */
    val leaveOutOfUsual: Boolean = false,
    /** 0 until stored. */
    val id: Long = 0,
) {
    operator fun contains(date: LocalDate) = date >= from && (to == null || date <= to)
}

/** Without the days the person wants left out. For everything that says what is usual for them. */
fun List<DailyMetrics>.forUsual(rests: List<RestPeriod>): List<DailyMetrics> =
    if (rests.none { it.leaveOutOfUsual }) this else filterNot { day -> rests.any { it.leaveOutOfUsual && day.date in it } }

/** What the person plans for themselves. Implemented by :app. Covered by backups and [SampleStore.deleteEverything]. */
interface PlanStore {
    /** Archived ones too, oldest first. */
    fun habits(): Flow<List<Habit>>
    /** Adds it, or replaces the one with the same id. Returns the stored id. */
    suspend fun saveHabit(habit: Habit): Long
    /** With its answers and its goals. */
    suspend fun deleteHabit(id: Long)

    /** Both dates included, oldest first. */
    fun habitAnswers(from: LocalDate, to: LocalDate): Flow<List<HabitAnswer>>
    /** Replaces the answer for the same habit and date. null takes it back. */
    suspend fun answerHabit(habitId: Long, date: LocalDate, done: Boolean?)

    fun goals(): Flow<List<Goal>>
    /** Adds it, or replaces the one with the same id. Returns the stored id. */
    suspend fun saveGoal(goal: Goal): Long
    suspend fun deleteGoal(id: Long)

    /** Oldest first. */
    fun rests(): Flow<List<RestPeriod>>
    /** Adds it, or replaces the one with the same id. The days it touches are scored again when they have to be. Returns the stored id. */
    suspend fun saveRest(rest: RestPeriod): Long
    suspend fun deleteRest(id: Long)

    /** The planned trip, or null. */
    fun trip(): Flow<Trip?> = flowOf(null)
    /** Replaces the planned trip. null takes it back. */
    suspend fun saveTrip(trip: Trip?): Unit = throw UnsupportedOperationException()
}
