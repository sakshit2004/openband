package com.openband.app.band

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.openband.app.model.WakeAlarm
import java.time.DayOfWeek
import java.time.LocalTime

/** The band the user chose. */
internal data class SavedBand(val address: String, val addressType: Int, val name: String?) {
    companion object {
        fun of(device: BluetoothDevice, name: String?) = SavedBand(
            address = device.address,
            addressType = when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM -> device.addressType
                // Fixed random addresses, which most wearables use, start with two 1 bits.
                device.address.take(2).toInt(16) >= 0xC0 -> BluetoothDevice.ADDRESS_TYPE_RANDOM
                else -> BluetoothDevice.ADDRESS_TYPE_PUBLIC
            },
            name = name,
        )
    }
}

/** What has to survive a restart of the app or phone. */
internal class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("band", Context.MODE_PRIVATE)

    var band: SavedBand?
        get() = prefs.getString("address", null)?.let {
            SavedBand(it, prefs.getInt("address_type", 0), prefs.getString("name", null))
        }
        set(value) = prefs.edit()
            .putString("address", value?.address)
            .putInt("address_type", value?.addressType ?: 0)
            .putString("name", value?.name)
            .apply()

    /** Whether the user wants recording on, which may differ from whether it is running right now. */
    var recording: Boolean
        get() = prefs.getBoolean("recording", false)
        set(value) = prefs.edit().putBoolean("recording", value).apply()

    var alarm: WakeAlarm?
        get() = prefs.getString("alarm_time", null)?.let { time ->
            WakeAlarm(
                time = LocalTime.parse(time),
                days = prefs.getStringSet("alarm_days", null).orEmpty().map(DayOfWeek::valueOf).toSet(),
                windowMin = prefs.getInt("alarm_window_min", 0),
                phoneBackup = prefs.getBoolean("alarm_phone_backup", true),
                enabled = prefs.getBoolean("alarm_enabled", false),
            )
        }
        set(value) = prefs.edit()
            .putString("alarm_time", value?.time?.toString())
            .putStringSet("alarm_days", value?.days?.map { it.name }?.toSet())
            .putInt("alarm_window_min", value?.windowMin ?: 0)
            .putBoolean("alarm_phone_backup", value?.phoneBackup ?: true)
            .putBoolean("alarm_enabled", value?.enabled ?: false)
            .apply()

    /** When the alarm is due next, or null if it isn't set. */
    var nextAlarmMs: Long?
        get() = prefs.getLong("alarm_next_ms", 0).takeIf { it > 0 }
        set(value) = prefs.edit().putLong("alarm_next_ms", value ?: 0).apply()

    /** The latest due time that has been dealt with, which can lie ahead after an early wake-up. */
    var alarmDoneMs: Long
        get() = prefs.getLong("alarm_done_ms", 0)
        set(value) = prefs.edit().putLong("alarm_done_ms", value).apply()
}

internal fun hasBluetoothPermission(context: Context) =
    context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
