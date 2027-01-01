package com.openband.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.openband.app.model.BandState
import com.openband.app.model.DailyMetrics
import com.openband.app.model.Insight
import com.openband.app.model.JournalEntry
import com.openband.app.model.UserProfile
import java.time.ZoneId
import kotlin.math.roundToLong

@Composable
internal fun TodayScreen(
    day: DayData?,
    /** Days before today. */
    history: List<DailyMetrics>,
    journal: List<JournalEntry>,
    live: LiveData?,
    band: BandState,
    profile: UserProfile?,
    zone: ZoneId,
    alarm: AlarmEntry?,
    readings: List<VitalReading>,
    /** Under the scores, each with its own page. */
    tiles: List<Tile>,
    onTiles: () -> Unit,
    /** What an update brought. Empty once the person closed it. */
    news: List<NewsItem>,
    onCloseNews: () -> Unit,
    actions: WorkoutActions?,
    onHealth: () -> Unit,
    insights: List<Insight>,
    /** null hides the assistant. */
    onAssistant: (() -> Unit)?,
    go: (Tab) -> Unit,
    onRecovery: () -> Unit,
    onLive: () -> Unit,
    onProfile: () -> Unit,
    onFixBand: () -> Unit,
    onDelete: (JournalEntry) -> Unit,
) {
    val palette = LocalPalette.current
    Screen(palette.surface) {
        ColourField(Field.heart, minHeight = if (day == null) 380.dp else 0.dp) {
            Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = Gutter), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                GlyphButton(Glyph.PERSON, "About you", onProfile, Field.ink)
                Text(day?.date?.show("EEE d MMM").orEmpty(), Modifier.weight(1f), style = Type.strong)
                Surface(onLive, shape = RoundedCornerShape(24.dp), color = Field.ink, contentColor = Color.White) {
                    Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        Heart(if (live?.bpm != null) Field.heart else Color(0xFF8D7276))
                        Text(live?.bpm?.let { "$it bpm" } ?: "No signal", style = Type.strong)
                    }
                }
            }
            if (day != null) {
                val words = remember(day, history) { headline(day, history, zone) }
                Column(Modifier.padding(horizontal = Gutter).heightIn(min = 130.dp)) {
                    Text(words.title, Modifier.padding(top = 16.dp).semantics { heading() }, style = Type.headline)
                    Text(words.detail, Modifier.padding(top = 10.dp), style = Type.lead)
                }
                val chart = remember(day) { dayChart(day) }
                HeartChart(chart, Field.heartDeep, Field.ink, "Heart rate today, with breaks where nothing was recorded", 120.dp, Modifier.padding(top = 12.dp), markGaps = true) { line, i -> heartReading(line, i, zone) }
                Surface(Modifier.fillMaxWidth(), color = Field.heartDeep, contentColor = Color.White) {
                    Row(Modifier.padding(horizontal = Gutter, vertical = 10.dp), Arrangement.SpaceBetween) {
                        Text(recordedText(day), style = Type.small.copy(fontWeight = Type.strong.fontWeight))
                    }
                }
            }
        }
        if (!band.isGood) {
            Row(Modifier.fillMaxWidth().padding(start = Gutter, end = Gutter, top = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Text(statusText(band, zone), Modifier.weight(1f), style = Type.strong)
                if (needsAction(band)?.action != null) Pill("Fix this", palette.strong, palette.onStrong, onFixBand)
            }
        }
        if (news.isNotEmpty()) NewsCard(news, onCloseNews, Modifier.padding(start = Gutter, end = Gutter, top = 16.dp))
        actions?.running?.let { RunningRow(it, actions.now, actions.onOpen, actions.onFinishLate, Modifier.padding(start = Gutter, end = Gutter, top = 16.dp)) }
        if (onAssistant != null) AskRow(onAssistant, Modifier.padding(start = Gutter, end = Gutter, top = 16.dp))
        val m = day?.metrics
        val night = day?.night
        val nights = history.count { it.sleep != null } + if (night != null) 1 else 0
        Row(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 20.dp), Arrangement.spacedBy(12.dp)) {
            ScoreButton("Recovery", whole(day?.recovery), if (day?.recovery == null) recoveryReason(nights) else "Out of 100", Modifier.weight(1f), onRecovery)
            ScoreButton(
                "Sleep",
                night?.let { duration(it.asleepMs ?: it.inBedMs) } ?: NONE,
                when {
                    night == null -> "Not measured"
                    isPartial(night, day.gaps) -> "Part of the night"
                    night.asleepMs == null -> "Whole night"
                    else -> "Asleep"
                },
                Modifier.weight(1f),
            ) { go(Tab.SLEEP) }
            ScoreButton("Strain", decimal(m?.strain), if (m?.strain == null) strainReason(profile, nights) else "Out of 21", Modifier.weight(1f)) { go(Tab.STRAIN) }
        }
        if (profile != null && !profile.canScoreStrain()) {
            Row(Modifier.fillMaxWidth().padding(start = Gutter, end = Gutter, bottom = 20.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Text("Strain and workouts need your birth year or highest heart rate.", Modifier.weight(1f), style = Type.strong)
                Pill("Add it", palette.strong, palette.onStrong, onProfile)
            }
        }
        Tiles(tiles, Modifier.padding(horizontal = Gutter))
        Pill("Choose tiles", Color.Transparent, palette.ink, onTiles, Modifier.padding(start = 8.dp, top = 4.dp))
        Surface(onHealth, Modifier.fillMaxWidth().padding(start = Gutter, end = Gutter, top = 12.dp), shape = RoundedCornerShape(20.dp), color = palette.panel, contentColor = palette.ink) {
            Column(Modifier.padding(18.dp)) {
                Text("Health monitor", Modifier.semantics { heading() }, style = Type.card)
                if (looksUnusual(readings)) Text("Last night looks different from usual", Modifier.padding(top = 4.dp), style = Type.strong)
                val usualResting = history.mapNotNull { it.restingHr }.meanOrNull()
                val usualHrv = history.mapNotNull { it.hrvMs }.meanOrNull()
                Vital("Resting heart rate", m?.restingHr?.let { "${whole(it)} bpm" }, usualResting?.let { "Average ${whole(it)} bpm" }, "Needs a recorded night")
                Vital("Heart rate variability", m?.hrvMs?.let { "${whole(it)} ms" }, usualHrv?.let { "Average ${whole(it)} ms" }, "Needs exact beat timing from the band")
                Vital("Breathing rate", m?.breathsPerMin?.let { "${decimal(it)} a minute" }, "While you slept", "Needs a night with exact beat timing")
                Text("See your usual range", Modifier.padding(top = 6.dp), style = Type.strong)
            }
        }
        if (alarm != null) AlarmRow(alarm, Modifier.padding(start = Gutter, end = Gutter, top = 12.dp))
        if (insights.isNotEmpty()) {
            Column(Modifier.padding(start = Gutter, end = Gutter, top = 28.dp)) {
                SectionTitle("Worth knowing")
                insights.distinctBy { it.id }.forEach { InsightCard(it, Modifier.padding(top = 12.dp), onAssistant) }
            }
        }
        Column(Modifier.padding(start = Gutter, end = Gutter, top = 28.dp)) {
            SectionTitle("Your journal today")
            if (journal.isEmpty()) {
                Text("Nothing yet. Tap + to add how you feel, coffee or drinks, or tell the assistant.", Modifier.padding(top = 8.dp), color = palette.muted)
            }
            journal.forEach { entry ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Text(entry.kind.label, Modifier.weight(1f), style = Type.strong)
                    Text(journalValue(entry), Modifier.weight(1f), textAlign = TextAlign.End)
                    Text(clock(entry.timeMs, zone), color = palette.muted)
                    GlyphButton(Glyph.CLOSE, "Delete ${entry.kind.label}", { onDelete(entry) }, palette.muted)
                }
                HorizontalDivider(color = palette.rule)
            }
        }
    }
}

