package com.openband.app.band

import com.openband.app.model.BandState
import com.openband.app.model.BlockReason
import com.openband.app.model.HeartSample
import com.openband.app.model.Measurement
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Keeps one band connected and passes on its live heart rate, until cancelled.
 *
 * Every failure leads back to another attempt, because a missed night can't be recovered later:
 * the band doesn't release what it stored while disconnected.
 */
internal class BandSession(
    private val bandName: String?,
    private val transport: BandTransport,
    private val sink: SampleSink,
    private val onState: (BandState) -> Unit,
    /** Wall clock, used to date samples. */
    private val now: () -> Long,
    /** A clock that never jumps, used to measure waits. */
    private val elapsed: () -> Long,
    private val listener: ConnectionListener? = null,
) {
    private var failures = 0
    private var silenceLimitMs = MIN_SILENCE_LIMIT_MS
    private var lastSampleMs = 0L
    private var pairingRefused = false

    /** When the link dropped, or null before the first connection. */
    private var lostAtMs: Long? = null

    suspend fun run() {
        // collectLatest cancels the connection as soon as Bluetooth is switched off.
        transport.blocker.distinctUntilChanged().collectLatest { blocker ->
            when (blocker) {
                Blocker.BluetoothOff -> onState(BandState.Blocked(BlockReason.BLUETOOTH_OFF))
                Blocker.MissingPermission -> onState(BandState.Blocked(BlockReason.PERMISSION_MISSING))
                null -> {
                    failures = 0
                    stayConnected()
                }
            }
        }
    }

    private suspend fun stayConnected() {
        while (true) {
            val connection = connect()
            if (connection == null) {
                failures++
                delay((1_000L shl failures.coerceAtMost(6)).coerceAtMost(MAX_RETRY_DELAY_MS))
                continue
            }
            try {
                listener?.connected(connection)
                listen(connection)
            } finally {
                listener?.disconnected(connection)
                connection.close()
                lostAtMs = now()
                sink.flush()
            }
            // Also covers a band that accepts the connection and drops it again at once.
            failures++
            delay(RECONNECT_DELAY_MS)
        }
    }

    /** Tries directly at first, because that is faster. After that, waits for the band to come back in range. */
    private suspend fun connect(): BandConnection? {
        val waitForBand = failures >= DIRECT_ATTEMPTS
        if (waitForBand && lostAtMs == null) lostAtMs = now()
        // Keep asking for pairing until a connection works, instead of flickering between the two.
        if (!pairingRefused) onState(lostAtMs?.let(BandState::Reconnecting) ?: BandState.Connecting(bandName))
        return try {
            // Waiting is restarted now and then, since some phones silently forget a pending connection.
            withTimeoutOrNull(if (waitForBand) WAIT_RESTART_MS else DIRECT_TIMEOUT_MS) {
                transport.connect(waitForBand)
            }?.also { pairingRefused = false }
        } catch (e: BandLinkException) {
            if (e.needsPairing) {
                pairingRefused = true
                onState(BandState.Blocked(BlockReason.PAIRING_FAILED))
            }
            null
        }
    }

    /** Returns when the band disconnects, or has sent no heart rate for so long that the link may be dead. */
    @OptIn(ExperimentalCoroutinesApi::class) // For onTimeout.
    private suspend fun listen(connection: BandConnection) {
        val joiners = mutableMapOf<String, FrameJoiner>()
        var battery = connection.batteryPercent()
        var batteryReadAt = elapsed()
        var quietSince = elapsed()
        var lastHeartRateAt: Long? = null
        var offWrist = false
        onState(BandState.Connected(bandName, battery, receiving = false))

        while (true) {
            // withTimeoutOrNull would lose a packet that arrives just as the time runs out.
            val result = select {
                connection.packets.onReceiveCatching { it }
                onTimeout(QUIET_AFTER_MS) { null }
            }
            val at = elapsed()
            if (result != null) {
                val packet = result.getOrNull() ?: return
                val time = nextTimestamp()
                var sample: HeartSample? = null
                val measurements = mutableListOf<Measurement>()
                if (packet.channel == HEART_RATE_CHANNEL) {
                    quietSince = at
                    // A heart rate of 0 means the band couldn't measure one.
                    sample = HeartRatePacket.decode(packet.bytes)?.takeIf { it.bpm > 0 }
                        ?.let { HeartSample(time, it.bpm, it.rrMs) }
                } else {
                    for (frame in joiners.getOrPut(packet.channel, ::FrameJoiner).feed(packet.bytes)) {
                        val counts = listener?.frame(frame) ?: true
                        val event = decodeEvent(frame) ?: continue
                        if (counts) measurementOf(event, time)?.let(measurements::add)
                        when (event) {
                            BandEvent.WristOff -> offWrist = true
                            BandEvent.WristOn -> {
                                offWrist = false
                                quietSince = at
                                silenceLimitMs = MIN_SILENCE_LIMIT_MS
                            }
                            else -> Unit
                        }
                    }
                }
                if (sample != null) {
                    lastHeartRateAt = at
                    offWrist = false
                    failures = 0
                    silenceLimitMs = MIN_SILENCE_LIMIT_MS
                }
                sink.add(RawPacket(time, packet.channel, packet.bytes, sample, measurements))
            }
            // A band that said it was taken off has a reason to be silent. It is still checked now and then,
            // in case the message about putting it back on got lost.
            if (at - quietSince >= if (offWrist) MAX_SILENCE_LIMIT_MS else silenceLimitMs) {
                // Each fruitless restart doubles the wait before the next one.
                silenceLimitMs = (silenceLimitMs * 2).coerceAtMost(MAX_SILENCE_LIMIT_MS)
                return
            }
            if (at - batteryReadAt >= BATTERY_EVERY_MS) {
                battery = connection.batteryPercent() ?: battery
                batteryReadAt = at
            }
            val receiving = lastHeartRateAt?.let { at - it < QUIET_AFTER_MS } ?: false
            onState(BandState.Connected(bandName, battery, receiving))
        }
    }

    /** Two packets can arrive in the same millisecond, and the store holds one sample per millisecond. */
    private fun nextTimestamp(): Long {
        val time = now()
        lastSampleMs = if (time == lastSampleMs) time + 1 else time
        return lastSampleMs
    }

    companion object {
        const val DIRECT_ATTEMPTS = 2
        const val DIRECT_TIMEOUT_MS = 30_000L
        const val WAIT_RESTART_MS = 15 * 60_000L
        const val RECONNECT_DELAY_MS = 1_000L
        const val MAX_RETRY_DELAY_MS = 60_000L
        const val QUIET_AFTER_MS = 10_000L
        const val MIN_SILENCE_LIMIT_MS = 2 * 60_000L
        const val MAX_SILENCE_LIMIT_MS = 30 * 60_000L
        const val BATTERY_EVERY_MS = 10 * 60_000L
    }
}
