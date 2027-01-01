package com.openband.app.band

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** A made-up band that sends one packet a second while in range and worn. */
internal class SimulatedBand(private val scope: CoroutineScope) : BandTransport {
    override val blocker = MutableStateFlow<Blocker?>(null)
    val inRange = MutableStateFlow(true)
    var worn = true
    var refusesPairing = false
    var battery: Int? = 80
    val attempts = mutableListOf<Boolean>()
    var openConnections = 0
    private var current: Link? = null

    override suspend fun connect(waitForBand: Boolean): BandConnection {
        attempts += waitForBand
        if (refusesPairing) throw BandLinkException("refused", needsPairing = true)
        if (waitForBand) inRange.first { it } else if (!inRange.value) throw BandLinkException("not found")
        delay(500)
        openConnections++
        return Link().also { current = it }
    }

    fun leave() {
        inRange.value = false
        current?.packets?.close()
    }

    /** Sends one of the band's own packets, split in two as Bluetooth may do. */
    fun report(frame: ByteArray) {
        current?.packets?.trySend(Notification("fd4b0004", frame.copyOfRange(0, 9)))
        current?.packets?.trySend(Notification("fd4b0004", frame.copyOfRange(9, frame.size)))
    }

    inner class Link : BandConnection {
        override val packets = Channel<Notification>(600)
        private var open = true
        private val sender: Job = scope.launch {
            while (true) {
                delay(1_000)
                if (worn) packets.trySend(Notification("2a37", byteArrayOf(0x10, 60, 0xE8.toByte(), 0x03)))
            }
        }

        override suspend fun batteryPercent() = battery
        override val canBuzz = true
        override suspend fun buzz(pulses: Int) = true

        override fun close() {
            if (open) openConnections--
            open = false
            sender.cancel()
            packets.close()
        }
    }
}
