package com.openband.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.openband.app.model.*
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Walks through the screens with the real scores and storage. Everyone in it is made up. Pictures go to build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h840dp-xhdpi")
class ScreensWithRealScoresTest {
    private val app get() = RuntimeEnvironment.getApplication() as OpenBandApplication
    private val oldZone = TimeZone.getDefault()

    /** In a time zone where it is afternoon, so that today always has a finished night. */
    @Before fun start() = runBlocking {
        makeIt(15)
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        app.store.deleteEverything()
    }

    /** Moves the time zone until the clock there shows about [hour]. */
    private fun makeIt(hour: Int) {
        val ahead = hour - Instant.now().atZone(ZoneOffset.UTC).hour
        TimeZone.setDefault(TimeZone.getTimeZone(ZoneOffset.ofHours(if (ahead > 14) ahead - 24 else ahead)))
    }

    @After fun end() = TimeZone.setDefault(oldZone)

    private fun settle() = repeat(12) {
        shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS)
        Thread.sleep(25)
    }

    /**
     * @param stopsAt hour at which today's recording ends
     * @param worn which of the past days, counted back from today, were worn in the daytime
     * @param still without any effort
     */
    private fun seed(nights: Int, stopsAt: Int = 24, worn: (Int) -> Boolean = { true }, still: Boolean = false) = runBlocking {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now()
        val random = Random(1)
        fun at(date: LocalDate, hour: Int) = date.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
        val now = System.currentTimeMillis()
        fun rate(from: Long, to: Long, bpm: Int, spread: Int) = (from until minOf(to, now) step 5_000).mapIndexed { i, t ->
            val b = bpm + i / 60 % 3
            HeartSample(t, b, List(5) { 60_000 / b + random.nextInt(-spread, spread + 1) })
        }
        app.store.saveProfile(UserProfile(birthYear = 1990))
        for (back in nights - 1 downTo 0) {
            val date = today.minusDays(back.toLong())
            app.band.store.saveDaily(DailyMetrics(date, coverage = 0.01))
            val resting = if (nights > 28) 50 + back / 6 else 54
            val night = rate(at(date.minusDays(1), 23), at(date, 7), resting, 45)
            val end = if (back == 0) minOf(stopsAt, 23) else 23
            app.band.store.addSamples(
                when {
                    !worn(back) -> night
                    still -> night + rate(at(date, 7), at(date, end), 70, 25)
                    else -> night + rate(at(date, 7), at(date, 11), 78, 25) +
                        rate(at(date, 11), at(date, 12), if (back % 3 == 0) 150 else 82, 8) + rate(at(date, 12), at(date, end), 76, 30)
                },
            )
        }
        // As after an update with new rules, because only recent days are scored otherwise.
        app.getSharedPreferences("scores", Context.MODE_PRIVATE).edit().putInt("engine_version", 1).commit()
        app.updateScores()
        val days = app.store.daily(today.minusDays(60), today).first()
        assertTrue("Only ${days.count { it.sleep != null }} of $nights nights were found", days.count { it.sleep != null } >= nights)
    }

    private fun roots(view: View): List<RootForTest> =
        listOfNotNull(view as? RootForTest) + if (view is ViewGroup) (0 until view.childCount).flatMap { roots(view.getChildAt(it)) } else emptyList()

    private fun SemanticsNode.all(): List<SemanticsNode> = listOf(this) + children.flatMap { it.all() }
    private fun SemanticsNode.words() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()

    private inner class Phone(place: Place = Place.TODAY) {
        private val controller = Robolectric.buildActivity(MainActivity::class.java, PhoneReminders.openAt(app, place)).setup().also { settle() }
        /** The sheet over the page, which is a window of its own, before the page. */
        private val nodes get() = (WindowInspector.getGlobalWindowViews().reversed() + controller.get().window.decorView).distinct().flatMap(::roots).flatMap { it.semanticsOwner.rootSemanticsNode.all() }
        fun texts() = nodes.flatMap { it.words() }

        fun tap(label: String) {
            val node = nodes.firstOrNull { n -> n.config.getOrNull(SemanticsActions.OnClick) != null && n.words().any { it == label } }
            assertNotNull("No \"$label\" to tap in ${texts()}", node)
            node!!.config[SemanticsActions.OnClick].action!!()
            settle()
        }

        /** Opens a page by its row in the list of everything. */
        fun go(label: String) { tap("Everything else"); tap(label) }

        /** Draws the whole page, by scrolling down in steps. */
        fun look(name: String): List<String> {
            val view = controller.get().window.decorView
            for (part in 0..1) {
                val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                view.draw(Canvas(bitmap))
                File("build/screens").apply { mkdirs() }.resolve("$name-$part.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                if (part == 0) {
                    nodes.firstOrNull { it.config.getOrNull(SemanticsActions.ScrollBy) != null && it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null }
                        ?.config?.get(SemanticsActions.ScrollBy)?.action?.invoke(0f, 1300f)
                    settle()
                }
            }
            return texts()
        }

        fun close() { controller.pause().stop().destroy() }
    }

    private fun walk(prefix: String): Map<String, List<String>> {
        val phone = Phone()
        val seen = mutableMapOf<String, List<String>>()
        fun look(name: String) { seen[name] = phone.look("$prefix-$name") }
        phone.tap("Look at past days")
        look("glance"); phone.go("Heart rate"); look("heart"); phone.tap("Back"); phone.go("All of today"); look("today")
        phone.go("Sleep tonight"); look("sleep-tonight"); phone.tap("Back")
        phone.go("Health"); look("health")
        phone.tap(STRESS_NOTE.first { it in phone.texts() }); look("stress"); phone.tap("Back")
        phone.go("Fitness"); look("fitness"); phone.tap("Back")
        phone.go("Your week"); look("report"); phone.tap("Back")
        phone.go("Energy"); look("energy"); phone.tap("Back")
        phone.go("Strain"); look("strain")
        phone.go("Training load"); look("load"); phone.tap("Back")
        phone.go("Your day"); look("timeline"); phone.tap("Back")
        phone.go("Sleep"); look("sleep")
        phone.close()
        return seen
    }

    /** What the person brings in, counts and logs, through the real storage. */
    private fun seedExtras() = runBlocking {
        val hour = Instant.now().toEpochMilli() / 3_600_000 * 3_600_000
        app.band.measurements.addMeasurements(listOf(1 to 900.0, 2 to 600.0).map { (back, n) -> Measurement(hour - back * 3_600_000L, MeasurementKind.STEPS, n, "phone") })
        val store = app.band.store
        val gym = (store as WorkoutLogStore).saveLoggedWorkout(LoggedWorkout(hour - 7_200_000, hour - 3_600_000, "Strength"))
        (store as StrengthStore).saveSet(StrengthSet(gym, "Bench press", 8, 42.5, hour - 7_000_000))
        // Yesterday is imported too, next to a night of our own that says something else.
        val (before, last) = LocalDate.now().minusDays(2) to LocalDate.now().minusDays(1)
        val csv = "Cycle start time,Cycle end time,Cycle timezone,Recovery score %,Day Strain,Sleep onset,Wake onset,Asleep duration (min)\n" +
            "2026-01-31 23:30:00,2026-02-01 23:10:00,UTCZ,50,10.5,2026-01-31 23:30:00,2026-02-01 07:00:00,400\n" +
            "$before 23:30:00,$last 23:10:00,UTC${ZoneId.systemDefault().rules.getOffset(Instant.now())},11,20.9,$before 23:30:00,$last 04:00:00,222\n"
        val cycle = "$before 23:30:00,$last 23:10:00,UTC${ZoneId.systemDefault().rules.getOffset(Instant.now())}"
        val nap = "Cycle start time,Cycle end time,Cycle timezone,Sleep onset,Wake onset,Asleep duration (min),Nap\n$cycle,$last 14:00:00,$last 14:30:00,25,true\n"
        val answer = "Cycle start time,Cycle end time,Cycle timezone,Question text,Answered yes,Notes\n$cycle,Had caffeine late?,true,\n"
        fun days() = runBlocking { app.updateScores(); app.store.daily(LocalDate.now().minusDays(60), LocalDate.now().minusDays(1)).first() }
        val ours = days()
        assertTrue((store as ImportStore).importHistory(listOf(csv, nap, answer).map { text -> { text.byteInputStream() } }) is ImportResult.Imported)
        assertEquals("Whoop's figures changed ours", ours, days())
        // Only the AI model decides what is worth remembering, so this is put there as it would be.
        (store as PersonalStore).savePersonal(PersonalItem(PersonalKind.ABOUT_ME, hour, """{"text":"I work night shifts"}"""))
    }

    private fun walkExtras(prefix: String): Map<String, List<String>> {
        seedExtras()
        val phone = Phone()
        val seen = mutableMapOf<String, List<String>>()
        fun look(name: String) { seen[name] = phone.look("$prefix-$name") }
        phone.tap("Look at past days")
        phone.go("Steps"); look("steps"); phone.tap("Back")
        phone.go("Strength log"); look("strength"); phone.tap("Back")
        phone.go("Whoop history"); look("import"); phone.tap("See it in trends"); look("trends"); phone.tap("Back")
        phone.go("Your week"); look("report"); phone.tap("Back")
        phone.go("Sleep"); phone.tap("Day before"); look("sleep"); phone.go("Strain"); phone.tap("Day before"); look("strain")
        phone.go("AI setup"); look("remembered")
        phone.close()
        return seen
    }

    /** Habits, goals, rest, water, weight and reminders, tapped where possible. */
    private fun walkPlans(prefix: String): Map<String, List<String>> {
        val today = LocalDate.now()
        val monday = today.minusDays(today.dayOfWeek.value - 1L)
        val habit = runBlocking {
            app.plans.saveHabit(Habit("No phone in bed", 1)).also {
                app.plans.saveGoal(Goal(GoalKind.HABIT, 1.0, 1, 1, it))
                app.plans.saveGoal(Goal(GoalKind.SLEEP_MIN, 420.0, 7, 1))
            }
        }
        val phone = Phone()
        val seen = mutableMapOf<String, List<String>>()
        fun look(name: String) { seen[name] = phone.look("$prefix-$name") }
        phone.tap("Look at past days")
        phone.go("Goals and habits"); phone.tap("Yes"); look("plans")
        assertEquals(listOf(HabitAnswer(habit, today, true)), runBlocking { app.plans.habitAnswers(monday, today).first() })
        phone.tap("Start resting today"); phone.tap("Keep these days out of what is usual for you"); look("rest")
        assertEquals(listOf(RestPeriod(today, null, true)), runBlocking { app.plans.rests().first() }.map { it.copy(id = 0) })
        phone.tap("Back"); phone.go("Strain"); look("strain-rest")
        phone.go("Goals and habits"); phone.tap("Remove"); phone.tap("Back")
        assertTrue(runBlocking { app.plans.rests().first() }.isEmpty())
        phone.go("Water")
        repeat(2) { phone.tap(phone.texts().first { it.startsWith("Glass") }) }
        look("water")
        phone.tap(phone.texts().first { it.startsWith("Delete ") }); look("water-less"); phone.tap("Back")
        phone.go("Weight"); look("weight"); phone.close()
        Phone(Place.SLEEP_NEED).run { tap("Look at past days"); seen["opened"] = texts(); close() }
        return seen
    }

    /** What the phone adds: a route, use before bed, a trip, and a tap on the band. */
    private fun walkPhone(prefix: String): Map<String, List<String>> {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now()
        fun at(date: LocalDate, hour: Int, minute: Int = 0) = date.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
        runBlocking {
            app.store.saveProfile(app.store.profile().first().copy(birthYear = 1990, sex = Sex.MALE, heightCm = 180.0, weightKg = 75.0))
            app.workoutLog.saveLoggedWorkout(LoggedWorkout(at(today, 11), at(today, 12), "Running"))
            app.updateScores()
            // About 2.8 m every second, to the north.
            app.routes.add((0 until 3000).map { RoutePoint(at(today, 11, 2) + it * 1000L, 51.0 + it * 2.5e-5, -114.0, 5.0) })
            val evening = today.minusDays(1)
            app.band.measurements.addMeasurements(
                listOf(at(evening, 12) to 0.0, at(evening, 22) to 1.0, at(evening, 22, 30) to 0.0).map { (t, v) -> Measurement(t, MeasurementKind.PHONE_IN_USE, v, "phone") } +
                    Measurement(at(today, 14, 5), MeasurementKind.TAP, 1.0, "band"),
            )
        }
        // As if this version had been opened before the tap.
        app.getSharedPreferences("screens", 0).edit().putLong("marks from", at(today, 0)).commit()
        val phone = Phone()
        val seen = mutableMapOf<String, List<String>>()
        fun look(name: String) { seen[name] = phone.look("$prefix-$name") }
        phone.tap("Look at past days")
        phone.go("Calories"); look("calories"); phone.tap("Back")
        phone.go("Body clock"); look("clock"); phone.tap("Back")
        phone.go("Phone before bed"); look("bed"); phone.tap("Back")
        phone.go("Your day"); look("day"); phone.tap("Back")
        phone.go("Export"); look("export"); phone.tap("Back")
        phone.go("Health Connect"); look("links"); phone.tap("Back")
        phone.go("Strain"); look("strain")
        phone.close()
        return seen
    }

    /** What the person logs about food, medicine, training and the cycle, in the real database. */
    private fun walkLogs(prefix: String): Map<String, List<String>> {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now()
        val now = System.currentTimeMillis()
        val midnight = today.atStartOfDay(zone).toInstant().toEpochMilli()
        val medicine = runBlocking {
            app.store.addJournalEntry(JournalEntry(midnight, JournalKind.MEAL, 1.0, "Toast"))
            app.foods.saveFood(FoodEntry(midnight + 1, "Oats", FoodNumbers(kcal = 350.0, proteinG = 12.0)))
            app.training.saveRoutine(Routine("Push", listOf(RoutineExercise("Bench press", 3, 8, 42.5)), now))
            for (back in listOf(100L, 72L, 43L, 15L)) app.cycle.saveCycleDay(CycleDay(today.minusDays(back), Bleeding.MEDIUM))
            app.medicines.saveMedicine(Medicine("Vitamin D", "one", listOf(java.time.LocalTime.MIDNIGHT), addedMs = now))
        }
        val phone = Phone(Place.MEDICINE)
        val seen = mutableMapOf<String, List<String>>()
        fun look(name: String) { seen[name] = phone.look("$prefix-$name") }
        phone.tap("Look at past days"); look("medicine"); phone.tap("Taken")
        assertEquals(listOf(DoseAnswer(medicine, today, java.time.LocalTime.MIDNIGHT, true)), runBlocking { app.medicines.doses(today, today).first() })
        phone.tap("Back"); phone.go("All of today"); look("today")
        phone.go("Food"); look("food"); phone.tap("Back")
        app.cycle.setOn(true); settle()
        phone.go("Cycle log"); look("cycle"); phone.tap("Back")
        phone.go("Training"); look("training"); phone.tap("Start Push"); look("workout")
        val running = runBlocking { app.workoutLog.runningWorkout().first()!! }
        val lifts = app.band.store as StrengthStore
        assertEquals("Push", runBlocking { app.training.routineOf(running.id).first() }?.name)
        assertEquals("Nothing counts before it is confirmed", 0, runBlocking { lifts.setsOf(running.id).first() }.size)
        phone.tap("Bench press, set done"); look("set")
        assertEquals(listOf(8 to 42.5), runBlocking { lifts.setsOf(running.id).first() }.map { it.reps to it.weightKg })
        phone.close()
        return seen
    }

    /** One test, because Compose stops redrawing on a second simulated phone. */
    @Test fun `the new screens show the real scores, or say what is missing`() {
        seed(45)
        var seen = walk("full")
        fun has(screen: String, vararg texts: String) = texts.forEach { t ->
            assertTrue("\"$t\" is not on $screen: ${seen[screen]}", seen.getValue(screen).any { t in it })
        }
        has("glance", "Out of 100", "8h 00m", "Aim for")
        has("heart", "Lowest", "Highest", "Earlier days", "Resting")
        has("today", "Out of 100", "In bed by")
        has("sleep-tonight", "is what you need tonight.", "To wake up at 07:00, your usual time.")
        has("health", "Going down", "In your usual range")
        has("stress", "on average", "Asleep", "Moving or exercising")
        has("strain", "Aim for")
        has("energy", "right now", "Highest around")
        has("load", "than usual".takeIf { "About as much as usual." !in seen.getValue("load") } ?: "About as much as usual.", "Strain, last four weeks")
        has("timeline", "8h 00m asleep, until 07:00", "Morning workout")
        has("fitness", "Your resting heart rate is going down.")
        has("report", "7 of 7 days", "2 workouts")
        seen = walkExtras("extras")
        has("steps", "1,500", "steps so far today")
        has("import", "2 days from Whoop.", "1 Feb 2026")
        has("trends", "from Whoop")
        has("report", "From Whoop", "20.9")
        has("sleep", "From Whoop", "3h 42m", "8h 00m", "14:00", "Had caffeine late?")
        has("strain", "From Whoop", "20.9")
        has("strength", "Bench press", "42.5 kg x 8")
        has("remembered", "I work night shifts", "What it remembers about you goes with every message.")

        seen = walkPlans("plans")
        has("plans", "1 of 2 goals reached this week.", "Sleep 7h 00m or more", "Reached: 1 day, and you wanted 1")
        has("rest", "You are resting.", "Goals and the strain to aim for are paused.")
        has("strain-rest", "You are resting, so there is no strain to aim for.")
        has("water", "Delete ")
        assertEquals("One of the two glasses stays", 1, seen.getValue("water-less").count { it.startsWith("Delete ") })
        assertEquals("Two glasses were logged", 2, seen.getValue("water").count { it.startsWith("Delete ") })
        has("weight", "Log your weight now and then.")
        has("opened", "is what you need tonight.")

        seen = walkPhone("phone")
        has("calories", "kcal burned, roughly")
        has("clock", "Coffee until")
        has("bed", "30 min")
        has("day", "You tapped your band", "Say what it was")
        has("export", "Take your data with you.")
        has("links", "Health Connect")
        has("strain", "km")

        seen = walkLogs("logs")
        has("medicine", "Vitamin D", "Not answered")
        assertTrue("The cycle log shows while it is off", seen.getValue("today").none { "ycle" in it })
        has("food", "At least", "350", "Toast", "Oats")
        has("cycle", "Next start", "Not for avoiding or planning a pregnancy")
        has("training", "Push", "Start running")
        has("workout", "0 of 3 sets done")
        has("set", "1 of 3 sets done")

        runBlocking { app.store.deleteEverything() }
        assertTrue("Deleting everything leaves plans behind", runBlocking { app.plans.habits().first().isEmpty() && app.plans.goals().first().isEmpty() })
        seed(3)
        seen = walk("three")
        has("glance", "3 of 7 nights")
        has("today", "3 of 7 nights")
        has("sleep-tonight", "It learns your usual time after a few nights")
        has("health", "Usual range: 3 of 7 nights")
        has("stress", "Stress starts after 7 nights")
        has("fitness", "Fitness starts after 7 nights")
        has("report", "Not enough days to compare with the week before.")
        has("energy", "3 of 7 nights")
        has("load", "Training load starts after 20 days")

        // Too little in the last week, although the month has enough days.
        startOver { seed(29, worn = { it !in listOf(2, 3, 4, 5, 10, 11) }) }
        seen = walk("away")
        has("load", "Nothing to compare right now.", "5 of the last 7 days")

        startOver { seed(29, still = true) }
        assertEquals(setOf(0.0), runBlocking { app.store.daily(LocalDate.now().minusDays(28), LocalDate.now()).first() }.map { it.strain }.toSet())
        seen = walk("still")
        has("load", "Your days had no strain worth counting")
        has("strain", "there is no range to aim for yet")
        assertTrue("${seen["glance"]}", seen.getValue("glance").none { "Aim for" in it })

        makeIt(20)
        startOver { seed(10, stopsAt = 14) }
        seen = walk("stopped")
        has("energy", "at 14:00.", "Nothing recorded since then.")
        assertTrue("${seen["energy"]}", seen.getValue("energy").none { "right now" in it })
    }

    private fun startOver(seed: () -> Unit) { runBlocking { app.store.deleteEverything() }; seed() }

    private companion object {
        val STRESS_NOTE = listOf("Average so far", "3 of 7 nights so far")
    }
}
