package com.openband.app.band

import android.database.sqlite.SQLiteDatabase
import com.openband.app.model.ChatRow
import com.openband.app.model.DailyMetrics
import com.openband.app.model.HeartSample
import com.openband.app.model.JournalKind
import com.openband.app.model.LoggedWorkout
import com.openband.app.model.Measurement
import com.openband.app.model.MeasurementKind
import com.openband.app.model.SleepCorrection
import com.openband.app.model.UserProfile
import com.openband.app.model.Workout
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Copied from version 1, which is on a real phone. Never edit it. */
internal val VERSION_1 = listOf(
    "CREATE TABLE bands (id INTEGER PRIMARY KEY, address TEXT NOT NULL UNIQUE)",
    // One row per Bluetooth notification. A long packet can span several rows of the same channel, in id order.
    "CREATE TABLE packets (id INTEGER PRIMARY KEY, time_ms INTEGER NOT NULL, " +
        "band_id INTEGER NOT NULL REFERENCES bands(id), channel TEXT NOT NULL, data BLOB NOT NULL)",
    "CREATE INDEX packets_time ON packets(time_ms)",
    "CREATE TABLE heart_samples (time_ms INTEGER PRIMARY KEY, bpm INTEGER NOT NULL, rr_ms TEXT NOT NULL)",
    "CREATE TABLE journal (id INTEGER PRIMARY KEY AUTOINCREMENT, time_ms INTEGER NOT NULL, kind TEXT NOT NULL, " +
        "value REAL NOT NULL, note TEXT)",
    "CREATE INDEX journal_time ON journal(time_ms)",
    "CREATE TABLE daily (day INTEGER PRIMARY KEY, recovery REAL, strain REAL, resting_hr REAL, hrv_ms REAL, " +
        "sleep_start_ms INTEGER, sleep_end_ms INTEGER, sleep_stages TEXT, sleep_confidence REAL, " +
        "sleep_score REAL, stress REAL, coverage REAL NOT NULL)",
    "CREATE TABLE workouts (id INTEGER PRIMARY KEY, start_ms INTEGER NOT NULL, end_ms INTEGER NOT NULL, " +
        "avg_bpm INTEGER NOT NULL, max_bpm INTEGER NOT NULL, strain REAL NOT NULL, kcal REAL, " +
        "hr_drop_first_minute INTEGER)",
    "CREATE INDEX workouts_start ON workouts(start_ms)",
    "CREATE TABLE profile (id INTEGER PRIMARY KEY CHECK (id = 1), birth_year INTEGER, sex TEXT, weight_kg REAL, " +
        "height_cm REAL, max_hr INTEGER, sleep_need_min INTEGER)",
)

/** Copied from version 2, which is on a real phone. Never edit it. */
internal val VERSION_2 = VERSION_1 + (
    "CREATE TABLE measurements (kind TEXT NOT NULL, source TEXT NOT NULL, time_ms INTEGER NOT NULL, " +
        "value REAL NOT NULL, PRIMARY KEY (kind, source, time_ms)) WITHOUT ROWID"
)

/** What the upgrade to version 3 ran, which gives the same tables as a new version 3. Never edit it. */
internal val VERSION_3 = VERSION_2 + listOf(
    "ALTER TABLE daily ADD COLUMN naps TEXT",
    "ALTER TABLE daily ADD COLUMN breaths_per_min REAL",
    "ALTER TABLE daily ADD COLUMN zone_ms TEXT",
    "ALTER TABLE workouts ADD COLUMN zone_ms TEXT",
    "ALTER TABLE workouts ADD COLUMN measured_ms INTEGER",
    "ALTER TABLE workouts ADD COLUMN type TEXT",
    "ALTER TABLE workouts ADD COLUMN logged_id INTEGER",
    "CREATE TABLE sleep_corrections (day INTEGER PRIMARY KEY, start_ms INTEGER NOT NULL, end_ms INTEGER NOT NULL)",
    "CREATE TABLE logged_workouts (id INTEGER PRIMARY KEY AUTOINCREMENT, start_ms INTEGER NOT NULL, end_ms INTEGER, " +
        "type TEXT, dismissed INTEGER NOT NULL)",
    "CREATE INDEX logged_workouts_start ON logged_workouts(start_ms)",
)

@RunWith(RobolectricTestRunner::class)
class UpgradeTest {
    private val context = RuntimeEnvironment.getApplication()
    private val file = context.getDatabasePath("band.db").apply { parentFile!!.mkdirs() }

    @Test fun `version 1 keeps everything and gains its past events`() = keepsEverything(1, VERSION_1) {}

    @Test fun `version 2 keeps everything`() = keepsEverything(2, VERSION_2, ::addMeasurements)

    @Test fun `version 3 keeps everything`() {
        keepsEverything(3, VERSION_3) { db ->
            addMeasurements(db)
            db.execSQL("INSERT INTO sleep_corrections VALUES (20000, 5, 6)")
            db.execSQL("INSERT INTO logged_workouts VALUES (3, 100, 200, 'Run', 0)")
            db.execSQL("INSERT INTO daily(day, coverage, naps, breaths_per_min) VALUES (20001, 0.5, '1|2|0.5|', 14.5)")
        }
        val store = SqliteStore(context)
        runBlocking {
            val day = LocalDate.ofEpochDay(20_000)
            assertEquals(listOf(SleepCorrection(day, 5, 6)), store.sleepCorrections(day, day).first())
            assertEquals(listOf(LoggedWorkout(100, 200, "Run", id = 3)), store.loggedWorkouts(0, 9_000).first())
            val next = store.daily(day.plusDays(1), day.plusDays(1)).first().single()
            assertEquals(14.5, next.breathsPerMin!!, 0.0)
            assertEquals(2L, next.naps.single().endMs)
        }
        store.close()
    }

