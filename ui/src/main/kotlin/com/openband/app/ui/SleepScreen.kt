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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.openband.app.model.DailyMetrics
import com.openband.app.model.RecordingGap
import com.openband.app.model.SleepSession
import com.openband.app.model.SleepStage
import com.openband.app.model.UserProfile
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToLong

internal data class Lane(val stage: SleepStage, val name: String, val colour: Color)

private val asleepLane = Lane(SleepStage.ASLEEP, "Asleep", Field.asleep)
private val awakeLane = Lane(SleepStage.AWAKE, "Awake", Field.awake)
private val remLane = Lane(SleepStage.REM, "REM", Color(0xFFE4E4FF))
private val lightLane = Lane(SleepStage.LIGHT, "Light", Field.asleep)
private val deepLane = Lane(SleepStage.DEEP, "Deep", Color(0xFF8288E0))

/** Only the lanes the night can support: two without stages, and none when it could not be staged at all. */
internal fun lanesFor(night: SleepSession): List<Lane> {
    val found = night.stages.map { it.stage }.toSet()
    return when {
        found.isEmpty() -> emptyList()
        found.any { it == SleepStage.LIGHT || it == SleepStage.DEEP || it == SleepStage.REM } ->
            listOf(awakeLane, remLane, lightLane, deepLane) + if (SleepStage.ASLEEP in found) listOf(asleepLane.copy(name = "Asleep, stage unknown")) else emptyList()
        else -> listOf(awakeLane, asleepLane)
    }
}

