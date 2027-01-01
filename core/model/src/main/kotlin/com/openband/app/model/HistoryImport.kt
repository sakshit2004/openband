package com.openband.app.model

import java.io.InputStream
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow

/*
 * What another app measured before this one. Shown beside our own days and marked with its source, but never used for
 * our scores, baselines or usual ranges, because others measure differently. null means that the export had no value.
 */

data class ImportedSleep(
    val startMs: Long,
    val endMs: Long,
    /** 0..100. */
    val score: Double? = null,
    val breathsPerMin: Double? = null,
    val asleepMin: Int? = null,
    val lightMin: Int? = null,
    val deepMin: Int? = null,
    val remMin: Int? = null,
    val awakeMin: Int? = null,
    /** The other app's own figures. Its need includes its debt. */
    val needMin: Int? = null,
    val debtMin: Int? = null,
) {
    init { requireRange(startMs, endMs) }
}

data class ImportedDay(
    /** For example "Whoop". */
    val source: String,
    /** The local day the person woke up on. Two entries can have the same date; [startMs] tells them apart. */
    val date: LocalDate,
    val startMs: Long,
    /** 0..100. */
    val recovery: Double? = null,
    /** 0..21. */
    val strain: Double? = null,
    val restingHr: Double? = null,
    val hrvMs: Double? = null,
    val skinTempC: Double? = null,
    val bloodOxygenPercent: Double? = null,
    val kcal: Double? = null,
    val avgBpm: Int? = null,
    val maxBpm: Int? = null,
    val sleep: ImportedSleep? = null,
)

data class ImportedWorkout(
    val source: String,
    val startMs: Long,
    val endMs: Long,
    val type: String? = null,
    /** 0..21. */
    val strain: Double? = null,
    val avgBpm: Int? = null,
    val maxBpm: Int? = null,
    val kcal: Double? = null,
    /** Share of the time in each of [HEART_ZONES] heart rate zones, 0..100, lowest first. The other app's zones. */
    val zonePercent: List<Double>? = null,
) {
    init { requireRange(startMs, endMs) }
}

/** A yes-or-no question the person answered in the other app. */
data class ImportedAnswer(
    val source: String,
    val date: LocalDate,
    val question: String,
    val yes: Boolean,
    val note: String? = null,
)

sealed interface ImportResult {
    data class Imported(
        val source: String,
        /** null when the files held no days. */
        val from: LocalDate?,
        val to: LocalDate?,
        val days: Int,
        val naps: Int,
        val workouts: Int,
        val answers: Int,
        /** Left out, because their times made no sense. */
        val unreadableRows: Int,
    ) : ImportResult
    data object NotAnExport : ImportResult
    /** The files couldn't be read or stored. Nothing changed. */
    data object Failed : ImportResult
}

/**
 * Implemented by :band, in tables of their own. Nothing here changes [SampleStore] rows. Backups and
 * [SampleStore.deleteEverything] cover it too.
 */
interface ImportStore {
    /**
     * Reads an export, zipped or as separate files, in any order. Replaces everything imported from the same source,
     * all or nothing, so importing twice doesn't double anything.
     */
    suspend fun importHistory(files: List<() -> InputStream>): ImportResult
    suspend fun deleteImport(source: String)
    /** The sources that have been imported. */
    fun importSources(): Flow<List<String>>
    /** Both dates included, oldest first. */
    fun importedDays(from: LocalDate, to: LocalDate): Flow<List<ImportedDay>>
    /** Those that end in the range, oldest first. */
    fun importedNaps(startMs: Long, endMs: Long): Flow<List<ImportedSleep>>
    /** Those that start in the range, oldest first. */
    fun importedWorkouts(startMs: Long, endMs: Long): Flow<List<ImportedWorkout>>
    /** Both dates included, oldest first. */
    fun importedAnswers(from: LocalDate, to: LocalDate): Flow<List<ImportedAnswer>>
}

/** Import for the screens. Implemented by :app, which owns the file picker. The files are read on the phone. */
interface HistoryImports {
    /** Asks for the files, then imports them. null when the person cancelled. */
    suspend fun import(): ImportResult?
}
