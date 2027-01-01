package com.openband.app

import com.openband.app.model.AlarmState
import com.openband.app.model.BandHaptics
import com.openband.app.model.Measurement
import com.openband.app.model.MeasurementKind
import com.openband.app.model.MeasurementStore
import com.openband.app.model.SampleStore
import com.openband.app.model.WakeTiming
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Lets the alarm go off a little early, inside the window the person chose, once they seem to be stirring.
 *
 * It only ever makes an alarm earlier. The alarm at the set time belongs to :band and doesn't depend on this.
 */
class EarlyWake(
    private val haptics: BandHaptics,
    private val timing: WakeTiming,
    private val store: SampleStore,
    private val measurements: MeasurementStore,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    suspend fun run() {
        combine(haptics.alarm, haptics.alarmState) { alarm, state ->
            val latest = (state as? AlarmState.Waiting)?.nextMs
            if (latest == null || alarm == null || alarm.windowMin == 0) null
            else latest - alarm.windowMin * 60_000L to latest
        }.distinctUntilChanged().collectLatest { window -> if (window != null) watch(window.first, window.second) }
    }

    private suspend fun watch(from: Long, latest: Long) {
        while (nowMs() < latest) {
            val wait = from - nowMs()
            // In short steps, because a phone that sleeps in between stretches a long one.
            if (wait > 0) {
                delay(wait.coerceAtMost(MAX_STEP_MS))
                continue
            }
            val now = nowMs()
            if (timing.isGoodMoment(store.samples(eveningBefore(latest), now + 1), now)) {
                haptics.goOffNow()
                // Kept so the limits in WakeTiming can be checked against real nights.
                measurements.addMeasurements(listOf(Measurement(now, MeasurementKind.EARLY_WAKE, 1.0, "app")))
                return
            }
            delay(CHECK_EVERY_MS)
        }
    }

    private fun eveningBefore(time: Long): Long =
        Instant.ofEpochMilli(time).atZone(zone()).toLocalDate().minusDays(1)
            .atTime(LocalTime.of(18, 0)).atZone(zone()).toInstant().toEpochMilli()

    private companion object {
        const val CHECK_EVERY_MS = 60_000L
        const val MAX_STEP_MS = 5 * 60_000L
    }
}
