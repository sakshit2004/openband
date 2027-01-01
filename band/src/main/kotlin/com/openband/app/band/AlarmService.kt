package com.openband.app.band

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import com.openband.app.model.AlarmState
import com.openband.app.model.BuzzResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal const val BUZZ_EVERY_MS = 8_000L
internal const val MISSES_BEFORE_PHONE = 3
internal const val BAND_ONLY_MS = 2 * 60_000L
internal const val GIVE_UP_MS = 10 * 60_000L
private const val EXTRA_BACKUP = "phone_backup"

/** Buzzes until cancelled or [GIVE_UP_MS]. If the band can't do it, or nobody reacts, [ringPhone] takes over. */
internal suspend fun ring(phoneBackup: Boolean, buzz: suspend () -> BuzzResult, ringPhone: () -> Unit) {
    withTimeoutOrNull(GIVE_UP_MS) {
        withTimeoutOrNull(if (phoneBackup) BAND_ONLY_MS else GIVE_UP_MS) {
            var misses = 0
            while (!phoneBackup || misses < MISSES_BEFORE_PHONE) {
                val worked = buzz().let { it == BuzzResult.CONFIRMED || it == BuzzResult.SENT }
                misses = if (worked) 0 else misses + 1
                delay(BUZZ_EVERY_MS)
            }
        }
        if (phoneBackup) {
            ringPhone()
            // The band may be back in the meantime, and it can still help.
            while (true) {
                buzz()
                delay(BUZZ_EVERY_MS)
            }
        }
    }
}

/** Runs while the alarm is going off. Doesn't need Bluetooth, so the phone can always ring. */
class AlarmService : Service() {
    private val scope = CoroutineScope(Dispatchers.Default)
    private val haptics by lazy { Band.get(this).alarmHaptics }
    private val wakeLock by lazy {
        getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "openband:alarm")
    }
    private var started = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = AlarmNotification.buzzing(this)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val type = ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED
                startForeground(AlarmNotification.BUZZING_ID, notification, type)
            } else {
                startForeground(AlarmNotification.BUZZING_ID, notification)
            }
        } catch (e: Exception) {
            fallBack(this, e)
            stopSelf()
            return START_NOT_STICKY
        }
        if (!started) {
            started = true
            wakeLock.acquire(GIVE_UP_MS + 60_000)
            val backup = intent?.getBooleanExtra(EXTRA_BACKUP, true) ?: true
            val ringing = scope.launch {
                ring(backup, { haptics.buzz(BuzzCommand.MAX_PULSES) }, { ringPhone(this@AlarmService) })
                haptics.stopAlarm()
            }
            scope.launch {
                haptics.alarmState.first { it !is AlarmState.GoingOff }
                ringing.cancel()
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        if (wakeLock.isHeld) wakeLock.release()
        // Covers Android ending the service, so the app doesn't go on saying that the alarm is ringing.
        haptics.stopAlarm()
        super.onDestroy()
    }

    internal companion object {
        fun start(context: Context, phoneBackup: Boolean) {
            try {
                context.startForegroundService(
                    Intent(context, AlarmService::class.java).putExtra(EXTRA_BACKUP, phoneBackup),
                )
            } catch (e: Exception) {
                fallBack(context, e)
            }
        }

        /** Rings with just a notification, whatever the backup setting: a missed alarm is worse than a loud one. */
        private fun fallBack(context: Context, reason: Exception) {
            Log.e("BandAlarm", "Android refused the alarm service", reason)
            ringPhone(context)
        }

        private fun ringPhone(context: Context) {
            Band.get(context).alarmHaptics.ringingOnPhone()
            AlarmNotification.ring(context)
        }
    }
}

/** Android calls this when the alarm is due, and when Stop is pressed in the notification. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val haptics = Band.get(context).alarmHaptics
        when (intent.action) {
            RING -> haptics.goOffNow()
            STOP -> haptics.stopAlarm()
        }
    }

    internal companion object {
        private const val RING = "com.openband.app.band.RING"
        private const val STOP = "com.openband.app.band.STOP"

        fun ring(context: Context) = pending(context, RING)
        fun stop(context: Context) = pending(context, STOP)

        private fun pending(context: Context, action: String): PendingIntent = PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, AlarmReceiver::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}

/**
 * The phone's alarm sound is played by Android as part of a notification that repeats until it is dismissed.
 * That works from the background, where an app may not always play sound itself.
 */
internal object AlarmNotification {
    const val BUZZING_ID = 4203
    private const val RINGING_ID = 4204
    private const val RINGING_CHANNEL = "band_alarm_sound"

    fun buzzing(context: Context): Notification = build(
        context,
        NotificationChannel(
            "band_alarm_buzz",
            context.getString(R.string.band_channel_alarm_buzz),
            NotificationManager.IMPORTANCE_LOW,
        ),
    )

    fun ring(context: Context) {
        val sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        val asAlarm = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
        val channel = NotificationChannel(
            RINGING_CHANNEL,
            context.getString(R.string.band_channel_alarm_sound),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            setSound(sound, asAlarm)
            enableVibration(true)
        }
        val notification = build(context, channel)
        notification.flags = notification.flags or Notification.FLAG_INSISTENT
        manager(context).notify(RINGING_ID, notification)
    }

    fun stopRinging(context: Context) = manager(context).cancel(RINGING_ID)

    /** Whether [ring] would make a sound. The user can switch off all notifications, or only this kind. */
    fun canRing(context: Context): Boolean {
        val channel = manager(context).getNotificationChannel(RINGING_CHANNEL)
        return manager(context).areNotificationsEnabled() &&
            (channel == null || channel.importance >= NotificationManager.IMPORTANCE_DEFAULT && channel.sound != null)
    }

    private fun build(context: Context, channel: NotificationChannel): Notification {
        val stop = AlarmReceiver.stop(context)
        return RecordingNotification.base(context, channel)
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentTitle(context.getString(R.string.band_alarm))
            .setContentText(context.getString(R.string.band_alarm_detail))
            .setDeleteIntent(stop)
            .addAction(Notification.Action.Builder(null, context.getString(R.string.band_alarm_stop), stop).build())
            .build()
    }

    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)
}
