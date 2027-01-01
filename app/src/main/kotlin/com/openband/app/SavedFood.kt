package com.openband.app

import com.openband.app.model.FoodEntry
import com.openband.app.model.FoodLog
import com.openband.app.model.FoodNumbers
import com.openband.app.model.JournalEntry
import com.openband.app.model.JournalKind
import com.openband.app.model.NumbersFrom
import com.openband.app.model.PersonalItem
import com.openband.app.model.PersonalKind
import com.openband.app.model.PersonalStore
import com.openband.app.model.SampleStore
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The words of a meal are in the journal, and its numbers in a row that names the journal entry. */
class SavedFood(private val journal: SampleStore, private val store: PersonalStore) : FoodLog {
    private val lock = Mutex()

    override fun foods(startMs: Long, endMs: Long) =
        combine(journal.journal(startMs, endMs), store.personal(PersonalKind.FOOD, startMs, endMs)) { entries, rows ->
            val numbers = rows.mapNotNull { row -> row.read { getLong("journal") }?.let { it to numbers(row) } }.toMap()
            entries.filter { it.kind == JournalKind.MEAL }.map { FoodEntry(it.timeMs, it.note.orEmpty(), numbers[it.id], it.id) }
        }

    override suspend fun saveFood(entry: FoodEntry): Long = lock.withLock {
        val before = entry.id.takeIf { it != 0L }?.let { id -> journal.journal(Long.MIN_VALUE, Long.MAX_VALUE).first().find { it.id == id } }
        val same = before != null && before.timeMs == entry.timeMs && before.note.orEmpty() == entry.what
        val id = if (same) entry.id else journal.addJournalEntry(JournalEntry(entry.timeMs, JournalKind.MEAL, 1.0, entry.what))
        val rows = rowsOf(entry.id.takeIf { it != 0L } ?: id)
        entry.numbers?.let { n ->
            store.save(PersonalKind.FOOD, entry.timeMs, rows.firstOrNull()?.id ?: 0) {
                put("journal", id).put("from", n.from.name)
                putOpt("kcal", n.kcal).putOpt("protein", n.proteinG).putOpt("carbs", n.carbsG).putOpt("fat", n.fatG)
            }
        }
        (if (entry.numbers == null) rows else rows.drop(1)).forEach { store.deletePersonal(it.id) }
        if (before != null && !same) journal.deleteJournalEntry(before.id)
        id
    }

    override suspend fun deleteFood(id: Long) = journal.deleteJournalEntry(id)

    /** For every way in which a meal can leave the journal. */
    suspend fun forgetNumbers(journalId: Long) = rowsOf(journalId).forEach { store.deletePersonal(it.id) }

    private suspend fun rowsOf(journalId: Long) = store.personal(PersonalKind.FOOD).first().filter { row -> row.read { getLong("journal") } == journalId }

    private fun numbers(row: PersonalItem) = row.read {
        FoodNumbers(doubleOrNull("kcal"), doubleOrNull("protein"), doubleOrNull("carbs"), doubleOrNull("fat"), NumbersFrom.valueOf(getString("from")))
    }
}
