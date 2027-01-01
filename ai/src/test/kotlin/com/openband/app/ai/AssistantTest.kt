package com.openband.app.ai

import com.openband.app.model.*
import java.time.LocalDate
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class AssistantTest {
    private val now = at("2030-03-10T14:00")
    private fun TestScope.assistant(store: FakeStore = FakeStore(), model: LanguageModel = FakeModel(), chat: FakeChat = FakeChat(), nowMs: () -> Long = { now }) =
        Person(chat, backgroundScope) { c, scope -> OpenBandAssistant(store, store, store, c, model, scope, { ZONE }, nowMs) }
    private val AssistantReply.sleep get() = drafts.filterIsInstance<Draft.Sleep>().single().correction
    private fun AssistantReply.entry(kind: JournalKind) = drafts.filterIsInstance<Draft.Journal>().single { it.entry.kind == kind }.entry
    private val AssistantReply.workout get() = drafts.filterIsInstance<Draft.Exercise>().single().workout

    @Test fun `a rough message asks what is unclear and guesses nothing`() = runTest {
        val store = FakeStore()
        val a = assistant(store)
        var r = a.send("I slept around 2 am and wokeup 8am, sleepy, had breakfast, at around 9, ")
        assertTrue(r.asking); assertContains(r.text, "energy")
        r = a.send("2")
        assertContains(r.text, "around 9"); assertContains(r.text, "breakfast")
        r = a.send("yes")
        assertFalse(r.asking, r.text)
        assertEquals(SleepCorrection(LocalDate.parse("2030-03-10"), at("2030-03-10T02:00"), at("2030-03-10T08:00")), r.sleep)
        assertEquals(2.0, r.entry(JournalKind.ENERGY).value)
        assertEquals(at("2030-03-10T09:00"), r.entry(JournalKind.MEAL).timeMs)
        assertEquals(3, r.drafts.size)
        assertTrue(store.journal.isEmpty() && store.corrections.isEmpty(), "nothing is stored before save")
        assertTrue(a.assistant.save(a.last().id))
        assertEquals(2, store.journal.size); assertEquals(1, store.corrections.size)
        assertTrue(a.assistant.undo(a.last().id))
        assertTrue(store.journal.isEmpty() && store.corrections.isEmpty())
    }

    @Test fun `no to an unclear time asks when it was`() = runTest {
        val a = assistant()
        assertContains(a.send("had breakfast, at around 11").text, "Was around 11")
        val r = a.send("no")
        assertTrue(r.asking); assertContains(r.text, "About when")
        assertEquals(at("2030-03-10T10:15"), a.send("10:15").entry(JournalKind.MEAL).timeMs)
    }

    @Test fun `close times keep the recorded night`() = runTest {
        val r = assistant(FakeStore(listOf(night("2030-03-10", "2030-03-10T01:20", "2030-03-10T08:50")))).send("slept from 1 to 9")
        assertFalse(r.asking); assertTrue(r.drafts.isEmpty()); assertContains(r.text, "01:20 to 08:50")
    }

    @Test fun `different times are asked about`() = runTest {
        val store = FakeStore(listOf(night("2030-03-10", "2030-03-09T23:30", "2030-03-10T07:00")))
        val a = assistant(store)
        val r = a.send("slept 1am woke up 9am")
        assertTrue(r.asking); assertEquals(3, r.choices.size)
        assertEquals(at("2030-03-10T01:00"), a.send(r.choices[0]).sleep.startMs)
        a.startOver(); a.send("slept 1am woke up 9am")
        assertTrue(a.send("the app is right").drafts.isEmpty())
    }

    @Test fun `half a night is completed by asking`() = runTest {
        val a = assistant()
        assertContains(a.send("woke up at 7:30").text, "When did you fall asleep")
        val s = a.send("11 pm").sleep
        assertEquals(at("2030-03-09T23:00") to at("2030-03-10T07:30"), s.startMs to s.endMs)
    }

    @Test fun `yesterday's sleep asks which night`() = runTest {
        val a = assistant()
        val r = a.send("yesterday I slept from 1 am to 8 am")
        assertContains(r.text, "Which night")
        assertEquals(LocalDate.parse("2030-03-09"), a.send(r.choices[1]).sleep.date)
    }

    @Test fun `workouts`() = runTest {
        val seen = Workout(at("2030-03-10T12:05"), at("2030-03-10T12:50"), 140, 165, 9.0)
        val a = assistant(FakeStore(exercise = listOf(seen)))
        val r = a.send("went for a run")
        assertContains(r.text, "12:05 to 12:50")
        a.send(r.choices[0]).workout.let { assertEquals(LoggedWorkout(seen.startMs, seen.endMs, "Run"), it) }
        a.startOver()
        a.send("gym from 10 to 11:30").workout.let { assertEquals(at("2030-03-10T10:00") to at("2030-03-10T11:30"), it.startMs to it.endMs) }
        a.startOver()
        assertEquals(at("2030-03-10T09:30"), a.send("ran for 30 min at 9am").workout.endMs)
    }

    @Test fun `amounts`() = runTest {
        val a = assistant()
        a.send("2 beers last night at 9pm").entry(JournalKind.ALCOHOL).let { assertEquals(2.0, it.value); assertEquals(at("2030-03-09T21:00"), it.timeMs) }
        a.startOver()
        val r = a.send("had a coffee at 8 am"); assertContains(r.text, "caffeine")
        assertEquals(100.0, a.send("100 mg").entry(JournalKind.CAFFEINE).value)
        a.startOver()
        assertEquals(0.0, a.send("no alcohol today").entry(JournalKind.ALCOHOL).value)
        a.startOver()
        assertEquals(4.0, a.send("focus was 4").entry(JournalKind.FOCUS).value)
    }

    @Test fun `event without a time is asked, just now works`() = runTest {
        val a = assistant()
        assertTrue(a.send("ate lunch").asking)
        assertEquals(now, a.send("Just now").entry(JournalKind.MEAL).timeMs)
    }

    @Test fun `time in the future is not stored`() = runTest {
        val a = assistant()
        assertContains(a.send("had dinner at 8 pm").text, "still to come")
        assertEquals(at("2030-03-09T20:00"), a.send("yesterday 8 pm").entry(JournalKind.MEAL).timeMs)
    }

    @Test fun `after midnight dinner was the evening before`() = runTest {
        val r = assistant(nowMs = { at("2030-03-10T00:30") }).send("dinner at 8pm")
        assertEquals(at("2030-03-09T20:00"), r.entry(JournalKind.MEAL).timeMs)
    }

    @Test fun `eleven at night has two readings`() = runTest {
        val a = assistant(nowMs = { at("2030-03-10T23:30") })
        val r = a.send("ate a snack at 11")
        assertTrue(r.asking); assertEquals(listOf("11:00", "23:00", "Leave it out"), r.choices)
        assertEquals(at("2030-03-10T23:00"), a.send("23:00").entry(JournalKind.MEAL).timeMs)
    }

    @Test fun `unknown text is kept as a note in the person's words`() = runTest {
        assertEquals("Met Alex about the flat", assistant().send("Met Alex about the flat").entry(JournalKind.NOTE).note)
    }

    @Test fun `leave it out, cancel and an unclear answer`() = runTest {
        val a = assistant()
        a.send("tired")
        assertContains(a.send("purple").text, "didn't get that")
        assertTrue(a.send("Leave it out").drafts.isEmpty())
        a.send("tired"); assertContains(a.send("never mind").text, "Nothing was saved")
        assertTrue(a.send("hello").drafts.isEmpty())
    }

    @Test fun `a failed save stores nothing`() = runTest {
        val store = FakeStore().apply { failWorkouts = true }
        val a = assistant(store)
        assertEquals(2, a.send("focus was 4, gym from 10 to 11").drafts.size)
        assertFalse(a.assistant.save(a.last().id))
        assertTrue(store.journal.isEmpty()); assertEquals(DraftState.OFFERED, a.last().drafts)
    }

    @Test fun `undo brings back an earlier correction`() = runTest {
        val store = FakeStore(); val a = assistant(store)
        val old = SleepCorrection(LocalDate.parse("2030-03-10"), at("2030-03-10T02:00"), at("2030-03-10T08:00"))
        store.corrections[old.date] = old
        a.send("slept 1am to 9am")
        a.send("yes, save it")
        assertNotEquals(old, store.corrections[old.date])
        a.assistant.undo(a.all()[1].id)
        assertEquals(old, store.corrections[old.date])
    }

    @Test fun `without a key nothing is sent and questions still work`() = runTest {
        val model = FakeModel(false)
        val days = (0L..20).map { DailyMetrics(LocalDate.parse("2030-03-10").minusDays(it), restingHr = if (it == 0L) 61.0 else 52.0, coverage = 0.9) }
        val r = assistant(FakeStore(days), model).send("how is my resting heart rate?")
        assertTrue(model.sent.isEmpty()); assertContains(r.text, "61 bpm"); assertContains(r.text, "9 bpm above your usual 52 bpm")
    }

    @Test fun `safety comes before the model`() = runTest {
        val model = FakeModel(true)
        assertContains(assistant(model = model).send("I have chest pain and can't breathe").text, "emergency")
        assertTrue(model.sent.isEmpty())
    }

    @Test fun `a model's invented time is asked about, not stored`() = runTest {
        val json = """{"corrects":false,"calculations":[],"items":[{"topic":"meal","quote":"brekkie","start":"8 am","end":null,"time_unclear":false,"day":"none"}]}"""
        val r = assistant(model = FakeModel(true) { _, _ -> json }).send("grabbed brekkie")
        assertTrue(r.asking); assertContains(r.text, "About when")
    }

    @Test fun `model reads rough wording`() = runTest {
        val json = """{"corrects":false,"calculations":[],"items":[
            {"topic":"sleep","quote":"crashed","start":"like 1ish","end":"9","time_unclear":false,"day":"none"},
            {"topic":"energy","quote":"feeling dead","start":null,"end":null,"time_unclear":false,"day":"none"}]}"""
        val a = assistant(model = FakeModel(true) { _, _ -> json })
        a.send("crashed like 1ish got out of it 9 feeling dead")
        assertEquals(at("2030-03-10T01:00"), a.send("1").sleep.startMs)
    }

    @Test fun `a correction replaces the entry and keeps its rating`() = runTest {
        var reply = """{"corrects":false,"calculations":[],"items":[{"topic":"meal","quote":"lunch at 1 pm","start":"1 pm","end":null,"time_unclear":false,"day":"none"}]}"""
        val a = assistant(model = FakeModel(true) { _, _ -> reply })
        a.send("lunch at 1 pm")
        reply = """{"corrects":true,"calculations":[],"items":[{"topic":"meal","quote":"lunch was at 12:30","start":"12:30","end":null,"time_unclear":false,"day":"none"}]}"""
        assertEquals(at("2030-03-10T12:30"), a.send("no wait lunch was at 12:30").entry(JournalKind.MEAL).timeMs)
    }

    @Test fun `model failure falls back and says why`() = runTest {
        val r = assistant(model = FakeModel(true) { _, _ -> throw ModelException(AssistantProblem.OFFLINE) }).send("slept 1am to 9am")
        assertEquals(AssistantProblem.OFFLINE, r.problem); assertEquals(1, r.drafts.size)
    }

    @Test fun `an answer with its own figure is refused`() = runTest {
        val days = (0L..20).map { DailyMetrics(LocalDate.parse("2030-03-10").minusDays(it), restingHr = 52.0, coverage = 0.9) }
        val plan = """{"corrects":false,"items":[],"calculations":[{"op":"latest","series":"resting_hr","with":null,"days":1,"ago":0}]}"""
        fun model(answer: String) = FakeModel(true) { system, _ -> if ("Sort the new message" in system) plan else answer }
        val bad = model("It was 48 bpm.")
        val r = assistant(FakeStore(days), bad).send("resting hr?")
        assertContains(r.text, "52 bpm"); assertFalse("48" in r.text); assertEquals(3, bad.sent.size)
        assertEquals("Yours was 52 bpm.", assistant(FakeStore(days), model("Yours was 52 bpm.")).send("resting hr?").text)
    }

    @Test fun `asking what was logged`() = runTest {
        val store = FakeStore(); val a = assistant(store)
        a.send("lunch at 1 pm"); a.send("yes")
        assertContains(a.send("what did I eat today?").text, "13:00 meal (lunch at 1 pm)")
    }

    @Test fun `common ways to give times`() = runTest {
        val a = assistant()
        a.send("took a nap from 1 to 2 pm").entry(JournalKind.NOTE).let { assertEquals(at("2030-03-10T13:00"), it.timeMs) }
        a.startOver()
        a.send("slept 11 to 7 am").sleep.let { assertEquals(at("2030-03-09T23:00") to at("2030-03-10T07:00"), it.startMs to it.endMs) }
        a.startOver()
        a.send("Went to bed at 11 pm but fell asleep around 1:30 a.m., got up at 8 a.m.").sleep.let { assertEquals(at("2030-03-10T01:30"), it.startMs) }
    }

    @Test fun `everything goes on after a restart`() = runTest {
        val store = FakeStore(); val chat = FakeChat()
        assistant(store, chat = chat).send("I slept around 2 am and wokeup 8am, sleepy, had breakfast, at around 9, ")
        assistant(store, chat = chat).send("2")
        val r = assistant(store, chat = chat).send("yes")
        assertEquals(3, r.drafts.size, r.text)
        val again = assistant(store, chat = chat)
        assertTrue(again.assistant.save(again.last().id)); assertEquals(2, store.journal.size)
        val later = assistant(store, chat = chat)
        assertEquals(DraftState.SAVED, later.last().drafts); assertEquals(6, later.all().size)
        assertTrue(later.assistant.undo(later.last().id)); assertTrue(store.journal.isEmpty() && store.corrections.isEmpty())
        assertEquals(listOf(DraftState.CLOSED, DraftState.CLOSED, DraftState.TAKEN_BACK), later.all().filter { it.reply != null }.map { it.drafts })
    }

    @Test fun `undo leaves alone what was changed since`() = runTest {
        val store = FakeStore(); val a = assistant(store)
        a.send("focus was 4, slept 1am to 9am"); a.assistant.save(a.last().id)
        store.journal[0] = store.journal[0].copy(value = 2.0)
        val own = SleepCorrection(LocalDate.parse("2030-03-10"), at("2030-03-10T02:00"), at("2030-03-10T08:00"))
        store.corrections[own.date] = own
        assertTrue(a.assistant.undo(a.last().id))
        assertEquals(2.0, store.journal.single().value); assertEquals(own, store.corrections[own.date])
    }

    @Test fun `an entry that was left out stays out`() = runTest {
        val a = assistant()
        val r = a.send("focus was 4, lunch at 1 pm")
        a.assistant.leaveOut(a.last().id, r.drafts[0])
        assertEquals(1, a.last().reply!!.drafts.size)
        assertEquals(listOf(JournalKind.MEAL, JournalKind.MOOD), a.send("mood was 5").drafts.map { (it as Draft.Journal).entry.kind })
        a.last().let { m -> m.reply!!.drafts.forEach { a.assistant.leaveOut(m.id, it) } }
        assertEquals(DraftState.LEFT_OUT, a.last().drafts)
        assertEquals(1, a.send("stress was 2").drafts.size)
    }

    @Test fun `spoken commands`() = runTest {
        val store = FakeStore(); val a = assistant(store)
        a.send("focus was 4"); assertEquals("Saved.", a.send("Yeah, save it please.").text)
        assertEquals(1, store.journal.size)
        a.send("mood was 4"); assertContains(a.send("no").text, "Nothing was saved")
        assertEquals("Any time.", a.send("Thanks!").text)
        a.send("mood was 5"); a.send("yes")
        a.send("undo that"); assertEquals(listOf(JournalKind.FOCUS), store.journal.map { it.kind })
    }

    @Test fun `entries from a day ago stay with their own message`() = runTest {
        var time = now
        val store = FakeStore(); val a = assistant(store, nowMs = { time })
        a.send("focus was 4"); val old = a.last().id
        time += 24 * 3_600_000L
        assertEquals(1, a.send("mood was 5").drafts.size)
        assertTrue(a.assistant.save(old)); assertEquals(JournalKind.FOCUS, store.journal.single().kind)
    }

    @Test fun `more than the answer is understood`() = runTest {
        var reply = """{"corrects":false,"calculations":[],"items":[{"topic":"energy","quote":"tired","start":null,"end":null,"time_unclear":false,"day":"none"}]}"""
        val a = assistant(model = FakeModel(true) { _, _ -> reply })
        a.send("tired")
        reply = """{"corrects":false,"answers":[{"question":1,"answer":"2"}],"calculations":[],"items":[{"topic":"meal","quote":"lunch at 1 pm","start":"1 pm","end":null,"time_unclear":false,"day":"none"}]}"""
        val r = a.send("2 I guess and also I had lunch at 1 pm")
        assertEquals(2.0, r.entry(JournalKind.ENERGY).value); assertEquals(at("2030-03-10T13:00"), r.entry(JournalKind.MEAL).timeMs)
    }

    @Test fun `answers can come in any order, and what is clear can be saved`() = runTest {
        var reply = """{"corrects":false,"answers":[],"calculations":[],"items":[{"topic":"energy","quote":"tired","start":null,"end":null,"time_unclear":false,"day":"none"},
            {"topic":"caffeine","quote":"coffee at 9","start":"9","start_half":"am","end":null,"time_unclear":false,"day":"none"}]}"""
        val store = FakeStore(); val a = assistant(store, FakeModel(true) { _, _ -> reply })
        assertContains(a.send("tired, coffee at 9").text, "energy")
        reply = """{"corrects":false,"answers":[{"question":2,"answer":"100 mg"},{"question":7,"answer":"x"}],"calculations":[],"items":[]}"""
        val r = a.send("it was a normal coffee so like a hundred")
        assertContains(r.text, "energy"); assertEquals(100.0, r.entry(JournalKind.CAFFEINE).value)
        assertContains(a.send("save everything").text, "still missing: \"tired\"")
        assertEquals(100.0, store.journal.single().value)
        a.send("undo that"); assertTrue(store.journal.isEmpty())
    }

    @Test fun `more than the answer is understood without a model too`() = runTest {
        val a = assistant(); a.send("tired")
        val r = a.send("I'd say 2 honestly and also I had a burrito for lunch at 1")
        assertEquals(2.0, r.entry(JournalKind.ENERGY).value); assertEquals(at("2030-03-10T13:00"), r.entry(JournalKind.MEAL).timeMs)
        assertTrue(a.send("so how is my sleep and should I go for a run").drafts.none { it is Draft.Exercise })
    }

    @Test fun `settling drops a reply on its way, and a lost reply is owned up to`() = runTest {
        val never = object : LanguageModel by FakeModel(true) { override suspend fun generate(system: String, user: String, schema: kotlinx.serialization.json.JsonObject?): String = kotlinx.coroutines.awaitCancellation() }
        val chat = FakeChat(); val a = assistant(model = never, chat = chat)
        a.assistant.send("tired"); runCurrent()
        assertTrue(a.assistant.answering.value); a.assistant.send("ignored")
        a.assistant.settle()
        assertFalse(a.assistant.answering.value); assertEquals(1, a.all().size)
        val next = assistant(chat = chat); runCurrent()
        assertContains(next.last().reply!!.text, "closed before I could answer")
        next.assistant.send("focus was 4"); runCurrent()
        assertEquals(1, next.last().reply!!.drafts.size); assertFalse(next.assistant.answering.value)
        next.assistant.clearChat(); assertTrue(next.all().isEmpty())
    }

    @Test fun `a save goes on when the screen closes`() = runTest {
        val store = FakeStore(); val a = assistant(store)
        a.send("focus was 4"); val id = a.last().id
        val screen = launch { a.assistant.save(id) }
        runCurrent(); screen.cancel(); screen.join()
        assertEquals(DraftState.SAVED, a.last().drafts); assertEquals(1, store.journal.size)
    }

    @Test fun `rows that can't be read don't break the chat`() = runTest {
        val chat = FakeChat()
        listOf("not json", "{}", """{"format":9,"reply":{"text":"From later","drafts":"new"}}""", """{"format":2,"said":"hi","extra":1}""").forEach { chat.addChat(ChatRow(now, it)) }
        val a = assistant(chat = chat)
        assertEquals(listOf("From later", "hi"), a.all().map { it.said ?: it.reply!!.text })
        assertEquals(1, a.send("focus was 4").drafts.size)
    }

    @Test fun `a recorded night survives storing`() = runTest {
        val a = assistant(FakeStore(listOf(night("2030-03-10", "2030-03-09T23:30", "2030-03-10T07:00"))))
        a.send("slept 1am woke up 9am")
        val d = a.send("mine").drafts.single() as Draft.Sleep
        assertEquals(night("2030-03-10", "2030-03-09T23:30", "2030-03-10T07:00").sleep, d.recorded)
    }

    /** Resting heart rate and sleep: usual until yesterday, then a hard night. */
    private fun days(n: Long, hard: Boolean = true) = (0 until n).map { back ->
        val d = LocalDate.parse("2030-03-10").minusDays(back); val bad = hard && back == 0L
        night(d.toString(), if (bad) "${d}T03:00" else "${d}T00:00", "${d}T08:00").copy(restingHr = if (bad) 60.0 else 52.0, hrvMs = if (bad) 55.0 else 80.0)
    }

    @Test fun `what is said stands beside what was measured`() = runTest {
        val store = FakeStore(days(20)); val a = assistant(store)
        val r = a.send("energy is 2")
        assertContains(r.text, "You rated your energy 2 out of 5 today. Your band shows a harder day too")
        assertContains(r.text, "5 h last night, 3 h below your usual 8 h"); assertContains(r.text, "Save it?")
        assertFalse("band" in a.send("mood is 3").text, "told once")
        val calm = assistant(FakeStore(days(20, hard = false)))
        assertContains(calm.send("energy is 1").text, "nothing the band measured stands out")
        assertContains(assistant(FakeStore(days(5))).send("energy is 2").text, "over the 4 recorded nights before")
        assertEquals("This is what I understood. Save it?", assistant(FakeStore(days(2))).send("energy is 2").text)
    }

    @Test fun `a question about now also gets what was said`() = runTest {
        val store = FakeStore(days(20)); val a = assistant(store)
        a.send("3 beers last night at 9pm"); a.send("yes")
        val r = a.send("how is my resting heart rate?")
        assertContains(r.text, "You logged 3 drinks yesterday, and then had a resting heart rate of 60 bpm")
    }

    @Test fun `the model sees both sides of the chat`() = runTest {
        val model = FakeModel(true) { _, _ -> """{"corrects":false,"calculations":[],"items":[]}""" }
        val a = assistant(model = model)
        repeat(9) { a.send("message $it") }
        assertContains(model.sent.last(), "They, Sun 10 Mar 14:00: message 7"); assertContains(model.sent.last(), "You, Sun"); assertFalse("message 1\n" in model.sent.last())
    }

    @Test fun `weekdays, spaced times and two nights`() = runTest {
        // The made-up now is a Sunday.
        val a = assistant()
        val r = a.send("friday gym from 6 to 7 15, slept at 2 am. saturday I woke up at 11, lunch at 1 pm. couldn't get to bed so fell asleep at 3 am, woke up today at 10 30")
        val r2 = a.send(r.choices[1])
        assertEquals(at("2030-03-08T18:00") to at("2030-03-08T19:15"), r2.workout.let { it.startMs to it.endMs }, r2.text)
        val nights = r2.drafts.filterIsInstance<Draft.Sleep>().map { it.correction }
        assertEquals(listOf("2030-03-09", "2030-03-10"), nights.map { it.date.toString() })
        assertEquals(at("2030-03-10T10:30"), nights[1].endMs)
        assertEquals(at("2030-03-09T13:00"), r2.entry(JournalKind.MEAL).timeMs)
    }

    @Test fun `the same drink is asked about once`() = runTest {
        val a = assistant()
        a.send("coffee at 8 am, coffee at 11 am, tea at 1 pm")
        assertContains(a.send("100 mg").text, "tea")
        assertEquals(listOf(100.0, 100.0, 50.0), a.send("50 mg").drafts.map { (it as Draft.Journal).entry.value })
    }
}
