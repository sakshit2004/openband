package com.openband.app.band

/** One notification from the standard Bluetooth heart-rate channel (0x2A37). */
internal data class HeartRatePacket(val bpm: Int, val rrMs: List<Int>) {
    companion object {
        /**
         * Returns null for a packet too short to hold what its flags promise.
         *
         * The Bluetooth standard counts beat intervals in 1/1024 s, but the Whoop 5.0 is reported to send
         * milliseconds, so they are not converted. The sensor-contact flags are ignored because nobody has
         * checked whether this band sets them correctly. The store also keeps the original bytes, so past
         * recordings can be decoded again if either turns out differently.
         */
        fun decode(data: ByteArray): HeartRatePacket? {
            fun u8(i: Int) = data[i].toInt() and 0xFF
            fun u16(i: Int) = u8(i) or (u8(i + 1) shl 8)

            if (data.size < 2) return null
            val flags = u8(0)
            val wideBpm = flags and 0x01 != 0
            val hasEnergy = flags and 0x08 != 0
            val hasIntervals = flags and 0x10 != 0

            var next = if (wideBpm) 3 else 2
            if (data.size < next) return null
            val bpm = if (wideBpm) u16(1) else u8(1)
            if (hasEnergy) next += 2
            if (data.size < next) return null

            val rr = if (hasIntervals) (next until data.size - 1 step 2).map(::u16).filter { it > 0 } else emptyList()
            return HeartRatePacket(bpm, rr)
        }
    }
}
