package com.openband.app.model

import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

enum class Bleeding { LIGHT, MEDIUM, HEAVY }

data class CycleDay(
    val date: LocalDate,
    /** null when none was logged, which is not the same as none. */
    val bleeding: Bleeding? = null,
    /** In words, as picked or typed. */
    val symptoms: Set<String> = emptySet(),
)

/** Counted from logged days only. Not for avoiding or planning a pregnancy, and the screens say so. */
data class CycleEstimate(
    /** First days of bleeding, oldest first. */
    val starts: List<LocalDate>,
    /** Whole cycles between them that could be used. */
    val cycles: Int,
    val cyclesNeeded: Int,
    /** The next start is likely in here, both included. null with too few cycles or when they differ too much. */
    val nextFrom: LocalDate? = null,
    val nextTo: LocalDate? = null,
)

/**
 * Implemented by :app. Off until the person turns it on, and then covered by backups and [SampleStore.deleteEverything].
 * Never goes to the assistant or Health Connect, and into an export only when the person ticks it.
 */
interface CycleLog {
    val on: StateFlow<Boolean>
    /** Turning it off only hides it. What was logged stays until [deleteCycle]. */
    fun setOn(on: Boolean)
    /** Both dates included, oldest first. */
    fun cycleDays(from: LocalDate, to: LocalDate): Flow<List<CycleDay>>
    /** Replaces that date. One with neither bleeding nor symptoms takes it back. */
    suspend fun saveCycleDay(day: CycleDay)
    /** Only the cycle log, all of it. */
    suspend fun deleteCycle()
}
