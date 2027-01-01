package com.openband.app.ui

import com.openband.app.model.AlarmState
import com.openband.app.model.HapticsAccess
import com.openband.app.model.WakeAlarm
import java.time.DayOfWeek
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlarmTextTest {
    private val alarm = WakeAlarm(LocalTime.of(7, 0))
    private val waiting = AlarmState.Waiting(demoNow + 14 * 60 * MINUTE - 40 * MINUTE)

    private fun line(access: HapticsAccess, alarm: WakeAlarm = this.alarm, state: AlarmState = waiting, recording: Boolean = true, canRing: Boolean = true) = alarmLine(alarm, state, access, recording, canRing, demoNow, demoZone)

    @Test fun `an alarm is ready only while the band can be reached`() {
        assertEquals(AlarmLine("Set for tomorrow at 07:00", true), line(HapticsAccess.READY))
        assertFalse(line(HapticsAccess.NOT_CONNECTED).ready)
        assertFalse(line(HapticsAccess.NOT_PAIRED).ready)
        assertTrue(line(HapticsAccess.NOT_CONNECTED).text.endsWith("so only the phone would ring."))
        assertTrue(line(HapticsAccess.NOT_CONNECTED, alarm.copy(phoneBackup = false)).text.endsWith("so nothing would wake you."))
        assertTrue(line(HapticsAccess.NOT_CONNECTED, canRing = false).text.endsWith("so nothing would wake you."))
        assertEquals("Set for tomorrow at 07:00. Recording is off, so only the phone would ring.", line(HapticsAccess.READY, recording = false).text)
    }

    @Test fun `an alarm that is not scheduled reads as off`() {
        assertEquals("Off", line(HapticsAccess.READY, state = AlarmState.Off).text)
        assertEquals("Off", line(HapticsAccess.READY, alarm.copy(enabled = false)).text)
    }

    @Test fun `the window is worded with both ends, also across midnight`() {
        assertEquals("Buzzes at 07:00.", windowText(alarm))
        val text = windowText(alarm.copy(time = LocalTime.of(0, 10), windowMin = 30))
        assertTrue(text, text.startsWith("Buzzes by 00:10. From 23:40 "))
    }

    @Test fun `days are summed up`() {
        assertEquals("Once, then it turns itself off", daysText(emptySet()))
        assertEquals("Weekdays", daysText(DayOfWeek.entries.take(5).toSet()))
        assertEquals("Weekends", daysText(DayOfWeek.entries.drop(5).toSet()))
        assertEquals("Mon, Wed", daysText(setOf(DayOfWeek.WEDNESDAY, DayOfWeek.MONDAY)))
    }
}
