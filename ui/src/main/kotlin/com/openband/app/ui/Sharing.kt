package com.openband.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.openband.app.model.DataExport
import com.openband.app.model.HealthLink
import com.openband.app.model.HealthLinks
import com.openband.app.model.Measurement
import com.openband.app.model.MeasurementKind
import com.openband.app.model.SaveResult
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** The source of values that Health Connect gave us. */
internal const val HEALTH_CONNECT = "health_connect"

private val HealthLink.title: String
    get() = when (this) {
        HealthLink.WRITE_SLEEP -> "Your nights"
        HealthLink.WRITE_WORKOUTS -> "Your workouts"
        HealthLink.WRITE_HEART_RATE -> "Your heart rate"
        HealthLink.READ_WEIGHT -> "Weight"
        HealthLink.READ_BLOOD_PRESSURE -> "Blood pressure"
        HealthLink.READ_GLUCOSE -> "Glucose"
    }

private val HealthLink.note: String
    get() = when (this) {
        HealthLink.WRITE_SLEEP -> "When you fell asleep and woke up"
        HealthLink.WRITE_WORKOUTS -> "Their kind and times, never the route"
        HealthLink.WRITE_HEART_RATE -> "All readings from your band"
        HealthLink.READ_WEIGHT -> "From a scale that writes there. Shows on the Weight page"
        HealthLink.READ_BLOOD_PRESSURE, HealthLink.READ_GLUCOSE -> "From a device or app that writes there"
    }

private val writing = listOf(HealthLink.WRITE_SLEEP, HealthLink.WRITE_WORKOUTS, HealthLink.WRITE_HEART_RATE)

internal fun linksLine(available: Boolean, on: Set<HealthLink>): String =
    if (!available) "Not on this phone" else if (on.isEmpty()) "Nothing is shared" else "${on.size} of ${HealthLink.entries.size} on"

@Composable
internal fun HealthLinksRoute(links: HealthLinks, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val available by links.available.collectAsStateWithLifecycle()
    val on by links.on.collectAsStateWithLifecycle()
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    HealthLinksScreen(available, on, busy, message, links::set, {
        if (!busy) {
            busy = true
            message = null
            scope.launch {
                try {
                    message = if (links.removeWritten()) "Everything this app wrote is gone from Health Connect." else "That didn't work, so some of it may still be there. Try again, or delete it in Health Connect itself."
                } finally {
                    busy = false
                }
            }
        }
    }, onBack)
}

@Composable
internal fun HealthLinksScreen(available: Boolean, on: Set<HealthLink>, busy: Boolean, message: String?, onChange: (HealthLink, Boolean) -> Unit, onRemove: () -> Unit, onBack: () -> Unit) {
    val palette = LocalPalette.current
    var asking by rememberSaveable { mutableStateOf(false) }
    Screen(palette.surface) {
        ColourField(Field.trend, Field.trendInk) {
            PageBar("Health Connect", Field.trendInk, onBack)
            Column(Modifier.padding(start = Gutter, end = Gutter, top = 16.dp, bottom = 24.dp)) {
                Text(if (available) "You choose what is shared." else "Health Connect is not available on this phone.", Modifier.semantics { heading() }, style = Type.headline)
                Text(
                    if (available) "Health Connect is where health apps on Android exchange data. Other apps that you allow there can read what this app writes."
                    else "It is a part of Android that this phone doesn't have or that needs an update.",
                    Modifier.padding(top = 10.dp), style = Type.lead,
                )
            }
        }
        if (!available) return@Screen
        @Composable fun links(all: List<HealthLink>) = all.forEach { link ->
            ToggleRow(link.title, link.note, link in on) { onChange(link, it) }
            HorizontalDivider(color = palette.rule)
        }
        Column(Modifier.padding(horizontal = Gutter)) {
            if (message != null) Card(palette.panel, palette.ink, Modifier.padding(top = 20.dp)) { Text(message, style = Type.strong) }
            SectionTitle("This app writes", Modifier.padding(top = 28.dp))
            links(writing)
            SectionTitle("This app reads", Modifier.padding(top = 28.dp))
            links(HealthLink.entries - writing.toSet())
            Text("Both start with the last 30 days. Writing goes on every hour, and reading happens when you open this app. Turning one off stops it from now on. What was already written stays until you take it back here, even if you delete everything in this app.", Modifier.padding(top = 16.dp), color = palette.muted)
            WideButton(if (busy) "Taking it back" else "Take back what was written", { asking = true }, palette.panel, if (busy) palette.muted else palette.ink, Modifier.padding(top = 12.dp), enabled = !busy)
        }
    }
    if (asking) Confirm("Take back everything this app wrote?", "It is removed from Health Connect, and writing is turned off. This app keeps its own data. Copies that other apps already made are not removed.", "Take it back", "Leave it", palette, { asking = false }) { asking = false; onRemove() }
}

