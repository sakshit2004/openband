package com.openband.app

import com.openband.app.model.*
import java.io.IOException
import java.lang.reflect.Proxy
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HealthLinksSyncTest {
    private inline fun <reified T> nothing() = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(T::class.java)) { _, m, _ -> error(m.name) } as T

    /** Half an hour off, so that hours and days don't line up. */
    private val zone = ZoneId.of("Asia/Kolkata")
    private var today = LocalDate.of(2026, 3, 10)
    private fun at(date: LocalDate, hour: Int, minute: Int = 0) = date.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
    private var now = at(today, 20)
    private fun night(date: LocalDate) = DailyMetrics(date, sleep = SleepSession(at(date, 0, 30), at(date, 7), listOf(StageSpan(at(date, 0, 30), at(date, 7), SleepStage.ASLEEP)), 0.8), naps = listOf(SleepSession(at(date, 14), at(date, 15), emptyList(), 0.5)), coverage = 1.0)
    private var days = (0L..40L).map { night(today.minusDays(it)) }.reversed()
    private var workouts = listOf(Workout(at(today, 9), at(today, 10), 140, 170, 12.0, type = "Running"))
    private var logged = listOf(LoggedWorkout(at(today, 9), at(today, 10), "Running", id = 1), LoggedWorkout(at(today, 12), at(today, 13), "Yoga", id = 2), LoggedWorkout(at(today, 16), at(today, 17), dismissed = true, id = 3), LoggedWorkout(at(today, 19), null, id = 4))
    private var beats = (1L..26 * 360).map { HeartSample(now - it * 10_000, 60) }.reversed()
    private var profile = UserProfile(birthYear = 1990)
    private val kept = mutableListOf<Measurement>()

    private inner class Records : HealthRecords {
        override var isAvailable = true
        var granted = HealthLink.entries.map(::permission).toSet()
        val there = mutableMapOf<String, Shared>()
        var writes = 0
        var fails = false
        var readings = listOf<Reading>()
        override fun permission(link: HealthLink) = "permission $link"
        override suspend fun granted() = granted
        override suspend fun write(records: List<Shared>, version: Long) { if (fails) throw IOException("busy"); writes += records.size; records.forEach { there[it.id] = it } }
        override suspend fun delete(link: HealthLink, ids: List<String>) { there -= ids.toSet() }
        override suspend fun deleteAll(link: HealthLink) { there.keys.removeAll { it.startsWith(link.prefix) } }
        override suspend fun read(link: HealthLink, from: Instant) = readings
    }
    private val HealthLink.prefix get() = when (this) { HealthLink.WRITE_SLEEP -> "sleep"; HealthLink.WRITE_WORKOUTS -> "workout"; else -> "heart" }

    private val records = Records()
    private val sync = HealthLinksSync(
        RuntimeEnvironment.getApplication(),
        object : SampleStore by nothing() {
            override fun daily(from: LocalDate, to: LocalDate) = flowOf(days.filter { it.date in from..to })
            override fun workouts(startMs: Long, endMs: Long) = flowOf(workouts.filter { it.startMs in startMs until endMs })
            override suspend fun samples(startMs: Long, endMs: Long) = beats.filter { it.timeMs in startMs until endMs }
            override fun profile() = flowOf(profile)
            override suspend fun saveProfile(profile: UserProfile) { this@HealthLinksSyncTest.profile = profile }
        },
        object : WorkoutLogStore by nothing() { override fun loggedWorkouts(startMs: Long, endMs: Long) = flowOf(logged) },
        object : MeasurementStore {
            override suspend fun addMeasurements(measurements: List<Measurement>) { kept += measurements }
            override fun measurements(kind: String, startMs: Long, endMs: Long) = flowOf(kept.filter { it.kind == kind }.sortedBy { it.timeMs })
        },
        records, CoroutineScope(Dispatchers.Unconfined), { zone }, { now },
    )

    @Test fun `nothing is written or read until a kind is turned on`() = runBlocking {
        records.readings = listOf(Reading("a", now, mapOf(MeasurementKind.WEIGHT_KG to 70.0)))
        sync.sync(reading = true)
        assertEquals(0, records.writes)
        assertTrue(kept.isEmpty())
        sync.set(HealthLink.WRITE_WORKOUTS, true)
        assertEquals(setOf(HealthLink.WRITE_WORKOUTS), sync.on.first())
        assertEquals(listOf("Running", "Yoga"), records.there.values.map { (it as Shared.Exercise).type })
    }

    @Test fun `each thing is written once, changed when it changes, and removed when it is gone`() = runBlocking {
        sync.set(HealthLink.WRITE_SLEEP, true)
        assertEquals("30 days and today, each with a nap", 62, records.there.size)
        sync.sync(reading = false)
        assertEquals(62, records.writes)
        // The next day the oldest falls out of sight, which doesn't mean that it was deleted.
        today = today.plusDays(1); now = at(today, 20); days = days + night(today)
        sync.sync(reading = false)
        assertEquals(64, records.there.size)
        val last = days.last()
        days = days.dropLast(1) + last.copy(sleep = last.sleep!!.copy(endMs = at(today, 8)), naps = emptyList())
        sync.sync(reading = false)
        assertEquals(63, records.there.size)
        assertEquals(at(today, 8), (records.there.getValue("sleep-${last.sleep!!.startMs}") as Shared.Night).endMs)
    }

    @Test fun `heart rate comes in whole hours without doubles`() = runBlocking {
        sync.set(HealthLink.WRITE_HEART_RATE, true)
        val sent = records.there.values.flatMap { (it as Shared.Heart).beats }
        assertEquals(beats.size, sent.size)
        assertEquals(sent.size, sent.distinct().size)
        val writes = records.writes
        sync.sync(reading = false)
        assertEquals(writes, records.writes)
    }

    @Test fun `a failure is made up for later`() = runBlocking {
        records.fails = true
        sync.set(HealthLink.WRITE_SLEEP, true)
        records.fails = false
        sync.sync(reading = false)
        assertEquals(62, records.there.size)
    }

    @Test fun `readings come once, and the newest weight goes to the profile`() = runBlocking {
        records.readings = listOf(Reading("a", now - 5000, mapOf(MeasurementKind.WEIGHT_KG to 71.0)), Reading("b", now - 9000, mapOf(MeasurementKind.WEIGHT_KG to 70.0)))
        sync.set(HealthLink.READ_WEIGHT, true)
        assertEquals(71.0, profile.weightKg)
        assertEquals(2, kept.size)
        kept.clear() // The person deleted them here.
        sync.sync(reading = true)
        assertTrue(kept.isEmpty())
        kept += Measurement(now, MeasurementKind.WEIGHT_KG, 80.0, "person")
        profile = profile.copy(weightKg = 80.0)
        records.readings += Reading("c", now - 1000, mapOf(MeasurementKind.WEIGHT_KG to 72.0))
        sync.sync(reading = true)
        assertEquals("An older one doesn't count", 80.0, profile.weightKg)
    }

    @Test fun `taking it back deletes everything and turns writing off`() = runBlocking {
        sync.set(HealthLink.WRITE_SLEEP, true); sync.set(HealthLink.WRITE_WORKOUTS, true); sync.set(HealthLink.READ_GLUCOSE, true)
        assertTrue(sync.removeWritten())
        assertTrue(records.there.isEmpty())
        sync.sync(reading = true)
        assertTrue(records.there.isEmpty())
        assertEquals(setOf(HealthLink.READ_GLUCOSE), sync.on.first())
        sync.set(HealthLink.WRITE_SLEEP, true)
        assertEquals(62, records.there.size)
        records.granted = emptySet()
        assertFalse("Says so when it may not", sync.removeWritten())
    }

    @Test fun `Health Connect takes the records as they are`() {
        listOf(
            Shared.Night("sleep-1", at(today, 0), at(today, 7), listOf(StageSpan(at(today.minusDays(1), 23), at(today, 2), SleepStage.AWAKE), StageSpan(at(today, 2), at(today, 7), SleepStage.ASLEEP))),
            Shared.Exercise("workout-1", at(today, 9), at(today, 10), null), Shared.Heart("heart-1", listOf(now to 60)),
        ).forEach { HealthConnectRecords.record(it, 1) }
    }
}
