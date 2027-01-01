package com.openband.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import com.openband.app.model.CycleLog
import com.openband.app.model.DataExport
import com.openband.app.model.FoodLog
import com.openband.app.model.MeasurementKind
import com.openband.app.model.MeasurementStore
import com.openband.app.model.ImportStore
import com.openband.app.model.MedicineLog
import com.openband.app.model.MetricsEngine
import com.openband.app.model.PlanStore
import com.openband.app.model.ReportInput
import com.openband.app.model.ReportLine
import com.openband.app.model.ReportValue
import com.openband.app.model.SampleStore
import com.openband.app.model.SaveResult
import com.openband.app.model.StrengthStore
import java.io.IOException
import java.io.OutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.roundToInt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Writes what the app holds into files that other programs can open. Works in [scope], so folding the phone doesn't cut it off. */
class FileExport(
    private val context: Context,
    private val store: SampleStore,
    private val measurements: MeasurementStore,
    private val strength: StrengthStore,
    private val plans: PlanStore,
    private val foods: FoodLog,
    private val medicines: MedicineLog,
    private val cycle: CycleLog,
    private val imports: ImportStore,
    private val engine: MetricsEngine,
    private val scope: CoroutineScope,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) : DataExport {
    private var zip: ActivityResultLauncher<String>? = null
    private var html: ActivityResultLauncher<String>? = null
    private var pdf: ActivityResultLauncher<String>? = null
    private var picked: CompletableDeferred<Uri?>? = null

    /** Call from onCreate of the activity. */
    fun attach(activity: ComponentActivity) {
        zip = activity.registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { picked?.complete(it) }
        html = activity.registerForActivityResult(ActivityResultContracts.CreateDocument("text/html")) { picked?.complete(it) }
        pdf = activity.registerForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { picked?.complete(it) }
    }

    override suspend fun saveTables(from: LocalDate, to: LocalDate) = saveTables(from, to, cycle = false)
    override suspend fun saveTables(from: LocalDate, to: LocalDate, cycle: Boolean) = save({ zip }, "openband-$from-to-$to.zip") { writeTables(from, to, it, cycle) }
    override suspend fun saveSummary(from: LocalDate, to: LocalDate) = save({ pdf }, "openband-summary-$from-to-$to.pdf") { writeSummary(from, to, it) }
    override suspend fun saveDashboard(from: LocalDate, to: LocalDate) = save({ html }, "openband-$from-to-$to.html") { writeDashboard(from, to, it) }

    private suspend fun save(picker: () -> ActivityResultLauncher<String>?, name: String, write: suspend (OutputStream) -> Unit): SaveResult = scope.async {
        picked?.complete(null)
        val answer = CompletableDeferred<Uri?>().also { picked = it }
        withContext(Dispatchers.Main) { picker()?.launch(name) ?: answer.complete(null) }
        val file = answer.await() ?: return@async SaveResult.CANCELLED
        try {
            withContext(Dispatchers.IO) { (context.contentResolver.openOutputStream(file, "wt") ?: throw IOException("No file to write to")).use { write(it) } }
            SaveResult.SAVED
        } catch (e: Exception) {
            Log.e("OpenBand", "Could not write the export", e)
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, file) }
            SaveResult.FAILED
        }
    }.await()

    private fun start(date: LocalDate) = date.atStartOfDay(zone()).toInstant().toEpochMilli()
    private fun time(ms: Long): String = TIME.format(Instant.ofEpochMilli(ms).atZone(zone()))

    internal suspend fun writeTables(from: LocalDate, to: LocalDate, out: OutputStream, withCycle: Boolean = false) {
        val (startMs, endMs) = start(from) to start(to.plusDays(1))
        val zip = ZipOutputStream(out)
        val text = zip.writer()
        fun row(vararg cells: Any?) { text.write(cells.joinToString(",", postfix = "\r\n") { cell(it) }) }
        suspend fun table(name: String, vararg columns: String, rows: suspend () -> Unit) {
            zip.putNextEntry(ZipEntry("$name.csv"))
            row(*columns)
            rows()
            text.flush()
            zip.closeEntry()
        }
        // An empty cell means that it wasn't measured.
        table("days", "date", "recovery_0_100", "strain_0_21", "resting_heart_rate_bpm", "hrv_rmssd_ms", "asleep_from", "asleep_until", "asleep_minutes", "sleep_score_0_100", "stress_0_3", "breaths_per_minute", "recorded_share_0_1") {
            store.daily(from, to).first().forEach { d ->
                row(d.date, d.recovery, d.strain, d.restingHr, d.hrvMs, d.sleep?.let { time(it.startMs) }, d.sleep?.let { time(it.endMs) }, d.sleep?.asleepMs?.let { it / 60_000 }, d.sleepScore, d.stress, d.breathsPerMin, d.coverage)
            }
        }
        table("workouts", "start", "end", "type", "average_bpm", "highest_bpm", "strain_0_21", "kcal_estimate") {
            store.workouts(startMs, endMs).first().forEach { row(time(it.startMs), time(it.endMs), it.type, it.avgBpm, it.maxBpm, it.strain, it.kcal) }
        }
        table("strength", "time", "exercise", "repetitions", "weight_kg") {
            strength.sets(startMs, endMs).first().forEach { row(time(it.timeMs), it.exercise, it.reps, it.weightKg) }
        }
        table("journal", "time", "kind", "value", "note") {
            store.journal(startMs, endMs).first().sortedBy { it.timeMs }.forEach { row(time(it.timeMs), it.kind.name.lowercase(), it.value, it.note) }
        }
        table("habits", "date", "habit", "done") {
            val names = plans.habits().first().associate { it.id to it.name }
            plans.habitAnswers(from, to).first().forEach { row(it.date, names[it.habitId], if (it.done) "yes" else "no") }
        }
        table("food", "time", "what", "kcal", "protein_g", "carbs_g", "fat_g", "numbers_from") {
            foods.foods(startMs, endMs).first().forEach { f -> val n = f.numbers; row(time(f.timeMs), f.what, n?.kcal, n?.proteinG, n?.carbsG, n?.fatG, n?.from?.name?.lowercase()) }
        }
        table("medicine", "date", "time", "name", "dose", "answer") {
            val known = medicines.medicines().first().associateBy { it.id }
            medicines.doses(from, to).first().sortedWith(compareBy({ it.date }, { it.time })).forEach { row(it.date, it.time, known[it.medicineId]?.name, known[it.medicineId]?.dose, if (it.taken) "taken" else "skipped") }
        }
        if (withCycle) table("cycle", "date", "bleeding", "symptoms") {
            cycle.cycleDays(from, to).first().forEach { row(it.date, it.bleeding?.name?.lowercase(), it.symptoms.joinToString("; ")) }
        }
        table("measurements", "time", "kind", "value", "unit", "source") {
            UNITS.forEach { (kind, unit) -> measurements.measurements(kind, startMs, endMs).first().forEach { row(time(it.timeMs), kind, it.value, unit, it.source) } }
        }
        table("heart_rate_by_minute", "minute", "average_bpm", "lowest_bpm", "highest_bpm") {
            // A day at a time, because a year doesn't fit into memory.
            generateSequence(from) { it.plusDays(1) }.takeWhile { it <= to }.forEach { day ->
                store.samples(start(day), start(day.plusDays(1))).groupBy { it.timeMs / 60_000 }.forEach { (minute, s) ->
                    row(time(minute * 60_000), s.map { it.bpm }.average(), s.minOf { it.bpm }, s.maxOf { it.bpm })
                }
            }
        }
        zip.finish()
        zip.flush()
    }

    internal suspend fun writeDashboard(from: LocalDate, to: LocalDate, out: OutputStream) {
        val page = context.assets.open(DataExport.DASHBOARD_PAGE).use { it.readBytes().decodeToString() }
        // So that nothing in a note can end the script it stands in.
        val data = dashboardData(from, to).toString().replace("<", "\\u003c")
        out.write(page.replace(DataExport.DASHBOARD_DATA, data).encodeToByteArray())
    }

    /** Times are local, without a zone. What wasn't measured is null. */
    internal suspend fun dashboardData(from: LocalDate, to: LocalDate): JSONObject {
        val (startMs, endMs) = start(from) to start(to.plusDays(1))
        fun row(vararg fields: Pair<String, Any?>) = JSONObject().apply { fields.forEach { (name, value) -> put(name, value ?: JSONObject.NULL) } }
        fun local(ms: Long) = time(ms).replace(' ', 'T')
        return row(
            "format" to 1, "from" to from.toString(), "to" to to.toString(), "made" to LocalDate.now(zone()).toString(),
            "days" to JSONArray(store.daily(from, to).first().map { d ->
                row(
                    "date" to d.date.toString(), "recovery" to d.recovery, "strain" to d.strain, "restingHr" to d.restingHr, "hrvMs" to d.hrvMs,
                    "sleepFrom" to d.sleep?.let { local(it.startMs) }, "sleepTo" to d.sleep?.let { local(it.endMs) }, "asleepMin" to d.sleep?.asleepMs?.let { it / 60_000 },
                    "sleepScore" to d.sleepScore, "stress" to d.stress, "breathsPerMin" to d.breathsPerMin, "recordedShare" to d.coverage,
                )
            }),
            // Measured and scored in another way, so never among our own days.
            "imported" to JSONArray(imports.importedDays(from, to).first().map { d ->
                row(
                    "source" to d.source, "date" to d.date.toString(), "recovery" to d.recovery, "strain" to d.strain, "restingHr" to d.restingHr, "hrvMs" to d.hrvMs,
                    "sleepFrom" to d.sleep?.let { local(it.startMs) }, "sleepTo" to d.sleep?.let { local(it.endMs) }, "asleepMin" to d.sleep?.asleepMin,
                )
            }),
            "workouts" to JSONArray(store.workouts(startMs, endMs).first().map {
                row("start" to local(it.startMs), "end" to local(it.endMs), "type" to it.type, "avgBpm" to it.avgBpm, "maxBpm" to it.maxBpm, "strain" to it.strain, "kcal" to it.kcal)
            }),
            "journal" to JSONArray(store.journal(startMs, endMs).first().sortedBy { it.timeMs }.map { row("time" to local(it.timeMs), "kind" to it.kind.name, "value" to it.value, "note" to it.note) }),
            "measurements" to JSONArray(UNITS.flatMap { (kind, unit) ->
                measurements.measurements(kind, startMs, endMs).first().map { row("time" to local(it.timeMs), "kind" to kind, "value" to it.value, "unit" to unit) }
            }),
        )
    }

    internal suspend fun summary(from: LocalDate, to: LocalDate): List<Line> {
        val before = from.minusDays(ChronoUnit.DAYS.between(from, to) + 1)
        val (startMs, endMs) = start(from) to start(to.plusDays(1))
        val days = store.daily(before, to).first()
        val report = engine.report(ReportInput(from, to, zone(), days, store.workouts(start(before), endMs).first()))
        val measured = days.count { it.date >= from && it.coverage >= 0.5 }
        return buildList {
            add(Line("Summary, ${DAY.format(from)} to ${DAY.format(to)}", big = true))
            add(Line("$measured of ${ChronoUnit.DAYS.between(from, to) + 1} days were at least half recorded."))
            if (report == null) add(Line("Nothing was measured in this time."))
            NAMES.forEach { (value, name) -> report?.lines?.get(value)?.let { add(Line(name.first, average(it, name.second))) } }
            if (report != null) add(Line("Workouts", report.workouts.toString()))
            for ((kind, name, unit) in EXTRAS) {
                val values = measurements.measurements(kind, startMs, endMs).first().ifEmpty { continue }.map { it.value }
                fun shown(value: Double) = if (unit == "mmHg") value.roundToInt().toString() else number(value)
                add(Line(name, if (values.size == 1) "${shown(values[0])} $unit, one entry" else "${shown(values.average())} $unit on average, ${shown(values.min())} to ${shown(values.max())}, ${values.size} entries"))
            }
            add(Line("About these figures", big = true))
            add(Line("Heart rate and the time between beats come from a wrist band. The scores are estimates from them."))
            add(Line("Weight was entered by hand or read from Health Connect. Blood pressure and glucose were read from there."))
            add(Line("The app was made for one person. It is not a medical device, and nothing here is a diagnosis."))
        }
    }

    internal class Line(val label: String, val value: String? = null, val big: Boolean = false)

    private fun average(line: ReportLine, format: (Double) -> String) =
        "${format(line.average)} on average, ${format(line.lowest.value)} to ${format(line.highest.value)}, ${line.days} ${if (line.days == 1) "day" else "days"}"

    internal suspend fun writeSummary(from: LocalDate, to: LocalDate, out: OutputStream) {
        val lines = summary(from, to)
        val document = PdfDocument()
        try {
            val page = document.startPage(PdfDocument.PageInfo.Builder(A4_WIDTH, A4_HEIGHT, 1).create())
            draw(page.canvas, lines)
            document.finishPage(page)
            document.writeTo(out)
        } finally {
            document.close()
        }
    }

    internal fun draw(canvas: Canvas, lines: List<Line>) {
        val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 10f }
        val big = Paint(small).apply { textSize = 16f; typeface = Typeface.DEFAULT_BOLD }
        var y = 60f
        lines.forEach { line ->
            if (line.big) y += 14f
            canvas.drawText(line.label, 48f, y, if (line.big) big else small)
            line.value?.let { canvas.drawText(it, 200f, y, small) }
            y += if (line.big) 26f else 18f
        }
    }

    internal companion object {
        const val A4_WIDTH = 595
        const val A4_HEIGHT = 842
        private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        private val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH)
        private val UNITS = listOf(
            MeasurementKind.STEPS to "steps in the hour", MeasurementKind.WATER_ML to "ml", MeasurementKind.WEIGHT_KG to "kg",
            MeasurementKind.BLOOD_PRESSURE_UPPER to "mmHg", MeasurementKind.BLOOD_PRESSURE_LOWER to "mmHg", MeasurementKind.GLUCOSE to "mmol/l",
        )
        private val EXTRAS = listOf(
            Triple(MeasurementKind.WEIGHT_KG, "Weight", "kg"), Triple(MeasurementKind.BLOOD_PRESSURE_UPPER, "Blood pressure, upper", "mmHg"),
            Triple(MeasurementKind.BLOOD_PRESSURE_LOWER, "Blood pressure, lower", "mmHg"), Triple(MeasurementKind.GLUCOSE, "Blood glucose", "mmol/l"),
        )
        private fun number(value: Double) = "%.1f".format(Locale.ROOT, value)

        /** Text that a spreadsheet would take for a formula gets a mark in front. */
        fun cell(value: Any?): String = when (value) {
            null -> ""
            is Double -> "%.3f".format(Locale.ROOT, value).trimEnd('0').trimEnd('.')
            is String -> (if (value.firstOrNull() in listOf('=', '+', '-', '@', '\t')) "'$value" else value).let { t -> if (t.any { it in ",\"\r\n" }) "\"${t.replace("\"", "\"\"")}\"" else t }
            else -> value.toString()
        }

        private val hours = { min: Double -> "${min.roundToInt() / 60}h ${"%02d".format(min.roundToInt() % 60)}m" }
        private val NAMES: Map<ReportValue, Pair<String, (Double) -> String>> = mapOf(
            ReportValue.SLEEP_MIN to ("Sleep" to hours),
            ReportValue.RESTING_HR to ("Resting heart rate" to { "${it.roundToInt()} bpm" }),
            ReportValue.HRV to ("Heart rate variability (RMSSD)" to { "${it.roundToInt()} ms" }),
            ReportValue.BREATHING to ("Breaths per minute asleep" to { number(it) }),
            ReportValue.RECOVERY to ("Recovery, out of 100" to { it.roundToInt().toString() }),
            ReportValue.STRAIN to ("Strain, out of 21" to { number(it) }),
            ReportValue.STRESS to ("Stress, out of 3" to { number(it) }),
        )
    }
}
