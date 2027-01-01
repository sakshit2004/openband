package com.openband.app.ai

import com.openband.app.metrics.HeartMetricsEngine
import com.openband.app.model.*
import java.time.LocalDate
import kotlin.test.*
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest

/** What is told once is filled in by itself, and can be taken back or corrected. */
class FillingTest {
    private val store = FakeStore(listOf(night("2030-03-10", "2030-03-10T01:00", "2030-03-10T08:00").copy(restingHr = 53.0)),
        listOf(Workout(at("2030-03-10T10:04"), at("2030-03-10T11:02"), 131, 160, 8.4)), beats("2030-03-10T08:30", "2030-03-10T16:00") { 74 })
    private val foods = FakeFoods(store); private val strength = FakeStrength(store); private val water = FakeMeasurements()
    private var read = ""
    private var say = "Nice."
    private val model = FakeModel(true) { system, _ -> if ("Sort the new message" in system) read else say }
    private val chat = FakeChat()
    private fun TestScope.person() = Person(chat, backgroundScope) { c, s -> OpenBandAssistant(store, store, store, c, model, s, { ZONE }, { at("2030-03-10T16:00") }, HeartMetricsEngine(), water, foods = foods, strength = strength) }

    private fun item(topic: String, quote: String, more: String = "", day: String = "today") = """{"topic":"$topic","quote":"$quote","time_unclear":false,"day":"$day"${if (more.isEmpty()) "" else ",$more"}}"""
    private fun reads(vararg items: String, remove: String = "") { read = """{"answers":[],"remove":[$remove],"calculations":[],"items":[${items.joinToString(",")}]}""" }
    private val eggs = """"start":"9","start_half":"am","food":{"kcal":320,"protein_g":20,"carbs_g":25,"fat_g":15}"""

    @Test fun `a meal is stored with its estimate, corrected in place and undone`() = runTest {
        val a = person(); reads(item("meal", "eggs and toast at 9", eggs))
        val r = a.send("eggs and toast at 9")
        assertEquals(DraftState.SAVED, a.last().drafts); assertFalse(r.asking)
        val stored = foods.foods(0, Long.MAX_VALUE).let { f -> var x = emptyList<FoodEntry>(); f.collect { x = it }; x }.single()
        assertEquals(320.0, stored.numbers!!.kcal); assertEquals(NumbersFrom.ESTIMATE, stored.numbers!!.from)
        assertContains(model.sent.last(), "1: ".let { "filling this in for them" }); assertContains(model.sent.last(), "320 kcal")
        reads(item("meal", "breakfast was at 10", """"start":"10","start_half":"am","changes":1"""))
        a.send("no wait, breakfast was at 10")
        val m = store.journal.single(); assertEquals(at("2030-03-10T10:00"), m.timeMs); assertEquals("eggs and toast", m.note, "the entry has the time")
        assertEquals(320.0, foods.numbers[m.id]!!.kcal)
        assertEquals(DraftState.CLOSED, a.all()[1].drafts, "the first card has gone")
        val again = person()
        again.send("undo"); assertEquals(at("2030-03-10T09:00"), store.journal.single().timeMs); assertEquals(320.0, foods.numbers[store.journal.single().id]!!.kcal)
    }

    @Test fun `a second correction takes the place of the first`() = runTest {
        val a = person(); reads(item("meal", "eggs and toast at 9", eggs)); a.send("eggs and toast at 9")
        reads(item("meal", "breakfast was at 10", """"start":"10","start_half":"am","changes":1""")); a.send("no wait, breakfast was at 10")
        reads(item("meal", "it was three eggs", """"food":{"what":"three eggs and toast","kcal":400,"protein_g":26,"carbs_g":25,"fat_g":22},"changes":1"""))
        a.send("it was three eggs"); assertEquals("Three eggs and toast", store.journal.single().note); assertEquals(at("2030-03-10T10:00"), store.journal.single().timeMs); a.send("undo")
        assertEquals("eggs and toast" to at("2030-03-10T10:00"), store.journal.single().let { it.note to it.timeMs })
    }

