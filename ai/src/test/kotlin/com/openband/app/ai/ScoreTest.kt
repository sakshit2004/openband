package com.openband.app.ai

import com.openband.app.metrics.HeartMetricsEngine
import com.openband.app.model.*
import java.time.LocalDate
import kotlin.test.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest

class ScoreTest {
    private val now = at("2030-03-10T16:00")
    private class Steps(val list: List<Measurement>) : MeasurementStore {
        override suspend fun addMeasurements(measurements: List<Measurement>) = TODO()
        override suspend fun deleteMeasurement(measurement: Measurement) = TODO()
        override fun measurements(kind: String, startMs: Long, endMs: Long) = flowOf(list.filter { it.kind == kind && it.timeMs in startMs until endMs })
    }
    private fun TestScope.person(store: FakeStore, steps: List<Measurement> = emptyList(), nowMs: Long = now, model: LanguageModel = FakeModel()) =
        Person(scope = backgroundScope) { c, s -> OpenBandAssistant(store, store, store, c, model, s, { ZONE }, { nowMs }, HeartMetricsEngine(), Steps(steps)) }

    @Test fun `sleep need with a bedtime`() = runTest {
        val r = person(ModelComparison().made()).send("how much sleep do I need tonight?")
        assertTrue(Regex("You need about \\d+ h( \\d+ min)? of sleep tonight").containsMatchIn(r.text), r.text)
        assertContains(r.text, "carried over from last night"); assertContains(r.text, "be in bed by")
    }

    @Test fun `just after midnight, tonight is the same night`() = runTest {
        val days = FakeStore(ModelComparison().made().days.filter { it.date < LocalDate.parse("2030-03-10") })
        val r = person(days, nowMs = at("2030-03-10T00:20")).send("when should I go to bed?")
        assertContains(r.text, "of sleep tonight"); assertContains(r.text, "usual wake time")
    }

    @Test fun `every score says what is missing on the first day`() = runTest {
        for (q in listOf("how much sleep do I need?", "should I train today?", "what is my training load?", "am I getting fitter?", "how are my weekends?", "stress today?", "energy left?", "how many steps?", "what did whoop say?")) {
            val r = person(FakeStore()).send(q)
            assertFalse(r.text.isEmpty()); assertFalse("null" in r.text || "NaN" in r.text, r.text); assertFalse("Something went wrong" in r.text, "$q: ${r.text}")
        }
    }

    @Test fun `scores from two months`() = runTest {
        val store = ModelComparison().made()
        val a = person(store, listOf(Measurement(at("2030-03-10T09:00"), MeasurementKind.STEPS, 1200.0, "phone"), Measurement(at("2030-03-10T10:00"), MeasurementKind.STEPS, 800.0, "phone")))
        assertContains(a.send("how many steps today?").text, "2000 steps so far today")
        a.send("can I train hard, what is my strain target?").text.let { assertContains(it, "strain target for today is"); assertContains(it, "sleep duration of 5 h 12 min") }
        assertContains(a.send("what is my training load?").text, "over the last 28")
        assertContains(a.send("am I getting fitter?").text, "resting heart rate")
        assertContains(a.send("how do my weekends compare?").text, "On weekdays you are usually asleep around")
    }

    @Test fun `a model can ask for scores`() = runTest {
        val plan = """{"answers":[],"corrects":false,"items":[],"calculations":[{"op":"score","series":"sleep_need","with":null,"days":1,"ago":0}]}"""
        val model = FakeModel(true) { system, user -> if ("Sort the new message" in system) plan else Regex("You need [^.]*").find(user)!!.value + "." }
        assertContains(person(ModelComparison().made(), model = model).send("bed when").text, "of sleep tonight")
    }
}
