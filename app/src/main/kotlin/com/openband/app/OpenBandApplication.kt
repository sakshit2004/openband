package com.openband.app

import android.app.Application
import android.content.Context
import android.util.Log
import com.openband.app.ai.OpenBandAssistant
import com.openband.app.ai.OpenRouter
import com.openband.app.ai.PersonalInsights
import com.openband.app.ai.PhoneVoice
import com.openband.app.ai.PrivateKeyStore
import com.openband.app.band.Band
import com.openband.app.metrics.HeartMetricsEngine
import com.openband.app.metrics.HeartWakeTiming
import com.openband.app.model.AlarmState
import com.openband.app.model.Assistant
import com.openband.app.model.BandState
import com.openband.app.model.ChatStore
import com.openband.app.model.ImportStore
import com.openband.app.model.InsightEngine
import com.openband.app.model.PersonalStore
import com.openband.app.model.PlanStore
import com.openband.app.model.RestoreResult
import com.openband.app.model.SampleStore
import com.openband.app.model.SleepCorrectionStore
import com.openband.app.model.StrengthStore
import com.openband.app.model.VoiceInput
import com.openband.app.model.WorkoutLogStore
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Builds the parts of the app once and keeps the daily scores up to date. */
class OpenBandApplication : Application() {
    val band: Band by lazy { Band.get(this) }
    val engine by lazy { HeartMetricsEngine() }
    private val updater by lazy {
        DailyUpdater(
            band.store, engine, band.measurements,
            band.store as SleepCorrectionStore, band.store as WorkoutLogStore, StoredVersion(this),
            rests = { plans.rests().first() },
        )
    }

    /** What the screens use. The band's own store, with a delete that nothing can undo by accident. */
    val store: SampleStore by lazy {
        object : SampleStore by band.store {
            override suspend fun deleteJournalEntry(id: Long) {
                band.store.deleteJournalEntry(id)
                foods.forgetNumbers(id)
            }

            override suspend fun deleteEverything() {
                // A reply still on its way must not land after the data is gone.
                assistant.settle()
                stopRecording()
                routeRecorder.discard()
                steps.deleting { updater.deleteEverything() }
                band.haptics.saveAlarm(null)
                cycle.setOn(false)
            }
        }
    }

    /** The band's own log, with the affected days scored again after every change. */
    val workoutLog: WorkoutLogStore by lazy {
        RescoringWorkoutLog(band.store as WorkoutLogStore, rescoreFrom = ::rescoreFrom)
    }

    /** Likewise for nights the person corrects. */
    val corrections: SleepCorrectionStore by lazy {
        RescoringSleepCorrections(band.store as SleepCorrectionStore, ::rescoreFrom)
    }

    private val openRouter by lazy { OpenRouter(PrivateKeyStore(this)) }

    /** Gets the stores that rescore, so that what it saves counts at once. */
    val assistant: Assistant by lazy {
        OpenBandAssistant(
            store, corrections, workoutLog, band.store as ChatStore, openRouter, scope,
            engine = engine, measurements = band.measurements, imports = band.store as ImportStore, personal = band.store as PersonalStore,
            plans = plans, foods = foods, strength = band.store as StrengthStore,
            haptics = band.haptics, reminders = reminders, training = training,
        )
    }

    /** Here rather than in the activity, because folding the phone rebuilds that in the middle of a sentence. */
    val voice: VoiceInput by lazy { PhoneVoice(this, openRouter) }

    val insights: InsightEngine by lazy { PersonalInsights() }

    val plans: PlanStore by lazy { SavedPlans(band.store as PersonalStore, ::rescoreFrom) }

    val foods by lazy { SavedFood(store, band.store as PersonalStore) }

    val medicines by lazy { SavedMedicines(band.store as PersonalStore) }

    val medicineReminders by lazy { MedicineReminders(this, medicines, reminders) }

    val cycle by lazy { SavedCycle(this, band.store as PersonalStore) }

    val training by lazy { SavedTraining(band.store as PersonalStore) }

    val routes by lazy { SavedRoutes(band.store as PersonalStore) }

    val routeRecorder by lazy { PhoneRoutes(this, workoutLog, routes, scope) }

    val healthLinks by lazy { HealthLinksSync(this, store, workoutLog, band.measurements, HealthConnectRecords(this), scope) }

    val export by lazy { FileExport(this, store, band.measurements, band.store as StrengthStore, plans, foods, medicines, cycle, band.store as ImportStore, engine, scope) }

    private val zones by lazy { ZoneLog(this) }

    val reminders by lazy { PhoneReminders(this) }

    val widget by lazy { PhoneWidget(this, store, corrections, engine) }

    private fun rescoreFrom(date: LocalDate) { scope.launch { keepingScores { updater.rescoreFrom(date) } } }

    val imports by lazy { HistoryImportPicker(this, band.store as ImportStore, scope) }

