package com.openband.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.openband.app.model.HistoryImports
import com.openband.app.model.ImportResult
import com.openband.app.model.ImportStore
import com.openband.app.model.ImportedAnswer
import com.openband.app.model.ImportedDay
import com.openband.app.model.ImportedSleep
import com.openband.app.model.ImportedWorkout
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.launch

/** One entry for each date, the one with the longest sleep, for charts and averages. A day page shows them all. */
internal fun mainDays(days: List<ImportedDay>): Map<LocalDate, ImportedDay> =
    days.groupBy { it.date }.mapValues { (_, same) -> same.maxBy { it.sleep?.asleepMin ?: -1 } }

/** null after a cancel, which needs no words. */
internal fun importText(result: ImportResult?): String? = when (result) {
    null -> null
    is ImportResult.Imported -> {
        val from = result.from
        val to = result.to
        fun some(n: Int, one: String, more: String) = if (n == 0) null else "$n ${if (n == 1) one else more}"
        val parts = listOfNotNull(some(result.days, "day", "days"), some(result.workouts, "workout", "workouts"), some(result.naps, "nap", "naps"), some(result.answers, "journal answer", "journal answers"))
        val what = if (parts.isEmpty()) "The files held nothing to bring in." else "Brought in ${parts.joinToString()}."
        val range = if (from != null && to != null) " From ${from.show("d MMM yyyy")} to ${to.show("d MMM yyyy")}." else ""
        val left = if (result.unreadableRows > 0) " ${some(result.unreadableRows, "row was", "rows were")} left out, because the times made no sense." else ""
        // One file alone would look fine and leave most pages empty.
        val alone = if (result.days == 0 && parts.isNotEmpty()) " There were no days in it. If you picked single files, pick all of them together." else ""
        what + range + left + alone
    }
    ImportResult.NotAnExport -> "Those files are not a Whoop export. Nothing was changed."
    ImportResult.Failed -> "The files could not be read. Nothing was changed."
}

internal fun importTile(days: List<ImportedDay>, onOpen: () -> Unit): Tile {
    val dates = days.map { it.date }.distinct()
    return if (dates.isEmpty()) Tile("Whoop history", "Bring it in", "See your past days here", onOpen)
    else Tile("Whoop history", "${dates.size} ${if (dates.size == 1) "day" else "days"}", "${dates.min().show("MMM yyyy")} to ${dates.max().show("MMM yyyy")}", onOpen)
}

private fun mins(min: Int?): String? = min?.let { duration(it * MINUTE) }

/** Only what the export held. */
internal fun sleepLines(day: ImportedDay, zone: ZoneId): List<Pair<String, String>> {
    val s = day.sleep
    return listOfNotNull(
        s?.let { "Slept" to "${clock(it.startMs, zone)} to ${clock(it.endMs, zone)}" },
        mins(s?.asleepMin)?.let { "Asleep" to it },
        mins(s?.awakeMin)?.let { "Awake" to it },
        mins(s?.lightMin)?.let { "Light" to it },
        mins(s?.deepMin)?.let { "Deep" to it },
        mins(s?.remMin)?.let { "REM" to it },
        mins(s?.needMin)?.let { "Need, with sleep owed" to it },
        s?.score?.let { "Sleep score" to whole(it) },
        day.recovery?.let { "Recovery" to whole(it) },
        day.restingHr?.let { "Resting heart rate" to "${whole(it)} bpm" },
        day.hrvMs?.let { "Heart rate variability" to "${whole(it)} ms" },
        s?.breathsPerMin?.let { "Breathing rate" to "${decimal(it)} a minute" },
        day.bloodOxygenPercent?.let { "Blood oxygen" to "${decimal(it)}%" },
        day.skinTempC?.let { "Skin temperature" to "${decimal(it)} °C" },
    )
}

