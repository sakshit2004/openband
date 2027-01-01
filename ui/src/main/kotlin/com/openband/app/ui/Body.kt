package com.openband.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.openband.app.model.Measurement
import com.openband.app.model.MeasurementKind
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Entered by the person, not measured by anything. */
internal const val PERSON = "person"

/** 250 ml is a glass, also when it is told to the assistant. */
internal val waterAmounts = listOf("Glass" to 250, "Bottle" to 500, "Large bottle" to 1000)

internal fun waterText(ml: Double): String = if (ml < 1000) "${ml.roundToInt()} ml" else "%.2f".format(Locale.ROOT, ml / 1000).trimEnd('0').trimEnd('.') + " l"

/** null for a day without an entry, which does not mean that nothing was drunk. */
internal fun waterDays(entries: List<Measurement>, zone: ZoneId): Map<LocalDate, Double> = entries.groupBy { it.day(zone) }.mapValues { (_, l) -> l.sumOf { it.value } }

internal fun Measurement.day(zone: ZoneId): LocalDate = Instant.ofEpochMilli(timeMs).atZone(zone).toLocalDate()

internal fun weightText(kg: Double, unit: WeightUnit): String = "%.1f ${unit.word}".format(Locale.ROOT, kg / unit.kg)

internal fun waterTile(entries: List<Measurement>, today: LocalDate, zone: ZoneId, onOpen: () -> Unit): Tile =
    waterDays(entries, zone)[today].let { Tile("Water", it?.let(::waterText) ?: NONE, if (it == null) "Nothing logged today" else "Logged today", onOpen) }

internal fun weightTile(entries: List<Measurement>, unit: WeightUnit, zone: ZoneId, onOpen: () -> Unit): Tile {
    val last = entries.lastOrNull()
    return Tile("Weight", last?.let { weightText(it.value, unit) } ?: NONE, last?.let { "On ${it.day(zone).show("d MMM")}" } ?: "Starts with your first entry", onOpen)
}

/** The newest weight against the one closest to a month before it, or null without one from at least two weeks earlier. */
internal fun weightChange(entries: List<Measurement>, unit: WeightUnit, zone: ZoneId): String? {
    val last = entries.lastOrNull() ?: return null
    val day = last.day(zone)
    val then = entries.filter { it.day(zone) <= day.minusDays(14) }.minByOrNull { abs(it.day(zone).toEpochDay() - day.minusDays(30).toEpochDay()) } ?: return null
    val change = (last.value - then.value) / unit.kg
    val since = "than on ${then.day(zone).show("d MMM yyyy")}"
    return if (abs(change) < 0.1) "The same as on ${then.day(zone).show("d MMM yyyy")}" else "${"%.1f".format(Locale.ROOT, abs(change))} ${unit.word} ${if (change > 0) "more" else "less"} $since"
}