    val steps by lazy { HealthConnectSteps(this, band.measurements) }

    val backups by lazy { FileBackups(this, band.backup, scope, ::restoreAlone) }

    private suspend fun restoreAlone(restore: suspend () -> RestoreResult): RestoreResult {
        assistant.settle()
        val wasRecording = band.isRecordingOn
        stopRecording()
        try {
            return steps.replacing { updater.restore(restore) }.also { if (it == RestoreResult.RESTORED) scope.launch { updateScores() } }
        } finally {
            if (wasRecording) band.start()
        }
    }

    /** Waits until the recorder has saved its last few packets, so they can't land after a delete or restore. */
    private suspend fun stopRecording() {
        band.stop()
        withTimeoutOrNull(STOP_TIMEOUT_MS) { band.state.first { it == BandState.Idle } }
    }

    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val updates: Updates by lazy {
        val info = packageManager.getPackageInfo(packageName, 0)
        Updates(this, scope, info.longVersionCode, info.versionName.orEmpty(), install = { installOverThisApp(this, it) }, published = isPublishedBuild(this))
    }

    override fun onCreate() {
        super.onCreate()
        // The recording service keeps the app alive overnight, so this also runs with the screen off.
        val updates = updates
        scope.launch {
            while (true) {
                updateScores()
                healthLinks.sync(reading = false)
                runCatching { routes.deleteLeftOver(workoutLog, System.currentTimeMillis()) }
                updates.checkIfOlderThan(UPDATE_CHECK_EVERY_MS) {
                    UpdateNotification.show(this@OpenBandApplication, "Version ${it.versionName} is ready", "Tap to update the app.", openPage = true)
                }
                delay(BACKGROUND_EVERY_MS)
            }
        }
        scope.launch { keepWatchingForEarlyWake() }
        zones.note(LocalDate.now(), ZoneId.systemDefault())
        scope.launch { keepReminding() }
        scope.launch { keepTrying("remind of medicine") { medicineReminders.follow() } }
        scope.launch { keepTrying("follow the route") { routeRecorder.follow() } }
        scope.launch { keepTrying("update the widget") { widget.keepUpToDate() } }
    }

    /** A failed check only means that the alarm waits for its set time. */
    private suspend fun keepWatchingForEarlyWake() {
        val earlyWake = EarlyWake(band.haptics, HeartWakeTiming(), band.store, band.measurements)
        while (true) {
            try {
                earlyWake.run()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("OpenBand", "Could not check for an early wake-up", e)
            }
            delay(RETRY_MS)
        }
    }

    /** @param work something that normally never ends */
    private suspend fun keepTrying(what: String, work: suspend () -> Unit) {
        while (true) {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("OpenBand", "Could not $what", e)
            }
            delay(RETRY_MS)
        }
    }

    private suspend fun keepReminding() {
        val checks = ReminderChecks(
            store, band.measurements, workoutLog, engine, reminders,
            bandState = { band.state.value }, isRecordingOn = { band.isRecordingOn },
            nextAlarmMs = { (band.haptics.alarmState.value as? AlarmState.Waiting)?.nextMs },
            steps = { from, to -> steps.count(Instant.ofEpochMilli(from), Instant.ofEpochMilli(to)) },
            isFarFromUsual = { zones.isFarFromUsual(System.currentTimeMillis(), ZoneId.systemDefault()) },
        )
        while (true) {
            delay(REMIND_EVERY_MS)
            try {
                zones.note(LocalDate.now(), ZoneId.systemDefault())
                medicineReminders.check()
                // Checked only while Android shows them, so that nothing counts as shown that wasn't.
                reminders.refreshAllowed()
                if (!reminders.allowed.value) continue
                if (checks.awaitsReport(reminders.settings.value)) updateScores()
                checks.due(reminders.settings.value).forEach(reminders::show)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("OpenBand", "Could not check the reminders", e)
            }
        }
    }

    suspend fun updateScores() = keepingScores { updater.refresh() }

    private suspend fun keepingScores(update: suspend () -> Unit) {
        try {
            update()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The recordings are safe, and the next run tries again.
            Log.e("OpenBand", "Could not update the scores", e)
        }
    }

    private companion object {
        const val BACKGROUND_EVERY_MS = 60 * 60_000L
        const val UPDATE_CHECK_EVERY_MS = 12 * 60 * 60_000L
        const val REMIND_EVERY_MS = 5 * 60_000L
        const val RETRY_MS = 60_000L
        const val STOP_TIMEOUT_MS = 5_000L
    }
}

private class StoredVersion(context: Context) : ScoredVersion {
    private val prefs = context.getSharedPreferences("scores", Context.MODE_PRIVATE)
    override var value: Int
        get() = prefs.getInt("engine_version", 0)
        set(value) = prefs.edit().putInt("engine_version", value).apply()
}
