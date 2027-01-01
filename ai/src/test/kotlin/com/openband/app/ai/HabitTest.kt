package com.openband.app.ai

import com.openband.app.metrics.HeartMetricsEngine
import com.openband.app.model.*
import java.time.LocalDate
import java.util.Random
import kotlin.test.*
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest

class HabitTest {
    private val today = LocalDate.parse("2030-03-10")
    private val now = at("2030-03-10T16:00")
    private val store = FakeStore()
    private val measured = FakeMeasurements()
    private val plans = FakePlans("Stretching", "No phone in bed")
    private fun TestScope.person(model: LanguageModel = FakeModel(), store: FakeStore = this@HabitTest.store) =
        Person(scope = backgroundScope) { c, s -> OpenBandAssistant(store, store, store, c, model, s, { ZONE }, { now }, HeartMetricsEngine(), measured, plans = plans) }
    private val AssistantReply.amounts get() = drafts.map { (it as Draft.Measured).measurement.value }

    @Test fun `water from everyday words`() = runTest {
        val a = person()
        assertEquals(listOf(500.0), a.send("drank two glasses of water").also { assertContains(it.text, "a glass as 250 ml") }.amounts); a.startOver()
        assertEquals(listOf(750.0), a.send("had 750 ml of water at 2 pm").amounts); a.startOver()
        assertEquals(listOf(1500.0), a.send("drank 1.5 litres of water today").amounts); a.startOver()
        val r = a.send("drank a bottle of water"); assertTrue(r.asking); assertContains(r.text, "How much water")
        assertEquals(listOf(500.0), a.send("500 ml").amounts)
    }

    @Test fun `two glasses at the same time both count, and undo takes back only those`() = runTest {
        val a = person()
        measured.addMeasurements(listOf(Measurement(now, MeasurementKind.WATER_ML, 200.0, "person")))
        a.send("drank a glass of water"); assertTrue(measured.all.value.size == 1); a.send("yes")
        assertEquals(450.0, measured.all.value.sumOf { it.value })
        assertContains(a.send("undo that").text, "taken that back"); assertEquals(listOf(200.0), measured.all.value.map { it.value })
    }

    @Test fun `weight goes to the profile only when it is the newest, and back again`() = runTest {
        store.person.value = UserProfile(weightKg = 75.0)
        val a = person()
        assertEquals(listOf(72.5), a.send("weighed 72.5 kg this morning").amounts); a.send("yes")
        assertEquals(72.5, store.person.value.weightKg); a.send("undo that")
        assertEquals(75.0, store.person.value.weightKg); assertTrue(measured.all.value.isEmpty())
        a.startOver()
        val r = a.send("I weighed 160"); assertEquals(listOf("160 kg", "160 lb", "Leave it out"), r.choices)
        assertEquals(listOf(72.6), a.send("160 lb").amounts); a.startOver()
        measured.addMeasurements(listOf(Measurement(now - 1000, MeasurementKind.WEIGHT_KG, 74.0, "person")))
        a.send("weighed 80 kg yesterday at 8 am"); a.send("yes"); assertEquals(75.0, store.person.value.weightKg)
    }

    @Test fun `a habit is ticked off, or not, and undone`() = runTest {
        val a = person()
        plans.answerHabit(1, today, false)
        val d = a.send("did my stretching").drafts.filterIsInstance<Draft.HabitDone>().single()
        assertEquals("Stretching", d.habit.name); assertEquals(HabitAnswer(1, today, true), d.answer)
        a.send("yes"); assertEquals(true, plans.answers.value.single().done)
        a.send("undo that"); assertEquals(false, plans.answers.value.single().done)
        a.startOver()
        assertEquals(HabitAnswer(1, today.minusDays(1), false), a.send("yesterday I skipped stretching").drafts.filterIsInstance<Draft.HabitDone>().single().answer)
    }

    @Test fun `a model can point only at habits that exist`() = runTest {
        fun item(id: Int) = """{"answers":[],"corrects":false,"calculations":[],"items":[{"topic":"habit","quote":"left my phone outside","start":null,"end":null,"amount":null,"time_unclear":false,"day":"last_night","days_ago":0,"habit":$id,"habit_done":true}]}"""
        var id = 2
        val a = person(FakeModel(true) { system, _ -> if ("Sort the new message" in system) item(id) else "Nice one." })
        assertEquals(HabitAnswer(2, today.minusDays(1), true), (a.send("left my phone outside").drafts.single() as Draft.HabitDone).answer)
        a.startOver(); id = 9
        assertEquals(JournalKind.NOTE, (a.send("left my phone outside").drafts.single() as Draft.Journal).entry.kind)
    }

    @Test fun `goals and habits of the week`() = runTest {
        plans.goals.value = listOf(Goal(GoalKind.HABIT, 1.0, 3, 0, 1, 1), Goal(GoalKind.SLEEP_MIN, 420.0, 5, 0, id = 2))
        plans.answerHabit(1, today, true); plans.answerHabit(1, today.minusDays(2), true); plans.answerHabit(2, today, true)
        val r = person(store = ModelComparison().made()).send("how are my goals going?")
        assertContains(r.text, "\"Stretching\" on 3 days a week: reached on 2 days so far"); assertContains(r.text, "\"No phone in bed\": yes on 1 day so far")
        assertContains(r.text, "7 h of sleep on 5 days a week")
    }

    @Test fun `no strain target during a break, and left out days are not usual`() = runTest {
        plans.rests.value = listOf(RestPeriod(today.minusDays(3), null, leaveOutOfUsual = true))
        assertContains(person(store = ModelComparison().made()).send("what is my strain target?").text, "taking a break")
        fun day(back: Long, hr: Double) = DailyMetrics(today.minusDays(back), restingHr = hr, coverage = 0.9)
        val h = History.of((0L..20).map { day(it, if (it in 1..12) 70.0 else 52.0) }, emptyList(), emptyList(), today, ZONE, Own(rests = listOf(RestPeriod(today.minusDays(12), today.minusDays(1), true))))
        assertContains(FactBuilder(h).compare(Series.RESTING_HR)!!.text, "52 bpm"); assertFalse("70" in FactBuilder(h).compare(Series.RESTING_HR)!!.text)
    }

    /** Made up: [effect] ms more HRV after a yes. */
    private fun input(seed: Long, effect: Double): InsightInput {
        val r = Random(seed); val answers = (0L..119).map { HabitAnswer(1, today.minusDays(it), r.nextInt(2) == 0) }
        val yes = answers.filter { it.done }.map { it.date }.toSet()
        val days = (0L..119).map { back -> val d = today.minusDays(back)
            night(d.toString(), "${d}T00:00", "${d}T08:00").copy(restingHr = 53 + r.nextGaussian() * 2, hrvMs = 80 + r.nextGaussian() * 9 + if (d.minusDays(1) in yes) effect else 0.0) }
        return InsightInput(days.first(), days.drop(1).reversed(), emptyList(), emptyList(), UserProfile(), now, ZONE, listOf(Habit("Stretching", 0, id = 1)), answers)
    }

    @Test fun `what a habit goes with`() = runTest {
        val i = PersonalInsights().insights(input(3, 12.0)).single { "Stretching" in it.title }
        assertEquals("Stretching and your HRV", i.title); assertContains(i.body, "After days you answered yes to \"Stretching\", your HRV averaged"); assertContains(i.body, "after a no")
        assertContains(i.body, "does not prove")
        val found = (1L..40).count { s -> PersonalInsights().insights(input(100 + s, 0.0)).any { "Stretching" in it.title } }
        assertTrue(found <= 6, "$found of 40 without any effect")
    }
}
