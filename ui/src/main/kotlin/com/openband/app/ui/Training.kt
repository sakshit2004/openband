package com.openband.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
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
import com.openband.app.model.DailyMetrics
import com.openband.app.model.EnergyPoint
import com.openband.app.model.StrainTarget
import com.openband.app.model.TrainingLoad
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToInt

/** Less than this is no real difference. */
private const val SAME_LOAD = 0.05

internal fun loadText(change: Double): String =
    if (abs(change) < SAME_LOAD) "About usual" else "${(abs(change) * 100).roundToInt()}% ${if (change > 0) "more" else "less"}"

/** After quiet weeks both ends can come out the same, which is nothing to aim for. */
internal val StrainTarget.isRange: Boolean get() = decimal(low) != decimal(high)

internal fun targetText(target: StrainTarget?): String = when {
    target == null -> "A strain to aim for needs 14 days with strain and this morning's recovery."
    target.isRange -> "Aim for ${decimal(target.low)} to ${decimal(target.high)} today. An estimate from your last 28 days and this morning's recovery."
    target.high < 1 -> "Your usual days are easy, so there is no range to aim for yet."
    else -> "Your usual days are too much alike for a range to aim for yet."
}

/** What is missing for the comparison, or null once it is there. */
internal fun loadNeeds(load: TrainingLoad?, rows: List<DailyMetrics>): String? {
    val needed = load?.daysNeeded ?: LOAD_DAYS
    val days = load?.daysMeasured ?: 0
    return when {
        load?.change != null -> null
        days < needed -> "$days of $needed days"
        rows.mapNotNull { it.strain }.all { it < 0.05 } -> "No strain to compare yet"
        else -> "Needs 5 of the last 7 days"
    }
}

internal fun recoveryText(hours: Double?): String = when {
    hours == null -> "Not known yet."
    hours < 1 -> "You are back to your usual level."
    else -> hours.roundToInt().let { "Roughly $it ${if (it == 1) "hour" else "hours"} until strain is back to your usual level." }
}

internal fun loadTile(load: TrainingLoad?, rows: List<DailyMetrics>, onOpen: () -> Unit): Tile = Tile(
    "Training load", load?.change?.let(::loadText) ?: NONE,
    loadNeeds(load, rows) ?: "Last 7 days against 28",
    onOpen,
)

