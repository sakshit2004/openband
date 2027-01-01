package com.openband.app.ai

import com.openband.app.model.Draft
import java.time.ZoneId
import kotlinx.serialization.Serializable

/** One step on the way to entries that can be saved. Exactly one of [pieces], [answer], [skip], [drop] and [asNote] is set. */
@Serializable
internal data class TalkEvent(
    val atMs: Long,
    val zone: String,
    val pieces: List<Piece>? = null,
    /** [pieces] replace earlier ones about the same thing. */
    val corrects: Boolean = false,
    /** The place of the entry that the only one of [pieces] changes. */
    val over: Int? = null,
    val answer: String? = null,
    /** Which entry the [answer] is for. null means the one that was being asked about. */
    val to: Int? = null,
    /** The entry that was being asked about is left out. */
    val skip: Boolean = false,
    /** The entry with this place in the list is left out. */
    val drop: Int? = null,
    /** The entry with this place in the list is kept in words, without the number that was asked for. */
    val asNote: Int? = null,
)

/**
 * The entries that are not saved yet. Everything that led to them is in [events], so that repeating those after a
 * restart gives the same entries and the same open question.
 */
internal class Talk(private val recorded: suspend (Clock) -> Recorded) {
    val entries = mutableListOf<Entry>()
    val events = mutableListOf<TalkEvent>()

    val ask: Ask? get() = entries.firstNotNullOfOrNull { it.next() }

    /** False when an answer didn't settle the open question. Then nothing has changed. */
    suspend fun apply(event: TalkEvent): Boolean {
        when {
            event.pieces != null -> {
                val clock = Clock(event.atMs, ZoneId.of(event.zone))
                val known = recorded(clock)
                for (piece in event.pieces) {
                    val new = Entry(piece, clock, known)
                    val old = if (event.over != null) event.over.takeIf { it in entries.indices } ?: -1 else if (event.corrects) entries.indexOfFirst { it.piece.topic == piece.topic } else -1
                    if (old >= 0) { new.inherit(entries[old]); entries[old] = new } else entries += new
                }
                // "Another coffee, same size" has the amount of the one before.
                entries.filter { it.value != null }.forEach { a -> entries.forEach { if (it !== a) a.shareAmount(it) } }
            }
            event.answer != null -> {
                val open = (if (event.to == null) entries.firstOrNull { it.next() != null } else entries.getOrNull(event.to)) ?: return false
                if (open.next()?.take(event.answer) != true) return false
                entries.forEach { if (it !== open) open.shareAmount(it) }
            }
            event.asNote != null -> if (entries.getOrNull(event.asNote)?.toNote() != true) return false
            event.skip -> entries.removeAt(entries.indexOfFirst { it.next() != null }.also { if (it < 0) return false })
            event.drop != null -> if (event.drop in entries.indices) entries.removeAt(event.drop) else return false
        }
        events += event
        return true
    }

    suspend fun drop(draft: Draft, atMs: Long, zone: String) {
        val i = entries.indexOfFirst { it.next() == null && it.draft() == draft }
        if (i >= 0) apply(TalkEvent(atMs, zone, drop = i))
    }

    fun clear() { entries.clear(); events.clear() }
}
