package com.openband.app.model

import java.io.InputStream
import java.io.OutputStream
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

sealed interface BandState {
    /** Recording is off, or no band has been set up yet. */
    data object Idle : BandState
    data object Scanning : BandState
    data class Connecting(val name: String?) : BandState
    /** [receiving] is false while no heart rate arrives, for example when the band is off the wrist. */
    data class Connected(val name: String?, val batteryPercent: Int?, val receiving: Boolean) : BandState
    /** The link dropped and the source is retrying by itself. */
    data class Reconnecting(val sinceMs: Long) : BandState
    /** The person has to act: grant a permission, turn Bluetooth on, or pair. */
    data class Blocked(val reason: BlockReason) : BandState
}

enum class BlockReason { PERMISSION_MISSING, BLUETOOTH_OFF, BAND_NOT_FOUND, PAIRING_FAILED, UNSUPPORTED }

/** Implemented by :band, and by a fake for previews and tests. */
interface BandSource {
    val state: StateFlow<BandState>
    /** Hot. Emits only while connected and does not replay. */
    val samples: Flow<HeartSample>
    /** Starts background recording, which goes on after the app closes. Safe to call twice. */
    fun start()
    fun stop()
}

/** Implemented by :band. The only place health data is stored, and it stays on the phone. */
interface SampleStore {
    suspend fun addSamples(samples: List<HeartSample>)
    /** Oldest first, startMs included, endMs excluded. */
    suspend fun samples(startMs: Long, endMs: Long): List<HeartSample>
    fun latestSample(): Flow<HeartSample?>
    /** Gaps clipped to the range, oldest first. */
    suspend fun gaps(startMs: Long, endMs: Long): List<RecordingGap>

    /** Returns the stored id. */
    suspend fun addJournalEntry(entry: JournalEntry): Long
    suspend fun deleteJournalEntry(id: Long)
    fun journal(startMs: Long, endMs: Long): Flow<List<JournalEntry>>

    /** Replaces the row for the same date. */
    suspend fun saveDaily(metrics: DailyMetrics)
    /** Both dates included, oldest first. Days without a row are absent. */
    fun daily(from: LocalDate, to: LocalDate): Flow<List<DailyMetrics>>

    /** Replaces the stored workouts that start in the range. */
    suspend fun replaceWorkouts(startMs: Long, endMs: Long, workouts: List<Workout>)
    fun workouts(startMs: Long, endMs: Long): Flow<List<Workout>>

    fun profile(): Flow<UserProfile>
    suspend fun saveProfile(profile: UserProfile)

    suspend fun deleteEverything()
}

/** Everything a day is scored from. */
data class DayInput(
    val date: LocalDate,
    val zone: ZoneId,
    /** From the evening before [date] (18:00 local) to [nowMs] or the end of [date], oldest first. */
    val samples: List<HeartSample>,
    /** Earlier days for baselines, oldest first. May be empty. */
    val history: List<DailyMetrics>,
    val profile: UserProfile,
    /** Limits coverage for a day that is still running. */
    val nowMs: Long,
    /**
     * ON_WRIST and PHONE_IN_USE over the same time as [samples], oldest first. Empty when none were stored.
     * The first may be an earlier PHONE_IN_USE that still held when [samples] begin.
     */
    val signals: List<Measurement> = emptyList(),
    val correction: SleepCorrection? = null,
    /** Those that overlap [samples], oldest first. */
    val logged: List<LoggedWorkout> = emptyList(),
)

/** Everything the workouts of a day are found from. */
data class WorkoutInput(
    val samples: List<HeartSample>,
    val restingHr: Double?,
    val profile: UserProfile,
    /** Those that overlap [samples], oldest first. */
    val logged: List<LoggedWorkout> = emptyList(),
)

/** Implemented by :metrics. Pure: the same input always gives the same output, with no clock and no I/O. */
interface MetricsEngine {
    /** Goes up whenever the formulas change in a way that should be applied to past days too. */
    val version: Int get() = 1

    /** The one :app calls. By default it leaves out what the older form below can't take. */
    fun daily(input: DayInput): DailyMetrics =
        daily(input.date, input.zone, input.samples, input.history, input.profile, input.nowMs)

    /**
     * The older form, to be removed once :metrics implements the one above.
     *
     * @param samples from the evening before [date] (18:00 local) to [nowMs] or the end of [date], oldest first
     * @param history earlier days for baselines, oldest first; may be empty
     * @param nowMs limits coverage for a day that is still running
     */
    fun daily(
        date: LocalDate,
        zone: ZoneId,
        samples: List<HeartSample>,
        history: List<DailyMetrics>,
        profile: UserProfile,
        nowMs: Long,
    ): DailyMetrics

