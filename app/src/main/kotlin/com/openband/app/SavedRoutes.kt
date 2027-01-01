package com.openband.app

import com.openband.app.model.PersonalItem
import com.openband.app.model.PersonalKind
import com.openband.app.model.PersonalStore
import com.openband.app.model.RoutePoint
import com.openband.app.model.RouteStore
import com.openband.app.model.WorkoutLogStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/** Keeps routes in stretches of at most [STRETCH_MS], so that a crash loses no more than the last one. */
class SavedRoutes(private val store: PersonalStore) : RouteStore {
    private val lock = Mutex()

    override fun route(startMs: Long, endMs: Long): Flow<List<RoutePoint>> =
        store.personal(PersonalKind.ROUTE, startMs - STRETCH_MS, endMs).map { items ->
            items.flatMap(::points).filter { it.timeMs in startMs until endMs }.sortedBy { it.timeMs }
        }

    /** @param points oldest first */
    suspend fun add(points: List<RoutePoint>) = lock.withLock { save(points) }

    override suspend fun deleteRoute(startMs: Long, endMs: Long) = lock.withLock {
        store.personal(PersonalKind.ROUTE, startMs - STRETCH_MS, endMs).first().forEach { item ->
            val all = points(item)
            val rest = all.filterNot { it.timeMs in startMs until endMs }
            if (rest.size == all.size) return@forEach
            store.deletePersonal(item.id)
            save(rest)
        }
    }

    /** Deletes routes whose workout is gone. Those of the last hours stay, because a deleted workout can be brought back. */
    suspend fun deleteLeftOver(log: WorkoutLogStore, nowMs: Long) = lock.withLock {
        for (item in store.personal(PersonalKind.ROUTE, endMs = nowMs - KEEP_MS).first()) {
            // One that can't be read comes from a newer version.
            val points = points(item).ifEmpty { continue }
            val kept = log.loggedWorkouts(points.first().timeMs, points.last().timeMs + 1).first().any { !it.dismissed }
            if (!kept) store.deletePersonal(item.id)
        }
    }

    private suspend fun save(points: List<RoutePoint>) {
        var rest = points
        while (rest.isNotEmpty()) {
            val start = rest.first().timeMs
            val part = rest.takeWhile { it.timeMs < start + STRETCH_MS }
            val rows = JSONArray()
            part.forEach { p -> rows.put(JSONArray().put(p.timeMs - start).put(p.latitude).put(p.longitude).put(p.accuracyM).put(p.altitudeM ?: JSONObject.NULL)) }
            store.savePersonal(PersonalItem(PersonalKind.ROUTE, start, JSONObject().put("format", 1).put("points", rows).toString()))
            rest = rest.drop(part.size)
        }
    }

    private fun points(item: PersonalItem): List<RoutePoint> = runCatching {
        val rows = JSONObject(item.body).getJSONArray("points")
        (0 until rows.length()).map { i ->
            val p = rows.getJSONArray(i)
            RoutePoint(item.timeMs + p.getLong(0), p.getDouble(1), p.getDouble(2), p.getDouble(3), if (p.isNull(4)) null else p.getDouble(4))
        }
    }.getOrDefault(emptyList())

    companion object {
        const val STRETCH_MS = 60_000L
        private const val KEEP_MS = 24 * 3_600_000L
    }
}
