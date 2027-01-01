package com.openband.app.ai

import com.openband.app.model.VoiceProblem
import com.openband.app.model.VoiceState
import kotlin.test.*
import kotlinx.coroutines.async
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
    private fun TestScope.dictation() = Dictation(backgroundScope) { currentTime }.apply { start { Fake().also(made::add) } }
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
}
