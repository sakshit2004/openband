package com.openband.app

import com.openband.app.model.LoggedWorkout
import com.openband.app.model.WorkoutLogStore
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class RescoringWorkoutLogTest {
    private val zone = ZoneId.of("America/Denver")
    private val monday = LocalDate.of(2026, 3, 9)
    private fun at(date: LocalDate, hour: Int) = date.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    private val stored = mutableMapOf<Long, LoggedWorkout>()
    private val inner = object : WorkoutLogStore {
        override suspend fun saveLoggedWorkout(workout: LoggedWorkout): Long {
            val id = if (workout.id == 0L) stored.size + 1L else workout.id
            stored[id] = workout.copy(id = id)
            return id
        }
        override suspend fun deleteLoggedWorkout(id: Long) { stored.remove(id) }
        override fun loggedWorkouts(startMs: Long, endMs: Long) = flowOf(stored.values.toList())
        override fun runningWorkout() = flowOf(stored.values.firstOrNull { it.endMs == null })
    }
    private val rescored = mutableListOf<LocalDate>()
    private val log = RescoringWorkoutLog(inner, { zone }) { rescored += it }

    @Test fun `a running workout is scored once it ends`() = runBlocking {
        val id = log.saveLoggedWorkout(LoggedWorkout(at(monday, 9), null))
        assertEquals(emptyList<LocalDate>(), rescored)
        log.saveLoggedWorkout(LoggedWorkout(at(monday, 9), at(monday, 10), id = id))
        assertEquals(listOf(monday), rescored)
    }

    @Test fun `moving a workout to a later day also rescores the day it left`() = runBlocking {
        val id = log.saveLoggedWorkout(LoggedWorkout(at(monday, 9), at(monday, 10)))
        rescored.clear()
        val tuesday = monday.plusDays(1)
        log.saveLoggedWorkout(LoggedWorkout(at(tuesday, 9), at(tuesday, 10), id = id))
        assertEquals(listOf(monday), rescored)
    }

    @Test fun `deleting rescores its day, except for one that was still running`() = runBlocking {
        val done = log.saveLoggedWorkout(LoggedWorkout(at(monday, 9), at(monday, 10)))
        val running = log.saveLoggedWorkout(LoggedWorkout(at(monday, 12), null))
        rescored.clear()
        log.deleteLoggedWorkout(running)
        assertEquals(emptyList<LocalDate>(), rescored)
        log.deleteLoggedWorkout(done)
        assertEquals(listOf(monday), rescored)
    }
}
