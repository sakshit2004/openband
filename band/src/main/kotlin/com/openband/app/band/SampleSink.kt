package com.openband.app.band

import com.openband.app.model.HeartSample
import com.openband.app.model.Measurement
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** One notification exactly as the band sent it, and what this version of the app reads in it, if anything. */
internal class RawPacket(
    val timeMs: Long,
    val channel: String,
    val bytes: ByteArray,
    val sample: HeartSample? = null,
    val measurements: List<Measurement> = emptyList(),
)

/**
 * Passes each sample on at once, and saves packets in small batches to spare the phone's storage.
 * If the phone kills the app, at most the last batch is lost.
 */
internal class SampleSink(
    private val save: suspend (List<RawPacket>) -> Unit,
    private val publish: (HeartSample) -> Unit,
    private val onSaveFailed: (Exception) -> Unit,
) {
    private val pending = ArrayDeque<RawPacket>()

    suspend fun add(packet: RawPacket) {
        packet.sample?.let(publish)
        pending += packet
        if (pending.size % BATCH == 0) flush()
    }

    /** Runs to the end even while recording is being stopped. After a failure, the packets wait for the next try. */
    suspend fun flush() = withContext(NonCancellable) {
        if (pending.isEmpty()) return@withContext
        try {
            save(pending.toList())
            pending.clear()
        } catch (e: Exception) {
            onSaveFailed(e)
            while (pending.size > MAX_PENDING) pending.removeFirst()
        }
    }

    companion object {
        const val BATCH = 10
        const val MAX_PENDING = 6 * 60 * 60
    }
}
