package com.openband.app

import com.openband.app.model.*
import java.time.LocalTime
import java.time.ZoneOffset
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EarlyWakeTest {
    private val min = 60_000L
    private val latest = 7 * 60 * min
    private val logged = mutableListOf<Long>()

    private class FakeHaptics(windowMin: Int, latest: Long, private val now: () -> Long) : BandHaptics {
        val wentOffAt = mutableListOf<Long>()
        override val access = MutableStateFlow(HapticsAccess.READY)
        override suspend fun buzz() = BuzzResult.SENT
        override val alarm = MutableStateFlow<WakeAlarm?>(WakeAlarm(LocalTime.of(7, 0), windowMin = windowMin))
        override fun saveAlarm(alarm: WakeAlarm?) = true
        override val alarmState = MutableStateFlow<AlarmState>(AlarmState.Waiting(latest))
        override fun goOffNow() {
            wentOffAt += now()
            alarmState.value = AlarmState.GoingOff(now(), false)
        }
        override fun stopAlarm() = Unit
    }

    /** Runs a night from midnight, stirring from [stirsAt] on, and returns when the alarm went off early. */
    private fun TestScope.night(windowMin: Int, stirsAt: Long, change: (FakeHaptics) -> Unit = {}): List<Long> {
        val haptics = FakeHaptics(windowMin, latest) { currentTime }
        val timing = object : WakeTiming {
            override fun isGoodMoment(samples: List<HeartSample>, nowMs: Long) = nowMs >= stirsAt
        }
        val log = object : MeasurementStore {
            override suspend fun addMeasurements(measurements: List<Measurement>) { logged += measurements.map { it.timeMs } }
            override fun measurements(kind: String, startMs: Long, endMs: Long) = flowOf(emptyList<Measurement>())
        }
        val early = EarlyWake(haptics, timing, FakeStore(emptyList()), log, { ZoneOffset.UTC }, { currentTime })
        backgroundScope.launch { early.run() }
        advanceTimeBy(min)
        change(haptics)
        advanceTimeBy(10 * 60 * min)
        return haptics.wentOffAt
    }

    @Test fun `goes off once, when the person stirs inside the window`() = runTest {
        assertEquals(listOf(latest - 10 * min), night(30, latest - 10 * min))
        assertEquals(listOf(latest - 10 * min), logged)
    }

    @Test fun `stirring before the window waits for it to open`() = runTest {
        assertEquals(listOf(latest - 30 * min), night(30, 0))
    }

    @Test fun `without stirring, leaves the set time alone`() = runTest {
        assertEquals(emptyList<Long>(), night(30, latest))
    }

    @Test fun `without a window, does nothing`() = runTest {
        assertEquals(emptyList<Long>(), night(0, 0))
    }

    @Test fun `an alarm removed in the night stays silent`() = runTest {
        assertEquals(emptyList<Long>(), night(30, 0) { it.alarm.value = null; it.alarmState.value = AlarmState.Off })
    }
}
