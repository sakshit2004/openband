package com.openband.app

import com.openband.app.model.*
import com.openband.app.metrics.HeartMetricsEngine
import java.lang.reflect.Proxy
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReminderChecksTest {
    private inline fun <reified T> nothing() = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(T::class.java)) { _, m, _ -> error(m.name) } as T

    private val today = LocalDate.of(2026, 3, 10)
    private fun at(hour: Int, minute: Int = 0, date: LocalDate = today) = date.atTime(hour, minute).toInstant(ZoneOffset.UTC).toEpochMilli()

    private var now = at(12)
    private var days = emptyList<DailyMetrics>()
    private var heart = emptyList<HeartSample>()
    private var journal = emptyList<JournalEntry>()
    private var wrist = emptyList<Measurement>()
    private var running: LoggedWorkout? = null
    private var state: BandState = BandState.Idle
    private var alarm: Long? = null
    private var steps: Long? = null
    private var far = false
    private val shown = mutableMapOf<ReminderKind, Long>()

    private val checks = ReminderChecks(
        object : SampleStore by nothing() {
            override suspend fun samples(startMs: Long, endMs: Long) = heart.filter { it.timeMs in startMs until endMs }
            override fun latestSample() = flowOf(heart.lastOrNull())
            override fun daily(from: LocalDate, to: LocalDate) = flowOf(days.filter { it.date in from..to })
            override fun journal(startMs: Long, endMs: Long) = flowOf(journal.filter { it.timeMs in startMs until endMs })
            override fun profile() = flowOf(UserProfile())
        },
        object : MeasurementStore by nothing() {
            override fun measurements(kind: String, startMs: Long, endMs: Long) = flowOf(wrist.filter { it.kind == kind && it.timeMs in startMs until endMs })
        },
        object : WorkoutLogStore by nothing() { override fun runningWorkout() = flowOf(running) },
        HeartMetricsEngine(),
        object : ReminderMemory {
            override fun get(kind: ReminderKind) = shown[kind] ?: 0
            override fun set(kind: ReminderKind, value: Long) { shown[kind] = value }
        },
        { state }, { true }, { alarm }, { _, _ -> steps }, { far }, { ZoneOffset.UTC }, { now },
    )

    private fun due(vararg on: ReminderKind) = runBlocking { checks.due(ReminderSettings(on.toSet())).map { it.title } }
    private fun night(date: LocalDate) = DailyMetrics(date, sleep = SleepSession(at(23, date = date.minusDays(1)), at(7, date = date), emptyList(), 0.8), coverage = 1.0)
    private fun beats(minutes: Int, bpm: Int) = (minutes * 6 downTo 1).map { HeartSample(now - it * 10_000L, bpm) }

    @Test fun `the morning report comes once, when they are really up`() {
        days = listOf(night(today))
        now = at(7, 20)
        assertEquals(emptyList<String>(), due(ReminderKind.MORNING_REPORT))
        now = at(8)
        assertTrue(checks.awaitsReport(ReminderSettings()))
        assertEquals(1, due(ReminderKind.MORNING_REPORT).size)
        assertEquals(emptyList<String>(), due(ReminderKind.MORNING_REPORT))
        assertTrue(!checks.awaitsReport(ReminderSettings()))
        shown.clear()
        now = at(14)
        assertEquals(emptyList<String>(), due(ReminderKind.MORNING_REPORT))
    }

    @Test fun `bedtime follows the alarm, also when it is after midnight`() {
        days = (0L..9L).map { night(today.minusDays(it)) }.reversed()
        alarm = at(9, date = today.plusDays(1))
        val found = (0 until 24 * 60 step 5).mapNotNull { m -> now = at(12) + m * 60_000L; due(ReminderKind.BEDTIME).firstOrNull()?.let { it to now } }
        assertEquals(1, found.size)
        val (title, time) = found.single()
        assertTrue(title, title.startsWith("In bed by 0"))
        assertTrue(time > at(23))
    }

    @Test fun `no bedtime while usual times belong to another time zone`() {
        days = (0L..9L).map { night(today.minusDays(it)) }.reversed()
        fun found() = (0 until 24 * 60 step 5).count { m -> now = at(12) + m * 60_000L; due(ReminderKind.BEDTIME).isNotEmpty() }
        far = true
        assertEquals(0, found())
        far = false
        assertEquals(1, found())
    }

    @Test fun `journal, battery and lost signal come once each`() {
        now = at(19, 59); assertEquals(emptyList<String>(), due(ReminderKind.JOURNAL))
        now = at(20); assertEquals(listOf("How was your day?"), due(ReminderKind.JOURNAL))
        assertEquals(emptyList<String>(), due(ReminderKind.JOURNAL))
        shown.clear()
        journal = listOf(JournalEntry(at(9), JournalKind.entries.first(), 1.0))
        assertEquals(emptyList<String>(), due(ReminderKind.JOURNAL))

        fun battery(percent: Int) = BandState.Connected("Band", percent, true).let { state = it; due(ReminderKind.BAND_BATTERY) }
        assertEquals(listOf(0, 1, 0, 0, 1), listOf(21, 20, 19, 80, 15).map { battery(it).size })

        heart = beats(5, 60)
        now += 50 * 60_000; assertEquals(emptyList<String>(), due(ReminderKind.RECORDING_STOPPED))
        now += 15 * 60_000
        wrist = listOf(Measurement(heart.last().timeMs - 2_000, MeasurementKind.ON_WRIST, 0.0, "band"))
        assertEquals("Taken off on purpose", emptyList<String>(), due(ReminderKind.RECORDING_STOPPED))
        wrist = emptyList()
        assertEquals(1, due(ReminderKind.RECORDING_STOPPED).size)
        assertEquals(emptyList<String>(), due(ReminderKind.RECORDING_STOPPED))
    }

    @Test fun `heart rate alerts need ten full minutes, no workout, and stay quiet for a while after`() {
        heart = beats(9, 130)
        assertEquals(emptyList<String>(), due(ReminderKind.HIGH_HEART_RATE))
        heart = beats(10, 130)
        assertEquals("Off unless turned on", emptyList<String>(), runBlocking { checks.due(ReminderSettings()) }.map { it.title })
        running = LoggedWorkout(now - 60_000, null)
        assertEquals(emptyList<String>(), due(ReminderKind.HIGH_HEART_RATE))
        running = null
        steps = 400
        assertEquals("While walking", emptyList<String>(), due(ReminderKind.HIGH_HEART_RATE))
        steps = 20
        assertEquals(1, due(ReminderKind.HIGH_HEART_RATE).size)
        now += 3_600_000; heart = beats(10, 130)
        assertEquals(emptyList<String>(), due(ReminderKind.HIGH_HEART_RATE))
        heart = beats(10, 38)
        assertEquals(1, due(ReminderKind.LOW_HEART_RATE).size)
    }

    @Test fun `the night is quiet`() {
        now = at(23, 30)
        heart = beats(10, 130)
        state = BandState.Connected("Band", 5, true)
        assertEquals(emptyList<String>(), due(*ReminderKind.entries.toTypedArray()))
        now = at(3)
        heart = beats(10, 130)
        assertEquals(emptyList<String>(), due(*ReminderKind.entries.toTypedArray()))
        // Without any choice of the person, and after hours of silence.
        heart = listOf(HeartSample(now - 3 * 3_600_000, 60))
        listOf(at(23, 30), at(3)).forEach { now = it; assertEquals(emptyList<Reminder>(), runBlocking { checks.due(ReminderSettings()) }) }
    }

    @Test fun `a kind that is turned off doesn't come`() {
        state = BandState.Connected("Band", 5, true)
        val on = ReminderSettings()
        assertEquals(emptyList<Reminder>(), runBlocking { checks.due(on.copy(on = on.on - ReminderKind.BAND_BATTERY)) })
        assertEquals(listOf("Band battery at 5%"), runBlocking { checks.due(on) }.map { it.title })
    }
}
