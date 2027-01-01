package com.openband.app.band

import com.openband.app.model.RecordingGap
import org.junit.Assert.assertEquals
import org.junit.Test

class GapsTest {
    @Test fun `no samples means one gap`() =
        assertEquals(listOf(RecordingGap(0, 60_000)), findGaps(emptySequence(), 0, 60_000))

    @Test fun `short silences are not gaps`() =
        assertEquals(emptyList<RecordingGap>(), findGaps(sequenceOf(5_000, 15_000, 25_000), 0, 30_000))

    @Test fun `gaps at both ends and in the middle`() = assertEquals(
        listOf(RecordingGap(0, 20_000), RecordingGap(21_000, 50_000), RecordingGap(50_000, 90_000)),
        findGaps(sequenceOf(20_000, 21_000, 50_000), 0, 90_000),
    )
}
