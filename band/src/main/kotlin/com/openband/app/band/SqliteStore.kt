package com.openband.app.band

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import com.openband.app.model.ChatRow
import com.openband.app.model.ChatStore
import com.openband.app.model.DailyMetrics
import com.openband.app.model.HeartSample
import com.openband.app.model.ImportResult
import com.openband.app.model.ImportStore
import com.openband.app.model.JournalEntry
import com.openband.app.model.JournalKind
import com.openband.app.model.LoggedWorkout
import com.openband.app.model.Measurement
import com.openband.app.model.MeasurementStore
import com.openband.app.model.PersonalItem
import com.openband.app.model.PersonalStore
import com.openband.app.model.RecordingGap
import com.openband.app.model.SampleStore
import com.openband.app.model.Sex
import com.openband.app.model.SleepCorrection
import com.openband.app.model.SleepCorrectionStore
import com.openband.app.model.SleepSession
import com.openband.app.model.SleepStage
import com.openband.app.model.StageSpan
import com.openband.app.model.StrengthSet
import com.openband.app.model.StrengthStore
import com.openband.app.model.UserProfile
import com.openband.app.model.Workout
import com.openband.app.model.WorkoutLogStore
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.LocalDate
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/**
 * The app's only storage: a private SQLite file on the phone.
 *
 * What the band sent and what the person entered can't be made again, so nothing here thins them out and only
 * [deleteEverything] removes them all. Everything else can be calculated again from the packets.
 */
