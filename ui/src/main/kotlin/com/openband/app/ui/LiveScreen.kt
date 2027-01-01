package com.openband.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.openband.app.model.BandState
import com.openband.app.model.DailyMetrics
import com.openband.app.model.HeartSample
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The highest, lowest and average of a day, from averages over whole minutes so that one odd beat is no record. */
internal data class HeartDay(val low: Int, val lowAt: Long, val high: Int, val highAt: Long, val average: Int)

internal fun heartDay(samples: List<HeartSample>): HeartDay? {
    val minutes = samples.groupBy { it.timeMs / MINUTE }.map { (minute, all) -> minute * MINUTE to all.map { it.bpm }.average() }
    val low = minutes.minByOrNull { it.second } ?: return null
    val high = minutes.maxBy { it.second }
    return HeartDay(low.second.roundToInt(), low.first, high.second.roundToInt(), high.first, minutes.map { it.second }.average().roundToInt())
}

/** A day worked out for drawing. At a reading a second that is too much to do while the screen is drawn. */
private class DrawnDay(val line: HeartLine, val sums: HeartDay?)

/** What of a day the graph shows. Only a running day has the two short ones. */
private enum class Stretch(val label: String, val ms: Long?) { DAY("24 hours", null), HOUR("1 hour", 60 * MINUTE), LAST_MINUTE("1 minute", MINUTE) }

