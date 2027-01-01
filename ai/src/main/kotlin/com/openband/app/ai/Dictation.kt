package com.openband.app.ai

import com.openband.app.model.VoiceProblem
import com.openband.app.model.VoiceState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** One listening round of a phone's recognizer. It ends by itself after a pause. */
internal interface Recognizer {
    interface Listener {
        fun ready()
        fun partial(text: String)
        fun final(text: String)
        /** 0..1. */
        fun level(value: Float)
        fun failed(why: Failure)
    }
    fun listen(listener: Listener)
    /** Ends the round. The last words still arrive. */
    fun stop()
    fun close()
}

internal enum class Failure { SILENCE, NO_PERMISSION, MICROPHONE, OFFLINE, LANGUAGE, HICCUP }

/**
 * Joins the short rounds of a recognizer into one long dictation, so that a pause to think doesn't end it.
 * Used from one thread only.
 */
internal class Dictation(private val scope: CoroutineScope, private val current: MutableStateFlow<VoiceState> = MutableStateFlow(VoiceState.Off), private val now: () -> Long) {
    val state: StateFlow<VoiceState> = current.asStateFlow()

    private var open: (() -> Recognizer)? = null
    private var recognizer: Recognizer? = null
    /** Goes up with every round, so that late calls from an earlier one are ignored. */
    private var round = 0
    private val done = StringBuilder()
    private var partial = ""
    private var level = 0f
    private var heardMs = 0L
    private var hiccups = 0
    private var finishing: CompletableDeferred<Unit>? = null
    private var watch: Job? = null
    private var again: Job? = null

    val active get() = current.value is VoiceState.Listening || current.value is VoiceState.Preparing
    private val text get() = listOf(done.toString(), partial).filter { it.isNotBlank() }.joinToString(" ")

    fun preparing(percent: Int? = null) { current.value = VoiceState.Preparing(percent) }

    fun problem(why: VoiceProblem) { val said = text; end(); current.value = VoiceState.Problem(why, said) }

    fun start(open: () -> Recognizer) {
        end()
        this.open = open
        heardMs = now()
        current.value = VoiceState.Preparing()
        watch = scope.launch {
            while (true) {
                delay(1_000)
                // Someone who forgot about it doesn't want an open microphone.
                if (finishing == null && now() - heardMs > SILENCE_MS) { problem(VoiceProblem.NOTHING_HEARD); break }
            }
        }
        listen()
    }

    private fun listen() {
        val mine = ++round
        val r = recognizer ?: open!!().also { recognizer = it }
        r.listen(object : Recognizer.Listener {
            private var over = false
            private fun late() = mine != round || over
            override fun ready() { if (!late()) show() }
            override fun partial(text: String) { if (!late() && text.isNotBlank()) { take(text.trim()); heard(); show() } }
            override fun level(value: Float) { if (!late() && current.value is VoiceState.Listening) { level = value; show() } }
            override fun final(text: String) {
                if (late()) return
                over = true
                if (text.isNotBlank()) { take(text.trim()); heard() }
                next()
            }
            override fun failed(why: Failure) {
                if (late()) return
                over = true
                when (why) {
                    Failure.SILENCE -> next()
                    Failure.HICCUP -> if (finishing != null) next() else {
                        keep(); recognizer?.close(); recognizer = null
                        if (++hiccups > MAX_HICCUPS) problem(VoiceProblem.FAILED) else again = scope.launch { delay(HICCUP_MS * hiccups); listen() }
                    }
                    Failure.NO_PERMISSION -> problem(VoiceProblem.NO_PERMISSION)
                    Failure.MICROPHONE -> problem(VoiceProblem.MICROPHONE_BUSY)
                    Failure.OFFLINE -> problem(VoiceProblem.OFFLINE)
                    Failure.LANGUAGE -> problem(VoiceProblem.ONLINE_ONLY)
                }
            }
        })
    }

    /** Some recognizers begin again after a pause within the same round and forget what came before it. */
    private fun take(text: String) {
        val old = partial.split(' '); val new = text.split(' ')
        if (old.size >= 2 && new.size * 2 <= old.size + 1 && !old[0].equals(new[0], ignoreCase = true)) keep()
        partial = text
    }

    private fun heard() { heardMs = now(); hiccups = 0 }
    private fun show() { if (finishing == null) current.value = VoiceState.Listening(text, level) }

    /** What was understood so far no longer changes. */
    private fun keep() {
        if (partial.isNotBlank()) { if (done.isNotEmpty()) done.append(' '); done.append(partial) }
        partial = ""
    }

    private fun next() {
        keep()
        val waiting = finishing
        // A short breath in between, or some recognizers call themselves busy.
        if (waiting != null) waiting.complete(Unit) else again = scope.launch { delay(BREATH_MS); listen() }
    }

    suspend fun finish(): String? {
        if (!active || finishing != null) return null
        val waiting = CompletableDeferred<Unit>()
        finishing = waiting
        // Between two rounds there is nothing left to wait for.
        if (again?.isActive == true) waiting.complete(Unit) else recognizer?.stop() ?: waiting.complete(Unit)
        withTimeoutOrNull(LAST_WORDS_MS) { waiting.await() }
        // Cancelled, or it failed for good while waiting.
        if (finishing !== waiting) return null
        val said = text.trim()
        end()
        current.value = if (said.isEmpty()) VoiceState.Problem(VoiceProblem.NOTHING_HEARD) else VoiceState.Off
        return said.ifEmpty { null }
    }

    fun cancel() { end(); current.value = VoiceState.Off }

    private fun end() {
        round++
        watch?.cancel(); again?.cancel()
        recognizer?.close(); recognizer = null
        done.clear(); partial = ""; level = 0f; hiccups = 0
        finishing.also { finishing = null }?.complete(Unit)
    }

    private companion object {
        const val SILENCE_MS = 45_000L
        const val LAST_WORDS_MS = 4_000L
        const val BREATH_MS = 60L
        const val HICCUP_MS = 300L
        const val MAX_HICCUPS = 4
    }
}
