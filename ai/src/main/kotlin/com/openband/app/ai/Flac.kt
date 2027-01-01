package com.openband.app.ai

import java.io.ByteArrayOutputStream

/**
 * Packs 16-bit sound of one channel to about half its size without losing anything, as FLAC (RFC 9639). Written here so
 * that a recording doesn't depend on the encoder a phone happens to have. Used from one thread, except [bytes].
 */
internal class Flac(private val rate: Int) {
    private val out = ByteArrayOutputStream()
    private val block = IntArray(BLOCK)
    private var filled = 0
    private var frame = 0

    init {
        val info = Bits()
        info.put(0x664C6143, 32) // fLaC
        info.put(0x80, 8); info.put(34, 24) // The only header block, with its size.
        info.put(BLOCK, 16); info.put(BLOCK, 16)
        info.put(0, 24); info.put(0, 24) // Frame sizes, unknown.
        info.put(rate, 20); info.put(0, 3); info.put(15, 5)
        // The number of samples and their checksum are unknown while recording.
        info.put(0, 4); info.put(0, 32); repeat(4) { info.put(0, 32) }
        out.write(info.bytes())
    }

    fun add(samples: ShortArray, n: Int) {
        for (i in 0 until n) { block[filled++] = samples[i].toInt(); if (filled == BLOCK) write() }
    }

    /** Also takes in the last, shorter piece. Nothing can be added after it. */
    fun end() { if (filled > 0) write() }

    fun bytes(): ByteArray = synchronized(out) { out.toByteArray() }

    private fun write() {
        val n = filled
        val bits = Bits()
        bits.put(0xFFF8, 16)
        bits.put(7, 4); bits.put(0, 4) // The block size follows in 16 bits, the rate is in the header.
        bits.put(0, 4); bits.put(4, 3); bits.put(0, 1) // One channel, 16 bits.
        number(bits, frame++)
        bits.put(n - 1, 16)
        bits.put(crc(bits.bytes(), 0x07, 8), 8)

        // Each order predicts a sample from the ones before it. What is left over is small for speech.
        var left = block.copyOf(n)
        var best = left; var order = 0; var least = Long.MAX_VALUE
        for (o in 0..minOf(4, n - 1)) {
            if (o > 0) left = IntArray(n) { if (it < o) 0 else left[it] - left[it - 1] }
            var sum = 0L
            for (i in o until n) sum += kotlin.math.abs(left[i])
            if (sum < least) { least = sum; best = left; order = o }
        }
        bits.put(8 + order, 7); bits.put(0, 1)
        for (i in 0 until order) bits.put(block[i], 16)
        // Five bits for the parameter of the one part all of it is in.
        bits.put(1, 2); bits.put(0, 4)
        val k = (0..30).minBy { k -> var size = 0L; for (i in order until n) size += (zigzag(best[i]) ushr k) + 1 + k; size }
        bits.put(k, 5)
        for (i in order until n) { val v = zigzag(best[i]); bits.zeros((v ushr k).toInt()); bits.put(1, 1); bits.put((v and ((1L shl k) - 1)).toInt(), k) }
        bits.fill()
        bits.put(crc(bits.bytes(), 0x8005, 16), 16)
        synchronized(out) { out.write(bits.bytes()) }
        filled = 0
    }

    private fun zigzag(v: Int): Long = if (v >= 0) v * 2L else -v * 2L - 1

    /** Written the way UTF-8 writes a character. */
    private fun number(bits: Bits, v: Int) {
        if (v < 0x80) { bits.put(v, 8); return }
        var more = 1
        while (v ushr (6 * more + 6 - more) != 0) more++
        bits.put(((0xFF00 ushr (more + 1)) and 0xFF) or (v ushr (6 * more)), 8)
        for (i in more - 1 downTo 0) bits.put(0x80 or ((v ushr (6 * i)) and 0x3F), 8)
    }

    private fun crc(bytes: ByteArray, polynomial: Int, width: Int): Int {
        var c = 0
        for (b in bytes) {
            c = c xor ((b.toInt() and 0xFF) shl (width - 8))
            repeat(8) { c = if (c and (1 shl (width - 1)) != 0) (c shl 1) xor polynomial else c shl 1 }
            c = c and ((1 shl width) - 1)
        }
        return c
    }

    private class Bits {
        private val done = ByteArrayOutputStream()
        private var byte = 0
        private var used = 0
        fun put(value: Int, count: Int) {
            for (i in count - 1 downTo 0) { byte = (byte shl 1) or ((value ushr i) and 1); if (++used == 8) { done.write(byte); byte = 0; used = 0 } }
        }
        fun zeros(count: Int) { repeat(count) { put(0, 1) } }
        fun fill() { while (used != 0) put(0, 1) }
        fun bytes(): ByteArray = done.toByteArray()
    }

    private companion object { const val BLOCK = 4096 }
}
