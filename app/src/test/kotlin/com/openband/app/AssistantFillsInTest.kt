package com.openband.app

import com.openband.app.ai.LanguageModel
import com.openband.app.ai.OpenBandAssistant
import com.openband.app.model.*
import java.lang.reflect.Proxy
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What is told to the assistant lands in the real database, and comes out of it again. The model's answers are made up. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AssistantFillsInTest {
    private val app get() = RuntimeEnvironment.getApplication() as OpenBandApplication
    private val day = LocalDate.of(2026, 1, 5)
    private fun at(hour: Int) = day.atTime(hour, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val lifts get() = app.band.store as StrengthStore

    private var read = ""
    private val model = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(LanguageModel::class.java)) { _, method, args ->
        when (method.name) {
            "getEnabled" -> MutableStateFlow(true)
            "generate" -> if ("Sort the new message" in args[0] as String) read else "Done."
            else -> error(method.name)
        }
    } as LanguageModel

    @Before fun startEmpty() = runBlocking { app.store.deleteEverything() }

    private fun assistant() = OpenBandAssistant(
        app.store, app.corrections, app.workoutLog, app.band.store as ChatStore, model, app.scope, nowMs = { at(16) },
        engine = app.engine, measurements = app.band.measurements, plans = app.plans, foods = app.foods, strength = lifts,
    )

    private suspend fun Assistant.say(text: String): ChatMessage {
        val before = messages(1).first().lastOrNull()?.id
        send(text)
        return withTimeout(20_000) {
            while (answering.value || messages(1).first().lastOrNull()?.let { it.id == before || it.reply == null } != false) delay(20)
            messages(1).first().last()
        }
    }

    private fun reads(vararg items: String) { read = """{"answers":[],"remove":[],"calculations":[],"items":[${items.joinToString(",")}]}""" }
    private fun item(topic: String, quote: String, more: String) = """{"topic":"$topic","quote":"$quote","time_unclear":false,"day":"today",$more}"""

    private suspend fun foods() = app.foods.foods(at(0), at(23)).first()
    private suspend fun workouts() = app.workoutLog.loggedWorkouts(at(0), at(23)).first()

    @Test fun `a meal and a workout with its sets are filled in, and undone after a restart`() = runBlocking {
        reads(
            item("meal", "eggs and toast at 9", """"start":"9","start_half":"am","food":{"kcal":320,"protein_g":20,"carbs_g":25,"fat_g":15}"""),
            item("workout", "gym from 10 to 11", """"start":"10","start_half":"am","end":"11","end_half":"am","sets":[{"exercise":"bench press","sets":3,"reps":8,"weight":60,"unit":"kg"}]"""),
        )
        val told = assistant().say("eggs and toast at 9, gym from 10 to 11, bench press three sets of 8 at 60 kg")
        assertEquals("$told", DraftState.SAVED, told.drafts)
        val meal = foods().single()
        assertEquals(Triple(at(9), 320.0, NumbersFrom.ESTIMATE), Triple(meal.timeMs, meal.numbers?.kcal, meal.numbers?.from))
        val workout = workouts().single()
        assertEquals(at(10) to at(11), workout.startMs to workout.endMs)
        assertEquals(List(3) { 8 to 60.0 }, lifts.setsOf(workout.id).first().map { it.reps to it.weightKg })

        // Another one reads the chat from the database, as after a restart.
        assertTrue(assistant().undo(told.id))
        assertTrue(foods().isEmpty())
        assertTrue(workouts().isEmpty())
        assertTrue(lifts.sets(0, Long.MAX_VALUE).first().isEmpty())
        assertTrue((app.band.store as PersonalStore).personal(PersonalKind.FOOD).first().isEmpty())
    }

    @Test fun `one entry can be taken back, and what was changed by hand stays`() = runBlocking {
        val assistant = assistant()
        reads(
            item("meal", "eggs at 9", """"start":"9","start_half":"am","food":{"kcal":200,"protein_g":14,"carbs_g":2,"fat_g":15}"""),
            item("meal", "rice at 13", """"start":"13","food":{"kcal":400,"protein_g":8,"carbs_g":88,"fat_g":1}"""),
        )
        val told = assistant.say("eggs at 9, rice at 13")
        assertEquals("$told", listOf("eggs", "rice"), foods().map { it.what.substringBefore(" ") })
        assistant.leaveOut(told.id, told.reply!!.drafts.first())
        assertEquals(listOf(at(13)), foods().map { it.timeMs })
        app.foods.saveFood(foods().single().let { it.copy(numbers = FoodNumbers(kcal = 500.0)) })
        assistant.undo(told.id)
        assertEquals(500.0, foods().single().numbers?.kcal)
    }
}
