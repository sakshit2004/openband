package com.openband.app.band

import android.app.AlarmManager
import android.app.Notification.FLAG_INSISTENT
import android.app.NotificationManager
import android.content.Intent
import android.os.Looper
import com.openband.app.model.AlarmState
import com.openband.app.model.BuzzResult
import com.openband.app.model.HapticsAccess
import com.openband.app.model.WakeAlarm
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class HapticsTest {
    private val app = RuntimeEnvironment.getApplication()
    private val zone = ZoneId.of("America/Denver")
    private var clock = at("2026-01-05T22:00") // A Monday.
    private var elapsed = 0L
    private val alarms get() = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms
    private val haptics = create()

    init {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
    }

    private fun create() = Haptics(app, Settings(app), { clock }, { zone }, { elapsed })
    private fun at(local: String) = LocalDateTime.parse(local).atZone(zone).toInstant().toEpochMilli()
    private val seven = WakeAlarm(LocalTime.of(7, 0))
    private val started get() = generateSequence { shadowOf(app).nextStartedService }.count()

    private inner class FakeConnection(
        override val canBuzz: Boolean = true,
        val answer: (() -> ByteArray?)? = { null },
    ) : BandConnection {
        override val packets = Channel<Notification>()
        override suspend fun batteryPercent(): Int? = null
        override suspend fun buzz(pulses: Int): Boolean {
            answer?.invoke()?.let(haptics::frame)
            return answer != null
        }
        override fun close() = Unit
    }

    @Test fun `a buzz reports what is known about it`() = runTest {
        assertEquals(BuzzResult.NOT_CONNECTED, haptics.buzz())
        haptics.connected(FakeConnection(canBuzz = false))
        assertEquals(HapticsAccess.NOT_PAIRED, haptics.access.value)
        assertEquals(BuzzResult.NOT_PAIRED, haptics.buzz())
        haptics.connected(FakeConnection { eventFrame(60) })
        assertEquals(HapticsAccess.READY, haptics.access.value)
        assertEquals(BuzzResult.CONFIRMED, haptics.buzz())
        haptics.connected(FakeConnection())
        assertEquals(BuzzResult.SENT, haptics.buzz())
        haptics.connected(FakeConnection(answer = null))
        assertEquals(BuzzResult.FAILED, haptics.buzz())
    }

    @Test fun `an old connection that closes doesn't hide the new one`() {
        val old = FakeConnection()
        haptics.connected(old)
        haptics.connected(FakeConnection())
        haptics.disconnected(old)
        assertEquals(HapticsAccess.READY, haptics.access.value)
    }

    @Test fun `an alarm without days goes off once`() {
        assertTrue(haptics.saveAlarm(seven))
        assertEquals(AlarmState.Waiting(at("2026-01-06T07:00")), haptics.alarmState.value)
        assertEquals(at("2026-01-06T07:00"), alarms.single().triggerAtMs)
        clock = at("2026-01-06T07:00")
        haptics.goOffNow()
        assertEquals(AlarmState.GoingOff(clock, onPhone = false), haptics.alarmState.value)
        assertEquals(1, started)
        haptics.stopAlarm()
        assertEquals(AlarmState.Off, haptics.alarmState.value)
        assertFalse(haptics.alarm.value!!.enabled)
        assertTrue(alarms.isEmpty())
    }

    @Test fun `an early wake-up doesn't go off again that day`() {
        haptics.saveAlarm(seven.copy(days = DayOfWeek.entries.toSet(), windowMin = 30))
        clock = at("2026-01-06T06:40")
        haptics.goOffNow()
        haptics.goOffNow()
        assertEquals(1, started)
        haptics.stopAlarm()
        val tomorrow = AlarmState.Waiting(at("2026-01-07T07:00"))
        assertEquals(tomorrow, haptics.alarmState.value)
        haptics.reschedule()
        assertEquals(tomorrow, haptics.alarmState.value)
        haptics.saveAlarm(haptics.alarm.value!!.copy(phoneBackup = false))
        assertEquals(tomorrow, haptics.alarmState.value)
        // A different time is a new wish.
        haptics.saveAlarm(haptics.alarm.value!!.copy(time = LocalTime.of(6, 50)))
        assertEquals(AlarmState.Waiting(at("2026-01-06T06:50")), haptics.alarmState.value)
    }

    @Test fun `the alarm survives a restart of the app`() {
        val saved = seven.copy(days = setOf(DayOfWeek.MONDAY, DayOfWeek.FRIDAY), windowMin = 20, phoneBackup = false)
        haptics.saveAlarm(saved)
        val again = create().apply { restore() }
        assertEquals(saved, again.alarm.value)
        assertEquals(AlarmState.Waiting(at("2026-01-09T07:00")), again.alarmState.value)
        clock = at("2026-01-10T12:00")
        assertEquals(AlarmState.Waiting(at("2026-01-12T07:00")), create().apply { restore() }.alarmState.value)
    }

    @Test fun `nothing changes without permission for exact alarms, and null removes the alarm`() {
        haptics.saveAlarm(seven)
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        assertFalse(haptics.saveAlarm(seven.copy(time = LocalTime.NOON)))
        assertEquals(seven, haptics.alarm.value)
        assertTrue(haptics.saveAlarm(null))
        assertNull(haptics.alarm.value)
        assertEquals(AlarmState.Off, haptics.alarmState.value)
        assertTrue(alarms.isEmpty())
    }

    @Test fun `a tap on the band stops the alarm, but not while the band shakes itself`() = runTest {
        haptics.connected(FakeConnection())
        haptics.saveAlarm(seven)
        haptics.goOffNow()
        haptics.buzz()
        elapsed += 1_000
        assertFalse(haptics.frame(eventFrame(14)))
        assertTrue(haptics.alarmState.value is AlarmState.GoingOff)
        elapsed += IGNORE_TAPS_MS
        assertFalse(haptics.frame(eventFrame(14)))
        assertEquals(AlarmState.Off, haptics.alarmState.value)
    }

    @Test fun `only a tap that has nothing to do with a buzz or the alarm is a mark`() = runTest {
        haptics.connected(FakeConnection())
        assertTrue(haptics.frame(eventFrame(14)))
        haptics.buzz()
        elapsed += IGNORE_TAPS_MS - 1
        assertFalse(haptics.frame(eventFrame(14)))
        assertTrue("other events always count", haptics.frame(eventFrame(9)))
        elapsed += 1
        assertTrue(haptics.frame(eventFrame(14)))

        haptics.saveAlarm(seven)
        assertTrue("the alarm is only set", haptics.frame(eventFrame(14)))
        haptics.goOffNow()
        assertFalse(haptics.frame(eventFrame(14)))
        elapsed += IGNORE_TAPS_MS - 1
        assertFalse("a second tap to stop it", haptics.frame(eventFrame(14)))
        elapsed += 1
        assertTrue(haptics.frame(eventFrame(14)))
    }

    @Test fun `the clock change in spring moves a skipped time forward`() {
        val next = nextAlarm(WakeAlarm(LocalTime.of(2, 30)), ZonedDateTime.parse("2026-03-07T12:00-07:00[America/Denver]"))
        assertEquals(Instant.parse("2026-03-08T09:30:00Z"), next.toInstant())
    }

    @Test fun `the phone rings when the band is missing or nobody reacts`() = runTest {
        suspend fun phoneRingsAfter(backup: Boolean, result: BuzzResult): Long? {
            val start = currentTime
            var rang: Long? = null
            val job = launch { ring(backup, { result }) { rang = currentTime - start } }
            advanceTimeBy(GIVE_UP_MS + 1)
            assertTrue(job.isCompleted)
            return rang
        }
        assertEquals(MISSES_BEFORE_PHONE * BUZZ_EVERY_MS, phoneRingsAfter(true, BuzzResult.NOT_CONNECTED))
        assertEquals(BAND_ONLY_MS, phoneRingsAfter(true, BuzzResult.CONFIRMED))
        assertNull(phoneRingsAfter(false, BuzzResult.NOT_CONNECTED))
    }

    @Test fun `the service runs without a band and ends when the alarm is stopped`() {
        val real = Band.run { forget(); get(app) }.alarmHaptics
        real.saveAlarm(seven)
        app.sendBroadcast(Intent(app, AlarmReceiver::class.java).setAction("com.openband.app.band.RING"))
        shadowOf(Looper.getMainLooper()).idle()
        val controller = Robolectric.buildService(
            AlarmService::class.java,
            Intent(app, AlarmService::class.java),
        ).create().startCommand(0, 1)
        assertTrue(real.alarmState.value is AlarmState.GoingOff)
        assertEquals(1, shadowOf(controller.get()).lastForegroundNotification.actions.size)
        AlarmNotification.ring(app)
        val shown = shadowOf(app.getSystemService(NotificationManager::class.java))
        assertTrue(shown.allNotifications.any { it.flags and FLAG_INSISTENT != 0 })
        AlarmReceiver.stop(app).send()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(AlarmState.Off, real.alarmState.value)
        assertTrue(shown.allNotifications.none { it.flags and FLAG_INSISTENT != 0 })
        controller.destroy()
    }
}
