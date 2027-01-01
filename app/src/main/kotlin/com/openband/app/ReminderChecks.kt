package com.openband.app

import com.openband.app.model.BandState
import com.openband.app.model.MeasurementKind
import com.openband.app.model.MeasurementStore
import com.openband.app.model.MetricsEngine
import com.openband.app.model.Place
import com.openband.app.model.ReminderKind
import com.openband.app.model.ReminderSettings
import com.openband.app.model.SampleStore
import com.openband.app.model.WorkoutLogStore
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first

data class Reminder(val kind: ReminderKind, val title: String, val text: String, val place: Place)

/** What each reminder was last shown for, so that none comes twice. */
interface ReminderMemory {
    operator fun get(kind: ReminderKind): Long
    operator fun set(kind: ReminderKind, value: Long)
}

/** Decides which reminders are due. Showing them is up to the caller. */
class ReminderChecks(
    private val store: SampleStore,
    private val measurements: MeasurementStore,
    private val workoutLog: WorkoutLogStore,
    private val engine: MetricsEngine,
    private val memory: ReminderMemory,
    private val bandState: () -> BandState,
    private val isRecordingOn: () -> Boolean,
    /** The next time the wake alarm goes off, or null. */
    private val nextAlarmMs: () -> Long?,
    /** Steps the phone counted between two times, or null when it can't tell. */
    private val steps: suspend (Long, Long) -> Long?,
    /** True after a long journey, when the usual times are still those of another time zone. */
    private val isFarFromUsual: () -> Boolean,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    suspend fun due(settings: ReminderSettings): List<Reminder> {
        val now = nowMs()
        val local = Instant.ofEpochMilli(now).atZone(zone())
        val night = local.toLocalTime().let { it >= NIGHT || it < MORNING }
        return settings.on.sorted().filter { !night || it == ReminderKind.BEDTIME }.mapNotNull { kind ->
            when (kind) {
                ReminderKind.MORNING_REPORT -> morning(local.toLocalDate(), now)
                ReminderKind.BEDTIME -> bedtime(local.toLocalDate(), local.toLocalTime(), now)
                ReminderKind.JOURNAL -> journal(local.toLocalDate(), local.toLocalTime(), settings.journalAt)
                ReminderKind.BAND_BATTERY -> battery()
                ReminderKind.RECORDING_STOPPED -> stopped(now)
                ReminderKind.HIGH_HEART_RATE -> heart(kind, now) { it >= settings.highBpm }
                ReminderKind.LOW_HEART_RATE -> heart(kind, now) { it <= settings.lowBpm }
                // To the minute, by [MedicineReminders].
                ReminderKind.MEDICINE -> null
            }
        }
    }

    /** True while a report may still come this morning, so that the scores are worth updating more often. */
    fun awaitsReport(settings: ReminderSettings): Boolean {
        val local = Instant.ofEpochMilli(nowMs()).atZone(zone())
        return ReminderKind.MORNING_REPORT in settings.on && local.toLocalTime() in MORNING..LocalTime.NOON &&
            memory[ReminderKind.MORNING_REPORT] != local.toLocalDate().toEpochDay()
    }

    private suspend fun morning(today: LocalDate, now: Long): Reminder? {
        val day = store.daily(today, today).first().firstOrNull() ?: return null
        val sleep = day.sleep ?: return null
        if (now - sleep.endMs !in UP_FOR_MS..REPORT_WITHIN_MS || !firstTime(ReminderKind.MORNING_REPORT, today.toEpochDay())) return null
        val minutes = (sleep.asleepMs ?: (sleep.endMs - sleep.startMs)) / 60_000
        val recovery = day.recovery?.let { "Recovery is ${it.roundToInt()} out of 100." } ?: "Recovery needs a few more nights."
        return Reminder(ReminderKind.MORNING_REPORT, "You slept ${minutes / 60}h ${"%02d".format(minutes % 60)}m", recovery, Place.TODAY)
    }

    private suspend fun bedtime(today: LocalDate, time: LocalTime, now: Long): Reminder? {
        // With an alarm the time to get up is known, but not when they are tired.
        if (isFarFromUsual()) return null
        // After midnight it is still about the night that belongs to the day before.
        val day = if (time < MORNING) today.minusDays(1) else today
        val need = engine.sleepNeed(store.daily(day.minusDays(HISTORY_DAYS), day).first(), day, store.profile().first(), zone()) ?: return null
        val alarm = nextAlarmMs()?.takeIf { it - now < DAY_MS }
        val wake = alarm ?: need.usualWake?.let { day.plusDays(1).atTime(it).atZone(zone()).toInstant().toEpochMilli() } ?: return null
        val bed = need.bedtimeMs(wake)
        if (now !in bed - BEDTIME_AHEAD_MS until bed || !firstTime(ReminderKind.BEDTIME, day.toEpochDay())) return null
        fun clock(ms: Long) = CLOCK.format(Instant.ofEpochMilli(ms).atZone(zone()))
        return Reminder(ReminderKind.BEDTIME, "In bed by ${clock(bed)}", "That gives you the ${need.totalMin / 60}h ${"%02d".format(need.totalMin % 60)}m you need before ${clock(wake)}.", Place.SLEEP_NEED)
    }

    private suspend fun journal(today: LocalDate, time: LocalTime, at: LocalTime): Reminder? {
        if (time < at) return null
        val start = today.atStartOfDay(zone()).toInstant().toEpochMilli()
        if (store.journal(start, start + DAY_MS).first().isNotEmpty() || !firstTime(ReminderKind.JOURNAL, today.toEpochDay())) return null
        return Reminder(ReminderKind.JOURNAL, "How was your day?", "Tell the assistant, or log it yourself.", Place.JOURNAL)
    }

    private fun battery(): Reminder? {
        val percent = (bandState() as? BandState.Connected)?.batteryPercent ?: return null
        // Charged in between, so the next low battery is a new one.
        if (percent >= CHARGED_PERCENT) memory[ReminderKind.BAND_BATTERY] = 0
        if (percent > LOW_PERCENT || !firstTime(ReminderKind.BAND_BATTERY, 1)) return null
        return Reminder(ReminderKind.BAND_BATTERY, "Band battery at $percent%", "Charge it before tonight, so the night is recorded.", Place.TODAY)
    }

    private suspend fun stopped(now: Long): Reminder? {
        if (!isRecordingOn()) return null
        val last = store.latestSample().first()?.timeMs ?: return null
        if (now - last < SILENT_MS) return null
        // Just before the last heartbeat too, because the band notices a moment later or earlier.
        val wrist = measurements.measurements(MeasurementKind.ON_WRIST, last - 5 * 60_000L, now + 1).first().lastOrNull()
        if (wrist?.value == 0.0 || !firstTime(ReminderKind.RECORDING_STOPPED, last)) return null
        return Reminder(ReminderKind.RECORDING_STOPPED, "No heart rate for an hour", "Check that the band is on, charged and near your phone, and that Bluetooth is on.", Place.TODAY)
    }

    private suspend fun heart(kind: ReminderKind, now: Long, isOut: (Double) -> Boolean): Reminder? {
        if (now - memory[kind] < HEART_PAUSE_MS || workoutLog.runningWorkout().first() != null) return null
        val minutes = store.samples(now - HEART_MINUTES * 60_000L, now).groupBy { (now - 1 - it.timeMs) / 60_000 }.mapValues { (_, s) -> s.map { it.bpm }.average() }
        if (minutes.size < HEART_MINUTES || !minutes.values.all(isOut)) return null
        // Walking and housework raise the heart rate too, and the band doesn't send movement.
        if (kind == ReminderKind.HIGH_HEART_RATE && (steps(now - HEART_MINUTES * 60_000L, now) ?: 0) >= WALKING_STEPS) return null
        memory[kind] = now
        val bpm = minutes.values.average().roundToInt()
        return if (kind == ReminderKind.HIGH_HEART_RATE) Reminder(kind, "Heart rate around $bpm for ten minutes", "If you were moving, that explains it. If you were resting, it is worth a look.", Place.LIVE)
        else Reminder(kind, "Heart rate around $bpm for ten minutes", "That is below the limit you set. It can be normal for you at rest.", Place.LIVE)
    }

    private fun firstTime(kind: ReminderKind, value: Long): Boolean = (memory[kind] != value).also { if (it) memory[kind] = value }

    private companion object {
        val NIGHT: LocalTime = LocalTime.of(23, 0)
        val MORNING: LocalTime = LocalTime.of(7, 0)
        val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
        const val DAY_MS = 86_400_000L
        const val HISTORY_DAYS = 60L
        /** Sooner than this they may just turn over and sleep on. */
        const val UP_FOR_MS = 45 * 60_000L
        /** Later than this it is no news any more. */
        const val REPORT_WITHIN_MS = 5 * 3_600_000L
        const val BEDTIME_AHEAD_MS = 30 * 60_000L
        const val SILENT_MS = 3_600_000L
        const val LOW_PERCENT = 20
        const val CHARGED_PERCENT = 50
        const val HEART_MINUTES = 10
        const val WALKING_STEPS = 100
        const val HEART_PAUSE_MS = 3 * 3_600_000L
    }
}
