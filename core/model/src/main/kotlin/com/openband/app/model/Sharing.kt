package com.openband.app.model

import java.time.LocalDate
import kotlinx.coroutines.flow.StateFlow

/** What can go to or come from Health Connect, Android's store that other health apps use too. */
enum class HealthLink {
    WRITE_SLEEP, WRITE_WORKOUTS, WRITE_HEART_RATE,
    READ_WEIGHT, READ_BLOOD_PRESSURE, READ_GLUCOSE,
}

/** Implemented by :app. Every kind is off until the person turns it on. */
interface HealthLinks {
    /** False when this phone has no Health Connect. */
    val available: StateFlow<Boolean>
    /** Those that are turned on and that Android allows. */
    val on: StateFlow<Set<HealthLink>>
    /** Asks for the permission first when it is missing. What was already written stays until [removeWritten]. */
    fun set(link: HealthLink, on: Boolean)
    /** Takes back everything this app has written to Health Connect. False when that failed. */
    suspend fun removeWritten(): Boolean
}

/** Files the person can open elsewhere. Implemented by :app. All ask where to put the file first. */
interface DataExport {
    /** A .zip with one .csv table for each kind of data. */
    suspend fun saveTables(from: LocalDate, to: LocalDate): SaveResult
    /** @param cycle whether the cycle log goes in. Only when the person ticked it. */
    suspend fun saveTables(from: LocalDate, to: LocalDate, cycle: Boolean): SaveResult = saveTables(from, to)
    /** One page as a .pdf, for example to take to a doctor. */
    suspend fun saveSummary(from: LocalDate, to: LocalDate): SaveResult
    /**
     * One .html file with the days inside, for a browser on a computer, without internet. :app puts the days as JSON in place
     * of [DASHBOARD_DATA] in [DASHBOARD_PAGE], an asset of :ui. No routes, chat, medicine or cycle log.
     */
    suspend fun saveDashboard(from: LocalDate, to: LocalDate): SaveResult = SaveResult.FAILED

    companion object {
        const val DASHBOARD_PAGE = "dashboard.html"
        const val DASHBOARD_DATA = "__OPENBAND_DATA__"
    }
}
