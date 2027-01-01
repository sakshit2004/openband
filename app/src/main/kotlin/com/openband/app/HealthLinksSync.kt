package com.openband.app

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import com.openband.app.model.HealthLink
import com.openband.app.model.HealthLinks
import com.openband.app.model.Measurement
import com.openband.app.model.MeasurementKind
import com.openband.app.model.MeasurementStore
import com.openband.app.model.SampleStore
import com.openband.app.model.StageSpan
import com.openband.app.model.WorkoutLogStore
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Something this app gives to Health Connect. The same [id] replaces an earlier one. */
sealed interface Shared {
    val id: String
    data class Night(override val id: String, val startMs: Long, val endMs: Long, val stages: List<StageSpan>) : Shared
    data class Exercise(override val id: String, val startMs: Long, val endMs: Long, val type: String?) : Shared
    /** Pairs of time and bpm, oldest first, within one hour. */
    data class Heart(override val id: String, val beats: List<Pair<Long, Int>>) : Shared
}

/** What another app wrote. [values] by [MeasurementKind]. */
data class Reading(val id: String, val timeMs: Long, val values: Map<String, Double>)

/** Health Connect, or a stand-in for tests. */
interface HealthRecords {
    val isAvailable: Boolean
    fun permission(link: HealthLink): String
    suspend fun granted(): Set<String>
    suspend fun write(records: List<Shared>, version: Long)
    suspend fun delete(link: HealthLink, ids: List<String>)
    /** Only what this app wrote. */
    suspend fun deleteAll(link: HealthLink)
    /** Only what other apps wrote. */
    suspend fun read(link: HealthLink, from: Instant): List<Reading>
}

