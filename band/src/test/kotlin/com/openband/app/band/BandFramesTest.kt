package com.openband.app.band

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private fun hex(text: String) = text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

/** Made-up packets, with the same layout as the real ones. */
private val WRIST_ON = hex("aa011000000021113000090000a5186a0000000072c87dba")
private val BATTERY =
    hex("aa01250000002edd3000030000a5186a0000150002a00100005a0a0000000000100c2c003c00000000b8ebf1b0")

/** [WRIST_ON] with another event number. */
internal fun eventFrame(code: Int): ByteArray {
    val frame = WRIST_ON.copyOf()
    frame[10] = code.toByte()
    val crc = CRC32().apply { update(frame, 8, frame.size - 12) }.value.toInt()
    ByteBuffer.wrap(frame).order(ByteOrder.LITTLE_ENDIAN).putInt(frame.size - 4, crc)
    return frame
}

class BandFramesTest {
    @Test fun `reads events`() {
        assertEquals(BandEvent.WristOn, decodeEvent(WRIST_ON))
        assertEquals(BandEvent.Battery, decodeEvent(BATTERY))
        assertEquals(BandEvent.WristOff, decodeEvent(eventFrame(10)))
        assertNull(decodeEvent(eventFrame(99)))
    }

    @Test fun `joins pieces and skips noise and damage`() {
        val damaged = BATTERY.copyOf().also { it[25] = 0 }
        val stream = hex("00aa07") + WRIST_ON + damaged + BATTERY
        for (size in listOf(1, 20, 500)) {
            val joiner = FrameJoiner()
            val frames = stream.toList().chunked(size).flatMap { joiner.feed(it.toByteArray()) }
            assertEquals("pieces of $size", 2, frames.size)
            assertArrayEquals(WRIST_ON, frames[0])
            assertArrayEquals(BATTERY, frames[1])
        }
    }
}