    @Test fun `own numbers count alone, and parts that don't add up are dropped`() = runTest {
        val a = person(); reads(item("meal", "a bar with 210 calories and 20g protein", """"start":"1 pm","food":{"kcal":300,"protein_g":5,"carbs_g":30,"fat_g":12}"""), item("meal", "pasta at 2", """"start":"2","start_half":"pm","food":{"kcal":600,"protein_g":90,"carbs_g":200,"fat_g":80}"""))
        val r = a.send("at 1 pm a bar with 210 calories and 20g protein, pasta at 2")
        assertEquals(emptyList(), r.drafts.filterIsInstance<Draft.Food>().filter { it.entry.what.startsWith("a bar") && it.entry.numbers != FoodNumbers(210.0, 20.0) })
        assertEquals(FoodNumbers(600.0, from = NumbersFrom.ESTIMATE), (r.drafts.last() as Draft.Food).entry.numbers)
    }

    @Test fun `a workout gets the time the band saw, and only sets that were said`() = runTest {
        val a = person(); reads(item("workout", "went to the gym", """"sets":[{"exercise":"bench press","sets":3,"reps":8,"weight":60,"unit":"kg"},{"exercise":"squat","sets":5,"reps":5,"weight":100,"unit":"kg"}]"""))
        a.send("went to the gym, bench three sets of 8 at sixty kilos and some squats")
        val w = store.logged.single(); assertEquals(at("2030-03-10T10:04") to at("2030-03-10T11:02"), w.startMs to w.endMs)
        assertEquals(List(3) { Triple("Bench press", 8, 60.0) }, strength.left.map { Triple(it.exercise, it.reps, it.weightKg) })
        reads(item("workout", "also did pull ups 2 times 6", """"changes":1,"sets":[{"exercise":"pull ups","sets":2,"reps":6,"weight":null,"unit":"kg"}]"""))
        a.send("also did pull ups 2 times 6")
        assertEquals(1, store.logged.size); assertEquals(5, strength.left.size)
        person().send("undo"); assertEquals(3, strength.left.size); assertEquals(w.startMs, store.logged.single().startMs)
    }

