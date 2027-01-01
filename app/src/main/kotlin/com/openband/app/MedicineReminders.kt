package com.openband.app

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.openband.app.model.Medicine
import com.openband.app.model.MedicineLog
import com.openband.app.model.Place
import com.openband.app.model.ReminderKind
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Reminds at the minute, also while the app is closed, so Android's own alarm wakes it.
 */
class MedicineReminders(
    private val context: Context,
    private val log: MedicineLog,
    private val reminders: PhoneReminders,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private data class Dose(val medicineId: Long, val date: LocalDate, val time: LocalTime, val atMs: Long)

    private val prefs = context.getSharedPreferences("medicine", Context.MODE_PRIVATE)
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val lock = Mutex()

    /** Never ends. */
    suspend fun follow() {
        var before: List<Medicine>? = null
        log.medicines().collect { medicines ->
            // First by the times as they were. A new time that has already passed today is not due.
            check(before ?: medicines)
            before = medicines
            setAlarm(medicines)
        }
    }

    /** Shows what became due since the last call. */
    suspend fun check() = check(log.medicines().first())

    private suspend fun check(medicines: List<Medicine>) = lock.withLock {
        val now = nowMs()
        val from = maxOf(prefs.getLong("checked", now), now - LATE_MS)
        prefs.edit().putLong("checked", now).apply()
        val due = doses(medicines, now).filter { it.atMs in from + 1..now }
        if (due.isNotEmpty() && ReminderKind.MEDICINE in reminders.settings.value.on) {
            val answered = log.doses(due.minOf { it.date }, due.maxOf { it.date }).first().map { Triple(it.medicineId, it.date, it.time) }.toSet()
            if (due.any { Triple(it.medicineId, it.date, it.time) !in answered }) reminders.show(REMINDER)
        }
        setAlarm(medicines)
    }

    private fun setAlarm(medicines: List<Medicine>) {
        val fire = PendingIntent.getBroadcast(context, 0, Intent(context, MedicineAlarm::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val now = nowMs()
        val next = doses(medicines, now).filter { it.atMs > now }.minOfOrNull { it.atMs } ?: return alarms.cancel(fire)
        if (alarms.canScheduleExactAlarms()) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, fire)
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, fire)
    }

    /** From yesterday to a week ahead, so that one a week is found too. */
    private fun doses(medicines: List<Medicine>, now: Long): List<Dose> {
        val zone = zone()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return (-1L..7L).flatMap { ahead ->
            val date = today.plusDays(ahead)
            medicines.flatMap { m -> m.timesOn(date).map { Dose(m.id, date, it, date.atTime(it).atZone(zone).toInstant().toEpochMilli()) } }
        }
    }

    private companion object {
        /** After the phone was off for longer, an old dose is better looked up in the app. */
        const val LATE_MS = 2 * 3_600_000L
        /** Without the name, because others can see a locked screen. */
        val REMINDER = Reminder(ReminderKind.MEDICINE, "Time for your medicine", "Tap to say if you took it.", Place.MEDICINE)
    }
}

/** For the alarm itself, and for everything after which it has to be set again. */
class MedicineAlarm : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as OpenBandApplication
        val pending = goAsync()
        app.scope.launch { try { app.medicineReminders.check() } finally { pending.finish() } }
    }
}
