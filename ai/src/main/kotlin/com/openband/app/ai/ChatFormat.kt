package com.openband.app.ai

import com.openband.app.model.AssistantProblem
import com.openband.app.model.AssistantReply
import com.openband.app.model.ChatMessage
import com.openband.app.model.ChatRow
import com.openband.app.model.Draft
import com.openband.app.model.DraftState
import com.openband.app.model.FoodEntry
import com.openband.app.model.FoodNumbers
import com.openband.app.model.Habit
import com.openband.app.model.HabitAnswer
import com.openband.app.model.JournalEntry
import com.openband.app.model.JournalKind
import com.openband.app.model.LoggedWorkout
import com.openband.app.model.Measurement
import com.openband.app.model.NumbersFrom
import com.openband.app.model.SleepCorrection
import com.openband.app.model.SleepSession
import com.openband.app.model.SleepStage
import com.openband.app.model.StageSpan
import com.openband.app.model.StrengthSet
import java.time.LocalDate
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * How a message is written in the [ChatRow]. Rows live for years and come back from old backups, so only add fields
 * that have a default, and raise [FORMAT] when old readers would misunderstand a row.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
internal data class StoredMessage(val said: String? = null, val reply: StoredReply? = null, @EncodeDefault val format: Int = FORMAT) {
    companion object { const val FORMAT = 1 }
}

@Serializable
internal data class StoredReply(
    val text: String,
    val asking: Boolean = false,
    val choices: List<String> = emptyList(),
    val evidence: List<String> = emptyList(),
    val problem: String? = null,
    val state: String = DraftState.CLOSED.name,
    val drafts: List<StoredDraft> = emptyList(),
    /** What led to entries that are not saved yet, to go on with them after a restart. */
    val talk: List<TalkEvent> = emptyList(),
    val undo: List<StoredUndo> = emptyList(),
    /** Ids of the links told in this reply, so they are not told again with the next one. */
    val told: List<String> = emptyList(),
    /** The question that is still open, also when this reply doesn't repeat it. */
    val waitsFor: String? = null,
    /** What is clear was to be stored at once, without being asked. */
    val auto: Boolean = false,
    /** An open question about the setup, such as an alarm without a time. */
    val setup: StoredPending? = null,
) {
    val drafting get() = DraftState.entries.find { it.name == state } ?: DraftState.CLOSED
}