/** @param entries the last days, oldest first */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WaterScreen(entries: List<Measurement>, today: LocalDate, zone: ZoneId, onAdd: (Int) -> Unit, onDelete: (Measurement) -> Unit, /** null without an assistant. */ onTell: (() -> Unit)?, onBack: () -> Unit) {
    val palette = LocalPalette.current
    val days = waterDays(entries, zone)
    val mine = entries.filter { it.day(zone) == today }
    Screen(palette.surface) {
        ColourField(Field.trend, Field.trendInk) {
            PageBar("Water", Field.trendInk, onBack)
            Column(Modifier.padding(start = Gutter, end = Gutter, top = 12.dp, bottom = 24.dp)) {
                val sum = days[today]
                if (sum == null) Text("Nothing logged today.", Modifier.semantics { heading() }, style = Type.headline)
                else {
                    Text(waterText(sum), Modifier.semantics { heading() }, style = Type.hero)
                    Text("logged today", style = Type.lead)
                }
                FlowRow(Modifier.padding(top = 16.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                    waterAmounts.forEach { (name, ml) -> Pill("$name, ${waterText(ml.toDouble())}", Field.trendInk, Color.White, { onAdd(ml) }) }
                    if (onTell != null) Pill("Tell the assistant", Color.Transparent, Field.trendInk, onTell, border = Field.trendInk)
                }
            }
        }
        Column(Modifier.padding(horizontal = Gutter)) {
            if (mine.isNotEmpty()) {
                SectionTitle("Today", Modifier.padding(top = 28.dp))
                mine.asReversed().forEach { m -> EntryRow(clock(m.timeMs, zone), waterText(m.value), "Delete ${waterText(m.value)} at ${clock(m.timeMs, zone)}") { onDelete(m) } }
            }
            SectionTitle("Last two weeks", Modifier.padding(top = 28.dp))
            if (days.isEmpty()) {
                Text("Nothing logged yet.", Modifier.padding(top = 8.dp), color = palette.muted)
            } else {
                Bars((13L downTo 0L).map { days[today.minusDays(it)]?.roundToInt() }, 120.dp, "Water for each of the last 14 days", Modifier.padding(top = 16.dp), waterBlue, palette.rule, at = { dayText(today.minusDays(13L - it)) }, missing = { "Nothing logged" }) { waterText(it.toDouble()) }
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.SpaceBetween) {
                    Text(today.minusDays(13).show("d MMM"), style = Type.small, color = palette.muted)
                    Text("Today", style = Type.small, color = palette.muted)
                }
                Text("Dots are days without an entry.", Modifier.padding(top = 6.dp), style = Type.small, color = palette.muted)
            }
            Text("How much is right depends on the day, the weather and you, so there is no target here.", Modifier.padding(top = 20.dp), style = Type.small, color = palette.muted)
        }
    }
}

/** Holds against the light and the dark surface. */
private val waterBlue = Color(0xFF4C8FC6)

/** Each entry is a dot. The line only leads from one to the next, since nobody weighs themselves every day. */
@Composable
private fun TrendLine(values: List<Double?>, description: String, read: (Int) -> Reading) {
    val known = values.filterNotNull()
    val span = (known.max() - known.min()).coerceAtLeast(1.0)
    val middle = (known.max() + known.min()) / 2
    val entries = values.indices.filter { values[it] != null }
    fun Density.dot(size: Size, i: Int): Offset {
        val r = 3.5.dp.toPx()
        return Offset(r + i * (size.width - 2 * r) / (values.size - 1), (size.height / 2 - (values[i]!! - middle) / span * (size.height - 2 * r)).toFloat())
    }
    Chart(130.dp, description, Modifier.padding(top = 20.dp), Readings(entries.size, { size, n -> dot(size, entries[n]).let { Place(it.x, it.y) } }) { read(entries[it]) }) {
        val dots = entries.map { dot(size, it) }
        dots.zipWithNext { a, b -> drawLine(Field.trendRule, a, b, 2.dp.toPx(), StrokeCap.Round) }
        dots.forEach { drawCircle(Field.trendInk, 3.5.dp.toPx(), it) }
    }
}

