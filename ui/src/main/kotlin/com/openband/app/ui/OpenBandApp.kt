package com.openband.app.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import com.openband.app.model.AlarmState
import com.openband.app.model.Assistant
import com.openband.app.model.Backups
import com.openband.app.model.BandHaptics
import com.openband.app.model.BandSource
import com.openband.app.model.BandState
import com.openband.app.model.BlockReason
import com.openband.app.model.PlanChoice
import com.openband.app.model.BuzzResult
import com.openband.app.model.CycleLog
import com.openband.app.model.DailyMetrics
import com.openband.app.model.DataExport
import com.openband.app.model.DayCalories
import com.openband.app.model.EnergyPoint
import com.openband.app.model.FoodLog
import com.openband.app.model.Goal
import com.openband.app.model.Habit
import com.openband.app.model.HealthValue
import com.openband.app.model.HomeWidget
import com.openband.app.model.HeartZones
import com.openband.app.model.HealthLinks
import com.openband.app.model.HistoryImports
import com.openband.app.model.ImportStore
import com.openband.app.model.InsightEngine
import com.openband.app.model.LoggedWorkout
import com.openband.app.model.Measurement
import com.openband.app.model.MeasurementKind
import com.openband.app.model.Place
import com.openband.app.model.PlanStore
import com.openband.app.model.Reminders
import com.openband.app.model.MedicineLog
import com.openband.app.model.MeasurementStore
import com.openband.app.model.forUsual
import com.openband.app.model.MetricsEngine
import com.openband.app.model.PhoneSteps
import com.openband.app.model.RouteAccess
import com.openband.app.model.RoutineExercise
import com.openband.app.model.RouteRecorder
import com.openband.app.model.RouteStore
import com.openband.app.model.SampleStore
import com.openband.app.model.ReminderKind
import com.openband.app.model.ScreenTime
import com.openband.app.model.StrengthSet
import com.openband.app.model.SleepCorrectionStore
import com.openband.app.model.StepsAccess
import com.openband.app.model.StrengthStore
import com.openband.app.model.StressPoint
import com.openband.app.model.TrainingStore
import com.openband.app.model.Trip
import com.openband.app.model.UserProfile
import com.openband.app.model.VoiceInput
import com.openband.app.model.WorkoutLogStore
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToLong
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/** The main pages. AI is the first screen, and the others are a step away from it. */
internal enum class Tab { HOME, AI, TODAY, SLEEP, STRAIN, HEALTH }

internal enum class Sheet { ADD, JOURNAL, PROFILE, START_WORKOUT, EDIT_WORKOUT, EDIT_SLEEP, GOAL, HABIT, WATER, WEIGHT, MARK, TRIP }

/** Full pages opened from a tab. */
internal enum class Page { HEALTH, STRESS, FITNESS, TRENDS, REPORT, SLEEP_NEED, BREATHING, STEPS, STRENGTH, IMPORT, LOAD, ENERGY, TIMELINE, PLAN, REMINDERS, TILES, WATER, WEIGHT, CALORIES, BODY_CLOCK, SCREEN_TIME, READINGS, ROUTE, HEALTH_CONNECT, EXPORT, FOOD, MEDICINE, CYCLE, TRAINING, RUNNING, BACKUP, AI_SETUP }

/** Where the app opens. Only previews and tests change it. */
internal data class Opening(val tab: Tab = Tab.TODAY, val live: Boolean = false, val alarm: Boolean = false, val sheet: Sheet? = null, val page: Page? = null, /** null asks what the person closed. */ val news: Boolean? = null, /** The same for [SENDS]. */ val sendsRead: Int? = null)

/**
 * The whole interface. Call it from an edge-to-edge activity.
 *
 * Finished results come from [store]; [engine] is used only for the live values.
 *
 * @param onRequestPermissions ask for the Bluetooth permissions, then call [BandSource.start] if granted
 * @param onEnableBluetooth ask the system to turn Bluetooth on
 * @param haptics the buzz and the wake alarm; null hides both
 * @param canRingOnPhone whether the alarm's backup sound would be heard; read again on every return to the app
 * @param onPairBand take the person through pairing, for a band that so far only sends heart rate
 * @param updateLine what to say about app updates, such as "Version 0.4.0 is ready"; null hides the way in
 * @param onUpdates open the app's own update page
 * @param workoutLog workouts the person starts, edits or deletes; null hides all three
 * @param corrections nights the person corrects or adds; null hides it
 * @param assistant the AI tab and its setup page; null hides both
 * @param voice talking to the assistant; null hides the microphone. It must outlive the activity, which folding the phone rebuilds
 * @param insights finds what is worth saying, shown on Today; null hides it
 * @param measurements keeps that the person called a night's times right; null hides that button
 * @param imports asks for the files of another app's export; null hides the import, but not days that were brought in
 * @param importStore the days that were brought in; null hides them
 * @param strength sets of lifts, which belong to a workout, so [workoutLog] is needed too; null hides them
 * @param steps the phone's step counter; the steps themselves come from [measurements]. null hides steps
 * @param backups saving and restoring a copy; null hides it
 * @param plans habits, goals and rest; null hides them
 * @param reminders which notifications come; null hides their page
 * @param widget offers the home screen widget; null hides the button
 * @param goTo what a reminder or the widget wants to open; [onWentTo] is called once it is on screen
 * @param routes where workouts went; null hides routes
 * @param routeRecorder the switch for recording them; null hides the switch, but not routes that are there
 * @param healthLinks what is shared with Health Connect; null hides its page, and the one for blood pressure and glucose
 * @param export saves tables and a summary; null hides it
 * @param foods meals with their numbers; null hides the food page, but not meals in the journal
 * @param medicines medicines and what was answered; null hides them
 * @param cycle the cycle log, which shows only in the profile until the person turns it on; null hides it there too
 * @param training routines and the plan the person follows; it needs [workoutLog] and [strength]. null hides them
 */