internal fun certainty(night: SleepSession, gaps: List<RecordingGap>, recovery: Double?, corrected: Boolean = false, zone: ZoneId, around: List<RecordingGap> = emptyList()): String {
    around.maxByOrNull { it.endMs - it.startMs }?.let {
        return "Not very. Nothing was recorded from ${clock(it.startMs, zone)} to ${clock(it.endMs, zone)}, and your heart rate was just as calm on the other side. You probably slept longer. If so, edit the times."
    }
    val hole = missingMs(gaps, night.startMs, night.endMs)
    if (hole >= PARTIAL_NIGHT_MS) {
        return (if (corrected) "You set the times yourself. " else "Not very. ") + "${duration(hole)} of this night was not recorded" + if (recovery == null) ", so recovery is not scored." else "."
    }
    val start = when {
        corrected -> "You set the times yourself."
        night.confidence < 0.4 -> "Not very. This night was hard to read, so take the times loosely."
        night.confidence < 0.75 -> "Fairly sure about when you slept."
        else -> "Quite sure about when you slept."
    }
    val lanes = lanesFor(night)
    val end = when {
        lanes.isEmpty() -> " The app could not tell when you were awake in between, so that time is not taken off."
        lanes.size == 2 -> " Awake time is an estimate and usually reads low. Light, deep and REM sleep are left out, because heart rate alone cannot tell them apart well."
        else -> " Light, deep and REM sleep are estimates."
    }
    return start + end
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SleepScreen(day: DayData?, history: List<DailyMetrics>, zone: ZoneId, today: LocalDate, profile: UserProfile?, alarm: AlarmEntry?, tonight: Tile?, whoop: Elsewhere, onEdit: (() -> Unit)?, onConfirm: ((Boolean) -> Unit)?, onTimeline: () -> Unit, onDate: (LocalDate) -> Unit) {
    Screen(Field.night) {
        ColourField(Field.night, Field.nightInk) {
            if (day == null) return@ColourField
            val night = day.night
            val corrected = day.correction != null
            DayStepper(
                if (day.isToday) "Last night" else "Night to ${day.date.show("EEE d MMM")}",
                Field.nightInk, day.date < today, { onDate(day.date.minusDays(1)) }, { onDate(day.date.plusDays(1)) },
            )
            if (alarm != null && day.isToday) AlarmRow(alarm, Modifier.padding(start = Gutter, end = Gutter, top = 8.dp), Field.nightPanel)
            if (tonight != null && day.isToday) {
                Surface(tonight.onOpen, Modifier.fillMaxWidth().padding(start = Gutter, end = Gutter, top = 8.dp), shape = RectangleShape, border = edge(), color = Field.nightPanel, contentColor = Field.nightInk) {
                    Row(Modifier.padding(18.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(tonight.title, style = Type.strong)
                            Text(tonight.note, style = Type.small)
                        }
                        Text(tonight.value, style = Type.card)
                    }
                }
            }
            Column(Modifier.padding(horizontal = Gutter)) {
                if (night == null) {
                    Text(if (whoop.days.isEmpty()) "No night recorded" else "This app recorded no night", Modifier.padding(top = 20.dp).semantics { heading() }, style = Type.headline)
                    Text(if (whoop.days.isNotEmpty()) "These are the figures you brought in." else "Wear the band to bed and leave the phone close by with Bluetooth on." + if (day.isToday) " A night shows up about 15 minutes after it ends." else "", Modifier.padding(top = 10.dp), style = Type.lead)
                    if (onEdit != null && whoop.days.isEmpty()) Pill("Add this night", Field.nightInk, Field.night, onEdit, Modifier.padding(top = 16.dp))
                    ImportedNight(whoop, zone)
                    Naps(day.metrics?.naps.orEmpty(), zone)
                    Pill("See this day in order", Field.nightPanel, Field.nightInk, onTimeline, Modifier.padding(top = 20.dp))
                    return@Column
                }
                val asleep = night.asleepMs
                val partial = day.partial
                Text(duration(asleep ?: night.inBedMs), Modifier.padding(top = 16.dp).semantics { heading() }, style = Type.hero)
                val usual = history.filter { it.date < day.date }.mapNotNull { it.sleep?.asleepMs?.toDouble() }.takeIf { it.size >= 3 }?.average()
                Text(
                    when {
                        partial -> "asleep in the part that was recorded"
                        asleep == null -> "from falling asleep to waking up"
                        usual != null -> "asleep. Your average is ${duration(usual.roundToLong())}."
                        else -> "asleep"
                    },
                    Modifier.padding(top = 6.dp),
                    style = Type.lead,
                )
                val lanes = lanesFor(night)
                NightChart(night, lanes, day.gaps, zone, Modifier.padding(top = 24.dp))
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.SpaceBetween) {
                    listOf(night.startMs, (night.startMs + night.endMs) / 2, night.endMs).forEach { Text(clock(it, zone), style = Type.small) }
                }
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Text(if (corrected) "Corrected by you" else if (day.confirmed) "You said these times are right" else "Times found automatically", Modifier.weight(1f), style = Type.strong)
                    if (onEdit != null) Pill("Edit times", Field.nightPanel, Field.nightInk, onEdit)
                }
                if (onConfirm != null && !corrected) {
                    Pill(if (day.confirmed) "Take that back" else "These times are right", Field.nightPanel, Field.nightInk, { onConfirm(!day.confirmed) }, Modifier.padding(top = 8.dp))
                }
                if (missingMs(day.gaps, night.startMs, night.endMs) > 0) {
                    Text("Dashed parts were not recorded. Nothing is filled in.", Modifier.padding(top = 10.dp), style = Type.small)
                }
                FlowRow(Modifier.fillMaxWidth().padding(top = 20.dp), Arrangement.spacedBy(16.dp), Arrangement.spacedBy(16.dp), maxItemsInEachRow = 2) {
                    lanes.forEach { lane ->
                        val total = night.stages.filter { it.stage == lane.stage }.sumOf { it.durationMs }
                        Row(Modifier.weight(1f), Arrangement.spacedBy(10.dp)) {
                            Canvas(Modifier.padding(top = 5.dp).size(14.dp)) { drawRoundRect(lane.colour, cornerRadius = CornerRadius.Zero) }
                            Figure(lane.name, duration(total), null, muted = Field.nightInk)
                        }
                    }
                }
                val score = day.sleepScore
                if (score != null) {
                    Text("Sleep score ${whole(score)} out of 100", Modifier.padding(top = 20.dp), style = Type.card)
                    if (profile != null && profile.sleepNeedMin == null) Text("This assumes you need 8 hours. You can set your own under About you.", style = Type.small)
                }
                if (day.unscored) Text("Your times are saved. The night gets a score if enough heart rate was recorded in this time.", Modifier.padding(top = 20.dp))
                else if (score == null && asleep == null && !partial) Text("No sleep score, because too little of this night could be read.", Modifier.padding(top = 20.dp))
                Card(Field.nightPanel, Field.nightInk, Modifier.padding(top = 24.dp)) {
                    Text("How sure is this?", Modifier.semantics { heading() }, style = Type.card)
                    Text(certainty(night, day.gaps, day.recovery, corrected, zone, day.holesAround), Modifier.padding(top = 8.dp))
                }
                ImportedNight(whoop, zone)
                Naps(day.metrics?.naps.orEmpty(), zone)
                Pill("See this day in order", Field.nightPanel, Field.nightInk, onTimeline, Modifier.padding(top = 20.dp))
            }
        }
    }
}