private val periods = listOf(30 to "30 days", 90 to "90 days", 365 to "A year", ALL to "Everything")

/** @param first the oldest day there is */
@Composable
internal fun ExportRoute(export: DataExport, /** Whether the cycle log is in use. While it is off, it isn't mentioned. */ cycleOn: Boolean, first: LocalDate?, today: LocalDate, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var days by rememberSaveable { mutableIntStateOf(30) }
    var cycle by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val from = if (days == ALL) minOf(first ?: today, today) else today.minusDays(days - 1L)
    fun run(what: String, work: suspend (LocalDate, LocalDate) -> SaveResult) {
        if (busy != null) return
        busy = what
        message = null
        scope.launch {
            try {
                message = when (work(from, today)) {
                    SaveResult.SAVED -> "The file was saved."
                    SaveResult.CANCELLED -> null
                    SaveResult.FAILED -> "The file could not be saved. Check that there is space, or try another place."
                }
            } finally {
                busy = null
            }
        }
    }
    ExportScreen(days, from, today, busy, message, { days = it }, { run("Saving the summary", export::saveSummary) }, { run("Saving the tables") { a, b -> export.saveTables(a, b, cycle && cycleOn) } }, onBack, cycle.takeIf { cycleOn }, { cycle = it }) { run("Saving the dashboard", export::saveDashboard) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExportScreen(days: Int, from: LocalDate, to: LocalDate, busy: String?, message: String?, onDays: (Int) -> Unit, onSummary: () -> Unit, onTables: () -> Unit, onBack: () -> Unit, /** null hides the choice. */ cycle: Boolean? = null, onCycle: (Boolean) -> Unit = {}, onDashboard: () -> Unit = {}) {
    val palette = LocalPalette.current
    Screen(palette.surface) {
        ColourField(Field.trend, Field.trendInk) {
            PageBar("Export", Field.trendInk, onBack)
            Column(Modifier.padding(start = Gutter, end = Gutter, top = 16.dp, bottom = 24.dp)) {
                Text("Take your data with you.", Modifier.semantics { heading() }, style = Type.headline)
                FlowRow(Modifier.padding(top = 16.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                    periods.forEach { (n, name) -> (n == days).let { on -> Pill(name, if (on) Field.trendInk else Color.White.copy(alpha = 0.5f), if (on) Color.White else Field.trendInk, { onDays(n) }, selected = on) } }
                }
                Text("${from.show("d MMM yyyy")} to ${to.show("d MMM yyyy")}", Modifier.padding(top = 12.dp), style = Type.lead)
            }
        }
        Column(Modifier.padding(horizontal = Gutter)) {
            val note = message ?: busy
            if (note != null) Card(palette.panel, palette.ink, Modifier.padding(top = 20.dp)) { Text(note, style = Type.strong) }
            SectionTitle("One page to show someone", Modifier.padding(top = 28.dp))
            Text("A PDF with your averages, for example for a doctor. The figures come from a band and are not a medical test.", Modifier.padding(top = 8.dp))
            WideButton("Save the summary", onSummary, palette.panel, if (busy == null) palette.ink else palette.muted, Modifier.padding(top = 12.dp), enabled = busy == null)
            SectionTitle("A dashboard for your computer", Modifier.padding(top = 28.dp))
            Text("One file for the browser of a computer, with charts of your nights, strain and trends, and your workouts and journal. It works without internet and sends nothing.", Modifier.padding(top = 8.dp))
            WideButton("Save the dashboard", onDashboard, palette.panel, if (busy == null) palette.ink else palette.muted, Modifier.padding(top = 12.dp), enabled = busy == null)
            SectionTitle("All the numbers", Modifier.padding(top = 28.dp))
            Text("A .zip with one table for each kind of data, with heart rate by the minute. Any spreadsheet can open them.", Modifier.padding(top = 8.dp))
            if (cycle != null) ToggleRow("With your cycle log", "Leave this off if someone else gets the file.", cycle, onCycle)
            WideButton("Save the tables", onTables, palette.panel, if (busy == null) palette.ink else palette.muted, Modifier.padding(top = 12.dp), enabled = busy == null)
            Text("You choose where a file goes. It holds health data and is not encrypted, so anyone who gets it can read it. To move to a new phone, use Backup instead: these files cannot be read back in. The tables also hold your meals and the names of your medicines, and the dashboard your journal. Your routes and your chat are in none of them.", Modifier.padding(top = 20.dp), style = Type.small, color = palette.muted)
        }
    }
}

internal data class Pressure(val timeMs: Long, val upper: Int, val lower: Int, val from: List<Measurement> = emptyList())

/** The two halves of a reading have the same time. Half a reading is left out. */
internal fun pressures(entries: List<Measurement>): List<Pressure> = entries.groupBy { it.timeMs }.mapNotNull { (t, l) ->
    val upper = l.firstOrNull { it.kind == MeasurementKind.BLOOD_PRESSURE_UPPER } ?: return@mapNotNull null
    val lower = l.firstOrNull { it.kind == MeasurementKind.BLOOD_PRESSURE_LOWER } ?: return@mapNotNull null
    Pressure(t, upper.value.roundToInt(), lower.value.roundToInt(), listOf(upper, lower))
}.sortedBy { it.timeMs }

private fun glucoseText(m: Measurement) = "%.1f mmol/l".format(Locale.ROOT, m.value)

/** @param entries blood pressure and glucose, oldest first */
internal fun readingsTile(entries: List<Measurement>, zone: ZoneId, onOpen: () -> Unit): Tile {
    val pressure = pressures(entries).lastOrNull()
    val glucose = entries.lastOrNull { it.kind == MeasurementKind.GLUCOSE }
    val at = pressure?.timeMs ?: glucose?.timeMs
    return Tile("Blood pressure, glucose", pressure?.let { "${it.upper}/${it.lower}" } ?: glucose?.let(::glucoseText) ?: NONE, at?.let { "On ${dayOf(it, zone).show("d MMM")}" } ?: "From Health Connect", onOpen)
}

/** Shows what another device measured, without judging it. */
@Composable
internal fun ReadingsScreen(entries: List<Measurement>, zone: ZoneId, onLinks: () -> Unit, onDelete: (List<Measurement>) -> Unit, onBack: () -> Unit) {
    val palette = LocalPalette.current
    val pressure = pressures(entries)
    val glucose = entries.filter { it.kind == MeasurementKind.GLUCOSE }
    Screen(palette.surface) {
        ColourField(Field.trend, Field.trendInk) {
            PageBar("Blood pressure and glucose", Field.trendInk, onBack)
            Column(Modifier.padding(start = Gutter, end = Gutter, top = 16.dp, bottom = 24.dp)) {
                val last = pressure.lastOrNull()
                when {
                    last != null -> {
                        Text("${last.upper}/${last.lower}", Modifier.semantics { heading() }, style = Type.hero)
                        Text("mmHg, on ${dayOf(last.timeMs, zone).show("EEE d MMM yyyy")} at ${clock(last.timeMs, zone)}", style = Type.lead)
                    }
                    glucose.isNotEmpty() -> {
                        Text(glucoseText(glucose.last()), Modifier.semantics { heading() }, style = Type.headline)
                        Text("on ${dayOf(glucose.last().timeMs, zone).show("EEE d MMM yyyy")} at ${clock(glucose.last().timeMs, zone)}", style = Type.lead)
                    }
                    else -> {
                        Text("The band can't measure these.", Modifier.semantics { heading() }, style = Type.headline)
                        Text("If you have a blood pressure cuff or a glucose meter that writes to Health Connect, this app can show its readings here.", Modifier.padding(top = 10.dp), style = Type.lead)
                    }
                }
                Pill("Choose what to read", Field.trendInk, Color.White, onLinks, Modifier.padding(top = 16.dp))
            }
        }
        Column(Modifier.padding(horizontal = Gutter)) {
            @Composable fun rows(title: String, all: List<Triple<Long, String, List<Measurement>>>) {
                if (all.isEmpty()) return
                SectionTitle(title, Modifier.padding(top = 28.dp, bottom = 8.dp))
                all.asReversed().take(60).forEach { (at, value, from) ->
                    val day = "${dayOf(at, zone).show("EEE d MMM")}, ${clock(at, zone)}"
                    EntryRow(day, value, "Delete $value, $day") { onDelete(from) }
                }
            }
            rows("Blood pressure", pressure.map { Triple(it.timeMs, "${it.upper}/${it.lower} mmHg", it.from) })
            rows("Glucose", glucose.map { Triple(it.timeMs, glucoseText(it), listOf(it)) })
            if (entries.isNotEmpty()) Text("Measured by your other devices and shown as they are. This app doesn't judge them. If one worries you, ask a doctor. Deleting one here leaves it in Health Connect.", Modifier.padding(top = 20.dp), style = Type.small, color = palette.muted)
        }
    }
}
