package com.openband.app.ui

import com.openband.app.model.HistoryImports
import com.openband.app.model.ImportResult
import com.openband.app.model.ImportStore
import com.openband.app.model.ImportedAnswer
import com.openband.app.model.ImportedDay
import com.openband.app.model.ImportedSleep
import com.openband.app.model.ImportedWorkout
import com.openband.app.model.Measurement
import com.openband.app.model.MeasurementKind
import com.openband.app.model.PhoneSteps
import com.openband.app.model.StepsAccess
import com.openband.app.model.StrengthSet
import com.openband.app.model.StrengthStore
import java.io.InputStream
import java.time.LocalDate
import kotlin.math.sin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/** Made up, like all sample data: 200 days that end 40 days ago, one of them with two entries. */
internal val demoImport: List<ImportedDay> = (240L downTo 40L).filter { it % 19 != 3L }.flatMap { back ->
    val date = demoToday.minusDays(back)
    val wave = sin(back / 6.0)
    val asleep = 430 + (40 * wave).toInt()
    val start = date.minusDays(1).time(23, 20)
    val main = ImportedDay(
        "Whoop", date, start, 58 + 22 * wave, 11 + 4 * sin(back / 2.5), 54 - 2 * wave, 71 + 9 * wave, 33.4 + wave / 3, 96.1, 2210 + 180 * wave, 68, 171,
        ImportedSleep(start, start + (asleep + 24) * MINUTE, 82 + 8 * wave, 14.9, asleep, asleep - 180, 85, 95, 24, 560, 41),
    )
    if (back == 60L) listOf(main, ImportedDay("Whoop", date, date.time(20, 0), strain = 4.1)) else listOf(main)
}

internal class DemoImports(days: List<ImportedDay> = emptyList(), var next: ImportResult? = null) : ImportStore, HistoryImports {
    val all = MutableStateFlow(days)
    override suspend fun import(): ImportResult? { if (next is ImportResult.Imported) all.value = demoImport; return next }
    override suspend fun importHistory(files: List<() -> InputStream>): ImportResult = error("Screens ask through import()")
    override suspend fun deleteImport(source: String) { all.value = all.value.filter { it.source != source } }
    override fun importSources() = all.map { l -> l.map { it.source }.distinct() }
    override fun importedDays(from: LocalDate, to: LocalDate) = all.map { l -> l.filter { it.date in from..to } }
    override fun importedNaps(startMs: Long, endMs: Long): Flow<List<ImportedSleep>> = all.map { l ->
        l.filter { it.sleep != null && it.date.toEpochDay() % 7 == 0L }.map { ImportedSleep(it.date.time(14, 10), it.date.time(14, 55), asleepMin = 38) }.filter { it.endMs in startMs until endMs }
    }
    override fun importedWorkouts(startMs: Long, endMs: Long) = all.map { l ->
        l.filter { it.sleep != null && it.date.toEpochDay() % 3 == 0L }.map { ImportedWorkout(it.source, it.date.time(18, 0), it.date.time(18, 50), "Running", 9.8, 148, 176, 480.0) }.filter { it.startMs in startMs until endMs }
    }
    override fun importedAnswers(from: LocalDate, to: LocalDate): Flow<List<ImportedAnswer>> = all.map { l ->
        l.filter { it.sleep != null && it.date in from..to }.flatMap { listOf(ImportedAnswer(it.source, it.date, "Have caffeine?", true, "Two cups"), ImportedAnswer(it.source, it.date, "Share your bed?", false), ImportedAnswer(it.source, it.date, "Read in bed?", true)) }
    }
}

internal class DemoStrength(vararg sets: StrengthSet) : StrengthStore {
    val all = MutableStateFlow(sets.toList())
    override suspend fun saveSet(set: StrengthSet): Long {
        val id = if (set.id != 0L) set.id else (all.value.maxOfOrNull { it.id } ?: 0) + 1
        all.value = all.value.filter { it.id != id } + set.copy(id = id)
        return id
    }
    override suspend fun deleteSet(id: Long) { all.value = all.value.filter { it.id != id } }
    override fun setsOf(workoutId: Long) = all.map { l -> l.filter { it.workoutId == workoutId }.sortedBy { it.timeMs } }
    override fun sets(startMs: Long, endMs: Long) = all.map { l -> l.filter { it.timeMs in startMs until endMs }.sortedBy { it.timeMs } }
}

/** Ten weeks of lifting, twice a week. */
internal fun demoLifts(): DemoStrength {
    var id = 0L
    return DemoStrength(*(0 until 20).flatMap { n ->
        val at = demoToday.minusDays(1 + (19 - n) * 7L / 2).time(18, 10)
        listOf("Squat" to 60 + n * 2.5, "Bench press" to 45 + n * 1.25, "Pull-up" to null).flatMap { (name, kg) -> (0..2).map { StrengthSet(100L + n, name, 8 - it, kg, at + ++id * MINUTE, id) } }
    }.toTypedArray())
}

internal class DemoSteps(access: StepsAccess = StepsAccess.NEEDS_PERMISSION) : PhoneSteps {
    override val access = MutableStateFlow(access)
    var asked = 0
    override fun askPermission() { asked++; access.value = StepsAccess.ALLOWED }
}

/** Hourly steps of [days] days, today included. The phone was off six days ago. */
internal fun demoSteps(days: Int): DemoMeasurements = DemoMeasurements().apply {
    all.value = (days - 1 downTo 0).filter { it != 6 }.flatMap { back ->
        (7..(if (back == 0) 17 else 22)).map { h -> Measurement(demoToday.minusDays(back.toLong()).time(h, 0), MeasurementKind.STEPS, (520 + 430 * sin(h * 1.7 + back)).toInt().toDouble(), "phone") }
    }
}
