package com.openband.app.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.openband.app.model.PlanChoice
import com.openband.app.model.NumbersFrom
import com.openband.app.model.FoodNumbers
import com.openband.app.model.FoodEntry
import com.openband.app.model.DoseAnswer
import com.openband.app.model.CycleDay
import com.openband.app.model.Bleeding
import com.openband.app.model.AlarmState
import com.openband.app.model.AssistantProblem
import com.openband.app.model.AssistantReply
import com.openband.app.model.BandState
import com.openband.app.model.BlockReason
import com.openband.app.model.Draft
import com.openband.app.model.ImportResult
import com.openband.app.model.JournalEntry
import com.openband.app.model.JournalKind
import com.openband.app.model.HapticsAccess
import com.openband.app.model.HealthLink
import com.openband.app.model.HeartZones
import com.openband.app.model.LoggedWorkout
import com.openband.app.model.RestoreResult
import com.openband.app.model.RouteAccess
import com.openband.app.model.SleepCorrection
import com.openband.app.model.SleepNeed
import com.openband.app.model.SleepSession
import com.openband.app.model.DailyMetrics
import com.openband.app.model.GoalKind
import com.openband.app.model.MeasurementKind
import com.openband.app.model.Place
import com.openband.app.model.ReminderKind
import com.openband.app.model.ReminderSettings
import com.openband.app.model.RestPeriod
import com.openband.app.model.StepsAccess
import com.openband.app.model.TrainingLoad
import com.openband.app.model.StrengthSet
import com.openband.app.model.UserProfile
import com.openband.app.model.VoiceProblem
import com.openband.app.model.VoiceState
import java.io.File
import java.time.LocalTime
import java.time.DayOfWeek
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private class Shot(
    val name: String,
    /** Words that prove the data arrived. */
    vararg val expect: String,
    val dark: Boolean = false,
    val fontScale: Float = 1f,
    val absent: String? = null,
    val content: @Composable () -> Unit,
)

