package com.openband.app.model

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LoggingTest {
    private val monday = LocalDate.of(2026, 3, 2)

    @Test fun `a sum says how many meals have no number`() {
        val foods = listOf(FoodEntry(1, "Oats", FoodNumbers(kcal = 300.0)), FoodEntry(2, "Soup"), FoodEntry(3, "Rice", FoodNumbers(kcal = 200.0, proteinG = 4.0)))
        assertEquals(FoodSum(500.0, 1), foods.sumOf(FoodNumbers::kcal))
        assertEquals(FoodSum(null, 3), foods.sumOf(FoodNumbers::fatG))
    }

    @Test fun `medicine times follow the weekdays`() {
        val medicine = Medicine("A", times = listOf(LocalTime.of(20, 0), LocalTime.of(8, 0)), weekdays = setOf(DayOfWeek.MONDAY), addedMs = 1)
        assertEquals(listOf(LocalTime.of(8, 0), LocalTime.of(20, 0)), medicine.timesOn(monday))
        assertTrue(medicine.timesOn(monday.plusDays(1)).isEmpty())
        assertTrue(medicine.copy(archived = true).timesOn(monday).isEmpty())
    }

    @Test fun `a plan has sessions only within its weeks`() {
        val sessions = (1..2).map { PlannedSession(it, DayOfWeek.WEDNESDAY, type = "Running", minutes = 20 * it) }
        val plan = TrainingPlan("Start running", monday, 2, sessions)
        assertEquals(listOf(20), plan.sessionsOn(monday.plusDays(2)).map { it.minutes })
        assertEquals(listOf(40), plan.sessionsOn(monday.plusDays(9)).map { it.minutes })
        assertTrue(listOf(-5L, 1L, 16L).all { plan.sessionsOn(monday.plusDays(it)).isEmpty() })
    }
}
