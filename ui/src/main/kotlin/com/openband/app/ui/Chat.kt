package com.openband.app.ui

import com.openband.app.model.AssistantProblem
import com.openband.app.model.ChatMessage
import com.openband.app.model.Draft
import com.openband.app.model.InsightConfidence
import com.openband.app.model.JournalKind
import com.openband.app.model.KeyCheck
import com.openband.app.model.MeasurementKind
import com.openband.app.model.StrengthSet
import com.openband.app.model.VoiceProblem
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal sealed interface ChatRowItem {
    data class Day(val date: LocalDate) : ChatRowItem
    data class Message(val message: ChatMessage) : ChatRowItem
}

/** Newest first, as the list on screen counts from the bottom. Each day's name comes after, so above, its messages. */
internal fun chatRows(messages: List<ChatMessage>, zone: ZoneId): List<ChatRowItem> = buildList {
    fun date(m: ChatMessage) = Instant.ofEpochMilli(m.timeMs).atZone(zone).toLocalDate()
    for (i in messages.indices.reversed()) {
        add(ChatRowItem.Message(messages[i]))
        if (i == 0 || date(messages[i - 1]) != date(messages[i])) add(ChatRowItem.Day(date(messages[i])))
    }
}

internal fun dayName(date: LocalDate, today: LocalDate): String = when (date) {
    today -> "Today"
    today.minusDays(1) -> "Yesterday"
    else -> date.show(if (date.year == today.year) "EEE d MMM" else "EEE d MMM yyyy")
}

/** What was typed before stays in front of what was said. */
internal fun joined(typed: String, said: String): String = listOf(typed.trimEnd(), said.trim()).filter { it.isNotEmpty() }.joinToString(" ")

internal fun voiceText(why: VoiceProblem): String = when (why) {
    VoiceProblem.NO_PERMISSION -> "The microphone is not allowed for this app, so voice does not work. You can type instead."
    VoiceProblem.ONLINE_ONLY -> "This phone can only turn speech into text online. The sound of your voice would go to its own speech service, such as Google's or Samsung's, not to OpenRouter. Is that okay?"
    VoiceProblem.NOT_AVAILABLE -> "This phone cannot turn speech into text. You can type instead."
    VoiceProblem.NOTHING_HEARD -> "Nothing was heard. Try again a little closer to the phone."
    VoiceProblem.OFFLINE -> "Speech needs the internet right now, and there is no connection."
    VoiceProblem.MICROPHONE_BUSY -> "Another app is using the microphone. Close it, then try again."
    VoiceProblem.FAILED -> "Listening stopped because something went wrong. Please try again."
}

internal data class DraftText(val title: String, val value: String, val detail: String?)

/** Sets that belong together, such as "Bench press, 3 x 8 at 60 kg". */
internal fun setsText(sets: List<StrengthSet>, unit: WeightUnit): String {
    val exercises = mutableListOf<MutableList<StrengthSet>>()
    sets.forEach { s -> if (exercises.lastOrNull()?.last()?.let { sameExercise(it.exercise, s.exercise) } == true) exercises.last() += s else exercises += mutableListOf(s) }
    return exercises.joinToString("\n") { same ->
        fun weight(s: StrengthSet) = s.weightKg?.let { " at ${plain(it / unit.kg)} ${unit.word}" }.orEmpty()
        val first = same.first()
        val alike = same.all { it.reps == first.reps && it.weightKg == first.weightKg }
        "${first.exercise}, " + if (alike) "${same.size} x ${first.reps}${weight(first)}" else same.joinToString { "${it.reps}${weight(it)}" }
    }
}

