package com.openband.app.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ModelsTest {
    @Test fun `asleep time leaves out awake spans`() {
        val night = SleepSession(
            0, 100,
            listOf(StageSpan(0, 60, SleepStage.LIGHT), StageSpan(60, 70, SleepStage.AWAKE), StageSpan(70, 100, SleepStage.REM)),
            confidence = 0.5,
        )
        assertEquals(90L, night.asleepMs)
        assertEquals(100L, night.inBedMs)
    }

    @Test fun `asleep time is unknown without stages`() {
        assertNull(SleepSession(0, 100, confidence = 0.2).asleepMs)
    }

    @Test fun `bad ranges and fractions are rejected`() {
        assertThrows(IllegalArgumentException::class.java) { RecordingGap(10, 5) }
        assertThrows(IllegalArgumentException::class.java) { SleepSession(0, 1, confidence = 1.5) }
    }

    @Test fun `a heart rate falls in the highest zone it reaches`() {
        val zones = HeartZones(listOf(100, 120, 140, 160, 180), 200, false)
        assertNull(zones.zoneOf(99))
        assertEquals(1, zones.zoneOf(100))
        assertEquals(3, zones.zoneOf(159))
        assertEquals(5, zones.zoneOf(210))
    }

    @Test fun `an insight without evidence is rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            Insight("a", 0, "t", "b", InsightConfidence.LOW, evidence = emptyList())
        }
    }
}