internal class SqliteStore(
    private val context: Context,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : SampleStore,
    MeasurementStore,
    SleepCorrectionStore,
    WorkoutLogStore,
    ChatStore,
    ImportStore,
    StrengthStore,
    PersonalStore {
    private val helper = DatabaseHelper(context)

    /** Everyone shares it, except [replaceWith], which needs the file to itself. */
    private val gate = ReentrantReadWriteLock()

    // Counters that go up when a table changes, so that open flows read it again.
    private val samplesChanged = MutableStateFlow(0)
    private val measurementsChanged = MutableStateFlow(0)
    private val journalChanged = MutableStateFlow(0)
    private val dailyChanged = MutableStateFlow(0)
    private val workoutsChanged = MutableStateFlow(0)
    private val profileChanged = MutableStateFlow(0)
    private val correctionsChanged = MutableStateFlow(0)
    private val loggedChanged = MutableStateFlow(0)
    private val chatChanged = MutableStateFlow(0)
    private val importsChanged = MutableStateFlow(0)
    private val strengthChanged = MutableStateFlow(0)
    private val personalChanged = MutableStateFlow(0)
    private val everything = arrayOf(
        samplesChanged,
        measurementsChanged,
        journalChanged,
        dailyChanged,
        workoutsChanged,
        profileChanged,
        correctionsChanged,
        loggedChanged,
        chatChanged,
        importsChanged,
        strengthChanged,
        personalChanged,
    )

    /** Saves what the band sent, byte for byte, together with the samples read from it. */
    suspend fun addPackets(band: String, packets: List<RawPacket>) {
        if (packets.isEmpty()) return
        val measurements = packets.flatMap { it.measurements }
        val tables = listOfNotNull(samplesChanged, measurementsChanged.takeIf { measurements.isNotEmpty() })
        write(*tables.toTypedArray()) { db ->
            db.execSQL("INSERT OR IGNORE INTO bands(address) VALUES (?)", arrayOf(band))
            db.compileStatement(
                "INSERT INTO packets(time_ms, band_id, channel, data) " +
                    "VALUES (?, (SELECT id FROM bands WHERE address = ?), ?, ?)",
            ).use {
                for (packet in packets) {
                    it.bindLong(1, packet.timeMs)
                    it.bindString(2, band)
                    it.bindString(3, packet.channel)
                    it.bindBlob(4, packet.bytes)
                    it.executeInsert()
                }
            }
            insertSamples(db, packets.mapNotNull { it.sample })
            insertMeasurements(db, measurements)
        }
    }

    /** For samples without original bytes. A recording uses [addPackets]. */
    override suspend fun addSamples(samples: List<HeartSample>) {
        if (samples.isNotEmpty()) write(samplesChanged) { insertSamples(it, samples) }
    }

    private fun insertSamples(db: SQLiteDatabase, samples: List<HeartSample>) {
        db.compileStatement("INSERT OR REPLACE INTO heart_samples(time_ms, bpm, rr_ms) VALUES (?, ?, ?)").use {
            for (sample in samples) {
                it.bindLong(1, sample.timeMs)
                it.bindLong(2, sample.bpm.toLong())
                it.bindString(3, sample.rrMs.joinToString(" "))
                it.executeInsert()
            }
        }
    }

    override suspend fun addMeasurements(measurements: List<Measurement>) {
        if (measurements.isNotEmpty()) write(measurementsChanged) { insertMeasurements(it, measurements) }
    }

    override suspend fun deleteMeasurement(measurement: Measurement) {
        write(measurementsChanged) {
            it.delete(
                "measurements",
                "kind = ? AND source = ? AND time_ms = ?",
                arrayOf(measurement.kind, measurement.source, measurement.timeMs.toString()),
            )
        }
    }

    override fun measurements(kind: String, startMs: Long, endMs: Long) = watch(measurementsChanged) {
        read(
            "SELECT * FROM measurements WHERE kind = ? AND time_ms >= ? AND time_ms < ? ORDER BY time_ms, source",
            kind,
            startMs,
            endMs,
        ) { Measurement(it.long("time_ms"), it.string("kind"), it.double("value"), it.string("source")) }
    }

    override suspend fun samples(startMs: Long, endMs: Long) =
        read("SELECT * FROM heart_samples WHERE time_ms >= ? AND time_ms < ? ORDER BY time_ms", startMs, endMs) {
            it.toSample()
        }

    override fun latestSample() =
        watch(samplesChanged) {
            read("SELECT * FROM heart_samples ORDER BY time_ms DESC LIMIT 1") { it.toSample() }.firstOrNull()
        }

    override suspend fun gaps(startMs: Long, endMs: Long): List<RecordingGap> = access { db ->
        db.rawQuery(
            "SELECT time_ms FROM heart_samples WHERE time_ms >= ? AND time_ms < ? ORDER BY time_ms",
            arrayOf(startMs.toString(), endMs.toString()),
        ).use { rows ->
            findGaps(generateSequence { if (rows.moveToNext()) rows.getLong(0) else null }, startMs, endMs)
        }
    }

    override suspend fun addJournalEntry(entry: JournalEntry): Long = write(journalChanged) { db ->
        db.insertOrThrow(
            "journal",
            null,
            ContentValues().apply {
                put("time_ms", entry.timeMs)
                put("kind", entry.kind.name)
                put("value", entry.value)
                put("note", entry.note)
            },
        )
    }

    override suspend fun deleteJournalEntry(id: Long) {
        write(journalChanged) { it.delete("journal", "id = ?", arrayOf(id.toString())) }
    }

    override fun journal(startMs: Long, endMs: Long) = watch(journalChanged) {
        read("SELECT * FROM journal WHERE time_ms >= ? AND time_ms < ? ORDER BY time_ms, id", startMs, endMs) {
            JournalEntry(
                timeMs = it.long("time_ms"),
                kind = JournalKind.valueOf(it.string("kind")),
                value = it.double("value"),
                note = it.stringOrNull("note"),
                id = it.long("id"),
            )
        }
    }

    override suspend fun saveDaily(metrics: DailyMetrics) {
        val sleep = metrics.sleep
        write(dailyChanged) { db ->
            db.replaceOrThrow(
                "daily",
                null,
                ContentValues().apply {
                    put("day", metrics.date.toEpochDay())
                    put("recovery", metrics.recovery)
                    put("strain", metrics.strain)
                    put("resting_hr", metrics.restingHr)
                    put("hrv_ms", metrics.hrvMs)
                    put("sleep_start_ms", sleep?.startMs)
                    put("sleep_end_ms", sleep?.endMs)
                    put("sleep_stages", sleep?.stages?.toText())
                    put("sleep_confidence", sleep?.confidence)
                    put("sleep_score", metrics.sleepScore)
                    put("stress", metrics.stress)
                    put("coverage", metrics.coverage)
                    put("naps", metrics.naps.joinToString(";") { it.toText() })
                    put("breaths_per_min", metrics.breathsPerMin)
                    put("zone_ms", metrics.zoneMs?.joinToString(" "))
                },
            )
        }
    }

    override fun daily(from: LocalDate, to: LocalDate) = watch(dailyChanged) {
        read("SELECT * FROM daily WHERE day >= ? AND day <= ? ORDER BY day", from.toEpochDay(), to.toEpochDay()) {
            DailyMetrics(
                date = LocalDate.ofEpochDay(it.long("day")),
                recovery = it.doubleOrNull("recovery"),
                strain = it.doubleOrNull("strain"),
                restingHr = it.doubleOrNull("resting_hr"),
                hrvMs = it.doubleOrNull("hrv_ms"),
                sleep = it.toSleep(),
                sleepScore = it.doubleOrNull("sleep_score"),
                stress = it.doubleOrNull("stress"),
                coverage = it.double("coverage"),
                naps = it.stringOrNull("naps").orEmpty().splitToList(';').map(::napOf),
                breathsPerMin = it.doubleOrNull("breaths_per_min"),
                zoneMs = it.zonesOrNull(),
            )
        }
    }

    override suspend fun replaceWorkouts(startMs: Long, endMs: Long, workouts: List<Workout>) {
        require(workouts.all { it.startMs in startMs until endMs }) { "A workout starts outside the range" }
        write(workoutsChanged) { db ->
            db.delete("workouts", "start_ms >= ? AND start_ms < ?", arrayOf(startMs.toString(), endMs.toString()))
            for (workout in workouts) {
                db.insertOrThrow(
                    "workouts",
                    null,
                    ContentValues().apply {
                        put("start_ms", workout.startMs)
                        put("end_ms", workout.endMs)
                        put("avg_bpm", workout.avgBpm)
                        put("max_bpm", workout.maxBpm)
                        put("strain", workout.strain)
                        put("kcal", workout.kcal)
                        put("hr_drop_first_minute", workout.hrDropFirstMinute)
                        put("zone_ms", workout.zoneMs?.joinToString(" "))
                        put("measured_ms", workout.measuredMs)
                        put("type", workout.type)
                        put("logged_id", workout.loggedId)
                    },
                )
            }
        }
    }

    override fun workouts(startMs: Long, endMs: Long) = watch(workoutsChanged) {
        read("SELECT * FROM workouts WHERE start_ms >= ? AND start_ms < ? ORDER BY start_ms", startMs, endMs) {
            Workout(
                startMs = it.long("start_ms"),
                endMs = it.long("end_ms"),
                avgBpm = it.long("avg_bpm").toInt(),
                maxBpm = it.long("max_bpm").toInt(),
                strain = it.double("strain"),
                kcal = it.doubleOrNull("kcal"),
                hrDropFirstMinute = it.intOrNull("hr_drop_first_minute"),
                zoneMs = it.zonesOrNull(),
                measuredMs = it.longOrNull("measured_ms"),
                type = it.stringOrNull("type"),
                loggedId = it.longOrNull("logged_id"),
            )
        }
    }

    override fun profile() = watch(profileChanged) {
        read("SELECT * FROM profile") {
            UserProfile(
                birthYear = it.intOrNull("birth_year"),
                sex = it.stringOrNull("sex")?.let(Sex::valueOf),
                weightKg = it.doubleOrNull("weight_kg"),
                heightCm = it.doubleOrNull("height_cm"),
                maxHr = it.intOrNull("max_hr"),
                sleepNeedMin = it.intOrNull("sleep_need_min"),
            )
        }.firstOrNull() ?: UserProfile()
    }

    override suspend fun saveProfile(profile: UserProfile) {
        write(profileChanged) { db ->
            db.replaceOrThrow(
                "profile",
                null,
                ContentValues().apply {
                    put("id", 1)
                    put("birth_year", profile.birthYear)
                    put("sex", profile.sex?.name)
                    put("weight_kg", profile.weightKg)
                    put("height_cm", profile.heightCm)
                    put("max_hr", profile.maxHr)
                    put("sleep_need_min", profile.sleepNeedMin)
                },
            )
        }
    }

    override suspend fun saveSleepCorrection(correction: SleepCorrection) {
        write(correctionsChanged) { db ->
            db.replaceOrThrow(
                "sleep_corrections",
                null,
                ContentValues().apply {
                    put("day", correction.date.toEpochDay())
                    put("start_ms", correction.startMs)
                    put("end_ms", correction.endMs)
                },
            )
        }
    }

    override suspend fun deleteSleepCorrection(date: LocalDate) {
        write(correctionsChanged) { it.delete("sleep_corrections", "day = ?", arrayOf(date.toEpochDay().toString())) }
    }

    override fun sleepCorrections(from: LocalDate, to: LocalDate) = watch(correctionsChanged) {
        read(
            "SELECT * FROM sleep_corrections WHERE day >= ? AND day <= ? ORDER BY day",
            from.toEpochDay(),
            to.toEpochDay(),
        ) { SleepCorrection(LocalDate.ofEpochDay(it.long("day")), it.long("start_ms"), it.long("end_ms")) }
    }

    override suspend fun saveLoggedWorkout(workout: LoggedWorkout): Long = write(loggedChanged) { db ->
        if (workout.endMs == null) {
            val others = "SELECT 1 FROM logged_workouts WHERE end_ms IS NULL AND id <> ?"
            val another = db.rawQuery(others, arrayOf(workout.id.toString())).use { it.count > 0 }
            require(!another) { "Another workout is still running" }
        }
        db.replaceOrThrow(
            "logged_workouts",
            null,
            ContentValues().apply {
                if (workout.id != 0L) put("id", workout.id)
                put("start_ms", workout.startMs)
                put("end_ms", workout.endMs)
                put("type", workout.type)
                put("dismissed", if (workout.dismissed) 1 else 0)
            },
        )
    }

    override suspend fun deleteLoggedWorkout(id: Long) {
        write(loggedChanged, strengthChanged) {
            it.delete("logged_workouts", "id = ?", arrayOf(id.toString()))
            it.delete("strength_sets", "workout_id = ?", arrayOf(id.toString()))
        }
    }

    override fun loggedWorkouts(startMs: Long, endMs: Long) = watch(loggedChanged) {
        read(
            "SELECT * FROM logged_workouts WHERE start_ms < ? AND (end_ms IS NULL OR end_ms > ?) ORDER BY start_ms, id",
            endMs,
            startMs,
        ) { it.toLoggedWorkout() }
    }

    override fun runningWorkout() = watch(loggedChanged) {
        read("SELECT * FROM logged_workouts WHERE end_ms IS NULL") { it.toLoggedWorkout() }.firstOrNull()
    }

    override suspend fun addChat(row: ChatRow): Long = write(chatChanged) { db ->
        db.insertOrThrow(
            "chat",
            null,
            ContentValues().apply {
                put("time_ms", row.timeMs)
                put("body", row.body)
            },
        )
    }

    override suspend fun updateChat(id: Long, body: String) {
        write(chatChanged) {
            it.update("chat", ContentValues().apply { put("body", body) }, "id = ?", arrayOf(id.toString()))
        }
    }

    override fun chat(latest: Int) = watch(chatChanged) {
        read("SELECT * FROM (SELECT * FROM chat ORDER BY id DESC LIMIT ?) ORDER BY id", latest.coerceAtLeast(0)) {
            ChatRow(it.long("time_ms"), it.string("body"), it.long("id"))
        }
    }

    override suspend fun clearChat() {
        write(chatChanged) { it.delete("chat", null, null) }
    }

    override suspend fun importHistory(files: List<() -> InputStream>): ImportResult = try {
        val export = withContext(io) { readHistoryExport(files) }
        // Files without a single usable row must not wipe an earlier import.
        if (export.isEmpty) throw NotAnExport()
        write(importsChanged) { db ->
            deleteImported(db, WHOOP)
            insertImported(db, WHOOP, export)
        }
        ImportResult.Imported(
            source = WHOOP,
            from = export.days.minOfOrNull { it.date },
            to = export.days.maxOfOrNull { it.date },
            days = export.days.size,
            naps = export.naps.size,
            workouts = export.workouts.size,
            answers = export.answers.size,
            unreadableRows = export.unreadableRows,
        )
    } catch (e: NotAnExport) {
        ImportResult.NotAnExport
    } catch (e: IOException) {
        ImportResult.Failed
    } catch (e: SecurityException) {
        // The app lost its permission to read the chosen file.
        ImportResult.Failed
    } catch (e: SQLiteException) {
        ImportResult.Failed
    }

    override suspend fun deleteImport(source: String) {
        write(importsChanged) { deleteImported(it, source) }
    }

    override fun importSources() = watch(importsChanged) {
        read(IMPORT_TABLES.joinToString(" UNION ") { "SELECT source FROM $it" } + " ORDER BY source") {
            it.string("source")
        }
    }

    override fun importedDays(from: LocalDate, to: LocalDate) = watch(importsChanged) {
        read(
            "SELECT * FROM imported_days WHERE day >= ? AND day <= ? ORDER BY day, start_ms",
            from.toEpochDay(),
            to.toEpochDay(),
        ) { it.toImportedDay() }
    }

    override fun importedNaps(startMs: Long, endMs: Long) = watch(importsChanged) {
        read(
            "SELECT * FROM imported_naps WHERE sleep_end_ms >= ? AND sleep_end_ms < ? ORDER BY sleep_start_ms",
            startMs,
            endMs,
        ) { it.toImportedSleep() }
    }

    override fun importedWorkouts(startMs: Long, endMs: Long) = watch(importsChanged) {
        read("SELECT * FROM imported_workouts WHERE start_ms >= ? AND start_ms < ? ORDER BY start_ms", startMs, endMs) {
            it.toImportedWorkout()
        }
    }

    override fun importedAnswers(from: LocalDate, to: LocalDate) = watch(importsChanged) {
        read(
            "SELECT * FROM imported_answers WHERE day >= ? AND day <= ? ORDER BY day, id",
            from.toEpochDay(),
            to.toEpochDay(),
        ) { it.toImportedAnswer() }
    }

    override suspend fun saveSet(set: StrengthSet): Long = write(strengthChanged) { db ->
        db.replaceOrThrow(
            "strength_sets",
            null,
            ContentValues().apply {
                if (set.id != 0L) put("id", set.id)
                put("workout_id", set.workoutId)
                put("exercise", set.exercise)
                put("reps", set.reps)
                put("weight_kg", set.weightKg)
                put("time_ms", set.timeMs)
            },
        )
    }

    override suspend fun deleteSet(id: Long) {
        write(strengthChanged) { it.delete("strength_sets", "id = ?", arrayOf(id.toString())) }
    }

    override fun setsOf(workoutId: Long) = watch(strengthChanged) {
        read("SELECT * FROM strength_sets WHERE workout_id = ? ORDER BY time_ms, id", workoutId) { it.toStrengthSet() }
    }

    override fun sets(startMs: Long, endMs: Long) = watch(strengthChanged) {
        read("SELECT * FROM strength_sets WHERE time_ms >= ? AND time_ms < ? ORDER BY time_ms, id", startMs, endMs) {
            it.toStrengthSet()
        }
    }

    override suspend fun savePersonal(item: PersonalItem): Long = write(personalChanged) { db ->
        db.replaceOrThrow(
            "personal_items",
            null,
            ContentValues().apply {
                if (item.id != 0L) put("id", item.id)
                put("kind", item.kind)
                put("time_ms", item.timeMs)
                put("body", item.body)
            },
        )
    }

    override suspend fun deletePersonal(id: Long) {
        write(personalChanged) { it.delete("personal_items", "id = ?", arrayOf(id.toString())) }
    }

    override fun personal(kind: String, startMs: Long, endMs: Long) = watch(personalChanged) {
        read(
            "SELECT * FROM personal_items WHERE kind = ? AND time_ms >= ? AND time_ms < ? ORDER BY time_ms, id",
            kind,
            startMs,
            endMs,
        ) { PersonalItem(it.string("kind"), it.long("time_ms"), it.string("body"), it.long("id")) }
    }

    override suspend fun deleteEverything() {
        write(*everything) { db -> TABLES.forEach { db.delete(it, null, null) } }
        access { db ->
            // Deleted rows stay readable in the file until it is rebuilt and its log is emptied.
            db.execSQL("VACUUM")
            emptyLog(db)
            leftovers(context).forEach { it.delete() }
        }
    }

    /** Writes a compact and consistent copy to [target]. Recording can go on meanwhile. */
    suspend fun copyTo(target: File) = access { db ->
        // On a connection of its own, so that nobody has to wait for it. The error handler does nothing, because
        // the usual one would move the database away while others are using it.
        SQLiteDatabase.openDatabase(db.path, null, SQLiteDatabase.OPEN_READONLY) {}.use {
            it.execSQL("VACUUM INTO ?", arrayOf(target.path))
        }
    }

    /**
     * Puts the finished database [prepared] in place of the current one. Being a single rename, it happens completely
     * or not at all, even if the phone loses power. Returns whether it happened.
     */
    suspend fun replaceWith(prepared: File): Boolean {
        val replaced = withContext(NonCancellable + io) {
            gate.write {
                val current = context.getDatabasePath(DATABASE_FILE)
                emptyLog(open())
                helper.close()
                // A log that still holds something belongs to the current file and would corrupt the new one.
                val log = File("${current.path}-wal")
                if (log.length() > 0) return@write false
                log.delete()
                File("${current.path}-shm").delete()
                prepared.renameTo(current)
            }
        }
        if (replaced) changed(*everything)
        return replaced
    }

    private fun emptyLog(db: SQLiteDatabase) =
        db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }

    fun close() = helper.close()

    /** The first try fails if the file is damaged. By the second, it has been moved aside and a new one is made. */
    private fun open(): SQLiteDatabase = try {
        helper.writableDatabase
    } catch (e: RuntimeException) {
        helper.writableDatabase
    }

    private suspend fun <T> access(block: (SQLiteDatabase) -> T): T = withContext(io) { gate.read { block(open()) } }

    private suspend fun <T> write(vararg tables: MutableStateFlow<Int>, block: (SQLiteDatabase) -> T): T {
        val result = access { db ->
            db.beginTransaction()
            try {
                block(db).also { db.setTransactionSuccessful() }
            } finally {
                db.endTransaction()
            }
        }
        changed(*tables)
        return result
    }

    private fun changed(vararg tables: MutableStateFlow<Int>) = tables.forEach { counter -> counter.update { it + 1 } }

    private suspend fun <T> read(sql: String, vararg args: Any, row: (Cursor) -> T): List<T> = access { db ->
        db.rawQuery(sql, args.map(Any::toString).toTypedArray()).use { rows ->
            buildList { while (rows.moveToNext()) add(row(rows)) }
        }
    }

    private fun <T> watch(changed: Flow<Int>, query: suspend () -> T): Flow<T> =
        changed.map { query() }.distinctUntilChanged()
}

