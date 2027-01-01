package com.openband.app.band

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.os.SystemClock
import com.openband.app.model.AlarmState
import com.openband.app.model.BandHaptics
import com.openband.app.model.BuzzResult
import com.openband.app.model.HapticsAccess
import com.openband.app.model.WakeAlarm
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

private const val REPLY_WAIT_MS = 3_000L
private const val BUZZ_SPACING_MS = 1_000L

/** The band's motor might shake it enough to count as a tap, so taps this soon after a buzz are ignored. */
internal const val IGNORE_TAPS_MS = 4_000L

/** Told what happens on the connection that the recording keeps open. */
internal interface ConnectionListener {
    fun connected(connection: BandConnection)
    fun disconnected(connection: BandConnection)

    /**
     * One complete packet of the band's own, not a heart rate. Returns false for a tap that was meant for the alarm or
     * may come from the motor, so it isn't a moment that the person marked.
     */
    fun frame(frame: ByteArray): Boolean
}

/** Buzzes the band over the recording's connection, and keeps the wake alarm. The phone keeps the time. */
internal class Haptics(
    private val context: Context,
    private val settings: Settings,
    private val now: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val elapsed: () -> Long = SystemClock::elapsedRealtime,
) : BandHaptics, ConnectionListener {
    private val alarmManager = context.getSystemService(AlarmManager::class.java)
    private val frames = MutableSharedFlow<ByteArray>(
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    private val oneBuzz = Mutex()
    private var connection: BandConnection? = null

    @Volatile
    private var lastBuzzAt: Long? = null

    @Volatile
    private var alarmStoppedAt: Long? = null

    override val access = MutableStateFlow(HapticsAccess.NOT_CONNECTED)
    override val alarm = MutableStateFlow(settings.alarm)
    override val alarmState = MutableStateFlow<AlarmState>(AlarmState.Off)

    // --- Buzzing ---

    @Synchronized
    override fun connected(connection: BandConnection) {
        this.connection = connection
        access.value = if (connection.canBuzz) HapticsAccess.READY else HapticsAccess.NOT_PAIRED
    }

    @Synchronized
    override fun disconnected(connection: BandConnection) {
        // A recording that is shutting down must not hide the one that replaced it.
        if (this.connection !== connection) return
        this.connection = null
        access.value = HapticsAccess.NOT_CONNECTED
    }

    override fun frame(frame: ByteArray): Boolean {
        frames.tryEmit(frame)
        if (decodeEvent(frame) != BandEvent.Tap) return true
        if (isRecent(lastBuzzAt)) return false
        // Someone half asleep taps more than once, so the taps just after the one that stopped the alarm count as well.
        val forAlarm = alarmState.value is AlarmState.GoingOff || isRecent(alarmStoppedAt)
        stopAlarm()
        return !forAlarm
    }

    private fun isRecent(at: Long?) = at != null && elapsed() - at < IGNORE_TAPS_MS

    override suspend fun buzz() = buzz(pulses = 1)

    suspend fun buzz(pulses: Int): BuzzResult = oneBuzz.withLock {
        val connection = synchronized(this) { connection } ?: return BuzzResult.NOT_CONNECTED
        if (!connection.canBuzz) return BuzzResult.NOT_PAIRED
        lastBuzzAt?.let { delay(BUZZ_SPACING_MS - (elapsed() - it)) }
        coroutineScope {
            // Listening starts before the command goes out, so a quick answer isn't missed.
            val outcome = async(start = CoroutineStart.UNDISPATCHED) {
                withTimeoutOrNull(REPLY_WAIT_MS) { frames.mapNotNull(BuzzCommand::outcome).first() }
            }
            lastBuzzAt = elapsed()
            if (!connection.buzz(pulses)) {
                outcome.cancel()
                return@coroutineScope BuzzResult.FAILED
            }
            when (outcome.await()) {
                true -> BuzzResult.CONFIRMED
                false -> BuzzResult.FAILED
                null -> BuzzResult.SENT
            }
        }
    }

    // --- The alarm ---

    /** Call once when the app starts: Android forgets alarms when the app is force-stopped. */
    @Synchronized
    fun restore() {
        val next = settings.nextAlarmMs ?: return
        when {
            next > now() -> arm(next)
            // Probably being delivered right now.
            now() - next < 60_000 -> alarmState.value = AlarmState.Waiting(next)
            else -> moveOn(next)
        }
    }

    /** Call after a restart of the phone, and when its clock or time zone changes. */
    @Synchronized
    fun reschedule() {
        val alarm = alarm.value ?: return
        if (!alarm.enabled || alarmState.value is AlarmState.GoingOff) return
        arm(nextAfter(alarm, maxOf(now(), settings.alarmDoneMs)))
    }

    @Synchronized
    override fun saveAlarm(alarm: WakeAlarm?): Boolean {
        val active = alarm?.enabled == true
        if (active && !alarmManager.canScheduleExactAlarms()) return false
        // After an early wake-up, saving the same time again must not make it go off a second time that day.
        val done = if (alarm?.time == this.alarm.value?.time) settings.alarmDoneMs else 0
        store(alarm)
        arm(if (alarm != null && active) nextAfter(alarm, maxOf(now(), done)) else null)
        return true
    }

    @Synchronized
    override fun goOffNow() {
        if (alarmState.value !is AlarmState.Waiting) return
        val due = settings.nextAlarmMs ?: return
        val backup = alarm.value?.phoneBackup ?: true
        moveOn(due)
        alarmState.value = AlarmState.GoingOff(now(), onPhone = false)
        AlarmService.start(context, backup)
    }

    /** The phone is ringing now, because the band didn't do the job. */
    @Synchronized
    fun ringingOnPhone() {
        val state = alarmState.value
        if (state is AlarmState.GoingOff) alarmState.value = state.copy(onPhone = true)
    }

    @Synchronized
    override fun stopAlarm() {
        if (alarmState.value !is AlarmState.GoingOff) return
        alarmStoppedAt = elapsed()
        alarmState.value = waitingOrOff()
        AlarmNotification.stopRinging(context)
    }

    /** Marks the alarm at [due] as done, and sets the next one if it repeats. */
    private fun moveOn(due: Long) {
        settings.alarmDoneMs = due
        val alarm = alarm.value
        if (alarm == null || !alarm.enabled) return arm(null)
        if (alarm.days.isEmpty()) {
            store(alarm.copy(enabled = false))
            arm(null)
        } else {
            arm(nextAfter(alarm, maxOf(now(), due)))
        }
    }

    private fun store(alarm: WakeAlarm?) {
        settings.alarm = alarm
        this.alarm.value = alarm
    }

    private fun arm(atMs: Long?) {
        settings.nextAlarmMs = atMs
        val ring = AlarmReceiver.ring(context)
        if (atMs == null) {
            alarmManager.cancel(ring)
        } else {
            try {
                // This kind goes off on time even in power saving mode, and shows the alarm icon.
                alarmManager.setAlarmClock(AlarmManager.AlarmClockInfo(atMs, openApp()), ring)
            } catch (e: SecurityException) {
                // The permission was taken away since the alarm was saved. Don't claim that it is set.
                settings.nextAlarmMs = null
            }
        }
        alarmState.value = waitingOrOff()
    }

    private fun waitingOrOff() = settings.nextAlarmMs?.let(AlarmState::Waiting) ?: AlarmState.Off

    private fun nextAfter(alarm: WakeAlarm, afterMs: Long) =
        nextAlarm(alarm, Instant.ofEpochMilli(afterMs).atZone(zone())).toInstant().toEpochMilli()

    private fun openApp(): PendingIntent? =
        context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE)
        }
}

/** The first moment after [after] when [alarm] is due. A time that a clock change skips moves to just after it. */
internal fun nextAlarm(alarm: WakeAlarm, after: ZonedDateTime): ZonedDateTime =
    generateSequence(after.toLocalDate()) { it.plusDays(1) }
        .filter { alarm.days.isEmpty() || it.dayOfWeek in alarm.days }
        .map { it.atTime(alarm.time).atZone(after.zone) }
        .first { it.isAfter(after) }