internal fun draftText(draft: Draft, nowMs: Long, zone: ZoneId, unit: WeightUnit = WeightUnit.KG): DraftText {
    fun date(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
    fun day(ms: Long): String = when (val d = date(ms)) {
        date(nowMs) -> "today"
        date(nowMs).minusDays(1) -> "yesterday"
        else -> d.show("EEE d MMM")
    }
    fun span(startMs: Long, endMs: Long) = "${clock(startMs, zone)} to ${clock(endMs, zone)}"
    return when (draft) {
        is Draft.Journal -> {
            val e = draft.entry
            val inWords = e.kind == JournalKind.MEAL || e.kind == JournalKind.ILLNESS || e.kind == JournalKind.NOTE
            DraftText(e.kind.label, if (inWords) e.note.orEmpty() else journalValue(e), listOfNotNull("${clock(e.timeMs, zone)} ${day(e.timeMs)}", e.note?.takeIf { !inWords }?.let { "\"$it\"" }).joinToString(", "))
        }
        is Draft.Sleep -> {
            val c = draft.correction
            val had = draft.recorded?.let { "Replaces ${span(it.startMs, it.endMs)}, which the app has now." }
            DraftText("Sleep", span(c.startMs, c.endMs), listOfNotNull("Night to ${c.date.show("EEE d MMM")}.", had).joinToString(" "))
        }
        is Draft.Exercise -> {
            val w = draft.workout
            DraftText(w.type ?: "Workout", w.endMs?.let { span(w.startMs, it) } ?: "Since ${clock(w.startMs, zone)}", listOfNotNull(setsText(draft.sets, unit).ifEmpty { null }, day(w.startMs)).joinToString("\n"))
        }
        is Draft.Food -> {
            val e = draft.entry
            DraftText("Food", e.what.ifBlank { "A meal" }, listOfNotNull(foodNumbers(e.numbers), "${clock(e.timeMs, zone)} ${day(e.timeMs)}").joinToString("\n"))
        }
        is Draft.Measured -> {
            val m = draft.measurement
            val (name, value) = when (m.kind) {
                MeasurementKind.WATER_ML -> "Water" to waterText(m.value)
                MeasurementKind.WEIGHT_KG -> "Weight" to weightText(m.value, unit)
                else -> m.kind to plain(m.value)
            }
            DraftText(name, value, listOfNotNull("${clock(m.timeMs, zone)} ${day(m.timeMs)}", draft.words.takeIf { it.isNotBlank() }?.let { "\"$it\"" }).joinToString(", "))
        }
        is Draft.Change -> DraftText("", draft.title, draft.detail.ifBlank { null })
        is Draft.HabitDone -> DraftText(
            draft.habit.name, if (draft.answer.done) "Yes" else "No",
            when (draft.answer.date) { date(nowMs) -> "Habit, today"; date(nowMs).minusDays(1) -> "Habit, yesterday"; else -> "Habit, ${draft.answer.date.show("EEE d MMM")}" },
        )
    }
}

internal fun problemText(problem: AssistantProblem): String = "The AI was not used for this: " + when (problem) {
    AssistantProblem.OFFLINE -> "there is no internet connection."
    AssistantProblem.KEY_REFUSED -> "OpenRouter refused your key."
    AssistantProblem.NO_CREDIT -> "your OpenRouter account has no credit left."
    AssistantProblem.BUSY -> "it is busy right now. Try again in a minute."
    AssistantProblem.NO_PRIVATE_PROVIDER -> "no provider that keeps nothing was available."
    AssistantProblem.FAILED -> "it did not give a usable answer."
}

/** null when the key was accepted. */
internal fun keyText(check: KeyCheck): String? = when (check) {
    KeyCheck.ACCEPTED -> null
    KeyCheck.REFUSED -> "OpenRouter did not accept this key. Check that all of it was copied."
    KeyCheck.OFFLINE -> "OpenRouter could not be reached or is busy, so the key was not checked or stored. Try again in a minute."
}

internal fun confidenceText(confidence: InsightConfidence): String = when (confidence) {
    InsightConfidence.LOW -> "Only a hint"
    InsightConfidence.MEDIUM -> "Fairly sure"
    InsightConfidence.HIGH -> "Quite sure"
}
