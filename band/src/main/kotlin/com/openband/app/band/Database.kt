package com.openband.app.band

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File

internal const val DATABASE_FILE = "band.db"
internal const val DATABASE_VERSION = 4
private const val DAMAGED = ".damaged-"

internal class DatabaseHelper(context: Context) :
    SQLiteOpenHelper(context, DATABASE_FILE, null, DATABASE_VERSION, ::moveAside) {
    init {
        setWriteAheadLoggingEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) = SCHEMA.forEach(db::execSQL)

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = upgrade(db, oldVersion)
}

/**
 * Brings an older database up to date. Every new version needs a step here that keeps the data, and a test that opens
 * an older file. Backups made by older versions of the app go through this too.
 */
internal fun upgrade(db: SQLiteDatabase, oldVersion: Int) {
    if (oldVersion < 2) {
        db.execSQL(MEASUREMENTS)
        fillInEvents(db)
    }
    if (oldVersion < 3) {
        DAILY_3.forEach { db.execSQL("ALTER TABLE daily ADD COLUMN $it") }
        WORKOUTS_3.forEach { db.execSQL("ALTER TABLE workouts ADD COLUMN $it") }
        TABLES_3.forEach(db::execSQL)
    }
    if (oldVersion < 4) TABLES_4.forEach(db::execSQL)
}

/**
 * Reads the wrist and tap events out of packets that were stored before the app understood them. That app couldn't
 * buzz, so every tap counts. Reading newer packets again would also have to leave out the taps that
 * [ConnectionListener.frame] rejects: a stored "motor ran" event shows the buzzes, but nothing stored shows the alarm.
 */
private fun fillInEvents(db: SQLiteDatabase) {
    val joiners = mutableMapOf<Pair<Long, String>, FrameJoiner>()
    val insert =
        db.compileStatement("INSERT OR REPLACE INTO measurements(kind, source, time_ms, value) VALUES (?, ?, ?, ?)")
    db.rawQuery("SELECT * FROM packets WHERE channel <> ? ORDER BY id", arrayOf(HEART_RATE_CHANNEL)).use { rows ->
        while (rows.moveToNext()) {
            val joiner = joiners.getOrPut(rows.long("band_id") to rows.string("channel"), ::FrameJoiner)
            for (frame in joiner.feed(rows.getBlob(rows.getColumnIndexOrThrow("data")))) {
                val found = decodeEvent(frame)?.let { measurementOf(it, rows.long("time_ms")) } ?: continue
                insert.bindString(1, found.kind)
                insert.bindString(2, found.source)
                insert.bindLong(3, found.timeMs)
                insert.bindDouble(4, found.value)
                insert.executeInsert()
            }
        }
    }
    insert.close()
}

/** Android would delete a damaged database. This keeps it for a rescue attempt, and a new one is started. */
private fun moveAside(damaged: SQLiteDatabase) {
    val path = damaged.path
    runCatching { damaged.close() }
    val suffix = "$DAMAGED${System.currentTimeMillis()}"
    for (part in listOf("", "-wal", "-shm")) {
        File("$path$part").takeIf { it.exists() }?.renameTo(File("$path$suffix$part"))
    }
}

/** Copies set aside as damaged, or left behind when the app was killed during a backup. */
internal fun leftovers(context: Context): List<File> {
    val file = context.getDatabasePath(DATABASE_FILE)
    val prefixes = listOf(DAMAGED, EXPORT_SUFFIX, RESTORE_SUFFIX).map { DATABASE_FILE + it }
    return file.parentFile?.listFiles().orEmpty().filter { found -> prefixes.any(found.name::startsWith) }
}

internal const val EXPORT_SUFFIX = ".export"
internal const val RESTORE_SUFFIX = ".restore"

internal val TABLES = listOf(
    "packets",
    "bands",
    "measurements",
    "heart_samples",
    "journal",
    "daily",
    "workouts",
    "profile",
    "sleep_corrections",
    "logged_workouts",
    "chat",
    "imported_days",
    "imported_naps",
    "imported_workouts",
    "imported_answers",
    "strength_sets",
    "personal_items",
)

private const val MEASUREMENTS =
    "CREATE TABLE measurements (kind TEXT NOT NULL, source TEXT NOT NULL, time_ms INTEGER NOT NULL, " +
        "value REAL NOT NULL, PRIMARY KEY (kind, source, time_ms)) WITHOUT ROWID"

// Added in version 3.
private val DAILY_3 = listOf("naps TEXT", "breaths_per_min REAL", "zone_ms TEXT")
private val WORKOUTS_3 = listOf("zone_ms TEXT", "measured_ms INTEGER", "type TEXT", "logged_id INTEGER")
private val TABLES_3 = listOf(
    "CREATE TABLE sleep_corrections (day INTEGER PRIMARY KEY, start_ms INTEGER NOT NULL, end_ms INTEGER NOT NULL)",
    // end_ms is null while the workout is running.
    "CREATE TABLE logged_workouts (id INTEGER PRIMARY KEY AUTOINCREMENT, start_ms INTEGER NOT NULL, end_ms INTEGER, " +
        "type TEXT, dismissed INTEGER NOT NULL)",
    "CREATE INDEX logged_workouts_start ON logged_workouts(start_ms)",
)