    /** The older form, to be removed like the older [daily]. */
    fun workouts(samples: List<HeartSample>, restingHr: Double?, profile: UserProfile): List<Workout>

    /**
     * The one :app calls. Finished logged workouts come back with their [LoggedWorkout.id], and only if enough heart
     * rate was recorded to say something about them. Detected ones that overlap any logged workout are left out,
     * so nothing counts twice.
     */
    fun workouts(input: WorkoutInput): List<Workout> = workouts(input.samples, input.restingHr, input.profile)

    /** The person's usual range of each value, from the days in [history]. A value that isn't scored yet is absent. */
    fun usualRanges(history: List<DailyMetrics>): Map<HealthValue, UsualRange> = emptyMap()

    /** null without a maximum heart rate or birth year. */
    fun zones(profile: UserProfile, restingHr: Double?, date: LocalDate): HeartZones? = null

    /**
     * Tonight's need after [date]. null when nothing at all can be said.
     *
     * @param history days up to and including [date], oldest first
     */
    fun sleepNeed(history: List<DailyMetrics>, date: LocalDate, profile: UserProfile, zone: ZoneId): SleepNeed? = null

    /** The day in steps of 15 minutes, from the first sample to the last, without holes. */
    fun stressTimeline(input: StressInput): List<StressPoint> = emptyList()

    /** null when nothing was measured in the period. */
    fun report(input: ReportInput): PeriodReport? = null

    /** @param history days up to and including [date], oldest first */
    fun fitness(history: List<DailyMetrics>, date: LocalDate, profile: UserProfile): Fitness? = null

    /**
     * null without a recovery for [date] or with too few measured days.
     *
     * @param history days up to and including [date], oldest first
     */
    fun strainTarget(history: List<DailyMetrics>, date: LocalDate): StrainTarget? = null

    /** @param history days up to and including [date], oldest first */
    fun trainingLoad(history: List<DailyMetrics>, date: LocalDate, nowMs: Long, zone: ZoneId): TrainingLoad? = null

    /**
     * The day in steps of 15 minutes from waking up to the last sample. Empty without a recovery, a sleep or a
     * maximum heart rate.
     *
     * @param samples of [day], oldest first
     * @param history earlier days, oldest first
     */
    fun energyTimeline(samples: List<HeartSample>, day: DailyMetrics, history: List<DailyMetrics>, profile: UserProfile): List<EnergyPoint> = emptyList()

    /** @param history days up to and including [date], oldest first */
    fun sleepRhythm(history: List<DailyMetrics>, date: LocalDate, zone: ZoneId): SleepRhythm? = null

    /**
     * Leaves out jumps and standing still.
     *
     * @param samples heart rate over the same time, oldest first
     * @return null with too few points to call it a route
     */
    fun routeSummary(points: List<RoutePoint>, samples: List<HeartSample>): RouteSummary? = null

    /** null without the age, sex and weight that the resting part needs. */
    fun calories(input: CaloriesInput): DayCalories? = null

    /** null with too few nights. @param history days up to and including [date], oldest first */
    fun bodyClock(history: List<DailyMetrics>, date: LocalDate, zone: ZoneId): BodyClock? = null

    /** From up to three days before the trip until the clock has arrived. Empty when the zones hardly differ. */
    fun jetLag(clock: BodyClock, trip: Trip): List<JetLagDay> = emptyList()

    /**
     * null when phone use or heart rate wasn't recorded for most of the two hours.
     *
     * @param phone PHONE_IN_USE from at least two hours before the night, oldest first; the first may be earlier
     * @param gaps over the same time
     */
    fun screenTime(day: DailyMetrics, phone: List<Measurement>, gaps: List<RecordingGap>): ScreenTime? = null

    /** null without a single first day. @param days all logged ones, oldest first */
    fun cycle(days: List<CycleDay>, today: LocalDate): CycleEstimate? = null

    /** RMSSD over a short recent window after artifact removal; null when there are too few clean beats. */
    fun liveHrv(samples: List<HeartSample>): Double?

    /** 0..3 over a short recent window; null without enough data or a baseline. */
    fun liveStress(samples: List<HeartSample>, history: List<DailyMetrics>): Double?
}

