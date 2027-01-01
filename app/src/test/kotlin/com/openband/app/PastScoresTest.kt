package com.openband.app

import com.openband.app.model.*
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What the person enters must not quietly change what was scored before. With the real formulas and storage, on made-up nights. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PastScoresTest {
    private val app get() = RuntimeEnvironment.getApplication() as OpenBandApplication
    private val zone = ZoneId.systemDefault()
    private val today: LocalDate = LocalDate.now()

    /** Without today, which goes on while the test runs. */
    private fun days() = runBlocking { app.store.daily(today.minusDays(60), today.minusDays(1)).first() }
    private fun workouts() = runBlocking { app.store.workouts(0, Long.MAX_VALUE).first() }

    @Before fun fifteenDays() = runBlocking {
        app.store.deleteEverything()
        app.store.saveProfile(UserProfile(birthYear = 1990, weightKg = 70.0))
        val random = Random(1)
        fun at(date: LocalDate, hour: Int) = date.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
        // Ends yesterday, so that nothing depends on the time at which the test runs.
        for (back in 15 downTo 1) {
            val date = today.minusDays(back.toLong())
            val ill = back in 4..6
            fun rate(from: Long, to: Long, bpm: Int, spread: Int) = (from until to step 5_000).mapIndexed { i, t ->
                val b = bpm + i / 60 % 3 + back % 4
                HeartSample(t, b, List(5) { 60_000 / b + random.nextInt(-spread, spread + 1) })
            }
            app.store.addSamples(
                rate(at(date.minusDays(1), 23), at(date, 7), if (ill) 66 else 52, if (ill) 15 else 45) +
                    rate(at(date, 7), at(date, 17), 78, 25) + rate(at(date, 17), at(date, 18), 150, 8) + rate(at(date, 18), at(date, 23), 76, 30),
            )
        }
        app.updateScores()
        assertEquals("Not every night was found", 15, days().count { it.sleep != null })
    }

    /** The app scores again on its own after the change. */
    private fun waitUntil(what: String, reached: () -> Boolean) {
        repeat(600) { if (reached()) return; Thread.sleep(50) }
        throw AssertionError(what)
    }

    @Test fun `leaving rest days out and taking them back in returns the very same scores`() = runBlocking {
        val before = days()
        val usual = app.engine.usualRanges(before)
        val id = app.plans.saveRest(RestPeriod(today.minusDays(6), today.minusDays(4), leaveOutOfUsual = true))
        waitUntil("Nothing changed without the ill days") { days().last().recovery != before.last().recovery }
        val rest = app.plans.rests().first().single()
        assertNotEquals(usual, app.engine.usualRanges(days().forUsual(listOf(rest))))
        app.plans.saveRest(rest.copy(leaveOutOfUsual = false))
        waitUntil("The scores did not return: ${before.zip(days()).filter { (a, b) -> a != b }}") { days() == before }
        assertEquals(usual, app.engine.usualRanges(days().forUsual(app.plans.rests().first())))

        app.plans.saveRest(rest)
        waitUntil("Nothing changed the second time") { days().last().recovery != before.last().recovery }
        app.plans.deleteRest(id)
        waitUntil("The scores did not return after removing the rest") { days() == before }
        assertTrue(app.plans.rests().first().isEmpty())
    }

    @Test fun `a new weight changes no score and no workout`() = runBlocking {
        val before = days() to workouts()
        assertEquals(15, before.second.size)
        app.store.saveProfile(app.store.profile().first().copy(weightKg = 95.0))
        app.updateScores()
        assertEquals(before, days() to workouts())
    }
}
