package com.openband.app.band

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HeartRatePacketTest {
    private fun decode(vararg bytes: Int) = HeartRatePacket.decode(ByteArray(bytes.size) { bytes[it].toByte() })

    @Test fun `heart rate without beat intervals`() = assertEquals(HeartRatePacket(60, emptyList()), decode(0x00, 60))

    @Test fun `beat intervals stay in milliseconds`() =
        assertEquals(HeartRatePacket(60, listOf(1000, 812)), decode(0x10, 60, 0xE8, 0x03, 0x2C, 0x03))

    @Test fun `heart rate above 127 is not negative`() = assertEquals(180, decode(0x00, 180)?.bpm)

    @Test fun `wide heart rate and energy field`() =
        assertEquals(HeartRatePacket(300, listOf(1000)), decode(0x19, 0x2C, 0x01, 0xFF, 0xFF, 0xE8, 0x03))

    @Test fun `an interval cut in half is dropped`() =
        assertEquals(HeartRatePacket(60, listOf(1000)), decode(0x10, 60, 0xE8, 0x03, 0x2C))

    @Test fun `packets that are too short are rejected`() {
        assertNull(decode())
        assertNull(decode(0x00))
        assertNull(decode(0x01, 60))
        assertNull(decode(0x08, 60, 1))
    }
}