internal fun strainLines(day: ImportedDay): List<Pair<String, String>> = listOfNotNull(
    day.strain?.let { "Strain" to decimal(it) },
    day.avgBpm?.let { "Average heart rate" to "$it bpm" },
    day.maxBpm?.let { "Highest heart rate" to "$it bpm" },
    day.kcal?.let { "Energy" to "${count(it.toInt())} kcal" },
)

internal fun workoutLines(w: ImportedWorkout, zone: ZoneId): List<Pair<String, String>> = listOfNotNull(
    "Time" to "${clock(w.startMs, zone)} to ${clock(w.endMs, zone)}, ${duration(w.endMs - w.startMs)}",
    w.strain?.let { "Strain" to decimal(it) },
    w.avgBpm?.let { "Average heart rate" to "$it bpm" },
    w.maxBpm?.let { "Highest heart rate" to "$it bpm" },
    w.kcal?.let { "Energy" to "${count(it.toInt())} kcal" },
)

internal fun napLines(naps: List<ImportedSleep>, zone: ZoneId): List<Pair<String, String>> =
    naps.map { "${clock(it.startMs, zone)} to ${clock(it.endMs, zone)}" to duration(it.asleepMin?.times(MINUTE) ?: (it.endMs - it.startMs)) }

/** What the person said yes to, with their note if they left one. */
internal fun answerLines(answers: List<ImportedAnswer>): List<Pair<String, String>> =
    answers.filter { it.yes }.map { a -> listOfNotNull(a.question, a.note?.takeIf { it.isNotBlank() }).joinToString("\n") to "Yes" }

/** What another app had for one day. */
internal data class Elsewhere(val days: List<ImportedDay> = emptyList(), val naps: List<ImportedSleep> = emptyList(), val answers: List<ImportedAnswer> = emptyList(), val source: String = "Whoop")

@Composable
internal fun ImportedNight(from: Elsewhere, zone: ZoneId) {
    val gap = Modifier.padding(top = 20.dp)
    from.days.forEach { ImportedCard(it.source, null, sleepLines(it, zone), Field.nightPanel, Field.nightInk, gap) }
    ImportedCard(from.source, if (from.naps.size == 1) "Nap" else "Naps", napLines(from.naps, zone), Field.nightPanel, Field.nightInk, gap)
    ImportedCard(from.source, "Journal", answerLines(from.answers), Field.nightPanel, Field.nightInk, gap)
}

/** Figures from another app, always with its name on them. */
@Composable
internal fun ImportedCard(source: String, title: String?, lines: List<Pair<String, String>>, background: Color, ink: Color, modifier: Modifier = Modifier) {
    if (lines.isEmpty()) return
    Card(background, ink, modifier) {
        Text(if (title == null) "From $source" else "$title, from $source", Modifier.semantics { heading() }, style = Type.card)
        Lines(lines, Modifier.padding(top = 4.dp))
    }
}

