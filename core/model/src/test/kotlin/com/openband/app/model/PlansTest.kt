package com.openband.app.model

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class PlansTest {
    private val first = LocalDate.of(2026, 3, 1)
    private val days = (0L..5L).map { DailyMetrics(first.plusDays(it), coverage = 1.0) }

    @Test fun `only rest days the person asked for are left out`() {
        assertEquals(days, days.forUsual(listOf(RestPeriod(first, null))))
        val ill = RestPeriod(first.plusDays(1), first.plusDays(2), leaveOutOfUsual = true)
        assertEquals(listOf(1, 4, 5, 6), days.forUsual(listOf(ill)).map { it.date.dayOfMonth })
        assertEquals(listOf(1), days.forUsual(listOf(ill.copy(to = null))).map { it.date.dayOfMonth })
    }
}
