package com.openband.app.band

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BuzzCommandTest {
    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    /** The packets written down by the thread that tests the real band. */
    @Test fun `commands match the documented packets`() {
        assertEquals("aa0108000001e67123019101363e5c8d", BuzzCommand.hello(1).hex())
        assertEquals("aa0114000001e1e1230113012f9800000000000000000100d9fa98bc", BuzzCommand.buzz(1, 1).hex())
        assertEquals("aa0114000001e1e1230113012f98000000000000000003005b98ae8e", BuzzCommand.buzz(1, 3).hex())
    }

    @Test fun `reads what the band answers`() {
        fun reply(command: Int, result: Int) =
            frameOf(byteArrayOf(36, 0, command.toByte(), 5, result.toByte(), 0, 0, 0, 0, 0, 0, 0))
        assertEquals(true, BuzzCommand.outcome(eventFrame(60)))
        assertEquals(false, BuzzCommand.outcome(reply(19, 0)))
        assertEquals(false, BuzzCommand.outcome(reply(19, 3)))
        assertNull(BuzzCommand.outcome(reply(19, 1)))
        assertNull(BuzzCommand.outcome(reply(145, 0)))
        assertNull(BuzzCommand.outcome(eventFrame(9)))
    }
}
