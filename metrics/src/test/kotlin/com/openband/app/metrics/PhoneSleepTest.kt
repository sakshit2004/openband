package com.openband.app.metrics

import com.openband.app.metrics.Synthetic.at
import com.openband.app.metrics.Synthetic.date
import com.openband.app.metrics.Synthetic.without
import com.openband.app.metrics.Synthetic.zone
import com.openband.app.model.DailyMetrics
import com.openband.app.model.DayInput
import com.openband.app.model.Measurement
import com.openband.app.model.MeasurementKind
import com.openband.app.model.SleepCorrection
import com.openband.app.model.SleepSession
import com.openband.app.model.SleepStage
import com.openband.app.model.StageSpan
import com.openband.app.model.UserProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PhoneSleepTest {
    private val h = 60 * MINUTE

    /** An evening calm enough to count as part of the sleep, sleep from 3 h to 11 h, then up. */
    private val calmEvening = Synthetic.rate(0, 3 * h, 65) + Synthetic.rate(3 * h, 11 * h, 55) + Synthetic.rate(11 * h, 13 * h, 82)

    private fun detect(vararg phone: PhoneUse) = assertNotNull(SleepModel().detect(calmEvening, 54.0, phone.toList()))

    private fun assertTime(expected: Long, actual: Long) = assertEquals(expected.toDouble(), actual.toDouble(), 20.0 * MINUTE)

    @Test fun `sleep starts after the last phone use of the evening`() {
        assertTime(3 * h, detect(PhoneUse(h, h + 10 * MINUTE), PhoneUse(2 * h + 30 * MINUTE, 3 * h)).startMs)
    }

    @Test fun `phone use while still calm ends the sleep`() {
        assertTime(10 * h, detect(PhoneUse(2 * h, 3 * h), PhoneUse(10 * h, 10 * h + 50 * MINUTE)).endMs)
    }

    @Test fun `a glance at the phone at night is time awake, not the end`() {
        val glance = PhoneUse(7 * h, 7 * h + 6 * MINUTE)
        val sleep = detect(PhoneUse(2 * h, 3 * h), glance)
        assertTime(3 * h, sleep.startMs)
        assertTime(11 * h, sleep.endMs)
        assertTrue(sleep.awake.any { it.startMs <= glance.startMs && it.endMs >= glance.endMs })
    }

    @Test fun `a check during a slow, long early night is a waking`() {
        // The first four hours never get deeply calm.
        val s = Synthetic.rate(0, 3 * h, 80) + Synthetic.rate(3 * h, 7 * h, 65) +
            Synthetic.rate(7 * h, 11 * h, 56) + Synthetic.rate(11 * h, 13 * h, 82)
        val sleep = assertNotNull(SleepModel().detect(s, 54.0, listOf(PhoneUse(2 * h, 3 * h), PhoneUse(7 * h, 7 * h + 3 * MINUTE))))
        assertTime(3 * h, sleep.startMs)
        assertTime(11 * h, sleep.endMs)
    }

    @Test fun `a check during a calm evening does not pull the evening into the night`() {
        // Phone at 1 h and briefly at 2 h 50; the evening between them is calm but not deeply.
        assertTime(3 * h, detect(PhoneUse(h, h + 3 * MINUTE), PhoneUse(2 * h + 50 * MINUTE, 3 * h)).startMs)
    }

    @Test fun `falling asleep with the screen on keeps the night`() {
        for (off in listOf(4 * h + 30 * MINUTE, 11 * h, 13 * h)) {
            val sleep = detect(PhoneUse(2 * h + 30 * MINUTE, off))
            assertTime(3 * h, sleep.startMs)
            assertTime(11 * h, sleep.endMs)
        }
    }

    @Test fun `phone use all night long never removes the night`() {
        val busy = (0 until 26).map { PhoneUse(it * 30 * MINUTE, it * 30 * MINUTE + 5 * MINUTE) }
        assertNotNull(SleepModel().detect(calmEvening, 54.0, busy))
    }

    @Test fun `known bedtime earns more confidence`() {
        val guessed = assertNotNull(SleepModel().detect(calmEvening, 54.0))
        assertTrue(detect(PhoneUse(2 * h, 3 * h)).confidence > guessed.confidence)
    }

    private fun phone(timeMs: Long, on: Boolean) =
        Measurement(timeMs, MeasurementKind.PHONE_IN_USE, if (on) 1.0 else 0.0, "phone")

    @Test fun `phone signals become uses, and a hole hides the end of one`() {
        val s = Synthetic.rate(0, 10 * h, 60).without(4 * h, 6 * h)
        val uses = PhoneUse.from(
            listOf(phone(0, false), phone(h, true), phone(2 * h, false), phone(3 * h, true), phone(6 * h, true), phone(7 * h, false), phone(9 * h, true)),
            s,
        )
        assertEquals(listOf(h to 2 * h, 3 * h to 4 * h - 1000, 6 * h to 7 * h, 9 * h to 10 * h - 1000), uses.map { it.startMs to it.endMs })
        assertEquals(emptyList(), PhoneUse.from(listOf(phone(0, false)), s))
    }

    private val input = DayInput(
        date, zone, Synthetic.day(), Synthetic.history(14), UserProfile(maxHr = 190), at(date, 20),
    )

    private val evening = at(date.minusDays(1), 18)

    /** What version 1 gave for [input]. Nights without phone data must keep exactly this. */
    private fun assertAsBefore(signals: List<Measurement>) {
        val d = HeartMetricsEngine().daily(input.copy(signals = signals))
        val sleep = SleepSession(at(date.minusDays(1), 23), at(date, 7), confidence = 0.6162492683796298)
        assertEquals(sleep.copy(stages = listOf(StageSpan(sleep.startMs, sleep.endMs, SleepStage.ASLEEP))), d.sleep)
        val expected = listOf(94.6322, 54.0, 49.70227344025735, 25.816419448423773)
        listOf(d.sleepScore, d.restingHr, d.hrvMs, d.recovery).zip(expected).forEach { (a, b) -> assertEquals(b, a!!, 1e-9) }
    }

    @Test fun `a night without phone data is scored as before`() = assertAsBefore(emptyList())

    @Test fun `phone data that starts after waking changes nothing`() =
        assertAsBefore(listOf(phone(at(date, 14), false), phone(at(date, 15), true), phone(at(date, 16), false)))

    @Test fun `phone data that starts during the night changes nothing`() =
        assertAsBefore(listOf(phone(at(date, 1), true), phone(at(date, 1, 30), false)))

    @Test fun `phone data that starts during the evening before is used`() {
        val bed = at(date.minusDays(1), 23, 30)
        val signals = listOf(phone(at(date.minusDays(1), 21), false), phone(bed - 20 * MINUTE, true), phone(bed, false))
        assertTrue(HeartMetricsEngine().daily(input.copy(signals = signals)).sleep!!.startMs in bed..bed + 20 * MINUTE)
    }

    @Test fun `a phone put down before the evening covers a night that a calm evening runs into`() {
        val eve = date.minusDays(1)
        val calm = Synthetic.rate(at(eve, 18), at(eve, 20), 80) + Synthetic.rate(at(eve, 20), at(eve, 23), 62) +
            input.samples.filter { it.timeMs >= at(eve, 23) }
        val later = listOf(phone(at(eve, 21), true), phone(at(eve, 23), false))
        fun start(signals: List<Measurement>) =
            HeartMetricsEngine().daily(input.copy(samples = calm, signals = signals)).sleep!!.startMs
        assertTime(at(eve, 20), start(later))
        assertTime(at(eve, 23), start(listOf(phone(at(eve, 17, 30), false)) + later))
    }

    @Test fun `two hours on the phone before bed are not sleep`() {
        val s = Synthetic.rate(0, h, 80) + Synthetic.rate(h, 3 * h, 63) + Synthetic.rate(3 * h, 11 * h, 55) + Synthetic.rate(11 * h, 13 * h, 82)
        assertTime(3 * h, assertNotNull(SleepModel().detect(s, 54.0, listOf(PhoneUse(h, 3 * h)))).startMs)
    }

    @Test fun `phone signals reach the day`() {
        val bed = at(date.minusDays(1), 23, 50)
        val d = HeartMetricsEngine().daily(input.copy(signals = listOf(phone(evening, false), phone(bed - 20 * MINUTE, true), phone(bed, false))))
        assertTrue(d.sleep!!.startMs in bed..bed + 20 * MINUTE)
    }

    @Test fun `a correction wins and is kept exactly`() {
        val c = SleepCorrection(date, at(date, 1), at(date, 6))
        val d = HeartMetricsEngine().daily(input.copy(correction = c))
        assertEquals(c.startMs to c.endMs, d.sleep!!.startMs to d.sleep!!.endMs)
        assertNotNull(d.recovery)
        assertEquals(c.endMs - c.startMs, d.sleep!!.stages.sumOf { it.durationMs })
        assertTrue(d.sleep!!.stages.all { it.stage == SleepStage.ASLEEP || it.stage == SleepStage.AWAKE })
    }

    @Test fun `a corrected night without recording has times but no scores`() {
        val c = SleepCorrection(date, at(date, 1), at(date, 6))
        val d = HeartMetricsEngine().daily(input.copy(samples = input.samples.without(c.startMs, c.endMs), correction = c))
        assertEquals(c.startMs, d.sleep!!.startMs)
        assertNull(d.sleep!!.asleepMs)
        assertNull(d.sleepScore)
        assertNull(d.hrvMs)
        assertNull(d.recovery)
    }

    // A hole in the recording

    private val bed = at(date.minusDays(1), 22, 50)
    private val untouched = listOf(phone(evening, true), phone(bed, false), phone(at(date, 7, 5), true), phone(at(date, 8), false))

    private fun withHole(from: Long, minutes: Int, signals: List<Measurement> = untouched) =
        HeartMetricsEngine().daily(input.copy(samples = input.samples.without(from, from + minutes * MINUTE), signals = signals))

    @Test fun `a hole in a calm night is unknown and doesn't cut it`() {
        for (minutes in listOf(50, 90, 170)) for (from in listOf(at(date, 0), at(date, 2), at(date, 3, 30))) {
            val d = withHole(from, minutes)
            val sleep = d.sleep!!
            assertTime(at(date.minusDays(1), 23), sleep.startMs)
            assertTime(at(date, 7), sleep.endMs)
            assertEquals(minutes.toDouble(), (sleep.inBedMs - sleep.asleepMs!!) / 60_000.0, 2.0)
            assertTrue(sleep.stages.none { it.startMs < from + (minutes - 1) * MINUTE && it.endMs > from + MINUTE }, "$sleep")
            assertNotNull(d.recovery)
        }
    }

    @Test fun `a hole in the first night, without a usual heart rate, is unknown too`() {
        val s = input.samples.without(at(date, 2), at(date, 3, 30))
        val sleep = HeartMetricsEngine().daily(input.copy(samples = s, history = emptyList(), signals = untouched)).sleep!!
        assertTime(at(date.minusDays(1), 23), sleep.startMs)
        assertTime(at(date, 7), sleep.endMs)
    }

    @Test fun `a short hole changes nothing`() {
        val sleep = withHole(at(date, 2), 30).sleep!!
        assertEquals(sleep.inBedMs, sleep.stages.sumOf { it.durationMs })
        assertTime(at(date.minusDays(1), 23), sleep.startMs)
    }

    @Test fun `a hole without phone data still cuts the night as before`() {
        val late = listOf(phone(at(date, 1), false), phone(at(date, 7, 5), true))
        for (signals in listOf(emptyList(), late)) assertTime(at(date, 3, 30), withHole(at(date, 2), 90, signals).sleep!!.startMs)
    }

    @Test fun `sides are not joined when the person was up or the phone may have been in use`() {
        val from = at(date, 2)
        val inUse = untouched.take(2) + listOf(phone(from - 2 * MINUTE, true), phone(from + 90 * MINUTE, false)) + untouched.drop(2)
        assertTime(at(date, 3, 30), withHole(from, 90, inUse).sleep!!.startMs)
        val longUse = untouched.take(2) + listOf(phone(from + 10 * MINUTE, true), phone(from + 80 * MINUTE, false)) + untouched.drop(2)
        assertTime(at(date, 3, 30), withHole(from, 90, longUse).sleep!!.startMs)
        val up = (input.samples.without(from - 30 * MINUTE, from + 90 * MINUTE) + Synthetic.rate(from - 30 * MINUTE, from, 80)).sortedBy { it.timeMs }
        assertTime(at(date, 3, 30), HeartMetricsEngine().daily(input.copy(samples = up, signals = untouched)).sleep!!.startMs)
        assertTime(at(date, 5, 10), withHole(at(date, 1), 250).sleep?.startMs ?: at(date, 5, 10))
    }

    @Test fun `charging the band before bed doesn't join the evening to the night`() {
        val eve = date.minusDays(1)
        val s = Synthetic.rate(at(eve, 18), at(eve, 20), 78) + Synthetic.rate(at(eve, 20), at(eve, 22), 60) +
            input.samples.filter { it.timeMs >= at(eve, 23) }
        val signals = listOf(phone(evening, false), phone(at(eve, 22, 40), true), phone(at(eve, 22, 55), false))
        assertTime(at(eve, 23), HeartMetricsEngine().daily(input.copy(samples = s, signals = signals)).sleep!!.startMs)
    }

    @Test fun `a quiet morning after a hole is not part of the night`() {
        val s = input.samples.filter { it.timeMs < at(date, 7) } + Synthetic.rate(at(date, 8, 30), at(date, 11), 69) + Synthetic.rate(at(date, 11), at(date, 20), 78)
        val d = HeartMetricsEngine().daily(input.copy(samples = s, signals = listOf(phone(evening, true), phone(bed, false))))
        assertTime(at(date, 7), d.sleep!!.endMs)
    }

    @Test fun `an evening before a hole is not part of the night`() {
        val eve = date.minusDays(1)
        val s = Synthetic.rate(at(eve, 18), at(eve, 21), 64) + input.samples.filter { it.timeMs >= at(eve, 23) }
        val d = HeartMetricsEngine().daily(input.copy(samples = s, signals = listOf(phone(evening - h, false))))
        assertTime(at(eve, 23), d.sleep!!.startMs)
    }

    @Test fun `sleep need doesn't take a hole for lost sleep`() {
        val whole = HeartMetricsEngine().daily(input.copy(signals = untouched))
        val before = whole.copy(date = date.minusDays(1))
        fun need(last: DailyMetrics) = HeartMetricsEngine().sleepNeed(listOf(before, last), date, UserProfile(), zone)
        assertNotNull(need(whole).debtMin)
        assertNull(need(withHole(at(date, 2), 90)).debtMin)
    }
}
