package com.openband.app.model

import kotlinx.coroutines.flow.Flow

enum class NumbersFrom {
    /** Typed by the person, for example from a label. */
    PERSON,
    /** Guessed from words or a photo, without being asked about first. Always shown as an estimate, and can be undone or changed. */
    ESTIMATE,
}

/** null is "not given", never zero. */
data class FoodNumbers(
    val kcal: Double? = null,
    val proteinG: Double? = null,
    val carbsG: Double? = null,
    val fatG: Double? = null,
    val from: NumbersFrom = NumbersFrom.PERSON,
)

/** Something eaten or drunk, in the person's own words. */
data class FoodEntry(
    val timeMs: Long,
    val what: String,
    val numbers: FoodNumbers? = null,
    /** The [JournalEntry.id] of the meal. 0 until stored. */
    val id: Long = 0,
)

/** @param missing how many entries didn't give this number, so the sum is "at least" when it isn't 0 */
data class FoodSum(val sum: Double?, val missing: Int)

/** Adds up one number, for example `entries.sumOf(FoodNumbers::kcal)`. The sum is null when no entry gave it. */
fun List<FoodEntry>.sumOf(number: (FoodNumbers) -> Double?): FoodSum {
    val known = mapNotNull { it.numbers?.let(number) }
    return FoodSum(if (known.isEmpty()) null else known.sum(), size - known.size)
}

/**
 * Implemented by :app. The words are a [JournalKind.MEAL] in the journal, so meals logged there or told to the assistant
 * are in this list too, and the other way round. Only the numbers are kept beside it, and they go nowhere else.
 */
interface FoodLog {
    /** startMs included, endMs excluded, oldest first. */
    fun foods(startMs: Long, endMs: Long): Flow<List<FoodEntry>>
    /** Adds it, or replaces the one with the same id. Returns the id, which changes with the time or the words. */
    suspend fun saveFood(entry: FoodEntry): Long
    suspend fun deleteFood(id: Long)
}
