package com.openband.app

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ZoneLogTest {
    private val home = ZoneId.of("America/Denver")
    private val away = ZoneId.of("Asia/Kolkata")
    private val day = LocalDate.of(2026, 1, 20)
    private val log = ZoneLog(RuntimeEnvironment.getApplication())
    private fun far(date: LocalDate, zone: ZoneId) = log.isFarFromUsual(date.atTime(20, 0).atZone(zone).toInstant().toEpochMilli(), zone)

    @Test fun `usual times don't fit for the first week in a far zone, nor for the first after a long stay`() {
        log.note(day.minusDays(40), home)
        assertFalse(far(day, home))
        log.note(day, away)
        assertTrue(far(day, away))
        assertTrue(far(day.plusDays(5), away))
        assertFalse(far(day.plusDays(9), away))
        log.note(day.plusDays(20), home)
        assertTrue(far(day.plusDays(20), home))
    }

    @Test fun `a short hop or a change of the clocks is no journey`() {
        log.note(day.minusDays(40), home)
        log.note(day, ZoneId.of("America/Chicago"))
        assertFalse(far(day, ZoneId.of("America/Chicago")))
        assertFalse(far(LocalDate.of(2026, 3, 9), ZoneId.of("America/Chicago")))
    }

    @Test fun `a weekend away changes nothing at home`() {
        log.note(day.minusDays(40), home)
        log.note(day, away)
        log.note(day.plusDays(3), home)
        assertFalse(far(day.plusDays(3), home))
    }
}
