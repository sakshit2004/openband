package com.openband.app.band

import android.database.sqlite.SQLiteDatabase
import com.openband.app.model.BackupCheck
import com.openband.app.model.BackupInfo
import com.openband.app.model.ChatRow
import com.openband.app.model.HeartSample
import com.openband.app.model.JournalEntry
import com.openband.app.model.JournalKind
import com.openband.app.model.LoggedWorkout
import com.openband.app.model.Measurement
import com.openband.app.model.MeasurementKind
import com.openband.app.model.RestoreResult
import com.openband.app.model.SleepCorrection
import com.openband.app.model.UserProfile
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.OutputStream
import java.time.LocalDate
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class BackupTest {
    private val context = RuntimeEnvironment.getApplication()
    private val store = SqliteStore(context)
    private val backup = Backup(context, store, now = { 77 })
    private val day = LocalDate.of(2026, 1, 2)
    private val old = HeartSample(1_000, 60, listOf(1000))

    @After fun close() = store.close()

    private suspend fun export() = ByteArrayOutputStream().also { backup.export(it) }.toByteArray()

    private fun files() = context.getDatabasePath("band.db").parentFile!!.list()!!.toSet()

    @Test fun `everything comes back, and open screens notice`() = runBlocking {
        store.addPackets("AA", listOf(RawPacket(1_000, "2a37", byteArrayOf(0, 60), old)))
        store.addJournalEntry(JournalEntry(1, JournalKind.MOOD, 4.0, "fine"))
        store.saveProfile(UserProfile(birthYear = 1990))
        store.saveSleepCorrection(SleepCorrection(day, 5, 6))
        store.saveLoggedWorkout(LoggedWorkout(5, 6, "Run"))
        store.addMeasurements(listOf(Measurement(5, MeasurementKind.TAP, 1.0, "band")))
        store.addChat(ChatRow(5, "hello"))
        val file = export()
        assertEquals(BackupCheck.Good(BackupInfo(77, 1_000, 1_000)), backup.inspect(file::inputStream))

        store.deleteEverything()
        store.addSamples(listOf(HeartSample(9_000, 90)))
        val seen = Channel<HeartSample?>(Channel.UNLIMITED)
        val chats = Channel<List<ChatRow>>(Channel.UNLIMITED)
        val reading = launch { store.chat(9).collect(chats::send) }
        assertEquals(emptyList<ChatRow>(), chats.receive())
        val watching = launch { store.latestSample().collect(seen::send) }
        assertEquals(9_000L, seen.receive()?.timeMs)
        assertEquals(RestoreResult.RESTORED, backup.restore(file::inputStream))
        assertEquals(old, withTimeout(5_000) { seen.receive() })
        assertEquals(listOf(ChatRow(5, "hello", 1)), withTimeout(5_000) { chats.receive() })
        watching.cancel()
        reading.cancel()

        assertEquals(listOf(old), store.samples(0, 99_000))
        assertEquals("fine", store.journal(0, 9).first().single().note)
        assertEquals(1990, store.profile().first().birthYear)
        assertEquals(1, store.sleepCorrections(day, day).first().size)
        assertEquals("Run", store.loggedWorkouts(0, 9).first().single().type)
        assertEquals(1, store.measurements(MeasurementKind.TAP, 0, 9).first().size)
        // The original packets are in it too, and the store still takes new data.
        store.addPackets("AA", listOf(RawPacket(2_000, "2a37", byteArrayOf(0, 61), HeartSample(2_000, 61))))
        assertEquals(2, store.samples(0, 99_000).size)
        store.close()
        val path = context.getDatabasePath("band.db").path
        SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("SELECT count(*) FROM packets", null).use {
                it.moveToFirst()
                assertEquals(2, it.getInt(0))
            }
        }
        assertTrue(files().none { "restore" in it || "export" in it })
    }

    @Test fun `a bad file changes nothing`() = runBlocking {
        store.addSamples((1..5_000L).map { HeartSample(it * 1_000, 60 + (it % 50).toInt()) })
        val good = export()
        store.deleteEverything()
        store.addSamples(listOf(old))
        val before = files()
        val bad = mapOf(
            "empty" to ByteArray(0) to RestoreResult.NOT_A_BACKUP,
            "photo" to ByteArray(500) { 3 } to RestoreResult.NOT_A_BACKUP,
            "cut short" to good.copyOf(good.size - 5) to RestoreResult.DAMAGED,
            "cut in half" to good.copyOf(good.size / 2) to RestoreResult.DAMAGED,
            "one byte wrong" to good.copyOf().also { it[good.size / 2] = (it[good.size / 2] + 1).toByte() } to
                RestoreResult.DAMAGED,
            "newer database" to file(99, ByteArray(9)) to RestoreResult.FROM_NEWER_APP,
            "newer layout" to good.copyOf().also { it[11] = 2 } to RestoreResult.FROM_NEWER_APP,
        )
        for ((case, why) in bad) {
            val (name, bytes) = case
            assertEquals(name, BackupCheck.Bad(why), backup.inspect(bytes::inputStream))
            assertEquals(name, why, backup.restore(bytes::inputStream))
        }
        // Intact files whose database isn't one.
        assertEquals(RestoreResult.DAMAGED, backup.restore(file(3, ByteArray(5_000) { 9 })::inputStream))
        assertEquals(RestoreResult.FAILED, backup.restore { throw IOException("gone") })
        assertEquals(listOf(old), store.samples(0, 9_000_000))
        assertEquals(before, files())
    }

    @Test fun `backups from older versions are upgraded`() = runBlocking {
        for ((version, tables) in listOf(1 to VERSION_1, 2 to VERSION_2, 3 to VERSION_3)) {
            store.addChat(ChatRow(1, "from before"))
            val source = context.cacheDir.resolve("old$version.db")
            SQLiteDatabase.openOrCreateDatabase(source, null).use { db ->
                tables.forEach(db::execSQL)
                db.version = version
                db.execSQL("INSERT INTO heart_samples VALUES (1000, 60, '1000')")
            }
            assertEquals(RestoreResult.RESTORED, backup.restore(file(version, source.readBytes())::inputStream))
            assertEquals(listOf(old), store.samples(0, 9_000))
            assertEquals(emptyList<ChatRow>(), store.chat(9).first())
            store.saveLoggedWorkout(LoggedWorkout(1, 2))
        }
    }

    @Test fun `recording goes on during an export`() = runBlocking {
        store.addSamples((1..20_000L).map { HeartSample(it, 60) })
        val slow = object : OutputStream() {
            override fun write(b: Int) = Unit
            override fun write(b: ByteArray, off: Int, len: Int) = Thread.sleep(50)
        }
        val exporting = async(Dispatchers.IO) { backup.export(slow) }
        var added = 0
        while (!exporting.isCompleted) store.addSamples(listOf(HeartSample(100_000L + added++, 60)))
        exporting.await()
        assertTrue("only $added saved meanwhile", added > 5)
        assertEquals(20_000 + added, store.samples(0, 9_000_000).size)
    }

    @Test fun `an export that can't be written fails loudly`() = runBlocking {
        store.addSamples(listOf(old))
        val full = object : OutputStream() {
            override fun write(b: Int) = throw IOException("full")
        }
        assertThrows(IOException::class.java) { runBlocking { backup.export(full) } }
        assertTrue(files().none { "export" in it })
    }

    private fun file(version: Int, database: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("OPENBAND".toByteArray())
        DataOutputStream(out).writeInt(1)
        DataOutputStream(GZIPOutputStream(out)).use {
            it.writeInt(version)
            repeat(3) { _ -> it.writeLong(1) }
            it.writeLong(database.size.toLong())
            it.write(database)
        }
        return out.toByteArray()
    }
}
