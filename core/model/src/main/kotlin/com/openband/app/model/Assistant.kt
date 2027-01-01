package com.openband.app.model

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.StateFlow

enum class KeyCheck { ACCEPTED, REFUSED, OFFLINE }

/** Why the AI service couldn't be used for a reply. The phone's own rules were used instead. */
enum class AssistantProblem {
    OFFLINE, KEY_REFUSED, NO_CREDIT, BUSY,
    /** No provider that promises to keep nothing was available, so nothing was read by any. */
    NO_PRIVATE_PROVIDER,
    FAILED,
}

/**
 * Something the person said, understood well enough to store. What is clear is stored at once and can be undone. What is
 * unclear is asked about first, and never guessed.
 */
sealed interface Draft {
    data class Journal(val entry: JournalEntry) : Draft
    /** [recorded] is the night the app shows now, which this would replace. null when it has none. */
    data class Sleep(val correction: SleepCorrection, val recorded: SleepSession?) : Draft
    /** @param sets in the order they were told, with [StrengthSet.workoutId] 0 until they are stored */
    data class Exercise(val workout: LoggedWorkout, val sets: List<StrengthSet> = emptyList()) : Draft
    /** A meal. Numbers the person didn't give themselves are [NumbersFrom.ESTIMATE]. */
    data class Food(val entry: FoodEntry) : Draft
    /** Water or weight, see [MeasurementKind]. [words] is what the person said. */
    data class Measured(val measurement: Measurement, val words: String) : Draft
    data class HabitDone(val habit: Habit, val answer: HabitAnswer) : Draft
    /** A goal, an alarm, a plan or a setting. [title] and [detail] say all there is to show. */
    data class Change(val title: String, val detail: String, val key: String) : Draft
}

data class AssistantReply(
    val text: String,
    /** True when [text] ends in a question about something that is still open. What was clear may already be stored. */
    val asking: Boolean = false,
    /** Quick answers. Pass the chosen one to [Assistant.send]. The person can always type something else. */
    val choices: List<String> = emptyList(),
    /** Entries found in what the person said, without those they left out. */
    val drafts: List<Draft> = emptyList(),
    /** The calculations behind the reply, to show next to it. */
    val evidence: List<String> = emptyList(),
    val problem: AssistantProblem? = null,
)

enum class DraftState {
    /** Nothing to save, or it is too late: a later message took the entries over or replaced them. */
    CLOSED,
    /** Understood so far, but nothing is stored before the question in [AssistantReply.asking] is answered. */
    ASKING,
    /** Not stored, because that failed. Offer to save them, or to leave some out. */
    OFFERED,
    /** Stored. Offer to undo all of it, or to leave one out. The reply can still be [AssistantReply.asking] about the rest. */
    SAVED,
    TAKEN_BACK,
    /** The person left all of them out. */
    LEFT_OUT,
}

/** One message in the conversation. Exactly one of [said] and [reply] is set. */
data class ChatMessage(
    val id: Long,
    val timeMs: Long,
    val said: String? = null,
    val reply: AssistantReply? = null,
    val drafts: DraftState = DraftState.CLOSED,
)

/** Something lasting the person told the assistant about themselves. */
data class Remembered(val id: Long, val timeMs: Long, val text: String)

/**
 * Implemented by :ai. There is one conversation, and all of it is kept on the phone until [clearChat].
 *
 * While [enabled], what the person writes goes to OpenRouter, with the latest messages and the results and
 * journal entries that fit, such as the average heart rate around a time they mention. Recordings never do. Without a key nothing leaves the phone, and common phrases and questions still work.
 */
interface Assistant {
    /** True once a working OpenRouter key is stored. */
    val enabled: StateFlow<Boolean>
    /** Checks the key with OpenRouter and stores it on this phone only if it was accepted. */
    suspend fun enable(key: String): KeyCheck
    /** Forgets the key. */
    fun disable()

    /** The newest [latest] messages, oldest first. Ask for more to show older ones. */
    fun messages(latest: Int): Flow<List<ChatMessage>>
    /** True while a reply is being worked out. */
    val answering: StateFlow<Boolean>

    /**
     * A journal entry in the person's own words, a question about their data, or an answer to the last question.
     * Returns at once. Both the message and its reply arrive in [messages], also when the screen has gone.
     * Ignored while [answering]. Typing "yes" to an offer to save is the same as [save].
     */
    fun send(text: String)
    /** Stores the entries of an OFFERED message, for when that didn't work by itself. All or nothing. False when that failed and nothing was stored. */
    suspend fun save(messageId: Long): Boolean
    /** Takes back exactly what a SAVED message stored, also after the app was closed. False when that failed. */
    suspend fun undo(messageId: Long): Boolean
    /** Drops one entry of an OFFERED message. In a SAVED one, takes back just that entry. */
    suspend fun leaveOut(messageId: Long, draft: Draft)

    /** What the assistant remembers about the person, in their own words, oldest first. */
    fun remembered(): Flow<List<Remembered>> = flowOf(emptyList())
    /** Deletes one of [remembered] for good. */
    suspend fun forget(id: Long) {}

    /** Deletes the whole conversation. Saved entries stay. */
    suspend fun clearChat()
    /**
     * Drops a reply that is on its way and waits for a running save. Call before the stored data is deleted or
     * replaced, so that nothing old lands after it.
     */
    suspend fun settle()
}
