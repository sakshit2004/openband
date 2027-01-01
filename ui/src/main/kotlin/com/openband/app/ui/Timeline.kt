package com.openband.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.openband.app.model.ImportedWorkout
import com.openband.app.model.JournalEntry
import com.openband.app.model.Measurement
import com.openband.app.model.StrengthSet
import java.time.LocalDate
import java.time.ZoneId

/** @param colour null for time that was not recorded */
internal data class Moment(val startMs: Long, val endMs: Long?, val title: String, val note: String?, val colour: Color?, /** The taps behind it, until the person says what it was. */ val taps: List<Measurement> = emptyList())

/** Several taps in a row mark one moment. */
private const val SAME_MARK_MS = MINUTE

/** Taps on the band that the person hasn't explained yet. An entry with the time of the first tap explains them. */
internal fun marks(taps: List<Measurement>, journal: List<JournalEntry>): List<List<Measurement>> {
    val groups = mutableListOf<MutableList<Measurement>>()
    taps.sortedBy { it.timeMs }.forEach { t -> if (groups.isNotEmpty() && t.timeMs - groups.last().last().timeMs <= SAME_MARK_MS) groups.last() += t else groups += mutableListOf(t) }
    return groups.filter { g -> journal.none { it.timeMs == g.first().timeMs } }
}

/** Shorter breaks are normal and would only fill the page. */
private const val SHOWN_GAP_MS = 15 * MINUTE

/** Everything known about a day, in order. */
internal fun moments(day: DayData, journal: List<JournalEntry>, sets: List<StrengthSet>, from: Elsewhere, exercise: List<ImportedWorkout>, zone: ZoneId, taps: List<Measurement> = emptyList()): List<Moment> {
    val marked = marks(taps, journal).map { Moment(it.first().timeMs, null, "You tapped your band", null, Field.heartDeep, it) }
    val night = day.night?.let { n ->
        Moment(n.startMs, n.endMs, if (n.asleepMs != null) "Asleep" else "Night", n.asleepMs?.let { "${duration(it)} asleep" + if (isPartial(n, day.gaps)) " in the part that was recorded" else "" } ?: "${duration(n.inBedMs)} from falling asleep to waking up", Field.asleep)
    }
    val naps = day.metrics?.naps.orEmpty().map { Moment(it.startMs, it.endMs, "Likely nap", duration(it.asleepMs ?: it.inBedMs), Field.asleep) }
    val workouts = day.workouts.map { w ->
        val lifted = w.logged?.let { l -> sets.count { it.workoutId == l.id } } ?: 0
        Moment(
            w.startMs, w.endMs, w.type ?: workoutName(w.startMs, zone),
            listOfNotNull(duration(w.durationMs), w.result?.let { "strain ${decimal(it.strain)}" }, if (lifted == 0) null else "$lifted ${if (lifted == 1) "set" else "sets"}").joinToString(),
            Field.effort,
        )
    }
    val said = journal.map { e -> Moment(e.timeMs, null, e.kind.label, listOfNotNull(journalValue(e).ifEmpty { null }, e.note.takeIf { it != journalValue(e) }).joinToString(". ").ifEmpty { null }, Field.heart) }
    fun theirs(startMs: Long, endMs: Long, title: String, note: String?, colour: Color) = Moment(startMs, endMs, "$title, from ${from.source}", note, colour)
    val elsewhere = from.days.mapNotNull { it.sleep }.map { s -> theirs(s.startMs, s.endMs, "Asleep", s.asleepMin?.let { "${duration(it * MINUTE)} asleep" }, Field.asleep) } +
        from.naps.map { theirs(it.startMs, it.endMs, "Nap", duration(it.asleepMin?.times(MINUTE) ?: (it.endMs - it.startMs)), Field.asleep) } +
        exercise.map { w -> theirs(w.startMs, w.endMs, w.type ?: "Workout", listOfNotNull(duration(w.endMs - w.startMs), w.strain?.let { "strain ${decimal(it)}" }).joinToString(), Field.effort) }
    // The evening before belongs to the page of that day.
    val gaps = day.gaps.map { maxOf(it.startMs, day.startMs) to minOf(it.endMs, day.endMs) }.filter { (a, b) -> b - a >= SHOWN_GAP_MS }
        .map { (a, b) -> Moment(a, b, "Not recorded", duration(b - a), null) }
    return (listOfNotNull(night) + naps + workouts + said + marked + gaps + elsewhere).sortedBy { it.startMs }
}