/** @param canScoreStrain false without a birth year or highest heart rate, and then nothing here can start */
@Composable
internal fun LoadScreen(load: TrainingLoad?, rows: List<DailyMetrics>, today: LocalDate, canScoreStrain: Boolean, onProfile: () -> Unit, onBack: () -> Unit) {
    val palette = LocalPalette.current
    val needed = load?.daysNeeded ?: LOAD_DAYS
    Screen(palette.surface) {
        ColourField(Field.effort) {
            PageBar("Training load", Field.ink, onBack)
            Column(Modifier.padding(start = Gutter, end = Gutter, top = 16.dp, bottom = 24.dp)) {
                val change = load?.change
                Text(
                    when {
                        change == null && (load?.daysMeasured ?: 0) < needed -> "Training load starts after $needed days"
                        change == null -> "Nothing to compare right now."
                        abs(change) < SAME_LOAD -> "About as much as usual."
                        else -> "${loadText(change)} than usual."
                    },
                    Modifier.semantics { heading() }, style = Type.headline,
                )
                Text(
                    when {
                        change != null -> "Your strain in the last 7 days, compared with your last 28."
                        !canScoreStrain -> "It is built on strain, which needs your birth year or highest heart rate."
                        (load?.daysMeasured ?: 0) < needed -> "${load?.daysMeasured ?: 0} of $needed days with strain so far, out of the last 28."
                        rows.mapNotNull { it.strain }.all { it < 0.05 } -> "Your days had no strain worth counting, so there is no usual level yet."
                        else -> "Your last 28 days have enough strain, but this also needs 5 of the last 7 days."
                    },
                    Modifier.padding(top = 10.dp), style = Type.lead,
                )
                if (!canScoreStrain) Pill("Add it", Field.ink, Color.White, onProfile, Modifier.padding(top = 12.dp))
            }
        }
        Column(Modifier.padding(horizontal = Gutter)) {
            SectionTitle("Time to recover", Modifier.padding(top = 28.dp))
            Text(recoveryText(load?.recoveryHours), Modifier.padding(top = 8.dp), style = Type.card)
            Text("A rough guide. How strain and the next day's recovery go together is weak, so trust how you feel first.", Modifier.padding(top = 6.dp), style = Type.small, color = palette.muted)
            SectionTitle("Strain, last four weeks", Modifier.padding(top = 28.dp))
            val strain = series(rows, today, 28) { d -> d.strain.takeIf { d.coverage >= LOAD_COVERAGE } }
            val tooLittle = rows.filter { it.strain != null && it.coverage < LOAD_COVERAGE }.map { it.date }.toSet()
            if (strain.all { it == null }) {
                Text(if (tooLittle.isEmpty()) "No strain measured yet." else "No day with enough recorded yet.", Modifier.padding(top = 8.dp), color = palette.muted)
            } else {
                Bars(strain.map { v -> v?.let { (it * 10).roundToInt() } }, 120.dp, "Strain for each of the last 28 days", Modifier.padding(top = 16.dp), Field.effort, palette.rule, at = { dayText(today.minusDays(27L - it)) }, missing = { if (today.minusDays(27L - it) in tooLittle) "Too little recorded" else "Not measured" }) { "Strain ${decimal(it / 10.0)}" }
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.SpaceBetween) {
                    Text(today.minusDays(27).show("d MMM"), style = Type.small, color = palette.muted)
                    Text("Today", style = Type.small, color = palette.muted)
                }
                Text("Dots are days without strain, or with less than half the day recorded. They don't count.", Modifier.padding(top = 6.dp), style = Type.small, color = palette.muted)
            }
            Text("This compares you only with yourself. It says nothing about the risk of an injury.", Modifier.padding(top = 20.dp), style = Type.small, color = palette.muted)
        }
    }
}

private const val LOAD_DAYS = 20
/** The share of a day that must be recorded for its strain to count, as in the scores. */
private const val LOAD_COVERAGE = 0.5

/** In words, because the shape of the day says more than the number. */
internal fun energyWord(level: Double): String = if (level >= 67) "High" else if (level >= 34) "Medium" else "Low"

/** @param since the end of the step it was last known for, or null when that is just now */
internal data class EnergyLevel(val level: Double, val since: Long?)

/** More than this missing, and nothing after it is known, because effort may have gone unseen. */
private const val ENERGY_STOPS_MS = 90 * MINUTE

/** The last known level. null without any, and once too much of the day is missing. */
internal fun energyNow(points: List<EnergyPoint>, now: Long): EnergyLevel? {
    val last = points.lastOrNull { it.level != null } ?: return null
    val stopped = points.last().level == null && points.filter { it.level == null }.sumOf { it.endMs - it.startMs } > ENERGY_STOPS_MS
    return if (stopped) null else EnergyLevel(last.level!!, last.endMs.takeIf { now - it > 30 * MINUTE })
}

/** Why there is no energy yet, or null when nothing is missing that the person can know about. */
internal fun energyNeeds(day: DayData?, nights: Int, needed: Int, canScoreStrain: Boolean): String = when {
    !canScoreStrain -> "Needs your birth year"
    nights < needed -> progress(nights, needed)
    day?.recovery == null -> "Needs last night's recovery"
    else -> "Not enough measured yet"
}

internal fun energyTile(points: List<EnergyPoint>, needs: String, now: Long, zone: ZoneId, onOpen: () -> Unit): Tile {
    val known = energyNow(points, now)
    return Tile("Energy", known?.level?.let(::energyWord) ?: NONE, if (known != null) (if (known.since == null) "Our estimate for now" else "Our estimate at ${clock(known.since, zone)}") else if (points.any { it.level != null }) "Too much not recorded" else needs, onOpen)
}