    @Test fun `the same thing twice, or entered by hand, is stored once`() = runTest {
        val a = person(); store.journal += JournalEntry(at("2030-03-10T13:00"), JournalKind.MEAL, 1.0, "lunch, rice", 77)
        reads(item("meal", "rice for lunch at 1", """"start":"1","start_half":"pm""""), item("caffeine", "coffee at 9", """"start":"9","start_half":"am""""))
        val r = a.send("rice for lunch at 1 and coffee at 9")
        assertEquals(1, r.drafts.size); assertEquals(2, store.journal.size); assertEquals("coffee at 9 (assumed 100 mg)", store.journal.last().note)
        a.send("rice for lunch at 1 and coffee at 9"); assertEquals(2, store.journal.size)
    }

    @Test fun `a correction of a night brings back the earlier one`() = runTest {
        val date = LocalDate.parse("2030-03-10"); val first = SleepCorrection(date, at("2030-03-10T02:00"), at("2030-03-10T08:00")); store.corrections[date] = first
        val a = person(); reads(item("sleep", "slept 3 to 9", """"start":"3","start_half":"am","end":"9","end_half":"am""""))
        val r = a.send("slept 3 to 9"); assertTrue(r.asking, "the band has other times"); assertEquals(first, store.corrections[date])
        a.send(r.choices[0]); assertEquals(at("2030-03-10T03:00"), store.corrections[date]!!.startMs)
        reads(item("sleep", "up at 8:30", """"end":"8:30","end_half":"am","changes":1"""))
        a.send("actually I was up at 8:30").let { if (it.asking) a.send(it.choices[0]) }
        assertEquals(at("2030-03-10T03:00") to at("2030-03-10T08:30"), store.corrections[date]!!.let { it.startMs to it.endMs })
        a.send("undo"); assertEquals(at("2030-03-10T09:00"), store.corrections[date]!!.endMs)
    }

    @Test fun `one card can be taken out, by tapping or by saying so`() = runTest {
        val a = person(); reads(item("water", "500 ml water"), item("alcohol", "a beer at 1", """"start":"1","start_half":"pm""""), item("meal", "eggs at 9", eggs))
        val r = a.send("500 ml water, a beer at 1, eggs at 9")
        assertEquals(3, r.drafts.size)
        a.assistant.leaveOut(a.last().id, r.drafts[0]); assertTrue(water.all.value.isEmpty()); assertEquals(2, a.last().reply!!.drafts.size)
        reads(remove = "1"); say = "Okay, I've taken the beer out. 500 ml it is not."
        a.send("actually I didn't have the beer"); assertEquals(JournalKind.MEAL, store.journal.single().kind)
        reads(remove = "1"); a.send("what a nice day"); assertEquals(1, store.journal.size, "never without words for it")
    }

    @Test fun `a failed save says so and can be tried again`() = runTest {
        store.failWorkouts = true
        val a = person(); reads(item("workout", "went to the gym"), item("meal", "eggs at 9", eggs))
        assertContains(a.send("went to the gym, eggs at 9").text, "could not be saved"); assertEquals(DraftState.OFFERED, a.last().drafts); assertTrue(store.journal.isEmpty())
        store.failWorkouts = false; assertTrue(a.assistant.save(a.last().id)); assertEquals(1, store.logged.size)
    }

    @Test fun `every reply has last night and today, from the first night on`() = runTest {
        reads(item("note", "met Alex")); person().send("met Alex")
        val sent = model.sent.last()
        assertContains(sent, "Last night the band saw sleep from 01:00 to 08:00"); assertContains(sent, "resting heart rate of 53 bpm last night, with too few nights")
        assertContains(sent, "exercise today from 10:04 to 11:02"); assertContains(sent, "while awake today is 74 bpm")
    }

    @Test fun `a named meal or last night says about when, and the card says it was assumed`() = runTest {
        val a = person(); reads(item("meal", "ramen for lunch"), item("alcohol", "beers last night", day = "last_night"), item("meal", "a banana"))
        val r = a.send("ramen for lunch, beers last night, a banana")
        assertTrue(r.asking); assertEquals(at("2030-03-10T13:00"), store.journal.single().timeMs); assertContains(store.journal.single().note!!, "time assumed")
        reads(); read = read.replace("\"answers\":[]", "\"answers\":[{\"question\":1,\"answer\":\"three\"}]")
        a.send("like three I think"); val beer = store.journal.last(); assertEquals(3.0, beer.value); assertEquals(at("2030-03-09T21:00"), beer.timeMs)
    }

    @Test fun `a time is never an amount`() = runTest {
        val a = person(); reads(item("caffeine", "coffee at 9", """"start":"9","start_half":"am","amount":"9""""), item("alcohol", "two beers at 1", """"start":"1","start_half":"pm","amount":"two""""))
        a.send("coffee at 9 and two beers at 1"); assertEquals(setOf(100.0, 2.0), store.journal.map { it.value }.toSet())
    }

    @Test fun `a question is dropped when it was passed over, also when other things are filled in`() = runTest {
        val a = person(); reads(item("alcohol", "had some beers", """"start":"1","start_half":"pm""""), item("meal", "eggs at 9", eggs)); say = "How many?"
        assertTrue(a.send("had some beers at 1, eggs at 9").asking)
        for ((i, w) in listOf("rice at 1", "soup at 2", "a pear at 3").withIndex()) { reads(item("meal", w, """"start":"${i + 1}","start_half":"pm"""")); a.send(w) }
        assertFalse(a.last().reply!!.asking)
    }

    @Test fun `a new number keeps the first words`() = runTest {
        val a = person(); reads(item("soreness", "legs are sore from yesterday", "\"level\":2"), item("caffeine", "coffee at 9", """"start":"9","start_half":"am""""))
        a.send("legs are sore from yesterday, coffee at 9")
        reads(item("soreness", "3 maybe", """"amount":"3","changes":1"""), item("caffeine", "more like 150 mg", """"changes":2"""))
        a.send("3 maybe, and more like 150 mg")
        assertEquals(listOf("legs are sore from yesterday" to 3.0, "coffee at 9" to 150.0), store.journal.map { it.note to it.value }); assertEquals(at("2030-03-10T09:00"), store.journal.last().timeMs)
    }

    @Test fun `what was changed by hand stays, says so, and goes only when asked again`() = runTest {
        val a = person(); reads(item("meal", "eggs at 9", eggs), item("water", "500 ml water")); a.send("eggs at 9, 500 ml water"); val card = a.last().id
        val id = store.journal.single().id; foods.numbers[id] = FoodNumbers(500.0)
        val said = a.send("undo"); assertContains(said.text, "\"eggs\" stayed, because you changed it by hand"); assertTrue(water.all.value.isEmpty()); assertEquals(1, store.journal.size)
        val shown = a.all().first { it.id == card }; assertEquals(DraftState.SAVED, shown.drafts); assertEquals(500.0, (shown.reply!!.drafts.single() as Draft.Food).entry.numbers!!.kcal)
        a.send("undo"); assertTrue(store.journal.isEmpty()); assertEquals(DraftState.TAKEN_BACK, a.all().first { it.id == card }.drafts)
    }

    @Test fun `one card that was changed by hand stays when it is tapped away`() = runTest {
        val a = person(); reads(item("meal", "eggs at 9", eggs)); val r = a.send("eggs at 9"); foods.numbers[store.journal.single().id] = FoodNumbers(500.0)
        a.assistant.leaveOut(a.last().id, r.drafts[0]); assertEquals(DraftState.SAVED, a.last().drafts); assertEquals(1, store.journal.size); assertContains(a.last().reply!!.text, "changed it by hand")
        a.assistant.leaveOut(a.last().id, a.last().reply!!.drafts[0]); assertTrue(store.journal.isEmpty())
    }

    @Test fun `a correction goes on from what was changed by hand`() = runTest {
        val a = person(); reads(item("meal", "eggs at 9", eggs)); a.send("eggs at 9"); foods.numbers[store.journal.single().id] = FoodNumbers(500.0)
        reads(item("meal", "breakfast was at 10", """"start":"10","start_half":"am","changes":1,"food":{"what":"Eggs for breakfast","kcal":200,"protein_g":14,"carbs_g":2,"fat_g":15}""")); a.send("no wait, breakfast was at 10")
        assertEquals(at("2030-03-10T10:00"), store.journal.single().timeMs); assertEquals(FoodNumbers(500.0), foods.numbers[store.journal.single().id])
        a.send("undo"); assertEquals(at("2030-03-10T09:00"), store.journal.single().timeMs); assertEquals(FoodNumbers(500.0), foods.numbers[store.journal.single().id])
    }

    @Test fun `a meal that was moved by hand is the one that is corrected`() = runTest {
        val a = person(); reads(item("meal", "eggs at 9", eggs)); a.send("eggs at 9"); val e = store.journal.single()
        foods.saveFood(FoodEntry(at("2030-03-10T08:00"), e.note!!, foods.numbers[e.id], e.id))
        reads(item("meal", "breakfast was at 10", """"start":"10","start_half":"am","changes":1""")); a.send("no wait, breakfast was at 10"); assertEquals(at("2030-03-10T10:00"), store.journal.single().timeMs)
    }

    @Test fun `a set added by hand stays through undo and a correction`() = runTest {
        val a = person(); reads(item("workout", "gym from 10 to 11", """"start":"10","start_half":"am","end":"11","end_half":"am","sets":[{"exercise":"bench press","sets":3,"reps":8,"weight":60,"unit":"kg"}]"""))
        a.send("gym from 10 to 11, bench press 3 sets of 8 at 60"); strength.saveSet(StrengthSet(store.logged.single().id, "Squat", 5, 100.0, at("2030-03-10T10:50")))
        assertTrue(a.assistant.undo(a.last().id)); assertEquals(1, store.logged.size)
        reads(item("workout", "gym was 10 to 12", """"start":"10","start_half":"am","end":"12","changes":1""")); a.send("gym was 10 to 12")
        assertEquals(at("2030-03-10T12:00"), store.logged.single().endMs); assertEquals(listOf("Bench press", "Bench press", "Bench press", "Squat"), strength.left.map { it.exercise })
    }

    @Test fun `what was deleted by hand comes back only after a yes`() = runTest {
        val a = person(); reads(item("meal", "eggs at 9", eggs)); a.send("eggs at 9"); foods.deleteFood(store.journal.single().id)
        reads(item("meal", "breakfast was at 10", """"start":"10","start_half":"am","changes":1""")); a.send("no wait, breakfast was at 10")
        assertTrue(store.journal.isEmpty()); assertEquals(DraftState.OFFERED, a.last().drafts); assertContains(model.sent.last(), "must have deleted it by hand")
        a.send("yes"); assertEquals(at("2030-03-10T10:00"), store.journal.single().timeMs)
    }
}
