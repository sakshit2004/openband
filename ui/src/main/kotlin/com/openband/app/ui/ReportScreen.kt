package com.openband.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.openband.app.model.HeartZones
import com.openband.app.model.ImportedDay
import com.openband.app.model.PeriodReport
import com.openband.app.model.ReportLine
import com.openband.app.model.ReportValue
import com.openband.app.model.SleepRhythm
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

internal enum class Period(val label: String, val days: Long, val word: String) { WEEK("Week", 7, "week"), MONTH("Month", 30, "30 days") }

internal val ReportValue.label: String
    get() = when (this) {
        ReportValue.SLEEP_MIN -> "Sleep"
        ReportValue.SLEEP_SCORE -> "Sleep score"
        ReportValue.RECOVERY -> "Recovery"
        ReportValue.STRAIN -> "Strain"
        ReportValue.RESTING_HR -> "Resting heart rate"
        ReportValue.HRV -> "Heart rate variability"
        ReportValue.STRESS -> "Stress"
        ReportValue.BREATHING -> "Breathing rate"
        ReportValue.STEPS -> "Steps"
    }

internal fun ReportValue.show(v: Double): String = when (this) {
    ReportValue.SLEEP_MIN -> duration((v * 60_000).toLong())
    ReportValue.SLEEP_SCORE, ReportValue.RECOVERY -> whole(v)
    ReportValue.STEPS -> count(v.roundToInt())
    ReportValue.STRAIN, ReportValue.STRESS -> decimal(v)
    ReportValue.RESTING_HR -> "${whole(v)} bpm"
    ReportValue.HRV -> "${whole(v)} ms"
    ReportValue.BREATHING -> "${decimal(v)} a minute"
}

/** Compared as shown, so a change that rounds away is called none. */
internal fun changeText(value: ReportValue, line: ReportLine, period: String): String {
    val change = line.change ?: return "Not enough days to compare with the $period before."
    val size = value.show(abs(change))
    return if (size == value.show(0.0)) "About the same as the $period before." else "$size ${if (change > 0) "more" else "less"} than the $period before."
}

