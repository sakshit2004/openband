package com.openband.app.ai

import com.openband.app.metrics.HeartMetricsEngine
import com.openband.app.model.*
import kotlin.test.*
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest

/** What a model may say, and what the assistant tells it. */
class TalkingTest {
    private val facts = listOf(
        "a sleep duration of 5 h 12 min last night, 2 h 24 min below your usual 7 h 36 min",
        "a bedtime of 03:17 last night, 2 h 40 min later than your usual 00:38",
        "a resting heart rate of 59 bpm last night, 6 bpm above your usual 53 bpm",
        "a recovery of 54% last night, within your usual range around 58%",
        "a strain of 14.3 yesterday, 4.1 above your usual 10.3",
    ).mapIndexed { i, t -> Fact("$i", t, Fact.Shape.PHRASE) }
    private fun said(text: String, theirs: String = "") = ReplyGuard.check(text, facts, theirs).text
    private fun refused(text: String, theirs: String = "") = assertNotNull(ReplyGuard.check(text, facts, theirs).problem, text)

    @Test fun `figures may be rounded the way people talk`() {
        for (t in listOf("You got about 5 hours.", "Just over five hours of sleep, ouch.", "That's nearly two and a half hours less than usual.", "You went to bed a bit after 3.", "You were up until around 3 am.",
            "Yesterday was about 14 on strain.", "Your heart ran 6 bpm higher than usual.", "Bed at 03:17 is late.", "Maybe a 20 minute walk?", "Put your phone away an hour before bed.")) assertEquals(t, said(t))
        assertEquals("You slept about 5 hours.", said("You slept 5 hours."))
        assertEquals("You dropped off around 3 am.", said("You dropped off at 3 am."))
        assertEquals("Three beers at 10 pm, okay.", said("Three beers at 10 pm, okay.", "three beers at 22:00"))
    }

    @Test fun `figures that don't fit are refused`() {
        for (t in listOf("You got about 6 hours.", "Not even 5 hours of sleep.", "You slept eight hours.", "You went to bed around 2.", "You fell asleep around 3 pm.", "Your resting heart rate was 48 bpm.",
            "You slept 30 minutes less than usual.", "About 2.5 hours more than usual.", "Your heart ran 6 bpm lower than usual.", "You should get 9 hours.", "Your strain was 14.")) refused(t)
    }

    @Test fun `likely is fine, proven is not`() {
        assertNotNull(said("The beers probably caused some of that.")); assertNotNull(said("Alcohol often leads to lighter sleep."))
        refused("The beers caused that."); refused("You're tired because of the wine.")
        assertNotNull(said("I can't tell you if it's insomnia, but a doctor can.", "do I have insomnia")); refused("This is insomnia.", "do I have insomnia"); refused("It could be sleep apnea.")
    }

    @Test fun `figures about people in general stand apart`() {
        assertNotNull(said("Most adults do well on 7 to 9 hours.")); refused("Most people need 9 hours and you slept 8 hours.")
    }

    @Test fun `normal is not called low, and nothing is claimed as saved`() {
        refused("Your recovery is low at 54%."); assertNotNull(said("Your recovery is normal at 54%."))
        refused("Got it, I've saved that."); refused("I'll remind you at 03:17.")
        assertEquals("Rough night, take it easy.", said("Rough night \u2014 take it easy."))
    }

    private fun TestScope.person(store: FakeStore, model: LanguageModel) = Person(scope = backgroundScope) { c, s -> OpenBandAssistant(store, store, store, c, model, s, { ZONE }, { at("2030-03-10T16:00") }, HeartMetricsEngine()) }
    private fun item(topic: String, quote: String, start: String? = null, half: String = "unclear", end: String? = null, amount: String? = null) =
        """{"topic":"$topic","quote":"$quote","start":${start?.let { "\"$it\"" }},"start_half":"$half","end":${end?.let { "\"$it\"" }},"end_half":"$half","amount":${amount?.let { "\"$it\"" }},"time_unclear":false,"day":"today","days_ago":0}"""
    private fun reading(vararg items: String) = """{"answers":[],"corrects":false,"calculations":[],"items":[${items.joinToString(",")}]}"""
    /** Reads with [read] and says [say]. */
    private fun model(read: () -> String, say: String) = FakeModel(true) { system, _ -> if ("Sort the new message" in system) read() else say }

