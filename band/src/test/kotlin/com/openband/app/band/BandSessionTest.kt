package com.openband.app.band

import com.openband.app.model.BandState
import com.openband.app.model.BlockReason
import com.openband.app.model.HeartSample
import com.openband.app.model.Measurement
import com.openband.app.model.MeasurementKind
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE

/** Runs in simulated time, so a whole night takes a moment. */
@OptIn(ExperimentalCoroutinesApi::class)
class BandSessionTest {
    private val saved = mutableListOf<HeartSample>()
    private val measured = mutableListOf<Measurement>()
    private val states = mutableListOf<BandState>()
    private var ownPieces = 0
    private var diskFull = false

    private fun keep(packets: List<RawPacket>) {
        saved += packets.mapNotNull { it.sample }
        measured += packets.flatMap { it.measurements }
        ownPieces += packets.count { it.channel == "fd4b0004" }
    }

    private fun TestScope.record(band: SimulatedBand, listener: ConnectionListener? = null) = backgroundScope.launch {
        BandSession(
            bandName = "Test",
            transport = band,
            sink = SampleSink(
                save = { if (diskFull) error("disk full") else keep(it) },
                publish = {},
                onSaveFailed = {},
            ),
            onState = { if (states.lastOrNull() != it) states += it },
            now = { currentTime },
            elapsed = { currentTime },
            listener = listener,
        ).run()
    }

    private fun gaps(until: Long) = findGaps(saved.asSequence().map { it.timeMs }, 0, until)

    @Test fun `records a whole night with one connection`() = runTest {
        val band = SimulatedBand(backgroundScope)
        record(band)
        advanceTimeBy(8 * HOUR)
        assertEquals(8 * 3600.0, saved.size.toDouble(), 15.0)
        assertEquals(listOf(1000), saved.first().rrMs)
        assertEquals(1, band.attempts.size)
        assertEquals(BandState.Connected("Test", 80, receiving = true), states.last())
        assertTrue(gaps(currentTime).isEmpty())
    }

    @Test fun `reconnects when the band comes back and leaves one gap`() = runTest {
        val band = SimulatedBand(backgroundScope)
        record(band)
        advanceTimeBy(HOUR)
        band.leave()
        advanceTimeBy(2 * HOUR)
        assertEquals(BandState.Reconnecting(sinceMs = HOUR), states.last())
        band.inRange.value = true
        advanceTimeBy(HOUR)
        val gap = gaps(currentTime).single()
        assertEquals(2.0 * HOUR, gap.durationMs.toDouble(), 5_000.0)
        assertEquals(1, band.openConnections)
    }

    @Test fun `survives frequent drops without leaking connections`() = runTest {
        val band = SimulatedBand(backgroundScope)
        record(band)
        repeat(100) {
            advanceTimeBy(3 * MINUTE)
            band.leave()
            advanceTimeBy(20_000)
            band.inRange.value = true
        }
        advanceTimeBy(MINUTE)
        assertEquals(1, band.openConnections)
        assertEquals(100, gaps(currentTime).size)
        assertEquals(BandState.Connected("Test", 80, receiving = true), states.last())
    }

    @Test fun `off the wrist is shown, and recording goes on when it is worn again`() = runTest {
        val band = SimulatedBand(backgroundScope)
        record(band)
        advanceTimeBy(MINUTE)
        band.worn = false
        advanceTimeBy(MINUTE)
        assertEquals(BandState.Connected("Test", 80, receiving = false), states.last())
        advanceTimeBy(8 * HOUR)
        // Restarts the link in case it is dead, but not over and over.
        assertTrue("${band.attempts.size} attempts", band.attempts.size in 5..30)
        band.worn = true
        advanceTimeBy(MINUTE)
        assertEquals(BandState.Connected("Test", 80, receiving = true), states.last())
    }

    @Test fun `a tap that isn't a mark is only kept as a packet`() = runTest {
        val band = SimulatedBand(backgroundScope)
        var mark = false
        record(
            band,
            object : ConnectionListener {
                override fun connected(connection: BandConnection) = Unit
                override fun disconnected(connection: BandConnection) = Unit
                override fun frame(frame: ByteArray) = mark
            },
        )
        advanceTimeBy(MINUTE)
        band.report(eventFrame(14))
        advanceTimeBy(MINUTE)
        assertEquals(emptyList<Measurement>(), measured)
        assertEquals("both pieces of the packet", 2, ownPieces)
        mark = true
        band.report(eventFrame(14))
        advanceTimeBy(MINUTE)
        assertEquals(listOf(MeasurementKind.TAP), measured.map { it.kind })
        assertEquals(4, ownPieces)
    }

    @Test fun `a band that says it was taken off is left alone`() = runTest {
        val band = SimulatedBand(backgroundScope)
        record(band)
        advanceTimeBy(MINUTE)
        band.worn = false
        band.report(eventFrame(10))
        advanceTimeBy(25 * MINUTE)
        assertEquals(1, band.attempts.size)
        band.report(eventFrame(9))
        band.worn = true
        advanceTimeBy(MINUTE)
        assertEquals(1, band.attempts.size)
        assertEquals(BandState.Connected("Test", 80, receiving = true), states.last())
        assertEquals(listOf(0.0, 1.0), measured.filter { it.kind == MeasurementKind.ON_WRIST }.map { it.value })
    }

    @Test fun `events don't hide a heart-rate channel that died`() = runTest {
        val band = SimulatedBand(backgroundScope)
        record(band)
        advanceTimeBy(MINUTE)
        band.worn = false
        repeat(3) {
            band.report(eventFrame(3))
            advanceTimeBy(MINUTE)
        }
        assertEquals(2, band.attempts.size)
    }

    @Test fun `pauses while Bluetooth is off`() = runTest {
        val band = SimulatedBand(backgroundScope)
        record(band)
        advanceTimeBy(MINUTE)
        band.blocker.value = Blocker.BluetoothOff
        runCurrent()
        assertEquals(BandState.Blocked(BlockReason.BLUETOOTH_OFF), states.last())
        assertEquals(0, band.openConnections)
        band.blocker.value = null
        advanceTimeBy(MINUTE)
        assertEquals(BandState.Connected("Test", 80, receiving = true), states.last())
    }

    @Test fun `keeps asking for pairing until it works`() = runTest {
        val band = SimulatedBand(backgroundScope).apply { refusesPairing = true }
        record(band)
        advanceTimeBy(HOUR)
        assertEquals(listOf(BandState.Connecting("Test"), BandState.Blocked(BlockReason.PAIRING_FAILED)), states)
        band.refusesPairing = false
        advanceTimeBy(2 * MINUTE)
        assertEquals(BandState.Connected("Test", 80, receiving = true), states.last())
    }

    @Test fun `stopping saves the last few samples`() = runTest {
        val band = SimulatedBand(backgroundScope)
        val job = record(band)
        advanceTimeBy(14_600)
        job.cancelAndJoin()
        assertEquals(14, saved.size)
        assertEquals(0, band.openConnections)
    }

    @Test fun `samples wait while the phone can't save them`() = runTest {
        diskFull = true
        record(SimulatedBand(backgroundScope))
        advanceTimeBy(HOUR)
        assertTrue(saved.isEmpty())
        diskFull = false
        advanceTimeBy(MINUTE)
        assertTrue(gaps(currentTime).isEmpty())
    }
}