/** @param report by its last day and its length in days */
@Composable
internal fun ReportScreen(today: LocalDate, first: LocalDate?, limits: HeartZones?, imported: List<ImportedDay>, hasSteps: Boolean, rhythm: (LocalDate) -> SleepRhythm?, report: (LocalDate, Long) -> Flow<PeriodReport?>, onTrends: () -> Unit, onBack: () -> Unit) {
    val palette = LocalPalette.current
    var period by rememberSaveable { mutableStateOf(Period.WEEK) }
    var back by rememberSaveable { mutableIntStateOf(0) }
    // Today is still running, so a period ends yesterday.
    val to = today.minusDays(1 + back * period.days)
    val from = to.minusDays(period.days - 1)
    val loaded = remember(today, to, period) { report(to, period.days).map { Loaded(it) } }.collectAsStateWithLifecycle(null).value
    val found = loaded?.report
    val elsewhere = remember(imported, from, to) { mainDays(imported.filter { it.date in from..to }).values }
    val source = elsewhere.firstOrNull()?.source
    Screen(palette.surface) {
        ColourField(Field.trend, Field.trendInk) {
            PageBar("Reports", Field.trendInk, onBack)
            Row(Modifier.padding(horizontal = Gutter, vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
                Period.entries.forEach { p ->
                    val on = p == period
                    Pill(p.label, if (on) Field.trendInk else Color.Transparent, if (on) Color.White else Field.trendInk, { period = p; back = 0 }, selected = on, border = Field.trendInk)
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                GlyphButton(Glyph.BACK, "Earlier", { back++ }, Field.trendInk, enabled = first != null && from > first)
                Text("${from.show("d MMM")} to ${to.show("d MMM")}", style = Type.strong)
                GlyphButton(Glyph.FORWARD, "Later", { back-- }, Field.trendInk, enabled = back > 0)
            }
            Column(Modifier.padding(start = Gutter, end = Gutter, top = 12.dp, bottom = 24.dp)) {
                val sleep = found?.lines?.get(ReportValue.SLEEP_MIN)
                Text(
                    when {
                        loaded == null -> ""
                        found == null && source != null -> "$source measured ${elsewhere.size} of these ${period.days} days."
                        found == null -> "Nothing measured in these ${period.days} days."
                        sleep != null -> "You slept ${ReportValue.SLEEP_MIN.show(sleep.average)} a night."
                        else -> "No night was recorded in these ${period.days} days."
                    },
                    Modifier.semantics { heading() }, style = Type.headline,
                )
                Text(
                    when {
                        loaded == null -> ""
                        found == null && source != null -> "This app recorded nothing then, so these are $source's figures."
                        found == null -> "A report fills up by itself as you wear the band. Today is left out until it is over."
                        sleep != null -> changeText(ReportValue.SLEEP_MIN, sleep, period.word)
                        else -> "Wear the band to bed to add sleep and recovery."
                    },
                    Modifier.padding(top = 10.dp), style = Type.lead,
                )
            }
        }
        if (loaded == null) return@Screen
        Column(Modifier.padding(horizontal = Gutter)) {
            if (source != null) {
                ImportedCard(source, null, importedAverages(elsewhere), palette.panel, palette.ink, Modifier.padding(top = 20.dp, bottom = 8.dp))
                if (found == null) return@Column
            }
            ReportValue.entries.forEach { value ->
                val line = found?.lines?.get(value)
                if (value == ReportValue.STEPS && line == null && !hasSteps) return@forEach
                Column(Modifier.padding(vertical = 14.dp).semantics(mergeDescendants = true) {}) {
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
                        Text(value.label, Modifier.weight(1f).alignByBaseline(), style = Type.strong)
                        Text(line?.let { value.show(it.average) } ?: NONE, Modifier.alignByBaseline(), style = Type.card)
                    }
                    if (line == null) {
                        Text("Not measured", style = Type.small, color = palette.muted)
                    } else {
                        Text("${line.days} of ${period.days} days. ${changeText(value, line, period.word)}", style = Type.small, color = palette.muted)
                        // Compared as shown, so two equal numbers are not called highest and lowest.
                        if (value.show(line.highest.value) != value.show(line.lowest.value)) Text("Highest ${value.show(line.highest.value)} on ${line.highest.date.show("EEE d MMM")}, lowest ${value.show(line.lowest.value)} on ${line.lowest.date.show("EEE d MMM")}.", style = Type.small, color = palette.muted)
                    }
                }
                HorizontalDivider(color = palette.rule)
            }
            SectionTitle("How regular you sleep", Modifier.padding(top = 28.dp))
            val bed = found?.bedtimeSpreadMin
            val wake = found?.wakeSpreadMin
            Text(
                if (bed != null && wake != null) "You usually fall asleep within $bed minutes of your average time, and wake up within $wake minutes of it." else "This needs a few more recorded nights.",
                Modifier.padding(top = 8.dp),
            )
            val habit = remember(to, rhythm) { rhythm(to) }
            val nights = listOf("Weekdays" to habit?.weekdays, "Weekends" to habit?.weekend)
            Lines(nights.mapNotNull { (name, n) -> n?.let { "$name, ${it.nights} nights" to "${it.asleep.show()} to ${it.wake.show()}" } }, Modifier.padding(top = 4.dp))
            Text(rhythmText(habit), Modifier.padding(top = 8.dp), color = palette.muted)
            SectionTitle("Exercise", Modifier.padding(top = 28.dp))
            val workouts = found?.workouts ?: 0
            Text("${if (workouts == 0) "No" else workouts} ${if (workouts == 1) "workout" else "workouts"}." + (found?.workoutsBefore?.let { " The ${period.word} before had $it." } ?: ""), Modifier.padding(top = 8.dp))
            val zones = found?.zoneMs
            val time = zoneTime(zones, zones?.sum(), zones?.sum() ?: 0)
            if (time != null) ZoneBars(time, limits, Modifier.padding(top = 12.dp)) else Text("Time in zones needs your birth year or highest heart rate, and one recorded night.", Modifier.padding(top = 8.dp), color = palette.muted)
            WideButton("See every day in trends", onTrends, palette.panel, palette.ink, Modifier.padding(top = 28.dp))
        }
    }
}

internal fun rhythmText(rhythm: SleepRhythm?): String {
    val shift = rhythm?.weekendShiftMin ?: return "Comparing weekdays with weekends needs 5 weekday and 3 weekend nights."
    return if (abs(shift) < 15) "You sleep at about the same time on weekdays and at weekends." else "At weekends you sleep about ${duration(abs(shift) * MINUTE)} ${if (shift > 0) "later" else "earlier"}."
}

/** Tells "still loading" from "nothing measured". */
private class Loaded(val report: PeriodReport?)