private const val IMPORTED_SLEEP =
    "sleep_score REAL, breaths_per_min REAL, asleep_min INTEGER, light_min INTEGER, deep_min INTEGER, " +
        "rem_min INTEGER, awake_min INTEGER, need_min INTEGER, debt_min INTEGER"

// Added in version 4. AUTOINCREMENT keeps an id from being used again after its row is deleted.
private val TABLES_4 = listOf(
    "CREATE TABLE chat (id INTEGER PRIMARY KEY AUTOINCREMENT, time_ms INTEGER NOT NULL, body TEXT NOT NULL)",
    // The sleep columns are all null when no sleep was recorded.
    "CREATE TABLE imported_days (source TEXT NOT NULL, start_ms INTEGER NOT NULL, day INTEGER NOT NULL, " +
        "recovery REAL, strain REAL, resting_hr REAL, hrv_ms REAL, skin_temp_c REAL, blood_oxygen REAL, kcal REAL, " +
        "avg_bpm INTEGER, max_bpm INTEGER, sleep_start_ms INTEGER, sleep_end_ms INTEGER, $IMPORTED_SLEEP, " +
        "PRIMARY KEY (source, start_ms))",
    "CREATE INDEX imported_days_day ON imported_days(day)",
    "CREATE TABLE imported_naps (source TEXT NOT NULL, sleep_start_ms INTEGER NOT NULL, " +
        "sleep_end_ms INTEGER NOT NULL, $IMPORTED_SLEEP, PRIMARY KEY (source, sleep_start_ms))",
    "CREATE TABLE imported_workouts (source TEXT NOT NULL, start_ms INTEGER NOT NULL, end_ms INTEGER NOT NULL, " +
        "type TEXT, strain REAL, avg_bpm INTEGER, max_bpm INTEGER, kcal REAL, zone_percent TEXT, " +
        "PRIMARY KEY (source, start_ms))",
    "CREATE TABLE imported_answers (id INTEGER PRIMARY KEY, source TEXT NOT NULL, day INTEGER NOT NULL, " +
        "question TEXT NOT NULL, yes INTEGER NOT NULL, note TEXT)",
    "CREATE INDEX imported_answers_day ON imported_answers(day)",
    "CREATE TABLE strength_sets (id INTEGER PRIMARY KEY AUTOINCREMENT, workout_id INTEGER NOT NULL, " +
        "exercise TEXT NOT NULL, reps INTEGER NOT NULL, weight_kg REAL, time_ms INTEGER NOT NULL)",
    "CREATE INDEX strength_sets_workout ON strength_sets(workout_id)",
    "CREATE INDEX strength_sets_time ON strength_sets(time_ms)",
    "CREATE TABLE personal_items (id INTEGER PRIMARY KEY AUTOINCREMENT, kind TEXT NOT NULL, " +
        "time_ms INTEGER NOT NULL, body TEXT NOT NULL)",
    "CREATE INDEX personal_items_kind ON personal_items(kind, time_ms)",
)

private val SCHEMA = listOf(
    MEASUREMENTS,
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
        "sleep_score REAL, stress REAL, coverage REAL NOT NULL, ${DAILY_3.joinToString()})",
    "CREATE TABLE workouts (id INTEGER PRIMARY KEY, start_ms INTEGER NOT NULL, end_ms INTEGER NOT NULL, " +
        "avg_bpm INTEGER NOT NULL, max_bpm INTEGER NOT NULL, strain REAL NOT NULL, kcal REAL, " +
        "hr_drop_first_minute INTEGER, ${WORKOUTS_3.joinToString()})",
    "CREATE INDEX workouts_start ON workouts(start_ms)",
    "CREATE TABLE profile (id INTEGER PRIMARY KEY CHECK (id = 1), birth_year INTEGER, sex TEXT, weight_kg REAL, " +
        "height_cm REAL, max_hr INTEGER, sleep_need_min INTEGER)",
) + TABLES_3 + TABLES_4

internal fun Cursor.long(column: String) = getLong(getColumnIndexOrThrow(column))
internal fun Cursor.double(column: String) = getDouble(getColumnIndexOrThrow(column))
internal fun Cursor.string(column: String): String = getString(getColumnIndexOrThrow(column))
private fun <T> Cursor.orNull(column: String, read: (Int) -> T): T? =
    getColumnIndexOrThrow(column).let { if (isNull(it)) null else read(it) }
internal fun Cursor.longOrNull(column: String) = orNull(column, ::getLong)
internal fun Cursor.intOrNull(column: String) = orNull(column, ::getInt)
internal fun Cursor.doubleOrNull(column: String) = orNull(column, ::getDouble)
internal fun Cursor.stringOrNull(column: String): String? = orNull(column, ::getString)
