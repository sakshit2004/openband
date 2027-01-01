package com.openband.app.band

import com.openband.app.model.Measurement
import com.openband.app.model.MeasurementKind
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

private const val START = 0xAA.toByte()
private const val HEADER = 8
private const val EVENT = 48
private const val SOURCE = "band"

/** Something the band reported by itself. */
internal enum class BandEvent(val code: Int) {
    Battery(3),
    WristOn(9),
    WristOff(10),
    Tap(14),
}

/**
 * Puts the band's own packets back together from the pieces Bluetooth splits them into, and drops damaged ones.
 * Use one per channel.
 *
 * A packet is AA 01, length u16, header u16, CRC-16 of those 6 bytes, a body, and the CRC-32 of the body.
 */
internal class FrameJoiner {
    private var buffer = ByteArray(0)

    fun feed(piece: ByteArray): List<ByteArray> {
        buffer += piece
        val frames = mutableListOf<ByteArray>()
        while (true) {
            val start = buffer.indexOf(START)
            buffer = if (start < 0) ByteArray(0) else buffer.copyOfRange(start, buffer.size)
            if (buffer.size < HEADER) return frames
            // Checked before waiting for the rest, so a stray AA can't make us wait for a made-up length.
            if (buffer.u16(6) != crc16(buffer, 6)) {
                buffer = buffer.copyOfRange(1, buffer.size)
                continue
            }
            val size = buffer.u16(2) + HEADER
            if (buffer.size < size) return frames
            val frame = buffer.copyOf(size)
            val intact = size >= HEADER + 5 && frame.i32(size - 4) == crc32(frame, HEADER, size - 4)
            if (intact) frames += frame
            buffer = buffer.copyOfRange(if (intact) size else 1, buffer.size)
        }
    }
}

/** Wraps [body] as a packet for the band. */
internal fun frameOf(body: ByteArray): ByteArray {
    val buffer = ByteBuffer.allocate(HEADER + body.size + 4).order(ByteOrder.LITTLE_ENDIAN)
    buffer.put(START).put(1).putShort((body.size + 4).toShort()).put(0).put(1)
    buffer.putShort(crc16(buffer.array(), 6).toShort()).put(body).putInt(crc32(body, 0, body.size))
    return buffer.array()
}

/** Returns null for a packet that isn't an event, or an event nobody has identified yet. */
internal fun decodeEvent(frame: ByteArray): BandEvent? {
    if (frame.size < 24 || frame[HEADER].toInt() != EVENT) return null
    return BandEvent.entries.firstOrNull { it.code == frame[10].toInt() }
}

/**
 * What an event says, dated with when the phone received it, like the heart samples. The band's own clock is in the
 * stored packet, but nobody has checked how accurate it is.
 */
internal fun measurementOf(event: BandEvent, timeMs: Long): Measurement? = when (event) {
    BandEvent.WristOn -> Measurement(timeMs, MeasurementKind.ON_WRIST, 1.0, SOURCE)
    BandEvent.WristOff -> Measurement(timeMs, MeasurementKind.ON_WRIST, 0.0, SOURCE)
    BandEvent.Tap -> Measurement(timeMs, MeasurementKind.TAP, 1.0, SOURCE)
    // Where the percentage sits in this packet isn't known yet.
    BandEvent.Battery -> null
}

private fun ByteArray.u16(at: Int) = (this[at].toInt() and 0xFF) or ((this[at + 1].toInt() and 0xFF) shl 8)

private fun ByteArray.i32(at: Int) = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN).getInt(at)

private fun crc32(data: ByteArray, from: Int, to: Int) = CRC32().apply { update(data, from, to - from) }.value.toInt()

private fun crc16(data: ByteArray, size: Int): Int {
    var crc = 0xFFFF
    for (i in 0 until size) {
        crc = crc xor (data[i].toInt() and 0xFF)
        repeat(8) { crc = if (crc and 1 != 0) (crc shr 1) xor 0xA001 else crc shr 1 }
    }
    return crc
}
