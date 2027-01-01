package com.openband.app.band

import android.Manifest
import android.annotation.SuppressLint
import android.app.ForegroundServiceStartNotAllowedException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings as SystemSettings
import com.openband.app.model.BandHaptics
import com.openband.app.model.BandSource
import com.openband.app.model.BandState
import com.openband.app.model.BlockReason
import com.openband.app.model.DataBackup
import com.openband.app.model.HeartSample
import com.openband.app.model.MeasurementStore
import com.openband.app.model.SampleStore
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

/** Everything the rest of the app needs from this module. Get it with [Band.get]. */
class Band private constructor(private val context: Context) : BandSource {
    internal val settings = Settings(context)
    internal val mutableState = MutableStateFlow<BandState>(BandState.Idle)
    internal val mutableSamples = MutableSharedFlow<HeartSample>(
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    override val state = mutableState
    override val samples = mutableSamples
    internal val sqlite = SqliteStore(context)
    val store: SampleStore = sqlite
    val measurements: MeasurementStore = sqlite
    val backup: DataBackup = Backup(context, sqlite)
    val setup = BandSetup(context, settings)
    internal val alarmHaptics = Haptics(context, settings).apply { restore() }

    /** Buzzing and the wake alarm. Buzzing works only while recording is on, since it uses the same connection. */
    val haptics: BandHaptics = alarmHaptics

    /** Whether the phone could ring as a backup. If not, notifications or the alarm sound are switched off. */
    val canRingOnPhone get() = AlarmNotification.canRing(context)

    private var stateOwner: Any? = null

    /** Makes [owner] the only one whose [setState] counts, so a service that is shutting down can't overwrite it. */
    @Synchronized
    internal fun takeOverState(owner: Any) {
        stateOwner = owner
    }

    /** Returns whether the state changed. */
    @Synchronized
    internal fun setState(owner: Any, state: BandState): Boolean {
        if (owner !== stateOwner || state == mutableState.value) return false
        mutableState.value = state
        return true
    }

    /** Whether the user has chosen a band. If not, show the setup screen. */
    val isSetUp get() = settings.band != null

    /** Whether the user has turned recording on. */
    val isRecordingOn get() = settings.recording

    /** Permissions to ask for before setup. Recording works without the notification one, but silently. */
    val permissions: List<String> = listOfNotNull(
        Manifest.permission.BLUETOOTH_SCAN,
        Manifest.permission.BLUETOOTH_CONNECT,
        Manifest.permission.POST_NOTIFICATIONS.takeIf { Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU },
    )

    /**
     * Records until [stop], including after a restart of the app or phone. Call it while the app is open.
     * Without a chosen band it does nothing. Without permission, [state] says so.
     */
    override fun start() {
        if (settings.band == null) return
        settings.recording = true
        RecordingWatchdog.schedule(context)
        resumeRecording()
    }

    override fun stop() {
        settings.recording = false
        RecordingWatchdog.cancel(context)
        context.stopService(Intent(context, RecordingService::class.java))
    }

    /** Starts the service again if recording should be on. Harmless when it already runs. */
    internal fun resumeRecording() {
        if (!settings.recording || settings.band == null) return
        if (!hasBluetoothPermission(context)) {
            mutableState.value = BandState.Blocked(BlockReason.PERMISSION_MISSING)
            return
        }
        try {
            context.startForegroundService(Intent(context, RecordingService::class.java))
        } catch (e: ForegroundServiceStartNotAllowedException) {
            RecordingNotification.showInterrupted(context)
        }
    }

    /** Without this exemption, many phones stop overnight recording, and Android may refuse to resume it. */
    val isExemptFromBatteryLimits: Boolean
        get() = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

    /** Opens Android's own question about lifting the battery limits. */
    @SuppressLint("BatteryLife") // Recording all night from a connected device is a permitted use.
    fun batteryExemptionRequest() = Intent(
        SystemSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
        Uri.parse("package:${context.packageName}"),
    )

    /**
     * Opens Samsung's list of apps that never go to sleep, or null on other phones. Samsung puts apps nobody has
     * opened for a few days to sleep, so this app has to be on the list. The address is documented but not
     * guaranteed, so be ready for ActivityNotFoundException.
     */
    fun samsungNeverSleepingAppsScreen(): Intent? =
        Intent("com.samsung.android.sm.ACTION_OPEN_CHECKABLE_LISTACTIVITY")
            .setPackage("com.samsung.android.lool")
            .putExtra("activity_type", 2)
            .takeIf { Build.MANUFACTURER.equals("samsung", ignoreCase = true) }

    companion object {
        @SuppressLint("StaticFieldLeak") // Holds the application context only.
        @Volatile
        private var instance: Band? = null

        /** For tests, where each one has its own application. */
        internal fun forget() {
            instance = null
        }

        fun get(context: Context): Band = instance ?: synchronized(this) {
            instance ?: Band(context.applicationContext).also { instance = it }
        }
    }
}
