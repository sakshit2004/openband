package com.openband.app.ui

import com.openband.app.model.DailyMetrics
import com.openband.app.model.HealthValue
import com.openband.app.model.HeartZones
import com.openband.app.model.LoggedWorkout
import com.openband.app.model.SleepCorrection
import com.openband.app.model.SleepSession
import com.openband.app.model.Workout
import java.time.LocalTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NewScreensTextTest {
    private fun resting(value: Double?, usual: ClosedFloatingPointRange<Double>? = 52.0..57.0) = VitalReading(HealthValue.RESTING_HR, value, usual, 3, 7)

    @Test fun `a value is compared as it is shown`() {
        assertEquals(0, resting(57.4).side)
        assertEquals(1, resting(57.6).side)
        assertEquals("1 above your usual range of 52 to 57.", vitalNote(resting(57.6), true))
        assertEquals("0.3 below your usual range of 13.9 to 15.2.", vitalNote(VitalReading(HealthValue.BREATHING, 13.6, 13.9..15.2, 9, 7), true))
    }

    @Test fun `missing values and ranges say why`() {
        assertEquals("Not measured, because no night was recorded.", vitalNote(resting(null), false))
        assertEquals("Not enough nights yet to know what is usual for you. 3 of 7 so far.", vitalNote(resting(55.0, null), true))
        assertNull(resting(55.0, null).side)
        assertEquals("Nothing was measured last night.", healthHeadline(listOf(resting(null))))
        assertEquals("What could be compared is in your usual range.", healthHeadline(listOf(resting(55.0), resting(null))))
    }

    @Test fun `zones start at their limits`() {
        val limits = HeartZones(listOf(93, 112, 130, 149, 167), 186, false)
        assertEquals("112 to 129 bpm", limits.text(2))
        assertEquals("167 bpm and up", limits.text(5))
    }

    @Test fun `edited times can cross midnight but not reach the future`() {
        val start = demoToday.minusDays(1).atTime(23, 30).atZone(demoZone).toInstant().toEpochMilli()
        assertEquals(60 * MINUTE, editedRange(start, LocalTime.of(23, 30), LocalTime.of(0, 30), demoNow, demoZone)!!.let { it.last - it.first })
        assertNull(editedRange(demoNow, LocalTime.of(17, 0), LocalTime.of(17, 41), demoNow, demoZone))
        assertNull(editedRange(start, LocalTime.of(9, 0), LocalTime.of(9, 0), demoNow, demoZone))
    }

    @Test fun `the last copy is dated`() {
        assertEquals("No copy made yet", lastCopyText(null, demoNow, demoZone))
        assertEquals("Last copy yesterday at 17:40", lastCopyText(demoNow - 24 * 60 * MINUTE, demoNow, demoZone))
    }

    @Test fun `the log wins over older results`() {
        val found = Workout(100, 200, 140, 170, 8.0)
        assertEquals(listOf(found), workoutItems(listOf(found), null).map { it.result })
        assertEquals(emptyList<WorkoutItem>(), workoutItems(listOf(found), listOf(LoggedWorkout(100, 200, dismissed = true, id = 1))))
        assertEquals(emptyList<WorkoutItem>(), workoutItems(listOf(found), listOf(LoggedWorkout(150, null, id = 1))))
        val scored = found.copy(loggedId = 1)
        assertEquals(scored, workoutItems(listOf(scored), listOf(LoggedWorkout(100, 200, "Yoga", id = 1))).single().result)
        assertNull("Old numbers for new times", workoutItems(listOf(scored), listOf(LoggedWorkout(100, 180, id = 1))).single().result)
        assertEquals(emptyList<WorkoutItem>(), workoutItems(listOf(scored), emptyList()))
    }

    @Test fun `a workout moved elsewhere does not come back at its old time`() = runBlocking {
        val log = DemoLog()
        val item = WorkoutItem(100, 200, null, null, Workout(100, 200, 140, 170, 8.0))
        log.change(item, "Yoga", 150, 250)
        assertEquals(1, log.all.value.size)
        val moved = DemoLog().apply { change(item, "Yoga", 300, 400) }
        assertEquals(listOf(false, true), moved.all.value.map { it.dismissed })
    }

    @Test fun `a very good night raises no question`() {
        fun night(resting: Double, hrv: Double, breathing: Double) = listOf(
            resting(resting),
            VitalReading(HealthValue.HRV, hrv, 39.0..58.0, 9, 7),
            VitalReading(HealthValue.BREATHING, breathing, 13.9..15.2, 9, 7),
        )
        assertFalse(looksUnusual(night(48.0, 70.0, 13.0)))
        assertFalse("One alone is chance", looksUnusual(night(62.0, 48.0, 14.0)))
        assertTrue(looksUnusual(night(62.0, 31.0, 14.0)))
        assertTrue(looksUnusual(night(55.0, 31.0, 16.0)))
    }

    @Test fun `a forgotten workout neither hides later days nor closes them off`() = runBlocking {
        val hour = 60 * MINUTE
        val forgotten = LoggedWorkout(0, null, "Running", id = 1)
        val later = Workout(30 * hour, 31 * hour, 140, 170, 8.0)
        assertEquals(1, workoutItems(listOf(later), listOf(forgotten)).size)
        val item = WorkoutItem(0, 50 * hour, "Running", forgotten, null)
        val ended = DemoLog(forgotten).apply { change(item, "Running", 0, hour) }
        assertEquals(listOf(forgotten.copy(endMs = hour)), ended.all.value)
        val deleted = DemoLog(forgotten)
        val undo = deleted.dismiss(item)
        assertEquals(emptyList<LoggedWorkout>(), deleted.all.value)
        undo()
        assertEquals(listOf(forgotten), deleted.all.value)
    }

    @Test fun `a corrected night ends on its own day`() {
        fun night(asleep: LocalTime, awake: LocalTime) = correctedNight(demoToday, asleep, awake, demoNow, demoZone)?.let { it.endMs - it.startMs }
        val hour = 60 * MINUTE
        assertEquals(8 * hour, night(LocalTime.of(23, 0), LocalTime.of(7, 0)))
        assertEquals("After midnight", 6 * hour, night(LocalTime.of(1, 0), LocalTime.of(7, 0)))
        assertNull("Too early the evening before", night(LocalTime.of(17, 59), LocalTime.of(7, 0)))
        assertNull("Not over yet", night(LocalTime.of(23, 0), LocalTime.of(17, 41)))
    }

    @Test fun `a correction shows at once, without the old scores`() {
        val old = SleepSession(0, 100, confidence = 0.6)
        val scored = DailyMetrics(demoToday, recovery = 71.0, sleep = old, sleepScore = 84.0, coverage = 1.0)
        val day = DayData(demoToday, true, 0, 1000, scored, emptyList(), emptyList(), emptyList(), SleepCorrection(demoToday, 10, 200))
        assertEquals(10L to 200L, day.night!!.let { it.startMs to it.endMs })
        assertNull(day.sleepScore)
        assertNull(day.recovery)
        val again = day.copy(metrics = scored.copy(sleep = SleepSession(10, 200, confidence = 1.0)))
        assertFalse(again.unscored)
        assertEquals(84.0, again.sleepScore)
    }

    @Test fun `a confirmation holds only for the times that were confirmed`() {
        val night = SleepSession(1_000, 5_000, confidence = 0.6)
        val yes = confirmation(night, true)
        assertEquals(5_000L to 4_000.0, yes.timeMs to yes.value)
        assertTrue(isConfirmed(night, listOf(yes)))
        assertFalse("Taken back", isConfirmed(night, listOf(confirmation(night, false))))
        assertFalse("Found differently since", isConfirmed(night.copy(startMs = 2_000), listOf(yes)))
    }

    @Test fun `a day's name stands above its messages`() {
        val rows = chatRows(demoChat, demoZone)
        assertEquals(ChatRowItem.Message(demoChat.last()), rows.first())
        assertEquals(ChatRowItem.Day(demoToday.minusDays(2)), rows.last())
        assertEquals(3, rows.count { it is ChatRowItem.Day })
        assertEquals(listOf("Today", "Yesterday", "Mon 16 Mar"), rows.filterIsInstance<ChatRowItem.Day>().map { dayName(it.date, demoToday) })
    }

    @Test fun `drafts show what would be stored`() {
        assertEquals(
            listOf(
                DraftText("Food", "Two eggs on toast", "About 340 kcal, 18 g protein. An estimate\n08:30 today"),
                DraftText("Water", "500 ml", "09:00 today, \"a bottle of water\""),
                DraftText("Strength training", "12:00 to 12:50", "Bench press, 3 x 8 at 60 kg\nPull-up, 10, 8\ntoday"),
            ),
            demoTold.take(3).map { draftText(it, demoNow, demoZone) },
        )
        val shown = demoDrafts.map { draftText(it, demoNow, demoZone) }
        assertEquals(DraftText("Sleep", "01:00 to 09:00", "Night to Wed 18 Mar. Replaces 23:38 to 07:08, which the app has now."), shown[0])
        assertEquals(DraftText("Energy", "2 of 5", "17:40 today, \"tired\""), shown[1])
        assertEquals(DraftText("Meal", "had breakfast", "11:00 today"), shown[2])
        assertEquals(DraftText("Run", "18:00 to 18:45", "yesterday"), shown[3])
    }

    @Test fun `unmeasured time is kept apart from the zones`() {
        assertEquals(ZoneTime(listOf(1, 2, 3, 0, 0), 4, 10), zoneTime(listOf(1, 2, 3, 0, 0), 10, 20))
        assertNull(zoneTime(null, 10, 20))
    }

    @Test fun `time runs like a clock`() {
        assertEquals(listOf("0:09", "23:41", "1:30:21"), listOf(9_000L, 1_421_000L, 5_421_000L).map(::elapsed))
    }

    @Test fun `the first screen aims only for a range, and shows what was measured first`() {
        assertEquals("Aim for 11 to 14", strainNote(com.openband.app.model.StrainTarget(11.2, 13.8)))
        assertEquals("Out of 21", strainNote(com.openband.app.model.StrainTarget(0.0, 0.0)))
        assertEquals("Out of 21", strainNote(null))
        assertEquals("Aim for about 11", strainNote(com.openband.app.model.StrainTarget(10.8, 11.3)))
        val cells = List(8) { Tile("$it", if (it % 2 == 0) NONE else "1", "") {} }
        assertEquals(listOf("1", "3", "5", "7", "0", "2"), glanceCells(cells).map { it.title })
    }
}
