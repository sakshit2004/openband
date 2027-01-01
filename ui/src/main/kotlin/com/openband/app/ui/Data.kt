package com.openband.app.ui

import com.openband.app.model.CaloriesInput
import com.openband.app.model.DailyMetrics
import com.openband.app.model.DayCalories
import com.openband.app.model.EnergyPoint
import com.openband.app.model.HeartSample
import com.openband.app.model.ImportStore
import com.openband.app.model.ImportedAnswer
import com.openband.app.model.ImportedDay
import com.openband.app.model.ImportedSleep
import com.openband.app.model.ImportedWorkout
import com.openband.app.model.Insight
import com.openband.app.model.InsightEngine
import com.openband.app.model.InsightInput
import com.openband.app.model.JournalEntry
import com.openband.app.model.Measurement
import com.openband.app.model.MeasurementKind
import com.openband.app.model.MeasurementStore
import com.openband.app.model.MetricsEngine
import com.openband.app.model.PeriodReport
import com.openband.app.model.RecordingGap
import com.openband.app.model.ReportInput
import com.openband.app.model.PlanStore
import com.openband.app.model.RouteStore
import com.openband.app.model.SampleStore
import com.openband.app.model.ScreenTime
import com.openband.app.model.SleepCorrection
import com.openband.app.model.SleepCorrectionStore
import com.openband.app.model.SleepSession
import com.openband.app.model.StrengthSet
import com.openband.app.model.StrengthStore
import com.openband.app.model.StressInput
import com.openband.app.model.StressPoint
import com.openband.app.model.UserProfile
import com.openband.app.model.WorkoutLogStore
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.withContext

internal data class DayData(
    val date: LocalDate,
    val isToday: Boolean,
    val startMs: Long,
    /** Now for today, otherwise the end of the day. */
    val endMs: Long,
    val metrics: DailyMetrics?,
    val workouts: List<WorkoutItem>,
    /** From the evening before [date], so a night is complete. */
    val gaps: List<RecordingGap>,
    val samples: List<HeartSample>,
    /** The times the person gave for this night, or null when it is automatic. */
    val correction: SleepCorrection? = null,
    /** The person said the automatic times are right. */
    val confirmed: Boolean = false,
    /** See [holesAround]. Empty once the person gave or confirmed the times. */
    val holesAround: List<RecordingGap> = emptyList(),
) {
    /** A good part of the night is missing. */
    val partial: Boolean get() = holesAround.isNotEmpty() || night?.let { isPartial(it, gaps) } == true

    /** True until the app has scored the night with the person's times. A night without any recording stays so. */
    val unscored: Boolean
        get() = correction != null && (metrics?.sleep?.startMs != correction.startMs || metrics.sleep?.endMs != correction.endMs)

    /** What the person said comes first, even before it is scored. */
    val night: SleepSession? get() = if (correction != null && unscored) SleepSession(correction.startMs, correction.endMs, confidence = 1.0) else metrics?.sleep

    /** Left out while they still belong to the times before a correction. */
    val sleepScore: Double? get() = metrics?.sleepScore.takeUnless { unscored }
    val recovery: Double? get() = metrics?.recovery.takeUnless { unscored }
}