/** Keeps Health Connect and the app's own store in step, for the kinds the person turned on. */
class HealthLinksSync(
    private val context: Context,
    private val store: SampleStore,
    private val log: WorkoutLogStore,
    private val measurements: MeasurementStore,
    private val records: HealthRecords,
    private val scope: CoroutineScope,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : HealthLinks {
    private val prefs = context.getSharedPreferences("health_links", Context.MODE_PRIVATE)
    private val lock = Mutex()
    private var ask: ActivityResultLauncher<Set<String>>? = null
    private var asked: HealthLink? = null

    override val available = MutableStateFlow(records.isAvailable)
    override val on = MutableStateFlow(emptySet<HealthLink>())

    /** Call from onCreate of the activity. */
    fun attach(activity: ComponentActivity) {
        ask = activity.registerForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted ->
            val link = asked ?: return@registerForActivityResult
            asked = null
            when {
                records.permission(link) in granted -> turn(link, true)
                // Android no longer shows its question once it has been refused for good.
                !activity.shouldShowRequestPermissionRationale(records.permission(link)) ->
                    runCatching { activity.startActivity(Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS)) }
            }
        }
    }

    override fun set(link: HealthLink, on: Boolean) {
        scope.launch {
            try {
                if (!on || records.permission(link) in records.granted()) turn(link, on)
                else { asked = link; ask?.launch(setOf(records.permission(link))) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Health Connect did not answer", e)
            }
        }
    }

    private fun wanted() = prefs.getStringSet("on", null).orEmpty().mapNotNull { name -> HealthLink.entries.find { it.name == name } }.toSet()

    private fun turn(link: HealthLink, isOn: Boolean) {
        val wanted = if (isOn) wanted() + link else wanted() - link
        prefs.edit().putStringSet("on", wanted.map { it.name }.toSet()).remove(filled(link)).apply()
        if (isOn) scope.launch { sync(reading = true) } else on.value -= link
    }

    /** @param reading only while the app is on the screen, because Health Connect refuses otherwise */
    suspend fun sync(reading: Boolean) = lock.withLock {
        available.value = records.isAvailable
        if (!records.isAvailable || wanted().isEmpty()) { on.value = emptySet(); return@withLock }
        val granted = try {
            records.granted()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Health Connect did not answer", e)
            return@withLock
        }
        on.value = wanted().filter { records.permission(it) in granted }.toSet()
        for (link in on.value) {
            try {
                if (link.writes) write(link) else if (reading) read(link)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // One kind may fail, for example when Health Connect wants a pause. The next run goes on from there.
                Log.e(TAG, "Could not sync $link", e)
            }
        }
    }

    private suspend fun write(link: HealthLink) {
        val now = nowMs()
        // Heart rate is a lot to read, so after the first time only the last days are compared.
        val days = if (link == HealthLink.WRITE_HEART_RATE && prefs.getBoolean(filled(link), false)) RECENT_DAYS else ALL_DAYS
        val firstDay = Instant.ofEpochMilli(now).atZone(zone()).toLocalDate().minusDays(days)
        val from = firstDay.atStartOfDay(zone()).toInstant().toEpochMilli()
        val written = written(link).toMutableMap()
        val present = mutableSetOf<String>()

        suspend fun put(all: List<Shared>) {
            present += all.map { it.id }
            // Text, because the hash of an enum differs from one start of the app to the next.
            all.map { it to it.toString().hashCode().toString() }.filter { (r, hash) -> written[r.id] != hash }.chunked(BATCH).forEach { part ->
                records.write(part.map { it.first }, now)
                part.forEach { (r, hash) -> written[r.id] = hash }
                keep(link, written)
            }
        }
        when (link) {
            HealthLink.WRITE_SLEEP -> put(nights(firstDay, from, now))
            HealthLink.WRITE_WORKOUTS -> put(workouts(from, now))
            // Whole hours, also where the time zone is half an hour off.
            else -> for (start in Math.floorDiv(from, HOUR_MS) * HOUR_MS until now step DAY_MS) put(heart(start, minOf(now, start + DAY_MS)))
        }
        // Corrected or deleted since.
        val gone = written.keys.filter { it !in present && startOf(it) in from until now }
        if (gone.isNotEmpty()) records.delete(link, gone)
        written -= gone.toSet()
        // Older ones are never compared again.
        written.keys.removeAll { startOf(it) < now - (ALL_DAYS + 5) * DAY_MS }
        keep(link, written)
        prefs.edit().putBoolean(filled(link), true).apply()
    }

    private suspend fun nights(firstDay: LocalDate, from: Long, now: Long): List<Shared> =
        store.daily(firstDay, firstDay.plusDays(ALL_DAYS + 1)).first().flatMap { listOfNotNull(it.sleep) + it.naps }
            .filter { it.startMs >= from && it.endMs <= now }.distinctBy { it.startMs }.map { Shared.Night("sleep-${it.startMs}", it.startMs, it.endMs, it.stages) }

    private suspend fun workouts(from: Long, now: Long): List<Shared> {
        val scored = store.workouts(from, now).first()
        // Those with too little heart rate have no result, but they did happen.
        val said = log.loggedWorkouts(from, now).first().filter { l -> !l.dismissed && l.startMs >= from && scored.none { it.startMs < (l.endMs ?: now) && it.endMs > l.startMs } }
        return (scored.map { Triple(it.startMs, it.endMs, it.type) } + said.mapNotNull { l -> l.endMs?.let { Triple(l.startMs, it, l.type) } })
            .filter { (start, end) -> end in (start + 1)..now }.distinctBy { it.first }
            .map { (start, end, type) -> Shared.Exercise("workout-$start", start, end, type) }
    }

    private suspend fun heart(from: Long, to: Long): List<Shared> {
        return store.samples(from, to).groupBy { Math.floorDiv(it.timeMs, HOUR_MS) * HOUR_MS }.map { (hour, samples) ->
            Shared.Heart("heart-$hour", samples.distinctBy { it.timeMs / BEAT_EVERY_MS }.map { it.timeMs to it.bpm })
        }
    }

    private suspend fun read(link: HealthLink) {
        val seen = prefs.getStringSet("seen_$link", null).orEmpty()
        val all = records.read(link, Instant.ofEpochMilli(nowMs() - ALL_DAYS * DAY_MS))
        // Only once each, so that an entry the person deleted here doesn't come back.
        val new = all.filter { it.id !in seen }.flatMap { r -> r.values.map { (kind, value) -> Measurement(r.timeMs, kind, value, SOURCE) } }
        if (new.isNotEmpty()) {
            measurements.addMeasurements(new)
            if (link == HealthLink.READ_WEIGHT) {
                val newest = measurements.measurements(MeasurementKind.WEIGHT_KG, Long.MIN_VALUE, Long.MAX_VALUE).first().last()
                if (newest in new) store.saveProfile(store.profile().first().copy(weightKg = newest.value))
            }
        }
        prefs.edit().putStringSet("seen_$link", all.map { it.id }.toSet()).apply()
    }

    /** Also turns the writing off, or it would all come back within the hour. */
    override suspend fun removeWritten(): Boolean = lock.withLock {
        try {
            val writing = HealthLink.entries.filter { it.writes }
            val granted = records.granted()
            prefs.edit().putStringSet("on", wanted().filterNot { it.writes }.map { it.name }.toSet()).apply()
            on.value = on.value.filterNot { it.writes }.toSet()
            var all = true
            writing.forEach { link ->
                if (written(link).isEmpty() && !prefs.getBoolean(filled(link), false)) return@forEach
                // Without the permission Health Connect refuses, and the person has to delete it there.
                if (records.permission(link) !in granted) { all = false; return@forEach }
                records.deleteAll(link)
                prefs.edit().remove("written_$link").remove(filled(link)).apply()
            }
            all
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Could not take back what was written", e)
            false
        }
    }

    private val HealthLink.writes get() = name.startsWith("WRITE")
    private fun filled(link: HealthLink) = "filled_$link"
    private fun startOf(id: String) = id.substringAfterLast('-').toLong()
    private fun written(link: HealthLink) = prefs.getStringSet("written_$link", null).orEmpty().associate { it.substringBefore('=') to it.substringAfter('=') }
    private fun keep(link: HealthLink, written: Map<String, String>) = prefs.edit().putStringSet("written_$link", written.map { (id, hash) -> "$id=$hash" }.toSet()).apply()

    private companion object {
        const val TAG = "OpenBand"
        const val SOURCE = "health_connect"
        const val HOUR_MS = 3_600_000L
        const val DAY_MS = 24 * HOUR_MS
        const val BEAT_EVERY_MS = 10_000L
        const val ALL_DAYS = 30L
        const val RECENT_DAYS = 2L
        /** An hour of heart rate is large, and Health Connect limits how much comes at once. */
        const val BATCH = 24
    }
}
