package com.openband.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import com.openband.app.model.Place
import com.openband.app.model.ReminderKind
import com.openband.app.model.ReminderSettings
import com.openband.app.model.Reminders
import java.time.LocalTime
import kotlinx.coroutines.flow.MutableStateFlow

/** The person's choices about reminders, and Android's notifications for them. */
class PhoneReminders(private val context: Context) : Reminders, ReminderMemory {
    private val prefs = context.getSharedPreferences("reminders", Context.MODE_PRIVATE)
    private val manager = context.getSystemService(NotificationManager::class.java)
    private var ask: ActivityResultLauncher<String>? = null
    private var activity: ComponentActivity? = null

    override val settings = MutableStateFlow(load())
    override val allowed = MutableStateFlow(manager.areNotificationsEnabled())

    /** Call from onCreate of the activity. */
    fun attach(activity: ComponentActivity) {
        this.activity = activity
        ask = activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { yes ->
            refreshAllowed()
            // Android no longer shows its question once it has been refused for good.
            if (!yes && Build.VERSION.SDK_INT >= 33 && !activity.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) openSettings(activity)
        }
    }

    fun detach(activity: ComponentActivity) { if (this.activity === activity) { this.activity = null; ask = null } }

    fun refreshAllowed() { allowed.value = manager.areNotificationsEnabled() }

    override fun askPermission() {
        val activity = activity ?: return
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            ask?.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            openSettings(activity)
        }
    }

    private fun openSettings(activity: ComponentActivity) {
        runCatching { activity.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)) }
    }

    override fun save(settings: ReminderSettings) {
        prefs.edit()
            .putStringSet("on", settings.on.map { it.name }.toSet())
            // Kinds added by a later version start with their own default instead of off.
            .putStringSet("known", ReminderKind.entries.map { it.name }.toSet())
            .putInt("journal_minute", settings.journalAt.toSecondOfDay() / 60)
            .putInt("high_bpm", settings.highBpm)
            .putInt("low_bpm", settings.lowBpm)
            .apply()
        this.settings.value = settings
    }

    private fun load(): ReminderSettings {
        val default = ReminderSettings()
        val on = prefs.getStringSet("on", null) ?: return default
        val known = prefs.getStringSet("known", null).orEmpty()
        return ReminderSettings(
            ReminderKind.entries.filter { if (it.name in known) it.name in on else it in default.on }.toSet(),
            LocalTime.ofSecondOfDay(prefs.getInt("journal_minute", 20 * 60) * 60L),
            prefs.getInt("high_bpm", default.highBpm), prefs.getInt("low_bpm", default.lowBpm),
        )
    }

    override fun get(kind: ReminderKind) = prefs.getLong("last_${kind.name}", 0)
    override fun set(kind: ReminderKind, value: Long) = prefs.edit().putLong("last_${kind.name}", value).apply()

    fun show(reminder: Reminder) {
        val heart = reminder.kind == ReminderKind.HIGH_HEART_RATE || reminder.kind == ReminderKind.LOW_HEART_RATE
        val channel = when {
            heart -> NotificationChannel("heart", "Heart rate alerts", NotificationManager.IMPORTANCE_DEFAULT)
            reminder.kind == ReminderKind.MEDICINE -> NotificationChannel("medicine", "Medicine", NotificationManager.IMPORTANCE_HIGH)
            else -> NotificationChannel("reminders", "Reminders", NotificationManager.IMPORTANCE_DEFAULT)
        }
        manager.createNotificationChannel(channel)
        val id = FIRST_ID + reminder.kind.ordinal
        // Without the permission Android drops it silently.
        manager.notify(
            id,
            Notification.Builder(context, channel.id)
                .setSmallIcon(com.openband.app.band.R.drawable.band_notification)
                .setContentTitle(reminder.title)
                .setContentText(reminder.text)
                .setStyle(Notification.BigTextStyle().bigText(reminder.text))
                // A locked screen that hides private things shows only that something came.
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setContentIntent(PendingIntent.getActivity(context, id, openAt(context, reminder.place), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                .setAutoCancel(true)
                .build(),
        )
    }

    companion object {
        private const val FIRST_ID = 0x0BE0
        private const val PLACE = "place"

        fun openAt(context: Context, place: Place): Intent = Intent(context, MainActivity::class.java).putExtra(PLACE, place.name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)

        /** null when the app was opened in another way. */
        fun placeIn(intent: Intent): Place? = intent.getStringExtra(PLACE)?.let { name -> Place.entries.find { it.name == name } }
    }
}
