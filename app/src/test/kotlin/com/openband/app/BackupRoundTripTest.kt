package com.openband.app

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.openband.app.band.Band
import com.openband.app.model.*
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Compares the stored rows themselves, so a column that a backup or a later version forgets shows up here. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BackupRoundTripTest {
    private val app get() = RuntimeEnvironment.getApplication() as OpenBandApplication
    private val day = LocalDate.of(2026, 1, 2)

    /** The band outlives the simulated phone of an earlier test, and goes on using that one's files. */
    private val file by lazy {
        val context = Band::class.java.getDeclaredField("context").apply { isAccessible = true }.get(app.band) as Context
        context.getDatabasePath("band.db").path
    }

    @Before fun startEmpty() = runBlocking { app.store.deleteEverything() }

    private fun <T> database(use: (SQLiteDatabase) -> T): T =
        SQLiteDatabase.openDatabase(file, null, SQLiteDatabase.OPEN_READWRITE).use(use)

    /** Every row of every table, as text. */
    private fun rows(): Map<String, List<String>> = database { db ->
        fun query(sql: String) = db.rawQuery(sql, null).use { c ->
            buildList {
                while (c.moveToNext()) add((0 until c.columnCount).joinToString("|") { "${c.getColumnName(it)}=${c.getString(it)}" })
            }
        }
        val tables = db.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table'", null).use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0)) }
        }.filterNot { it.startsWith("sqlite_") || it == "android_metadata" }
        tables.associateWith { table ->
            val columns = db.rawQuery("SELECT * FROM $table LIMIT 0", null).use { it.columnNames.toList() }
            // Blobs can't be read as text.
            query("SELECT ${columns.joinToString { "quote($it) AS $it" }} FROM $table").sorted()
        }
    }

    private suspend fun fill() {
        val store = app.band.store
        val hour = 3_600_000L
        val stages = listOf(StageSpan(1 * hour, 2 * hour, SleepStage.ASLEEP), StageSpan(2 * hour, 3 * hour, SleepStage.AWAKE))
        val zones = List(HEART_ZONES) { it * 60_000L }
        store.addSamples((1..100L).map { HeartSample(it * 1_000, 60 + (it % 9).toInt(), listOf(900, 1_000 + it.toInt())) })
        store.saveProfile(UserProfile(birthYear = 1990, weightKg = 70.5))
        JournalKind.entries.forEachIndexed { i, kind -> store.addJournalEntry(JournalEntry(i * hour, kind, i + 0.5, "note $i")) }
        store.saveDaily(
            DailyMetrics(
                day, 61.5, 12.3, 52.0, 71.0, SleepSession(1 * hour, 3 * hour, stages, 0.7), 80.0, 1.2, 0.9,
                naps = listOf(SleepSession(9 * hour, 10 * hour, emptyList(), 0.5)), breathsPerMin = 14.2, zoneMs = zones,
            ),
        )
        store.replaceWorkouts(0, 24 * hour, listOf(Workout(5 * hour, 6 * hour, 140, 171, 11.0, 420.0, 25, zones, 3_000_000, "Run", 1)))
        (store as SleepCorrectionStore).saveSleepCorrection(SleepCorrection(day, 1 * hour, 4 * hour))
        store as WorkoutLogStore
        store.saveLoggedWorkout(LoggedWorkout(5 * hour, 6 * hour, "Run"))
        store.saveLoggedWorkout(LoggedWorkout(7 * hour, 8 * hour, dismissed = true))
        store.saveLoggedWorkout(LoggedWorkout(9 * hour, null, "Row"))
        store as ChatStore
        store.addChat(ChatRow(1 * hour, """{"v":1,"said":"It's a test"}"""))
        store as StrengthStore
        store.saveSet(StrengthSet(1, "Bench press", 8, 42.5, 5 * hour))
        store as PersonalStore
        store.savePersonal(PersonalItem("test", 1 * hour, """{"v":1}"""))
        val cycle = "Cycle start time,Cycle end time,Cycle timezone"
        val night = "2020-03-01 23:30:00,2020-03-02 23:10:00,UTCZ"
        val sleep = "Sleep onset,Wake onset,Asleep duration (min)"
        store as ImportStore
        val imported = store.importHistory(
            listOf(
                "$cycle,Recovery score %,Day Strain,$sleep\n$night,50,10.5,2020-03-01 23:30:00,2020-03-02 07:00:00,400\n",
                "$cycle,$sleep,Nap\n$night,2020-03-02 14:00:00,2020-03-02 14:30:00,25,true\n",
                "$cycle,Workout start time,Workout end time,Activity name\n$night,2020-03-02 18:00:00,2020-03-02 19:00:00,Running\n",
                "$cycle,Question text,Answered yes,Notes\n$night,Coffee?,true,two\n",
            ).map { text -> { text.byteInputStream() } },
        )
        assertEquals(ImportResult.Imported("Whoop", LocalDate.of(2020, 3, 2), LocalDate.of(2020, 3, 2), 1, 1, 1, 1, 0), imported)
        app.band.measurements.addMeasurements(
            listOf(MeasurementKind.ON_WRIST, MeasurementKind.TAP, MeasurementKind.EARLY_WAKE, MeasurementKind.PHONE_IN_USE)
                .mapIndexed { i, kind -> Measurement(i * hour, kind, 1.0, "test") },
        )
        // Only the recorder writes packets, and it isn't running here.
        database { db ->
            db.execSQL("INSERT INTO bands (id, address) VALUES (1, 'AA')")
            db.execSQL("INSERT INTO packets (time_ms, band_id, channel, data) VALUES (1000, 1, '2a37', x'003C00FF')")
        }
    }

    private suspend fun export() = ByteArrayOutputStream().also { app.band.backup.export(it) }.toByteArray()

    @Test fun `every row of every table comes back after starting from nothing`() = runBlocking {
        fill()
        val before = rows()
        assertEquals("Not every table has test data", emptyList<String>(), before.filterValues { it.isEmpty() }.keys.toList())
        val file = export()

        app.store.deleteEverything()
        assertTrue(rows().values.all { it.isEmpty() })
        assertEquals(RestoreResult.RESTORED, app.band.backup.restore(file::inputStream))
        assertEquals(before, rows())
    }

    @Test fun `goals, habits, answers and rest are in a backup`() = runBlocking {
        val habit = app.plans.saveHabit(Habit("No phone in bed", 1))
        app.plans.answerHabit(habit, day, true)
        app.plans.saveGoal(Goal(GoalKind.HABIT, 1.0, 3, 1, habit))
        app.plans.saveRest(RestPeriod(day, day.plusDays(2), leaveOutOfUsual = true))
        suspend fun plans() = listOf(app.plans.habits(), app.plans.habitAnswers(day, day), app.plans.goals(), app.plans.rests()).map { it.first() }
        val before = plans()
        assertEquals(listOf(1, 1, 1, 1), before.map { it.size })
        val file = export()
        app.store.deleteEverything()
        assertEquals(listOf(0, 0, 0, 0), plans().map { it.size })
        assertEquals(RestoreResult.RESTORED, app.band.backup.restore(file::inputStream))
        assertEquals(before, plans())
    }

    @Test fun `a cut off or newer file leaves every row as it was`() = runBlocking {
        fill()
        val before = rows()
        val file = export()
        val newer = file.copyOf().also { it[11] = 9 } // The last byte of the format number.
        assertEquals(RestoreResult.DAMAGED, app.band.backup.restore(file.copyOf(file.size / 2)::inputStream))
        assertEquals(before, rows())
        assertEquals(RestoreResult.FROM_NEWER_APP, app.band.backup.restore(newer::inputStream))
        assertEquals(before, rows())
    }
}
