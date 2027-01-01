package com.openband.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.openband.app.model.StressGap
import com.openband.app.model.StressPoint
import java.time.LocalDate
import java.time.ZoneId

/** Time in each third of the scale, lowest first. */
internal fun stressTimes(points: List<StressPoint>): List<Long> {
    val times = LongArray(3)
    points.forEach { p -> p.level?.let { times[it.toInt().coerceIn(0, 2)] += p.endMs - p.startMs } }
    return times.toList()
}

/** Why parts of the day have no level, longest first. */
internal fun stressGaps(points: List<StressPoint>): List<Pair<StressGap, Long>> =
    points.filter { it.gap != null }.groupBy { it.gap!! }.mapValues { (_, l) -> l.sumOf { it.endMs - it.startMs } }.toList().sortedByDescending { it.second }

private val StressGap.label: String
    get() = when (this) {
        StressGap.NO_BASELINE -> "Usual night not known yet"
        StressGap.ASLEEP -> "Asleep"
        StressGap.ACTIVE -> "Moving or exercising"
        StressGap.NOT_MEASURED -> "Not measured"
    }

private val StressGap.colour: Color
    get() = when (this) {
        StressGap.ASLEEP -> Field.asleep
        StressGap.ACTIVE -> Field.effort
        StressGap.NOT_MEASURED, StressGap.NO_BASELINE -> Color.Transparent
    }

@Composable
internal fun StressScreen(day: DayData?, points: List<StressPoint>?, usual: Double?, nights: Int, needed: Int, zone: ZoneId, today: LocalDate, onDate: (LocalDate) -> Unit, onBreathe: () -> Unit, onBack: () -> Unit) {
    val palette = LocalPalette.current
    val learning = nights < needed || points?.any { it.gap == StressGap.NO_BASELINE } == true
    Screen(palette.surface) {
        ColourField(Field.trend, Field.trendInk, minHeight = if (day == null) 220.dp else 0.dp) {
            PageBar("Stress through the day", Field.trendInk, onBack)
            if (day == null || points == null) return@ColourField
            DayStepper(if (day.isToday) "Today" else day.date.show("EEE d MMM"), Field.trendInk, day.date < today, { onDate(day.date.minusDays(1)) }, { onDate(day.date.plusDays(1)) })
            Column(Modifier.padding(start = Gutter, end = Gutter, top = 12.dp, bottom = 24.dp)) {
                val average = day.metrics?.stress
                val measured = points.any { it.level != null }
                Text(
                    when {
                        average != null -> "${decimal(average)} of 3"
                        learning && !measured -> "Stress starts after $needed nights"
                        measured -> "No average yet"
                        else -> "Not measured"
                    },
                    Modifier.semantics { heading() }, style = Type.headline,
                )
                Text(
                    when {
                        average != null && usual != null -> "on average. Your usual day is ${decimal(usual)}."
                        average != null -> "on average."
                        learning && !measured -> "${progress(nights, needed)} so far. The app first learns your resting heart rate and variability, then compares your day with them. Until then, this is your heart rate."
                        measured -> "An average needs an hour of readings."
                        else -> "Keep the band on while you are awake. This needs the exact time between beats."
                    },
                    Modifier.padding(top = 8.dp), style = Type.lead,
                )
                if (measured) {
                    StressChart(points, 170.dp, Modifier.padding(top = 20.dp), zone)
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.SpaceBetween) {
                        Text(clock(points.first().startMs, zone), style = Type.small)
                        Text(clock(points.last().endMs, zone), style = Type.small)
                    }
                }
            }
            if (!measured(points) && day.samples.isNotEmpty()) {
                HeartChart(remember(day) { dayChart(day) }, Field.trendRule, Field.trendInk, "Heart rate through the day, with breaks where nothing was recorded", 140.dp, markGaps = true) { line, i -> heartReading(line, i, zone) }
            }
        }
        Column(Modifier.padding(horizontal = Gutter)) {
            if (points != null && measured(points)) {
                SectionTitle("Time at each level", Modifier.padding(top = 28.dp))
                val times = stressTimes(points)
                listOf("Low", "Medium", "High").forEachIndexed { i, name -> Line(name, duration(times[i]), null) }
                val gaps = stressGaps(points)
                if (gaps.isNotEmpty()) {
                    SectionTitle("Left out", Modifier.padding(top = 28.dp))
                    gaps.forEach { (gap, ms) -> Line(gap.label, duration(ms), gap.colour) }
                    Text("Moving raises the heart rate too, so stress cannot be read then.", Modifier.padding(top = 8.dp), style = Type.small, color = palette.muted)
                }
            }
            Card(palette.panel, palette.ink, Modifier.padding(top = 28.dp)) {
                Text("Take a breathing break", Modifier.semantics { heading() }, style = Type.card)
                Text("Slow breathing for one, three or five minutes, with your heart rate before and after.", Modifier.padding(top = 6.dp))
                Pill("Open breathing", palette.strong, palette.onStrong, onBreathe, Modifier.padding(top = 12.dp))
            }
            Text("Worked out from your heart rate and the time between beats, compared with your own nights. Excitement, coffee and illness can look the same.", Modifier.padding(top = 16.dp), style = Type.small, color = palette.muted)
        }
    }
}

