package com.openband.app.model

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.flow.Flow

data class Medicine(
    val name: String,
    /** In the person's own words. The app never comments on it. */
    val dose: String? = null,
    /** Empty for one that is taken when needed. That one is never reminded of. */
    val times: List<LocalTime> = emptyList(),
    val weekdays: Set<DayOfWeek> = DayOfWeek.entries.toSet(),
    val addedMs: Long,
    /** No longer taken. Its earlier answers stay. */
    val archived: Boolean = false,
    /** 0 until stored. */
    val id: Long = 0,
) {
    fun timesOn(date: LocalDate): List<LocalTime> = if (archived || date.dayOfWeek !in weekdays) emptyList() else times.distinct().sorted()
}

/** Without one a dose is "not answered", which is never "missed". */
data class DoseAnswer(
    val medicineId: Long,
    val date: LocalDate,
    /** The planned time, or when it was taken for one without times. */
    val time: LocalTime,
    /** false is skipped. */
    val taken: Boolean,
)

/** Implemented by :app. Covered by backups and [SampleStore.deleteEverything]. Never goes to the assistant. */
interface MedicineLog {
    /** Archived ones too, oldest first. */
    fun medicines(): Flow<List<Medicine>>
    /** Adds it, or replaces the one with the same id. Returns the stored id. */
    suspend fun saveMedicine(medicine: Medicine): Long
    /** With its answers. */
    suspend fun deleteMedicine(id: Long)
    /** Both dates included, oldest first. */
    fun doses(from: LocalDate, to: LocalDate): Flow<List<DoseAnswer>>
    /** Replaces the answer for the same medicine, date and time (to the minute). null takes it back. */
    suspend fun answerDose(medicineId: Long, date: LocalDate, time: LocalTime, taken: Boolean?)
}