/** A [Draft]. [type] is journal, sleep, workout, measured, habit, food or change. */
@Serializable
internal data class StoredDraft(
    val type: String,
    val startMs: Long,
    val endMs: Long? = null,
    val kind: String? = null,
    val value: Double? = null,
    val note: String? = null,
    val date: String? = null,
    val recorded: StoredNight? = null,
    val habitId: Long? = null,
    val food: StoredFood? = null,
    val sets: List<StoredSet> = emptyList(),
    val replaces: Replaces? = null,
    val change: StoredChange? = null,
) {
    private fun habit() = Draft.HabitDone(Habit(note!!, startMs, id = habitId!!), HabitAnswer(habitId, LocalDate.parse(date), value == 1.0))

    /** null when it can't be read, for example a kind from a newer version. */
    fun draft(): Draft? = runCatching {
        when (type) {
            "journal" -> Draft.Journal(JournalEntry(startMs, JournalKind.valueOf(kind!!), value!!, note))
            "sleep" -> Draft.Sleep(correction()!!, recorded?.session())
            "workout" -> Draft.Exercise(LoggedWorkout(startMs, endMs, note), sets.mapIndexed { i, s -> StrengthSet(0, s.exercise, s.reps, s.weightKg, minOf(startMs + i * 60_000L, endMs ?: Long.MAX_VALUE)) })
            "food" -> Draft.Food(FoodEntry(startMs, note!!, food?.let { FoodNumbers(it.kcal, it.protein, it.carbs, it.fat, if (it.said) NumbersFrom.PERSON else NumbersFrom.ESTIMATE) }))
            "measured" -> Draft.Measured(Measurement(startMs, kind!!, value!!, PERSON), note.orEmpty())
            "habit" -> habit()
            "change" -> Draft.Change(change!!.title, change.detail, change.key)
            else -> null
        }
    }.getOrNull()

    fun correction() = date?.let { SleepCorrection(LocalDate.parse(it), startMs, endMs!!) }

    companion object {
        /** The source of what the person enters. */
        const val PERSON = "person"
        fun of(d: Draft) = when (d) {
            is Draft.Journal -> StoredDraft("journal", d.entry.timeMs, kind = d.entry.kind.name, value = d.entry.value, note = d.entry.note)
            is Draft.Sleep -> of(d.correction).copy(recorded = d.recorded?.let(StoredNight::of))
            is Draft.Measured -> StoredDraft("measured", d.measurement.timeMs, kind = d.measurement.kind, value = d.measurement.value, note = d.words)
            is Draft.HabitDone -> StoredDraft("habit", d.habit.addedMs, value = if (d.answer.done) 1.0 else 0.0, note = d.habit.name, date = d.answer.date.toString(), habitId = d.habit.id)
            is Draft.Exercise -> StoredDraft("workout", d.workout.startMs, d.workout.endMs, note = d.workout.type, sets = d.sets.map { StoredSet(it.exercise, it.reps, it.weightKg) })
            is Draft.Change -> error("has more to it than is shown")
            is Draft.Food -> StoredDraft("food", d.entry.timeMs, note = d.entry.what, food = d.entry.numbers?.let { StoredFood(it.kcal, it.proteinG, it.carbsG, it.fatG, it.from == NumbersFrom.PERSON) })
        }
        fun of(c: StoredChange, nowMs: Long) = StoredDraft("change", nowMs, change = c)
        fun of(c: SleepCorrection) = StoredDraft("sleep", c.startMs, c.endMs, date = c.date.toString())
    }
}

@Serializable
internal data class StoredNight(val startMs: Long, val endMs: Long, val confidence: Double, val stages: List<StoredStage> = emptyList()) {
    fun session() = SleepSession(startMs, endMs, stages.map { StageSpan(it.startMs, it.endMs, SleepStage.valueOf(it.stage)) }, confidence)
    companion object { fun of(s: SleepSession) = StoredNight(s.startMs, s.endMs, s.confidence, s.stages.map { StoredStage(it.startMs, it.endMs, it.stage.name) }) }
}

@Serializable
internal data class StoredStage(val startMs: Long, val endMs: Long, val stage: String)

/** What a save stored: the [saved] thing with its [id], and the correction it replaced. */
@Serializable
internal data class StoredUndo(val saved: StoredDraft, val id: Long = 0, val before: StoredDraft? = null,
    /** The weight in the profile before, or the earlier answer to a habit as 1 or 0. */ val was: Double? = null)

internal class ReadMessage(val id: Long, val timeMs: Long, val body: StoredMessage) {
    fun message() = ChatMessage(id, timeMs, body.said, body.reply?.let { r ->
        AssistantReply(r.text, r.asking, r.choices, r.drafts.mapNotNull { it.draft() }, r.evidence, r.problem?.let { p -> AssistantProblem.entries.find { it.name == p } })
    }, body.reply?.drafting ?: DraftState.CLOSED)
}

internal object ChatFormat {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    fun write(m: StoredMessage) = json.encodeToString(StoredMessage.serializer(), m)

    /** A row that can't be read in full still shows its words. null when there are none. */
    fun read(row: ChatRow): ReadMessage? {
        val body = runCatching { json.decodeFromString(StoredMessage.serializer(), row.body) }.getOrNull()?.takeIf { (it.said == null) != (it.reply == null) } ?: wordsOnly(row.body)
        return body?.let { ReadMessage(row.id, row.timeMs, it) }
    }

    private fun wordsOnly(body: String): StoredMessage? {
        val root = runCatching { json.parseToJsonElement(body) }.getOrNull() as? JsonObject ?: return null
        (root["said"] as? JsonPrimitive)?.contentOrNull?.let { return StoredMessage(said = it) }
        return ((root["reply"] as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull?.let { StoredMessage(reply = StoredReply(it)) }
    }
}