@Composable
internal fun EnergyScreen(points: List<EnergyPoint>?, needs: String, canScoreStrain: Boolean, now: Long, zone: ZoneId, onProfile: () -> Unit, onBack: () -> Unit) {
    val palette = LocalPalette.current
    Screen(palette.surface) {
        ColourField(Field.trend, Field.trendInk) {
            PageBar("Energy through the day", Field.trendInk, onBack)
            Column(Modifier.padding(start = Gutter, end = Gutter, top = 16.dp, bottom = 24.dp)) {
                if (points == null) return@Column
                val known = energyNow(points, now)
                val top = points.filter { it.level != null }.maxByOrNull { it.level!! }
                Text(
                    if (known != null) "${energyWord(known.level)} ${if (known.since == null) "right now" else "at ${clock(known.since, zone)}"}." else if (top != null) "Not known right now." else "Energy starts from your recovery.",
                    Modifier.semantics { heading() }, style = Type.headline,
                )
                Text(
                    when {
                        top == null -> "$needs. It begins with last night's recovery and follows your day from there."
                        known == null -> "Too much of the day was not recorded, so the line stops there."
                        known.since != null -> "Nothing recorded since then. Highest around ${clock(top.startMs, zone)}."
                        else -> "Highest around ${clock(top.startMs, zone)} today."
                    },
                    Modifier.padding(top = 10.dp), style = Type.lead,
                )
                if (top == null && !canScoreStrain) Pill("Add it", Field.trendInk, Color.White, onProfile, Modifier.padding(top = 12.dp))
                if (top != null) {
                    EnergyChart(points, 170.dp, zone, Modifier.padding(top = 20.dp))
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.SpaceBetween) {
                        Text(clock(points.first().startMs, zone), style = Type.small)
                        Text(clock(points.last().endMs, zone), style = Type.small)
                    }
                }
            }
        }
        Column(Modifier.padding(horizontal = Gutter)) {
            SectionTitle("How it works", Modifier.padding(top = 28.dp))
            Text("It starts from your recovery, falls with time awake, effort and stress, and gets some back from naps.", Modifier.padding(top = 8.dp))
            Text("This is our own estimate, and it was never checked against how anyone feels. Look at the shape of the day, not at the exact height.", Modifier.padding(top = 12.dp), style = Type.small, color = palette.muted)
        }
    }
}

@Composable
private fun EnergyChart(points: List<EnergyPoint>, height: Dp, zone: ZoneId, modifier: Modifier) {
    val known = points.mapNotNull { it.level }
    val from = points.first().startMs
    val span = (points.last().endMs - from).coerceAtLeast(1).toFloat()
    fun Density.place(size: Size, p: EnergyPoint): Place {
        val stroke = 2.5.dp.toPx()
        return Place(((p.startMs + p.endMs) / 2 - from) / span * size.width, p.level?.let { stroke + (1 - it / 100).toFloat() * (size.height - 2 * stroke) })
    }
    val readings = Readings(points.size, { size, i -> place(size, points[i]) }) { i ->
        val p = points[i]
        Reading(p.level?.let { "${energyWord(it)} energy" } ?: "Not known", timeText(p.startMs, p.endMs, zone))
    }
    Chart(height, "Energy from ${energyWord(known.first()).lowercase()} to ${energyWord(known.last()).lowercase()}, at its lowest ${energyWord(known.min()).lowercase()}", modifier, readings) {
        val stroke = 2.5.dp.toPx()
        fun at(p: EnergyPoint) = place(size, p).let { Offset(it.x, it.y!!) }
        for (third in 0..3) (stroke + third / 3f * (size.height - 2 * stroke)).let { drawLine(Field.trendRule, Offset(0f, it), Offset(size.width, it), 1.dp.toPx()) }
        points.forEachIndexed { i, p ->
            if (p.level == null) return@forEachIndexed
            val next = points.getOrNull(i + 1)
            if (next?.level != null) drawLine(Field.trendInk, at(p), at(next), stroke, StrokeCap.Round) else drawCircle(Field.trendInk, stroke, at(p))
        }
    }
}