internal class MarkActions(val onName: (Long) -> Unit, val onRemove: (List<Measurement>) -> Unit)

@Composable
internal fun TimelineScreen(day: DayData?, journal: List<JournalEntry>, sets: List<StrengthSet>, from: Elsewhere, exercise: List<ImportedWorkout>, zone: ZoneId, today: LocalDate, taps: List<Measurement>, /** null without a store for taps. */ marks: MarkActions?, onDate: (LocalDate) -> Unit, onBack: () -> Unit) {
    val palette = LocalPalette.current
    Screen(palette.surface) {
        ColourField(Field.heart, minHeight = if (day == null) 220.dp else 0.dp) {
            PageBar("Your day in order", Field.ink, onBack)
            if (day == null) return@ColourField
            DayStepper(if (day.isToday) "Today" else day.date.show("EEE d MMM"), Field.ink, day.date < today, { onDate(day.date.minusDays(1)) }, { onDate(day.date.plusDays(1)) })
            val chart = remember(day) { dayChart(day) }
            if (chart == null) {
                Text("No heart rate was recorded.", Modifier.padding(horizontal = Gutter, vertical = 20.dp).semantics { heading() }, style = Type.headline)
            } else {
                HeartChart(chart, Field.heartDeep, Field.ink, "Heart rate through the day, with breaks where nothing was recorded", 130.dp, Modifier.padding(top = 12.dp), markGaps = true) { line, i -> heartReading(line, i, zone) }
                Row(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 6.dp), Arrangement.SpaceBetween) {
                    Text(clock(day.startMs, zone), style = Type.small)
                    Text(if (day.isToday) "Now" else "24:00", style = Type.small)
                }
            }
        }
        if (day == null) return@Screen
        val list = remember(day, journal, sets, from, exercise, taps) { moments(day, journal, sets, from, exercise, zone, taps) }
        Column(Modifier.padding(start = Gutter, end = Gutter, top = 24.dp)) {
            if (list.isEmpty()) Text("Nights, workouts and what you write in your journal show up here in order.", color = palette.muted)
            list.forEachIndexed { i, m ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(12.dp)) {
                    Text(clock(m.startMs, zone), Modifier.width(52.dp), style = Type.strong, color = if (m.colour == null) palette.muted else palette.ink)
                    Canvas(Modifier.width(14.dp).fillMaxHeight()) {
                        val middle = Offset(size.width / 2, 11.dp.toPx())
                        if (i < list.lastIndex) drawLine(palette.rule, middle, Offset(middle.x, size.height + 11.dp.toPx()), 2.dp.toPx())
                        drawCircle(palette.surface, 7.dp.toPx(), middle)
                        drawCircle(m.colour ?: palette.muted, if (m.colour == null) 3.dp.toPx() else 6.dp.toPx(), middle)
                    }
                    Column(Modifier.weight(1f).padding(bottom = 20.dp)) {
                        Text(m.title, style = Type.strong, color = if (m.colour == null) palette.muted else palette.ink)
                        listOfNotNull(m.note, m.endMs?.let { "until ${clock(it, zone)}" }).joinToString(", ").takeIf { it.isNotEmpty() }?.let { Text(it, style = Type.small, color = palette.muted) }
                        if (marks != null && m.taps.isNotEmpty()) Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Pill("Say what it was", palette.panel, palette.ink, { marks.onName(m.startMs) })
                            GlyphButton(Glyph.CLOSE, "Remove this mark", { marks.onRemove(m.taps) }, palette.muted)
                        }
                    }
                }
            }
            if (marks != null) Text("Tap your band to mark a moment. It shows up here, and you can say what it was later.", Modifier.padding(top = 8.dp), style = Type.small, color = palette.muted)
            ImportedCard(from.source, "Journal", answerLines(from.answers), palette.panel, palette.ink, Modifier.padding(top = 8.dp))
        }
    }
}
