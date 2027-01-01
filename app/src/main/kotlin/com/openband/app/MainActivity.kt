package com.openband.app

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.openband.app.ai.OpenRouter
import com.openband.app.model.AlarmState
import com.openband.app.model.BandSource
import com.openband.app.model.ImportStore
import com.openband.app.model.Place
import com.openband.app.model.StrengthStore
import com.openband.app.ui.OpenBandApp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val app get() = application as OpenBandApplication
    private val setup by viewModels<SetupModel>()

    /** What the person wanted before Android had to ask something. Lost if Android restarts the app meanwhile. */
    private var afterAsking: (() -> Unit)? = null

    /** Where a reminder or the widget leads, until the screens are there. */
    private var goTo by mutableStateOf<Place?>(null)

    private val askPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        when {
            missingPermissions().isEmpty() -> whenReady(afterAsking ?: setup::begin)
            // Android no longer shows its question once it has been refused for good.
            missingPermissions().none(::shouldShowRequestPermissionRationale) ->
                open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        }
    }
    private val askBluetooth = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == RESULT_OK) whenReady(afterAsking ?: setup::begin)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        app.backups.attach(this)
        app.imports.attach(this)
        app.reminders.attach(this)
        app.export.attach(this)
        app.healthLinks.attach(this)
        app.routeRecorder.attach(this)
        app.steps.attach(this) { lifecycleScope.launch { app.steps.refresh() } }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                app.reminders.refreshAllowed()
                // If Android stopped the recording, opening the app brings it back.
                if (app.band.isRecordingOn) app.band.start()
                launch { app.healthLinks.sync(reading = true) }
                launch { while (true) { app.steps.refresh(); delay(VISIBLE_EVERY_MS) } }
                // Starts over when the profile changes, because strain depends on it.
                app.store.profile().collectLatest {
                    while (true) { app.updateScores(); delay(VISIBLE_EVERY_MS) }
                }
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                app.updates.checkIfOlderThan(UPDATE_CHECK_EVERY_MS) { app.updates.open() }
                app.updates.state.collect { state ->
                    val step = state.step as? UpdateStep.Asking ?: return@collect
                    app.updates.asked()
                    open(step.question)
                }
            }
        }
        if (savedInstanceState == null) opened(intent)

        val source = object : BandSource by app.band {
            override fun start() = beginRecording()
        }
        setContent {
            val updates by app.updates.state.collectAsStateWithLifecycle()
            val alarm by app.band.haptics.alarmState.collectAsStateWithLifecycle()
            val step = setup.step.collectAsStateWithLifecycle().value
            // An alarm that is going off needs its stop button on the screen.
            if (updates.open && step == null && alarm !is AlarmState.GoingOff) {
                UpdatePage(updates)
                return@setContent
            }
            when (step) {
                null -> OpenBandApp(
                    source, app.store, app.engine, ::beginRecording, ::beginRecording,
                    haptics = app.band.haptics,
                    canRingOnPhone = { app.band.canRingOnPhone },
                    onPairBand = { whenReady(setup::pairAgain) },
                    updateLine = updateLine(updates, app.updates.installedName),
                    onUpdates = app.updates::open,
                    workoutLog = app.workoutLog,
                    backups = app.backups,
                    corrections = app.corrections,
                    measurements = app.band.measurements,
                    assistant = app.assistant.takeIf { OpenRouter.DEFAULT_MODEL.isNotEmpty() },
                    insights = app.insights,
                    voice = app.voice,
                    imports = app.imports,
                    importStore = app.band.store as ImportStore,
                    strength = app.band.store as StrengthStore,
                    steps = app.steps,
                    plans = app.plans,
                    reminders = app.reminders,
                    widget = app.widget,
                    goTo = goTo,
                    onWentTo = { goTo = null },
                    routes = app.routes,
                    routeRecorder = app.routeRecorder,
                    healthLinks = app.healthLinks,
                    export = app.export,
                    foods = app.foods,
                    medicines = app.medicines,
                    cycle = app.cycle,
                    training = app.training,
                )
                is SetupStep.FindBand -> FindBand(step)
                SetupStep.Battery -> Battery()
            }
        }
    }

    override fun onResume() { super.onResume(); app.routeRecorder.onVisible(true) }

    override fun onStop() { app.routeRecorder.onVisible(false); super.onStop() }

    override fun onDestroy() {
        app.reminders.detach(this)
        app.routeRecorder.detach(this)
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        opened(intent)
    }

    private fun opened(intent: Intent) {
        PhoneReminders.placeIn(intent)?.let { goTo = it }
        if (!intent.getBooleanExtra(UpdateNotification.OPEN_UPDATES, false)) return
        UpdateNotification.clear(this)
        app.updates.open()
    }

    private fun beginRecording() = whenReady(setup::begin)

    /** Asks for whatever is still missing, one thing at a time, and then goes on with [action]. */
    private fun whenReady(action: () -> Unit) {
        afterAsking = action
        when {
            missingPermissions().isNotEmpty() -> askPermissions.launch(app.band.permissions.toTypedArray())
            getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == false ->
                askBluetooth.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            else -> action()
        }
    }

    /** Leaves out notifications, because recording works without them. */
    private fun missingPermissions() = app.band.permissions.filter {
        it != Manifest.permission.POST_NOTIFICATIONS && checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
    }

    private fun open(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "This phone did not open that screen. Look for it in Settings.", Toast.LENGTH_LONG).show()
        } catch (e: SecurityException) {
            Toast.makeText(this, "This phone did not open that screen. Look for it in Settings.", Toast.LENGTH_LONG).show()
        }
    }

    @Composable
    private fun FindBand(step: SetupStep.FindBand) {
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        // Scanning gets in the way of connecting, so it pauses meanwhile.
        LaunchedEffect(lifecycle, step.checking == null) {
            if (step.checking == null) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { setup.scan() }
        }
        FindBandScreen(
            step.found.map { it.name }, step.checking?.name, step.problem,
            onChoose = { setup.choose(step.found[it]) },
            onOpenBluetoothSettings = { open(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) },
            onContinueUnpaired = setup::startRecording,
            onClose = setup::close,
        )
    }

    @Composable
    private fun Battery() {
        // Read again on every return from the settings.
        val state by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
        val exempt = state >= Lifecycle.State.CREATED && app.band.isExemptFromBatteryLimits
        val neverSleeping = app.band.samsungNeverSleepingAppsScreen()
        BatteryScreen(
            exempt, neverSleeping != null,
            onExempt = { open(app.band.batteryExemptionRequest()) },
            onNeverSleeping = { neverSleeping?.let(::open) },
            onClose = setup::close,
        )
    }

    @Composable
    private fun UpdatePage(state: Updates.State) {
        // Read again on every return from the settings.
        val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
        val canInstall = lifecycle >= Lifecycle.State.CREATED && packageManager.canRequestPackageInstalls()
        UpdateScreen(
            state, app.updates.installedName, canInstall,
            onCheck = app.updates::check,
            onAllow = { open(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", packageName, null))) },
            onUpdate = app.updates::downloadAndInstall,
            onClose = app.updates::close,
        )
    }

    private companion object {
        const val UPDATE_CHECK_EVERY_MS = 60 * 60_000L
        const val VISIBLE_EVERY_MS = 10 * 60_000L
    }
}