@Composable
internal fun EntryRow(label: String, value: String, delete: String, onDelete: () -> Unit) {
    val palette = LocalPalette.current
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Text(value, style = Type.strong)
        GlyphButton(Glyph.CLOSE, delete, onDelete, palette.muted)
    }
    HorizontalDivider(color = palette.rule)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WeightScreen(entries: List<Measurement>, unit: WeightUnit, today: LocalDate, zone: ZoneId, onAdd: () -> Unit, onDelete: (Measurement) -> Unit, onTell: (() -> Unit)?, onBack: () -> Unit) {
    val palette = LocalPalette.current
    Screen(palette.surface) {
        ColourField(Field.trend, Field.trendInk) {
            PageBar("Weight", Field.trendInk, onBack)
            Column(Modifier.padding(start = Gutter, end = Gutter, top = 12.dp, bottom = 24.dp)) {
                val last = entries.lastOrNull()
                if (last == null) {
                    Text("Log your weight now and then.", Modifier.semantics { heading() }, style = Type.headline)
                    Text("A line then shows where it is going. It is kept on this phone. If the assistant is on, your weight goes along only when it fits what you write.", Modifier.padding(top = 10.dp), style = Type.lead)
                } else {
                    Text(weightText(last.value, unit), Modifier.semantics { heading() }, style = Type.hero)
                    Text("on ${last.day(zone).show("EEE d MMM yyyy")}. " + (weightChange(entries, unit, zone)?.let { "$it." } ?: "A comparison needs two weeks between entries."), style = Type.lead)
                    val from = maxOf(entries.first().day(zone), today.minusDays(364))
                    val span = maxOf(14, (today.toEpochDay() - from.toEpochDay() + 1).toInt())
                    // The last one of a day counts.
                    val byDay = entries.associate { it.day(zone) to it.value / unit.kg }
                    val values = List(span) { byDay[today.minusDays(span - 1L - it)] }
                    if (values.filterNotNull().size >= 2) {
                        TrendLine(values, "Weight, ${values.filterNotNull().size} entries, from ${"%.1f".format(Locale.ROOT, values.filterNotNull().min())} to ${"%.1f".format(Locale.ROOT, values.filterNotNull().max())} ${unit.word}") { Reading("${"%.1f".format(Locale.ROOT, values[it])} ${unit.word}", dayText(today.minusDays(span - 1L - it), year = true)) }
                        Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.SpaceBetween) {
                            Text(today.minusDays(span - 1L).show("d MMM yyyy"), style = Type.small)
                            Text("Today", style = Type.small)
                        }
                    }
                }
                FlowRow(Modifier.padding(top = 16.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                    Pill("Add your weight", Field.trendInk, Color.White, onAdd)
                    if (onTell != null) Pill("Tell the assistant", Color.Transparent, Field.trendInk, onTell, border = Field.trendInk)
                }
            }
        }
        if (entries.isNotEmpty()) Column(Modifier.padding(horizontal = Gutter)) {
            SectionTitle("Entries", Modifier.padding(top = 28.dp))
            entries.asReversed().take(60).forEach { m -> EntryRow(m.day(zone).show("EEE d MMM yyyy") + if (m.source == PERSON) "" else ", from Health Connect", weightText(m.value, unit), "Delete the weight of ${m.day(zone).show("d MMM yyyy")}") { onDelete(m) } }
        }
    }
}

@Composable
internal fun WeightSheet(last: Double?, unit: WeightUnit, onUnit: (WeightUnit) -> Unit, onClose: () -> Unit, onSave: (Double) -> Unit) {
    val palette = LocalPalette.current
    var text by rememberSaveable { mutableStateOf("") }
    val value = field(text, (20.0 / unit.kg)..(400.0 / unit.kg))
    Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(start = Gutter, end = Gutter, bottom = 24.dp)) {
        SheetTitle("What do you weigh?", onClose)
        Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp)) {
            WeightUnit.entries.forEach { u -> Pill(u.word, if (u == unit) palette.strong else palette.panel, if (u == unit) palette.onStrong else palette.ink, { onUnit(u) }, selected = u == unit) }
        }
        OutlinedTextField(
            text, { text = it }, Modifier.fillMaxWidth().padding(top = 12.dp), label = { Text("Weight in ${unit.word}") }, textStyle = Type.body, singleLine = true, isError = value.isFailure,
            supportingText = { Text(if (value.isFailure) "Check this number" else last?.let { "Last time: ${weightText(it, unit)}" } ?: "Such as ${if (unit == WeightUnit.KG) "72.5" else "160"}") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        )
        val kg = value.getOrNull()?.let { it * unit.kg }
        WideButton("Save", { kg?.let(onSave) }, if (kg != null) palette.strong else palette.panel, if (kg != null) palette.onStrong else palette.muted, Modifier.padding(top = 16.dp), enabled = kg != null)
    }
}

internal fun water(ml: Int, now: Long) = Measurement(now, MeasurementKind.WATER_ML, ml.toDouble(), PERSON)
internal fun weight(kg: Double, now: Long) = Measurement(now, MeasurementKind.WEIGHT_KG, kg, PERSON)