private fun insertMeasurements(db: SQLiteDatabase, measurements: List<Measurement>) {
    db.compileStatement("INSERT OR REPLACE INTO measurements(kind, source, time_ms, value) VALUES (?, ?, ?, ?)").use {
        for (measurement in measurements) {
            it.bindString(1, measurement.kind)
            it.bindString(2, measurement.source)
            it.bindLong(3, measurement.timeMs)
            it.bindDouble(4, measurement.value)
            it.executeInsert()
        }
    }
}

private fun Cursor.toSample() = HeartSample(
    timeMs = long("time_ms"),
    bpm = long("bpm").toInt(),
    rrMs = string("rr_ms").splitToList(' ').map(String::toInt),
)

private fun Cursor.toSleep(): SleepSession? = longOrNull("sleep_start_ms")?.let { start ->
    SleepSession(start, long("sleep_end_ms"), stagesOf(string("sleep_stages")), double("sleep_confidence"))
}

private fun Cursor.toLoggedWorkout() = LoggedWorkout(
    startMs = long("start_ms"),
    endMs = longOrNull("end_ms"),
    type = stringOrNull("type"),
    dismissed = long("dismissed") != 0L,
    id = long("id"),
)

private fun Cursor.toStrengthSet() = StrengthSet(
    workoutId = long("workout_id"),
    exercise = string("exercise"),
    reps = long("reps").toInt(),
    weightKg = doubleOrNull("weight_kg"),
    timeMs = long("time_ms"),
    id = long("id"),
)

private fun Cursor.zonesOrNull(): List<Long>? = stringOrNull("zone_ms")?.splitToList(' ')?.map(String::toLong)

private fun List<StageSpan>.toText() = joinToString(" ") { "${it.startMs},${it.endMs},${it.stage}" }

private fun stagesOf(text: String) = text.splitToList(' ').map {
    val (from, to, stage) = it.split(',')
    StageSpan(from.toLong(), to.toLong(), SleepStage.valueOf(stage))
}

private fun SleepSession.toText() = "$startMs|$endMs|$confidence|${stages.toText()}"

private fun napOf(text: String): SleepSession {
    val (start, end, confidence, stages) = text.split('|')
    return SleepSession(start.toLong(), end.toLong(), stagesOf(stages), confidence.toDouble())
}

private fun String.splitToList(separator: Char) = if (isEmpty()) emptyList() else split(separator)
