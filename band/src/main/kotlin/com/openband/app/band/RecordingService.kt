package com.openband.app.band

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.database.sqlite.SQLiteException
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.openband.app.model.BandState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

private const val TAG = "BandRecording"
private const val SEARCH_AWAKE_MS = 10 * 60_000L

/** Keeps recording while the app is closed and the screen is off. */
class RecordingService : Service() {
    private val scope = CoroutineScope(Dispatchers.Default.limitedParallelism(1))
    private val band by lazy { Band.get(this) }
    private val wakeLock by lazy {
        getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "openband:recording")
            .apply { setReferenceCounted(false) }
    }
    private var session: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val saved = band.settings.band
        try {
            startForeground(
                RecordingNotification.ID,
                RecordingNotification.build(this, band.state.value),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
            )
        } catch (e: Exception) {
            // Bluetooth permission was taken away, or Android refuses a restart from the background.
            Log.w(TAG, "Android refused background recording", e)
            RecordingNotification.showInterrupted(this)
            stopSelf()
            return START_NOT_STICKY
        }
        if (saved == null || !band.settings.recording) {
            stopSelf()
            return START_NOT_STICKY
        }
        RecordingNotification.clearInterrupted(this)
        if (session == null) {
            band.takeOverState(this)
            session = scope.launch {
                val phone = launch { recordPhoneUse() }
                try {
                    record(saved)
                } finally {
                    phone.cancel()
                    // Here rather than in onDestroy, so that a late state change can't turn the wake lock on again.
                    if (wakeLock.isHeld) wakeLock.release()
                    band.setState(this@RecordingService, BandState.Idle)
                }
            }
        }
        return START_STICKY
    }

    private suspend fun record(saved: SavedBand) = BandSession(
        bandName = saved.name,
        transport = GattTransport(this, saved),
        sink = SampleSink(
            save = { band.sqlite.addPackets(saved.address, it) },
            publish = { band.mutableSamples.tryEmit(it) },
            onSaveFailed = { Log.e(TAG, "Could not save samples, will retry", it) },
        ),
        onState = ::onState,
        now = System::currentTimeMillis,
        elapsed = SystemClock::elapsedRealtime,
        listener = band.alarmHaptics,
    ).run()

    private suspend fun recordPhoneUse() = phoneUse(this).collect {
        try {
            band.measurements.addMeasurements(listOf(it))
        } catch (e: SQLiteException) {
            Log.e(TAG, "Could not save phone use", e)
        }
    }

    private fun onState(state: BandState) {
        if (!band.setState(this, state)) return
        when (state) {
            is BandState.Connected, is BandState.Connecting -> wakeLock.acquire()
            // While the band is away, Android wakes the app when it returns, so the phone may sleep.
            else -> wakeLock.acquire(SEARCH_AWAKE_MS)
        }
        RecordingNotification.update(this, state)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
