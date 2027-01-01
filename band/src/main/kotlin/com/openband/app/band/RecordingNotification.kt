package com.openband.app.band

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import com.openband.app.model.BandState
import com.openband.app.model.BlockReason

/** The notification Android requires while recording, and one that says when recording was cut short. */
internal object RecordingNotification {
    const val ID = 4201
    private const val INTERRUPTED_ID = 4202
    private const val STATUS_CHANNEL = "band_status"
    private const val ALERT_CHANNEL = "band_alerts"

    fun build(context: Context, state: BandState): Notification =
        base(context, STATUS_CHANNEL, NotificationManager.IMPORTANCE_LOW, R.string.band_channel_status)
            .setContentTitle(context.getString(R.string.band_recording))
            .setContentText(describe(context, state))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()

    fun update(context: Context, state: BandState) = manager(context).notify(ID, build(context, state))

    fun showInterrupted(context: Context) = manager(context).notify(
        INTERRUPTED_ID,
        base(context, ALERT_CHANNEL, NotificationManager.IMPORTANCE_HIGH, R.string.band_channel_alerts)
            .setContentTitle(context.getString(R.string.band_interrupted))
            .setContentText(context.getString(R.string.band_interrupted_detail))
            .setAutoCancel(true)
            .build(),
    )

    fun clearInterrupted(context: Context) = manager(context).cancel(INTERRUPTED_ID)

    private fun describe(context: Context, state: BandState): String = when (state) {
        is BandState.Connected -> when {
            !state.receiving -> context.getString(R.string.band_no_signal)
            else -> state.batteryPercent?.let { context.getString(R.string.band_connected_battery, it) }
                ?: context.getString(R.string.band_connected)
        }
        is BandState.Reconnecting -> context.getString(R.string.band_searching)
        is BandState.Blocked -> context.getString(
            when (state.reason) {
                BlockReason.BLUETOOTH_OFF -> R.string.band_bluetooth_off
                BlockReason.PERMISSION_MISSING -> R.string.band_no_permission
                else -> R.string.band_needs_pairing
            },
        )
        else -> context.getString(R.string.band_connecting)
    }

    private fun base(context: Context, channel: String, importance: Int, channelName: Int) =
        base(context, NotificationChannel(channel, context.getString(channelName), importance))

    fun base(context: Context, channel: NotificationChannel): Notification.Builder {
        manager(context).createNotificationChannel(channel.apply { setShowBadge(false) })
        val openApp = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE)
        }
        return Notification.Builder(context, channel.id)
            .setSmallIcon(R.drawable.band_notification)
            .setContentIntent(openApp)
    }

    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)
}
