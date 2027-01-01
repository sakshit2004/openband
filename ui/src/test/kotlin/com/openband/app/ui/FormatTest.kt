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

    @Test fun `a touched chart tells the value, the time and what is missing`() {
        val utc = java.time.ZoneId.of("UTC")
        val samples = listOf(0L to 60, 1L to 64, 7L to 70).map { (m, bpm) -> HeartSample(m * MINUTE, bpm) }
        val byMinute = HeartLine(0, 10 * MINUTE, 10, samples)
        assertEquals(Reading("60 bpm", "00:00"), heartReading(byMinute, 0, utc))
        assertEquals(Reading("Not recorded", "00:05"), heartReading(byMinute, 5, utc))
        assertEquals(Reading("70 bpm", "00:07"), heartReading(byMinute, 7, utc))
        val wide = HeartLine(0, 10 * MINUTE, 5, samples)
        assertEquals(Reading("62 bpm", "Average, 00:00 to 00:02"), heartReading(wide, 0, utc))
        assertEquals(Reading("Not recorded", "00:08 to 00:10"), heartReading(wide, 4, utc))
        // Every slot of a long day keeps its own value.
        val day = HeartLine(0, 24 * hour, 200, List(1440) { HeartSample(it * MINUTE, 50 + it / 60) })
        assertTrue((0 until 200).all { day.bpm(it) != null })

        val night = SleepSession(0, 60 * MINUTE, confidence = 0.5, stages = listOf(StageSpan(0, 20 * MINUTE, SleepStage.AWAKE), StageSpan(20 * MINUTE, 60 * MINUTE, SleepStage.ASLEEP)))
        fun at(minute: Long) = nightReading(night, lanesFor(night), listOf(RecordingGap(30 * MINUTE, 35 * MINUTE)), minute * MINUTE, utc)
        assertEquals(Reading("Awake", "00:10, in a stretch of 20 min"), at(10))
        assertEquals(Reading("Asleep", "00:20, in a stretch of 40 min"), at(20))
        assertEquals(Reading("Not recorded", "00:32"), at(32))
        assertEquals("Asleep", at(60).value)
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

    @Test fun `a hole at the edge of a night counts only with calm readings on its other side`() {
        fun beats(from: Long, to: Long, bpm: Int) = (from until to step MINUTE).map { HeartSample(it, bpm) }
        val before = SleepSession(4 * hour, 8 * hour, listOf(StageSpan(4 * hour, 8 * hour, SleepStage.ASLEEP)), 0.5)
        val hole = RecordingGap(2 * hour, 4 * hour - 5 * MINUTE)
        val asleep = beats(4 * hour, 8 * hour, 52)
        assertEquals(listOf(hole), holesAround(before, listOf(hole), beats(0, 2 * hour, 54) + asleep))
        assertEquals("Awake before the band came off", emptyList<RecordingGap>(), holesAround(before, listOf(hole), beats(0, 2 * hour, 68) + asleep))
        assertEquals("Put on at bedtime", emptyList<RecordingGap>(), holesAround(before, listOf(hole), asleep))
        assertEquals("Too short", emptyList<RecordingGap>(), holesAround(before, listOf(RecordingGap(4 * hour - 20 * MINUTE, 4 * hour)), beats(0, 4 * hour - 20 * MINUTE, 54) + asleep))
        val after = RecordingGap(8 * hour, 9 * hour)
        assertEquals(listOf(after), holesAround(before, listOf(after), asleep + beats(9 * hour, 10 * hour, 53)))
        assertEquals("Up in between", emptyList<RecordingGap>(), holesAround(before, listOf(after), asleep + beats(9 * hour, 10 * hour, 75)))

        val worn = RecordingGap(8 * hour, 23 * hour)
        assertEquals("The next night, with a band worn only at night", emptyList<RecordingGap>(), holesAround(before, listOf(worn), asleep + beats(23 * hour, 24 * hour, 52)))

        val day = DayData(demoToday, true, 0, 10 * hour, DailyMetrics(demoToday, sleep = before, coverage = 0.8), emptyList(), listOf(hole), emptyList(), holesAround = listOf(hole))
        val line = headline(day, emptyList(), demoZone)
        assertEquals("Part of last night is missing.", line.title)
        assertEquals("The band was not connected from 02:00 to 03:55. Recovery is not scored.", line.detail)
    }

    @Test fun `the figures of a day are averages over minutes`() {
        assertEquals(null, heartDay(emptyList()))
        val samples = listOf(HeartSample(0, 60), HeartSample(1_000, 200), HeartSample(MINUTE, 50), HeartSample(MINUTE + 1_000, 52), HeartSample(5 * MINUTE, 90))
        assertEquals(HeartDay(51, MINUTE, 130, 0, 90), heartDay(samples))
    }
}
