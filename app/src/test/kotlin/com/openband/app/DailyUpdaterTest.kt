package com.openband.app

import com.openband.app.model.*
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DailyUpdaterTest {
    private val zone = ZoneId.of("America/Denver")
    private val today = LocalDate.of(2026, 3, 9) // the clocks changed on 8 March
    private fun at(date: LocalDate, hour: Int, minute: Int = 0) =
        ZonedDateTime.of(date, java.time.LocalTime.of(hour, minute), zone).toInstant().toEpochMilli()

    private val noMeasurements = FakeMeasurements()
    private val version = object : ScoredVersion { override var value = 1 }

    @Test fun `no samples leaves no row`() = runBlocking {
        val store = FakeStore(emptyList())
        DailyUpdater(store, FakeEngine(), noMeasurements, null, null, version, { zone }, { at(today, 12) }).refresh()
        assertTrue(store.saved.isEmpty())
    }

    @Test fun `each day gets only its own window`() = runBlocking {
        val y = today.minusDays(1)
        val times = listOf(at(y.minusDays(1), 17), at(y.minusDays(1), 19), at(y, 12), at(y, 20), at(today, 8))
        val store = FakeStore(times.map { HeartSample(it, 60) })
        val engine = FakeEngine()
        DailyUpdater(store, engine, noMeasurements, null, null, version, { zone }, { at(today, 12) }).refresh()
        assertEquals(times.subList(1, 4), engine.seen[y])
        assertEquals(times.subList(3, 5), engine.seen[today])
        assertEquals(at(today, 0), engine.now[y])
        assertEquals(at(today, 12), engine.now[today])
    }

    @Test fun `days without the app open are caught up`() = runBlocking {
        val days = (0L..4L).map { today.minusDays(it) }
        val store = FakeStore(days.reversed().map { HeartSample(at(it, 9), 60) })
        store.saveDaily(DailyMetrics(days[4], recovery = 1.0, coverage = 0.1))
        DailyUpdater(store, FakeEngine(), noMeasurements, null, null, version, { zone }, { at(today, 12) }).refresh()
        assertEquals(days.toSet(), store.saved.keys)
        assertEquals(0.5, store.saved.getValue(days[4]).coverage, 0.0)
    }

    @Test fun `a workout over midnight is stored once, on the day it starts`() = runBlocking {
        val start = at(today.minusDays(1), 23, 30)
        val store = FakeStore((0..60).map { HeartSample(start + it * 60_000L, 140) })
        DailyUpdater(store, FakeEngine(), noMeasurements, null, null, version, { zone }, { at(today, 12) }).refresh()
        val all = store.workouts.values.flatten().filter { it.startMs == start }
        assertEquals(1, all.size)
        assertEquals(at(today, 0, 30), all.single().endMs)
    }

    @Test fun `new formulas are applied to every past day once`() = runBlocking {
        val old = today.minusDays(100)
        val store = FakeStore(listOf(old, today).map { HeartSample(at(it, 9), 60) })
        store.saveDaily(DailyMetrics(old, coverage = 0.1))
        val engine = FakeEngine()
        version.value = 0
        val updater = DailyUpdater(store, engine, noMeasurements, null, null, version, { zone }, { at(today, 12) })
        updater.refresh()
        assertEquals(0.5, store.saved.getValue(old).coverage, 0.0)
        assertEquals(1, version.value)
        engine.seen.clear()
        updater.refresh()
        assertEquals(setOf(today), engine.seen.keys)
    }

    @Test fun `signals and corrections of the night reach the engine`() = runBlocking {
        val unlock = Measurement(at(today.minusDays(1), 23), MeasurementKind.PHONE_IN_USE, 1.0, "phone")
        val early = unlock.copy(timeMs = at(today.minusDays(1), 17))
        val correction = SleepCorrection(today, at(today, 0), at(today, 7))
        val corrections = object : SleepCorrectionStore {
            override suspend fun saveSleepCorrection(correction: SleepCorrection) = TODO()
            override suspend fun deleteSleepCorrection(date: LocalDate) = TODO()
            override fun sleepCorrections(from: LocalDate, to: LocalDate) = flowOf(listOf(correction).filter { it.date in from..to })
        }
        val inputs = mutableListOf<DayInput>()
        val engine = object : MetricsEngine by FakeEngine() {
            override fun daily(input: DayInput) = DailyMetrics(input.date, coverage = 0.5).also { inputs += input }
        }
        val store = FakeStore(listOf(HeartSample(at(today, 8), 60)))
        DailyUpdater(store, engine, FakeMeasurements(listOf(early, unlock)), corrections, null, version, { zone }, { at(today, 12) }).refresh()
        assertEquals(listOf(unlock), inputs.single().signals)
        assertEquals(correction, inputs.single().correction)
    }

    @Test fun `the phone's state from before the evening counts unless the recording has a hole after it`() {
        val y = today.minusDays(1)
        fun phone(hour: Int, minute: Int) = Measurement(at(y, hour, minute), MeasurementKind.PHONE_IN_USE, 0.0, "phone")
        val signals = listOf(phone(5, 0), phone(16, 0), phone(17, 30), phone(21, 0))
        fun given(recorded: List<Long>): List<Measurement> = runBlocking {
            val inputs = mutableListOf<DayInput>()
            val engine = object : MetricsEngine by FakeEngine() {
                override fun daily(input: DayInput) = DailyMetrics(input.date, coverage = 0.5).also { inputs += input }
            }
            val store = FakeStore((recorded + at(today, 8)).map { HeartSample(it, 60) })
            DailyUpdater(store, engine, FakeMeasurements(signals), null, null, version, { zone }, { at(today, 12) }).refresh()
            inputs.single { it.date == today }.signals
        }
        val steady = (at(y, 17, 30) until at(y, 18) step 60_000).toList()
        assertEquals(signals.takeLast(2), given(steady))
        assertEquals(signals.takeLast(1), given(steady.filter { it < at(y, 17, 40) || it > at(y, 17, 52) }))
        assertEquals(signals.takeLast(1), given(emptyList()))
    }

    @Test fun `a workout nobody stopped is left out after four hours`() = runBlocking {
        val running = listOf(LoggedWorkout(at(today, 7), null, id = 1), LoggedWorkout(at(today, 9), null, id = 2))
        val log = object : WorkoutLogStore {
            override suspend fun saveLoggedWorkout(workout: LoggedWorkout) = TODO()
            override suspend fun deleteLoggedWorkout(id: Long) = TODO()
            override fun loggedWorkouts(startMs: Long, endMs: Long) = flowOf(running)
            override fun runningWorkout() = TODO()
        }
        val inputs = mutableListOf<DayInput>()
        val engine = object : MetricsEngine by FakeEngine() {
            override fun daily(input: DayInput) = DailyMetrics(input.date, coverage = 0.5).also { inputs += input }
        }
        val store = FakeStore(listOf(HeartSample(at(today, 8), 60)))
        DailyUpdater(store, engine, noMeasurements, null, log, version, { zone }, { at(today, 12) }).refresh()
        assertEquals(listOf(running[1]), inputs.single().logged)
    }

    @Test fun `deleting waits for a run in progress`() = runBlocking {
        val reading = CompletableDeferred<Unit>()
        val goOn = CompletableDeferred<Unit>()
        val inner = FakeStore(listOf(HeartSample(at(today, 8), 60)))
        val store = object : SampleStore by inner {
            override suspend fun samples(startMs: Long, endMs: Long): List<HeartSample> {
                reading.complete(Unit)
                goOn.await()
                return inner.samples(startMs, endMs)
            }
            override suspend fun deleteEverything() = inner.saved.clear()
        }
        val updater = DailyUpdater(store, FakeEngine(), noMeasurements, null, null, version, { zone }, { at(today, 12) })
        val run = launch { updater.refresh() }
        reading.await()
        val delete = launch { updater.deleteEverything() }
        yield()
        goOn.complete(Unit)
        run.join()
        delete.join()
        assertTrue(inner.saved.isEmpty())
    }

    /** Reports the whole input as one workout, so a test can see where it was cut. */
    private class FakeEngine : MetricsEngine {
        val seen = mutableMapOf<LocalDate, List<Long>>()
        val now = mutableMapOf<LocalDate, Long>()
        override fun daily(date: LocalDate, zone: ZoneId, samples: List<HeartSample>, history: List<DailyMetrics>, profile: UserProfile, nowMs: Long): DailyMetrics {
            seen[date] = samples.map { it.timeMs }
            now[date] = nowMs
            return DailyMetrics(date, coverage = 0.5)
        }
        override fun workouts(samples: List<HeartSample>, restingHr: Double?, profile: UserProfile) =
            if (samples.isEmpty()) emptyList() else listOf(Workout(samples.first().timeMs, samples.last().timeMs, 140, 140, 5.0))
        override fun liveHrv(samples: List<HeartSample>): Double? = null
        override fun liveStress(samples: List<HeartSample>, history: List<DailyMetrics>): Double? = null
    }
}
