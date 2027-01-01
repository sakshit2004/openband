package com.openband.app.band

private const val COMMAND = 35
private const val REPLY = 36
private const val EVENT = 48
private const val HELLO = 145
private const val BUZZ = 19
private const val BUZZED = 60

/**
 * The only commands this app can send to the band: a greeting, which the band is reported to expect before the first
 * command of a connection, and a pulse of its motor.
 *
 * There is deliberately no way to build any other command. Some let the band delete stored data or change its
 * settings, so don't make this general.
 */
internal object BuzzCommand {
    /** Longest buzz used. Nobody has tested more on this band. */
    const val MAX_PULSES = 3

    fun hello(sequence: Int): ByteArray = build(sequence, HELLO, byteArrayOf(1))

    fun buzz(sequence: Int, pulses: Int): ByteArray {
        require(pulses in 1..MAX_PULSES)
        // 47 and 152 are the waveform the band uses for its own notifications.
        return build(sequence, BUZZ, byteArrayOf(1, 47, 152.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, pulses.toByte()))
    }

    /** True if [frame] says that the band buzzed, false if it refused, and null if it says neither. */
    fun outcome(frame: ByteArray): Boolean? = when {
        frame.size < 17 -> null
        frame[8].toInt() == EVENT && frame[10].toInt() == BUZZED -> true
        // 1 is accepted, 2 is pending.
        frame[8].toInt() == REPLY && frame[10].toInt() == BUZZ && frame[12].toInt() !in 1..2 -> false
        else -> null
    }

    private fun build(sequence: Int, command: Int, data: ByteArray): ByteArray {
        val body = byteArrayOf(COMMAND.toByte(), sequence.toByte(), command.toByte()) + data
        return frameOf(body.copyOf((body.size + 3) / 4 * 4)) // The band wants bodies in multiples of 4.
    }
}
