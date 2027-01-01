package com.openband.app

import com.openband.app.model.Measurement
import com.openband.app.model.MeasurementStore
import com.openband.app.model.StepsAccess
import java.io.IOException
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.TimeZone
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HealthConnectStepsTest {
    private class Store : MeasurementStore {
        val kept = mutableListOf<Measurement>()
        override suspend fun addMeasurements(measurements: List<Measurement>) { kept += measurements }
        override fun measurements(kind: String, startMs: Long, endMs: Long): Flow<List<Measurement>> = error("Not used")
    }
    private class Source : StepSource {
        var allowed = StepsAccess.ALLOWED
        var fails = false
        var empty = false
        val asked = mutableListOf<Instant>()
        override suspend fun access() = allowed
        override suspend fun hourly(from: Instant, to: Instant): Map<Instant, Long> {
            asked += from
            if (fails) throw IOException("busy")
            if (empty) return emptyMap()
            return if (from < to) mapOf(from to 120L) else error("Asked for time that hasn't come")
        }
    }

    private var now = Instant.parse("2026-03-10T10:20:00Z")
    private val store = Store()
    private val source = Source()
    private val zone = TimeZone.getDefault()
    private val steps = HealthConnectSteps(RuntimeEnvironment.getApplication(), store, source) { now }

    @After fun restoreZone() = TimeZone.setDefault(zone)

    @Test fun `reads a month once, then the last days, in whole local hours`() = runBlocking {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"))
        steps.refresh(); steps.refresh()
        assertEquals(listOf("2026-02-08T09:30:00Z", "2026-03-08T09:30:00Z").map(Instant::parse), source.asked)
        assertEquals(Measurement(source.asked[0].toEpochMilli(), "steps", 120.0, "phone"), store.kept[0])
    }

    @Test fun `reads nothing without permission`() = runBlocking {
        source.allowed = StepsAccess.NEEDS_PERMISSION
        steps.refresh()
        assertEquals(StepsAccess.NEEDS_PERMISSION, steps.access.value)
        assertEquals(emptyList<Instant>(), source.asked)
    }

    @Test fun `without Health Connect, or without any steps, nothing is stored as zero`() = runBlocking {
        source.allowed = StepsAccess.NOT_AVAILABLE
        steps.refresh()
        assertEquals(StepsAccess.NOT_AVAILABLE, steps.access.value)
        source.allowed = StepsAccess.ALLOWED
        source.empty = true
        steps.refresh()
        assertEquals(StepsAccess.ALLOWED, steps.access.value)
        assertEquals(emptyList<Measurement>(), store.kept)
    }

    @Test fun `tries the whole month again after a failure and after a restore`() = runBlocking {
        source.fails = true; steps.refresh()
        source.fails = false; steps.refresh()
        steps.replacing { }
        steps.refresh()
        assertEquals(1, source.asked.distinct().size)
        assertEquals(3, source.asked.size)
    }

    @Test fun `deleted steps don't come back`() = runBlocking {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        steps.refresh()
        steps.deleting { store.kept.clear() }
        steps.refresh()
        assertEquals(emptyList<Measurement>(), store.kept)
        now = now.plus(3, ChronoUnit.HOURS)
        steps.refresh()
        assertEquals(Instant.parse("2026-03-10T11:00:00Z"), Instant.ofEpochMilli(store.kept.single().timeMs))
    }
}