/** Reads finished results from the store. Working them out and saving them belongs to the app. */
internal class DaySource(
    private val store: SampleStore,
    val zone: ZoneId,
    val now: () -> Long,
    private val log: WorkoutLogStore? = null,
    private val corrections: SleepCorrectionStore? = null,
    private val measurements: MeasurementStore? = null,
    private val imports: ImportStore? = null,
    private val strength: StrengthStore? = null,
    private val plans: PlanStore? = null,
    private val routes: RouteStore? = null,
    private val work: CoroutineDispatcher = Dispatchers.Default,
) {
    fun today(): LocalDate = Instant.ofEpochMilli(now()).atZone(zone).toLocalDate()

    /** Today's heart rate chart is read again every minute. Past days do not change. */
    private fun ticks(date: LocalDate): Flow<Unit> =
        if (date < today()) flowOf(Unit) else flow { while (true) { emit(Unit); delay(MINUTE) } }

    fun day(date: LocalDate): Flow<DayData> {
        val startMs = startOf(date)
        val nextMs = startOf(date.plusDays(1))
        val eveningMs = date.minusDays(1).atTime(18, 0).atZone(zone).toInstant().toEpochMilli()
        val logged = log?.loggedWorkouts(startMs, nextMs) ?: flowOf(null)
        val said = combine(
            corrections?.sleepCorrections(date, date) ?: flowOf(emptyList()),
            measurements?.measurements(MeasurementKind.SLEEP_CONFIRMED, startMs, nextMs) ?: flowOf(emptyList()),
        ) { corrected, confirmed -> corrected.firstOrNull() to confirmed }
        return combine(ticks(date), store.daily(date, date), store.workouts(startMs, nextMs), logged, said) { _, rows, results, log, night ->
            Triple(rows.firstOrNull(), workoutItems(results, log).filter { it.startMs in startMs until nextMs }, night)
        }
            .conflate()
            .map { (metrics, workouts, night) ->
                val (correction, confirmations) = night
                val confirmed = correction == null && metrics?.sleep?.let { isConfirmed(it, confirmations) } == true
                val isToday = date == today()
                val endMs = if (isToday) now() else nextMs
                val gaps = store.gaps(eveningMs, endMs)
                val samples = store.samples(eveningMs, endMs)
                DayData(
                    date, isToday, startMs, endMs, metrics, workouts, gaps, samples.filter { it.timeMs >= startMs }, correction, confirmed,
                    metrics?.sleep?.takeIf { correction == null && !confirmed }?.let { holesAround(it, gaps, samples) }.orEmpty(),
                )
            }
            .flowOn(work)
    }

    /** The last [days] days, today included. */
    fun history(days: Long): Flow<List<DailyMetrics>> = today().let { store.daily(it.minusDays(days - 1), it) }

    /** Worked out again when a score, a workout or a journal entry of the last days changes. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun insights(engine: InsightEngine, today: LocalDate): Flow<List<Insight>> {
        val from = today.minusDays(INSIGHT_DAYS)
        val nextMs = startOf(today.plusDays(1))
        val measured = combine(store.daily(from, today), store.workouts(startOf(from), nextMs), store.journal(startOf(from), nextMs), store.profile()) { rows, workouts, journal, profile ->
            InsightInput(rows.firstOrNull { it.date == today }, rows.filter { it.date < today }, workouts, journal, profile, now(), zone)
        }
        return combine(measured, plans(today, INSIGHT_DAYS), person(MeasurementKind.WATER_ML, from, today), weights(from, today)) { input, plans, water, weight ->
            input.copy(habits = plans.habits, habitAnswers = plans.answers, rests = plans.rests, measurements = (water + weight).sortedBy { it.timeMs })
        }.mapLatest { engine.insights(it) }.flowOn(work)
    }

    /** With the answers of the last [days] days. */
    fun plans(today: LocalDate, days: Long): Flow<Plans> =
        plans?.let { p -> combine(p.habits(), p.habitAnswers(today.minusDays(days), today), p.goals(), p.rests(), ::Plans) } ?: flowOf(Plans())

    /** What the person entered themselves, such as water, both dates included. */
    fun person(kind: String, from: LocalDate, to: LocalDate): Flow<List<Measurement>> =
        measurements?.measurements(kind, startOf(from), startOf(to.plusDays(1)))?.map { l -> l.filter { it.source == PERSON } } ?: flowOf(emptyList())

    /** Weight from the person and from their scale, oldest first. */
    fun weights(from: LocalDate, to: LocalDate): Flow<List<Measurement>> =
        measurements?.measurements(MeasurementKind.WEIGHT_KG, startOf(from), startOf(to.plusDays(1)))?.map { l -> l.sortedBy { it.timeMs } } ?: flowOf(emptyList())

    /** Blood pressure and glucose, oldest first. */
    fun readings(from: LocalDate, to: LocalDate): Flow<List<Measurement>> = measurements?.let { m ->
        combine(listOf(MeasurementKind.BLOOD_PRESSURE_UPPER, MeasurementKind.BLOOD_PRESSURE_LOWER, MeasurementKind.GLUCOSE).map { m.measurements(it, startOf(from), startOf(to.plusDays(1))) }) { all -> all.toList().flatten().sortedBy { it.timeMs } }
    } ?: flowOf(emptyList())

    /** @param sinceMs earlier taps are left out */
    fun taps(date: LocalDate, sinceMs: Long): Flow<List<Measurement>> =
        measurements?.measurements(MeasurementKind.TAP, startOf(date), startOf(date.plusDays(1)))?.map { l -> l.filter { it.timeMs >= sinceMs } } ?: flowOf(emptyList())

    /** No points where nothing was recorded. */
    fun route(engine: MetricsEngine, startMs: Long, endMs: Long): Flow<RouteData> = (routes?.route(startMs, endMs) ?: flowOf(emptyList()))
        .map { points -> RouteData(points, if (points.isEmpty()) null else engine.routeSummary(points, store.samples(startMs, endMs))) }.flowOn(work)

    suspend fun calories(engine: MetricsEngine, day: DayData, profile: UserProfile, weights: List<Measurement>): DayCalories? = withContext(work) {
        engine.calories(CaloriesInput(day.date, zone, day.samples, day.metrics, profile, weightOn(day.date, weights, profile, zone), now()))
            // The part at rest alone would pass for a measured day.
            ?.takeIf { it.measuredMs > 0 }
    }

    /** One for each of the last [SCREEN_DAYS] nights, null where phone use isn't known. Today is last. */
    suspend fun screenTime(engine: MetricsEngine, rows: List<DailyMetrics>, today: LocalDate): List<ScreenTime?> = withContext(work) {
        (SCREEN_DAYS - 1L downTo 0L).map { back ->
            val day = rows.firstOrNull { it.date == today.minusDays(back) }
            val asleepMs = day?.sleep?.startMs
            if (asleepMs == null || measurements == null) null
            // The state from before the two hours is needed too, and it can be old.
            else engine.screenTime(day, measurements.measurements(MeasurementKind.PHONE_IN_USE, asleepMs - 12 * 60 * MINUTE, asleepMs + 1).first(), store.gaps(asleepMs - 12 * 60 * MINUTE, asleepMs))
        }
    }

    /** The days of the week of [today] with a workout that counts. */
    fun workoutDays(today: LocalDate): Flow<Set<LocalDate>> {
        val from = startOf(weekStart(today))
        val to = startOf(today.plusDays(1))
        return combine(store.workouts(from, to), log?.loggedWorkouts(from, to) ?: flowOf(null)) { results, log ->
            workoutItems(results, log).filter { it.startMs in from until to }.map { Instant.ofEpochMilli(it.startMs).atZone(zone).toLocalDate() }.toSet()
        }
    }

    /** The [days] days that end with [to]. */
    fun report(engine: MetricsEngine, to: LocalDate, days: Long): Flow<PeriodReport?> {
        val before = to.minusDays(2 * days - 1)
        val startMs = startOf(before)
        val nextMs = startOf(to.plusDays(1))
        return combine(store.daily(before, to), store.workouts(startMs, nextMs), log?.loggedWorkouts(startMs, nextMs) ?: flowOf(null), steps(startMs, nextMs)) { rows, results, log, steps ->
            engine.report(ReportInput(to.minusDays(days - 1), to, zone, rows, workoutItems(results, log).mapNotNull { it.result }.sortedBy { it.startMs }, stepDays(steps, zone)))
        }.flowOn(work)
    }

    /** @param rows days around [day], oldest first */
    suspend fun stress(engine: MetricsEngine, day: DayData, rows: List<DailyMetrics>): List<StressPoint> = withContext(work) {
        engine.stressTimeline(StressInput(day.samples, rows.filter { it.date < day.date }, day.metrics, day.workouts.mapNotNull { it.result }.sortedBy { it.startMs }, rows.firstOrNull { it.date == day.date.plusDays(1) }))
    }

    private fun steps(startMs: Long, endMs: Long): Flow<List<Measurement>> = measurements?.measurements(MeasurementKind.STEPS, startMs, endMs) ?: flowOf(emptyList())

    /** Hourly steps of the last [STEP_DAYS] days. */
    fun steps(today: LocalDate): Flow<List<Measurement>> = steps(startOf(today.minusDays(STEP_DAYS - 1)), startOf(today.plusDays(1)))

    fun importedDays(today: LocalDate): Flow<List<ImportedDay>> = imports?.importedDays(LocalDate.of(2000, 1, 1), today) ?: flowOf(emptyList())

    fun importedNaps(date: LocalDate): Flow<List<ImportedSleep>> = imports?.importedNaps(startOf(date), startOf(date.plusDays(1))) ?: flowOf(emptyList())

    fun importedAnswers(date: LocalDate): Flow<List<ImportedAnswer>> = imports?.importedAnswers(date, date) ?: flowOf(emptyList())

    fun importedWorkouts(date: LocalDate): Flow<List<ImportedWorkout>> = imports?.importedWorkouts(startOf(date), startOf(date.plusDays(1))) ?: flowOf(emptyList())

    /** All sets up to now, oldest first. Those of a deleted workout are left out, but come back when that is undone. */
    fun sets(today: LocalDate): Flow<List<StrengthSet>> {
        val store = strength ?: return flowOf(emptyList())
        val nextMs = startOf(today.plusDays(1))
        return combine(store.sets(0, nextMs), log?.loggedWorkouts(0, nextMs) ?: flowOf(emptyList())) { sets, workouts ->
            val deleted = workouts.filter { it.dismissed }.map { it.id }.toSet()
            sets.filter { it.workoutId !in deleted }
        }.flowOn(work)
    }

    suspend fun energy(engine: MetricsEngine, day: DayData, rows: List<DailyMetrics>, profile: UserProfile): List<EnergyPoint> = withContext(work) {
        day.metrics?.takeIf { !day.unscored }?.let { engine.energyTimeline(day.samples, it, rows.filter { r -> r.date < day.date }, profile) }.orEmpty()
    }

    fun journal(date: LocalDate): Flow<List<JournalEntry>> =
        store.journal(startOf(date), startOf(date.plusDays(1))).map { list -> list.sortedByDescending { it.timeMs } }

    private fun startOf(date: LocalDate) = date.atStartOfDay(zone).toInstant().toEpochMilli()
}

private const val SCREEN_DAYS = 14

/** Over a year, so that habits can be compared across seasons. */
private const val INSIGHT_DAYS = 430L