/**
 * Draws every screen with sample data, checks the words on it and saves a picture to build/screens.
 * One activity shows them all, because Compose's main dispatcher does not survive from one
 * Robolectric test to the next and later screens would never get past their first frame.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h840dp-xhdpi")
class ScreensTest {
    private val blank = UserProfile()
    private val athlete = UserProfile(birthYear = 1990, maxHr = 190)
    private val limits = HeartZones(listOf(93, 112, 130, 149, 167), 186, true)
    private val run = LoggedWorkout(demoNow - 1_421_000, null, "Running", id = 1)
    private val slept = checkNotNull(correctedNight(demoToday, LocalTime.of(23, 0), LocalTime.of(7, 0), demoNow, demoZone))
    private val shots = listOf(
        Shot("today", "Silent wake alarm", "You slept 7h 12m and worked out.", "71", "73 bpm|68 bpm|67 bpm|69 bpm|66 bpm|70 bpm") { Demo() },
        Shot("home-year", "Low energy after a short night", "Resting pulse", "60", "7h 06m", "10.0", "Wed 18 Mar") { Demo(Opening(Tab.HOME), DemoDay.YEAR, profile = athlete, assistant = DemoAssistant(true, earlier = demoOldChat), insights = DemoInsights()) },
        Shot("home-few", "3 of 7 nights", "Needs your birth year") { Demo(Opening(Tab.HOME), DemoDay.FEW, profile = blank, assistant = DemoAssistant(true)) },
        Shot("home-dark", "You slept 7h 06m and worked out.", dark = true) { Demo(Opening(Tab.HOME), DemoDay.YEAR, profile = athlete, assistant = DemoAssistant(true, earlier = demoOldChat)) },
        Shot("home-large", "60", fontScale = 1.5f) { Demo(Opening(Tab.HOME), DemoDay.YEAR, profile = athlete, assistant = DemoAssistant(true, earlier = demoOldChat)) },
        Shot("home-part", "Sleep, part", "Part of last night is missing.") { Demo(Opening(Tab.HOME), DemoDay.PATCHY_NIGHT, assistant = DemoAssistant(true, earlier = demoOldChat)) },
        Shot("home-first", "Your band is recording.") { Demo(Opening(Tab.HOME), DemoDay.FIRST, profile = blank, assistant = DemoAssistant()) },
        Shot("home-lost", "Lost the band at 17:35. Trying again.") { Demo(Opening(Tab.HOME), state = BandState.Reconnecting(demoNow - 5 * MINUTE), assistant = DemoAssistant(true, earlier = demoChat)) },
        Shot("today-dark", "71", dark = true) { Demo() },
        Shot("today-large", "71", fontScale = 1.5f) { Demo() },
        Shot("today-patchy", "Part of last night is missing.", "0 of 7 nights|Not measured") { Demo(day = DemoDay.PATCHY_NIGHT) },
        Shot("today-first", "Your band is recording.", "Needs your birth year") { Demo(day = DemoDay.FIRST, profile = blank) },
        Shot("today-lost", "Lost the band at 17:35. Trying again.") { Demo(state = BandState.Reconnecting(demoNow - 5 * MINUTE)) },
        Shot("live", "beats per minute now", "06:00", "Lowest", "Earlier days", "Tue 17 Mar") { Demo(Opening(live = true)) },
        Shot("live-few", "06:00", "Mon 16 Mar") { Demo(Opening(live = true), DemoDay.FEW, profile = blank) },
        Shot("live-first", "Each day is kept here from now on. Nothing is deleted unless you do it.") { Demo(Opening(live = true), DemoDay.FIRST, profile = blank) },
        Shot("live-large", "Highest", fontScale = 1.5f, dark = true) { Demo(Opening(live = true)) },
        Shot("sleep", "Last night", "Asleep", "18 min") { Demo(Opening(Tab.SLEEP)) },
        Shot("sleep-patchy", "asleep in the part that was recorded") { Demo(Opening(Tab.SLEEP), DemoDay.PATCHY_NIGHT) },
        Shot("sleep-unread", "7h 30m", "from falling asleep to waking up", "No sleep score, because too little of this night could be read.") { Demo(Opening(Tab.SLEEP), DemoDay.UNREAD_NIGHT) },
        Shot("today-unread", "Your night lasted 7h 30m. You worked out.", "Whole night") { Demo(day = DemoDay.UNREAD_NIGHT) },
        Shot("sleep-nap", "Times found automatically", "Edit times", "Likely nap", "12:40 to 13:35", "55 min") { Demo(Opening(Tab.SLEEP), nap = true) },
        Shot("sleep-corrected", "Corrected by you", "8h 00m", "Your times are saved. The night gets a score if enough heart rate was recorded in this time.", absent = "These times are right") { Demo(Opening(Tab.SLEEP), corrections = DemoCorrections(slept)) },
        Shot("sleep-no-edit", "Last night", absent = "Edit times") { Demo(Opening(Tab.SLEEP), corrections = null) },
        Shot("sleep-no-confirm", "Last night", absent = "These times are right") { Demo(Opening(Tab.SLEEP), measurements = null) },
        Shot("sleep-edit", "Correct this night", "23:00", "07:00", "Use the automatic times") { Sheet { EditSleepSheet(demoToday, SleepSession(slept.startMs, slept.endMs, confidence = 1.0), true, demoNow, demoZone, {}, {}, {}) } },
        Shot("sleep-first", "No night recorded", "Add this night") { Demo(Opening(Tab.SLEEP), DemoDay.FIRST) },
        Shot("strain", "9.4", "Morning workout") { Demo(Opening(Tab.STRAIN)) },
        Shot("strain-first", "Not measured", "Add it") { Demo(Opening(Tab.STRAIN), DemoDay.FIRST, profile = blank) },
        Shot("trends", "asleep per night, on average", "Today") { Demo(Opening(page = Page.TRENDS)) },
        Shot("trends-first", "Not enough days yet") { Demo(Opening(page = Page.TRENDS), DemoDay.FIRST) },
        Shot("setup", "Turn on Bluetooth") { Demo(state = BandState.Blocked(BlockReason.BLUETOOTH_OFF)) },
        Shot("alarm", "Set for tomorrow at 07:00", "Test buzz", "Exact time") { Demo(Opening(alarm = true)) },
        Shot("alarm-unpaired", "Set for tomorrow at 07:00. The band is not paired with this phone, so only the phone would ring.", "Pair the band") {
            Demo(Opening(alarm = true), haptics = DemoHaptics(access = HapticsAccess.NOT_PAIRED))
        },
        Shot("alarm-large", "Off", fontScale = 1.5f) { Demo(Opening(alarm = true), haptics = DemoHaptics(alarm = null)) },
        Shot("alarm-silent", "Turn on notifications", "Set for tomorrow at 07:00. The band is not connected right now, so nothing would wake you.") {
            Demo(Opening(alarm = true), haptics = DemoHaptics(access = HapticsAccess.NOT_CONNECTED), canRing = false)
        },
        Shot("alarm-ringing", "Time to wake up", "Stop") { Demo(haptics = DemoHaptics(state = AlarmState.GoingOff(demoNow, false))) },
        Shot("today-no-alarm", "71", absent = "Silent wake alarm") { Demo(haptics = null) },
        Shot("journal", "How are you right now?") { Sheet { JournalSheet({}, {}, { demoNow }) {} } },
        Shot("health", "Everything is in your usual range.", "In your usual range of 52 to 57.") { Demo(Opening(page = Page.HEALTH)) },
        Shot("health-unusual", "2 of 3 are outside your usual range.", "Last night looks different from usual", "5 above your usual range of 52 to 57.") { Demo(Opening(page = Page.HEALTH), oddNight = true) },
        Shot("health-first", "Nothing was measured last night.", "Not measured, because no night was recorded.", dark = true) { Demo(Opening(page = Page.HEALTH), DemoDay.FIRST) },
        Shot("strain-logged", "Strength", "24 min, logged by you", "Strain is not worked out yet.", "Start a workout", "42 min, found automatically") { Demo(Opening(Tab.STRAIN), log = DemoLog(LoggedWorkout(demoNow - 34 * MINUTE, demoNow - 10 * MINUTE, "Strength", id = 1))) },
        Shot("strain-no-log", "Morning workout", absent = "Start a workout") { Demo(Opening(Tab.STRAIN), log = null) },
        Shot("workout-start", "What are you doing?", "Start") { Sheet { StartWorkoutSheet(false, {}) {} } },
        Shot("workout-running", "23:41", "68 bpm|67 bpm|Below zone 1") { Demo(Opening(page = Page.RUNNING), log = DemoLog(run)) },
        Shot("workout-hard", "23:41", "148", "Zone 3, moderate") { BandTheme { RunningScreen(run, { demoNow }, 148, limits, null, {}, {}, {}) } },
        Shot("workout-lost", "Zones need your birth year or your highest heart rate.", "Forgot to stop it? Finish it and set when it really ended.", fontScale = 1.5f) { BandTheme { RunningScreen(run.copy(startMs = demoNow - 5 * 60 * MINUTE, type = "Strength"), { demoNow }, null, null, "Looking for your band", {}, {}, {}) } },
        Shot("today-running", "Going on now. Tap to see or finish it.", "24 min") { Demo(log = DemoLog(run)) },
        Shot("today-forgotten", "Still running. Forgot to stop it?", "Set when it ended") { Demo(log = DemoLog(run.copy(startMs = demoNow - 50 * 60 * MINUTE))) },
        Shot("workout-edit", "Edit workout", "Delete workout") { Sheet { EditWorkoutSheet(null, demoNow - 5 * 60 * MINUTE, demoNow - 4 * 60 * MINUTE, demoNow, demoZone, {}, { _, _, _ -> }, {}) } },
        Shot("backup", "Last copy 12 days ago, 6 Mar 2026", "Save a copy") { Demo(Opening(page = Page.BACKUP), backups = DemoBackups(demoNow - 12 * 24 * 60 * MINUTE)) },
        Shot("backup-first", "No copy made yet", "Saving a copy", dark = true) { BandTheme { BackupScreen(null, "Saving a copy", restoreText(RestoreResult.NOT_A_BACKUP), null, demoNow, demoZone, {}, {}, {}, {}, {}) } },
        Shot("today-insight", "Worth knowing", "Only a hint", "Sleep 5h 50m, usually 7h 03m") { Demo(insights = DemoInsights()) },
        Shot("insight", "Only a hint", "Based on", "Try going to bed a little earlier tonight.") { Sheet { InsightCard(demoInsight, Modifier.padding(20.dp)) } },
        Shot("today-year", "Sleep tonight", "8h 37m", "Stress today", "Going down", "Your week") { Demo(day = DemoDay.YEAR, profile = athlete) },
        Shot("today-few", "3 of 7 nights so far", "3 of 7 nights", "Add it", "See your usual range") { Demo(day = DemoDay.FEW, profile = blank) },
        Shot("today-news", "33 new things", "Recovery", "Strain") { Demo(Opening(news = true)) },
        Shot("tonight-one-night", "At least 8h 00m", "is what you need tonight. Sleep you still owe is not in here yet, because that takes two recorded nights in a row. Strain is not in here. It needs your birth year or highest heart rate.", "Needs two nights in a row", "Needs your birth year") { BandTheme { SleepNeedScreen(SleepNeed(480, null, null, 0), null, false, false, demoNow, demoZone, false, {}, {}, {}) } },
        Shot("health-tab-year", "Health monitor", "Stress through the day", "Over time") { Demo(Opening(Tab.HEALTH), DemoDay.YEAR, profile = athlete) },
        Shot("health-tab-few", "Usual range: 3 of 7 nights", "3 of 7 nights so far") { Demo(Opening(Tab.HEALTH), DemoDay.FEW, profile = blank) },
        Shot("health-tab-first", "Nothing was measured last night.", dark = true) { Demo(Opening(Tab.HEALTH), DemoDay.FIRST, profile = blank) },
        Shot("health-few", "Still learning what is usual for you.") { Demo(Opening(page = Page.HEALTH), DemoDay.FEW, profile = blank) },
        Shot("stress-year", "Time at each level", "Asleep", "Moving or exercising", "Open breathing") { Demo(Opening(page = Page.STRESS), DemoDay.YEAR, profile = athlete) },
        Shot("stress-few", "Stress starts after 7 nights") { Demo(Opening(page = Page.STRESS), DemoDay.FEW, profile = blank) },
        Shot("fitness-year", "Your resting heart rate is going down.", "44 to 63") { Demo(Opening(page = Page.FITNESS), DemoDay.YEAR, profile = athlete) },
        Shot("fitness-few", "Fitness starts after 7 nights", "Add it") { Demo(Opening(page = Page.FITNESS), DemoDay.FEW, profile = blank) },
        Shot("report-year", "11 Mar to 17 Mar", "How regular you sleep", "3 workouts. The week before had 2.", "Weekdays, 20 nights", "At weekends you sleep about 1h 27m later.") { Demo(Opening(page = Page.REPORT), DemoDay.YEAR, profile = athlete) },
        Shot("report-few", "Not enough days to compare with the week before.", "This needs a few more recorded nights.", "Comparing weekdays with weekends needs 5 weekday and 3 weekend nights.") { Demo(Opening(page = Page.REPORT), DemoDay.FEW, profile = blank) },
        Shot("report-first", "Nothing measured in these 7 days.") { Demo(Opening(page = Page.REPORT), DemoDay.FIRST, profile = blank) },
        Shot("tonight-year", "8h 37m", "In bed by 22:05", "Change the alarm") { Demo(Opening(page = Page.SLEEP_NEED), DemoDay.YEAR, profile = athlete) },
        Shot("tonight-few", "At least 8h 25m", "Set an alarm", "Set your own", "Needs your birth year") { Demo(Opening(page = Page.SLEEP_NEED), DemoDay.FEW, profile = blank, haptics = DemoHaptics(alarm = null)) },
        Shot("breathing", "Breathe slowly", "Start") { Demo(Opening(page = Page.BREATHING)) },
        Shot("trends-year", "Today", "90 days") { Demo(Opening(page = Page.TRENDS), DemoDay.YEAR) },
        Shot("sleep-few", "Sleep tonight", "Naps") { Demo(Opening(Tab.SLEEP), DemoDay.FEW, profile = blank) },
        Shot("strain-few", "Time in zones today", "No workouts yet") { Demo(Opening(Tab.STRAIN), DemoDay.FEW, profile = blank) },
        Shot("tiles-large", "Going down", fontScale = 1.5f) { Demo(Opening(Tab.HEALTH), DemoDay.YEAR, profile = athlete) },
        Shot("today-full", "Steps", "So far, from your phone", "Strength log") { full(Opening()) },
        Shot("steps-full", "steps so far today, counted by your phone", "Last two weeks", "Not measured") { full(Opening(page = Page.STEPS)) },
        Shot("steps-ask", "Your phone can count your steps.", "Allow steps") { Demo(Opening(page = Page.STEPS), DemoDay.FEW, profile = blank) },
        Shot("steps-few", "An average appears after three full days.") { Demo(Opening(page = Page.STEPS), DemoDay.FEW, profile = blank, steps = DemoSteps(StepsAccess.ALLOWED), measurements = demoSteps(3)) },
        Shot("steps-none", "Steps are not available on this phone.", absent = "Allow steps") { Demo(Opening(page = Page.STEPS), DemoDay.FEW, profile = blank, steps = DemoSteps(StepsAccess.NOT_AVAILABLE)) },
        Shot("strength-full", "Your bests", "107.5 kg x 6", "8 reps, body weight") { full(Opening(page = Page.STRENGTH)) },
        Shot("strength-few", "Write down what you lift.", "Start lifting", "Appears with your first set.") { Demo(Opening(page = Page.STRENGTH), DemoDay.FEW, profile = blank) },
        Shot("import-first", "See your Whoop days in this app.", "Choose the files") { Demo(Opening(page = Page.IMPORT), DemoDay.FEW, profile = blank) },
        Shot("import-done", "190 days from Whoop.", "Remove the Whoop history") { full(Opening(page = Page.IMPORT)) },
        Shot("report-imported-none", "Not enough days to compare with the week before.", absent = "From Whoop") { Demo(Opening(page = Page.REPORT), DemoDay.FEW, profile = blank, imports = DemoImports(demoImport)) },
        Shot("health-tab-full", "Whoop history", "190 days") { full(Opening(Tab.HEALTH)) },
        Shot("strain-full", "Strength log", "Steps") { full(Opening(Tab.STRAIN)) },
        Shot("set-form", "Weight in kg", "Reps", "Last time: 107.5 kg x 6, on 17 Mar.") { Sheet { SetForm(SetDraft(1, demoNow), demoLifts().all.value.filter { it.exercise == "Squat" }, WeightUnit.KG, demoZone, {}, {}, {}, {}) } },
        Shot("set-form-first", "Leave empty for body weight", "Save set", dark = true, absent = "Delete this set") { Sheet { SetForm(SetDraft(1, demoNow), emptyList(), WeightUnit.LB, demoZone, {}, {}, {}, {}) } },
        Shot("strain-target", "Aim for 10.5 to 13.8 today. An estimate from your last 28 days and this morning's recovery.", "Training load", "18% more") { Demo(Opening(Tab.STRAIN), DemoDay.YEAR, profile = athlete) },
        Shot("load-year", "18% more than usual.", "Roughly 14 hours until strain is back to your usual level.") { Demo(Opening(page = Page.LOAD), DemoDay.YEAR, profile = athlete) },
        Shot("load-few", "Training load starts after 20 days", "Add it", "Not known yet.") { Demo(Opening(page = Page.LOAD), DemoDay.FEW, profile = blank) },
        Shot("energy-year", "Low right now.|Medium right now.|High right now.", "How it works") { Demo(Opening(page = Page.ENERGY), DemoDay.YEAR, profile = athlete) },
        Shot("energy-few", "Energy starts from your recovery.", "Add it") { Demo(Opening(page = Page.ENERGY), DemoDay.FEW, profile = blank) },
        Shot("energy-old", "High at 14:00.", "Nothing recorded since then. Highest around 07:00.") {
            BandTheme(dark = false) { EnergyScreen(energyDay(14), "", true, demoNow, demoZone, {}, {}) }
        },
        Shot("load-gap", "Nothing to compare right now.", "Your last 28 days have enough strain, but this also needs 5 of the last 7 days.") {
            BandTheme(dark = false) { LoadScreen(TrainingLoad(null, null, 22, 20), listOf(DailyMetrics(demoToday.minusDays(9), strain = 9.0, coverage = 0.9)), demoToday, true, {}, {}) }
        },
        Shot("timeline", "Asleep", "Morning workout", "Caffeine", "Not recorded") { full(Opening(page = Page.TIMELINE)) },
        Shot("timeline-first", "Nights, workouts and what you write in your journal show up here in order.") { Demo(Opening(page = Page.TIMELINE), DemoDay.FIRST, profile = blank) },
        Shot("plans-year", "Goals this week", "No phone in bed", "Read before sleep", "Start resting today") { planned(Opening(page = Page.PLAN)) },
        Shot("plans-few", "What do you want to do more often?", "Add a goal", "Add a habit") { Demo(Opening(page = Page.PLAN), DemoDay.FEW, profile = blank) },
        Shot("plans-rest", "You are resting.", "Today is the last day") { planned(Opening(page = Page.PLAN), RestPeriod(demoToday.minusDays(2), null, id = 30)) },
        Shot("strain-rest", "You are resting, so there is no strain to aim for.") { planned(Opening(Tab.STRAIN), RestPeriod(demoToday.minusDays(2), null, id = 30)) },
        Shot("today-plans", "Goals and habits", "Water", "Weight", "Recorded in a row", "Choose tiles") { planned(Opening()) },
        Shot("reminders", "Only the ones you want.", "Morning report", "Heart rate alerts") { Demo(Opening(page = Page.REMINDERS), reminders = DemoReminders(ReminderSettings(on = ReminderKind.entries.toSet()))) },
        Shot("reminders-blocked", "Android doesn't let this app notify you yet.", "Allow notifications") { Demo(Opening(page = Page.REMINDERS), DemoDay.FEW, profile = blank, reminders = DemoReminders(allowed = false)) },
        Shot("tiles", "Pick what \"All of today\" shows.", "Add the widget") { Demo(Opening(page = Page.TILES)) },
        Shot("tiles-no-offer", "On your home screen", absent = "Add the widget") { Demo(Opening(page = Page.TILES), widget = DemoWidget(false)) },
        Shot("water-year", "logged today", "Glass, 250 ml", "Last two weeks") { planned(Opening(page = Page.WATER)) },
        Shot("water-few", "Nothing logged today.", "Nothing logged yet.") { Demo(Opening(page = Page.WATER), DemoDay.FEW, profile = blank) },
        Shot("weight-year", "Entries", "Add your weight") { planned(Opening(page = Page.WEIGHT)) },
        Shot("weight-few", "Log your weight now and then.") { Demo(Opening(page = Page.WEIGHT), DemoDay.FEW, profile = blank) },
        Shot("route-card", "Route", "5.42 km, 7:03 per km|5.42 km, 7:02 per km") { outside(Opening(Tab.STRAIN)) },
        Shot("route", "5.42 km", "The signal was lost for 2 min. The distance leaves that part out.", "Each kilometre", "Last 420 m") { BandTheme { RouteScreen(RouteOf(demoToday.time(7, 40), demoToday.time(8, 22), "Running"), RouteData(demoRoute, DemoEngine().routeSummary(demoRoute, emptyList())), demoZone, {}, {}) } },
        Shot("route-few", "Too few positions to measure it.", dark = true) { BandTheme { RouteScreen(RouteOf(demoToday.time(7, 40), demoToday.time(8, 22), "Running"), RouteData(demoRoute.take(4), null), demoZone, {}, {}) } },
        Shot("workout-start-route", "Record the route", "Start") { Sheet { StartWorkoutSheet(true, {}, { RouteSwitch(RouteAccess.NEEDS_PERMISSION, false) {} }) {} } },
        Shot("workout-running-route", "Recording your route.") { Demo(Opening(page = Page.RUNNING), log = DemoLog(run), routes = DemoRoutes(access = RouteAccess.ALLOWED, on = true, recording = true)) },
        Shot("calories-year", "kcal burned, roughly", "At rest", "From activity") { outside(Opening(page = Page.CALORIES)) },
        Shot("calories-few", "Calories need your birth year, sex and weight.", "Add it") { Demo(Opening(page = Page.CALORIES), DemoDay.FEW, profile = blank) },
        Shot("calories-low", "At least", "14h 40m of this day was not recorded, so activity in that time is missing.") {
            BandTheme { CaloriesScreen(DayData(demoToday, true, demoToday.time(0, 0), demoNow, null, emptyList(), emptyList(), emptyList()), com.openband.app.model.DayCalories(1190.0, 60.0, 180 * MINUTE), null, demoToday, {}, {}, {}) }
        },
        Shot("calories-none", "Not enough was measured.") { BandTheme { CaloriesScreen(DayData(demoToday, true, demoToday.time(0, 0), demoNow, null, emptyList(), emptyList(), emptyList()), null, null, demoToday, {}, {}, {}) } },
        Shot("clock-year", "Coffee until 14:30", "Usually asleep", "Plan a trip") { outside(Opening(page = Page.BODY_CLOCK)) },
        Shot("clock-few", "Your body clock shows once there are enough nights.", absent = "Plan a trip") { Demo(Opening(page = Page.BODY_CLOCK), DemoDay.FEW, profile = blank) },
        Shot("phone-year", "Last two weeks", "Dots are nights where it isn't known.") { outside(Opening(page = Page.SCREEN_TIME)) },
        Shot("phone-few", "Not known for last night.", "An average appears after three nights.") { Demo(Opening(page = Page.SCREEN_TIME), DemoDay.FEW, profile = blank) },
        Shot("readings-year", "121/78", "Glucose") { outside(Opening(page = Page.READINGS)) },
        Shot("readings-few", "The band can't measure these.") { Demo(Opening(page = Page.READINGS), DemoDay.FEW, profile = blank) },
        Shot("links", "You choose what is shared.", "This app writes", "This app reads") { Demo(Opening(page = Page.HEALTH_CONNECT), links = DemoLinks(setOf(HealthLink.WRITE_SLEEP, HealthLink.READ_WEIGHT))) },
        Shot("links-none", "Health Connect is not available on this phone.", dark = true, absent = "This app writes") { Demo(Opening(page = Page.HEALTH_CONNECT), links = DemoLinks(available = false)) },
        Shot("export", "Take your data with you.", "17 Feb 2026 to 18 Mar 2026") { Demo(Opening(page = Page.EXPORT)) },
        Shot("timeline-taps", "You tapped your band", "Say what it was") { outside(Opening(page = Page.TIMELINE)) },
        Shot("weight-outside", "Entries") { outside(Opening(page = Page.WEIGHT)) },
        Shot("health-tab-outside", "Health monitor") { outside(Opening(Tab.HEALTH)) },
        Shot("today-outside", "Calories", "Body clock", "Phone before bed") { outside(Opening()) },
        Shot("food-year", "At least", "940", "1 of 3 meals has no calories, so the real sum is higher. Some of it is an estimate.", "Two weeks") { logs(Opening(page = Page.FOOD)) },
        Shot("food-few", "Nothing logged today.", "Tell the assistant", "Type it in yourself", absent = "Two weeks") { Demo(Opening(page = Page.FOOD), DemoDay.FEW, profile = blank) },
        Shot("food-dark", "At least", dark = true, fontScale = 1.5f) { logs(Opening(page = Page.FOOD)) },
        Shot("food-form", "What did you have?", "Oats with berries", "Numbers, if you know them", absent = "Delete this meal") { Sheet { FoodForm(null, demoFood().all.value, demoToday, demoNow, demoZone, {}, {}, {}) } },
        Shot("food-form-past", "Set", "What did you have?") { Sheet { FoodForm(null, emptyList(), demoToday.minusDays(2), demoNow, demoZone, {}, {}, {}) } },
        Shot("food-form-change", "Delete this meal", "These numbers are a guess", dark = true) { Sheet { FoodForm(FoodEntry(demoToday.time(12, 40), "Pizza", FoodNumbers(560.0, from = NumbersFrom.ESTIMATE), 7), emptyList(), demoToday, demoNow, demoZone, {}, {}, {}) } },
        Shot("medicine-year", "1 of 3 answered today.", "Not answered", "When needed", "Your medicines", "No longer taken") { logs(Opening(page = Page.MEDICINE)) },
        Shot("medicine-few", "What do you take, and when?", absent = "At these times") { Demo(Opening(page = Page.MEDICINE), DemoDay.FEW, profile = blank) },
        Shot("medicine-off", "Medicine reminders are off.", "Open reminders", dark = true) { logs(Opening(page = Page.MEDICINE), reminders = DemoReminders(ReminderSettings(on = emptySet()))) },
        Shot("medicine-form", "Add a medicine", "At set times", absent = "Delete it with its answers") { Sheet { MedicineForm(null, { demoNow }, {}, {}, {}) } },
        Shot("medicine-form-change", "08:00", "20:00", "I no longer take it") { Sheet { MedicineForm(demoMedicines().all.value[1], { demoNow }, {}, {}, {}) } },
        Shot("cycle-year", "Day 13", "Next start: likely between 1 Apr and 6 Apr. An estimate from 4 logged cycles.", "Dizzy", "Not for avoiding or planning a pregnancy") { logs(Opening(page = Page.CYCLE)) },
        Shot("cycle-dark", "Day 13", dark = true) { logs(Opening(page = Page.CYCLE)) },
        Shot("cycle-few", "Tap a day to log it.") { Demo(Opening(page = Page.CYCLE), DemoDay.FEW, profile = blank, cycle = DemoCycle(true)) },
        Shot("cycle-off", "Off until you want it.", "Turn it on", absent = "Bleeding") { Demo(Opening(page = Page.CYCLE), DemoDay.FEW, profile = blank) },
        Shot("today-cycle-off", "Recovery", absent = "Cycle log") { logs(Opening(), cycle = demoCycle(false)) },
        Shot("export-cycle", "With your cycle log") { logs(Opening(page = Page.EXPORT)) },
        Shot("export-cycle-off", "Save the tables", absent = "With your cycle log") { logs(Opening(page = Page.EXPORT), cycle = demoCycle(false)) },
        Shot("training-year", "Today: Full body A", "Strength three days a week, week 2 of 8", "This week", "Routines", "No longer used", absent = "Easier day") { logs(Opening(page = Page.TRAINING)) },
        Shot("training-few", "Follow a plan, or save your own routines.", "Start running", "Strength three days a week", "Your own plan") { Demo(Opening(page = Page.TRAINING), DemoDay.FEW, profile = blank) },
        Shot("training-rest", "Your plan is paused while you rest.", "Paused, you are resting", absent = "Easier day") { logs(Opening(page = Page.TRAINING), plans = DemoPlans(demoPlans.copy(rests = listOf(RestPeriod(demoToday.minusDays(1), null, id = 30))))) },
        Shot("training-low", "Your recovery is low today, 21 of 100.", "Make today easier") { BandTheme { TrainingScreen(TrainingData(demoRoutines, demoTraining(true).plan.value), WeightUnit.KG, Plans(), emptySet(), 21.0, false, demoToday, noTraining, {}) } },
        Shot("training-easier", "About 15 min instead of 29, at a pace at which you could talk.", "Skipped", dark = true, absent = "Make today easier") { BandTheme { TrainingScreen(TrainingData(demoRoutines, runningPlan(weekStart(demoToday), setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY)), mapOf(demoToday to PlanChoice.EASIER, demoToday.plusDays(2) to PlanChoice.SKIPPED)), WeightUnit.KG, Plans(), setOf(demoToday.minusDays(2)), 21.0, false, demoToday, noTraining, {}) } },
        Shot("training-over", "The 8 weeks of your plan are over.", "Pick a plan") { BandTheme { TrainingScreen(TrainingData(demoRoutines, runningPlan(weekStart(demoToday).minusWeeks(9), setOf(DayOfWeek.MONDAY))), WeightUnit.KG, Plans(), emptySet(), 21.0, false, demoToday, noTraining, {}) } },
        Shot("training-starter", "Pick three days.|Start this plan", "Week 1 starts on") { Sheet { StarterForm(START_RUNNING, demoToday, {}) { _, _ -> } } },
        Shot("training-own", "Your own plan", "For 8 weeks", "Monday", "Nothing") { Sheet { PlanForm(null, demoRoutines, demoToday, {}, {}) } },
        Shot("routine-form", "Add a routine", "Pick the exercises", absent = "Delete this routine") { Sheet { RoutineForm(null, emptyList(), WeightUnit.KG, { demoNow }, {}, {}, {}) } },
        Shot("routine-form-change", "3 sets", "8 reps", "Stop using it") { Sheet { RoutineForm(demoRoutines[0], emptyList(), WeightUnit.LB, { demoNow }, {}, {}, {}) } },
        Shot("workout-routine", "Full body B", "1 of 3 sets done. 100 kg x 6", "0 of 3 sets done. 6 reps, weight up to you", "Set done") {
            Demo(Opening(page = Page.RUNNING), log = DemoLog(lifting), lifts = DemoStrength(StrengthSet(5, "deadlift", 6, 100.0, demoNow - 4 * MINUTE, 1)), training = demoTraining(started = mapOf(5L to 2L)))
        },
        Shot("today-logs", "Training", "Food", "Medicine", "Cycle log") { logs(Opening()) },
        Shot("health-tab-logs", "Health monitor") { logs(Opening(Tab.HEALTH)) },
        Shot("today-sixth-off", "71", absent = "Food") { Demo(foods = null, medicines = null, cycle = null, training = null) },
        Shot("today-fifth-off", "71", absent = "Export") { Demo(routes = null, links = null, export = null) },
        Shot("today-second-off", "71", absent = "Steps") { Demo(imports = null, lifts = null, steps = null) },
        Shot("today-no-assistant", "71", absent = "Assistant") { Demo(assistant = null) },
        Shot("chat-large", "Tell me everything.", fontScale = 1.5f) { Demo(Opening(Tab.AI)) },
        Shot("chat-no-voice", "Slept around 1, up at 9, tired", absent = "Talk or type") { Demo(Opening(Tab.AI), voice = null) },
        Shot("chat-first", "Tell me everything.", "Turn on AI") { Demo(Opening(Tab.AI)) },
        Shot("chat-first-on", "Or ask.", absent = "Turn on AI", dark = true) { Demo(Opening(Tab.AI), assistant = DemoAssistant(true)) },
        Shot("chat-sends", "Got it", "Message 119") { Demo(Opening(Tab.AI, sendsRead = 0), assistant = DemoAssistant(true, earlier = demoChat)) },
        Shot("chat-sends-large", "Got it", fontScale = 1.5f, dark = true) { Demo(Opening(Tab.AI, sendsRead = 0), assistant = DemoAssistant(true)) },
        Shot("ai-setup-memory", "What it remembers about you", "\"I usually work evenings\"", "You said this on 9 Mar 2026") { Demo(Opening(page = Page.AI_SETUP), assistant = demoMemory()) },
        Shot("ai-setup-memory-off", "\"I usually work evenings\"", "AI is off.") { Demo(Opening(page = Page.AI_SETUP), assistant = demoMemory(false)) },
        Shot("chat-sends-off", "Turn on AI", absent = "Got it") { Demo(Opening(Tab.AI, sendsRead = 0)) },
        Shot("ai-setup", "AI is off.", "Your OpenRouter key", "Turn on", absent = "What it remembers about you") { Demo(Opening(page = Page.AI_SETUP)) },
        Shot("ai-setup-on", "AI is on.", "Turn off", "Nothing yet. When you mention something lasting, like your routine or a goal, it is kept here.", absent = "Your OpenRouter key") { Demo(Opening(page = Page.AI_SETUP), assistant = DemoAssistant(true)) },
        Shot("profile-updates", "App updates", "Version 0.4.0 is ready") { Sheet { ProfileSheet(UserProfile(birthYear = 1990), 2026, true, {}, {}, {}, {}, "Version 0.4.0 is ready") } },
        Shot("profile", "About you", absent = "App updates") { Sheet { ProfileSheet(UserProfile(birthYear = 1990), 2026, true, {}, {}, {}, {}) } },
    )

    @Composable
    private fun planned(opening: Opening, rest: RestPeriod? = null) =
        Demo(opening, DemoDay.YEAR, profile = athlete, plans = DemoPlans(demoPlans.copy(rests = demoPlans.rests + listOfNotNull(rest))), measurements = demoBody().apply { all.value += demoSteps(31).all.value }, steps = DemoSteps(StepsAccess.ALLOWED))

    /** Two weeks of this app's own days, an export from before, ten weeks of lifting and a month of steps. */
    @Composable private fun full(opening: Opening) =
        Demo(opening, imports = DemoImports(demoImport), lifts = demoLifts(), steps = DemoSteps(StepsAccess.ALLOWED), measurements = demoSteps(31), log = DemoLog(LoggedWorkout(demoToday.time(12, 0), demoToday.time(12, 50), STRENGTH, id = 119)))

    private val lifting = LoggedWorkout(demoNow - 10 * MINUTE, null, STRENGTH, id = 5)
    private val noTraining = TrainingActions({}, {}, { _, _ -> }, {}, {}, {})

    @Composable
    private fun logs(opening: Opening, cycle: DemoCycle = demoCycle(), plans: DemoPlans = DemoPlans(), reminders: DemoReminders = DemoReminders()) =
        Demo(opening, DemoDay.YEAR, profile = athlete, foods = demoFood(), medicines = demoMedicines(), cycle = cycle, training = demoTraining(), plans = plans, reminders = reminders)

    @Composable
    private fun outside(opening: Opening) =
        Demo(opening, DemoDay.YEAR, profile = athlete.copy(sex = com.openband.app.model.Sex.FEMALE), measurements = demoOutside(), routes = DemoRoutes(demoRoute, RouteAccess.ALLOWED, true), links = DemoLinks(setOf(HealthLink.READ_WEIGHT, HealthLink.READ_BLOOD_PRESSURE)))

    @Composable private fun Sheet(content: @Composable () -> Unit) =
        BandTheme { Surface(Modifier.fillMaxSize(), color = LocalPalette.current.surface, content = content) }

    @Test fun `every screen draws its data`() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java)
        val activity = controller.get().apply { setTheme(android.R.style.Theme_Material_NoActionBar) }
        controller.setup()
        ScreenMemory(activity).marksFrom(0)
        var current by mutableStateOf(shots.first())
        activity.setContent {
            key(current) {
                val base = LocalConfiguration.current
                val config = Configuration(base).apply {
                    val night = if (current.dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
                    uiMode = uiMode and Configuration.UI_MODE_NIGHT_MASK.inv() or night
                }
                val density = Density(LocalDensity.current.density, current.fontScale)
                CompositionLocalProvider(LocalConfiguration provides config, LocalDensity provides density, content = current.content)
            }
        }
        val folder = File("build/screens").apply { mkdirs() }
        val only = System.getenv("SHOTS")?.split(",")
        val failures = shots.filter { only == null || it.name in only }.flatMap { shot ->
            current = shot
            val view = activity.window.decorView
            settle { words(view).let { words -> shot.expect.all { wanted -> wanted.split("|").any { it in words } } } }
            val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(picture))
            folder.resolve("${shot.name}.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val words = words(view)
            assertTrue("${shot.name} shows ${shot.absent}", shot.absent == null || shot.absent !in words)
            shot.expect.filter { wanted -> wanted.split("|").none { it in words } }.map { "${shot.name} lacks \"$it\", has $words" }
        }
        if (only != null) {
            current = Shot("index") { logs(Opening(Tab.AI, sheet = Sheet.ADD)) }
            settle()
            val sheet = window(MORE)
            shoot(sheet, "index")
            scrollers(sheet).maxBy { it.size.height }.config[SemanticsActions.ScrollBy].action!!(0f, 1400f)
            shoot(sheet, "index-2")
            assertTrue(failures.joinToString("\n"), failures.isEmpty())
            return
        }
        tapThroughAlarm(activity) { current = it }
        tapUpdates(activity) { current = it }
        tapWorkouts(activity) { current = it }
        tapForgotten(activity) { current = it }
        tapSleep(activity) { current = it }
        tapConfirm(activity) { current = it }
        correctConfirmed(activity) { current = it }
        talk(activity) { current = it }
        tell(activity) { current = it }
        setUp(activity) { current = it }
        sideBySide(activity) { current = it }
        earlierDays(activity) { current = it }
        touch(activity) { current = it }
        longTalk(activity) { current = it }
        oldTalk(activity) { current = it }
        speak(activity) { current = it }
        record(activity) { current = it }
        tapHealth(activity) { current = it }
        tapAdd(activity) { current = it }
        closeNews(activity) { current = it }
        readSends(activity) { current = it }
        forget(activity) { current = it }
        ends(activity) { current = it }
        compare(activity) { current = it }
        bringIn(activity) { current = it }
        plan(activity) { current = it }
        drink(activity) { current = it }
        goThere(activity) { current = it }
        outdoors(activity) { current = it }
        logsAndPlans(activity) { current = it }
        lift(activity) { current = it }
        allowSteps(activity) { current = it }
        tapBackup(activity) { current = it }
        controller.pause().stop().destroy()
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    /** Taps for real: a double tap must buzz once, and a refused alarm must not look saved. */
    private fun tapThroughAlarm(activity: ComponentActivity, show: (Shot) -> Unit) {
        val haptics = DemoHaptics()
        show(Shot("tap") { Demo(Opening(alarm = true), haptics = haptics) })
        settle()
        repeat(2) { tap(activity, "Test buzz") }
        settle { "Your band says it buzzed." in words(activity.window.decorView) }
        assertEquals(1, haptics.buzzes)
        assertTrue("Your band says it buzzed." in words(activity.window.decorView))
        tap(activity, "Exact time")
        settle()
        assertEquals(0, haptics.alarm.value?.windowMin)

        val off = DemoBand(BandState.Connected("Demo", 64, true))
        show(Shot("off") { OpenBandApp(off, DemoStore(), DemoEngine(), {}, {}, haptics, { true }, {}, null, {}, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, {}, null, null, null, null, null, null, null, null, Opening(alarm = true), demoZone, { demoNow }) })
        settle()
        off.state.value = BandState.Idle
        settle { "Start recording" in words(activity.window.decorView) }
        tap(activity, "Start recording")
        assertEquals(1, off.starts)

        val refusing = DemoHaptics(alarm = null, exactAllowed = false)
        show(Shot("refused") { Demo(Opening(alarm = true), haptics = refusing) })
        settle()
        tap(activity, "Up to 15 min")
        settle()
        assertNull(refusing.alarm.value)
        assertTrue(words(activity.window.decorView).any { it.startsWith("Not saved.") })

        val ringing = DemoHaptics(state = AlarmState.GoingOff(demoNow, true))
        show(Shot("ringing") { Demo(haptics = ringing) })
        settle()
        tap(activity, "Stop")
        settle()
        assertEquals(AlarmState.Off, ringing.alarmState.value)
    }

    /** Opens the real sheet, which lives in a window of its own. */
    private fun tapUpdates(activity: ComponentActivity, show: (Shot) -> Unit) {
        var opened = 0
        show(Shot("updates") { OpenBandApp(DemoBand(BandState.Connected("Demo", 64, true)), DemoStore(), DemoEngine(), {}, {}, null, { true }, {}, "Version 0.4.0 is ready", { opened++ }, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, {}, null, null, null, null, null, null, null, null, Opening(sheet = Sheet.PROFILE), demoZone, { demoNow }) })
        fun sheet() = WindowInspector.getGlobalWindowViews().firstOrNull { "App updates" in words(it) }
        settle { sheet() != null }
        tap(checkNotNull(sheet()) { "The sheet has no way in to updates" }, "App updates")
        settle { sheet() == null }
        assertEquals(1, opened)
        assertNull("The sheet closes", sheet())
    }

    /** The window that shows [label], which is not the activity's own for a sheet or a dialog. */
    /** Opens a page from the "+". */
    private fun menu(view: View, label: String) {
        tap(view, MORE)
        settle()
        tap(window(MORE), label)
    }

    private fun window(label: String): View {
        fun find() = WindowInspector.getGlobalWindowViews().lastOrNull { label in words(it) }
        settle { find() != null }
        return checkNotNull(find()) { "Nothing shows $label" }
    }

    private fun tapWorkouts(activity: ComponentActivity, show: (Shot) -> Unit) {
        val log = DemoLog()
        show(Shot("log") { Demo(Opening(Tab.STRAIN), log = log) })
        tap(window("Start a workout"), "Start a workout")
        tap(window("Cycling"), "Cycling")
        tap(window("Start"), "Start")
        settle { log.all.value.isNotEmpty() }
        assertEquals(listOf(LoggedWorkout(demoNow, null, "Cycling", id = 1)), log.all.value)
        tap(window("Finish"), "Finish")
        settle { log.all.value.single().endMs != null }
        assertEquals(demoNow, log.all.value.single().endMs)

        val other = DemoLog()
        show(Shot("delete") { Demo(Opening(Tab.STRAIN), log = other) })
        tap(window("Morning workout"), "Edit")
        tap(window("Delete workout"), "Delete workout")
        tap(window("Keep it"), "Delete workout")
        settle { other.all.value.isNotEmpty() }
        assertTrue(other.all.value.single().dismissed)
        settle { "Morning workout" !in words(activity.window.decorView) }
        assertTrue("Morning workout" !in words(activity.window.decorView))
        tap(window("Undo"), "Undo")
        settle { "Morning workout" in words(activity.window.decorView) }
        assertEquals(emptyList<LoggedWorkout>(), other.all.value)
    }

    /** Saying when it ended must save that and nothing about the days since. */
    private fun tapForgotten(activity: ComponentActivity, show: (Shot) -> Unit) {
        val start = demoNow - 50 * 60 * MINUTE
        val log = DemoLog(run.copy(startMs = start))
        show(Shot("forgotten") { Demo(log = log) })
        tap(window("Set when it ended"), "Set when it ended")
        val sheet = window("Edit workout")
        assertNull("Not finished before the person says so", log.all.value.single().endMs)
        assertTrue("This was left running for 50h 00m. Set when it really ended." in words(sheet))
        tap(sheet, "Delete workout")
        tap(window("Keep it"), "Delete workout")
        settle { log.all.value.isEmpty() }
        assertEquals(emptyList<LoggedWorkout>(), log.all.value)
    }

    /** A missed night starts without times, and a corrected one can go back. */
    private fun tapSleep(activity: ComponentActivity, show: (Shot) -> Unit) {
        val none = DemoCorrections()
        show(Shot("add") { Demo(Opening(Tab.SLEEP), DemoDay.FIRST, corrections = none) })
        tap(window("Add this night"), "Add this night")
        assertTrue("Set both times." in words(window("Fell asleep")))
        tap(window("Fell asleep"), "Fell asleep")
        tap(window("Use this time"), "Use this time")
        settle { "23:00" in words(window("Woke up")) }
        tap(window("Woke up"), "Woke up")
        tap(window("Use this time"), "Use this time")
        settle { "07:00" in words(window("Woke up")) }
        tap(window("Save"), "Save")
        settle { none.all.value.isNotEmpty() }
        assertEquals(listOf(slept), none.all.value)
        settle { "Corrected by you" in words(activity.window.decorView) }
        assertTrue("8h 00m" in words(activity.window.decorView))

        tap(window("Edit times"), "Edit times")
        tap(window("Use the automatic times"), "Use the automatic times")
        settle { none.all.value.isEmpty() }
        assertEquals(emptyList<SleepCorrection>(), none.all.value)
        tap(window("Undo"), "Undo")
        settle { none.all.value.isNotEmpty() }
        assertEquals(listOf(slept), none.all.value)
    }

    /** One tap says the times are right, and one takes it back. */
    private fun tapConfirm(activity: ComponentActivity, show: (Shot) -> Unit) {
        val said = DemoMeasurements()
        show(Shot("confirm") { Demo(Opening(Tab.SLEEP), measurements = said) })
        tap(window("These times are right"), "These times are right")
        settle { "You said these times are right" in words(activity.window.decorView) }
        assertTrue(said.all.value.single().value > 0)
        tap(window("Take that back"), "Take that back")
        settle { "These times are right" in words(activity.window.decorView) }
        assertEquals(0.0, said.all.value.single().value, 0.0)
    }

    /** Accuracy checks count confirmed nights, so one that is corrected afterwards must not stay confirmed. */
    private fun correctConfirmed(activity: ComponentActivity, show: (Shot) -> Unit) {
        val said = DemoMeasurements()
        val corrections = DemoCorrections()
        show(Shot("correct-confirmed") { Demo(Opening(Tab.SLEEP), measurements = said, corrections = corrections) })
        tap(window("These times are right"), "These times are right")
        window("You said these times are right")
        val yes = said.all.value.single()
        assertTrue(yes.value > 0)
        tap(window("Edit times"), "Edit times")
        tap(window("Woke up"), "Woke up")
        tap(window("Use this time"), "5 o'clock")
        settle()
        tap(window("Use this time"), "Use this time")
        settle { "05:08" in words(window("Woke up")) }
        tap(window("Save"), "Save")
        settle { corrections.all.value.isNotEmpty() && said.all.value.single().value == 0.0 }
        assertEquals(demoToday.atTime(5, 8).atZone(demoZone).toInstant().toEpochMilli(), corrections.all.value.single().endMs)
        assertEquals(yes.copy(value = 0.0), said.all.value.single())
    }

    private fun shoot(activity: ComponentActivity, name: String) = shoot(activity.window.decorView, name)

    private fun shoot(view: View, name: String) {
        val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        // Here a list is laid out only when drawn, and it scrolls after that.
        view.draw(Canvas(picture))
        settle()
        view.draw(Canvas(picture))
        File("build/screens/$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Like [settle], for a list, which is laid out only when drawn here. */
    private fun follow(view: View, done: () -> Boolean = { true }) {
        val canvas = Canvas(Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888))
        repeat(5) {
            repeat(2) { settle(); view.draw(canvas) }
            if (done()) return
        }
    }

    /** Nothing can be saved while a question is open, a card that was left out stays out, and a save can be taken back. */
    private fun talk(activity: ComponentActivity, show: (Shot) -> Unit) {
        val question = AssistantReply("How was your energy, from 1 (very low) to 5 (very high)?", true, listOf("1", "2", "3", "4", "5", "Leave it out"), demoDrafts.take(1))
        val ready = AssistantReply("This is what I understood. Save it?", drafts = demoDrafts, evidence = listOf("Sleep 5h 50m, usually 7h 03m"), problem = AssistantProblem.OFFLINE)
        val assistant = DemoAssistant(true, question, ready)
        show(Shot("talk") { Demo(Opening(Tab.AI), assistant = assistant) })
        val view = activity.window.decorView
        tap(window("How did I sleep this week?"), "How did I sleep this week?")
        follow(view) { "Understood so far" in words(view) }
        shoot(activity, "chat-asking")
        assertTrue("01:00 to 09:00" in words(view))
        assertTrue(words(view).none { it.startsWith("Save") })
        tap(window("2"), "2")
        follow(view) { "Save all 4" in words(view) }
        shoot(activity, "chat-drafts")
        assertEquals(listOf("How did I sleep this week?", "2"), assistant.sent)
        assertTrue("Understood so far" !in words(view))
        tap(view, "Leave out Energy, 2 of 5")
        follow(view) { "Save all 3" in words(view) }
        assistant.failing = true
        tap(view, "Save all 3")
        follow(view) { "This could not be saved. Nothing was stored." in words(view) }
        assertTrue("Saved" !in words(view))
        assistant.failing = false
        tap(view, "Save all 3")
        follow(view) { "Saved" in words(view) }
        shoot(activity, "chat-saved")
        assertEquals(demoDrafts - demoDrafts[1], assistant.stored)
        tap(view, "Undo all")
        follow(view) { "Taken back. Nothing from this is saved." in words(view) }
        assertEquals(emptyList<Draft>(), assistant.stored)
    }

    /** What is clear is saved at once next to a question, one entry or all of it can go again, and the food page leads here. */
    private fun tell(activity: ComponentActivity, show: (Shot) -> Unit) {
        val reply = AssistantReply("A strong lunch break. Your heart rate averaged 131 while you lifted. When did you go to bed?", true, listOf("23:00", "Leave it out"), demoTold)
        val assistant = DemoAssistant(true, reply).apply { byItself = true }
        show(Shot("tell") { Demo(Opening(page = Page.FOOD), DemoDay.FEW, assistant = assistant) })
        val view = activity.window.decorView
        follow(view) { "Tell the assistant" in words(view) }
        tap(view, "Tell the assistant")
        follow(view) { "How did I sleep this week?" in words(view) }
        tap(view, "How did I sleep this week?")
        follow(view) { "Saved" in words(view) }
        shoot(activity, "chat-stored")
        assertTrue("${words(view)}", setOf("Undo all", "23:00", "Two eggs on toast").all { it in words(view) } && "Understood so far" !in words(view))
        tap(view, "Remove Water, 500 ml")
        follow(view) { "500 ml" !in words(view) }
        assertEquals(demoTold - demoTold[1], assistant.stored)
        assertTrue("Saved" in words(view))
        tap(view, "Undo all")
        follow(view) { "Taken back. Nothing from this is saved." in words(view) }
        assertEquals(emptyList<Draft>(), assistant.stored)
    }

    /** What is set up by telling is shown in full, and what the reply is based on only after a tap. */
    private fun setUp(activity: ComponentActivity, show: (Shot) -> Unit) {
        val based = "Sleep 5h 50m, usually 7h 03m"
        val reply = AssistantReply("Done. You already have a goal for steps. Replace it?", true, listOf("Yes, replace it", "Leave it out"), demoSetUp, listOf(based))
        val assistant = DemoAssistant(true, reply).apply { byItself = true }
        show(Shot("set up") { Demo(Opening(Tab.AI), assistant = assistant) })
        val view = activity.window.decorView
        follow(view) { "How did I sleep this week?" in words(view) }
        tap(view, "How did I sleep this week?")
        follow(view) { "Saved" in words(view) }
        shoot(activity, "chat-set-up")
        assertTrue("${words(view)}", demoSetUp.all { it.title in words(view) && it.detail in words(view) } && based !in words(view))
        tap(view, "See what this is based on")
        follow(view) { based in words(view) }
        assertTrue(based in words(view))
        tap(view, "Remove ${demoSetUp[1].title}")
        follow(view) { demoSetUp[1].title !in words(view) }
        assertEquals(listOf(demoSetUp[0]), assistant.stored)
    }

    /** The day, the assistant and back, by swipe, by the bar and by the back button. Each score opens its page. */
    private fun sideBySide(activity: ComponentActivity, show: (Shot) -> Unit) {
        show(Shot("side by side") { Demo(Opening(Tab.HOME), DemoDay.YEAR, profile = athlete, assistant = DemoAssistant(true)) })
        val view = activity.window.decorView
        fun swipe(from: Float, to: Float) {
            val start = android.os.SystemClock.uptimeMillis()
            fun send(action: Int, x: Float, at: Long) = android.view.MotionEvent.obtain(start, start + at, action, x * view.width, view.height * 0.3f, 0).let { view.dispatchTouchEvent(it); it.recycle() }
            send(android.view.MotionEvent.ACTION_DOWN, from, 0)
            (1..8).forEach { send(android.view.MotionEvent.ACTION_MOVE, from + (to - from) * it / 8, it * 16L) }
            send(android.view.MotionEvent.ACTION_UP, to, 150)
            settle()
        }
        fun atHome() = "Resting pulse" in words(view)
        fun talking() = "Talk or type" in words(view)
        follow(view) { atHome() }
        assertTrue(atHome() && !talking())
        swipe(0.8f, 0.2f)
        follow(view) { talking() }
        assertTrue("${words(view)}", talking() && !atHome())
        swipe(0.2f, 0.8f)
        follow(view) { atHome() }
        assertTrue("${words(view)}", atHome())
        tap(view, "Assistant")
        follow(view) { talking() }
        activity.onBackPressedDispatcher.onBackPressed()
        follow(view) { atHome() }
        assertTrue("${words(view)}", atHome())
        listOf("Recovery" to "asleep", "Sleep" to "Edit times", "Strain" to "Time in zones today", "Stress" to "Time at each level", "Resting pulse" to "Health monitor").forEach { (name, inside) ->
            tap(view, name)
            follow(view) { !atHome() }
            assertTrue("$name opens ${words(view)}", !atHome() && (name == "Recovery" || inside in words(view)))
            activity.onBackPressedDispatcher.onBackPressed()
            follow(view) { atHome() }
            assertTrue("Back from $name shows ${words(view)}", atHome())
        }
    }

    /** From now back through the days, by arrow and from the list, and to where it was opened. */
    private fun earlierDays(activity: ComponentActivity, show: (Shot) -> Unit) {
        show(Shot("earlier days") { Demo(Opening(Tab.HOME), DemoDay.YEAR, profile = athlete) })
        val view = activity.window.decorView
        follow(view) { words(view).any { it.endsWith(" bpm") } }
        tap(view, words(view).first { it in (60..80).map { n -> "$n bpm" } })
        follow(view) { "beats per minute now" in words(view) && "Lowest" in words(view) }
        assertTrue("${words(view)}", "Today" in words(view) && "Lowest" in words(view))
        tap(view, "1 hour")
        follow(view) { "06:00" !in words(view) }
        shoot(activity, "live-hour")
        assertTrue("${words(view)}", "06:00" !in words(view) && "Now" in words(view))
        tap(view, "Day before")
        follow(view) { "Lowest" in words(view) && "beats per minute now" !in words(view) }
        shoot(activity, "live-before")
        assertTrue("${words(view)}", "06:00" in words(view) && "beats per minute now" !in words(view))
        tap(view, "Show all 348 days")
        follow(view) { "Show all 348 days" !in words(view) }
        tap(view, "Sun 1 Mar")
        follow(view) { "Lowest" in words(view) && "beats per minute now" !in words(view) }
        assertTrue("${words(view)}", "Lowest" in words(view))
        activity.onBackPressedDispatcher.onBackPressed()
        follow(view) { "beats per minute now" in words(view) }
        assertTrue("Back leads to today", "beats per minute now" in words(view))
        activity.onBackPressedDispatcher.onBackPressed()
        follow(view) { "Resting pulse" in words(view) }
        assertTrue("${words(view)}", "Resting pulse" in words(view))
    }

    /** With a finger: a tap, a slide, a hold, and a move up that must scroll the page instead. */
    private fun touch(activity: ComponentActivity, show: (Shot) -> Unit) {
        val view = activity.window.decorView
        val density = activity.resources.displayMetrics.density
        fun charts(): List<SemanticsNode> {
            fun walk(n: SemanticsNode): List<SemanticsNode> = listOf(n) + n.children.flatMap(::walk)
            return roots(view).flatMap { walk(it.semanticsOwner.rootSemanticsNode) }.filter { it.config.getOrNull(SemanticsActions.SetProgress) != null }
        }
        fun said() = charts().first().config[SemanticsProperties.StateDescription]
        fun send(action: Int, downAt: Long, x: Float, y: Float) {
            val event = android.view.MotionEvent.obtain(downAt, android.os.SystemClock.uptimeMillis(), action, x, y, 0)
            view.dispatchTouchEvent(event)
            event.recycle()
            shadowOf(Looper.getMainLooper()).idleFor(20, TimeUnit.MILLISECONDS)
        }
        /** [path] in shares of the chart, from where the finger lands to where it lifts. */
        fun finger(vararg path: Pair<Float, Float>, holdMs: Long = 0, lift: Boolean = true) {
            val box = charts().first().boundsInWindow
            fun x(p: Pair<Float, Float>) = box.left + p.first * box.width
            fun y(p: Pair<Float, Float>) = box.top + p.second * box.height
            val downAt = android.os.SystemClock.uptimeMillis()
            send(android.view.MotionEvent.ACTION_DOWN, downAt, x(path[0]), y(path[0]))
            if (holdMs > 0) shadowOf(Looper.getMainLooper()).idleFor(holdMs, TimeUnit.MILLISECONDS)
            path.toList().zipWithNext { a, b -> (1..8).forEach { i -> val at = a.first + (b.first - a.first) * i / 8 to a.second + (b.second - a.second) * i / 8; send(android.view.MotionEvent.ACTION_MOVE, downAt, x(at), y(at)) } }
            if (lift) send(android.view.MotionEvent.ACTION_UP, downAt, x(path.last()), y(path.last()))
        }
        show(Shot("touch") { Demo(Opening(page = Page.TIMELINE), DemoDay.YEAR, profile = athlete) })
        follow(view) { charts().isNotEmpty() }
        assertEquals("No point chosen", said())
        finger(0.3f to 0.5f)
        follow(view)
        val first = said()
        assertTrue(first, Regex("\\d+ bpm, Average, \\d\\d:\\d\\d to \\d\\d:\\d\\d").matches(first))
        shoot(activity, "touch-day")
        finger(0.3f to 0.5f)
        assertEquals("The same place again puts it away", "No point chosen", said())
        finger(0.3f to 0.5f, 0.7f to 0.5f)
        val slid = said()
        assertTrue("$first, then $slid", slid != first && slid != "No point chosen")
        finger(0.3f to 0.5f, holdMs = 600)
        assertEquals("Holding reads too", first, said())
        charts().first().config[SemanticsActions.SetProgress].action!!(0f)
        settle()
        assertTrue(said(), said() != first)
        show(Shot("touch scroll") { full(Opening()) })
        follow(view) { charts().isNotEmpty() }
        finger(0.3f to 0.9f, 0.3f to -1.5f)
        assertEquals("Moving up scrolls and reads nothing", "No point chosen", said())
        assertTrue(scrollers(view).any { (it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.value?.invoke() ?: 0f) > 20 * density })

        // Each of the others, touched near its end.
        listOf(
            "stress" to Opening(page = Page.STRESS), "energy" to Opening(page = Page.ENERGY), "fitness" to Opening(page = Page.FITNESS), "trends" to Opening(page = Page.TRENDS),
            "steps" to Opening(page = Page.STEPS), "food" to Opening(page = Page.FOOD), "load" to Opening(page = Page.LOAD), "sleep" to Opening(Tab.SLEEP), "today" to Opening(), "live" to Opening(live = true),
        ).forEach { (name, opening) ->
            show(Shot("touch $name") { if (name == "food") logs(opening) else full(opening) })
            follow(view) { charts().isNotEmpty() }
            assertTrue("$name has no chart", charts().isNotEmpty())
            charts().forEach { it.config[SemanticsActions.SetProgress].action!!(it.config[SemanticsProperties.ProgressBarRangeInfo].range.endInclusive * 0.9f) }
            settle()
            println("TOUCHED $name: ${charts().map { it.config[SemanticsProperties.StateDescription] }}")
            assertTrue(name, charts().none { it.config[SemanticsProperties.StateDescription] == "No point chosen" })
            shoot(activity, "touch-$name")
        }
    }

    /** Opens at the newest message, loads older ones on the way up, and is cleared only after a second yes. */
    private fun oldTalk(activity: ComponentActivity, show: (Shot) -> Unit) {
        val assistant = DemoAssistant(true, AssistantReply("Fine."), earlier = demoChat)
        show(Shot("old-talk") { Demo(Opening(Tab.AI), assistant = assistant) })
        val view = activity.window.decorView
        follow(view) { "Answer 120" in words(view) }
        shoot(activity, "chat-history")
        assertTrue("Answer 120" in words(view))
        repeat(12) {
            scrollers(view).first().config[SemanticsActions.ScrollBy].action!!(0f, 100_000f)
            follow(view)
        }
        shoot(activity, "chat-oldest")
        assertTrue("${words(view)}", "Message 1" in words(view))
        menu(view, "AI setup")
        follow(view) { "Clear chat" in words(view) }
        tap(view, "Clear chat")
        follow(view)
        tap(window("Keep it"), "Keep it")
        follow(view)
        assertEquals(120, assistant.all.value.size)
        tap(view, "Clear chat")
        follow(view)
        tap(window("Keep it"), "Clear chat")
        follow(view) { "The chat is cleared." in words(view) }
        assertTrue(assistant.all.value.isEmpty())
    }

    /** What was said is sent once, or kept in the text field. It is never lost. */
    private fun speak(activity: ComponentActivity, show: (Shot) -> Unit) {
        activity.getSharedPreferences("screens", 0).edit().putBoolean("record voice", false).commit()
        val assistant = DemoAssistant(true, AssistantReply("Good to know."))
        val voice = DemoVoice()
        show(Shot("speak") { Demo(Opening(Tab.AI), assistant = assistant, voice = voice) })
        val view = activity.window.decorView
        val mic = "Talk to the assistant"
        follow(view)
        voice.first = VoiceState.Preparing(40)
        tap(view, mic)
        follow(view) { "Cancel" in words(view) }
        shoot(activity, "voice-preparing")
        assertTrue("Stop and send" !in words(view))
        val words = "I slept around one and woke up at nine, still tired, then I had breakfast"
        repeat(40) { voice.state.value = VoiceState.Listening(words.take(it * 2), (it * 7 % 10) / 10f); shadowOf(Looper.getMainLooper()).idleFor(50, TimeUnit.MILLISECONDS) }
        voice.state.value = VoiceState.Listening(words, 0.6f)
        follow(view) { words in words(view) }
        shoot(activity, "voice-listening")
        voice.said = words
        tap(view, "Stop and send")
        follow(view) { "Good to know." in words(view) }
        assertEquals(listOf(words), assistant.sent)

        // Cancel sends nothing.
        voice.first = VoiceState.Listening("not this", 0f)
        tap(view, mic)
        follow(view)
        tap(view, "Cancel")
        follow(view)
        assertTrue(assistant.sent.size == 1 && "not this" !in words(view))

        // Words from before a failure go in the text field, and so do those said while a reply is on its way.
        voice.first = VoiceState.Problem(VoiceProblem.FAILED, "had a coffee")
        tap(view, mic)
        follow(view) { "had a coffee" in typed(view) }
        assertTrue("had a coffee" in typed(view) && voiceText(VoiceProblem.FAILED) in words(view))
        assertEquals(VoiceState.Off, voice.state.value)
        tap(view, "Send")
        follow(view) { assistant.sent.size == 2 }
        assertEquals("had a coffee", assistant.sent.last())
        assistant.waiting = true
        assistant.send("a long one")
        voice.first = VoiceState.Listening("", 0f)
        voice.said = "and a run"
        tap(view, mic)
        follow(view)
        tap(view, "Stop and send")
        follow(view) { "and a run" in typed(view) }
        assertTrue("and a run" in typed(view) && assistant.sent.last() == "a long one")
        assistant.answer()
        follow(view)
        tap(view, "Send")
        follow(view)
        assistant.answer()

        // Leaving the tab stops the microphone and keeps the words.
        follow(view)
        voice.first = VoiceState.Listening("half a sentence", 0f)
        tap(view, mic)
        follow(view)
        tap(view, "Today")
        follow(view)
        assertEquals(VoiceState.Off, voice.state.value)
        tap(view, "Assistant")
        follow(view) { "half a sentence" in typed(view) }
        assertTrue("half a sentence" in typed(view))
        tap(view, "Send")
        follow(view)
        assistant.answer()
        follow(view)

        // Speech goes online only after a yes.
        voice.first = VoiceState.Problem(VoiceProblem.ONLINE_ONLY)
        tap(view, mic)
        follow(view) { "Yes, use it" in words(view) }
        shoot(activity, "voice-online")
        assertEquals(false, voice.online)
        voice.first = VoiceState.Listening("", 0f)
        tap(view, "Yes, use it")
        follow(view)
        assertEquals(true, voice.online)
        tap(view, "Cancel")
        follow(view)

        // Android asks for the microphone. A no leaves a way out.
        voice.first = VoiceState.Problem(VoiceProblem.NO_PERMISSION)
        tap(view, mic)
        follow(view)
        val asked = shadowOf(activity).lastRequestedPermission
        assertEquals(listOf(android.Manifest.permission.RECORD_AUDIO), asked.requestedPermissions.toList())
        @Suppress("DEPRECATION")
        activity.onRequestPermissionsResult(asked.requestCode, asked.requestedPermissions, intArrayOf(android.content.pm.PackageManager.PERMISSION_DENIED))
        follow(view) { "Open settings" in words(view) }
        shoot(activity, "voice-refused")
        assertTrue("Open settings" in words(view))
        tap(view, "I'll type")
        follow(view)
        assertTrue("Open settings" !in words(view))
    }

    /** Asked once, then the whole message is recorded. What was said survives a failure and leaving the tab. */
    private fun record(activity: ComponentActivity, show: (Shot) -> Unit) {
        val saved = activity.getSharedPreferences("screens", 0)
        saved.edit().remove("record voice").commit()
        val assistant = DemoAssistant(true, AssistantReply("Good to know."))
        val voice = DemoVoice()
        val mic = "Talk to the assistant"
        show(Shot("record") { Demo(Opening(Tab.AI), assistant = assistant, voice = voice) })
        val view = activity.window.decorView
        follow(view)
        tap(view, mic)
        follow(view) { "Yes, record it" in words(view) }
        shoot(activity, "voice-record-ask")
        assertEquals("Nothing is heard before the answer", null, voice.online)
        tap(view, "Yes, record it")
        follow(view) { voice.recording }
        assertTrue(voice.recording)
        assertEquals("The question named them", VOICE_WRITERS, saved.getString("voice writers", null))
        follow(view) { words(view).any { it.startsWith("Listening, 0:0") } }
        shoot(activity, "voice-recording")
        assertTrue("${words(view)}", words(view).any { it.startsWith("Listening, 0:0") })
        voice.said = "a whole long message"
        voice.trouble = VoiceProblem.OFFLINE
        tap(view, "Stop and send")
        follow(view) { "Try again" in words(view) }
        shoot(activity, "voice-try-again")
        assertTrue("The recording is kept", voice.state.value is VoiceState.Problem)
        tap(view, "Try again")
        follow(view) { "Try again" in words(view) }
        assertTrue("${words(view)}", "Try again" in words(view))
        voice.trouble = null
        tap(view, "Try again")
        follow(view) { "Good to know." in words(view) }
        assertEquals(listOf("a whole long message"), assistant.sent)
        // One that ended by itself, such as with a phone call, comes back with its words.
        tap(view, mic)
        follow(view)
        voice.state.value = VoiceState.Problem(VoiceProblem.FAILED, "until the phone rang")
        follow(view) { "until the phone rang" in typed(view) }
        assertTrue("until the phone rang" in typed(view) && "Try again" !in words(view))
        tap(view, "Send")
        follow(view) { assistant.sent.size == 2 }
        // Not asked twice, and leaving finishes the recording into the text field.
        tap(view, mic)
        follow(view)
        voice.said = "and one more thing"
        tap(view, "Today")
        follow(view)
        tap(view, "Assistant")
        follow(view) { "and one more thing" in typed(view) }
        assertTrue("and one more thing" in typed(view))
        voice.state.value = VoiceState.Writing
        follow(view) { "Writing it down" in words(view) }
        assertTrue("Writing it down" in words(view))
        voice.state.value = VoiceState.Off
        show(Shot("record setting") { Demo(Opening(page = Page.AI_SETUP), assistant = assistant, voice = voice) })
        follow(view) { "Record voice messages" in words(view) }
        toggle(view, "Record voice messages")
        follow(view)
        assertEquals(false, ScreenMemory(activity).record)
    }

    /** Fills in the only text field. */
    private fun type(root: View, text: String) {
        fun walk(n: SemanticsNode): List<SemanticsNode> = listOf(n) + n.children.flatMap(::walk)
        roots(root).flatMap { walk(it.semanticsOwner.rootSemanticsNode) }.first { it.config.getOrNull(SemanticsActions.SetText) != null }.config[SemanticsActions.SetText].action!!(AnnotatedString(text))
    }

    private fun typed(root: View): Set<String> {
        val found = mutableSetOf<String>()
        fun walk(node: SemanticsNode) {
            node.config.getOrNull(SemanticsProperties.EditableText)?.let { found += it.text }
            node.children.forEach(::walk)
        }
        roots(root).forEach { walk(it.semanticsOwner.unmergedRootSemanticsNode) }
        return found
    }

    /** A long day: the wait is explained, the list starts at its top, and Save is below the last entry. */
    private fun longTalk(activity: ComponentActivity, show: (Shot) -> Unit) {
        val drafts = List(14) { Draft.Journal(JournalEntry(demoNow - it * 60_000L, JournalKind.NOTE, 1.0, "Entry ${it + 1}")) }
        val assistant = DemoAssistant(true, AssistantReply("This is what I understood. Save it?", drafts = drafts)).apply { waiting = true }
        show(Shot("long-talk") { Demo(Opening(Tab.AI), assistant = assistant) })
        val view = activity.window.decorView
        tap(window("How did I sleep this week?"), "How did I sleep this week?")
        follow(view)
        shoot(activity, "chat-waiting")
        assertTrue("Working on it" in words(view))
        // This delay runs in real time.
        repeat(6) { settle { "Working on it" !in words(view) } }
        shoot(activity, "chat-waiting")
        assertTrue("Still working on it. Long messages can take half a minute." in words(view))
        assistant.answer()
        follow(view) { "Save all 14" in words(view) }
        shoot(activity, "chat-long-top")
        assertTrue("Save all 14" in words(view))
        val list = scrollers(view).first()
        list.config[SemanticsActions.ScrollBy].action!!(0f, 100_000f)
        follow(view)
        shoot(activity, "chat-long-end")
        tap(view, "Save all 14")
        follow(view) { "Saved" in words(view) }
        assertEquals(drafts, assistant.stored)
    }

    /** Every tile leads to its own page, and back leads to the tab it came from. */
    private fun tapHealth(activity: ComponentActivity, show: (Shot) -> Unit) {
        val view = activity.window.decorView
        val pages = listOf(Tab.TODAY to listOf("Sleep tonight" to "When to go to bed", "Stress today" to "Time at each level", "Fitness" to "Oxygen uptake (VO2 max)", "Your week" to "Month"), Tab.HEALTH to listOf("Resting heart rate" to "These are compared only with your own nights, not with other people. This is not a medical check.", "Fitness" to "Oxygen uptake (VO2 max)", "Trends" to "asleep per night, on average"))
        pages.forEach { (tab, tiles) ->
            tiles.forEach { (tile, inside) ->
                show(Shot("$tab $tile") { Demo(Opening(tab), DemoDay.YEAR, profile = athlete) })
                follow(view) { tile in words(view) }
                assertTrue("$inside is already on $tab", inside !in words(view))
                tap(view, tile)
                follow(view) { inside in words(view) }
                assertTrue("$tile opens ${words(view)}", inside in words(view))
                tap(view, "Back")
                follow(view) { inside !in words(view) }
                assertTrue("Back from $tile shows ${words(view)}", inside !in words(view) && tile in words(view))
            }
        }
    }

    private fun tapAdd(activity: ComponentActivity, show: (Shot) -> Unit) {
        show(Shot("plus") { Demo() })
        follow(activity.window.decorView) { "What's new" !in words(activity.window.decorView) && "71" in words(activity.window.decorView) }
        tap(activity, MORE)
        val menu = window(MORE)
        settle()
        assertTrue("${words(menu)}", listOf("Start a workout", "Correct last night", "Breathing").all { it in words(menu) })
        shoot(menu, "add-menu")
        tap(menu, "Start a workout")
        window("What are you doing?")
    }

    /** Closed once is closed for good, also when the app starts again. */
    private fun closeNews(activity: ComponentActivity, show: (Shot) -> Unit) {
        val view = activity.window.decorView
        val app: @Composable () -> Unit = { OpenBandApp(DemoBand(BandState.Connected("Demo", 64, true)), DemoStore(), DemoEngine(), {}, {}, null, { true }, {}, null, {}, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, {}, null, null, null, null, null, null, null, null, Opening(), demoZone, { demoNow }) }
        show(Shot("news", content = app))
        settle { "16 new things" in words(view) }
        tap(view, "16 new things")
        settle { "What's new" in words(view) }
        assertTrue("Got it" in words(view))
        shoot(activity, "news-open")
        tap(view, "Got it")
        settle { "What's new" !in words(view) }
        show(Shot("news again", content = app))
        settle { "71" in words(view) }
        assertTrue("${words(view)}", words(view).none { "new thing" in it || it == "What's new" })
    }

    /** Said once to someone whose AI was already on, and never to someone who just read it on the setup page. */
    private fun readSends(activity: ComponentActivity, show: (Shot) -> Unit) {
        val view = activity.window.decorView
        val saved = activity.getSharedPreferences("screens", 0)
        fun app(assistant: DemoAssistant, page: Page? = null): @Composable () -> Unit = { OpenBandApp(DemoBand(BandState.Connected("Demo", 64, true)), DemoStore(), DemoEngine(), {}, {}, null, { true }, {}, null, {}, null, null, null, null, assistant, null, null, null, null, null, null, null, null, null, null, {}, null, null, null, null, null, null, null, null, Opening(Tab.AI, page = page), demoZone, { demoNow }) }
        val before = DemoAssistant(true)
        saved.edit().putInt("sends", SENDS.size - 1).commit()
        show(Shot("sends", content = app(before)))
        follow(view) { "Got it" in words(view) }
        assertTrue("Only what is new: ${words(view)}", SENDS.filter { it in words(view) } == listOf(SENDS.last()))
        shoot(activity, "chat-sends-newest")
        tap(view, "Got it")
        follow(view) { "Got it" !in words(view) }
        saved.edit().putInt("sends", 0).commit()
        show(Shot("sends both", content = app(before)))
        follow(view) { SENDS_ALL in words(view) }
        assertTrue("All in one: ${words(view)}", SENDS_ALL in words(view) && SENDS.none { it in words(view) })
        tap(view, "Got it")
        follow(view) { "Got it" !in words(view) }
        show(Shot("sends again", content = app(before)))
        follow(view) { "Assistant" in words(view) }
        assertTrue("${words(view)}", "Assistant" in words(view) && "Got it" !in words(view))

        // Only for a person who agreed to recording before, and only once.
        saved.edit().putBoolean("record voice", true).remove("voice writers").commit()
        show(Shot("writers", content = app(before)))
        follow(view) { VOICE_NOTE in words(view) }
        assertTrue("${words(view)}", VOICE_NOTE in words(view))
        shoot(activity, "chat-voice-note")
        tap(view, "Got it")
        follow(view) { "Got it" !in words(view) }
        show(Shot("writers again", content = app(before)))
        follow(view) { "Assistant" in words(view) }
        assertTrue("${words(view)}", "Got it" !in words(view))
        saved.edit().remove("record voice").remove("voice writers").commit()

        saved.edit().remove("sends").commit()
        val later = DemoAssistant()
        show(Shot("sends later", content = app(later, Page.AI_SETUP)))
        follow(view) { "Your OpenRouter key" in words(view) }
        type(view, "made-up")
        settle()
        tap(view, "Turn on")
        follow(view) { "AI is on." in words(view) }
        tap(view, "Back")
        follow(view) { "Assistant" in words(view) }
        assertTrue("${words(view)}", "Assistant" in words(view) && "Got it" !in words(view))
    }

    /** A habit from the first tap to a goal for it, and a rest that pauses it. */
    private fun plan(activity: ComponentActivity, show: (Shot) -> Unit) {
        val view = activity.window.decorView
        val plans = DemoPlans()
        show(Shot("plan") { Demo(Opening(page = Page.PLAN), DemoDay.YEAR, profile = athlete, plans = plans) })
        follow(view) { "Add a habit" in words(view) }
        tap(view, "Add a habit")
        settle()
        type(window("What do you want to do?"), " Read ")
        settle()
        tap(window("What do you want to do?"), "Save")
        settle { plans.all.value.habits.isNotEmpty() }
        assertEquals("Read", plans.all.value.habits.single().name)
        follow(view) { "Today?" in words(view) }
        tap(view, "No")
        follow(view) { "Today" in words(view) }
        tap(view, "Yes")
        follow(view)
        assertEquals(listOf(true), plans.all.value.answers.map { it.done })
        tap(view, "Days")
        follow(view) { "Hide days" in words(view) }
        val yesterday = demoToday.minusDays(1).show("EEE d MMM")
        tap(view, "$yesterday, not answered")
        follow(view) { "$yesterday, yes" in words(view) }
        tap(view, "$yesterday, yes")
        follow(view) { "$yesterday, no" in words(view) }
        shoot(activity, "habit-calendar")
        assertEquals(2, plans.all.value.answers.size)

        tap(view, "Add a goal")
        settle()
        tap(window("Save"), "Read")
        settle()
        tap(window("Save"), "More days")
        settle()
        shoot(window("Save"), "goal-sheet")
        tap(window("Save"), "Save")
        settle { plans.all.value.goals.isNotEmpty() }
        val goal = plans.all.value.goals.single()
        assertEquals(Triple(GoalKind.HABIT, 6, plans.all.value.habits.single().id), Triple(goal.kind, goal.daysPerWeek, goal.habitId))
        follow(view) { "1 of 6 days this week" in words(view) }
        assertTrue("${words(view)}", "1 of 6 days this week" in words(view))

        tap(view, "Start resting today")
        follow(view) { "You are resting." in words(view) }
        assertEquals(demoToday to null, plans.all.value.rests.single().run { from to to })
        tap(view, "Started a day earlier")
        follow(view)
        tap(view, "Today is the last day")
        follow(view) { "Ends after today." in words(view) }
        assertEquals(demoToday.minusDays(1) to demoToday, plans.all.value.rests.single().run { from to to })
    }

    /** Water and weight from the menu, taken back again, and the weight kept in the profile. */
    private fun drink(activity: ComponentActivity, show: (Shot) -> Unit) {
        val view = activity.window.decorView
        val kept = DemoMeasurements()
        show(Shot("drink") { Demo(Opening(sheet = Sheet.WATER), measurements = kept) })
        settle()
        tap(window("Bottle"), "Glass")
        settle { kept.all.value.isNotEmpty() }
        assertEquals(listOf(water(250, demoNow)), kept.all.value)
        val store = DemoStore()
        fun inProfile() = kotlinx.coroutines.runBlocking { store.profile().first().weightKg }
        show(Shot("weigh") { Demo(Opening(page = Page.WEIGHT, sheet = Sheet.WEIGHT), measurements = kept, store = store) })
        settle()
        type(window("What do you weigh?"), "72,4")
        settle()
        tap(window("What do you weigh?"), "Save")
        follow(view) { "72.4 kg" in words(view) }
        assertTrue("${words(view)}", "72.4 kg" in words(view))
        assertEquals(72.4, inProfile()!!, 0.001)
        tap(view, "Delete the weight of ${demoToday.show("d MMM yyyy")}")
        follow(view) { "Log your weight now and then." in words(view) }
        assertEquals("A deleted typing error counts nowhere", null, inProfile())
        assertEquals(listOf(MeasurementKind.WATER_ML), kept.all.value.map { it.kind })
        follow(view) { "Undo" in words(view) }
        tap(view, "Undo")
        follow(view) { "72.4 kg" in words(view) }
        assertEquals(2, kept.all.value.size)
        settle { inProfile() != null }
        assertEquals(72.4, inProfile()!!, 0.001)

        val memory = ScreenMemory(activity)
        show(Shot("pick tiles") { Demo(Opening(page = Page.TILES)) })
        follow(view) { "Pick what \"All of today\" shows." in words(view) }
        tap(view, "Fitness")
        follow(view)
        assertEquals(setOf("Fitness"), memory.hiddenTiles)
        tap(view, "Back")
        follow(view) { "Choose tiles" in words(view) }
        assertTrue("${words(view)}", "Fitness" !in words(view) && "Sleep tonight" in words(view))
        memory.hiddenTiles = emptySet()
    }

    /** A tapped reminder opens its page once, whatever was open. */
    private fun goThere(activity: ComponentActivity, show: (Shot) -> Unit) {
        val view = activity.window.decorView
        val place = mutableStateOf<Place?>(null)
        var went = 0
        show(Shot("go") { Demo(Opening(page = Page.TRENDS), goTo = place.value, onWentTo = { went++; place.value = null }) })
        follow(view) { "Trends" in words(view) }
        listOf(Place.SLEEP_NEED to "Sleep tonight", Place.HEALTH to "Over time", Place.SLEEP to "Last night", Place.TODAY to "Resting pulse").forEach { (to, seen) ->
            place.value = to
            follow(view) { seen in words(view) && place.value == null }
            assertTrue("$to shows ${words(view)}", seen in words(view))
        }
        assertEquals(4, went)
        place.value = Place.JOURNAL
        settle { WindowInspector.getGlobalWindowViews().any { "How are you right now?" in words(it) } }
        assertTrue("How are you right now?" in words(window("How are you right now?")))
    }

    /** An export has to show up everywhere with its source, and go away again. */
    private fun bringIn(activity: ComponentActivity, show: (Shot) -> Unit) {
        val view = activity.window.decorView
        val imports = DemoImports(next = ImportResult.NotAnExport)
        show(Shot("bring") { Demo(Opening(Tab.HEALTH), DemoDay.FEW, profile = blank, imports = imports) })
        follow(view) { "Whoop history" in words(view) }
        tap(view, "Whoop history")
        follow(view) { "Choose the files" in words(view) }
        tap(view, "Choose the files")
        val refused = "Those files are not a Whoop export. Nothing was changed."
        follow(view) { refused in words(view) }
        assertTrue(refused in words(view))
        imports.next = ImportResult.Imported("Whoop", demoImport.first().date, demoImport.last().date, 191, 0, 63, 0, 2)
        tap(view, "Choose the files")
        follow(view) { "See it in trends" in words(view) }
        assertTrue("${words(view)}", words(view).any { it.startsWith("Brought in 191 days, 63 workouts.") && it.endsWith("2 rows were left out, because the times made no sense.") })
        tap(view, "See it in trends")
        follow(view) { "asleep per night, on average" in words(view) }
        assertTrue("${words(view)}", words(view).any { it.startsWith("From Whoop, 190 days, ") })
        shoot(activity, "trends-imported")
        // All of it: 241 days, from the oldest one that was brought in.
        assertTrue("${words(view)}", words(view).any { it.startsWith(demoToday.minusDays(240).show("d MMM yyyy") + " to ") })
        val old = demoToday.minusDays(42).show("d MMM") + "\nWhoop"
        assertTrue("$old is not in ${words(view)}", old in words(view))
        tap(view, old)
        follow(view) { "From Whoop" in words(view) }
        assertTrue("${words(view)}", listOf("From Whoop", "Deep", "Blood oxygen", "This app recorded no night").all { it in words(view) })
        shoot(activity, "sleep-imported")
        assertTrue("${words(view)}", listOf("Journal, from Whoop", "Have caffeine?\nTwo cups").all { it in words(view) } && words(view).none { it.contains("Share your bed?") })
        while (view.let { "Nap, from Whoop" !in words(it) }) { tap(view, "Day before"); follow(view) { words(view).any { it.contains("From Whoop") || it == "This app recorded no night" || it == "No night recorded" } } }
        assertTrue("${words(view)}", "38m" in words(view) || words(view).any { it.contains("38") })
        tap(view, "See this day in order")
        follow(view) { "Asleep, from Whoop" in words(view) }
        assertTrue("${words(view)}", listOf("Asleep, from Whoop", "Nap, from Whoop", "Journal, from Whoop").all { it in words(view) })
        shoot(activity, "timeline-imported")
        tap(view, "Back")
        follow(view) { "Nap, from Whoop" in words(view) }
        menu(view, "Strain")
        follow(view)
        assertTrue("Another tab goes back to today", "From Whoop" !in words(view))

        show(Shot("old report") { Demo(Opening(page = Page.REPORT), DemoDay.FEW, profile = blank, imports = imports) })
        follow(view) { "Reports" in words(view) }
        repeat(8) { tap(view, "Earlier"); follow(view) }
        assertTrue("${words(view)}", "From Whoop" in words(view) && "This app recorded nothing then, so these are Whoop's figures." in words(view))
        shoot(activity, "report-imported")

        show(Shot("remove") { Demo(Opening(page = Page.IMPORT), imports = imports) })
        follow(view) { "Remove the Whoop history" in words(view) }
        tap(view, "Remove the Whoop history")
        tap(window("Keep it"), "Keep it")
        settle()
        assertEquals(demoImport, imports.all.value)
        tap(view, "Remove the Whoop history")
        tap(window("Keep it"), "Remove it")
        settle { imports.all.value.isEmpty() }
        assertTrue(imports.all.value.isEmpty())
    }

    /** From the menu to a stored set, repeated, changed, and taken along when the workout is deleted and brought back. */
    private fun lift(activity: ComponentActivity, show: (Shot) -> Unit) {
        val view = activity.window.decorView
        val log = DemoLog()
        val lifts = DemoStrength()
        show(Shot("lift") { Demo(log = log, lifts = lifts) })
        follow(view) { "71" in words(view) }
        tap(view, MORE)
        tap(window("Log a lift"), "Log a lift")
        follow(view) { "No sets yet" in words(view) }
        assertEquals(STRENGTH, log.all.value.single().type)
        tap(view, "Add a set")
        val sheet = window("Save set")
        tap(sheet, "Squat")
        settle()
        repeat(2) { tap(sheet, "Weight in kg, more"); settle() }
        repeat(8) { tap(sheet, "Reps, more"); settle() }
        tap(sheet, "Save set")
        settle { lifts.all.value.isNotEmpty() }
        assertEquals(listOf(StrengthSet(1, "Squat", 8, 5.0, demoNow, 1)), lifts.all.value)
        settle { "Same set again" in words(view) }
        tap(view, "Same set again")
        settle { lifts.all.value.size == 2 }
        assertEquals(listOf(8, 8), lifts.all.value.map { it.reps })
        settle { "2 sets" in words(view) }
        shoot(activity, "workout-lifting")

        val done = DemoLog(LoggedWorkout(demoNow - 90 * MINUTE, demoNow - 40 * MINUTE, STRENGTH, id = 1))
        show(Shot("lifted") { Demo(Opening(Tab.STRAIN), log = done, lifts = lifts) })
        follow(view) { "2 sets" in words(view) }
        tap(view, "Add a set")
        tap(window("Save set"), "Save set")
        settle { lifts.all.value.size == 3 }
        assertEquals("A set added later belongs to the time of its workout", demoNow - 40 * MINUTE, lifts.all.value.last().timeMs)
        tap(view, "Edit")
        tap(window("Delete workout"), "Delete workout")
        tap(window("Keep it"), "Delete workout")
        follow(view) { "2 sets" !in words(view) && "3 sets" !in words(view) }
        assertTrue("${words(view)}", "3 sets" !in words(view))
        tap(window("Undo"), "Undo")
        follow(view) { "3 sets" in words(view) }
        assertTrue("${words(view)}", "3 sets" in words(view))
    }

    private fun allowSteps(activity: ComponentActivity, show: (Shot) -> Unit) {
        val steps = DemoSteps()
        show(Shot("allow") { Demo(Opening(page = Page.STEPS), steps = steps) })
        tap(window("Allow steps"), "Allow steps")
        settle { "No steps counted yet today." in words(activity.window.decorView) }
        assertEquals(1, steps.asked)
        assertTrue("No steps counted yet today." in words(activity.window.decorView))
    }

    private fun forget(activity: ComponentActivity, show: (Shot) -> Unit) {
        val view = activity.window.decorView
        val assistant = demoMemory()
        show(Shot("forget") { Demo(Opening(page = Page.AI_SETUP), assistant = assistant) })
        follow(view) { "\"I usually work evenings\"" in words(view) }
        scrollers(view).first().config[SemanticsActions.ScrollBy].action!!(0f, 100_000f)
        follow(view)
        shoot(activity, "ai-setup-memory-end")
        tap(view, "Forget: I usually work evenings")
        tap(window("Keep it"), "Keep it")
        settle()
        assertEquals(2, assistant.about.value.size)
        tap(view, "Forget: I usually work evenings")
        tap(window("Keep it"), "Forget it")
        settle { assistant.about.value.size == 1 }
        assertEquals(listOf(2L), assistant.about.value.map { it.id })
        tap(view, "Clear chat")
        assertTrue(words(window("Keep it")).any { it.endsWith("So does what it remembers about you, which you can delete one by one on this page.") })
        tap(window("Keep it"), "Clear chat")
        settle { "The chat is cleared." in words(view) }
        assertEquals(1, assistant.about.value.size)
    }

    private fun outdoors(activity: ComponentActivity, show: (Shot) -> Unit) {
        val view = activity.window.decorView
        val routes = DemoRoutes(demoRoute)
        show(Shot("route switch") { Demo(Opening(Tab.STRAIN), DemoDay.YEAR, profile = athlete, routes = routes) })
        follow(view) { "Route" in words(view) }
        tap(view, "Route")
        follow(view) { "Each kilometre" in words(view) }
        tap(view, "Delete this route")
        tap(window("Keep it"), "Delete route")
        follow(view) { "Time in zones today" in words(view) && "Route" !in words(view) }
        assertEquals(emptyList<Any>(), routes.all.value)
        show(Shot("route on") { Demo(Opening(sheet = Sheet.START_WORKOUT), routes = routes) })
        settle()
        toggle(window("Record the route"), "Record the route")
        settle { routes.isOn.value }
        assertTrue(routes.isOn.value)

        val kept = demoOutside()
        val store = DemoStore(DemoDay.YEAR)
        show(Shot("marks") { Demo(Opening(page = Page.TIMELINE), DemoDay.YEAR, measurements = kept, store = store) })
        follow(view) { "Say what it was" in words(view) }
        tap(view, "Say what it was")
        settle()
        tap(window("What was at 13:05?"), "3")
        settle()
        tap(window("What was at 13:05?"), "Save")
        follow(view) { store.entries.value.size == 3 }
        assertEquals("The entry gets the time of the tap", demoToday.time(13, 5), store.entries.value.last().timeMs)
        assertEquals(3, kept.all.value.count { it.kind == MeasurementKind.TAP })
        // Only the second mark is left.
        follow(view)
        tap(view, "Remove this mark")
        follow(view) { "You tapped your band" !in words(view) }
        assertTrue("${words(view)}", "You tapped your band" !in words(view))
        follow(view) { "Undo" in words(view) }
        tap(view, "Undo")
        follow(view) { "You tapped your band" in words(view) }
        assertEquals(3, kept.all.value.count { it.kind == MeasurementKind.TAP })

        val saved = activity.getSharedPreferences("screens", android.content.Context.MODE_PRIVATE)
        saved.edit().remove("marks from").apply()
        show(Shot("old taps") { Demo(Opening(page = Page.TIMELINE), DemoDay.YEAR, measurements = kept) })
        follow(view) { "Morning workout" in words(view) }
        assertTrue("Taps from before the update stay out", "You tapped your band" !in words(view))
        assertEquals(demoNow, ScreenMemory(activity).marksFrom(demoNow + 1))
        saved.edit().putLong("marks from", 0).apply()

        val links = DemoLinks(HealthLink.entries.toSet())
        show(Shot("take back") { Demo(Opening(page = Page.HEALTH_CONNECT), links = links) })
        follow(view) { "Take back what was written" in words(view) }
        tap(view, "Take back what was written")
        tap(window("Leave it"), "Take it back")
        follow(view) { "Everything this app wrote is gone from Health Connect." in words(view) }
        assertEquals(1, links.removed)
        assertEquals("Writing is off, reading stays", setOf(HealthLink.READ_WEIGHT, HealthLink.READ_BLOOD_PRESSURE, HealthLink.READ_GLUCOSE), links.on.value)

        val export = DemoExport()
        show(Shot("save files") { Demo(Opening(page = Page.EXPORT), DemoDay.YEAR, export = export) })
        follow(view) { "Everything" in words(view) }
        tap(view, "Everything")
        follow(view)
        tap(view, "Save the tables")
        follow(view) { "The file was saved." in words(view) }
        assertEquals(listOf(demoToday.minusDays(364) to demoToday), export.saved)
        tap(view, "Save the summary")
        follow(view) { words(view).any { it.startsWith("The file could not be saved.") } }
        assertEquals(2, export.saved.size)

        val plans = DemoPlans()
        show(Shot("trip") { Demo(Opening(page = Page.BODY_CLOCK, sheet = Sheet.TRIP), DemoDay.YEAR, plans = plans) })
        settle()
        type(window("Where are you going?"), "japan")
        settle()
        shoot(window("Where are you going?"), "trip-sheet")
        tap(window("Where are you going?"), "Tokyo")
        settle()
        tap(window("Where are you going?"), "Your first day there")
        settle()
        shoot(window("Use this day"), "trip-day")
        tap(window("Use this day"), "Use this day")
        settle()
        tap(window("Where are you going?"), "Make the plan")
        follow(view) { "Change trip" in words(view) }
        assertEquals(com.openband.app.model.Trip(demoToday, demoZone, java.time.ZoneId.of("Asia/Tokyo")), plans.kept.value)
        assertTrue("${words(view)}", words(view).none { it.startsWith("Coffee until") })
        assertTrue("${words(view)}", "Tokyo, from Wed 18 Mar. 9 hours ahead of home." in words(view))
        shoot(activity, "clock-trip")
        scrollers(view).maxBy { it.size.height }.config[SemanticsActions.ScrollBy].action!!(0f, 100_000f)
        follow(view)
        shoot(activity, "clock-trip-end")
        tap(view, "Change trip")
        settle()
        tap(window("Where are you going?"), "Your first day back home, if you know it")
        settle()
        tap(window("Use this day"), "Use this day")
        settle()
        shoot(window("Where are you going?"), "trip-sheet-full")
        tap(window("Where are you going?"), "Make the plan")
        follow(view) { "This trip is so short that keeping your home times is usually better." in words(view) }
        assertEquals(demoToday.plusDays(1), plans.kept.value?.back)
        shoot(activity, "clock-trip-short")
        show(Shot("tonight away") { Demo(Opening(page = Page.SLEEP_NEED), DemoDay.YEAR, plans = plans, haptics = DemoHaptics(alarm = null)) })
        follow(view) { "When to go to bed" in words(view) }
        assertTrue("${words(view)}", "Your usual time to get up is from home, so there is no bedtime while you are away. Set an alarm to see one." in words(view))
        show(Shot("tile away") { Demo(day = DemoDay.YEAR, plans = plans) })
        follow(view) { "Trip to Tokyo" in words(view) }
        assertTrue("${words(view)}", "Trip to Tokyo" in words(view))
        show(Shot("trip once more") { Demo(Opening(page = Page.BODY_CLOCK), DemoDay.YEAR, plans = plans) })
        follow(view) { "Remove trip" in words(view) }
        tap(view, "Remove trip")
        follow(view) { "Plan a trip" in words(view) }
        assertNull(plans.kept.value)
        show(Shot("delete reading") { Demo(Opening(page = Page.READINGS), DemoDay.YEAR, measurements = kept) })
        follow(view) { "121/78" in words(view) }
        val all = kept.all.value.size
        tap(view, "Delete 121/78 mmHg, Wed 18 Mar, 08:10")
        follow(view) { "121/78" !in words(view) }
        assertEquals("Both halves go", all - 2, kept.all.value.size)
        follow(view) { "Undo" in words(view) }
        tap(view, "Undo")
        follow(view) { "121/78" in words(view) }
        assertEquals(all, kept.all.value.size)
        listOf("route-card" to Opening(Tab.STRAIN), "health-outside" to Opening(Tab.HEALTH), "today-outside" to Opening(), "links" to Opening(page = Page.HEALTH_CONNECT), "timeline-taps" to Opening(page = Page.TIMELINE)).forEach { (name, opening) ->
            show(Shot("$name end") { outside(opening) })
            follow(view)
            scrollers(view).maxBy { it.size.height }.config[SemanticsActions.ScrollBy].action!!(0f, if (name == "route-card") 1500f else 100_000f)
            follow(view)
            shoot(activity, "$name-end")
        }
    }

    /** Food, medicine, the cycle log and training, tapped through. */
    private fun logsAndPlans(activity: ComponentActivity, show: (Shot) -> Unit) {
        val view = activity.window.decorView
        val foods = DemoFood()
        show(Shot("add food") { Demo(Opening(sheet = Sheet.ADD), DemoDay.YEAR, foods = foods) })
        settle()
        tap(window(MORE), "Add food")
        settle()
        type(window("What did you have?"), "Rice and beans")
        settle()
        tap(window("What did you have?"), "Save")
        follow(view) { "Rice and beans" in words(view) }
        val added = foods.all.value.single()
        assertEquals("Rice and beans", added.what)
        assertNull("Nothing is made up", added.numbers)
        assertTrue("1 meal, no calories given." in words(view))
        tap(view, "Rice and beans")
        settle()
        shoot(window("Change this meal"), "food-sheet")
        tap(window("Change this meal"), "Delete this meal")
        follow(view) { "Undo" in words(view) }
        assertEquals(0, foods.all.value.size)
        tap(view, "Undo")
        follow(view) { "Rice and beans" in words(view) }
        assertEquals(1, foods.all.value.size)

        val medicines = demoMedicines()
        show(Shot("doses") { Demo(goTo = Place.MEDICINE, day = DemoDay.YEAR, medicines = medicines) })
        follow(view) { "1 of 3 answered today." in words(view) }
        tap(view, "Skipped, Example tablets at 20:00")
        follow(view) { "2 of 3 answered today." in words(view) }
        assertEquals(DoseAnswer(2, demoToday, LocalTime.of(20, 0), false), medicines.answers.value.last())
        tap(view, "Skipped, Example tablets at 20:00")
        follow(view) { "1 of 3 answered today." in words(view) }
        assertEquals("Taken back, it is not answered again", 0, medicines.answers.value.count { it.medicineId == 2L && it.date == demoToday })
        val before = medicines.answers.value.size
        tap(view, "Nose spray, taken now")
        follow(view) { medicines.answers.value.size > before }
        assertTrue(medicines.answers.value.last().let { it.medicineId == 3L && it.taken })
        tap(view, "Day before")
        follow(view) { words(view).any { it.contains("answered on Tue 17 Mar.") } }

        val cycle = demoCycle(false)
        show(Shot("turn on") { Demo(Opening(sheet = Sheet.PROFILE), DemoDay.YEAR, cycle = cycle) })
        settle()
        tap(window("About you"), "Cycle log")
        follow(view) { "Turn it on" in words(view) }
        assertTrue("Off, it shows nothing of what was logged", words(view).none { it.startsWith("Day 13") })
        tap(view, "Turn it on")
        follow(view) { "Day 13" in words(view) }
        tap(view, "Light")
        follow(view) { cycle.all.value.any { it.date == demoToday } }
        assertEquals(CycleDay(demoToday, Bleeding.LIGHT), cycle.all.value.last())
        settle()
        tap(view, "Light")
        follow(view) { cycle.all.value.none { it.date == demoToday } }
        assertTrue(cycle.all.value.none { it.date == demoToday })
        tap(view, "Sat 7 Mar, heavy bleeding, symptoms")
        follow(view) { "Saturday 7 March" in words(view) }
        assertTrue("${words(view)}", "Saturday 7 March" in words(view))
        shoot(activity, "cycle-day")
        tap(view, "Delete the whole cycle log")
        tap(window("Keep it"), "Delete it")
        follow(view) { "Tap a day to log it." in words(view) }
        assertEquals(0, cycle.all.value.size)

        val export = DemoExport()
        show(Shot("tick") { Demo(Opening(page = Page.EXPORT), cycle = demoCycle(), export = export) })
        follow(view) { "With your cycle log" in words(view) }
        tap(view, "Save the tables")
        follow(view) { "The file was saved." in words(view) }
        toggle(view, "With your cycle log")
        settle()
        tap(view, "Save the tables")
        settle { export.cycle.size == 2 }
        tap(view, "Save the dashboard")
        settle { export.dashboards == 1 }
        assertEquals(1, export.dashboards)
        assertEquals("Only after ticking it", listOf(false, true), export.cycle)

        val training = DemoTraining()
        val log = DemoLog()
        val lifts = DemoStrength()
        show(Shot("start a plan") { Demo(Opening(page = Page.TRAINING), DemoDay.FEW, training = training, log = log, lifts = lifts) })
        follow(view) { "Strength three days a week" in words(view) }
        tap(view, "Strength three days a week")
        settle()
        tap(window("Week 1 starts on"), "Mon 16 Mar")
        settle()
        shoot(window("Week 1 starts on"), "training-starter-sheet")
        tap(window("Week 1 starts on"), "Start this plan")
        follow(view) { "Today: Full body B" in words(view) }
        assertEquals(listOf("Full body A", "Full body B"), training.routines.value.map { it.name })
        assertEquals(24, training.plan.value?.sessions?.size)
        tap(view, "Easier day")
        follow(view) { training.choices.value.isNotEmpty() }
        assertEquals(mapOf(demoToday to PlanChoice.EASIER), training.choices.value)
        follow(view)
        tap(view, "Start Full body B")
        follow(view) { "Easier day: one set less of each" in words(view) }
        assertTrue("${words(view)}", "0 of 2 sets done. 6 reps, weight up to you" in words(view))
        assertEquals("Nothing is logged by starting", 0, lifts.all.value.size)
        shoot(activity, "workout-routine-easier")
        tap(view, "Deadlift, log a set")
        settle()
        tap(window("Add a set"), "Save set")
        follow(view) { "1 of 2 sets done. 6 reps, weight up to you" in words(view) }
        assertEquals("Deadlift", lifts.all.value.single().exercise)

        val own = demoTraining()
        show(Shot("end a plan") { Demo(Opening(page = Page.TRAINING), DemoDay.YEAR, training = own) })
        follow(view) { "End this plan" in words(view) }
        tap(view, "End this plan")
        tap(window("Keep it"), "End it")
        follow(view) { "Pick a plan" in words(view) }
        assertNull(own.plan.value)
        assertEquals("Routines stay", 3, own.routines.value.size)
        tap(view, "Your own plan")
        settle()
        tap(window("Your own plan"), "Tuesday")
        settle()
        tap(window("For 8 weeks"), "Full body A")
        settle()
        shoot(window("For 8 weeks"), "training-own-sheet")
        tap(window("For 8 weeks"), "Save")
        follow(view) { own.plan.value != null }
        assertEquals(mapOf(DayOfWeek.TUESDAY to DayPick(1)), picksOf(own.plan.value!!))

        listOf("food" to Page.FOOD, "medicine" to Page.MEDICINE, "cycle" to Page.CYCLE, "training" to Page.TRAINING, "today-logs" to null).forEach { (name, page) ->
            show(Shot("$name end") { logs(Opening(page = page)) })
            follow(view)
            scrollers(view).maxBy { it.size.height }.config[SemanticsActions.ScrollBy].action!!(0f, 100_000f)
            follow(view)
            shoot(activity, "$name-end")
        }
    }

    private fun toggle(root: View, label: String) {
        fun walk(n: SemanticsNode): List<SemanticsNode> = listOf(n) + n.children.flatMap(::walk)
        roots(root).flatMap { walk(it.semanticsOwner.rootSemanticsNode) }.first { n -> n.config.getOrNull(SemanticsProperties.ToggleableState) != null && n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true }
            .config[SemanticsActions.OnClick].action!!.invoke()
    }

    private fun compare(activity: ComponentActivity, show: (Shot) -> Unit) {
        val view = activity.window.decorView
        show(Shot("compare") { Demo(Opening(page = Page.TRENDS), DemoDay.YEAR, profile = athlete) })
        follow(view) { "Compare with" in words(view) }
        tap(view, "30 days")
        // The first one with this name is what the page is about, the last is what to compare it with.
        tapLast(view, "Recovery")
        follow(view) { "Compared with" in words(view) }
        assertTrue("${words(view)}", words(view).any { it.contains("sleep and recovery were both above or both below their averages.") })
        shoot(activity, "trends-compared")
        tap(view, "Recovery")
        follow(view) { "Compare with" in words(view) }
        assertTrue("A measure is never compared with itself", "Compare with" in words(view))
    }

    /** Pictures of the lower half of the long pages, for looking at. */
    private fun ends(activity: ComponentActivity, show: (Shot) -> Unit) {
        val view = activity.window.decorView
        val long = listOf("today" to Opening(), "health-tab" to Opening(Tab.HEALTH), "stress" to Opening(page = Page.STRESS), "report" to Opening(page = Page.REPORT), "tonight" to Opening(page = Page.SLEEP_NEED), "sleep" to Opening(Tab.SLEEP), "strain" to Opening(Tab.STRAIN))
        listOf(DemoDay.YEAR to athlete, DemoDay.FEW to blank).forEach { (day, profile) ->
            long.forEach { (name, opening) ->
                show(Shot("$name end") { Demo(opening, day, profile = profile) })
                follow(view)
                scrollers(view).maxBy { it.size.height }.config[SemanticsActions.ScrollBy].action!!(0f, 100_000f)
                follow(view)
                shoot(activity, "$name-${day.name.lowercase()}-end")
            }
        }
    }

    private fun scrollers(root: View): List<SemanticsNode> {
        fun walk(n: SemanticsNode): List<SemanticsNode> = listOf(n).filter { it.config.getOrNull(SemanticsActions.ScrollBy) != null } + n.children.flatMap(::walk)
        fun views(v: View): List<View> = listOf(v) + ((v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).flatMap { views(g.getChildAt(it)) } } ?: emptyList())
        return views(root).filterIsInstance<RootForTest>().flatMap { walk(it.semanticsOwner.rootSemanticsNode) }
    }

    /** A restore needs a second yes, and saying no changes nothing. */
    private fun tapBackup(activity: ComponentActivity, show: (Shot) -> Unit) {
        val backups = DemoBackups()
        show(Shot("restore") { Demo(Opening(page = Page.BACKUP), backups = backups) })
        tap(window("Save a copy"), "Save a copy")
        settle { "The copy was saved." in words(activity.window.decorView) }
        assertEquals(demoNow, backups.lastSavedMs.value)
        tap(window("Choose a file"), "Choose a file")
        tap(window("Keep what I have"), "Keep what I have")
        settle()
        assertEquals(0, backups.restores)
        tap(window("Choose a file"), "Choose a file")
        tap(window("Replace with this copy"), "Replace with this copy")
        settle { "The copy was restored." in words(activity.window.decorView) }
        assertEquals(1, backups.restores)
    }

    /** The store is read on a background thread, so this waits in real time, for up to five seconds. */
    private fun settle(done: () -> Boolean = { true }) {
        val giveUpAt = System.nanoTime() + 5_000_000_000
        var rounds = 0
        while (rounds++ < 10 || (!done() && System.nanoTime() < giveUpAt)) {
            shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS)
            Thread.sleep(20)
        }
    }

    private fun tap(activity: ComponentActivity, label: String) = tap(activity.window.decorView, label)

    private fun tap(root: View, label: String) {
        fun find(node: SemanticsNode): SemanticsNode? =
            node.children.firstNotNullOfOrNull(::find)
                ?: node.takeIf { n -> (n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true || n.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true) && n.config.getOrNull(SemanticsActions.OnClick) != null }
        val node = roots(root).firstNotNullOfOrNull { find(it.semanticsOwner.rootSemanticsNode) } ?: error("No button $label")
        node.config[SemanticsActions.OnClick].action!!.invoke()
    }

    private fun tapLast(root: View, label: String) {
        fun walk(n: SemanticsNode): List<SemanticsNode> = listOf(n) + n.children.flatMap(::walk)
        roots(root).flatMap { walk(it.semanticsOwner.rootSemanticsNode) }.last { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true && n.config.getOrNull(SemanticsActions.OnClick) != null }
            .config[SemanticsActions.OnClick].action!!.invoke()
    }

    /** Everything a screen reader would find. */
    private fun words(root: View): Set<String> {
        val found = mutableSetOf<String>()
        fun walk(node: SemanticsNode) {
            node.config.getOrNull(SemanticsProperties.Text)?.forEach { found += it.text }
            node.children.forEach(::walk)
        }
        roots(root).forEach { walk(it.semanticsOwner.unmergedRootSemanticsNode) }
        return found
    }

    private fun roots(view: View): List<RootForTest> =
        listOfNotNull(view as? RootForTest) + ((view as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { roots(g.getChildAt(it)) } } ?: emptyList())
}