/**
 * The heart rate now, of the whole day, and of every day before. All of it is read from what was stored.
 *
 * @param day null while it is read
 * @param days every scored day, in any order
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LiveScreen(live: LiveData?, band: BandState, date: LocalDate, today: LocalDate, day: DayData?, days: List<DailyMetrics>, zone: ZoneId, onDate: (LocalDate) -> Unit, onBack: () -> Unit) {
    val palette = LocalPalette.current
    val isToday = date == today
    var stretch by rememberSaveable { mutableStateOf(Stretch.DAY) }
    var all by rememberSaveable { mutableStateOf(false) }
    val drawn by produceState<DrawnDay?>(null, day) {
        if (day != null) value = withContext(Dispatchers.Default) {
            DrawnDay(HeartLine(day.startMs, date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(), 288, day.samples), heartDay(day.samples))
        }
    }
    val scroll = rememberScrollState()
    LaunchedEffect(date) { scroll.scrollTo(0) }
    Surface(Modifier.fillMaxSize(), color = palette.surface, contentColor = palette.ink) {
        Column(Modifier.verticalScroll(scroll).navigationBarsPadding().padding(bottom = 24.dp)) {
            ColourField(Field.heart) {
                PageBar("Heart rate", Field.ink, onBack)
                DayStepper(if (isToday) "Today" else date.show(if (date.year == today.year) "EEE d MMM" else "EEE d MMM yyyy"), Field.ink, !isToday, { onDate(date.minusDays(1)) }) { onDate(date.plusDays(1)) }
                Column(Modifier.padding(horizontal = Gutter)) {
                    if (isToday) {
                        Text(live?.bpm?.toString() ?: NONE, Modifier.padding(top = 4.dp), style = Type.live)
                        Text(if (live?.bpm != null) "beats per minute now" else "No reading in the last 10 seconds", style = Type.lead)
                        Text(statusText(band, zone), Modifier.padding(top = 4.dp), style = Type.small)
                        FlowRow(Modifier.padding(top = 16.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                            Stretch.entries.forEach { s -> Pill(s.label, if (s == stretch) Field.ink else Color.Transparent, if (s == stretch) Color.White else Field.ink, { stretch = s }, selected = s == stretch, border = Field.ink) }
                        }
                    }
                }
                val shown = if (isToday) stretch else Stretch.DAY
                val now = live?.nowMs ?: day?.endMs
                val line = remember(day, drawn, shown, if (shown == Stretch.DAY) null else live) {
                    when {
                        shown == Stretch.LAST_MINUTE -> live?.let { HeartLine(it.nowMs - LIVE_CHART_MS, it.nowMs + 1, 20, it.recent) }
                        shown == Stretch.DAY -> drawn?.line
                        day == null -> null
                        else -> {
                            val end = live?.nowMs ?: day.endMs
                            val newest = day.samples.lastOrNull()?.timeMs ?: 0
                            // The day is read once a minute, the last minute comes straight from the band.
                            HeartLine(end - 60 * MINUTE, end + 1, 60, day.samples + live?.recent.orEmpty().filter { it.timeMs > newest })
                        }
                    }
                }
                if (line != null && line.runs.isNotEmpty()) {
                    HeartChart(line, Field.heartDeep, Field.ink, if (shown == Stretch.DAY) "Heart rate of the whole day, with breaks where nothing was recorded" else "Heart rate of the last ${if (shown == Stretch.HOUR) "hour" else "minute"}", 190.dp, Modifier.padding(top = 20.dp), markGaps = shown == Stretch.DAY) { data, i ->
                        val ago = (data.endMs - data.time(i + 1)) / 1000
                        when {
                            shown == Stretch.LAST_MINUTE -> Reading(heartReading(data, i, zone).value, if (ago < 1) "Just now" else "About $ago seconds ago")
                            now != null && data.time(i) > now -> Reading("Still to come", timeText(data.time(i), data.time(i + 1), zone))
                            else -> heartReading(data, i, zone)
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), Arrangement.SpaceBetween) {
                        // Each of the four starts where its time is.
                        if (shown == Stretch.DAY) listOf("00:00", "06:00", "12:00", "18:00").forEach { Text(it, Modifier.weight(1f).padding(start = 4.dp), style = Type.small) }
                        val marks = when (shown) {
                            Stretch.DAY -> emptyList()
                            Stretch.HOUR -> listOf(clock(line.startMs, zone), clock((line.startMs + line.endMs) / 2, zone), "Now")
                            Stretch.LAST_MINUTE -> listOf("1 minute ago", "Now")
                        }
                        marks.forEach { Text(it, Modifier.padding(horizontal = 4.dp), style = Type.small) }
                    }
                } else if (day != null && drawn != null) {
                    Text(if (isToday) "Nothing recorded in this time yet." else "No heart rate was recorded on this day.", Modifier.padding(start = Gutter, end = Gutter, top = 24.dp), style = Type.headline)
                    Text("The band has to be on, with the phone nearby.", Modifier.padding(start = Gutter, end = Gutter, top = 10.dp, bottom = 24.dp), style = Type.lead)
                }
                Spacer(Modifier.height(12.dp))
            }
            Column(Modifier.padding(horizontal = Gutter)) {
                val sums = drawn?.sums
                if (day != null && sums != null) {
                    Row(Modifier.fillMaxWidth().padding(top = 20.dp), Arrangement.spacedBy(12.dp)) {
                        Figure("Lowest", "${sums.low}", "at ${clock(sums.lowAt, zone)}", Modifier.weight(1f))
                        Figure("Average", "${sums.average}", "bpm", Modifier.weight(1f))
                        Figure("Highest", "${sums.high}", "at ${clock(sums.highAt, zone)}", Modifier.weight(1f))
                    }
                    Text(recordedText(day) + ". Breaks in the graph are times without a reading.", Modifier.padding(top = 10.dp), style = Type.small, color = palette.muted)
                }
                if (isToday) Card(palette.panel, palette.ink, Modifier.padding(top = 24.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Figure("Variability", live?.hrvMs?.let { "${whole(it)} ms" } ?: NONE, null, Modifier.weight(1f))
                        Figure("Stress", live?.stress?.let { "${decimal(it)} of 3" } ?: NONE, null, Modifier.weight(1f))
                    }
                    val note = when {
                        live == null || live.bpm == null -> null
                        !live.hasBeatTiming -> "The band is not sending the exact time between beats, so variability stays empty."
                        live.hrvMs == null || live.stress == null -> "Sit still for a few minutes to fill these in."
                        else -> null
                    }
                    if (note != null) Text(note, Modifier.padding(top = 10.dp), style = Type.small)
                }
                val earlier = days.filter { it.date < today && it.coverage > 0 }.sortedByDescending { it.date }
                SectionTitle("Earlier days", Modifier.padding(top = 28.dp, bottom = 8.dp))
                HardLine()
                if (earlier.isEmpty()) Text("Each day is kept here from now on. Nothing is deleted unless you do it.", Modifier.padding(top = 12.dp), color = palette.muted)
                earlier.take(if (all) earlier.size else FIRST_DAYS).forEach { d ->
                    Surface({ onDate(d.date) }, Modifier.fillMaxWidth(), color = if (d.date == date) palette.strong else Color.Transparent, contentColor = if (d.date == date) palette.onStrong else palette.ink) {
                        Row(Modifier.heightIn(min = 52.dp).padding(vertical = 8.dp, horizontal = if (d.date == date) 12.dp else 0.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                            Text(d.date.show(if (d.date.year == today.year) "EEE d MMM" else "EEE d MMM yyyy"), Modifier.weight(1f), style = Type.strong)
                            Text(d.restingHr?.let { "Resting ${whole(it)} bpm" } ?: "${(d.coverage * 100).roundToInt()}% recorded", style = Type.small)
                        }
                    }
                    HorizontalDivider(color = palette.rule)
                }
                if (!all && earlier.size > FIRST_DAYS) Pill("Show all ${earlier.size} days", palette.panel, palette.ink, { all = true }, Modifier.padding(top = 16.dp))
            }
        }
    }
}

private const val FIRST_DAYS = 14
