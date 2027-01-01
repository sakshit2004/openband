package com.openband.app.ai

import com.openband.app.metrics.HeartMetricsEngine
import com.openband.app.model.*
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import kotlin.test.*
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest

/** Goals, alarms, plans and the like, set up by telling. Today is Sunday 10 March 2030, 16:00. */
class SetupTest {
    private val store = FakeStore(); private val plans = FakePlans("Stretching"); private val training = FakeTraining()
    private val haptics = FakeHaptics(); private val reminders = FakeReminders(); private val measured = FakeMeasurements()
    private var read = ""; private var set = ""; private var say = "Nice."
    private val model = FakeModel(true) { system, _ -> if ("Sort the new message" in system) read else if ("You set things up" in system) set else say }
    private val chat = FakeChat()
    private var now = at("2030-03-10T16:00")
    private fun TestScope.person() = Person(chat, backgroundScope) { c, s -> OpenBandAssistant(store, store, store, c, model, s, { ZONE }, { now }, HeartMetricsEngine(), measured, plans = plans, haptics = haptics, reminders = reminders, training = training) }
    private fun sets(vararg changes: String, question: String? = null, items: String = "") {
        read = """{"answers":[],"remove":[],"setup":true,"calculations":[],"items":[$items]}"""
        set = """{"changes":[${changes.joinToString(",") { "{$it}" }}],"question":${question?.let { "\"$it\"" }}}"""
    }
    private fun c(kind: String, more: String, op: String = "set") = """"op":"$op","kind":"$kind",$more"""

