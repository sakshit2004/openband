package com.openband.app.ui

import com.openband.app.model.AlarmState
import com.openband.app.model.BuzzResult
import com.openband.app.model.HapticsAccess
import com.openband.app.model.WakeAlarm
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

/** What the screen shows before anything has been set. */
internal val noAlarm = WakeAlarm(LocalTime.of(7, 0), enabled = false)

internal fun LocalTime.show(): String = "%02d:%02d".format(Locale.ROOT, hour, minute)

internal fun dayWord(ms: Long, nowMs: Long, zone: ZoneId): String {
    val day = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    return when (day) {
        today -> "today"
        today.plusDays(1) -> "tomorrow"
        else -> day.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
    }
}

internal fun daysText(days: Set<DayOfWeek>): String {
    val weekend = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
    return when {
        days.isEmpty() -> "Once, then it turns itself off"
        days.size == 7 -> "Every day"
        days == weekend -> "Weekends"
        days == DayOfWeek.entries.toSet() - weekend -> "Weekdays"
        else -> days.sorted().joinToString { it.getDisplayName(TextStyle.SHORT, Locale.ENGLISH) }
    }
}

internal fun windowText(alarm: WakeAlarm): String {
    val latest = alarm.time.show()
    if (alarm.windowMin == 0) return "Buzzes at $latest."
    return "Buzzes by $latest. From ${alarm.time.minusMinutes(alarm.windowMin.toLong()).show()} it may wake you earlier if you already seem awake. Many mornings it will not."
}

internal data class AlarmLine(val text: String, /** Whether everything the alarm needs is in place right now. */ val ready: Boolean)

/** The phone sends the buzz, so an alarm is only ready while the band is in reach. */
internal fun alarmLine(alarm: WakeAlarm, state: AlarmState, access: HapticsAccess, recording: Boolean, canRing: Boolean, nowMs: Long, zone: ZoneId): AlarmLine {
    if (state is AlarmState.GoingOff) return AlarmLine("Going off now", true)
    if (!alarm.enabled || state !is AlarmState.Waiting) return AlarmLine("Off", false)
    val at = "${dayWord(state.nextMs, nowMs, zone)} at ${clock(state.nextMs, zone)}"
    val problem = when {
        !recording -> "Recording is off"
        access == HapticsAccess.READY -> return AlarmLine("Set for $at", true)
        access == HapticsAccess.NOT_PAIRED -> "The band is not paired with this phone"
        else -> "The band is not connected right now"
    }
    val instead = if (alarm.phoneBackup && canRing) "so only the phone would ring." else "so nothing would wake you."
    return AlarmLine("Set for $at. $problem, $instead", false)
}

internal fun buzzText(result: BuzzResult): String = when (result) {
    BuzzResult.CONFIRMED -> "Your band says it buzzed."
    BuzzResult.SENT -> "Sent. Did you feel it? If not, the band cannot wake you either."
    BuzzResult.NOT_CONNECTED -> "The band is not connected. Bring it close and try again."
    BuzzResult.NOT_PAIRED -> "The band only buzzes for a phone it is paired with."
    BuzzResult.FAILED -> "The band did not accept the buzz."
}
