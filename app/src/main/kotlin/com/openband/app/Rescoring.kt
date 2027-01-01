package com.openband.app

import com.openband.app.model.LoggedWorkout
import com.openband.app.model.SleepCorrection
import com.openband.app.model.SleepCorrectionStore
import com.openband.app.model.WorkoutLogStore
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.first

/** Calls [rescoreFrom] with the first day whose scores a change in the [log] affects. */
class RescoringWorkoutLog(
    private val log: WorkoutLogStore,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val rescoreFrom: (LocalDate) -> Unit,
) : WorkoutLogStore by log {
    override suspend fun saveLoggedWorkout(workout: LoggedWorkout): Long {
        val before = stored(workout.id)
        return log.saveLoggedWorkout(workout).also { rescore(before, workout) }
    }

    override suspend fun deleteLoggedWorkout(id: Long) {
        val before = stored(id)
        log.deleteLoggedWorkout(id)
        rescore(before)
    }

    /** An edit can move a workout to another day, so the old time counts too. */
    private suspend fun stored(id: Long) =
        if (id == 0L) null else log.loggedWorkouts(0, Long.MAX_VALUE).first().firstOrNull { it.id == id }

    /** A workout that is still running has no strain yet. */
    private fun rescore(vararg changed: LoggedWorkout?) {
        val start = changed.filterNotNull().filter { it.endMs != null }.minOfOrNull { it.startMs } ?: return
        rescoreFrom(Instant.ofEpochMilli(start).atZone(zone()).toLocalDate())
    }
}

/** Calls [rescoreFrom] with the day of every correction that is saved or taken back. */
class RescoringSleepCorrections(
    private val corrections: SleepCorrectionStore,
    private val rescoreFrom: (LocalDate) -> Unit,
) : SleepCorrectionStore by corrections {
    override suspend fun saveSleepCorrection(correction: SleepCorrection) {
        corrections.saveSleepCorrection(correction)
        rescoreFrom(correction.date)
    }

    override suspend fun deleteSleepCorrection(date: LocalDate) {
        corrections.deleteSleepCorrection(date)
        rescoreFrom(date)
    }
}
