package com.openband.app.ai

import com.openband.app.model.*
import java.time.LocalDate
import java.util.Random
import kotlin.test.*
import kotlinx.coroutines.test.runTest

class PatternTest {
    private val today = LocalDate.parse("2030-03-10")

    private fun days(n: Int, r: Random, effect: Double, drift: Double = 0.0): List<Day> {
        var hr = 0.0; var strain = 0.0; var bed = 0.0; var before = 0.0
        return (n downTo 0).map { back ->
            val d = today.minusDays(back.toLong())
            strain = 0.5 * strain + r.nextGaussian(); bed = 0.4 * bed + r.nextGaussian()
            hr = 0.6 * hr + r.nextGaussian()
            val weekend = if (d.dayOfWeek.value > 5) 1.5 else 0.0
            val day = Day(d, mapOf("strain" to 10 + 3 * strain - weekend, "resting_hr" to 52 + 2 * hr + effect * before + weekend + drift * back,
                "hrv" to 80 + 8 * r.nextGaussian() + weekend, "bedtime" to 780 + 40 * bed + 20 * weekend, "sleep" to 440 + 40 * r.nextGaussian() + 20 * weekend,
                "journal:alcohol" to (if (r.nextDouble() < 0.3) 2.0 else 0.0), "journal:caffeine" to 100.0 + 50 * r.nextInt(3)), 0.9)
            before = strain
            day
        }
    }

    @Test fun `finds a planted link and seldom finds one in noise`() {
        val found = (1..40).count { seed -> PatternFinder(History(days(300, Random(seed.toLong()), 1.5), today)).findAll()
            .any { it.verdict == Verdict.LINKED && it.pair.cause == Series.STRAIN && it.pair.effect == Series.RESTING_HR } }
        val runs = 150
        val falsely = (1..runs).count { seed -> PatternFinder(History(days(300, Random(1000L + seed), 0.0), today)).findAll().any { it.verdict == Verdict.LINKED } }
        println("planted found $found/40, false $falsely/$runs")
        assertTrue(found >= 34); assertTrue(falsely <= runs / 10)
    }

    @Test fun `one long run of yes with a drift is not a link`() {
        val r = Random(5)
        val list = days(200, r, 0.0, drift = 0.05).mapIndexed { i, d -> d.copy(values = d.values + ("journal:alcohol" to if (i < 100) 1.0 else 0.0)) }
        val alcohol = Series.of(JournalKind.ALCOHOL)!!
        assertNotEquals(Verdict.LINKED, PatternFinder(History(list, today)).evaluate(PatternFinder.pair(alcohol, Series.RESTING_HR)).verdict)
    }

    @Test fun `few days and formula links say so`() {
        val f = PatternFinder(History(days(15, Random(1), 0.0), today))
        assertEquals(Verdict.TOO_FEW_DAYS, f.evaluate(PatternFinder.pair(Series.BEDTIME, Series.SLEEP)).verdict)
        assertEquals(Verdict.LINKED_BY_FORMULA, f.evaluate(PatternFinder.pair(Series.HRV, Series.RECOVERY)).verdict)
    }

    @Test fun `two odd nights are pointed out, one is not`() = runTest {
        fun daily(back: Long, odd: Boolean) = DailyMetrics(today.minusDays(back), restingHr = (if (odd) 63.0 else 52.0) + back % 2, hrvMs = (if (odd) 45.0 else 80.0) + back % 3, coverage = 0.9)
        suspend fun run(oddNights: Int) = PersonalInsights().insights(InsightInput(daily(0, true), (29L downTo 1).map { daily(it, it < oddNights) }, emptyList(), emptyList(), UserProfile(), at("2030-03-10T12:00"), ZONE))
        assertEquals("Two unusual nights in a row", run(2).single().title)
        assertTrue(run(1).isEmpty())
    }

    @Test fun `guard refuses other figures, wrong directions, causes and diagnoses`() {
        val f = listOf(Fact("a", "a sleep duration of 5 h 12 min last night, 2 h 24 min below your usual 7 h 36 min", Fact.Shape.PHRASE),
            Fact("b", "a resting heart rate of 59 bpm last night, 6 bpm above your usual 53 bpm", Fact.Shape.PHRASE), Fact("c", "a strain of 14.3 yesterday", Fact.Shape.PHRASE))
        for (bad in listOf("You slept 4 h.", "You slept 5 h 24 min.", "Your heart rate was 59 ms.", "It was 61 bpm.", "About two hours less.", "You slept 2 h 24 min more than usual.",
            "It was 6 bpm lower.", "The strain of 14.3 led to this.", "It sounds like insomnia.", "", "You slept 5½ h.")) assertNull(ReplyGuard.check(bad, f).text, bad)
        for (good in listOf("You slept 5 hours 12 minutes, 2 h 24 min less than your usual 7 h 36 min.", "At 59 bpm your resting heart rate was 6 bpm higher than usual.", "Yesterday's strain was 14.3, so go easy for a day or two."))
            assertEquals(good, ReplyGuard.check(good, f).text, ReplyGuard.check(good, f).problem)
        assertEquals(listOf(f[2]), ReplyGuard.check("Your strain was 14.3.", f).used)
    }

    @Test fun `early signs need a real difference and give way when there are too few days`() = runTest {
        fun run(drinkDays: Int, effect: Double): List<Insight> {
            val journal = (1L..16).map { b ->
                val drank = b <= drinkDays
                JournalEntry(at("${today.minusDays(b)}T20:00"), if (drank) JournalKind.ALCOHOL else JournalKind.MEAL, if (drank) 2.0 else 1.0, "x", b)
            }
            val daily = (0L..16).map { b -> DailyMetrics(today.minusDays(b), restingHr = 52.0 + b % 2 + if (b < drinkDays) effect else 0.0, coverage = 0.9) }
            return kotlinx.coroutines.runBlocking { PersonalInsights().insights(InsightInput(daily[0], daily.drop(1).reversed(), emptyList(), journal, UserProfile(), at("2030-03-10T12:00"), ZONE)) }
        }
        val found = run(5, 6.0).single { it.id.startsWith("early") }
        assertTrue("On the 5 nights after you logged alcohol, your resting heart rate averaged 58 bpm, against 53 bpm on 11 other nights." in found.body, found.body)
        assertEquals(InsightConfidence.LOW, found.confidence)
        assertTrue(run(5, 0.5).none { it.id.startsWith("early") }); assertTrue(run(3, 6.0).none { it.id.startsWith("early") })
    }
}
