package com.openband.app.band

import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.flow.Flow

/** Why the phone can't use Bluetooth at the moment. */
internal enum class Blocker { BluetoothOff, MissingPermission }

/** The Bluetooth operations a recording needs. Tests replace this with a simulated band. */
internal interface BandTransport {
    /** The current blocker, or null while Bluetooth is usable. */
    val blocker: Flow<Blocker?>

    /**
     * Connects and turns on notifications. Suspends until both are done. Heart rate is required, while the band's
     * own channels are added only if it is paired and allows them.
     *
     * @param waitForBand false tries once, now. True waits, at low power, until the band is in range.
     * @throws BandLinkException if the band can't be reached or refuses.
     */
    suspend fun connect(waitForBand: Boolean): BandConnection
}

/** The short name of the standard heart-rate channel. The band's own channels are called fd4b0003 and so on. */
internal const val HEART_RATE_CHANNEL = "2a37"

/** One Bluetooth notification, exactly as received. */
internal class Notification(val channel: String, val bytes: ByteArray)

internal interface BandConnection {
    /** Everything the band sends. Closes when the band disconnects. */
    val packets: ReceiveChannel<Notification>

    /** Battery level, or null if the band doesn't offer the standard battery channel. */
    suspend fun batteryPercent(): Int?

    /** Whether the band is paired and has a command channel. */
    val canBuzz: Boolean

    /** Pulses the band's motor. Returns whether the band received the command, which doesn't mean it buzzed. */
    suspend fun buzz(pulses: Int): Boolean

    fun close()
}

internal class BandLinkException(message: String, val needsPairing: Boolean = false) : Exception(message)