    @Test fun `a whole day is laid beside what was measured at each time`() = runTest {
        val m = model({ reading(item("stress", "presentation at 10:30", "10:30", "am", amount = "4"), item("note", "calm afternoon"), item("meal", "lunch at 12:30", "12:30", "pm"), item("workout", "gym from 1 to 2", "1", "pm", "2")) }, "Quite a day.")
        val r = person(ModelComparison().made(), m).send("presentation at 10:30 so nervous like 4, lunch at 12:30, gym from 1 to 2 and a calm afternoon")
        assertEquals("Quite a day.", r.text); assertEquals(4, r.drafts.size)
        val sent = m.sent.last()
        assertContains(sent, "In the 45 min from 10:30 today the heart rate averaged"); assertContains(sent, "above your middle waking heart rate")
        assertContains(sent, "nothing they said is about that time")
        assertContains(sent, "The band saw no clear exercise then")
        assertContains(sent, "a sleep duration of 5 h 12 min last night")
        assertEquals(2, r.evidence.size); assertTrue(r.evidence.none { "hey" in it }, "${r.evidence}")
    }

    @Test fun `a feeling is never asked about, an unclear drink once`() = runTest {
        var read = reading(item("energy", "kinda tired"), item("alcohol", "drinks at 9", "9", "am"))
        val store = FakeStore(); val a = person(store, model({ read }, "How many was that?"))
        assertTrue(a.send("kinda tired, drinks at 9").asking)
        assertEquals(JournalKind.NOTE, store.journal.single().kind)
        read = reading(item("note", "met Alex"))
        assertFalse(a.send("anyway I met Alex").asking)
        assertEquals(listOf("kinda tired", "drinks at 9", "met Alex"), store.journal.map { it.note })
    }

    @Test fun `open questions are asked together and can be left out together`() = runTest {
        val store = FakeStore()
        val a = person(store, model({ reading(item("meal", "had a burrito"), item("alcohol", "drinks at 9", "9", "am"), item("meal", "lunch at 1", "1", "pm")) }, "When was the burrito, and how many drinks?"))
        val r = a.send("had a burrito, drinks at 9, lunch at 1")
        assertEquals(listOf("Leave those out"), r.choices); assertEquals("lunch", store.journal.single().note)
        assertFalse(a.send("Leave those out").asking); assertEquals(1, store.journal.size)
    }

    @Test fun `a coffee someone always has the same is asked about only twice`() = runTest {
        val store = FakeStore(); val a = person(store, FakeModel())
        for (day in listOf("08", "09")) store.journal += JournalEntry(at("2030-03-${day}T09:00"), JournalKind.CAFFEINE, 120.0, "coffee at 9", day.toLong())
        val r = a.send("coffee at 8 am")
        assertFalse(r.asking); assertEquals(120.0, (r.drafts.single() as Draft.Journal).entry.value); assertContains(r.text, "like the last times")
        a.startOver(); assertTrue(a.send("two coffees at 8 am").asking); a.startOver(); assertTrue(a.send("tea at 8 am").asking)
        a.startOver(); assertEquals(100.0, (a.send("a regular coffee at 8 am").drafts.single() as Draft.Journal).entry.value)
    }

    @Test fun `small talk gets a reply`() = runTest {
        assertEquals("Hey! How's the day going?", person(FakeStore(), model({ reading() }, "Hey! How's the day going?")).send("hi").text)
    }
}
