package com.openband.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import com.openband.app.model.Place
import com.openband.app.model.RouteAccess
import com.openband.app.model.RoutePoint
import com.openband.app.model.RouteRecorder
import com.openband.app.model.WorkoutLogStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** Follows the phone's position while a workout runs that the person started, and only if they turned it on. */
class PhoneRoutes(
    private val context: Context,
    private val log: WorkoutLogStore,
    private val routes: SavedRoutes,
    private val scope: CoroutineScope,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : RouteRecorder {
    private val prefs = context.getSharedPreferences("routes", Context.MODE_PRIVATE)
    private val manager: LocationManager? = context.getSystemService(LocationManager::class.java)
    private var ask: ActivityResultLauncher<Array<String>>? = null
    private var activity: ComponentActivity? = null
    /** Android lets the recording begin only while the app is on the screen. */
    private val visible = MutableStateFlow(false)
    private val pending = mutableListOf<RoutePoint>()

    override val access = MutableStateFlow(readAccess())
    override val isOn = MutableStateFlow(prefs.getBoolean("on", false))
    override val isRecording = MutableStateFlow(false)

    /** Call from onCreate of the activity. */
    fun attach(activity: ComponentActivity) {
        this.activity = activity
        ask = activity.registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            access.value = readAccess()
            if (access.value == RouteAccess.ALLOWED) save(true)
            // Android no longer shows its question once it has been refused for good.
            else if (!activity.shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)) {
                runCatching { activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))) }
            }
        }
    }

    fun detach(activity: ComponentActivity) { if (this.activity === activity) { this.activity = null; ask = null } }

    fun onVisible(isVisible: Boolean) { access.value = readAccess(); visible.value = isVisible }

    override fun setOn(on: Boolean) {
        if (on && access.value == RouteAccess.NEEDS_PERMISSION) ask?.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        else save(on && access.value == RouteAccess.ALLOWED)
    }

    private fun save(on: Boolean) { prefs.edit().putBoolean("on", on).apply(); isOn.value = on }

    private fun readAccess() = when {
        manager?.allProviders?.contains(LocationManager.GPS_PROVIDER) != true -> RouteAccess.NOT_AVAILABLE
        context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED -> RouteAccess.ALLOWED
        else -> RouteAccess.NEEDS_PERMISSION
    }

    /** Starts and stops with the workouts. Runs until cancelled. */
    suspend fun follow() {
        combine(log.runningWorkout(), isOn, access, visible) { running, on, access, visible ->
            val wanted = on && access == RouteAccess.ALLOWED && running != null && nowMs() - running.startMs < LONGEST_MS
            wanted to visible
        }.distinctUntilChanged().collect { (wanted, visible) ->
            val service = Intent(context, RouteService::class.java)
            if (!wanted) context.stopService(service)
            else if (visible && !isRecording.value) {
                try {
                    context.startForegroundService(service)
                } catch (e: Exception) {
                    // Tried again when the person comes back to the app. The workout itself goes on.
                    Log.e("OpenBand", "Could not start recording the route", e)
                }
            }
        }
    }

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) = keep(location)
        // Without these, older versions of Android crash when the person turns the GPS off or on.
        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) = Unit
    }

    /** Called by the service once it may use the position. */
    @SuppressLint("MissingPermission")
    internal fun begin(startedMs: Long = nowMs()) {
        if (isRecording.value) return
        firstMs = startedMs
        manager!!.requestLocationUpdates(LocationManager.GPS_PROVIDER, EVERY_MS, 0f, listener, Looper.getMainLooper())
        isRecording.value = true
    }

    internal fun end() {
        manager?.removeUpdates(listener)
        isRecording.value = false
        store()
    }

    private var firstMs = 0L

    internal fun keep(location: Location) {
        if (nowMs() - firstMs > LONGEST_MS) return context.stopService(Intent(context, RouteService::class.java)).let { }
        if (!location.hasAccuracy() || location.accuracy > WORST_ACCURACY_M) return
        // The time of the phone, like the heart rate has, and not that of the satellites.
        val full = synchronized(pending) {
            val time = maxOf(nowMs(), (pending.lastOrNull()?.timeMs ?: 0) + 1)
            pending += RoutePoint(time, location.latitude, location.longitude, location.accuracy.toDouble(), if (location.hasAltitude()) location.altitude else null)
            time - pending.first().timeMs >= SavedRoutes.STRETCH_MS / 2
        }
        if (full) store()
    }

    /** Stops without keeping the last points. For when everything is about to be deleted. */
    suspend fun discard() {
        manager?.removeUpdates(listener)
        synchronized(pending) { pending.clear() }
        saving?.join()
        context.stopService(Intent(context, RouteService::class.java))
        isRecording.value = false
    }

    @Volatile private var saving: Job? = null

    private fun store() {
        val points = synchronized(pending) { pending.toList().also { pending.clear() } }.ifEmpty { return }
        saving = scope.launch {
            try { routes.add(points) } catch (e: Exception) { Log.e("OpenBand", "Could not store part of the route", e) }
        }
    }

    private companion object {
        /** By time and never by distance, or standing still would look like a lost signal. */
        const val EVERY_MS = 1_000L
        const val WORST_ACCURACY_M = 100f
        /** Someone forgot to stop it. The same limit as for the workout itself. */
        const val LONGEST_MS = 4 * 3_600_000L
    }
}

/** Keeps the position coming while the screen is off, and shows that it does. */
class RouteService : Service() {
    private val routes get() = (application as OpenBandApplication).routeRecorder

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            startForeground(ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            routes.begin()
        } catch (e: Exception) {
            Log.e("OpenBand", "Could not record the route", e)
            stopSelf()
        }
        // Android may not start it again from the background. Opening the app does.
        return START_NOT_STICKY
    }

    override fun onDestroy() { routes.end(); super.onDestroy() }

    private fun notification(): Notification {
        val channel = NotificationChannel("route", "Workout route", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        return Notification.Builder(this, channel.id)
            .setSmallIcon(com.openband.app.band.R.drawable.band_notification)
            .setContentTitle("Recording your route")
            .setContentText("Until you end the workout. It stays on this phone.")
            .setContentIntent(PendingIntent.getActivity(this, ID, PhoneReminders.openAt(this, Place.TODAY), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setOngoing(true)
            .build()
    }

    private companion object { const val ID = 0x0BF0 }
}