@Composable
internal fun Lines(lines: List<Pair<String, String>>, modifier: Modifier = Modifier) {
    Column(modifier) {
        lines.forEach { (label, value) ->
            Row(Modifier.fillMaxWidth().padding(top = 8.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(12.dp)) {
                Text(label, Modifier.weight(1f))
                Text(value, style = Type.strong)
            }
        }
    }
}

/** Averages of what the export held, each with its number of days. */
internal fun importedAverages(days: Collection<ImportedDay>): List<Pair<String, String>> {
    fun line(label: String, read: (ImportedDay) -> Double?, show: (Double) -> String) =
        days.mapNotNull(read).let { v -> v.meanOrNull()?.let { "$label, ${v.size} ${if (v.size == 1) "day" else "days"}" to show(it) } }
    return listOfNotNull(
        line("Sleep", { it.sleep?.asleepMin?.toDouble() }) { duration((it * MINUTE).toLong()) },
        line("Recovery", { it.recovery }) { whole(it) },
        line("Strain", { it.strain }) { decimal(it) },
        line("Resting heart rate", { it.restingHr }) { "${whole(it)} bpm" },
        line("Variability", { it.hrvMs }) { "${whole(it)} ms" },
    )
}

@Composable
internal fun ImportRoute(imports: HistoryImports, store: ImportStore, days: List<ImportedDay>, onTrends: () -> Unit, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    ImportScreen(
        days, busy, message,
        onChoose = {
            // Set before the coroutine starts, so a double tap cannot open two pickers.
            if (!busy) {
                busy = true
                message = null
                scope.launch { try { message = importText(imports.import()) } finally { busy = false } }
            }
        },
        onRemove = { scope.launch { days.map { it.source }.distinct().forEach { store.deleteImport(it) }; message = "The Whoop history was removed." } },
        onTrends = onTrends,
        onBack = onBack,
    )
}

@Composable
internal fun ImportScreen(days: List<ImportedDay>, busy: Boolean, message: String?, onChoose: () -> Unit, onRemove: () -> Unit, onTrends: () -> Unit, onBack: () -> Unit) {
    val palette = LocalPalette.current
    var confirm by remember { mutableStateOf(false) }
    val main = remember(days) { mainDays(days) }
    Screen(palette.surface) {
        ColourField(Field.trend, Field.trendInk) {
            PageBar("Whoop history", Field.trendInk, onBack)
            Column(Modifier.padding(start = Gutter, end = Gutter, top = 16.dp, bottom = 24.dp)) {
                if (main.isEmpty()) {
                    Text("See your Whoop days in this app.", Modifier.semantics { heading() }, style = Type.headline)
                    Text("Choose the export you already have: the .zip file, or all of its CSV files picked together.", Modifier.padding(top = 10.dp), style = Type.lead)
                } else {
                    Text("${main.size} ${if (main.size == 1) "day" else "days"} from Whoop.", Modifier.semantics { heading() }, style = Type.headline)
                    Text("${main.keys.min().show("d MMM yyyy")} to ${main.keys.max().show("d MMM yyyy")}", Modifier.padding(top = 10.dp), style = Type.lead)
                }
                WideButton(
                    if (busy) "Bringing it in" else if (main.isEmpty()) "Choose the files" else "See it in trends",
                    if (main.isEmpty()) onChoose else onTrends, if (busy) Field.trendRule else Field.trendInk, Color.White, Modifier.padding(top = 16.dp), enabled = !busy,
                )
            }
        }
        Column(Modifier.padding(horizontal = Gutter)) {
            if (message != null) Card(palette.panel, palette.ink, Modifier.padding(top = 20.dp)) { Text(message, style = Type.strong) }
            if (main.isNotEmpty()) {
                SectionTitle("On average", Modifier.padding(top = 28.dp))
                Lines(importedAverages(main.values), Modifier.padding(top = 4.dp))
                Text("These are Whoop's own figures. It measures variability in its own way, so don't compare that one with this app's.", Modifier.padding(top = 12.dp), style = Type.small, color = palette.muted)
            }
            SectionTitle("What happens with it", Modifier.padding(top = 28.dp))
            Text("The files are read on this phone. Your Whoop days show up in trends, reports and on each day, always marked as from Whoop. They never change this app's own scores or what counts as usual for you.", Modifier.padding(top = 8.dp))
            if (main.isNotEmpty()) {
                SectionTitle("Another export", Modifier.padding(top = 28.dp))
                Text("It replaces everything that came from Whoop, so choose the .zip file, or all of its CSV files together.", Modifier.padding(top = 8.dp))
                WideButton("Choose other files", onChoose, palette.panel, if (busy) palette.muted else palette.ink, Modifier.padding(top = 12.dp), enabled = !busy)
                WideButton("Remove the Whoop history", { confirm = true }, Color.Transparent, palette.ink, enabled = !busy)
            }
        }
    }
    if (confirm) {
        Confirm("Remove the Whoop history?", "Everything that came from Whoop is removed from this app. What this app recorded stays, and you can bring the files in again.", "Remove it", "Keep it", palette, { confirm = false }) { confirm = false; onRemove() }
    }
}
