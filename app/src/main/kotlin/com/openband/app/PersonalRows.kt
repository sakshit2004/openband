package com.openband.app

import com.openband.app.model.PersonalItem
import com.openband.app.model.PersonalStore
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONObject

/** How the parts of :app keep their lists in the general store. Rows from a newer version that can't be read are left alone. */
internal fun <T> PersonalStore.all(kind: String, read: (PersonalItem) -> T?): Flow<List<T>> = personal(kind).map { it.mapNotNull(read) }

/** Both dates included, for rows whose time is a date. */
internal fun <T> PersonalStore.onDates(kind: String, from: LocalDate, to: LocalDate, read: (PersonalItem) -> T?): Flow<List<T>> =
    personal(kind, from.asTime(), to.plusDays(1).asTime()).map { it.mapNotNull(read) }

internal suspend fun PersonalStore.save(kind: String, timeMs: Long, id: Long, body: JSONObject.() -> Unit): Long =
    savePersonal(PersonalItem(kind, timeMs, JSONObject().put("format", 1).apply(body).toString(), id))

internal fun <T> PersonalItem.read(fields: JSONObject.() -> T): T? = runCatching { JSONObject(body).fields() }.getOrNull()

internal fun JSONObject.longOrNull(name: String): Long? = if (has(name)) getLong(name) else null
internal fun JSONObject.doubleOrNull(name: String): Double? = if (has(name)) getDouble(name) else null
internal fun JSONObject.textOrNull(name: String): String? = if (has(name)) getString(name) else null

// A date, not a moment, so that it stays the same day in every time zone.
internal fun LocalDate.asTime(): Long = toEpochDay() * DAY_MS
internal fun PersonalItem.date(): LocalDate = LocalDate.ofEpochDay(Math.floorDiv(timeMs, DAY_MS))

private const val DAY_MS = 86_400_000L
