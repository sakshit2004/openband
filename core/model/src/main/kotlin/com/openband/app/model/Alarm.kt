package com.openband.app.model

import java.time.DayOfWeek
import java.time.LocalTime
import kotlinx.coroutines.flow.StateFlow

/** One silent wake alarm. */
data class WakeAlarm(
    /** Local time. The alarm never goes off later than this. */
    val time: LocalTime,
    /** Empty means once, at the next [time]. The alarm then turns itself off. */
    val days: Set<DayOfWeek> = emptySet(),
    /** How many minutes before [time] it may already go off, if [WakeTiming] finds a good moment. 0 means exactly at [time]. */
    val windowMin: Int = 0,
    /** Play the phone's alarm sound when the band can't be reached or nobody reacts to it. */
    val phoneBackup: Boolean = true,
    val enabled: Boolean = true,
) {
    init { require(windowMin in 0..MAX_WINDOW_MIN) { "windowMin must be 0..$MAX_WINDOW_MIN, was $windowMin" } }

    companion object { const val MAX_WINDOW_MIN = 60 }
}

enum class HapticsAccess { READY, NOT_CONNECTED, NOT_PAIRED }

enum class BuzzResult {
    /** The band reported that it buzzed. */
    CONFIRMED,
    /** The band took the command and reported nothing, so only the person can tell. */
    SENT,
    NOT_CONNECTED,
    NOT_PAIRED,
    FAILED,
}

sealed interface AlarmState {
    data object Off : AlarmState
    /** [nextMs] is the latest time, not the start of the window. */
    data class Waiting(val nextMs: Long) : AlarmState
    /** The band buzzes again and again until the person reacts. [onPhone] is true once the phone itself is ringing. */
    data class GoingOff(val sinceMs: Long, val onPhone: Boolean) : AlarmState
}

/** Implemented by :band. The phone keeps the time and sends each buzz; nothing is stored on the band. */
interface BandHaptics {
    val access: StateFlow<HapticsAccess>
    /** One short buzz, only ever as a direct result of a tap in the app. */
    suspend fun buzz(): BuzzResult

    val alarm: StateFlow<WakeAlarm?>
    /** Saves and schedules it. null removes it. False, with nothing changed, if Android doesn't allow this app exact alarms. */
    fun saveAlarm(alarm: WakeAlarm?): Boolean

    val alarmState: StateFlow<AlarmState>
    /** Lets the waiting alarm go off now instead of at its time. Called by :app inside the window. Does nothing unless one is waiting. */
    fun goOffNow()
    /** Stops an alarm that is going off. Later days stay set. */
    fun stopAlarm()
}

/** Implemented by :metrics. Pure, like [MetricsEngine]. */
interface WakeTiming {
    /**
     * Whether now is a good moment to wake the person inside the alarm's window: already awake or stirring.
     * Heart rate can't show light, deep or REM sleep, so don't call it that anywhere.
     * False when the data doesn't say, and the alarm then waits for its set time.
     *
     * @param samples the night so far, oldest first
     */
    fun isGoodMoment(samples: List<HeartSample>, nowMs: Long): Boolean
}