    private fun addMeasurements(db: SQLiteDatabase) {
        // Not what the packets say, to show that the stored values stay.
        db.execSQL("INSERT INTO measurements VALUES ('on_wrist', 'band', 2002, 1.0), ('on_wrist', 'band', 4000, 0.0)")
        db.execSQL("INSERT INTO measurements VALUES ('tap', 'band', 3000, 1.0)")
    }

    /** An upgraded database must not differ from a new one, or later upgrades would only work for some people. */
    @Test fun `an upgraded database has the same tables as a new one`() = runBlocking {
        fun columns(): Map<String, List<String>> =
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                TABLES.associateWith { table ->
                    db.rawQuery("PRAGMA table_info($table)", null).use { rows ->
                        generateSequence { if (rows.moveToNext()) (1..5).joinToString { rows.getString(it) ?: "" } else null }
                            .toList()
                    }
                }
            }
        SqliteStore(context).apply { samples(0, 1) }.close()
        val fresh = columns()
        for ((version, tables) in listOf(1 to VERSION_1, 2 to VERSION_2, 3 to VERSION_3)) {
            SQLiteDatabase.deleteDatabase(file)
            SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
                tables.forEach(db::execSQL)
                db.version = version
            }
            SqliteStore(context).apply { samples(0, 1) }.close()
            assertEquals("from version $version", fresh, columns())
        }
    }

    private fun keepsEverything(version: Int, tables: List<String>, more: (SQLiteDatabase) -> Unit) = runBlocking {
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            tables.forEach(db::execSQL)
            db.version = version
            more(db)
            db.execSQL("INSERT INTO bands VALUES (1, 'AA')")
            fun packet(time: Long, channel: String, data: ByteArray) =
                db.execSQL("INSERT INTO packets(time_ms, band_id, channel, data) VALUES (?, 1, ?, ?)", arrayOf(time, channel, data))
            packet(1_000, "2a37", byteArrayOf(0, 60))
            // One event in two pieces, with another channel in between.
            packet(2_000, "fd4b0004", eventFrame(9).copyOfRange(0, 9))
            packet(2_001, "fd4b0005", byteArrayOf(1, 2, 3))
            packet(2_002, "fd4b0004", eventFrame(9).copyOfRange(9, 24))
            packet(3_000, "fd4b0004", eventFrame(14) + eventFrame(3))
            packet(4_000, "fd4b0004", eventFrame(10))
            db.execSQL("INSERT INTO heart_samples VALUES (1000, 60, '1000 990')")
            db.execSQL("INSERT INTO journal VALUES (7, 1000, 'CAFFEINE', 95.0, 'coffee')")
            db.execSQL("INSERT INTO daily(day, recovery, coverage) VALUES (20000, 66.5, 0.9)")
            db.execSQL(
                "INSERT INTO workouts(id, start_ms, end_ms, avg_bpm, max_bpm, strain, kcal, hr_drop_first_minute) " +
                    "VALUES (1, 100, 200, 120, 150, 8.0, 300.0, 25)",
            )
            db.execSQL("INSERT INTO profile(id, birth_year) VALUES (1, 1990)")
        }

        val store = SqliteStore(context)
        assertEquals(
            listOf(
                Measurement(2_002, MeasurementKind.ON_WRIST, 1.0, "band"),
                Measurement(4_000, MeasurementKind.ON_WRIST, 0.0, "band"),
            ),
            store.measurements(MeasurementKind.ON_WRIST, 0, 9_000).first(),
        )
        assertEquals(listOf(3_000L), store.measurements(MeasurementKind.TAP, 0, 9_000).first().map { it.timeMs })
        assertEquals(listOf(HeartSample(1_000, 60, listOf(1000, 990))), store.samples(0, 9_000))
        val entry = store.journal(0, 9_000).first().single()
        assertEquals(listOf(7L, JournalKind.CAFFEINE, 95.0, "coffee"), listOf(entry.id, entry.kind, entry.value, entry.note))
        val day = LocalDate.ofEpochDay(20_000)
        assertEquals(listOf(DailyMetrics(day, recovery = 66.5, coverage = 0.9)), store.daily(day, day).first())
        assertEquals(listOf(Workout(100, 200, 120, 150, 8.0, 300.0, 25)), store.workouts(0, 9_000).first())
        assertEquals(UserProfile(birthYear = 1990), store.profile().first())
        assertEquals(emptyList<ChatRow>(), store.chat(9).first())
        assertEquals(1L, store.addChat(ChatRow(1, "{}")))
        store.close()

        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            assertEquals(4, db.version)
            db.rawQuery("SELECT count(*) FROM packets", null).use {
                it.moveToFirst()
                assertEquals(6, it.getInt(0))
            }
        }
    }
}
