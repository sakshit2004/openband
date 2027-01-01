package com.openband.app.ai

import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.*

class FlacTest {
    /** Reads only what [Flac] writes. */
    private class Reader(private val b: ByteArray) {
        var at = 0
        fun bits(n: Int): Int { var v = 0; repeat(n) { v = (v shl 1) or ((b[at / 8].toInt() shr (7 - at % 8)) and 1); at++ }; return v }
        fun signed(n: Int) = bits(n).let { if (it ushr (n - 1) == 1) it - (1 shl n) else it }
        fun samples(): List<Int> {
            val all = mutableListOf<Int>()
            at = 42 * 8
            var frame = 0
            while (at < b.size * 8) {
                assertEquals(0xFFF8, bits(16)); assertEquals(0x7008, bits(16))
                var number = bits(8)
                if (number >= 0x80) { val more = Integer.numberOfLeadingZeros(number.inv() and 0xFF) - 25; number = number and (0x3F shr more); repeat(more) { number = (number shl 6) or (bits(8) and 0x3F) } }
                assertEquals(frame++, number)
                val n = bits(16) + 1; bits(8)
                val order = bits(8) / 2 - 8
                val x = MutableList(order) { signed(16) }
                assertEquals(0b010000, bits(6)); val k = bits(5)
                while (x.size < n) {
                    var high = 0; while (bits(1) == 0) high++
                    val v = (high shl k) or bits(k); val rest = if (v % 2 == 0) v / 2 else -(v + 1) / 2
                    fun p(i: Int) = x[x.size - i]
                    x += rest + when (order) { 0 -> 0; 1 -> p(1); 2 -> 2 * p(1) - p(2); 3 -> 3 * p(1) - 3 * p(2) + p(3); else -> 4 * p(1) - 6 * p(2) + 4 * p(3) - p(4) }
                }
                all += x; at = (at + 7) / 8 * 8 + 16
            }
            return all
        }
    }

    private fun packed(sound: ShortArray): ByteArray = Flac(16_000).apply { sound.toList().chunked(1_600).forEach { add(it.toShortArray(), it.size) }; end() }.bytes()

    @Test fun `gives back every sample`() {
        val random = Random(1)
        val sounds = listOf(
            ShortArray(0), ShortArray(1) { -5 }, ShortArray(9_000), ShortArray(4_097) { if (it % 2 == 0) Short.MAX_VALUE else Short.MIN_VALUE },
            ShortArray(20_000) { random.nextInt(-32768, 32768).toShort() },
            ShortArray(700_000) { (sin(2 * PI * 200 * it / 16_000) * 3_000 + random.nextInt(-20, 20)).toInt().toShort() },
        )
        for (s in sounds) assertEquals(s.map { it.toInt() }, Reader(packed(s)).samples())
        assertTrue(packed(sounds.last()).size < 700_000 * 2 * 0.6)
    }
}
