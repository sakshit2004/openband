package com.openband.app.ai

import com.openband.app.model.AssistantProblem
import com.openband.app.model.VoiceProblem
import com.openband.app.model.VoiceState
import kotlin.test.*
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class DictationTest {
    private class Fake : Recognizer {
        var to: Recognizer.Listener? = null
        var rounds = 0; var stopped = false; var closed = false
        override fun listen(listener: Recognizer.Listener) { to = listener; rounds++; listener.ready() }
        override fun stop() { stopped = true }
        override fun close() { closed = true }
    }
    private val made = mutableListOf<Fake>()
    private val phone get() = made.last()
    private fun TestScope.dictation() = Dictation(backgroundScope, now = { currentTime }).apply { start { Fake().also(made::add) } }
    private val Dictation.words get() = (state.value as VoiceState.Listening).text

    @Test fun `pauses don't end it and nothing is lost`() = runTest {
        val d = dictation()
        assertIs<VoiceState.Listening>(d.state.value)
        phone.to!!.partial("slept at"); phone.to!!.final("slept at one")
        advanceTimeBy(100); assertEquals(2, phone.rounds)
        phone.to!!.failed(Failure.SILENCE); advanceTimeBy(100)
        phone.to!!.partial("woke up"); assertEquals("slept at one woke up", d.words)
        val said = async { d.finish() }; runCurrent()
        assertTrue(phone.stopped); assertFalse(said.isCompleted)
        phone.to!!.final("woke up at nine"); runCurrent()
        assertEquals("slept at one woke up at nine", said.await()); assertEquals(VoiceState.Off, d.state.value); assertTrue(phone.closed)
    }

    @Test fun `last words count even if the phone never finishes them`() = runTest {
        val d = dictation()
        phone.to!!.partial("tired today")
        assertEquals("tired today", d.finish())
    }

    @Test fun `finishing during a pause`() = runTest {
        val d = dictation()
        phone.to!!.final("tired"); assertEquals("tired", d.finish())
        d.start { Fake().also(made::add) }
        assertNull(d.finish()); assertEquals(VoiceState.Problem(VoiceProblem.NOTHING_HEARD), d.state.value)
        d.cancel(); assertEquals(VoiceState.Off, d.state.value)
    }

    @Test fun `a hiccup starts a fresh recognizer, many end it with the words kept`() = runTest {
        val d = dictation()
        phone.to!!.partial("had two coffees"); phone.to!!.failed(Failure.HICCUP); advanceTimeBy(1_000)
        assertEquals(2, made.size); assertTrue(made[0].closed); assertEquals("had two coffees", d.words)
        repeat(5) { phone.to!!.failed(Failure.HICCUP); advanceTimeBy(3_000) }
        assertEquals(VoiceState.Problem(VoiceProblem.FAILED, "had two coffees"), d.state.value)
    }

    @Test fun `a forgotten microphone closes`() = runTest {
        val d = dictation()
        phone.to!!.final("hello")
        advanceTimeBy(60_000)
        assertEquals(VoiceState.Problem(VoiceProblem.NOTHING_HEARD, "hello"), d.state.value); assertTrue(phone.closed)
    }

    @Test fun `late words after cancel are ignored`() = runTest {
        val d = dictation(); val old = phone.to!!
        d.cancel(); old.partial("x"); old.final("x"); advanceTimeBy(1_000)
        assertEquals(VoiceState.Off, d.state.value); assertEquals(1, phone.rounds)
    }

    @Test fun `no language on the phone offers the other way`() = runTest {
        val d = dictation(); phone.to!!.failed(Failure.LANGUAGE)
        assertEquals(VoiceProblem.ONLINE_ONLY, (d.state.value as VoiceState.Problem).why)
    }

    @Test fun `words before a pause stay when the phone starts over within a round`() = runTest {
        val d = dictation()
        phone.to!!.partial("I woke up at eight and had coffee"); phone.to!!.partial("then")
        assertEquals("I woke up at eight and had coffee then", d.words)
        phone.to!!.partial("then I went to the gym at six"); phone.to!!.partial("then I went to the gym at 6")
        phone.to!!.final("then I went to the gym at 6"); assertEquals("I woke up at eight and had coffee then I went to the gym at 6", d.finish())
    }

    private class FakeMicrophone(val opens: Boolean = true) : Microphone {
        var to: Microphone.Listener? = null; var closed = false
        override fun open(listener: Microphone.Listener) = opens.also { to = listener }
        override fun close() = byteArrayOf(1, 2).also { closed = true }
    }
    private val state = MutableStateFlow<VoiceState>(VoiceState.Off)
    private fun TestScope.whole() = WholeMessage(backgroundScope, state) { currentTime }
    private class Writer(var fails: AssistantProblem? = null, val says: String = "all of it") : Transcriber {
        var got = 0
        override suspend fun transcribe(audio: ByteArray): String { got++; delay(1_000); fails?.let { throw ModelException(it) }; return says }
    }

    @Test fun `a whole message is recorded through long pauses and written in one go`() = runTest {
        val m = FakeMicrophone(); val w = whole(); w.start(m, Writer())
        m.to!!.level(0.6f); advanceTimeBy(100_000); m.to!!.level(0.01f)
        assertIs<VoiceState.Listening>(state.value); assertFalse(m.closed)
        val said = async { w.finish() }; runCurrent()
        assertTrue(m.closed); assertEquals(VoiceState.Writing, state.value)
        assertEquals("all of it", said.await()); assertEquals(VoiceState.Off, state.value); assertNull(w.again())
    }

    @Test fun `a recording that could not be sent is kept for another try`() = runTest {
        val m = FakeMicrophone(); val w = whole(); val out = Writer(AssistantProblem.OFFLINE); w.start(m, out); m.to!!.level(0.6f)
        assertNull(w.finish()); assertEquals(VoiceState.Problem(VoiceProblem.OFFLINE), state.value)
        out.fails = null; assertEquals("all of it", w.again())
    }

    @Test fun `a lost or forgotten microphone closes and keeps what was said`() = runTest {
        for (end in listOf<(FakeMicrophone) -> Unit>({ it.to!!.lost() }, { advanceTimeBy(182_000) })) {
            val m = FakeMicrophone(); whole().start(m, Writer()); m.to!!.level(0.6f); end(m); runCurrent(); assertTrue(m.closed); advanceTimeBy(1_100)
            assertEquals("all of it", assertIs<VoiceState.Problem>(state.value).text)
        }
    }

    @Test fun `silence is never sent, and cancel drops everything`() = runTest {
        val out = Writer(); val quiet = FakeMicrophone(); val w = whole(); w.start(quiet, out); quiet.to!!.level(0.05f)
        assertNull(w.finish()); assertEquals(0, out.got); assertEquals(VoiceState.Problem(VoiceProblem.NOTHING_HEARD), state.value)
        val m = FakeMicrophone(); w.start(m, out); m.to!!.level(0.6f); val said = async { w.finish() }; runCurrent(); w.cancel()
        assertNull(said.await()); assertEquals(VoiceState.Off, state.value); assertNull(w.again())
        w.start(FakeMicrophone(false), out); assertEquals(VoiceState.Problem(VoiceProblem.MICROPHONE_BUSY), state.value)
    }

    @Test fun `a phone that records quietly is still heard`() = runTest {
        val m = FakeMicrophone(); val w = whole(); w.start(m, Writer())
        for (v in listOf(0f, 0.02f, 0.03f, 0.19f, 0.02f)) m.to!!.level(v)
        assertEquals("all of it", w.finish())
        // A steady hum is no speech, also when the phone gives nothing at first.
        val hum = FakeMicrophone(); w.start(hum, Writer()); hum.to!!.level(0f); repeat(50) { hum.to!!.level(0.2f) }
        assertNull(w.finish())
    }
}
