package com.openband.app.model

import java.time.LocalTime
import kotlinx.coroutines.flow.StateFlow

enum class ReminderKind {
    /** Once the night has a score. */
    MORNING_REPORT,
    /** Half an hour before the bedtime that gives the whole of [SleepNeed]. Only once the usual wake-up time is known. */
    BEDTIME,
    /** At [ReminderSettings.journalAt], unless something was logged that day. */
    JOURNAL,
    /** The band has 20 percent left or less. */
    BAND_BATTERY,
    /** No heart rate for an hour, although recording is on and the band wasn't taken off. */
    RECORDING_STOPPED,
    /** For ten minutes without a workout. Worth a look, never a sign of an illness. Off unless the person turns it on. */
    HIGH_HEART_RATE, LOW_HEART_RATE,
    /** At each of the [Medicine.times], also at night. It never names the medicine, because others can see a locked screen. */
    MEDICINE,
}

data class ReminderSettings(
    val on: Set<ReminderKind> = setOf(ReminderKind.MORNING_REPORT, ReminderKind.BAND_BATTERY, ReminderKind.RECORDING_STOPPED, ReminderKind.MEDICINE),
    val journalAt: LocalTime = LocalTime.of(20, 0),
    val highBpm: Int = 120,
    val lowBpm: Int = 40,
)

/** Implemented by :app for the screens. From 23:00 to 7:00 only the bedtime and medicine ones can come; the wake alarm is separate. */
interface Reminders {
    val settings: StateFlow<ReminderSettings>
    fun save(settings: ReminderSettings)
    /** False while Android doesn't let the app show notifications. Read again on every return to the app. */
    val allowed: StateFlow<Boolean>
    /** Opens Android's question, or its settings when it no longer asks. */
    fun askPermission()
}

/** Implemented by :app. */
interface HomeWidget {
    /** False when the home screen doesn't let apps offer a widget. It can still be added by hand. */
    val canOffer: Boolean
    /** Asks the home screen to add it. */
    fun offer()
}

/** Where a reminder or the widget leads. Passed to the screens, which then call back so that it happens only once. */
enum class Place { TODAY, SLEEP, SLEEP_NEED, JOURNAL, LIVE, AI, HEALTH, MEDICINE }
