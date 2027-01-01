package com.openband.app.band

import com.openband.app.model.ImportResult
import com.openband.app.model.ImportedDay
import com.openband.app.model.LoggedWorkout
import com.openband.app.model.PersonalItem
import com.openband.app.model.RestoreResult
import com.openband.app.model.StrengthSet
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Imported history, strength sets and personal lists. All rows are made up. */
@RunWith(RobolectricTestRunner::class)
class ImportAndListsTest {
    private val store = SqliteStore(RuntimeEnvironment.getApplication())
    private val cycle = "Cycle start time,Cycle end time,Cycle timezone"
    private val night = "2020-03-01 23:30:00,2020-03-02 23:10:00,UTCZ"
    private val sleep = "Sleep onset,Wake onset,Asleep duration (min)"
    private val days = "$cycle,Recovery score %,Day Strain,$sleep\n" +
        "$night,50,10.5,2020-03-01 23:30:00,2020-03-02 07:00:00,400\n" +
        // Ends on the same date as the one before.
        "2020-03-02 23:10:00,2020-03-02 23:50:00,UTCZ,,,,,\n"
    private val naps = "$cycle,$sleep,Nap\n$night,2020-03-02 14:00:00,2020-03-02 14:30:00,25,true\n"
    private val workouts = "$cycle,Workout start time,Workout end time,Activity name," +
        "HR Zone 1 %,HR Zone 2 %,HR Zone 3 %,HR Zone 4 %,HR Zone 5 %\n" +
        "$night,2020-03-02 18:00:00,2020-03-02 19:00:00,Running,10,20,30,30,10.5\n"
    private val answers = "$cycle,Question text,Answered yes,Notes\n$night,Coffee?,true,two\n$night,Late meal?,false,\n"
    private val day = LocalDate.of(2020, 3, 2)

    @After fun close() = store.close()

    private suspend fun import(vararg files: String) =
        store.importHistory(files.map { text -> { text.byteInputStream() } })

    private suspend fun stored(): List<Any> = store.importSources().first() + store.importedDays(day, day).first() +
        store.importedNaps(0, Long.MAX_VALUE).first() + store.importedWorkouts(0, Long.MAX_VALUE).first() +
        store.importedAnswers(day, day).first()

    @Test fun `an import is stored apart, twice is the same as once, and it can be removed`() = runBlocking {
        val imported = ImportResult.Imported("Whoop", day, day, 2, 1, 1, 2, 0)
        assertEquals(imported, import(days, naps, workouts, answers))
        val once = stored()
        val export = readHistoryExport(listOf(days, naps, workouts, answers).map { text -> { text.byteInputStream() } })
        assertEquals(listOf("Whoop") + export.days + export.naps + export.workouts + export.answers, once)
        assertEquals(imported, import(answers, workouts, naps, days))
        assertEquals(once, stored())
        assertEquals(emptyList<Any>(), store.daily(day, day).first() + store.workouts(0, Long.MAX_VALUE).first())

        store.deleteImport("Another app")
        assertEquals(once, stored())
        store.deleteImport("Whoop")
        assertEquals(emptyList<Any>(), stored())
    }

    @Test fun `naps count by when they end, workouts by when they start`() = runBlocking {
        import(naps, workouts)
        val nap = store.importedNaps(0, Long.MAX_VALUE).first().single()
        assertEquals(1, store.importedNaps(nap.endMs, nap.endMs + 1).first().size)
        assertEquals(0, store.importedNaps(nap.startMs, nap.endMs).first().size)
        val workout = store.importedWorkouts(0, Long.MAX_VALUE).first().single()
        assertEquals(1, store.importedWorkouts(workout.startMs, workout.startMs + 1).first().size)
        assertEquals(0, store.importedWorkouts(workout.startMs + 1, workout.endMs).first().size)
    }

