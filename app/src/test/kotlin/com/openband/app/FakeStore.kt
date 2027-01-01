package com.openband.app

import com.openband.app.model.*
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** Keeps in memory only what these tests need. */
internal class FakeStore(val all: List<HeartSample>) : SampleStore {
    val saved = mutableMapOf<LocalDate, DailyMetrics>()
    val workouts = mutableMapOf<Long, List<Workout>>()
    override suspend fun samples(startMs: Long, endMs: Long) = all.filter { it.timeMs in startMs until endMs }
    override suspend fun saveDaily(metrics: DailyMetrics) { saved[metrics.date] = metrics }
    override fun daily(from: LocalDate, to: LocalDate) = flowOf(saved.values.filter { it.date in from..to })
    override suspend fun replaceWorkouts(startMs: Long, endMs: Long, workouts: List<Workout>) { this.workouts[startMs] = workouts }
    override fun profile() = flowOf(UserProfile())
    override suspend fun addSamples(samples: List<HeartSample>) = TODO()
    override fun latestSample(): Flow<HeartSample?> = TODO()
    override suspend fun gaps(startMs: Long, endMs: Long) =
        (listOf(startMs) + all.map { it.timeMs }.filter { it in startMs until endMs } + endMs).zipWithNext(::RecordingGap)
    override suspend fun addJournalEntry(entry: JournalEntry): Long = TODO()
    override suspend fun deleteJournalEntry(id: Long) = TODO()
    override fun journal(startMs: Long, endMs: Long): Flow<List<JournalEntry>> = TODO()
    override fun workouts(startMs: Long, endMs: Long): Flow<List<Workout>> = TODO()
    override suspend fun saveProfile(profile: UserProfile) = TODO()
    override suspend fun deleteEverything() = TODO()
}

internal class FakeMeasurements(private val all: List<Measurement> = emptyList()) : MeasurementStore {
    override suspend fun addMeasurements(measurements: List<Measurement>) = TODO()
    override fun measurements(kind: String, startMs: Long, endMs: Long) =
        flowOf(all.filter { it.kind == kind && it.timeMs in startMs until endMs })
}
