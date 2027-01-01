package com.openband.app.model

import kotlinx.coroutines.flow.StateFlow

enum class VoiceProblem {
    /** The microphone permission is missing. Ask for RECORD_AUDIO, then start again. */
    NO_PERMISSION,
    /** This phone can only turn speech into text online. Explain that, and start again with allowOnline if the person agrees. */
    ONLINE_ONLY,
    /** This phone has no speech recognition at all, so only typing works. */
    NOT_AVAILABLE,
    NOTHING_HEARD, OFFLINE, MICROPHONE_BUSY, FAILED,
}

sealed interface VoiceState {
    data object Off : VoiceState
    /** Getting ready, or downloading the phone's speech model for the first time. [percent] is null when unknown. */
    data class Preparing(val percent: Int? = null) : VoiceState
    /** [text] is what was understood so far and may still change. [level] is how loud it is, 0..1. */
    data class Listening(val text: String, val level: Float) : VoiceState
    /** After [VoiceInput.finish] of a recording, while its text is on the way. */
    data object Writing : VoiceState
    /** [text] holds what was understood before it went wrong, so that nothing said is lost. */
    data class Problem(val why: VoiceProblem, val text: String = "") : VoiceState
}

/**
 * Turns speech into text. Implemented by :ai, with the phone's own recognizer or by recording the whole message first.
 * Sound is never written to a file. Call it on the main thread.
 */
interface VoiceInput {
    val state: StateFlow<VoiceState>
    /**
     * Listens until [finish] or [cancel], also through pauses. Uses only recognition that runs on the phone unless [allowOnline].
     *
     * @param record records the whole message and has OpenRouter turn it into text in one go, so that nothing is lost between
     * pauses. Only once the person agreed to that in the app, and only with a key.
     */
    fun start(allowOnline: Boolean = false, record: Boolean = false)
    /** Stops listening and gives everything that was said. null when there was nothing or it went wrong; see [state]. */
    suspend fun finish(): String?
    /**
     * Tries the same recording once more after a problem, like [finish]. null when there is none. It is kept in memory only, until
     * its text has arrived, [cancel] or the next [start].
     */
    suspend fun again(): String? = null
    fun cancel()
}