    @Test fun `a failed import keeps the earlier one`() = runBlocking {
        import(days, naps, workouts, answers)
        val before = stored()
        assertEquals(ImportResult.NotAnExport, import("holiday photo"))
        assertEquals(ImportResult.NotAnExport, import())
        // The right columns, but no usable row.
        assertEquals(ImportResult.NotAnExport, import(days.lines().first() + "\nMars,,,,,,,\n"))
        assertEquals(ImportResult.Failed, store.importHistory(listOf({ throw IOException("gone") })))
        assertEquals(ImportResult.Failed, store.importHistory(listOf({ throw SecurityException("no") })))
        val breaks = object : InputStream() {
            override fun read(): Int = throw IOException("lost")
        }
        assertEquals(ImportResult.Failed, store.importHistory(listOf({ days.byteInputStream() }, { breaks })))
        assertEquals(before, stored())
    }

    @Test fun `sets belong to a workout and go with it`() = runBlocking {
        val workout = store.saveLoggedWorkout(LoggedWorkout(1_000, 9_000, "Lift"))
        val other = store.saveLoggedWorkout(LoggedWorkout(20_000, 30_000, "Lift"))
        val late = StrengthSet(workout, "Bench press", 8, 60.5, 3_000)
        val early = StrengthSet(workout, "Pull-up", 10, null, 2_000)
        val elsewhere = StrengthSet(other, "Squat", 5, 100.0, 21_000)
        val (lateId, earlyId, otherId) = listOf(late, early, elsewhere).map { store.saveSet(it) }
        val both = listOf(early.copy(id = earlyId), late.copy(id = lateId))
        assertEquals(both, store.setsOf(workout).first())
        assertEquals(both, store.sets(2_000, 21_000).first())

        val better = late.copy(reps = 9, id = lateId)
        assertEquals(lateId, store.saveSet(better))
        store.deleteSet(earlyId)
        store.saveLoggedWorkout(LoggedWorkout(1_000, 9_000, "Lift", dismissed = true, id = workout))
        assertEquals(listOf(better), store.setsOf(workout).first())
        store.deleteLoggedWorkout(workout)
        assertEquals(listOf(elsewhere.copy(id = otherId)), store.sets(0, 90_000).first())
    }

    @Test fun `personal lists are kept apart by kind and never use an id twice`() = runBlocking {
        val late = PersonalItem("habit", 5, "{\"v\":1}")
        val early = PersonalItem("habit", -5, "{}")
        val lateId = store.savePersonal(late)
        val earlyId = store.savePersonal(early)
        val goal = store.savePersonal(PersonalItem("goal", 5, "{}"))
        assertEquals(listOf(early.copy(id = earlyId), late.copy(id = lateId)), store.personal("habit").first())
        assertEquals(emptyList<PersonalItem>(), store.personal("habit", 0, 5).first())
        val changed = late.copy(body = "new", id = lateId)
        assertEquals(lateId, store.savePersonal(changed))
        assertEquals(listOf(changed), store.personal("habit", 5, 6).first())
        store.deletePersonal(goal)
        assertTrue(store.savePersonal(late) > goal)
    }

    @Test fun `backup, restore and deleting everything cover all of it`() = runBlocking {
        import(days, naps, workouts, answers)
        val workout = store.saveLoggedWorkout(LoggedWorkout(1, 2))
        store.saveSet(StrengthSet(workout, "Squat", 5, 100.0, 1))
        store.savePersonal(PersonalItem("goal", 5, "{}"))
        suspend fun all() = stored() + store.setsOf(workout).first() + store.personal("goal").first()
        val before = all()
        assertEquals(9, before.size)
        val backup = Backup(RuntimeEnvironment.getApplication(), store)
        val file = ByteArrayOutputStream().also { backup.export(it) }.toByteArray()
        store.deleteEverything()
        assertEquals(emptyList<ImportedDay>(), all())
        assertEquals(RestoreResult.RESTORED, backup.restore(file::inputStream))
        assertEquals(before, all())
    }
}
