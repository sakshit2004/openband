package com.openband.app.ui

import com.openband.app.model.DailyMetrics
import com.openband.app.model.HeartSample
import com.openband.app.model.RecordingGap
import com.openband.app.model.SleepSession
import com.openband.app.model.SleepStage
import com.openband.app.model.StageSpan
import com.openband.app.model.UserProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FormatTest {
    private val hour = 60 * MINUTE

    @Test fun `durations round to minutes and carry into hours`() {
        assertEquals("18 min", duration(18 * MINUTE))
        assertEquals("1h 00m", duration(hour - 1))
        assertEquals("7h 05m", duration(7 * hour + 5 * MINUTE))
    }

    @Test fun `missing values are a dash, never zero`() {
        assertEquals(NONE, whole(null))
        assertEquals(NONE, decimal(null))
        assertEquals("0.0", decimal(0.0))
    }

    @Test fun `a chart breaks where nothing was recorded`() {
        val samples = listOf(0L, 1L, 2L, 7L, 8L).map { HeartSample(it, 60 + it.toInt()) }
        val runs = heartRuns(samples, 0, 10, 10)
        assertEquals(listOf(3, 2), runs.map { it.size })
        assertEquals(67f, runs[1][0].bpm)
        assertTrue(heartRuns(emptyList(), 0, 10, 10).isEmpty())
        assertTrue(heartRuns(samples, 5, 5, 10).isEmpty())
    }

    @Test fun `only the overlap of a gap counts as missing`() {
        val gaps = listOf(RecordingGap(0, 10), RecordingGap(90, 200), RecordingGap(300, 400))
        assertEquals(15L, missingMs(gaps, 5, 100))
    }

    @Test fun `a night without stages gets no lanes and one with only sleep gets two`() {
        val none = SleepSession(0, hour, confidence = 0.3)
        assertTrue(lanesFor(none).isEmpty())
        assertEquals(listOf("Awake", "Asleep"), lanesFor(none.copy(stages = listOf(StageSpan(0, hour, SleepStage.ASLEEP)))).map { it.name })
        assertEquals(4, lanesFor(none.copy(stages = listOf(StageSpan(0, hour, SleepStage.REM)))).size)
    }

    @Test fun `a series keeps a slot for every day`() {
        val rows = listOf(DailyMetrics(demoToday.minusDays(3), strain = 5.0, coverage = 1.0), DailyMetrics(demoToday, coverage = 1.0))
        assertEquals(listOf(5.0, null, null, null), series(rows, demoToday, 4) { it.strain })
    }

    @Test fun `empty scores say what is needed`() {
        assertEquals("Needs your birth year", strainReason(UserProfile(), 3))
        assertEquals("Needs one night", strainReason(UserProfile(maxHr = 190), 0))
        assertEquals("2 of 7 nights", recoveryReason(2))
    }

    @Test fun `profile numbers are checked and blank means not given`() {
        assertEquals(null, field(" ", 1.0..2.0).getOrThrow())
        assertEquals(1.5, field("1,5", 1.0..2.0).getOrThrow())
        assertFalse(field("3", 1.0..2.0).isSuccess)
        assertFalse(field("abc", 1.0..2.0).isSuccess)
    }

    @Test fun `the headline names a partly missing night`() {
        val night = SleepSession(0, 8 * hour, listOf(StageSpan(0, 8 * hour, SleepStage.ASLEEP)), 0.5)
        fun day(gaps: List<RecordingGap>) = DayData(demoToday, true, 0, 10 * hour, DailyMetrics(demoToday, sleep = night, coverage = 0.8), emptyList(), gaps, emptyList())
        assertEquals("You slept 8h 00m.", headline(day(emptyList()), emptyList(), demoZone).title)
        val partial = headline(day(listOf(RecordingGap(2 * hour, 4 * hour))), emptyList(), demoZone)
        assertEquals("Part of last night is missing.", partial.title)
        assertEquals("The band was not connected from 02:00 to 04:00. Recovery is not scored.", partial.detail)
    }
}
