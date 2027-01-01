package com.openband.app

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.request.AggregateGroupByDurationRequest
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.time.TimeRangeFilter
import com.openband.app.model.Measurement
import com.openband.app.model.MeasurementKind
import com.openband.app.model.MeasurementStore
import com.openband.app.model.PhoneSteps
import com.openband.app.model.StepsAccess
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Where the steps come from. */
interface StepSource {
    suspend fun access(): StepsAccess
    /** Steps by the start of the hour. Hours without any record are left out. [from] is the start of an hour. */
    suspend fun hourly(from: Instant, to: Instant): Map<Instant, Long>
    /** Steps in between, or null when none were recorded. */
    suspend fun count(from: Instant, to: Instant): Long? = null
    /** What to ask the person for. */
    fun permissions(): Set<String> = emptySet()
}

/** Android's own store of health data. It counts the same steps once when several apps have written them. */
class HealthConnect(private val context: Context) : StepSource {
    private val client by lazy { HealthConnectClient.getOrCreate(context) }

    override suspend fun access() = when {
        HealthConnectClient.getSdkStatus(context) != HealthConnectClient.SDK_AVAILABLE -> StepsAccess.NOT_AVAILABLE
        READ_STEPS in client.permissionController.getGrantedPermissions() -> StepsAccess.ALLOWED
        else -> StepsAccess.NEEDS_PERMISSION
    }

    override suspend fun hourly(from: Instant, to: Instant): Map<Instant, Long> =
        client.aggregateGroupByDuration(
            AggregateGroupByDurationRequest(setOf(StepsRecord.COUNT_TOTAL), TimeRangeFilter.between(from, to), Duration.ofHours(1)),
        ).mapNotNull { hour -> hour.result[StepsRecord.COUNT_TOTAL]?.let { hour.startTime to it } }.toMap()

    override suspend fun count(from: Instant, to: Instant): Long? =
        client.aggregate(AggregateRequest(setOf(StepsRecord.COUNT_TOTAL), TimeRangeFilter.between(from, to)))[StepsRecord.COUNT_TOTAL]

    /** Reading while the app is closed is a separate question, which older versions of Health Connect don't know. */
    override fun permissions(): Set<String> {
        val background = client.features.getFeatureStatus(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND)
        return if (background == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE) setOf(READ_STEPS, HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND) else setOf(READ_STEPS)
    }

    companion object {
        val READ_STEPS = HealthPermission.getReadPermission(StepsRecord::class)
    }
}

/** Copies the phone's steps into the app's own store, while the app is open. Health Connect may refuse otherwise. */
class HealthConnectSteps(
    private val context: Context,
    private val measurements: MeasurementStore,
    private val source: StepSource = HealthConnect(context),
    private val now: () -> Instant = Instant::now,
) : PhoneSteps {
    private val prefs = context.getSharedPreferences("steps", Context.MODE_PRIVATE)
    private val lock = Mutex()
    private var readAll = false
    private var ask: ActivityResultLauncher<Set<String>>? = null
    override val access = MutableStateFlow(StepsAccess.NOT_AVAILABLE)

    /** Call from onCreate of the activity. [onAllowed] runs when the person has said yes. */
    fun attach(activity: ComponentActivity, onAllowed: () -> Unit) {
        ask = activity.registerForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted ->
            when {
                HealthConnect.READ_STEPS in granted -> onAllowed()
                // Android no longer shows its question once it has been refused for good.
                !activity.shouldShowRequestPermissionRationale(HealthConnect.READ_STEPS) ->
                    runCatching { activity.startActivity(Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS)) }
            }
        }
    }

    override fun askPermission() { ask?.launch(source.permissions()) }

    /** null when the phone can't tell, for example because the person allowed steps only while the app is open. */
    suspend fun count(from: Instant, to: Instant): Long? = try {
        if (source.access() == StepsAccess.ALLOWED) source.count(from, to) else null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    suspend fun refresh() = lock.withLock {
        try {
            access.value = source.access()
            if (access.value != StepsAccess.ALLOWED) return@withLock
            val now = now()
            val days = if (readAll) RECENT_DAYS else ALL_DAYS
            // Whole local hours, so that they add up to local days also where the offset is half an hour.
            val from = maxOf(now.minus(days, ChronoUnit.DAYS), Instant.ofEpochMilli(prefs.getLong(NOT_BEFORE, 0)))
                .atZone(ZoneId.systemDefault()).truncatedTo(ChronoUnit.HOURS).toInstant()
            if (from >= now) return@withLock
            measurements.addMeasurements(source.hourly(from, now).map { (hour, steps) ->
                Measurement(hour.toEpochMilli(), MeasurementKind.STEPS, steps.toDouble(), "phone")
            })
            readAll = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The phone keeps the steps, and the next run tries again.
            Log.e("OpenBand", "Could not read the steps", e)
        }
    }

    /** Runs [delete] without letting older steps come back afterwards. */
    suspend fun deleting(delete: suspend () -> Unit) = lock.withLock {
        // The hour that is running started before the delete, so counting goes on from the next one.
        prefs.edit().putLong(NOT_BEFORE, now().plus(1, ChronoUnit.HOURS).toEpochMilli()).commit()
        delete()
    }

    /** Runs [restore], after which the steps missing from the backup are read again. */
    suspend fun <T> replacing(restore: suspend () -> T): T = lock.withLock { readAll = false; restore() }

    private companion object {
        const val NOT_BEFORE = "not_before_ms"
        /** Health Connect gives an app no more than the 30 days before it was allowed. */
        const val ALL_DAYS = 30L
        /** Other apps may add their steps late. */
        const val RECENT_DAYS = 2L
    }
}
