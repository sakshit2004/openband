package com.openband.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.openband.app.model.DailyMetrics
import com.openband.app.model.ImportedDay
import java.time.LocalDate
import kotlin.math.roundToLong

internal enum class Measure(val label: String, val note: String, val read: (DailyMetrics) -> Double?, /** The same value in an export from another app. */ val other: (ImportedDay) -> Double?, val show: (Double) -> String) {
    SLEEP("Sleep", "asleep per night, on average", { it.sleep?.asleepMs?.toDouble() }, { it.sleep?.asleepMin?.times(60_000.0) }, { duration(it.roundToLong()) }),
    RECOVERY("Recovery", "average recovery, out of 100", { it.recovery }, { it.recovery }, { whole(it) }),
    RESTING("Resting heart rate", "average while resting", { it.restingHr }, { it.restingHr }, { "${whole(it)} bpm" }),
    HRV("Variability", "average heart rate variability", { it.hrvMs }, { it.hrvMs }, { "${whole(it)} ms" }),
    STRAIN("Strain", "average per day, out of 21", { it.strain }, { it.strain }, { decimal(it) }),
    STRESS("Stress", "average per day, out of 3", { it.stress }, { null }, { decimal(it) }),
}

/** One slot for every calendar day, oldest first, null where nothing was measured. */
internal fun series(rows: List<DailyMetrics>, today: LocalDate, days: Int, read: (DailyMetrics) -> Double?): List<Double?> {
    val byDate = rows.associateBy { it.date }
    return (days - 1 downTo 0).map { back -> byDate[today.minusDays(back.toLong())]?.let(read) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TrendsScreen(rows: List<DailyMetrics>, imported: List<ImportedDay>, today: LocalDate, first: Measure, firstDays: Int, onBack: () -> Unit, onDay: (LocalDate) -> Unit) {
    val palette = LocalPalette.current
    var measure by rememberSaveable { mutableStateOf(first) }
    /** A second measure, drawn below with the same days, since the two have different scales. */
    var second by rememberSaveable { mutableStateOf<Measure?>(null) }
    var range by rememberSaveable { mutableIntStateOf(firstDays) }
    val elsewhere = remember(imported) { mainDays(imported) }
    val days = if (range == ALL) allDays(listOfNotNull(rows.firstOrNull()?.date, elsewhere.keys.minOrNull()).minOrNull(), today) else range
    val source = imported.firstOrNull()?.source
    Screen(palette.surface) {
        ColourField(Field.trend, Field.trendInk) {
            PageBar("Trends", Field.trendInk, onBack)
            Column(Modifier.padding(start = Gutter, end = Gutter, top = 12.dp, bottom = 20.dp)) {
                val values = series(rows, today, days, measure.read)
                val known = values.filterNotNull()
                // Our own value always comes first. Theirs only fills days that this app did not measure.
                val theirs = values.mapIndexed { i, own -> if (own != null) null else elsewhere[today.minusDays(days - 1L - i)]?.let(measure.other) }
                val others = theirs.filterNotNull()
                val dated = if (days > LONG) "d MMM yyyy" else "d MMM"
                Text("${today.minusDays(days - 1L).show(dated)} to ${today.show(dated)}", style = Type.strong)
                if (known.size < 3 && others.size < 3) {
                    Text("Not enough days yet", Modifier.padding(top = 16.dp).semantics { heading() }, style = Type.headline)
                    Text(
                        "${measure.label} has ${if (known.isEmpty()) "no" else known.size} measured ${if (known.size == 1) "day" else "days"} here. A trend needs at least three.",
                        Modifier.padding(top = 10.dp),
                        style = Type.lead,
                    )
                } else {
                    val own = known.size >= 3
                    Text(measure.show((if (own) known else others).average()), Modifier.padding(top = 16.dp).semantics { heading() }, style = Type.hero)
                    Text(if (own) measure.note else "${measure.note}, from $source", style = Type.lead)
                    TrendChart(
                        values, theirs, if (own) known.average() else others.average(),
                        listOfNotNull(
                            measure.label,
                            if (known.isEmpty()) null else "${known.size} of $days days measured, from ${measure.show(known.min())} to ${measure.show(known.max())}",
                            if (others.isEmpty()) null else "${others.size} ${if (others.size == 1) "day" else "days"} from $source, from ${measure.show(others.min())} to ${measure.show(others.max())}",
                        ).joinToString(),
                        measure, today, source,
                    )
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.SpaceBetween) {
                        Text(today.minusDays(days - 1L).show(dated), style = Type.small)
                        Text("Today", style = Type.small)
                    }
                    Text(
                        (if (known.size + others.size == days) "" else if (days > LONG) "Breaks are days with no data. " else "Open dots are days with no data. ") + "The line across is ${if (own) "your average" else "the average from $source"}.",
                        Modifier.padding(top = 6.dp),
                        style = Type.small,
                    )
                    if (others.isNotEmpty()) {
                        Row(Modifier.padding(top = 10.dp), Arrangement.spacedBy(10.dp)) {
                            Canvas(Modifier.padding(top = 5.dp).size(14.dp)) { drawRoundRect(elsewhereColour, cornerRadius = CornerRadius(4.dp.toPx())) }
                            Text(
                                "From $source, ${others.size} ${if (others.size == 1) "day" else "days"}, ${measure.show(others.average())} on average." + if (measure == Measure.HRV) " $source measures this in its own way, so don't compare the two." else "",
                                style = Type.small,
                            )
                        }
                    }
                }
                FlowRow(Modifier.padding(top = 16.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                    Measure.entries.forEach { m ->
                        val on = m == measure
                        Pill(m.label, if (on) Field.trendInk else Color.White, if (on) Color.White else Field.trendInk, { measure = m; if (second == m) second = null }, selected = on)
                    }
                }
                second?.let { m ->
                    val own = series(rows, today, days, m.read)
                    fun whole(of: Measure) = List(days) { i -> elsewhere[today.minusDays(days - 1L - i)]?.let(of.other) }
                    Compared(measure, values to whole(measure), m, own to whole(m), source, today)
                }
                Text(if (second == null) "Compare with" else "Compared with", Modifier.padding(top = 20.dp), style = Type.strong)
                FlowRow(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                    Measure.entries.filter { it != measure }.forEach { m ->
                        val on = m == second
                        Pill(m.label, if (on) Field.trendInk else Color.Transparent, if (on) Color.White else Field.trendInk, { second = if (on) null else m }, selected = on, border = Field.trendInk)
                    }
                }
                FlowRow(Modifier.padding(top = 20.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                    listOf(14, 30, LONG, YEAR, ALL).forEach { n ->
                        val on = n == range
                        Pill(when (n) { ALL -> "All"; YEAR -> "1 year"; else -> "$n days" }, if (on) Field.trendInk else Color.Transparent, if (on) Color.White else Field.trendInk, { range = n }, selected = on, border = Field.trendInk)
                    }
                }
            }
        }
        val dates = today.minusDays(days - 1L)..today
        val own = rows.filter { it.date in dates }.associateBy { it.date }
        val recent = (own.keys + elsewhere.keys.filter { it in dates }).sortedDescending()
        var shown by remember(days) { mutableIntStateOf(DAY_ROWS) }
        if (recent.isEmpty()) return@Screen
        Column(Modifier.padding(start = Gutter, end = Gutter, top = 20.dp)) {
            DayRow(listOf("Day", "Sleep", "Recovery", "Strain"), Type.small, Type.small, palette.muted)
            recent.take(shown).forEach { date ->
                val d = own[date]
                val o = if (d == null) elsewhere[date] else null
                val name = if (date == today) "Today" else date.show(if (days > 14) "d MMM" else "EEE d")
                HorizontalDivider(color = palette.rule)
                Surface({ onDay(date) }, color = Color.Transparent, contentColor = palette.ink) {
                    DayRow(
                        listOf(
                            if (o == null) name else "$name\n${o.source}",
                            (d?.sleep?.asleepMs ?: o?.sleep?.asleepMin?.times(MINUTE))?.let(::duration) ?: NONE,
                            whole(d?.recovery ?: o?.recovery),
                            decimal(d?.strain ?: o?.strain),
                        ),
                        Type.strong, Type.body, palette.ink, Modifier.padding(vertical = 13.dp), merge = false,
                    )
                }
            }
            if (recent.size > shown) WideButton("Show more days", { shown += DAY_ROWS }, palette.panel, palette.ink, Modifier.padding(top = 12.dp))
        }
    }
}

private const val LONG = 90
private const val YEAR = 365
/** From the oldest day there is, measured here or brought in. */
internal const val ALL = 0

/** With less than two weeks of data the chart keeps its shortest range. */
internal fun allDays(oldest: LocalDate?, today: LocalDate): Int = maxOf(14L, oldest?.let { today.toEpochDay() - it.toEpochDay() + 1 } ?: 0).toInt()

private const val DAY_ROWS = 60

/** Between the field and the ink, so that it stays apart from both, also without colour. */
private val elsewhereColour = Color(0xFF3B74A8)

/** On how many of the days with both the two were on the same side of their averages. */
internal fun together(a: List<Double?>, b: List<Double?>): Pair<Int, Int>? {
    val both = a.zip(b).mapNotNull { (x, y) -> if (x != null && y != null) x to y else null }
    if (both.size < TOGETHER_DAYS) return null
    val middleA = both.map { it.first }.average()
    val middleB = both.map { it.second }.average()
    return both.count { (x, y) -> (x > middleA) == (y > middleB) } to both.size
}

private const val TOGETHER_DAYS = 10

/** Each pair holds this app's own values and those from an export. The two are never mixed when they are compared. */
@Composable
private fun Compared(first: Measure, values: Pair<List<Double?>, List<Double?>>, second: Measure, others: Pair<List<Double?>, List<Double?>>, source: String?, today: LocalDate) {
    Text(second.label, Modifier.padding(top = 24.dp).semantics { heading() }, style = Type.section)
    val own = others.first
    val theirs = others.second.mapIndexed { i, v -> if (own[i] == null) v else null }
    val fromOwn = own.filterNotNull().size >= 3
    val known = (if (fromOwn) own else theirs).filterNotNull()
    if (known.size < 3) {
        Text("Not enough measured days here. This needs at least three.", Modifier.padding(top = 4.dp))
        return
    }
    val all = (own + theirs).filterNotNull()
    Text("${second.show(known.average())} on average" + if (fromOwn) "" else ", from $source", Modifier.padding(top = 4.dp))
    TrendChart(own, theirs, known.average(), "${second.label}, ${all.size} of ${own.size} days, from ${second.show(all.min())} to ${second.show(all.max())}", second, today, source)
    val ours = together(values.first, own)
    val same = ours ?: together(values.second, others.second)
    val a = first.label.lowercase()
    val b = second.label.lowercase()
    Text(
        if (same == null) "Saying whether they move together needs $TOGETHER_DAYS days with both."
        else "On ${same.first} of ${same.second} days${if (ours == null) " from $source" else ""}, $a and $b were both above or both below their averages. Half would be chance, and moving together doesn't mean that one causes the other.",
        Modifier.padding(top = 8.dp), style = Type.small,
    )
}

@Composable
private fun DayRow(cells: List<String>, first: TextStyle, rest: TextStyle, colour: Color, modifier: Modifier = Modifier, merge: Boolean = true) {
    Row(if (merge) modifier.fillMaxWidth().semantics(mergeDescendants = true) {} else modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        cells.forEachIndexed { i, text ->
            Text(text, Modifier.weight(if (i == 0) 1.1f else 1f), color = colour, style = if (i == 0) first else rest, textAlign = if (i == 0) TextAlign.Start else TextAlign.End)
        }
    }
}

@Composable
private fun TrendChart(values: List<Double?>, theirs: List<Double?>, average: Double, description: String, measure: Measure, today: LocalDate, source: String?) {
    val known = (values + theirs).filterNotNull()
    val low = known.min()
    val span = (known.max() - low).takeIf { it > 0 } ?: 1.0
    val dot = if (values.size > 30) 1.5.dp else if (values.size > 14) 3.dp else 4.5.dp
    fun Density.across(size: Size, i: Int) = dot.toPx() + i * (size.width - 2 * dot.toPx()) / (values.size - 1)
    fun Density.up(size: Size, v: Double): Float = (size.height - 30.dp.toPx()).let { bottom -> (bottom - (v - low) / span * (bottom - 2 * dot.toPx())).toFloat() }
    val readings = Readings(values.size, { size, i -> Place(across(size, i), (values[i] ?: theirs[i])?.let { up(size, it) }) }) { i ->
        val value = (values[i] ?: theirs[i])?.let(measure.show)
        Reading(
            if (value == null) "No data" else if (values[i] == null) "$value, from $source" else value,
            dayText(today.minusDays(values.size - 1L - i), year = values.size > LONG),
        )
    }
    Chart(150.dp, description, Modifier.padding(top = 20.dp), readings) {
        val r = dot.toPx()
        fun x(i: Int) = across(size, i)
        fun y(v: Double) = up(size, v)
        val middle = y(average)
        drawLine(Field.trendRule, Offset(0f, middle), Offset(size.width, middle), 1.5.dp.toPx())
        val stroke = (if (values.size > LONG) 1.5.dp else 2.5.dp).toPx()
        fun line(of: List<Double?>, colour: Color) = of.forEachIndexed { i, v ->
            if (v == null) return@forEachIndexed
            val next = of.getOrNull(i + 1)
            if (next != null) drawLine(colour, Offset(x(i), y(v)), Offset(x(i + 1), y(next)), stroke, StrokeCap.Round)
            drawCircle(colour, if (values.size > LONG) stroke / 2 else r, Offset(x(i), y(v)))
        }
        line(theirs, elsewhereColour)
        line(values, Field.trendInk)
        if (values.size > LONG) return@Chart
        values.indices.filter { values[it] == null && theirs[it] == null }.forEach { drawCircle(Field.trendInk, r, Offset(x(it), size.height - r - 1.dp.toPx()), style = Stroke(1.5.dp.toPx())) }
    }
}