/** Everything an insight may draw on. */
data class InsightInput(
    val today: DailyMetrics?,
    /** Earlier days, oldest first. */
    val history: List<DailyMetrics>,
    val workouts: List<Workout>,
    val journal: List<JournalEntry>,
    val profile: UserProfile,
    val nowMs: Long,
    val zone: ZoneId,
    /** Archived ones too, since their earlier answers still count. */
    val habits: List<Habit> = emptyList(),
    val habitAnswers: List<HabitAnswer> = emptyList(),
    val rests: List<RestPeriod> = emptyList(),
    /** WATER_ML and WEIGHT_KG, oldest first. */
    val measurements: List<Measurement> = emptyList(),
)

/** Implemented by :ai. */
interface InsightEngine {
    /** Runs on the phone and works offline. An empty list means nothing worth saying. */
    suspend fun insights(input: InsightInput): List<Insight>
}

/**
 * Everything measured that has no field of its own, so that a new sensor or source needs no database change.
 * Implemented by :band next to [SampleStore]. [SampleStore.deleteEverything] covers it too.
 */
interface MeasurementStore {
    /** Replaces an earlier value with the same time, kind and source. */
    suspend fun addMeasurements(measurements: List<Measurement>)
    /** Oldest first, startMs included, endMs excluded. */
    fun measurements(kind: String, startMs: Long, endMs: Long): Flow<List<Measurement>>
    /** Deletes the one with the same time, kind and source. For what the person entered themselves. */
    suspend fun deleteMeasurement(measurement: Measurement): Unit = throw UnsupportedOperationException()
}

/** Implemented by :band. What the person corrected can't be calculated again, so it is kept like the journal. */
interface SleepCorrectionStore {
    /** Replaces an earlier correction for the same date. */
    suspend fun saveSleepCorrection(correction: SleepCorrection)
    suspend fun deleteSleepCorrection(date: LocalDate)
    /** Both dates included, oldest first. */
    fun sleepCorrections(from: LocalDate, to: LocalDate): Flow<List<SleepCorrection>>
}

/** Implemented by :band. Kept like the journal. [SampleStore.replaceWorkouts] never touches these. */
interface WorkoutLogStore {
    /** Adds it, or replaces the one with the same id. Returns the stored id. */
    suspend fun saveLoggedWorkout(workout: LoggedWorkout): Long
    suspend fun deleteLoggedWorkout(id: Long)
    /** Those that overlap the range, the running one included, oldest first. */
    fun loggedWorkouts(startMs: Long, endMs: Long): Flow<List<LoggedWorkout>>
    /** The one that is running, also after the app was closed in between. */
    fun runningWorkout(): Flow<LoggedWorkout?>
}

/** What a backup file holds, for the person to check before it replaces anything. */
data class BackupInfo(
    val createdMs: Long,
    val firstSampleMs: Long?,
    val lastSampleMs: Long?,
)

sealed interface BackupCheck {
    data class Good(val info: BackupInfo) : BackupCheck
    /** [why] is never RESTORED. */
    data class Bad(val why: RestoreResult) : BackupCheck
}

enum class RestoreResult { RESTORED, NOT_A_BACKUP, DAMAGED, FROM_NEWER_APP, NOT_ENOUGH_SPACE, FAILED }

/** Implemented by :band. A backup holds everything the store does, original packets included, and isn't encrypted. */
interface DataBackup {
    /** Writes a consistent copy, also while recording runs. Throws an IOException when it can't be written in full. */
    suspend fun export(to: OutputStream)
    /** Reads the whole file and changes nothing. */
    suspend fun inspect(open: () -> InputStream): BackupCheck
    /**
     * Replaces everything stored. Checks the whole file first, and unless the result is RESTORED the stored data is
     * unchanged. Accepts files from older versions of the app. Call with recording stopped.
     */
    suspend fun restore(open: () -> InputStream): RestoreResult
}

enum class SaveResult { SAVED, CANCELLED, FAILED }

/** Backup for the screens. Implemented by :app, which owns the file picker, on top of [DataBackup]. */
interface Backups {
    /** When the last copy was saved from this phone. null means never. */
    val lastSavedMs: StateFlow<Long?>
    /** Asks where to put the file, then saves it. */
    suspend fun save(): SaveResult
    /** Asks for a file and checks it. null when the person cancelled. */
    suspend fun choose(): BackupCheck?
    /** Replaces all data on the phone with the chosen file. Call only after [choose] was Good and the person agreed. */
    suspend fun restoreChosen(): RestoreResult
}
