package com.openband.app.band

import android.database.sqlite.SQLiteDatabase
import com.openband.app.model.ChatRow
import com.openband.app.model.DailyMetrics
import com.openband.app.model.HeartSample
import com.openband.app.model.JournalEntry
import com.openband.app.model.JournalKind
import com.openband.app.model.LoggedWorkout
import com.openband.app.model.Measurement
import com.openband.app.model.MeasurementKind
import com.openband.app.model.RecordingGap
import com.openband.app.model.Sex
import com.openband.app.model.SleepCorrection
import com.openband.app.model.SleepSession
import com.openband.app.model.SleepStage
import com.openband.app.model.StageSpan
import com.openband.app.model.UserProfile
import com.openband.app.model.Workout
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class SqliteStoreTest {
    private val store = SqliteStore(RuntimeEnvironment.getApplication())
    private val day = LocalDate.of(2026, 1, 2)

    @After fun close() = store.close()

    @Test fun `samples come back in order, without the end of the range`() = runBlocking {
        val samples = listOf(HeartSample(1_000, 60, listOf(1000, 990)), HeartSample(2_000, 61), HeartSample(3_000, 62))
        store.addSamples(samples.reversed())
        assertEquals(samples.take(2), store.samples(1_000, 3_000))
        assertEquals(samples.last(), store.latestSample().first())
    }

    @Test fun `samples survive a restart`() = runBlocking {
        store.addSamples(listOf(HeartSample(1_000, 60)))
        store.close()
        val reopened = SqliteStore(RuntimeEnvironment.getApplication())
        assertEquals(1, reopened.samples(0, 2_000).size)
        reopened.close()
    }

    @Test fun `packets are kept byte for byte, also those nobody can read yet`() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val odd = byteArrayOf(0x16, 0, -1, 0x7F, 3)
        store.addPackets("AA", listOf(RawPacket(1_000, "2a37", byteArrayOf(0, 60), HeartSample(1_000, 60)), RawPacket(2_000, "fd4b0004", odd)))
        store.addPackets("AA", listOf(RawPacket(3_000, "2a37", odd)))
        assertEquals(listOf(HeartSample(1_000, 60)), store.samples(0, 5_000))
        store.close()
        SQLiteDatabase.openDatabase(context.getDatabasePath("band.db").path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            val query = "SELECT p.time_ms, b.address, p.channel, p.data FROM packets p JOIN bands b ON b.id = p.band_id ORDER BY p.id"
            db.rawQuery(query, null).use {
                assertEquals(3, it.count)
                it.moveToPosition(1)
                assertEquals(listOf("2000", "AA", "fd4b0004"), (0..2).map(it::getString))
                assertArrayEquals(odd, it.getBlob(3))
            }
        }
    }

    @Test fun `a damaged database is moved aside, not deleted`() = runBlocking {
        val file = RuntimeEnvironment.getApplication().getDatabasePath("band.db")
        file.parentFile!!.mkdirs()
        val damaged = ByteArray(8192) { 7 }
        file.writeBytes(damaged)
        store.addSamples(listOf(HeartSample(1_000, 60)))
        assertEquals(1, store.samples(0, 2_000).size)
        val kept = file.parentFile!!.listFiles()!!.single { "damaged" in it.name }
        assertArrayEquals(damaged, kept.readBytes())
        store.deleteEverything()
        assertTrue(file.parentFile!!.listFiles()!!.none { "damaged" in it.name })
    }

    @Test fun `measurements are replaced by time, kind and source, and deleted with everything else`() = runBlocking {
        val on = Measurement(1_000, MeasurementKind.ON_WRIST, 1.0, "band")
        val other = on.copy(source = "phone", value = 0.0)
        store.addMeasurements(listOf(on.copy(value = 0.0), other, on, Measurement(1_000, MeasurementKind.TAP, 1.0, "band")))
        assertEquals(listOf(on, other), store.measurements(MeasurementKind.ON_WRIST, 1_000, 2_000).first())
        assertEquals(emptyList<Measurement>(), store.measurements(MeasurementKind.ON_WRIST, 0, 1_000).first())
        store.deleteEverything()
        assertEquals(emptyList<Measurement>(), store.measurements(MeasurementKind.TAP, 0, 2_000).first())
    }

    @Test fun `gaps are clipped to the range`() = runBlocking {
        store.addSamples((0..30L).map { HeartSample(it * 1_000, 60) })
        assertEquals(listOf(RecordingGap(30_000, 90_000)), store.gaps(20_000, 90_000))
    }

    @Test fun `latest sample updates while watched`() = runBlocking {
        val first = CompletableDeferred<Unit>()
        val seen = async { store.latestSample().onEach { first.complete(Unit) }.take(2).toList() }
        first.await()
        store.addSamples(listOf(HeartSample(1_000, 60)))
        assertEquals(listOf(null, HeartSample(1_000, 60)), withTimeout(5_000) { seen.await() })
    }

    @Test fun `a full day keeps every value`() = runBlocking {
        val stages = listOf(StageSpan(10, 20, SleepStage.LIGHT), StageSpan(20, 30, SleepStage.AWAKE))
        val full = DailyMetrics(day, 66.5, 12.25, 51.0, 88.0, SleepSession(10, 30, stages, 0.6), 80.0, 1.5, 0.9)
            .copy(
                naps = listOf(SleepSession(40, 50, confidence = 0.25), SleepSession(60, 90, stages, 0.5)),
                breathsPerMin = 14.5,
                zoneMs = listOf(5, 4, 3, 2, 0),
            )
        store.saveDaily(full)
        assertEquals(listOf(full), store.daily(day, day).first())
    }

    @Test fun `unmeasured values stay null and a second save replaces the first`() = runBlocking {
        val empty = DailyMetrics(day, coverage = 0.0)
        val unstaged = DailyMetrics(day.plusDays(1), sleep = SleepSession(10, 30, confidence = 0.2), coverage = 0.1)
        store.saveDaily(empty.copy(recovery = 50.0))
        store.saveDaily(empty)
        store.saveDaily(unstaged)
        assertEquals(listOf(empty, unstaged), store.daily(day, day.plusDays(1)).first())
    }

    @Test fun `journal entries get an id and can be deleted`() = runBlocking {
        val entry = JournalEntry(1_000, JournalKind.CAFFEINE, 95.0, "it's coffee")
        val id = store.addJournalEntry(entry)
        assertEquals(listOf(entry.copy(id = id)), store.journal(0, 2_000).first())
        store.deleteJournalEntry(id)
        assertEquals(emptyList<JournalEntry>(), store.journal(0, 2_000).first())
    }

    @Test fun `replacing workouts leaves those outside the range alone`() = runBlocking {
        val early = Workout(100, 200, 120, 150, 8.0)
        val late = Workout(1_000, 2_000, 130, 160, 10.0, 300.0, 25, listOf(1, 2, 3, 4, 5), 900, "Run", 7)
        store.replaceWorkouts(0, 3_000, listOf(early, late))
        store.replaceWorkouts(0, 500, emptyList())
        assertEquals(listOf(late), store.workouts(0, 3_000).first())
        assertThrows(IllegalArgumentException::class.java) { runBlocking { store.replaceWorkouts(0, 50, listOf(late)) } }
        Unit
    }

    @Test fun `deleting a measurement leaves its neighbours alone`() = runBlocking {
        val gone = Measurement(1_000, "water", 250.0, "person")
        val others = listOf(gone.copy(source = "other"), gone.copy(timeMs = 1_001))
        store.addMeasurements(others + gone + gone.copy(kind = "weight"))
        repeat(2) { store.deleteMeasurement(gone) }
        assertEquals(others, store.measurements("water", 0, 9_000).first())
        assertEquals(1, store.measurements("weight", 0, 9_000).first().size)
    }

    @Test fun `a sleep correction is replaced by date and can be taken back`() = runBlocking {
        store.saveSleepCorrection(SleepCorrection(day, 1, 2))
        val better = SleepCorrection(day, 3, 4)
        store.saveSleepCorrection(better)
        assertEquals(listOf(better), store.sleepCorrections(day, day).first())
        store.deleteSleepCorrection(day)
        assertEquals(emptyList<SleepCorrection>(), store.sleepCorrections(day, day).first())
    }

    @Test fun `logged workouts run, end, overlap a range and stay out of replaceWorkouts`() = runBlocking {
        val running = LoggedWorkout(1_000, null, "Run")
        val id = store.saveLoggedWorkout(running)
        assertEquals(running.copy(id = id), store.runningWorkout().first())
        assertThrows(IllegalArgumentException::class.java) { runBlocking { store.saveLoggedWorkout(running) } }
        assertEquals(1, store.loggedWorkouts(50_000, 60_000).first().size)

        val ended = LoggedWorkout(1_000, 9_000, "Ride", dismissed = true, id = id)
        assertEquals(id, store.saveLoggedWorkout(ended))
        assertNull(store.runningWorkout().first())
        store.replaceWorkouts(0, 90_000, emptyList())
        assertEquals(listOf(ended), store.loggedWorkouts(8_999, 10_000).first())
        assertEquals(emptyList<LoggedWorkout>(), store.loggedWorkouts(9_000, 10_000).first())
        assertEquals(emptyList<LoggedWorkout>(), store.loggedWorkouts(0, 1_000).first())
        store.deleteLoggedWorkout(id)
        assertEquals(emptyList<LoggedWorkout>(), store.loggedWorkouts(0, 10_000).first())
    }

    @Test fun `the chat keeps its newest rows in order and never uses an id twice`() = runBlocking {
        val ids = (1..3L).map { store.addChat(ChatRow(10 - it, "message $it")) }
        assertEquals(ids.sorted().distinct(), ids)
        store.updateChat(ids[2], "changed")
        store.updateChat(99, "gone")
        // In the order they were added, even if the phone's clock was set back.
        assertEquals(listOf(ChatRow(8, "message 2", ids[1]), ChatRow(7, "changed", ids[2])), store.chat(2).first())
        store.clearChat()
        assertEquals(emptyList<ChatRow>(), store.chat(9).first())
        val afterClear = store.addChat(ChatRow(1, "new"))
        assertTrue(afterClear > ids.last())
        store.deleteEverything()
        assertEquals(emptyList<ChatRow>(), store.chat(9).first())
        assertTrue(store.addChat(ChatRow(1, "new")) > afterClear)
    }

    /** More than Android reads from a database in one go. */
    @Test fun `a long chat comes back whole`() = runBlocking {
        val rows = (1..200).map { ChatRow(it.toLong(), "é$it".padEnd(30_000, 'x')) }
        rows.forEach { store.addChat(it) }
        assertEquals(rows, store.chat(500).first().map { it.copy(id = 0) })
    }

    @Test fun `profile starts empty, and everything can be deleted`() = runBlocking {
        assertEquals(UserProfile(), store.profile().first())
        val profile = UserProfile(1990, Sex.FEMALE, 60.5, 170.0, 190, 480)
        store.saveProfile(profile)
        assertEquals(profile, store.profile().first())
        store.addSamples(listOf(HeartSample(1, 60)))
        store.addJournalEntry(JournalEntry(1, JournalKind.NOTE, 1.0))
        store.saveSleepCorrection(SleepCorrection(day, 1, 2))
        store.saveLoggedWorkout(LoggedWorkout(1, null))
        store.deleteEverything()
        assertEquals(emptyList<SleepCorrection>(), store.sleepCorrections(day, day).first())
        assertNull(store.runningWorkout().first())
        assertEquals(UserProfile(), store.profile().first())
        assertNull(store.latestSample().first())
        assertEquals(emptyList<JournalEntry>(), store.journal(0, 10).first())
    }
}
