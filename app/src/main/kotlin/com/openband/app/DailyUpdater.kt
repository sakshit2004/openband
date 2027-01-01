package com.openband.app

import com.openband.app.model.DayInput
import com.openband.app.model.Measurement
import com.openband.app.model.MeasurementKind
import com.openband.app.model.MeasurementStore
import com.openband.app.model.MetricsEngine
import com.openband.app.model.RestPeriod
import com.openband.app.model.RestoreResult
import com.openband.app.model.SampleStore
import com.openband.app.model.SleepCorrectionStore
import com.openband.app.model.WorkoutInput
import com.openband.app.model.WorkoutLogStore
import com.openband.app.model.forUsual
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Remembers which version of the formulas the stored scores come from. */
interface ScoredVersion {
    var value: Int
}

/** Turns stored samples into the daily scores and workouts that the screens read. */
class DailyUpdater(
    private val store: SampleStore,
    private val engine: MetricsEngine,
    private val measurements: MeasurementStore,
    /** This and the next are null until the store can keep them. */
    private val corrections: SleepCorrectionStore?,
    private val workoutLog: WorkoutLogStore?,
    private val scoredVersion: ScoredVersion,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val nowMs: () -> Long = System::currentTimeMillis,
    /** Days the person wants left out of what is usual for them. */
    private val rests: suspend () -> List<RestPeriod> = { emptyList() },
) {
    private val mutex = Mutex()

    /**
     * Scores today and every day since the last run, so days on which the app was never opened are caught up.
     * The last scored day is redone, because its last hours may have come in since. After a change of the formulas,
     * every day is redone from the recordings, oldest first, since later days build on earlier ones.
     */
    suspend fun refresh() = withContext(Dispatchers.Default) {
        mutex.withLock {
            val zone = zone()
            val now = nowMs()
            val today = now.dateIn(zone)
            val outdated = scoredVersion.value != engine.version
            val scored = store.daily(if (outdated) LocalDate.EPOCH else today.minusDays(CATCH_UP_DAYS), today.minusDays(1)).first()
            val from = (if (outdated) scored.firstOrNull() else scored.lastOrNull())?.date ?: today.minusDays(CATCH_UP_DAYS)
            scoreFrom(from, today, zone, now)
            // Only now, so that a run that was cut short starts over.
            scoredVersion.value = engine.version
        }
    }

    /** Scores [date] and the days after it again, for example after the person corrected that night. */
    suspend fun rescoreFrom(date: LocalDate) = withContext(Dispatchers.Default) {
        mutex.withLock { scoreFrom(date, nowMs().dateIn(zone()), zone(), nowMs()) }
    }

    /**
     * Deletes through the same lock as [refresh]. Otherwise a run in progress could write scores
     * back from data the person has just deleted.
     */
    suspend fun deleteEverything() = mutex.withLock { store.deleteEverything() }

    /** Runs [restore] with no scoring in between. Restored days are then all scored again on the next [refresh]. */
    suspend fun restore(restore: suspend () -> RestoreResult): RestoreResult = mutex.withLock {
        restore().also { if (it == RestoreResult.RESTORED) scoredVersion.value = 0 }
    }

    private suspend fun scoreFrom(first: LocalDate, today: LocalDate, zone: ZoneId, now: Long) =
        generateSequence(first) { it.plusDays(1) }.takeWhile { it <= today }.forEach { score(it, zone, now) }

    private suspend fun score(date: LocalDate, zone: ZoneId, now: Long) {
        val eveningBefore = date.minusDays(1).atTime(EVENING).atZone(zone).toInstant().toEpochMilli()
        val dayStart = date.startMs(zone)
        val dayEnd = date.plusDays(1).startMs(zone)
        val samples = store.samples(eveningBefore, minOf(now + 1, dayEnd + WORKOUT_OVERRUN_MS))
        val forDay = samples.filter { it.timeMs < dayEnd }
        // Without data there is nothing to say about the day, so leave no row.
        if (forDay.isEmpty()) return

        val history = store.daily(date.minusDays(HISTORY_DAYS), date.minusDays(1)).first().forUsual(rests())
        val profile = store.profile().first()
        val logged = workoutLog?.loggedWorkouts(eveningBefore, dayEnd + WORKOUT_OVERRUN_MS)?.first().orEmpty()
            // Someone forgot to stop it. Left in, it would hide every workout found since.
            .filterNot { it.endMs == null && now - it.startMs > LONGEST_RUNNING_MS }
        val metrics = engine.daily(
            DayInput(
                date, zone, forDay, history, profile, minOf(now, dayEnd),
                signals = listOfNotNull(phoneStateAt(eveningBefore)) + signals(eveningBefore, minOf(now + 1, dayEnd)),
                correction = corrections?.sleepCorrections(date, date)?.first()?.firstOrNull(),
                logged = logged,
            ),
        )
        val restingHr = metrics.restingHr ?: history.lastOrNull { it.restingHr != null }?.restingHr
        val workouts = engine.workouts(WorkoutInput(samples.filter { it.timeMs >= dayStart }, restingHr, profile, logged))
            .filter { it.startMs in dayStart until dayEnd }

        store.saveDaily(metrics)
        store.replaceWorkouts(dayStart, dayEnd, workouts)
    }

    private suspend fun signals(startMs: Long, endMs: Long): List<Measurement> =
        SIGNALS.flatMap { measurements.measurements(it, startMs, endMs).first() }.sortedBy { it.timeMs }

    /**
     * The phone's state is stored only when it changes, so the latest change before [timeMs] tells the state then.
     * Not after a long gap in the recording, which may hide another change.
     */
    private suspend fun phoneStateAt(timeMs: Long): Measurement? =
        measurements.measurements(MeasurementKind.PHONE_IN_USE, timeMs - PHONE_LOOK_BACK_MS, timeMs).first()
            .maxByOrNull { it.timeMs }
            ?.takeIf { last -> store.gaps(last.timeMs, timeMs).none { it.durationMs > PHONE_LONGEST_GAP_MS } }

    private fun LocalDate.startMs(zone: ZoneId) = atStartOfDay(zone).toInstant().toEpochMilli()

    private fun Long.dateIn(zone: ZoneId) = Instant.ofEpochMilli(this).atZone(zone).toLocalDate()

    private companion object {
        val EVENING: LocalTime = LocalTime.of(18, 0)
        val SIGNALS = listOf(MeasurementKind.ON_WRIST, MeasurementKind.PHONE_IN_USE)
        /** The screens use the same limit, and then ask when it ended. */
        const val LONGEST_RUNNING_MS = 4 * 60 * 60_000L
        const val PHONE_LOOK_BACK_MS = 12 * 60 * 60_000L
        /** The same limit as :metrics uses within the night. */
        const val PHONE_LONGEST_GAP_MS = 10 * 60_000L
        const val HISTORY_DAYS = 60L
        const val CATCH_UP_DAYS = 30L
        /** How far past midnight to look for the end of a workout that began before it. */
        const val WORKOUT_OVERRUN_MS = 6 * 3_600_000L
    }
}