/** Resting quietly looks almost the same, so these are worded as a guess and kept out of the night's total. */
@Composable
private fun Naps(naps: List<SleepSession>, zone: ZoneId) {
    if (naps.isEmpty()) {
        Text("Naps", Modifier.padding(top = 28.dp).semantics { heading() }, style = Type.section)
        Text("None found on this day. Naps of 45 minutes or more can show up here, if you wear the band and leave the phone alone.", Modifier.padding(top = 8.dp), style = Type.small)
        return
    }
    Text(if (naps.size == 1) "Likely nap" else "Likely naps", Modifier.padding(top = 28.dp).semantics { heading() }, style = Type.section)
    naps.forEach { nap ->
        Row(Modifier.fillMaxWidth().padding(top = 10.dp).semantics(mergeDescendants = true) {}, Arrangement.SpaceBetween) {
            Text("${clock(nap.startMs, zone)} to ${clock(nap.endMs, zone)}", style = Type.lead)
            Text(duration(nap.asleepMs ?: nap.inBedMs), style = Type.card)
        }
    }
    Text("Found from a calm heart rate while the phone was not used. It can also be quiet rest, and short naps are missed. Not added to the night.", Modifier.padding(top = 8.dp), style = Type.small)
}

/** The last minute belongs to what came before it. */
private fun stretchAt(night: SleepSession, ms: Long) = night.stages.firstOrNull { ms >= it.startMs && ms < it.endMs } ?: night.stages.lastOrNull { ms == night.endMs && it.endMs == ms }

private fun stageAt(night: SleepSession, ms: Long) = stretchAt(night, ms)?.stage

/** What is known about one moment of the night, and how long that stretch was. */
internal fun nightReading(night: SleepSession, lanes: List<Lane>, gaps: List<RecordingGap>, ms: Long, zone: ZoneId): Reading {
    val time = clock(ms, zone)
    if (gaps.any { ms >= it.startMs && ms < it.endMs }) return Reading("Not recorded", time)
    if (lanes.isEmpty()) return Reading("Part of the night", time)
    val stretch = stretchAt(night, ms) ?: return Reading("Not known", time)
    val name = lanes.firstOrNull { it.stage == stretch.stage }?.name ?: return Reading("Not known", time)
    return Reading(name, "$time, in a stretch of ${duration(stretch.durationMs)}")
}

@Composable
private fun NightChart(night: SleepSession, lanes: List<Lane>, gaps: List<RecordingGap>, zone: ZoneId, modifier: Modifier) {
    val rows = maxOf(1, lanes.size)
    val words = if (lanes.isEmpty()) "Whole night, without stages" else lanes.joinToString { l ->
        "${l.name} ${duration(night.stages.filter { it.stage == l.stage }.sumOf { it.durationMs })}"
    }
    val minutes = (night.inBedMs / MINUTE).toInt().coerceAtLeast(1)
    fun time(i: Int) = night.startMs + night.inBedMs * i / minutes
    val readings = Readings(minutes + 1, { size, i ->
        val lane = if (gaps.any { time(i) >= it.startMs && time(i) < it.endMs }) -1 else lanes.indexOfFirst { it.stage == stageAt(night, time(i)) }
        Place(size.width * i / minutes, if (lane < 0) null else size.height / rows * (lane + 0.5f))
    }) { nightReading(night, lanes, gaps, time(it), zone) }
    Chart((rows * 48).dp, words, modifier, readings) {
        val rowHeight = size.height / rows
        val bar = 32.dp.toPx()
        val radius = CornerRadius.Zero
        fun x(ms: Long) = ((ms - night.startMs).toDouble() / night.inBedMs.coerceAtLeast(1) * size.width).toFloat()
        if (lanes.isEmpty()) drawRoundRect(Field.asleep, Offset(0f, (rowHeight - bar) / 2), Size(size.width, bar), radius)
        lanes.forEachIndexed { i, lane ->
            val middle = rowHeight * (i + 0.5f)
            drawLine(Field.nightRule, Offset(0f, middle), Offset(size.width, middle), 1.dp.toPx())
            night.stages.filter { it.stage == lane.stage }.forEach { s ->
                val from = x(s.startMs)
                val width = (x(s.endMs) - from - 1.dp.toPx()).coerceAtLeast(2.dp.toPx())
                drawRoundRect(lane.colour, Offset(from, middle - bar / 2), Size(width, bar), radius)
            }
        }
        val edge = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 5.dp.toPx())))
        gaps.forEach { g ->
            val a = maxOf(g.startMs, night.startMs)
            val b = minOf(g.endMs, night.endMs)
            if (b <= a) return@forEach
            val at = Offset(x(a), 0f)
            val box = Size(x(b) - x(a), size.height)
            drawRoundRect(Field.night, at, box, CornerRadius.Zero)
            drawRoundRect(Color(0xFFB9BCF0), at, box, CornerRadius.Zero, style = edge)
        }
    }
}
