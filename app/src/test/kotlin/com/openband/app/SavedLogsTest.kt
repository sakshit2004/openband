package com.openband.app

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.ContextWrapper
import com.openband.app.model.*
import java.io.ByteArrayOutputStream
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.util.zip.ZipInputStream
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Food, medicine, cycle, routines and plans in the real database. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SavedLogsTest {
    private val app get() = RuntimeEnvironment.getApplication() as OpenBandApplication
    private val day = LocalDate.of(2026, 1, 5) // A Monday.
    private val eight = LocalTime.of(8, 0)

    @Before fun startEmpty() = runBlocking { app.store.deleteEverything() }

    private suspend fun rows(kind: String) = (app.band.store as PersonalStore).personal(kind).first()
    private suspend fun foods() = app.foods.foods(0, 1_000).first()

    @Test fun `a meal is one thing in the journal and in the food log`() = runBlocking {
        app.store.addJournalEntry(JournalEntry(1, JournalKind.MEAL, 1.0, "Toast"))
        app.store.addJournalEntry(JournalEntry(2, JournalKind.CAFFEINE, 80.0))
        val toast = foods().single()
        assertEquals("Toast" to null, toast.what to toast.numbers)

        val numbers = FoodNumbers(kcal = 250.0, from = NumbersFrom.ESTIMATE)
        assertEquals(toast.id, app.foods.saveFood(toast.copy(numbers = numbers)))
        assertEquals(toast.copy(numbers = numbers), foods().single())

        val moved = app.foods.saveFood(FoodEntry(5, "Toast with egg", numbers.copy(proteinG = 12.0), toast.id))
        assertEquals(FoodEntry(5, "Toast with egg", numbers.copy(proteinG = 12.0), moved), foods().single())
        assertEquals(1, rows(PersonalKind.FOOD).size)
        assertEquals(listOf("Toast with egg"), app.store.journal(0, 1_000).first().filter { it.kind == JournalKind.MEAL }.map { it.note })

        app.foods.saveFood(foods().single().copy(numbers = null))
        assertEquals(null, foods().single().numbers)
        app.foods.saveFood(foods().single().copy(numbers = numbers))
        app.store.deleteJournalEntry(moved)
        assertTrue(foods().isEmpty())
        assertTrue(rows(PersonalKind.FOOD).isEmpty())
    }

    @Test fun `a dose has one answer, and goes with its medicine`() = runBlocking {
        val medicine = Medicine("A \"b\"", "half", listOf(eight, LocalTime.of(23, 30)), setOf(DayOfWeek.MONDAY), 5)
        val id = app.medicines.saveMedicine(medicine)
        val other = app.medicines.saveMedicine(Medicine("When needed", addedMs = 6))
        assertEquals(medicine.copy(id = id), app.medicines.medicines().first().first())
        app.medicines.answerDose(id, day, eight, false)
        app.medicines.answerDose(id, day, eight.plusSeconds(20), true)
        app.medicines.answerDose(other, day, eight, true)
        assertEquals(listOf(DoseAnswer(id, day, eight, true), DoseAnswer(other, day, eight, true)), app.medicines.doses(day, day).first().sortedBy { it.medicineId })
        app.medicines.answerDose(other, day, eight, null)
        app.medicines.deleteMedicine(id)
        assertTrue(app.medicines.doses(day, day).first().isEmpty())
    }

    @Test fun `the cycle log starts off, is exported only when asked, and can be deleted alone`() = runBlocking {
        assertFalse(app.cycle.on.value)
        app.cycle.setOn(true)
        app.store.addJournalEntry(JournalEntry(1, JournalKind.NOTE, 1.0, "stays"))
        app.cycle.saveCycleDay(CycleDay(day, Bleeding.LIGHT))
        app.cycle.saveCycleDay(CycleDay(day, Bleeding.HEAVY, setOf("Cramps")))
        app.cycle.saveCycleDay(CycleDay(day.plusDays(1), symptoms = setOf("Tired")))
        assertEquals(listOf(CycleDay(day, Bleeding.HEAVY, setOf("Cramps")), CycleDay(day.plusDays(1), null, setOf("Tired"))), app.cycle.cycleDays(day, day.plusDays(5)).first())

        suspend fun tables(withCycle: Boolean): Map<String, String> {
            val out = ByteArrayOutputStream()
            if (withCycle) app.export.writeTables(day, day.plusDays(1), out, true) else app.export.writeTables(day, day.plusDays(1), out)
            return ZipInputStream(out.toByteArray().inputStream()).use { zip -> generateSequence { zip.nextEntry }.associate { it.name to zip.readBytes().decodeToString() } }
        }
        assertFalse("Cramps" in tables(false).toString())
        assertEquals("date,bleeding,symptoms\r\n2026-01-05,heavy,Cramps\r\n2026-01-06,,Tired\r\n", tables(true)["cycle.csv"])

        app.cycle.saveCycleDay(CycleDay(day.plusDays(1)))
        assertEquals(1, rows(PersonalKind.CYCLE).size)
        app.cycle.deleteCycle()
        assertTrue(rows(PersonalKind.CYCLE).isEmpty())
        assertEquals(1, app.store.journal(0, 1_000).first().size)
    }

    @Test fun `routines and a plan come back as they were`() = runBlocking {
        val routine = Routine("Push", listOf(RoutineExercise("Bench press", 3, 8, 42.5), RoutineExercise("Push-up", 2, 15)), 5)
        val id = app.training.saveRoutine(routine)
        assertEquals(listOf(routine.copy(id = id)), app.training.routines().first())
        app.training.startRoutine(7, id)
        assertEquals("Push", app.training.routineOf(7).first()?.name)
        assertNull(app.training.routineOf(8).first())

        val plan = TrainingPlan("Mine", day, 2, listOf(PlannedSession(1, DayOfWeek.MONDAY, routineId = id), PlannedSession(2, DayOfWeek.FRIDAY, type = "Running", minutes = 20, note = "Easy")))
        app.training.saveTrainingPlan(plan)
        app.training.choose(day, PlanChoice.SKIPPED)
        app.training.choose(day, PlanChoice.EASIER)
        assertEquals(plan, app.training.trainingPlan().first())
        assertEquals(mapOf(day to PlanChoice.EASIER), app.training.planChoices().first())
        app.training.saveTrainingPlan(null)
        assertNull(app.training.trainingPlan().first())
        assertTrue(app.training.planChoices().first().isEmpty())
        app.training.deleteRoutine(id)
        assertNull(app.training.routineOf(7).first())
    }

    /** Apart from the app's own reminders, which run all the time by the real clock. */
    private val medicines = SavedMedicines(FakeRows())
    private suspend fun alone(): Context {
        withTimeout(10_000) { while (!app.getSharedPreferences("medicine", 0).contains("checked")) delay(20) }
        return object : ContextWrapper(app) {
            override fun getSharedPreferences(name: String, mode: Int) = super.getSharedPreferences("test_$name", mode)
        }
    }

    @Test fun `the medicine alarm is set after a restart, moves with the time zone, and goes with the medicine`() = runBlocking {
        var zone: ZoneOffset = ZoneOffset.UTC
        val now = day.atTime(1, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val three = day.atTime(3, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val checks = MedicineReminders(alone(), medicines, app.reminders, { zone }, { now })
        fun next() = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms.map { it.triggerAtMs }.filter { it in now - 86_400_000..now + 8 * 86_400_000 }
        medicines.saveMedicine(Medicine("Secret", times = listOf(LocalTime.of(3, 0)), addedMs = 5))
        checks.check(); assertEquals(listOf(three), next())
        zone = ZoneOffset.ofHours(-1)
        checks.check(); assertEquals(listOf(three + 3_600_000), next())
        val receivers = app.packageManager.queryBroadcastReceivers(android.content.Intent(android.content.Intent.ACTION_BOOT_COMPLETED), 0).map { it.activityInfo.name }
        assertTrue("$receivers", MedicineAlarm::class.java.name in receivers)
        medicines.deleteMedicine(medicines.medicines().first().single().id)
        checks.check(); assertEquals(emptyList<Long>(), next())
    }

    @Test fun `medicine reminders come at their time, once, without the name`() = runBlocking {
        var now = day.atTime(7, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        fun at(hour: Int, minute: Int = 0, date: LocalDate = day) = date.atTime(hour, minute).toInstant(ZoneOffset.UTC).toEpochMilli()
        val manager = shadowOf(app.getSystemService(NotificationManager::class.java))
        val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))
        val checks = MedicineReminders(alone(), medicines, app.reminders, { ZoneOffset.UTC }, { now })
        suspend fun shown(): Boolean {
            app.getSystemService(NotificationManager::class.java).cancelAll()
            checks.check()
            return manager.allNotifications.onEach { assertFalse("Secret" in it.extras.toString()) }.isNotEmpty()
        }
        fun next() = alarms.scheduledAlarms.map { it.triggerAtMs }

        val id = medicines.saveMedicine(Medicine("Secret", times = listOf(eight, LocalTime.of(23, 30)), addedMs = 5))
        assertFalse(shown())
        assertTrue(Instant.ofEpochMilli(at(8)).toString(), at(8) in next())
        now = at(8); assertTrue(shown()); assertTrue(at(23, 30) in next())
        now = at(8, 5); assertFalse("Twice", shown())
        now = at(23, 30); assertTrue("Not at night", shown())
        medicines.answerDose(id, day.plusDays(1), eight, true)
        now = at(8, 0, day.plusDays(1)); assertFalse("Although it was answered", shown())
        now = at(12, 0, day.plusDays(2)); assertFalse("Hours late", shown())
        medicines.saveMedicine(medicines.medicines().first().single().copy(archived = true))
        now = at(23, 30, day.plusDays(2)); assertFalse("Although it is archived", shown())
        medicines.saveMedicine(medicines.medicines().first().single().copy(archived = false))
        app.reminders.save(ReminderSettings(emptySet()))
        now = at(8, 0, day.plusDays(3)); assertFalse("Although it is off", shown())
    }

    @Test fun `all of it is in a backup, and deleting everything removes it`() = runBlocking {
        app.foods.saveFood(FoodEntry(1, "Toast", FoodNumbers(200.0)))
        val medicine = app.medicines.saveMedicine(Medicine("A", addedMs = 1))
        app.medicines.answerDose(medicine, day, eight, true)
        app.cycle.saveCycleDay(CycleDay(day, Bleeding.LIGHT))
        val routine = app.training.saveRoutine(Routine("Push", emptyList(), 1))
        app.training.startRoutine(7, routine)
        app.training.saveTrainingPlan(TrainingPlan("Mine", day, 1, emptyList()))
        app.training.choose(day, PlanChoice.EASIER)
        val kinds = with(PersonalKind) { listOf(FOOD, MEDICINE, DOSE, CYCLE, ROUTINE, ROUTINE_START, TRAINING_PLAN, PLAN_CHOICE) }
        suspend fun all() = kinds.map { rows(it) }
        val before = all()
        assertEquals(kinds.map { 1 }, before.map { it.size })
        val file = ByteArrayOutputStream().also { app.band.backup.export(it) }.toByteArray()
        app.store.deleteEverything()
        assertTrue(all().all { it.isEmpty() })
        assertEquals(RestoreResult.RESTORED, app.band.backup.restore(file::inputStream))
        assertEquals(before, all())
        assertEquals(200.0, foods().single().numbers?.kcal)
    }

    @Test fun `a discarded workout takes the sets of its routine along`() = runBlocking {
        val lifts = app.band.store as StrengthStore
        val workout = app.workoutLog.saveLoggedWorkout(LoggedWorkout(System.currentTimeMillis(), null, "Strength"))
        app.training.startRoutine(workout, app.training.saveRoutine(Routine("Push", listOf(RoutineExercise("Row", 3, 8)), 1)))
        lifts.saveSet(StrengthSet(workout, "Row", 8, null, System.currentTimeMillis()))
        app.workoutLog.deleteLoggedWorkout(workout)
        assertTrue(lifts.sets(0, Long.MAX_VALUE).first().isEmpty())
    }
}
