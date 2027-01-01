package com.openband.app.metrics

import com.openband.app.model.HeartSample
import com.openband.app.model.Measurement
import com.openband.app.model.MeasurementKind

/** A time the phone was unlocked. Someone using it is awake. */
data class PhoneUse(val startMs: Long, val endMs: Long) {
    companion object {
        /** Recording holes longer than this may hide the phone being put down, so use isn't carried over them. */
        private const val UNKNOWN_AFTER_MS = 10 * MINUTE

        /** [samples] must be clean. A use that was never seen ending stops where the recording does. */
        fun from(signals: List<Measurement>, samples: List<HeartSample>): List<PhoneUse> {
            if (samples.isEmpty()) return emptyList()
            val holes = samples.zipWithNext().filter { (a, b) -> b.timeMs - a.timeMs > UNKNOWN_AFTER_MS }.map { it.first.timeMs }
            fun knownUntil(from: Long) = holes.firstOrNull { it >= from } ?: maxOf(from, samples.last().timeMs)
            val out = ArrayList<PhoneUse>()
            var since: Long? = null
            fun close(at: Long) {
                since?.let { out += PhoneUse(it, minOf(at, knownUntil(it))) }
                since = null
            }
            for (m in signals.filter { it.kind == MeasurementKind.PHONE_IN_USE }.sortedBy { it.timeMs }) {
                if (m.value >= 0.5) {
                    // Said again after a restart: the earlier use may have ended unseen.
                    if (since?.let { knownUntil(it) < m.timeMs } == true) close(m.timeMs)
                    if (since == null) since = m.timeMs
                } else close(m.timeMs)
            }
            close(Long.MAX_VALUE)
            return out
        }

        /** Joins uses with less than [within] between them. Expects them in order. */
        internal fun joined(uses: List<PhoneUse>, within: Long): List<PhoneUse> {
            val out = ArrayList<PhoneUse>()
            for (u in uses) {
                val last = out.lastOrNull()
                if (last != null && u.startMs - last.endMs < within) {
                    out[out.lastIndex] = PhoneUse(last.startMs, maxOf(last.endMs, u.endMs))
                } else out += u
            }
            return out
        }
    }
}