    @Test fun `an alarm rings next when the reply says, is moved, turned off and brought back`() = runTest {
        val a = person(); sets(c("alarm", """"time":"06:30""""))
        val r = a.send("wake me up at 6 30 tomorrow"); assertFalse(r.asking)
        assertEquals(WakeAlarm(LocalTime.of(6, 30)), haptics.alarm.value); assertEquals(DraftState.SAVED, a.last().drafts)
        assertEquals("06:30, tomorrow", (r.drafts.single() as Draft.Change).detail); assertContains(model.sent.last(), "rings next tomorrow at 06:30")
        sets(c("alarm", """"target":1,"time":"07:00","weekdays":["mon","tue","wed","thu","fri"]""", "change"))
        a.send("make the alarm half an hour later and on weekdays"); assertEquals(LocalTime.of(7, 0), haptics.alarm.value!!.time); assertEquals(5, haptics.alarm.value!!.days.size)
        sets(c("alarm", """"target":1""", "remove")); a.send("turn the alarm off"); assertFalse(haptics.alarm.value!!.enabled)
        person().send("undo"); assertTrue(haptics.alarm.value!!.enabled)
        // The older card brings back what was there before it, but not over a change by hand.
        haptics.alarm.value = haptics.alarm.value!!.copy(windowMin = 20); val cards = a.all().filter { it.drafts == DraftState.SAVED }
        a.assistant.undo(cards.last().id); assertEquals(20, haptics.alarm.value!!.windowMin)
    }

    @Test fun `no alarm without words for it, and an unclear or missing time is asked`() = runTest {
        val a = person(); sets(c("alarm", """"time":"07:00""""))
        a.send("I got up at 7"); assertNull(haptics.alarm.value)
        sets(c("alarm", """"time":"05:10"""")); say = "What time should it be?"
        val r = a.send("set an alarm"); assertTrue(r.asking); assertNull(haptics.alarm.value); assertEquals(DraftState.ASKING, a.last().drafts)
        sets(c("alarm", """"time":"18:00"""")); val q = a.send("6"); assertTrue(q.asking); assertEquals("In the morning", q.choices[0])
        sets(c("alarm", """"time":"06:00"""")); a.send("In the morning"); assertEquals(LocalTime.of(6, 0), haptics.alarm.value!!.time)
        assertContains(model.sent.first { "Your open question: What time should it wake you?" in it }, "set an alarm\n6")
    }

    @Test fun `a refused alarm says why, and nothing else is stored`() = runTest {
        haptics.allows = false; val a = person(); sets(c("alarm", """"time":"06:30""""), c("goal", """"goal":"sleep","amount":8"""))
        val r = a.send("wake me at 6:30, and I want 8 hours of sleep"); assertContains(r.text, "exact alarms"); assertEquals(DraftState.OFFERED, a.last().drafts); assertTrue(plans.goals.value.isEmpty())
        haptics.allows = true; assertTrue(a.assistant.save(a.last().id)); assertEquals(480.0, plans.goals.value.single().target); assertNotNull(haptics.alarm.value)
    }

    @Test fun `a new habit comes with its goal, next to a journal entry, and each can be taken back`() = runTest {
        val a = person(); sets(c("goal", """"goal":"habit","name":"Meditate","days_per_week":4"""), c("habit", """"name":"Meditate""""), items = """{"topic":"caffeine","quote":"coffee at 9","start":"9","start_half":"am","day":"today","time_unclear":false}""")
        val r = a.send("track that I meditate 4 times a week, and I had a coffee at 9")
        assertEquals(3, r.drafts.size); val h = plans.habits.value.last(); assertEquals("Meditate", h.name); assertEquals(h.id, plans.goals.value.single().habitId); assertEquals(1, store.journal.size)
        a.assistant.leaveOut(a.last().id, r.drafts.first { (it as? Draft.Change)?.title == "New goal" }); assertTrue(plans.goals.value.isEmpty()); assertEquals(2, plans.habits.value.size)
        plans.answerHabit(h.id, LocalDate.parse("2030-03-10"), true); a.send("undo")
        assertTrue(plans.habits.value.last().archived, "its answer is kept"); assertTrue(store.journal.isEmpty())
    }

    @Test fun `numbers they didn't say are asked for`() = runTest {
        val a = person(); say = "How many?"; sets(c("goal", """"goal":"steps","amount":9000,"days_per_week":7"""))
        assertTrue(a.send("I want to walk more, set a goal").asking); assertTrue(plans.goals.value.isEmpty())
        sets(c("goal", """"goal":"steps","amount":10000""")); val r = a.send("10k"); assertEquals(10_000.0, plans.goals.value.single().target); assertEquals("10,000 steps, every day (assumed)", (r.drafts.single() as Draft.Change).detail)
        sets(c("goal", """"goal":"steps","amount":8000""")); a.send("make that 8000"); assertEquals(8000.0, plans.goals.value.single().target)
        a.send("undo"); assertEquals(10_000.0, plans.goals.value.single().target)
        sets(c("goal", """"target":1""", "remove")); a.send("remove the goal"); assertTrue(plans.goals.value.isEmpty()); a.send("undo"); assertEquals(10_000.0, plans.goals.value.single().target)
    }

    @Test fun `rest days, their end and their weight on what is usual`() = runTest {
        val a = person(); sets(c("rest", """"from":"2030-03-11","to":"2030-03-15","leave_out":true"""))
        a.send("on holiday Monday to Friday"); assertEquals(RestPeriod(LocalDate.parse("2030-03-11"), LocalDate.parse("2030-03-15"), false, plans.rests.value.single().id), plans.rests.value.single())
        a.send("undo"); assertTrue(plans.rests.value.isEmpty())
        plans.saveRest(RestPeriod(LocalDate.parse("2030-03-08"), null)); sets(c("rest", """"target":2""", "remove"), items = """{"topic":"illness","quote":"feeling better","day":"today","time_unclear":false}""")
        a.send("I'm feeling better, the break is over"); assertTrue(store.journal.none { it.kind == JournalKind.ILLNESS }); assertEquals(LocalDate.parse("2030-03-09"), plans.rests.value.single().to)
    }

    @Test fun `the profile keeps its old values for undo and out of what is sent`() = runTest {
        store.person.value = UserProfile(heightCm = 171.0, maxHr = 188); val a = person()
        sets(c("profile", """"field":"height","amount":5,"amount2":11,"unit":"ft""""), c("profile", """"field":"age","amount":31"""), c("profile", """"field":"max_hr","amount":195"""))
        val r = a.send("I'm 31 and five foot eleven"); assertEquals(UserProfile(1999, heightCm = 180.0, maxHr = 188), store.person.value)
        assertTrue(r.drafts.any { "Before: 171 cm" in (it as Draft.Change).detail }); assertTrue(model.sent.none { "171" in it || "188" in it })
        a.send("undo"); assertEquals(UserProfile(heightCm = 171.0, maxHr = 188), store.person.value)
    }

    @Test fun `blood pressure and glucose go to their own place, not to the journal`() = runTest {
        val a = person(); sets(c("blood_pressure", """"amount":128,"amount2":82,"time":"08:00""""), c("glucose", """"amount":99,"unit":"mg/dl""""))
        a.send("blood pressure 128 over 82 this morning at 8, glucose 99"); assertTrue(store.journal.isEmpty())
        val by = measured.all.value.associateBy { it.kind }; assertEquals(at("2030-03-10T08:00"), by[MeasurementKind.BLOOD_PRESSURE_UPPER]!!.timeMs); assertEquals(82.0, by[MeasurementKind.BLOOD_PRESSURE_LOWER]!!.value); assertEquals(5.5, by[MeasurementKind.GLUCOSE]!!.value, 0.01)
        a.send("undo"); assertTrue(measured.all.value.isEmpty())
    }

    @Test fun `a plan is stored, but replaces another one only after a yes, and undo brings the choices back`() = runTest {
        val a = person(); val runs = """"weeks":2,"from":"2030-03-11","sessions":[{"weekday":"mon","name":"Running","weeks":[1,2],"minutes":20,"note":"Easy"},{"weekday":"wed","name":"Running","weeks":[2],"minutes":25}]"""
        sets(c("plan", """"name":"First runs",$runs""")); a.send("make me a running plan")
        assertEquals(3, training.plan.value!!.sessions.size); training.choose(LocalDate.parse("2030-03-11"), PlanChoice.EASIER); val first = training.plan.value
        sets(c("routine", """"name":"Full body","exercises":[{"name":"squat","sets":3,"reps":8,"weight":70,"unit":"kg"}]"""), c("plan", """"name":"Strength","weeks":1,"sessions":[{"weekday":"tue","name":"Full body","weeks":[1]}]""")); say = "Want me to swap it?"
        val r = a.send("a strength plan instead"); assertTrue(r.asking); assertEquals(first, training.plan.value); assertNull(training.routines.value.single().exercises.single().weightKg, "no weight they didn't say")
        say = "Done."; person().send("yes"); assertEquals("Strength", training.plan.value!!.name); assertEquals(training.routines.value.single().id, training.plan.value!!.sessions.single().routineId)
        a.send("undo"); assertEquals(first, training.plan.value); assertEquals(mapOf(LocalDate.parse("2030-03-11") to PlanChoice.EASIER), training.choices.value)
        sets(c("plan", """"name":"Rides","weeks":2,"sessions":[{"weekday":"mon","name":"Cycling","weeks":[1]}]""", "change")); say = "Swap it?"
        assertTrue(a.send("make it a cycling plan").asking, "a different plan is no small change"); say = "Done."; a.send("no")
        sets(c("plan", """"target":99,"name":"First runs","sessions":[{"weekday":"mon","name":"Running","weeks":[1,2],"minutes":20}]""", "change")); a.send("drop the Wednesday run")
        assertEquals(2, training.plan.value!!.sessions.size); assertEquals(1, training.choices.value.size)
    }

    @Test fun `a plan that isn't wanted is left`() = runTest {
        training.plan.value = TrainingPlan("Old", LocalDate.parse("2030-03-04"), 4, listOf(PlannedSession(1, DayOfWeek.MONDAY, type = "Running"))); val a = person(); say = "Swap it?"
        sets(c("plan", """"name":"New","weeks":1,"sessions":[{"weekday":"tue","name":"Cycling","weeks":[1]}]""")); a.send("new plan please"); a.send("no"); assertEquals("Old", training.plan.value!!.name)
    }

    @Test fun `a workout starts now and ends when they say`() = runTest {
        val a = person(); sets(c("workout", """"name":"run"""")); a.send("starting a run"); assertNull(store.logged.single().endMs)
        now += 30 * 60_000; sets(c("workout", """"target":1""", "finish")); a.send("done"); assertEquals(now, store.logged.single().endMs)
        a.send("undo"); assertNull(store.logged.single().endMs)
    }

    @Test fun `reminders change one by one, and medicine isn't among them`() = runTest {
        val a = person(); sets(c("reminder", """"reminder":"journal","on":true,"time":"21:00""""), c("other", """"name":"vitamins"""")); reminders.allowed.value = false
        a.send("remind me to write my journal at 9 in the evening and to take vitamins")
        assertTrue(ReminderKind.JOURNAL in reminders.settings.value.on); assertEquals(LocalTime.of(21, 0), reminders.settings.value.journalAt); assertContains(model.sent.last(), "can't set up from this chat (vitamins)"); assertContains(model.sent.last(), "doesn't let the app show notifications")
        assertTrue(model.sent.none { "medicine" in it.lowercase() })
        reminders.save(reminders.settings.value.let { it.copy(on = it.on + ReminderKind.BEDTIME) }); a.send("undo"); assertEquals(ReminderSettings().on + ReminderKind.BEDTIME, reminders.settings.value.on)
    }

    @Test fun `a trip needs another time zone`() = runTest {
        val a = person(); sets(c("trip", """"to_zone":"America/Denver","from":"2030-01-20""")); sets(c("trip", """"to_zone":"Europe/Lisbon","from":"2030-03-20","to":"2030-03-27""""))
        a.send("flying to Lisbon on the 20th, back on the 27th"); assertEquals(ZONE, plans.trip().value!!.from); assertEquals(LocalDate.parse("2030-03-27"), plans.trip().value!!.back)
    }

    @Test fun `a card from another version still shows its words`() {
        val row = ChatFormat.write(StoredMessage(reply = StoredReply("ok", state = "SAVED", drafts = listOf(StoredDraft.of(StoredChange("Something new", "with details", "x", "unheard-of", now = "{}"), 1)))))
        assertEquals(Draft.Change("Something new", "with details", "x"), ChatFormat.read(ChatRow(1, row))!!.message().reply!!.drafts.single())
    }
}