@Composable
fun OpenBandApp(
    band: BandSource,
    store: SampleStore,
    engine: MetricsEngine,
    onRequestPermissions: () -> Unit,
    onEnableBluetooth: () -> Unit,
    haptics: BandHaptics? = null,
    canRingOnPhone: () -> Boolean = { true },
    onPairBand: () -> Unit = band::start,
    updateLine: String? = null,
    onUpdates: () -> Unit = {},
    workoutLog: WorkoutLogStore? = null,
    backups: Backups? = null,
    corrections: SleepCorrectionStore? = null,
    measurements: MeasurementStore? = null,
    assistant: Assistant? = null,
    voice: VoiceInput? = null,
    insights: InsightEngine? = null,
    imports: HistoryImports? = null,
    importStore: ImportStore? = null,
    strength: StrengthStore? = null,
    steps: PhoneSteps? = null,
    plans: PlanStore? = null,
    reminders: Reminders? = null,
    widget: HomeWidget? = null,
    goTo: Place? = null,
    onWentTo: () -> Unit = {},
    routes: RouteStore? = null,
    routeRecorder: RouteRecorder? = null,
    healthLinks: HealthLinks? = null,
    export: DataExport? = null,
    foods: FoodLog? = null,
    medicines: MedicineLog? = null,
    cycle: CycleLog? = null,
    training: TrainingStore? = null,
) = OpenBandApp(band, store, engine, onRequestPermissions, onEnableBluetooth, haptics, canRingOnPhone, onPairBand, updateLine, onUpdates, workoutLog, backups, corrections, measurements, assistant, voice, insights, imports, importStore, strength, steps, plans, reminders, widget, goTo, onWentTo, routes, routeRecorder, healthLinks, export, foods, medicines, cycle, training, Opening(if (assistant != null) Tab.AI else Tab.HOME), ZoneId.systemDefault(), System::currentTimeMillis)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun OpenBandApp(
    band: BandSource,
    store: SampleStore,
    engine: MetricsEngine,
    onRequestPermissions: () -> Unit,
    onEnableBluetooth: () -> Unit,
    haptics: BandHaptics?,
    canRingOnPhone: () -> Boolean,
    onPairBand: () -> Unit,
    updateLine: String?,
    onUpdates: () -> Unit,
    workoutLog: WorkoutLogStore?,
    backups: Backups?,
    corrections: SleepCorrectionStore?,
    measurements: MeasurementStore?,
    assistant: Assistant?,
    voice: VoiceInput?,
    insights: InsightEngine?,
    imports: HistoryImports?,
    importStore: ImportStore?,
    strength: StrengthStore?,
    steps: PhoneSteps?,
    plans: PlanStore?,
    reminders: Reminders?,
    widget: HomeWidget?,
    goTo: Place?,
    onWentTo: () -> Unit,
    routes: RouteStore?,
    routeRecorder: RouteRecorder?,
    healthLinks: HealthLinks?,
    export: DataExport?,
    foods: FoodLog?,
    medicines: MedicineLog?,
    cycle: CycleLog?,
    training: TrainingStore?,
    opening: Opening,
    zone: ZoneId,
    now: () -> Long,
) = BandTheme {
    val source = remember(store, zone, workoutLog, corrections, measurements, importStore, strength, plans, routes) { DaySource(store, zone, now, workoutLog, corrections, measurements, importStore, strength, plans, routes) }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    var tab by rememberSaveable { mutableStateOf(opening.tab) }
    var live by rememberSaveable { mutableStateOf(opening.live) }
    var alarmOpen by rememberSaveable { mutableStateOf(opening.alarm) }
    var sheet by rememberSaveable { mutableStateOf(opening.sheet) }
    var page by rememberSaveable { mutableStateOf(opening.page) }
    var editing by remember { mutableStateOf<WorkoutItem?>(null) }
    /** What Trends shows first. */
    var measure by rememberSaveable { mutableStateOf(Measure.SLEEP) }
    var trendDays by rememberSaveable { mutableIntStateOf(14) }
    val composer = rememberSaveable(saver = Composer.Saver) { Composer() }
    var editingNight by remember { mutableStateOf<DayData?>(null) }
    var skippedSetup by rememberSaveable { mutableStateOf(false) }

    // Moves on by itself when midnight passes with the app open.
    var todayEpoch by remember { mutableLongStateOf(source.today().toEpochDay()) }
    LaunchedEffect(source) { while (true) { todayEpoch = source.today().toEpochDay(); delay(30_000) } }
    val today = LocalDate.ofEpochDay(todayEpoch)
    /** How many days back Sleep and Strain look. */
    var daysBack by rememberSaveable { mutableLongStateOf(0L) }
    val shownDate = today.minusDays(daysBack)
    val onDate: (LocalDate) -> Unit = { daysBack = (today.toEpochDay() - it.toEpochDay()).coerceAtLeast(0) }

    LaunchedEffect(goTo) {
        if (goTo == null) return@LaunchedEffect
        sheet = null
        alarmOpen = false
        daysBack = 0
        live = goTo == Place.LIVE
        page = if (goTo == Place.SLEEP_NEED) Page.SLEEP_NEED else if (goTo == Place.MEDICINE && medicines != null) Page.MEDICINE else null
        when (goTo) {
            Place.TODAY, Place.LIVE -> tab = Tab.HOME
            Place.JOURNAL -> { tab = Tab.HOME; sheet = Sheet.JOURNAL }
            Place.SLEEP, Place.SLEEP_NEED -> tab = Tab.SLEEP
            Place.AI -> tab = if (assistant != null) Tab.AI else Tab.HOME
            Place.HEALTH, Place.MEDICINE -> tab = Tab.HEALTH
        }
        onWentTo()
    }

    val state by band.state.collectAsStateWithLifecycle()
    val history = remember(source, today) { source.history(HISTORY_DAYS) }
    val rows by history.collectAsStateWithLifecycle(emptyList())
    /** For what changes slowly: trends, fitness, and how far back reports go. */
    val allRows by remember(source, today) { source.history(ALL_DAYS) }.collectAsStateWithLifecycle(emptyList())
    val todayData by remember(source, today) { source.day(today) }.collectAsStateWithLifecycle(null)
    val liveData by remember(band, source, today) { liveFlow(band, store, engine, history, now) }.collectAsStateWithLifecycle(null)
    val journal by remember(source, today) { source.journal(today) }.collectAsStateWithLifecycle(emptyList())
    val imported by remember(source, today) { source.importedDays(today) }.collectAsStateWithLifecycle(emptyList())
    val sets by remember(source, today) { source.sets(today) }.collectAsStateWithLifecycle(emptyList())
    val stepHours by remember(source, today) { source.steps(today) }.collectAsStateWithLifecycle(emptyList())
    val profile by remember(store) { store.profile() }.collectAsStateWithLifecycle(null)

    val alarmState = haptics?.alarmState?.collectAsStateWithLifecycle()?.value ?: AlarmState.Off
    // Read again on every return, because the person changes it in Android's settings.
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val canRing = remember(lifecycle, canRingOnPhone) { canRingOnPhone() }
    val recording = state != BandState.Idle
    if (haptics != null && alarmState is AlarmState.GoingOff) {
        StatusBarIcons(light = false)
        GoingOffScreen(alarmState, zone, haptics::stopAlarm)
        return@BandTheme
    }
    if (haptics != null && alarmOpen) {
        StatusBarIcons(light = true)
        BackHandler { alarmOpen = false }
        AlarmRoute(haptics, alarmState, recording, canRing, zone, now, { alarmOpen = false; skippedSetup = false; band.start() }, { alarmOpen = false; onPairBand() }) { alarmOpen = false }
        return@BandTheme
    }
    val alarmEntry = haptics?.let {
        val alarm by it.alarm.collectAsStateWithLifecycle()
        val access by it.access.collectAsStateWithLifecycle()
        AlarmEntry(alarm, alarmLine(alarm ?: noAlarm, alarmState, access, recording, canRing, now(), zone).text) { alarmOpen = true }
    }

    val planned by remember(source, today) { source.plans(today, 7 * CALENDAR_WEEKS) }.collectAsStateWithLifecycle(Plans())
    /** Without the days the person wants left out, for everything that says what is usual. */
    val usualRows = remember(rows, planned.rests) { rows.forUsual(planned.rests) }
    val yearRows = remember(allRows, today, planned.rests) { allRows.filter { it.date > today.minusDays(LONG_HISTORY_DAYS) }.forUsual(planned.rests) }
    val past = remember(usualRows, today) { usualRows.filter { it.date < today } }
    val running = remember(workoutLog) { workoutLog?.runningWorkout() ?: flowOf(null) }.collectAsStateWithLifecycle(null).value
    val screenContext = LocalContext.current
    val memory = remember(screenContext) { ScreenMemory(screenContext) }
    var unit by remember(memory) { mutableStateOf(memory.unit) }
    var record by remember(memory) { mutableStateOf(memory.record) }
    var voiceWriters by remember(memory) { mutableStateOf(memory.voiceWriters) }
    val knowWriters = { voiceWriters = VOICE_WRITERS; memory.voiceWriters = VOICE_WRITERS }
    val onRecord: (Boolean) -> Unit = { record = it; memory.record = it; if (it) knowWriters() }
    var setDraft by remember { mutableStateOf<SetDraft?>(null) }
    val lifts = strength?.takeIf { workoutLog != null }?.let { store ->
        StrengthActions(
            sets, unit,
            onAdd = { id ->
                // A finished workout keeps its sets inside its own time.
                scope.launch { setDraft = SetDraft(id, minOf(now(), workoutLog?.loggedWorkouts(0, now() + 1)?.first()?.firstOrNull { it.id == id }?.endMs ?: Long.MAX_VALUE)) }
            },
            onRepeat = { last -> scope.launch { store.saveSet(last.copy(id = 0, timeMs = now())) } },
            onEdit = { setDraft = SetDraft(it.workoutId, it.timeMs, it) },
        )
    }
    // Shown over whichever screen asked for it.
    val setSheet: @Composable () -> Unit = {
        val draft = setDraft
        if (draft != null && strength != null) {
            SetSheet(
                draft, sets, unit, zone, { unit = it; memory.unit = it }, { setDraft = null },
                onSave = { setDraft = null; scope.launch { strength.saveSet(it) } },
                onDelete = { set ->
                    setDraft = null
                    scope.launch {
                        strength.deleteSet(set.id)
                        if (snackbar.showSnackbar("Set deleted", "Undo", duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) strength.saveSet(set.copy(id = 0))
                    }
                },
            )
        }
    }
    val liveZones = zonesFor(engine, profile, rows, today)
    val routeAccess = routeRecorder?.access?.collectAsStateWithLifecycle()?.value ?: RouteAccess.NOT_AVAILABLE
    val routeOn = routeRecorder?.isOn?.collectAsStateWithLifecycle()?.value == true
    val routeRunning = routeRecorder?.isRecording?.collectAsStateWithLifecycle()?.value == true
    // Nothing is saved until the person has said when it ended.
    val finishLate: () -> Unit = {
        page = null
        editing = running?.let { WorkoutItem(it.startMs, maxOf(now(), it.startMs), it.type, it, null) }
        sheet = Sheet.EDIT_WORKOUT
    }
    val trained by remember(training) { training?.let { t -> combine(t.routines(), t.trainingPlan(), t.planChoices(), ::TrainingData) } ?: flowOf(TrainingData()) }.collectAsStateWithLifecycle(TrainingData())
    if (page == Page.RUNNING && workoutLog != null && running != null) {
        StatusBarIcons(light = false)
        val routine by remember(training, running.id) { training?.routineOf(running.id) ?: flowOf(null) }.collectAsStateWithLifecycle(null)
        RunningScreen(
            running, now, liveData?.bpm, liveZones, if (state.isGood) null else statusText(state, zone),
            onFinish = {
                if (now() - running.startMs > FORGOTTEN_MS) {
                    finishLate()
                } else {
                    page = null
                    tab = Tab.STRAIN
                    daysBack = 0
                    scope.launch { workoutLog.saveLoggedWorkout(running.copy(endMs = maxOf(now(), running.startMs))) }
                }
            },
            onDiscard = { page = null; scope.launch { workoutLog.deleteLoggedWorkout(running.id) } },
            onBack = { page = null },
            route = if (routeRecorder == null) null else routeStatus(routeAccess, routeOn, routeRunning),
            sets = lifts?.takeIf { running.type == STRENGTH || routine != null || sets.any { it.workoutId == running.id } }?.let { l ->
                {
                    routine?.let { r ->
                        fun planned(e: RoutineExercise) = StrengthSet(running.id, e.name, e.reps, e.weightKg ?: lastOf(sets, e.name)?.weightKg, now())
                        RoutineSets(
                            r, trained.choices[dayOf(running.startMs, zone)] == PlanChoice.EASIER, sets.filter { it.workoutId == running.id }, unit,
                            onDone = { scope.launch { strength?.saveSet(planned(it)) } },
                            onOther = { setDraft = SetDraft(running.id, now(), from = planned(it)) },
                            Modifier.padding(top = 28.dp),
                        )
                    }
                    WorkoutSets(running.id, l, true, Field.effortDeep, Field.ink, Modifier.padding(top = 28.dp, bottom = 12.dp))
                }
            },
        )
        setSheet()
        return@BandTheme
    }
    if (page == Page.BACKUP && backups != null) {
        StatusBarIcons(light = false)
        BackHandler { page = null }
        BackupRoute(backups, now(), zone) { page = null }
        return@BandTheme
    }

    var sendsRead by rememberSaveable { mutableIntStateOf(opening.sendsRead ?: memory.sendsRead) }
    val readSends: (Int) -> Unit = { sendsRead = it; memory.sendsRead = it }
    val aiOn = assistant?.enabled?.collectAsStateWithLifecycle()?.value == true
    if (page == Page.AI_SETUP && assistant != null) {
        StatusBarIcons(light = false)
        BackHandler { page = null }
        AiSetupScreen(assistant, aiOn, zone, record == true, if (voice == null) null else onRecord, { readSends(SENDS.size) }) { page = null }
        return@BandTheme
    }
    val found by remember(source, insights, today) { insights?.let { source.insights(it, today) } ?: flowOf(emptyList()) }.collectAsStateWithLifecycle(emptyList())

    val fix: () -> Unit = {
        when (val s = state) {
            is BandState.Blocked -> when (s.reason) {
                BlockReason.PERMISSION_MISSING -> onRequestPermissions()
                BlockReason.BLUETOOTH_OFF -> onEnableBluetooth()
                BlockReason.BAND_NOT_FOUND, BlockReason.PAIRING_FAILED -> { band.stop(); band.start() }
                BlockReason.UNSUPPORTED -> Unit
            }
            BandState.Idle -> band.start()
            else -> Unit
        }
    }

    val action = needsAction(state)
    // A new problem is shown even if the person skipped an earlier one.
    LaunchedEffect(action == null) { if (action == null) skippedSetup = false }
    val setup = action?.takeIf { !skippedSetup }

    val home = Tab.HOME
    val dark = isSystemInDarkTheme()
    StatusBarIcons(light = setup == null && !live && (tab == Tab.SLEEP || (tab == Tab.AI || tab == Tab.HOME) && dark))
    BackHandler(enabled = setup == null && (live || tab != home)) { if (live) live = false else { daysBack = 0; tab = home } }

    if (setup != null) {
        SetupScreen(setup, fix) { skippedSetup = true }
        return@BandTheme
    }
    if (live) {
        var back by rememberSaveable { mutableLongStateOf(0L) }
        val date = today.minusDays(back)
        // A step to another day leaves the page where it was for Android's back button too.
        BackHandler(back != 0L) { back = 0 }
        key(date) {
            val shown by remember(source) { source.day(date) }.collectAsStateWithLifecycle(if (back == 0L) todayData else null)
            LiveScreen(liveData, state, date, today, shown, allRows, zone, { back = (today.toEpochDay() - it.toEpochDay()).coerceAtLeast(0) }) { live = false }
        }
        return@BandTheme
    }

    val ranges = remember(engine, past) { engine.usualRanges(past) }
    val counted = remember(engine, usualRows) { engine.usualRanges(usualRows) }
    val readings = remember(ranges, counted, todayData) { vitalReadings(todayData?.metrics, ranges, counted) }
    val nights = counted[HealthValue.HRV]?.nights ?: 0
    val nightsNeeded = counted[HealthValue.HRV]?.nightsNeeded ?: RECOVERY_NIGHTS
    val need = remember(engine, rows, today, profile) { profile?.let { engine.sleepNeed(rows, today, it, zone) } }
    val fitness = remember(engine, yearRows, today, profile) { profile?.let { engine.fitness(yearRows, today, it) } }
    val resting = planned.rest(today) != null
    val target = remember(engine, usualRows, today, resting) { if (resting) null else engine.strainTarget(usualRows, today) }
    // All days: strain from a day that is left out of usual still has to fade.
    val load = remember(engine, rows, today, todayData) { engine.trainingLoad(rows, today, now(), zone) }
    val energy = produceState<List<EnergyPoint>?>(null, source, engine, todayData, usualRows, profile) {
        value = todayData?.let { day -> profile?.let { source.energy(engine, day, usualRows, it) } }
    }.value
    val canScore = profile?.canScoreStrain() != false
    val energyNeeds = energyNeeds(todayData, nights, nightsNeeded, canScore)
    val entered = remember(source, today) { today.minusDays(ALL_DAYS) }
    val drunk by remember(source, today) { source.person(MeasurementKind.WATER_ML, today.minusDays(HISTORY_DAYS), today) }.collectAsStateWithLifecycle(emptyList())
    val weights by remember(source, today) { source.weights(entered, today) }.collectAsStateWithLifecycle(emptyList())
    val addWater: (Int) -> Unit = { ml -> scope.launch { measurements?.addMeasurements(listOf(water(ml, now()))) } }
    /** The newest entry is also the one in the profile. null clears it, so that a deleted typing error counts nowhere. */
    suspend fun keepWeight(newest: Double?) { store.saveProfile(store.profile().first().copy(weightKg = newest)) }
    val remove: (Measurement) -> Unit = { m ->
        scope.launch {
            measurements?.deleteMeasurement(m)
            val ofWeight = m.kind == MeasurementKind.WEIGHT_KG
            if (ofWeight) keepWeight(weights.lastOrNull { it != m }?.value)
            // Undo has to show at once, not after an earlier message.
            snackbar.currentSnackbarData?.dismiss()
            if (snackbar.showSnackbar("Entry deleted", "Undo", duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) {
                measurements?.addMeasurements(listOf(m))
                if (ofWeight) keepWeight((weights + m).maxBy { it.timeMs }.value)
            }
        }
    }
    val given by remember(source, today) { source.readings(entered, today) }.collectAsStateWithLifecycle(emptyList())
    val calories = produceState<DayCalories?>(null, source, engine, todayData, profile, weights) {
        value = todayData?.let { day -> profile?.let { source.calories(engine, day, it, weights) } }
    }.value
    val caloriesNeed = caloriesNeed(profile, weights.lastOrNull()?.value ?: profile?.weightKg)
    val clock = remember(engine, usualRows, today, zone) { engine.bodyClock(usualRows, today, zone) }
    val usualNights = usualRows.count { it.sleep != null }
    val trip by remember(plans) { plans?.trip() ?: flowOf(null) }.collectAsStateWithLifecycle(null)
    val keepTrip: (Trip?) -> Unit = { scope.launch { plans?.saveTrip(it) } }
    val tripPlan = remember(engine, usualRows, trip, today) {
        // From the nights at home, or the first ones away would change the plan while it is followed.
        trip?.let { t -> minOf(today, t.arrival.minusDays(1)).let { to -> engine.bodyClock(usualRows.filter { it.date <= to }, to, t.from) }?.let { engine.jetLag(it, t) } }.orEmpty()
    }
    val away = isAway(trip, tripPlan, today)
    val wake = nextWake(alarmState, need?.usualWake.takeUnless { away }, now(), zone)
    val phoneNights = produceState<List<ScreenTime?>>(emptyList(), source, engine, rows, today) { value = source.screenTime(engine, rows, today) }.value
    /** What the route page is about. */
    var routeOf by rememberSaveable { mutableStateOf<RouteOf?>(null) }
    /** The time of the tap that the person is explaining. */
    var markAt by rememberSaveable { mutableLongStateOf(0L) }
    val marksFrom = remember(memory) { memory.marksFrom(now()) }
    fun removeAll(all: List<Measurement>, done: String) {
        scope.launch {
            all.forEach { measurements?.deleteMeasurement(it) }
            snackbar.currentSnackbarData?.dismiss()
            if (snackbar.showSnackbar(done, "Undo", duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) measurements?.addMeasurements(all)
        }
    }
    val markActions = measurements?.let {
        MarkActions({ markAt = it; sheet = Sheet.MARK }) { removeAll(it, "Mark removed") }
    }
    val workoutDays by remember(source, today, plans, training) { if (plans == null && training == null) flowOf(emptySet()) else source.workoutDays(today) }.collectAsStateWithLifecycle(emptySet())
    var goal by remember { mutableStateOf<Goal?>(null) }
    var habit by remember { mutableStateOf<Habit?>(null) }
    val planActions = plans?.let { p ->
        PlanActions(
            { goal = it; sheet = Sheet.GOAL }, { habit = it; sheet = Sheet.HABIT },
            { h, date, done -> scope.launch { p.answerHabit(h.id, date, done) } },
            { scope.launch { p.saveRest(it) } }, { scope.launch { p.deleteRest(it.id) } },
        )
    }
    val eaten by remember(foods, today, zone) { foods?.foods(today.atStartOfDay(zone).toInstant().toEpochMilli(), today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()) ?: flowOf(emptyList()) }.collectAsStateWithLifecycle(emptyList())
    var addingFood by rememberSaveable { mutableStateOf(false) }
    val taken by remember(medicines) { medicines?.medicines() ?: flowOf(emptyList()) }.collectAsStateWithLifecycle(null)
    val doses by remember(medicines, today) { medicines?.doses(today, today) ?: flowOf(emptyList()) }.collectAsStateWithLifecycle(emptyList())
    val cycleOn = cycle?.on?.collectAsStateWithLifecycle()?.value == true
    val cycleDays by remember(cycle, cycleOn, today) { if (cycle == null || !cycleOn) flowOf(emptyList()) else cycle.cycleDays(today.minusDays(ALL_DAYS), today) }.collectAsStateWithLifecycle(emptyList())
    val cycleNext = remember(engine, cycleDays, today) { engine.cycle(cycleDays, today) }
    val recovery = todayData?.metrics?.recovery
    val startTraining: (String, Long?) -> Unit = { type, routine ->
        page = Page.RUNNING
        if (running == null) {
            if (!recording) band.start()
            scope.launch { workoutLog?.saveLoggedWorkout(LoggedWorkout(now(), null, type))?.let { id -> if (routine != null) training?.startRoutine(id, routine) } }
        }
    }
    val closePage = { page = null }
    val openProfile = { page = null; sheet = Sheet.PROFILE }
    val pickDay: (LocalDate) -> Unit = { onDate(it); page = null; tab = Tab.SLEEP }

    val stepsAccess = steps?.access?.collectAsStateWithLifecycle()?.value ?: StepsAccess.NOT_AVAILABLE
    // Goes to the running workout, or starts one, because every set belongs to a workout.
    val logLift: (() -> Unit)? = lifts?.let {
        {
            sheet = null
            page = Page.RUNNING
            if (running != null) {
                setDraft = SetDraft(running.id, now())
            } else {
                if (!recording) band.start()
                scope.launch { workoutLog?.saveLoggedWorkout(LoggedWorkout(now(), null, STRENGTH)) }
            }
        }
    }

    if (page != null) BackHandler(onBack = closePage)
    when (page) {
        Page.HEALTH -> {
            StatusBarIcons(light = false)
            HealthScreen(readings, todayData?.night != null, { page = null; sheet = Sheet.JOURNAL }, closePage)
            return@BandTheme
        }
        Page.STRESS -> {
            StatusBarIcons(light = false)
            key(shownDate) {
                val shown by remember(source) { source.day(shownDate) }.collectAsStateWithLifecycle(if (daysBack == 0L) todayData else null)
                val points = stressPoints(source, engine, shown, usualRows)
                val usual = remember(usualRows) { usualRows.filter { it.date < shownDate }.mapNotNull { it.stress }.takeIf { it.size >= 3 }?.average() }
                StressScreen(shown, points, usual, nights, nightsNeeded, zone, today, onDate, { page = Page.BREATHING }) { daysBack = 0; page = null }
            }
            return@BandTheme
        }
        Page.FITNESS -> {
            StatusBarIcons(light = false)
            FitnessScreen(fitness, profile, openProfile, closePage)
            return@BandTheme
        }
        Page.TRENDS -> {
            StatusBarIcons(light = false)
            TrendsScreen(allRows, imported, today, measure, trendDays, closePage, pickDay)
            return@BandTheme
        }
        Page.REPORT -> {
            StatusBarIcons(light = false)
            val rhythm = remember(engine, allRows, planned.rests, zone) { { to: LocalDate -> engine.sleepRhythm(allRows.filter { it.date <= to }.forUsual(planned.rests), to, zone) } }
            ReportScreen(today, listOfNotNull(allRows.firstOrNull()?.date, imported.firstOrNull()?.date).minOrNull(), liveZones, imported, steps != null, rhythm, { to, days -> source.report(engine, to, days) }, { measure = Measure.SLEEP; trendDays = 14; page = Page.TRENDS }, closePage)
            return@BandTheme
        }
        Page.SLEEP_NEED -> {
            StatusBarIcons(light = true)
            SleepNeedScreen(need, wake, profile?.sleepNeedMin != null, profile?.canScoreStrain() != false, now(), zone, away, alarmEntry?.let { { page = null; it.onOpen() } }, openProfile, closePage)
            return@BandTheme
        }
        Page.BREATHING -> {
            StatusBarIcons(light = true)
            BreathingScreen(liveData, closePage)
            return@BandTheme
        }
        Page.STEPS -> if (steps != null) {
            StatusBarIcons(light = false)
            StepsScreen(stepsAccess, stepHours, today, Instant.ofEpochMilli(now()).atZone(zone).hour, zone, steps::askPermission, closePage)
            return@BandTheme
        }
        Page.STRENGTH -> if (lifts != null && logLift != null) {
            StatusBarIcons(light = false)
            Box {
                StrengthScreen(sets, unit, today, zone, running == null, logLift, lifts.onEdit, closePage)
                SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
            }
            setSheet()
            return@BandTheme
        }
        Page.IMPORT -> if (imports != null && importStore != null) {
            StatusBarIcons(light = false)
            ImportRoute(imports, importStore, imported, { measure = Measure.SLEEP; trendDays = ALL; page = Page.TRENDS }, closePage)
            return@BandTheme
        }
        Page.LOAD -> {
            StatusBarIcons(light = false)
            LoadScreen(load, rows, today, canScore, openProfile, closePage)
            return@BandTheme
        }
        Page.ENERGY -> {
            StatusBarIcons(light = false)
            EnergyScreen(energy, energyNeeds, canScore, now(), zone, openProfile, closePage)
            return@BandTheme
        }
        Page.CALORIES -> {
            StatusBarIcons(light = false)
            key(shownDate) {
                val shown by remember(source) { source.day(shownDate) }.collectAsStateWithLifecycle(if (daysBack == 0L) todayData else null)
                val burned = produceState<DayCalories?>(null, source, engine, shown, profile, weights) { value = shown?.let { day -> profile?.let { source.calories(engine, day, it, weights) } } }.value
                CaloriesScreen(shown, burned, caloriesNeed, today, openProfile, onDate) { daysBack = 0; page = null }
            }
            return@BandTheme
        }
        Page.SCREEN_TIME -> {
            StatusBarIcons(light = true)
            ScreenTimeScreen(phoneNights, today, closePage)
            return@BandTheme
        }
        Page.ROUTE -> routeOf?.takeIf { routes != null }?.let { about ->
            StatusBarIcons(light = false)
            val route by remember(source, about) { source.route(engine, about.first, about.second) }.collectAsStateWithLifecycle(null)
            RouteScreen(about, route, zone, { page = null; scope.launch { routes?.deleteRoute(about.first, about.second) } }, closePage)
            return@BandTheme
        }
        Page.HEALTH_CONNECT -> if (healthLinks != null) {
            StatusBarIcons(light = false)
            HealthLinksRoute(healthLinks, closePage)
            return@BandTheme
        }
        Page.EXPORT -> if (export != null) {
            StatusBarIcons(light = false)
            ExportRoute(export, cycleOn, listOfNotNull(allRows.firstOrNull()?.date, imported.firstOrNull()?.date).minOrNull(), today, closePage)
            return@BandTheme
        }
        // These open sheets, which are drawn over them below.
        Page.PLAN, Page.WATER, Page.WEIGHT, Page.TIMELINE, Page.BODY_CLOCK, Page.READINGS, Page.FOOD, Page.MEDICINE, Page.CYCLE, Page.TRAINING -> Unit
        Page.REMINDERS -> if (reminders != null) {
            StatusBarIcons(light = false)
            val settings by reminders.settings.collectAsStateWithLifecycle()
            val allowed by reminders.allowed.collectAsStateWithLifecycle()
            RemindersScreen(settings, allowed, reminders::save, reminders::askPermission, closePage)
            return@BandTheme
        }
        Page.TILES -> Unit
        // Drawn above, or gone by now, such as a workout that ended.
        Page.RUNNING, Page.BACKUP, Page.AI_SETUP, null -> Unit
    }
    val needEntry = needTile(need, wake, now(), zone) { page = Page.SLEEP_NEED }
    val stressEntry = stressTile(todayData?.metrics, nights, nightsNeeded) { daysBack = 0; page = Page.STRESS }
    val fitnessEntry = fitnessTile(fitness) { page = Page.FITNESS }
    val reportEntry = reportTile(rows, today) { page = Page.REPORT }
    val breathingEntry = Tile("Breathing", "1 to 5 min", "Slow breathing, with your heart rate") { page = Page.BREATHING }
    val stepsEntry = steps?.let { stepsTile(stepsAccess, stepDays(stepHours, zone)[today]) { page = Page.STEPS } }
    val strengthEntry = lifts?.let { strengthTile(sets, today, zone) { page = Page.STRENGTH } }
    val importEntry = if (imports != null && importStore != null) importTile(imported) { page = Page.IMPORT } else null
    val loadEntry = loadTile(load, rows) { page = Page.LOAD }
    val energyEntry = energyTile(energy.orEmpty(), energyNeeds, now(), zone) { page = Page.ENERGY }
    val timelineEntry = Tile("Your day", "In order", "Sleep, workouts and journal") { daysBack = 0; page = Page.TIMELINE }
    val planEntry = if (planActions != null) planTile(planned, DayFacts(rows.associateBy { it.date }, stepDays(stepHours, zone), workoutDays), today) { page = Page.PLAN } else null
    val streakEntry = streakTile(allRows, today) { measure = Measure.SLEEP; trendDays = 30; page = Page.TRENDS }
    val waterEntry = measurements?.let { waterTile(drunk, today, zone) { page = Page.WATER } }
    val weightEntry = measurements?.let { weightTile(weights, unit, zone) { page = Page.WEIGHT } }
    val caloriesEntry = caloriesTile(calories, todayData?.let { it.endMs - it.startMs } ?: 0, caloriesNeed) { daysBack = 0; page = Page.CALORIES }
    val clockEntry = clockTile(clock, usualNights, trip.takeIf { away }) { page = Page.BODY_CLOCK }
    val phoneEntry = measurements?.let { screenTile(phoneNights) { page = Page.SCREEN_TIME } }
    val readingsEntry = healthLinks?.let { readingsTile(given, zone) { page = Page.READINGS } }
    val linksEntry = healthLinks?.let { Tile("Health Connect", linksLine(it.available.collectAsStateWithLifecycle().value, it.on.collectAsStateWithLifecycle().value), "Share with other health apps") { page = Page.HEALTH_CONNECT } }
    val exportEntry = export?.let { Tile("Export", "PDF, tables", "Take your data with you") { page = Page.EXPORT } }
    val foodEntry = foods?.let { foodTile(eaten) { daysBack = 0; page = Page.FOOD } }
    val medicineEntry = medicines?.let { medicineTile(dosesOn(today, taken.orEmpty(), doses, zone), taken.orEmpty().any { !it.archived }, Instant.ofEpochMilli(now()).atZone(zone).toLocalTime()) { daysBack = 0; page = Page.MEDICINE } }
    val cycleEntry = cycle?.takeIf { cycleOn }?.let { cycleTile(cycleNext, today) { page = Page.CYCLE } }
    val trainingEntry = if (training != null && lifts != null) trainingTile(trained, today, recovery, resting, workoutDays) { page = Page.TRAINING } else null
    val todayTiles = listOfNotNull(needEntry, planEntry, trainingEntry, medicineEntry, foodEntry, stressEntry, stepsEntry, caloriesEntry, strengthEntry, clockEntry, phoneEntry, fitnessEntry, reportEntry, energyEntry, timelineEntry, waterEntry, weightEntry, cycleEntry, streakEntry)
    var hidden by remember(memory) { mutableStateOf(memory.hiddenTiles) }
    val addNight = corrections?.let { todayData?.let { day -> { editingNight = day; sheet = Sheet.EDIT_SLEEP } } }

    val onWidget: () -> Unit = { sheet = null; if (widget?.canOffer == true) widget.offer() else page = Page.TILES }
    var seenNews by rememberSaveable { mutableIntStateOf(opening.news?.let { if (it) 0 else NEWS } ?: memory.seen) }
    val news = listOfNotNull(
        NewsItem(10, "Heart rate of the whole day", "And of every day before. Tap your heart rate on the first screen.") { live = true },
        NewsItem(9, "Your day at a glance", "Recovery, sleep, strain and more on the first screen. Swipe left for the assistant.") { tab = Tab.HOME },
        NewsItem(8, "All of it behind the +", "Every page and everything you can add, in one list.") { sheet = Sheet.ADD },
        NewsItem(7, "Touch any graph", "Tap it or slide along it to see the value and time at that point.") { daysBack = 0; page = Page.TIMELINE },
        assistant?.let { NewsItem(7, "Tell it once, and it is logged", "Food, water, weight, workouts and sleep. The assistant fills them in, and you can undo it.") { tab = Tab.AI } },
        trainingEntry?.let { NewsItem(6, "Training plans and routines", "Start running, get stronger, or make your own plan.", it.onOpen) },
        foodEntry?.let { NewsItem(6, "Food", "What you ate, with calories and protein if you want.", it.onOpen) },
        medicineEntry?.let { NewsItem(6, "Medicine", "Your list, reminders, and what you took.", it.onOpen) },
        routeRecorder?.takeIf { routeAccess != RouteAccess.NOT_AVAILABLE && routes != null }?.let { NewsItem(5, "Routes", "Distance, pace and the way you went. Turn it on when you start a workout.") { tab = Tab.STRAIN } },
        NewsItem(5, "Calories of the whole day", "A rough estimate, at rest and from activity.") { daysBack = 0; page = Page.CALORIES },
        NewsItem(5, "Body clock and jet lag", "Your last coffee, when to get light, and a plan for trips.") { page = Page.BODY_CLOCK },
        phoneEntry?.let { NewsItem(5, "Phone before bed", "How long you used it in the two hours before.") { page = Page.SCREEN_TIME } },
        measurements?.let { NewsItem(5, "Tap your band to mark a moment", "It shows up in your day, and you say what it was.") { daysBack = 0; page = Page.TIMELINE } },
        linksEntry?.let { NewsItem(5, "Health Connect", "Share nights and workouts, or read weight and blood pressure. All off until you turn it on.") { page = Page.HEALTH_CONNECT } },
        exportEntry?.let { NewsItem(5, "Export", "A page for your doctor, or everything as tables.") { page = Page.EXPORT } },
        planEntry?.let { NewsItem(4, PLAN_TITLE, "Goals for the week, your own habits, and rest when you need it.") { page = Page.PLAN } },
        reminders?.let { NewsItem(4, "Reminders", "Morning report, bedtime, low battery and more. You choose.") { page = Page.REMINDERS } },
        waterEntry?.let { NewsItem(4, "Water and weight", "Tell the assistant, or tap + to add them.") { page = Page.WATER } },
        widget?.let { NewsItem(4, "Home screen widget", "Your recovery, sleep and strain without opening the app.", onWidget) },
        NewsItem(4, "Your own Today page", "Pick the tiles you want to see.") { page = Page.TILES },
        NewsItem(3, "Strain to aim for, and training load", "A range for today, and your week against your month.") { tab = Tab.STRAIN },
        NewsItem(3, "Energy through the day", "Our estimate of how your day goes, from this morning's recovery.") { page = Page.ENERGY },
        NewsItem(3, "Your day in order", "Sleep, workouts and journal on one page.") { daysBack = 0; page = Page.TIMELINE },
        NewsItem(3, "Two trends together", "Pick a second measure and see if they move together.") { page = Page.TRENDS },
        importEntry?.let { NewsItem(2, "Your Whoop history", "Bring in an export and see those days in trends and reports.") { page = Page.IMPORT } },
        stepsEntry?.let { NewsItem(2, "Steps", "Counted by your phone, for each hour and day.") { page = Page.STEPS } },
        strengthEntry?.let { NewsItem(2, "Strength log", "Sets, reps and weight, with your bests.") { page = Page.STRENGTH } },
        NewsItem(1, "Sleep tonight", "How much you need, and when to go to bed.") { page = Page.SLEEP_NEED },
        NewsItem(1, "Stress through the day", "See when it was high, and take a breathing break.") { daysBack = 0; page = Page.STRESS },
        NewsItem(1, "Weekly and monthly reports", "Averages, highest and lowest days, and what changed.") { page = Page.REPORT },
        NewsItem(1, "Fitness", "Where your resting heart rate is going.") { page = Page.FITNESS },
        NewsItem(1, "The Health page", "Health monitor, trends and all of the above in one place.") { tab = Tab.HEALTH },
        assistant?.let { NewsItem(1, if (voice != null) "Talk to the assistant" else "A chat that is kept", if (voice != null) "Say how your day went. The chat is kept." else "The whole chat with the assistant is saved.") { tab = Tab.AI } },
    ).filter { it.since > seenNews }
    val actions = workoutLog?.let {
        WorkoutActions(running, now, { sheet = Sheet.START_WORKOUT }, { page = Page.RUNNING }, finishLate) { item -> editing = item; sheet = Sheet.EDIT_WORKOUT }
    }
    val open: Page? = page
    /** Nights with sleep, last night included. */
    val recorded = past.count { it.sleep != null } + if (todayData?.night != null) 1 else 0
    val tell: (() -> Unit)? = if (assistant == null) null else ({ addingFood = false; daysBack = 0; page = null; tab = Tab.AI })
    if (open != null) StatusBarIcons(light = open == Page.BODY_CLOCK)
    val sideways = Modifier.swipe(
        onLeft = if (open == null && tab == Tab.HOME && assistant != null) ({ tab = Tab.AI }) else null,
        onRight = if (open == null && tab == Tab.AI) ({ tab = Tab.HOME }) else null,
    )
    Box(Modifier.fillMaxSize().then(if (open == null && (tab == Tab.HOME || tab == Tab.AI)) sideways else Modifier)) {
        if (open == Page.PLAN && planActions != null) PlanScreen(planned, DayFacts(rows.associateBy { it.date }, stepDays(stepHours, zone), workoutDays), today, planActions, closePage)
        else if (open == Page.WATER) WaterScreen(drunk, today, zone, addWater, remove, tell, closePage)
        else if (open == Page.WEIGHT) WeightScreen(weights, unit, today, zone, { sheet = Sheet.WEIGHT }, remove, tell, closePage)
        else if (open == Page.READINGS) ReadingsScreen(given, zone, { page = Page.HEALTH_CONNECT }, { removeAll(it, "Reading deleted") }, closePage)
        else if (open == Page.BODY_CLOCK) BodyClockScreen(clock, usualNights, journal, zone, today, trip, tripPlan, away, if (plans == null) null else ({ sheet = Sheet.TRIP }), { keepTrip(null) }, closePage)
        else if (open == Page.FOOD && foods != null) FoodRoute(foods, scope, snackbar, shownDate, today, zone, now, addingFood, { addingFood = it }, tell, { page = Page.CALORIES }, onDate) { addingFood = false; daysBack = 0; page = null }
        else if (open == Page.MEDICINE && medicines != null) {
            val answers by remember(medicines, shownDate) { medicines.doses(shownDate.minusDays(13), shownDate) }.collectAsStateWithLifecycle(emptyList())
            val settings = reminders?.settings?.collectAsStateWithLifecycle()?.value
            val allowed = reminders?.allowed?.collectAsStateWithLifecycle()?.value
            val blocked = if (settings != null && ReminderKind.MEDICINE !in settings.on) "Medicine reminders are off." else if (allowed == false) "Android doesn't let this app remind you yet." else null
            MedicineRoute(medicines, taken, answers, blocked, scope, snackbar, shownDate, today, zone, now, { page = Page.REMINDERS }, onDate) { daysBack = 0; page = null }
        } else if (open == Page.CYCLE && cycle != null) CycleScreen(cycleOn, cycleDays, cycleNext, today, CycleActions({ scope.launch { cycle.saveCycleDay(it) } }, cycle::setOn) { scope.launch { cycle.deleteCycle() } }, closePage)
        else if (open == Page.TRAINING && training != null) TrainingRoute(training, trained, unit, remember(sets) { exercises(sets) }, planned, workoutDays, recovery, running != null, scope, today, now, startTraining, closePage)
        else if (open == Page.TIMELINE) {
            key(shownDate) {
                val shown by remember(source) { source.day(shownDate) }.collectAsStateWithLifecycle(if (daysBack == 0L) todayData else null)
                val said by remember(source) { source.journal(shownDate) }.collectAsStateWithLifecycle(emptyList())
                val naps by remember(source) { source.importedNaps(shownDate) }.collectAsStateWithLifecycle(emptyList())
                val answers by remember(source) { source.importedAnswers(shownDate) }.collectAsStateWithLifecycle(emptyList())
                val exercise by remember(source) { source.importedWorkouts(shownDate) }.collectAsStateWithLifecycle(emptyList())
                val theirs = Elsewhere(imported.filter { it.date == shownDate }, naps, answers, imported.firstOrNull()?.source ?: "Whoop")
                val taps by remember(source) { source.taps(shownDate, marksFrom) }.collectAsStateWithLifecycle(emptyList())
                TimelineScreen(shown, said, sets, theirs, exercise, zone, today, taps, markActions, onDate, closePage)
            }
        } else if (open == Page.TILES) TilesScreen(todayTiles, hidden, { hidden = it; memory.hiddenTiles = it }, widget, closePage)
        else when (tab) {
            Tab.HOME -> {
                val day = todayData
                val m = day?.metrics
                fun usual(of: (DailyMetrics) -> Double?) = usualRows.filter { it.date < today }.mapNotNull(of).takeIf { it.size >= 3 }?.average()
                val night = day?.night
                val openHealth: () -> Unit = { page = Page.HEALTH }
                val needMin = need?.baseMin
                GlanceScreen(
                    today.show("EEE d MMM"), liveData?.bpm,
                    listOf(
                        Score(
                            "Recovery", day?.recovery?.let(::whole), if (day?.recovery == null) recoveryReason(recorded) else usual { it.recovery }?.let { "Out of 100. Your average is ${whole(it)}." } ?: "Out of 100",
                            // On the way to the first score, how far it is.
                            day?.recovery?.let { it.toFloat() / 100 } ?: (recorded.toFloat() / RECOVERY_NIGHTS).takeIf { it < 1 }, Field.heart, Field.ink,
                        ) { measure = Measure.RECOVERY; trendDays = 14; page = Page.TRENDS },
                        Score(
                            if (day?.partial == true) "Sleep, part" else "Sleep", night?.let { duration(it.asleepMs ?: it.inBedMs) },
                            if (night == null) "Not measured" else usual { it.sleep?.asleepMs?.toDouble() }?.let { "Average ${duration(it.roundToLong())}" } ?: if (night.asleepMs == null) "From falling asleep to waking up" else "Asleep",
                            // Half a night against a whole need would look like a short one.
                            night?.asleepMs?.takeIf { needMin != null && !day.partial }?.let { it.toFloat() / (needMin!! * MINUTE) }, Field.night, Field.nightInk,
                        ) { daysBack = 0; tab = Tab.SLEEP },
                        Score(
                            "Strain", m?.strain?.let(::decimal), if (m?.strain == null) strainReason(profile, recorded) else strainNote(target.takeIf { !resting }),
                            m?.strain?.let { it.toFloat() / 21 }, Field.effort, Field.ink,
                        ) { daysBack = 0; tab = Tab.STRAIN },
                    ),
                    glanceCells(
                        listOfNotNull(
                            Tile("Resting pulse", m?.restingHr?.let { "${whole(it)} bpm" } ?: NONE, "Needs a night", openHealth),
                            Tile("Variability", m?.hrvMs?.let { "${whole(it)} ms" } ?: NONE, "Needs a night", openHealth),
                            stressEntry.copy(title = "Stress"), stepsEntry, needEntry.value.removePrefix("At least ").let { needEntry.copy(title = if (it == needEntry.value) "Sleep tonight" else "Sleep at least", value = it) }, energyEntry.copy(title = "Energy"), caloriesEntry,
                        ),
                    ),
                    remark = day?.let { d ->
                        val words = headline(d, past, zone)
                        when {
                            d.night == null || d.partial -> Remark(words.title, words.detail) { daysBack = 0; tab = if (d.partial) Tab.SLEEP else Tab.TODAY }
                            looksUnusual(readings) -> Remark("Last night looks different from usual", "See what changed", openHealth)
                            else -> found.firstOrNull()?.let { Remark(it.title, it.suggestion) { tab = Tab.TODAY } } ?: Remark(words.title, words.detail) { daysBack = 0; tab = Tab.TODAY }
                        }
                    },
                    onDay = { daysBack = 0; tab = Tab.TODAY }, onLive = { live = true },
                ) {
                    if (!state.isGood) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                            Text(statusText(state, zone), Modifier.weight(1f), style = Type.strong)
                            if (needsAction(state)?.action != null) Pill("Fix this", LocalPalette.current.strong, LocalPalette.current.onStrong, fix)
                        }
                        HardLine()
                    }
                    actions?.running?.let { RunningRow(it, actions.now, actions.onOpen, actions.onFinishLate); HardLine() }
                }
            }
            Tab.TODAY -> TodayScreen(
                todayData, past, journal, liveData, state, profile, zone, alarmEntry, readings,
                tiles = todayTiles.filter { it.title !in hidden },
                onTiles = { page = Page.TILES },
                news = news,
                onCloseNews = { seenNews = NEWS; memory.close() },
                actions = actions,
                onHealth = { page = Page.HEALTH },
                insights = found,
                onAssistant = if (assistant == null) null else ({ tab = Tab.AI }),
                go = { daysBack = 0; tab = it },
                onRecovery = { measure = Measure.RECOVERY; trendDays = 14; page = Page.TRENDS },
                onLive = { live = true },
                onProfile = { sheet = Sheet.PROFILE },
                onFixBand = fix,
                onDelete = { entry ->
                    scope.launch {
                        store.deleteJournalEntry(entry.id)
                        val answer = snackbar.showSnackbar("${entry.kind.label} deleted", "Undo", duration = SnackbarDuration.Short)
                        if (answer == SnackbarResult.ActionPerformed) store.addJournalEntry(entry.copy(id = 0))
                    }
                },
            )
            Tab.SLEEP, Tab.STRAIN -> key(shownDate) {
                val shown by remember(source) { source.day(shownDate) }.collectAsStateWithLifecycle(if (daysBack == 0L) todayData else null)
                val confirm: ((Boolean) -> Unit)? = shown?.night?.takeIf { measurements != null }?.let { night ->
                    { right -> scope.launch { measurements?.addMeasurements(listOf(confirmation(night, right))) } }
                }
                val theirNaps by remember(source) { source.importedNaps(shownDate) }.collectAsStateWithLifecycle(emptyList())
                val theirAnswers by remember(source) { source.importedAnswers(shownDate) }.collectAsStateWithLifecycle(emptyList())
                val theirs = Elsewhere(imported.filter { it.date == shownDate }, theirNaps, theirAnswers, imported.firstOrNull()?.source ?: "Whoop")
                if (tab == Tab.SLEEP) SleepScreen(shown, usualRows, zone, today, profile, alarmEntry, needEntry, theirs, shown?.takeIf { corrections != null }?.let { { editingNight = it; sheet = Sheet.EDIT_SLEEP } }, confirm, { page = Page.TIMELINE }, onDate) else StrainScreen(
                    shown, usualRows, zone, today, profile, zonesFor(engine, profile, rows, shownDate), target, resting, actions, lifts, listOfNotNull(trainingEntry, loadEntry, strengthEntry, stepsEntry, caloriesEntry), theirs.days,
                    remember(source, shownDate) { source.importedWorkouts(shownDate) }.collectAsStateWithLifecycle(emptyList()).value,
                    { item ->
                        if (routes != null) {
                            val route by remember(source, item.startMs, item.endMs) { source.route(engine, item.startMs, item.endMs) }.collectAsStateWithLifecycle(null)
                            route?.takeIf { it.points.isNotEmpty() }?.let { RouteCard(it, item.type, { routeOf = RouteOf(item.startMs, item.endMs, item.type ?: workoutName(item.startMs, zone)); page = Page.ROUTE }, Modifier.padding(top = 16.dp)) }
                        }
                    },
                    { sheet = Sheet.PROFILE }, onDate,
                )
            }
            Tab.AI -> assistant?.let { ChatScreen(it, voice, composer, scope, now, zone, unit, record, onRecord, 
                listOfNotNull(unreadSends(sendsRead), VOICE_NOTE.takeIf { record == true && voiceWriters != VOICE_WRITERS }).joinToString("\n").ifEmpty { null },
                { readSends(SENDS.size); if (record == true) knowWriters() },
            ) { page = Page.AI_SETUP } }
            Tab.HEALTH -> HealthTab(
                readings, stressPoints(source, engine, todayData, usualRows).orEmpty(), stressEntry, fitnessEntry,
                onMonitor = { page = Page.HEALTH },
                onTrends = { measure = Measure.SLEEP; trendDays = 14; page = Page.TRENDS },
                onReport = { page = Page.REPORT },
                more = listOfNotNull(needEntry, breathingEntry, energyEntry, planEntry, medicineEntry, foodEntry, waterEntry, weightEntry, cycleEntry, streakEntry, timelineEntry, clockEntry, phoneEntry, caloriesEntry, readingsEntry, importEntry, linksEntry, exportEntry),
            )
        }
        if (open == null && !(tab == Tab.AI && WindowInsets.isImeVisible)) Dock(tab, assistant != null, { daysBack = 0; tab = home }, { daysBack = 0; tab = Tab.AI }, { sheet = Sheet.ADD }, Modifier.align(Alignment.BottomCenter))
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = if (open == null) DockHeight + 12.dp else 0.dp))
    }

    setSheet()
    val shownSheet = sheet ?: return@BandTheme
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val close: () -> Unit = { scope.launch { sheetState.hide() }.invokeOnCompletion { sheet = null } }
    ModalBottomSheet({ sheet = null }, sheetState = sheetState, containerColor = LocalPalette.current.surface, contentColor = LocalPalette.current.ink) {
        when (shownSheet) {
            Sheet.ADD -> {
                fun leave(go: () -> Unit): () -> Unit = { sheet = null; go() }
                fun group(name: String, vararg rows: Tile?) = IndexGroup(name, rows.filterNotNull().map { it.copy(onOpen = leave(it.onOpen)) })
                fun main(name: String, value: String, to: Tab) = Tile(name, value, "") { daysBack = 0; tab = to }
                val day = todayData
                val about: () -> Unit = { sheet = Sheet.PROFILE }
                IndexSheet(
                    listOfNotNull<Pair<String, () -> Unit>>(
                        actions?.let { a -> if (a.running == null) Pair("Start a workout") { sheet = Sheet.START_WORKOUT } else Pair("See your workout", leave { page = Page.RUNNING }) },
                        logLift?.let { Pair("Log a lift", it) },
                        Pair("Journal") { sheet = Sheet.JOURNAL },
                        foods?.let { Pair("Add food", leave { daysBack = 0; addingFood = true; page = Page.FOOD }) },
                        measurements?.let { Pair("Add water") { sheet = Sheet.WATER } },
                        measurements?.let { Pair("Add weight") { sheet = Sheet.WEIGHT } },
                        addNight?.let { Pair(if (day?.night == null) "Add last night" else "Correct last night", it) },
                    ),
                    listOf(
                        group("Today", Tile("Heart rate", liveData?.bpm?.let { "$it bpm now" } ?: "All days", "") { live = true }, main("All of today", day?.let(::recordedText).orEmpty(), Tab.TODAY), timelineEntry, energyEntry, stressEntry, stepsEntry, caloriesEntry, breathingEntry),
                        group(
                            "Sleep", main("Sleep", day?.night?.let { duration(it.asleepMs ?: it.inBedMs) } ?: "Not measured", Tab.SLEEP), needEntry,
                            alarmEntry?.let { Tile("Wake alarm", it.alarm?.takeIf { a -> a.enabled }?.time?.show() ?: "Off", "", it.onOpen) }, clockEntry, phoneEntry,
                        ),
                        group("Training", main("Strain", day?.metrics?.strain?.let { "${decimal(it)} of 21" } ?: "Not measured", Tab.STRAIN), trainingEntry, loadEntry, strengthEntry, fitnessEntry),
                        group("Body", main("Health", if (looksUnusual(readings)) "Unusual" else "Last night", Tab.HEALTH), foodEntry, waterEntry, weightEntry, medicineEntry, cycleEntry, readingsEntry),
                        group("Over time", planEntry, Tile("Trends", "All days", "") { measure = Measure.SLEEP; trendDays = 14; page = Page.TRENDS }, reportEntry, streakEntry),
                        group(
                            "Set up", assistant?.let { Tile("AI setup", if (aiOn) "On" else "Off", "") { page = Page.AI_SETUP } }, reminders?.let { Tile("Reminders", "", "") { page = Page.REMINDERS } },
                            widget?.let { Tile("Widget", "For your home screen", "", onWidget) }, importEntry, linksEntry, exportEntry,
                            backups?.let { Tile("Backup", lastCopyText(it.lastSavedMs.collectAsStateWithLifecycle().value, now(), zone), "") { page = Page.BACKUP } },
                        ).let { if (profile == null) it else IndexGroup(it.name, listOf(Tile("About you", "", "", about)) + it.rows) },
                    ),
                    if (news.isEmpty()) null else ({ NewsCard(news.map { n -> n.copy(onOpen = leave(n.onOpen)) }, { seenNews = NEWS; memory.close() }, Modifier.padding(top = 8.dp)) }),
                    close,
                )
            }
            Sheet.JOURNAL -> JournalSheet(if (assistant == null) null else ({ sheet = null; tab = Tab.AI }), close, now) { entry ->
                close()
                scope.launch {
                    val id = store.addJournalEntry(entry)
                    val answer = snackbar.showSnackbar("${entry.kind.label} saved", "Undo", duration = SnackbarDuration.Short)
                    if (answer == SnackbarResult.ActionPerformed) store.deleteJournalEntry(id)
                }
            }
            Sheet.MARK -> JournalSheet(null, close, { markAt }, "What was at ${clock(markAt, zone)}?") { entry -> close(); scope.launch { store.addJournalEntry(entry) } }
            Sheet.TRIP -> TripSheet(trip, zone, today, close) { close(); keepTrip(it) }
            Sheet.START_WORKOUT -> StartWorkoutSheet(recording, close, { routeRecorder?.let { RouteSwitch(routeAccess, routeOn, it::setOn) } }) { type ->
                sheet = null
                page = Page.RUNNING
                if (!recording) band.start()
                // The store allows one at a time, and a double tap must not try a second.
                if (running == null) scope.launch { workoutLog?.saveLoggedWorkout(LoggedWorkout(now(), null, type)) }
            }
            Sheet.EDIT_WORKOUT -> {
                val item = editing
                // Gone after Android rebuilt the screen. The person can open it again.
                if (item == null || workoutLog == null) LaunchedEffect(Unit) { sheet = null }
                else EditWorkoutSheet(
                    item.type, item.startMs, item.endMs, now(), zone, close,
                    onSave = { type, startMs, endMs -> close(); scope.launch { workoutLog.change(item, type, startMs, endMs) } },
                    onDelete = {
                        close()
                        scope.launch {
                            val undo = workoutLog.dismiss(item, strength)
                            if (snackbar.showSnackbar("Workout deleted", "Undo", duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) undo()
                        }
                    },
                )
            }
            Sheet.EDIT_SLEEP -> {
                val day = editingNight
                if (day == null || corrections == null) LaunchedEffect(Unit) { sheet = null }
                else EditSleepSheet(
                    day.date, day.night, day.correction != null, now(), zone, close,
                    onSave = {
                        close()
                        scope.launch {
                            corrections.saveSleepCorrection(it)
                            // Correcting a night takes back that it was right.
                            if (day.confirmed) day.night?.let { night -> measurements?.addMeasurements(listOf(confirmation(night, false))) }
                        }
                    },
                    onAutomatic = {
                        close()
                        scope.launch {
                            corrections.deleteSleepCorrection(day.date)
                            val answer = snackbar.showSnackbar("Back to the automatic times", "Undo", duration = SnackbarDuration.Short)
                            if (answer == SnackbarResult.ActionPerformed) day.correction?.let { corrections.saveSleepCorrection(it) }
                        }
                    },
                )
            }
            Sheet.GOAL -> GoalSheet(goal, planned.habits, steps != null, now, close, { close(); scope.launch { plans?.saveGoal(it) } }) { close(); scope.launch { plans?.deleteGoal(it.id) } }
            Sheet.HABIT -> HabitSheet(habit, now, close, { close(); scope.launch { plans?.saveHabit(it) } }) { close(); scope.launch { plans?.deleteHabit(it.id) } }
            Sheet.WATER -> AddSheet(waterAmounts.map { (name, ml) -> Triple(name, waterText(ml.toDouble())) { close(); addWater(ml); scope.launch { snackbar.showSnackbar("${waterText(ml.toDouble())} added") }; Unit } }, close, "How much water?")
            Sheet.WEIGHT -> WeightSheet(weights.lastOrNull()?.value ?: profile?.weightKg, unit, { unit = it; memory.unit = it }, close) { kg ->
                close()
                scope.launch { measurements?.addMeasurements(listOf(weight(kg, now()))); keepWeight(kg); snackbar.showSnackbar("Weight saved") }
            }
            // Waits for the stored profile, so saving never overwrites it with blanks.
            Sheet.PROFILE -> profile?.let { stored: UserProfile ->
                ProfileSheet(
                    stored, today.year, state != BandState.Idle, close,
                    onSave = {
                        close()
                        scope.launch {
                            store.saveProfile(it)
                            val kg = it.weightKg
                            // So that the weight page doesn't say something else.
                            if (kg != null && kg != stored.weightKg) measurements?.addMeasurements(listOf(weight(kg, now())))
                            snackbar.showSnackbar("Saved")
                        }
                    },
                    onRecording = { on -> close(); if (on) band.start() else { band.stop(); skippedSetup = true } },
                    onDeleteAll = { close(); scope.launch { store.deleteEverything(); snackbar.showSnackbar("Everything was deleted") } },
                    updateLine = updateLine,
                    // Closed at once: the update page may replace this screen before an animation could finish.
                    onUpdates = { sheet = null; onUpdates() },
                    backupLine = backups?.let { lastCopyText(it.lastSavedMs.collectAsStateWithLifecycle().value, now(), zone) },
                    onBackup = { sheet = null; page = Page.BACKUP },
                    assistantLine = if (assistant == null) null else if (aiOn) "On, through OpenRouter" else "Off. Add a key to turn it on",
                    onAssistant = { sheet = null; page = Page.AI_SETUP },
                    more = listOfNotNull(
                        reminders?.let { Triple("Reminders", remindersLine(it.settings.collectAsStateWithLifecycle().value, it.allowed.collectAsStateWithLifecycle().value)) { sheet = null; page = Page.REMINDERS } },
                        widget?.let { Triple("Home screen widget", if (it.canOffer) "Recovery, sleep and strain. Tap to add it" else "Recovery, sleep and strain. See how to add it", onWidget) },
                        cycle?.let { Triple(CYCLE_TITLE, if (cycleOn) "On" else "Off, and hidden everywhere else") { sheet = null; page = Page.CYCLE } },
                        linksEntry?.let { Triple(it.title, it.value) { sheet = null; it.onOpen() } },
                        exportEntry?.let { Triple(it.title, "A page for your doctor, or all tables") { sheet = null; it.onOpen() } },
                        Triple("All of today", "Pick the tiles") { sheet = null; page = Page.TILES },
                    ),
                    shares = healthLinks != null,
                )
            }
        }
    }
}

