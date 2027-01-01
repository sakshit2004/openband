package com.openband.app.model

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** One fix of the phone's GPS. */
data class RoutePoint(
    val timeMs: Long,
    val latitude: Double,
    val longitude: Double,
    /** The true position is probably within this many metres. */
    val accuracyM: Double,
    /** null when the phone didn't give one. */
    val altitudeM: Double? = null,
) {
    init {
        require(latitude in -90.0..90.0 && longitude in -180.0..180.0) { "Not a place on earth" }
        require(accuracyM >= 0) { "accuracyM must not be negative" }
    }
}

/** Where a workout went. It stays on this phone: neither the assistant nor Health Connect gets it. */
interface RouteStore {
    /** Oldest first, startMs included, endMs excluded. Empty where no route was recorded. */
    fun route(startMs: Long, endMs: Long): Flow<List<RoutePoint>>
    suspend fun deleteRoute(startMs: Long, endMs: Long)
}

enum class RouteAccess { NOT_AVAILABLE, NEEDS_PERMISSION, ALLOWED }

/** Follows the phone during a workout that the person started, and never at any other time. Implemented by :app. */
interface RouteRecorder {
    val access: StateFlow<RouteAccess>
    /** Whether workouts get a route. Off until the person turns it on. */
    val isOn: StateFlow<Boolean>
    /** Turning it on asks for the permission first when it is missing. */
    fun setOn(on: Boolean)
    /** True while positions are being recorded. */
    val isRecording: StateFlow<Boolean>
}

/** A whole kilometre, or the last part of one. */
data class Split(val distanceM: Double, val durationMs: Long, /** null without heart rate. */ val avgBpm: Int?)

data class RouteSummary(
    /** Without the jumps of a poor signal. */
    val distanceM: Double,
    /** Time in which the person was moving. */
    val movingMs: Long,
    /** null when the altitude is missing or too rough to say. */
    val climbM: Double?,
    val splits: List<Split>,
    /** Parts of the way where the signal was lost, in milliseconds. The distance leaves them out. */
    val missingMs: Long,
) {
    /** Milliseconds per kilometre. null when they hardly moved. */
    val paceMsPerKm: Double? get() = if (distanceM < 100) null else movingMs / (distanceM / 1000)
}
