package com.openband.app.band

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.openband.app.model.ImportedAnswer
import com.openband.app.model.ImportedDay
import com.openband.app.model.ImportedSleep
import com.openband.app.model.ImportedWorkout
import java.time.LocalDate

/* What another app measured, in tables of its own. */

internal val IMPORT_TABLES = listOf("imported_days", "imported_naps", "imported_workouts", "imported_answers")

internal fun deleteImported(db: SQLiteDatabase, source: String) =
    IMPORT_TABLES.forEach { db.delete(it, "source = ?", arrayOf(source)) }

internal fun insertImported(db: SQLiteDatabase, source: String, export: HistoryExport) {
    fun insert(table: String, fill: ContentValues.() -> Unit) =
        db.insertOrThrow(table, null, ContentValues().apply { put("source", source) }.apply(fill))
    for (day in export.days) {
        insert("imported_days") {
            put("start_ms", day.startMs)
            put("day", day.date.toEpochDay())
            put("recovery", day.recovery)
            put("strain", day.strain)
            put("resting_hr", day.restingHr)
            put("hrv_ms", day.hrvMs)
            put("skin_temp_c", day.skinTempC)
            put("blood_oxygen", day.bloodOxygenPercent)
            put("kcal", day.kcal)
            put("avg_bpm", day.avgBpm)
            put("max_bpm", day.maxBpm)
            day.sleep?.let(::putSleep)
        }
    }
    for (nap in export.naps) insert("imported_naps") { putSleep(nap) }
    for (workout in export.workouts) {
        insert("imported_workouts") {
            put("start_ms", workout.startMs)
            put("end_ms", workout.endMs)
            put("type", workout.type)
            put("strain", workout.strain)
            put("avg_bpm", workout.avgBpm)
            put("max_bpm", workout.maxBpm)
            put("kcal", workout.kcal)
            put("zone_percent", workout.zonePercent?.joinToString(" "))
        }
    }
    for (answer in export.answers) {
        insert("imported_answers") {
            put("day", answer.date.toEpochDay())
            put("question", answer.question)
            put("yes", if (answer.yes) 1 else 0)
            put("note", answer.note)
        }
    }
}

private fun ContentValues.putSleep(sleep: ImportedSleep) {
    put("sleep_start_ms", sleep.startMs)
    put("sleep_end_ms", sleep.endMs)
    put("sleep_score", sleep.score)
    put("breaths_per_min", sleep.breathsPerMin)
    put("asleep_min", sleep.asleepMin)
    put("light_min", sleep.lightMin)
    put("deep_min", sleep.deepMin)
    put("rem_min", sleep.remMin)
    put("awake_min", sleep.awakeMin)
    put("need_min", sleep.needMin)
    put("debt_min", sleep.debtMin)
}

internal fun Cursor.toImportedSleep() = ImportedSleep(
    startMs = long("sleep_start_ms"),
    endMs = long("sleep_end_ms"),
    score = doubleOrNull("sleep_score"),
    breathsPerMin = doubleOrNull("breaths_per_min"),
    asleepMin = intOrNull("asleep_min"),
    lightMin = intOrNull("light_min"),
    deepMin = intOrNull("deep_min"),
    remMin = intOrNull("rem_min"),
    awakeMin = intOrNull("awake_min"),
    needMin = intOrNull("need_min"),
    debtMin = intOrNull("debt_min"),
)

internal fun Cursor.toImportedDay() = ImportedDay(
    source = string("source"),
    date = LocalDate.ofEpochDay(long("day")),
    startMs = long("start_ms"),
    recovery = doubleOrNull("recovery"),
    strain = doubleOrNull("strain"),
    restingHr = doubleOrNull("resting_hr"),
    hrvMs = doubleOrNull("hrv_ms"),
    skinTempC = doubleOrNull("skin_temp_c"),
    bloodOxygenPercent = doubleOrNull("blood_oxygen"),
    kcal = doubleOrNull("kcal"),
    avgBpm = intOrNull("avg_bpm"),
    maxBpm = intOrNull("max_bpm"),
    sleep = longOrNull("sleep_start_ms")?.let { toImportedSleep() },
)

internal fun Cursor.toImportedWorkout() = ImportedWorkout(
    source = string("source"),
    startMs = long("start_ms"),
    endMs = long("end_ms"),
    type = stringOrNull("type"),
    strain = doubleOrNull("strain"),
    avgBpm = intOrNull("avg_bpm"),
    maxBpm = intOrNull("max_bpm"),
    kcal = doubleOrNull("kcal"),
    zonePercent = stringOrNull("zone_percent")?.split(' ')?.map(String::toDouble),
)

internal fun Cursor.toImportedAnswer() = ImportedAnswer(
    source = string("source"),
    date = LocalDate.ofEpochDay(long("day")),
    question = string("question"),
    yes = long("yes") != 0L,
    note = stringOrNull("note"),
)
