package com.openband.app

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BloodGlucoseRecord
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import com.openband.app.model.HealthLink
import com.openband.app.model.MeasurementKind
import com.openband.app.model.SleepStage
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.reflect.KClass

class HealthConnectRecords(private val context: Context) : HealthRecords {
    private val client by lazy { HealthConnectClient.getOrCreate(context) }

    override val isAvailable get() = HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE

    override fun permission(link: HealthLink): String =
        if (link.name.startsWith("WRITE")) HealthPermission.getWritePermission(type(link)) else HealthPermission.getReadPermission(type(link))

    private fun type(link: HealthLink): KClass<out Record> = when (link) {
        HealthLink.WRITE_SLEEP -> SleepSessionRecord::class
        HealthLink.WRITE_WORKOUTS -> ExerciseSessionRecord::class
        HealthLink.WRITE_HEART_RATE -> HeartRateRecord::class
        HealthLink.READ_WEIGHT -> WeightRecord::class
        HealthLink.READ_BLOOD_PRESSURE -> BloodPressureRecord::class
        HealthLink.READ_GLUCOSE -> BloodGlucoseRecord::class
    }

    override suspend fun granted() = client.permissionController.getGrantedPermissions()

    override suspend fun write(records: List<Shared>, version: Long) { client.insertRecords(records.map { record(it, version) }) }

    override suspend fun delete(link: HealthLink, ids: List<String>) =
        ids.chunked(200).forEach { client.deleteRecords(type(link), emptyList(), it) }

    override suspend fun deleteAll(link: HealthLink) =
        client.deleteRecords(type(link), TimeRangeFilter.after(Instant.EPOCH))

    override suspend fun read(link: HealthLink, from: Instant): List<Reading> = when (link) {
        HealthLink.READ_WEIGHT -> all(WeightRecord::class, from).map { Reading(it.metadata.id, it.time.toEpochMilli(), mapOf(MeasurementKind.WEIGHT_KG to it.weight.inKilograms)) }
        HealthLink.READ_BLOOD_PRESSURE -> all(BloodPressureRecord::class, from).map {
            Reading(it.metadata.id, it.time.toEpochMilli(), mapOf(MeasurementKind.BLOOD_PRESSURE_UPPER to it.systolic.inMillimetersOfMercury, MeasurementKind.BLOOD_PRESSURE_LOWER to it.diastolic.inMillimetersOfMercury))
        }
        HealthLink.READ_GLUCOSE -> all(BloodGlucoseRecord::class, from).map { Reading(it.metadata.id, it.time.toEpochMilli(), mapOf(MeasurementKind.GLUCOSE to it.level.inMillimolesPerLiter)) }
        else -> error("$link is not read")
    }

    private suspend fun <T : Record> all(type: KClass<T>, from: Instant): List<T> = buildList {
        var page: String? = null
        do {
            val answer = client.readRecords(ReadRecordsRequest(type, TimeRangeFilter.after(from), pageToken = page))
            addAll(answer.records)
            page = answer.pageToken
        } while (page != null)
    }

    companion object {
        private val band = Device(type = Device.TYPE_FITNESS_BAND)

        private fun offset(timeMs: Long): ZoneOffset = ZoneId.systemDefault().rules.getOffset(Instant.ofEpochMilli(timeMs))
        private fun at(timeMs: Long): Instant = Instant.ofEpochMilli(timeMs)

        internal fun record(shared: Shared, version: Long): Record {
            val about = Metadata.autoRecorded(band, shared.id, version)
            return when (shared) {
                is Shared.Night -> SleepSessionRecord(
                    at(shared.startMs), offset(shared.startMs), at(shared.endMs), offset(shared.endMs), about,
                    stages = shared.stages.mapNotNull { s ->
                        val from = maxOf(s.startMs, shared.startMs)
                        val to = minOf(s.endMs, shared.endMs)
                        if (from < to) SleepSessionRecord.Stage(at(from), at(to), stage(s.stage)) else null
                    },
                )
                is Shared.Exercise -> ExerciseSessionRecord(at(shared.startMs), offset(shared.startMs), at(shared.endMs), offset(shared.endMs), about, exercise(shared.type), shared.type)
                is Shared.Heart -> {
                    val (first, last) = shared.beats.first().first to shared.beats.last().first + 1
                    HeartRateRecord(at(first), offset(first), at(last), offset(last), shared.beats.map { (t, bpm) -> HeartRateRecord.Sample(at(t), bpm.toLong()) }, about)
                }
            }
        }

        private fun stage(stage: SleepStage) = when (stage) {
            SleepStage.AWAKE -> SleepSessionRecord.STAGE_TYPE_AWAKE
            SleepStage.ASLEEP -> SleepSessionRecord.STAGE_TYPE_SLEEPING
            SleepStage.LIGHT -> SleepSessionRecord.STAGE_TYPE_LIGHT
            SleepStage.DEEP -> SleepSessionRecord.STAGE_TYPE_DEEP
            SleepStage.REM -> SleepSessionRecord.STAGE_TYPE_REM
        }

        /** The names come from the screens, or are the person's own words. */
        private fun exercise(type: String?): Int = when (type?.lowercase()) {
            "running", "run" -> ExerciseSessionRecord.EXERCISE_TYPE_RUNNING
            "walking", "walk" -> ExerciseSessionRecord.EXERCISE_TYPE_WALKING
            "cycling", "ride" -> ExerciseSessionRecord.EXERCISE_TYPE_BIKING
            "strength" -> ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING
            "football" -> ExerciseSessionRecord.EXERCISE_TYPE_SOCCER
            "hiking", "hike" -> ExerciseSessionRecord.EXERCISE_TYPE_HIKING
            "rowing" -> ExerciseSessionRecord.EXERCISE_TYPE_ROWING
            "yoga" -> ExerciseSessionRecord.EXERCISE_TYPE_YOGA
            "dancing" -> ExerciseSessionRecord.EXERCISE_TYPE_DANCING
            else -> ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT
        }
    }
}
