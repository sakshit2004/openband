package com.openband.app.ai

import com.openband.app.model.PersonalItem
import com.openband.app.model.PersonalKind
import com.openband.app.model.PersonalStore
import com.openband.app.model.Remembered
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Lasting things the person said about themselves, in their own words. Rows live for years, so only add fields that have a default. */
internal class Memory(private val store: PersonalStore) {
    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    private data class Row(val text: String, @EncodeDefault val format: Int = 1)

    fun all(): Flow<List<Remembered>> = store.personal(PersonalKind.ABOUT_ME).map { rows ->
        rows.mapNotNull { r -> runCatching { JSON.decodeFromString<Row>(r.body) }.getOrNull()?.takeIf { it.text.isNotBlank() }?.let { Remembered(r.id, r.timeMs, it.text) } }
    }

    /** Only the newest, since all of them go along with every message. */
    suspend fun known(): List<Remembered> = all().first().takeLast(MOST)

    /** @param replaces the entry that this makes out of date */
    suspend fun keep(text: String, nowMs: Long, replaces: Remembered?): Boolean {
        val clean = text.trim().trimEnd('.', ',').take(LONGEST)
        if (all().first().any { it.id != replaces?.id && it.text.equals(clean, ignoreCase = true) }) return false
        store.savePersonal(PersonalItem(PersonalKind.ABOUT_ME, nowMs, JSON.encodeToString(Row(clean)), replaces?.id ?: 0))
        return true
    }

    suspend fun forget(id: Long) = store.deletePersonal(id)

    private companion object {
        const val MOST = 60
        const val LONGEST = 200
        val JSON = Json { ignoreUnknownKeys = true }
    }
}