/** Starts at the first reading on a day that began late, so a first day is not mostly blank. */
internal fun dayChart(day: DayData): HeartLine? {
    val first = day.samples.firstOrNull()?.timeMs ?: return null
    val start = if (first - day.startMs > (day.endMs - day.startMs) / 2) first else day.startMs
    return HeartLine(start, day.endMs, slots(start, day.endMs, 200), day.samples).takeIf { it.runs.isNotEmpty() }
}

internal fun recordedText(day: DayData): String {
    val coverage = day.metrics?.coverage
    val first = day.samples.firstOrNull() ?: return "No heart rate yet"
    if (coverage == null) return "First reading ${duration(day.endMs - first.timeMs)} ago"
    val span = day.endMs - day.startMs
    return "Recorded ${duration((coverage * span).roundToLong())} of ${duration(span)}"
}

@Composable
private fun ScoreButton(name: String, value: String, note: String, modifier: Modifier, onClick: () -> Unit) {
    Surface(onClick, modifier.heightIn(min = 88.dp), color = Color.Transparent, contentColor = LocalPalette.current.ink) { Figure(name, value, note, inButton = true) }
}

@Composable
private fun Vital(name: String, value: String?, note: String?, missing: String) {
    Column(Modifier.padding(vertical = 8.dp).semantics(mergeDescendants = true) {}) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text(name, Modifier.weight(1f), style = Type.strong)
            Text(value ?: NONE, style = Type.card)
        }
        val text = if (value == null) missing else note
        if (text != null) Text(text, style = Type.small, color = LocalPalette.current.muted)
    }
}