private fun measured(points: List<StressPoint>) = points.any { it.level != null }

@Composable
private fun Line(name: String, value: String, colour: Color?) {
    Row(Modifier.fillMaxWidth().padding(top = 12.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(10.dp)) {
        if (colour != null) Canvas(Modifier.padding(top = 5.dp).size(14.dp)) {
            if (colour == Color.Transparent) drawLine(Color.Gray, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 2.dp.toPx())
            else drawRoundRect(colour, cornerRadius = CornerRadius(4.dp.toPx()))
        }
        Text(name, Modifier.weight(1f), style = Type.strong)
        Text(value)
    }
}

/** A line where a level was read. Sleep and movement are bars along the bottom, and the rest stays empty. */
@Composable
internal fun StressChart(points: List<StressPoint>, height: Dp, modifier: Modifier = Modifier, /** null for the small one in a button, which cannot be read by touch. */ zone: ZoneId? = null) {
    val times = stressTimes(points)
    val words = "Stress through the day: low ${duration(times[0])}, medium ${duration(times[1])}, high ${duration(times[2])}"
    val ink = if (height > 100.dp) Field.trendInk else LocalPalette.current.ink
    val rule = if (height > 100.dp) Field.trendRule else LocalPalette.current.rule
    val from = points.first().startMs
    val span = (points.last().endMs - from).coerceAtLeast(1).toFloat()
    fun Density.up(size: Size, level: Double): Float {
        val stroke = 2.5.dp.toPx()
        return stroke + (1 - level / 3).toFloat() * (size.height - 14.dp.toPx() - 2 * stroke)
    }
    val readings = zone?.let {
        Readings(points.size, { size, i -> Place(((points[i].startMs + points[i].endMs) / 2 - from) / span * size.width, points[i].level?.let { up(size, it) }) }) { i ->
            val p = points[i]
            Reading(p.level?.let { "Stress ${decimal(it)} of 3" } ?: p.gap!!.label, timeText(p.startMs, p.endMs, zone))
        }
    }
    Chart(height, words, modifier, readings) {
        val bar = 8.dp.toPx()
        val stroke = 2.5.dp.toPx()
        fun x(ms: Long) = (ms - from) / span * size.width
        fun y(level: Double) = up(size, level)
        for (level in 0..3) drawLine(rule, Offset(0f, y(level.toDouble())), Offset(size.width, y(level.toDouble())), 1.dp.toPx())
        points.forEachIndexed { i, p ->
            val level = p.level
            if (level == null) {
                drawRect(p.gap!!.colour, Offset(x(p.startMs), size.height - bar), Size(x(p.endMs) - x(p.startMs), bar))
                return@forEachIndexed
            }
            val at = Offset(x((p.startMs + p.endMs) / 2), y(level))
            val next = points.getOrNull(i + 1)
            val after = next?.level
            if (after != null) drawLine(ink, at, Offset(x((next.startMs + next.endMs) / 2), y(after)), stroke, StrokeCap.Round)
            else drawCircle(ink, stroke * 0.8f, at)
        }
    }
}