/** The newest resting heart rate up to [date], since zones may be built on it. */
private fun restingBefore(rows: List<DailyMetrics>, date: LocalDate): Double? =
    rows.filter { it.date <= date }.sortedBy { it.date }.lastOrNull { it.restingHr != null }?.restingHr

@Composable
private fun zonesFor(engine: MetricsEngine, profile: UserProfile?, rows: List<DailyMetrics>, date: LocalDate): HeartZones? =
    remember(engine, profile, rows, date) { profile?.let { engine.zones(it, restingBefore(rows, date), date) } }

@Composable
private fun AlarmRoute(haptics: BandHaptics, state: AlarmState, recording: Boolean, canRing: Boolean, zone: ZoneId, now: () -> Long, onRecord: () -> Unit, onPair: () -> Unit, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val saved by haptics.alarm.collectAsStateWithLifecycle()
    val access by haptics.access.collectAsStateWithLifecycle()
    var buzz by remember { mutableStateOf<BuzzResult?>(null) }
    var buzzing by remember { mutableStateOf(false) }
    var refused by remember { mutableStateOf(false) }
    fun open(screen: Intent, otherwise: String) = try {
        context.startActivity(screen)
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, otherwise, Toast.LENGTH_LONG).show()
    }
    AlarmScreen(
        saved ?: noAlarm, state, access, buzz, buzzing, refused, recording, canRing, zone, now(),
        onChange = { refused = !haptics.saveAlarm(it) },
        onBuzz = {
            // Set before the coroutine starts, so a double tap cannot send two.
            if (!buzzing) {
                buzzing = true
                scope.launch { try { buzz = haptics.buzz() } finally { buzzing = false } }
            }
        },
        onPair = onPair,
        onAllow = {
            open(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.fromParts("package", context.packageName, null)), "Open Settings and search for Alarms & reminders.")
            refused = false
        },
        onRecord = onRecord,
        onNotifications = {
            open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName), "Open Settings, then Notifications, and find this app.")
        },
        onBack = onBack,
    )
}

private const val HISTORY_DAYS = 31L
private const val LONG_HISTORY_DAYS = 430L
/** Ten years, for charts of everything there is. */
private const val ALL_DAYS = 3660L

/** null until it is worked out. */
@Composable
private fun stressPoints(source: DaySource, engine: MetricsEngine, day: DayData?, rows: List<DailyMetrics>): List<StressPoint>? =
    produceState<List<StressPoint>?>(null, source, engine, day, rows) { value = day?.let { source.stress(engine, it, rows) } }.value

/** Dark icons over the bright fields, light ones over the night field. */
@Composable
private fun StatusBarIcons(light: Boolean) {
    val view = LocalView.current
    val darkTheme = isSystemInDarkTheme()
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !light
            isAppearanceLightNavigationBars = !darkTheme
        }
    }
}
