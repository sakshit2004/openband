package com.openband.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.openband.app.model.Measurement
import com.openband.app.model.StepsAccess
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.math.roundToInt

/** With a comma, such as 7,412. */
internal fun count(value: Int): String = "%,d".format(Locale.ENGLISH, value)

/** Steps by local day. A day without any record is absent, which is not the same as 0. */
internal fun stepDays(hours: List<Measurement>, zone: ZoneId): Map<LocalDate, Int> =
    hours.groupBy { Instant.ofEpochMilli(it.timeMs).atZone(zone).toLocalDate() }.mapValues { (_, day) -> day.sumOf { it.value }.roundToInt() }

/** One value for each hour of [date], null where the phone has no record. */
internal fun stepHours(hours: List<Measurement>, date: LocalDate, zone: ZoneId): List<Int?> {
    val byHour = hours.map { Instant.ofEpochMilli(it.timeMs).atZone(zone) to it.value }.filter { it.first.toLocalDate() == date }.groupBy({ it.first.hour }, { it.second })
    return (0..23).map { byHour[it]?.sum()?.roundToInt() }
}

internal fun stepsTile(access: StepsAccess, today: Int?, onOpen: () -> Unit): Tile = Tile(
    "Steps", today?.let(::count) ?: NONE,
    when {
        today != null -> "So far, from your phone"
        access == StepsAccess.NEEDS_PERMISSION -> "Tap to allow it"
        access == StepsAccess.NOT_AVAILABLE -> "Needs Health Connect"
        else -> "None counted yet today"
    },
    onOpen,
)

/** @param recent one value for each day, with today last. Today is not over yet, so it would pull the average down. */
internal fun stepsAverage(recent: List<Int?>): String {
    val whole = recent.dropLast(1).filterNotNull()
    return if (whole.size >= 3) "${count(whole.average().roundToInt())} a day on average, over ${whole.size} full days." else "An average appears after three full days."
}

/** @param hours the last [STEP_DAYS] days */
@Composable
internal fun StepsScreen(access: StepsAccess, hours: List<Measurement>, today: LocalDate, /** The hour it is. */ hour: Int, zone: ZoneId, onAllow: () -> Unit, onBack: () -> Unit) {
    val palette = LocalPalette.current
    val days = stepDays(hours, zone)
    val now = days[today]
    Screen(palette.surface) {
        ColourField(Field.effort) {
            PageBar("Steps", Field.ink, onBack)
            Column(Modifier.padding(start = Gutter, end = Gutter, top = 12.dp, bottom = 24.dp)) {
                when {
                    now != null -> {
                        Text(count(now), Modifier.semantics { heading() }, style = Type.hero)
                        Text("steps so far today, counted by your phone", style = Type.lead)
                        Bars(stepHours(hours, today, zone), 110.dp, "Steps for each hour of today", Modifier.padding(top = 16.dp), at = { "%02d:00 to %02d:00".format(Locale.ROOT, it, it + 1) }, missing = { if (it > hour) "Still to come" else "Not measured" }) { "${count(it)} steps" }
                        Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.SpaceBetween) { listOf("00:00", "12:00", "24:00").forEach { Text(it, style = Type.small) } }
                    }
                    access == StepsAccess.ALLOWED -> {
                        Text("No steps counted yet today.", Modifier.semantics { heading() }, style = Type.headline)
                        Text("Your phone adds them as you walk with it. New steps can take a while to show up.", Modifier.padding(top = 10.dp), style = Type.lead)
                    }
                    access == StepsAccess.NEEDS_PERMISSION -> {
                        Text("Your phone can count your steps.", Modifier.semantics { heading() }, style = Type.headline)
                        Text("The band gives no steps to this app. Android keeps the ones your phone counts, and asks you before this app may read them.", Modifier.padding(top = 10.dp), style = Type.lead)
                    }
                    else -> {
                        Text("Steps are not available on this phone.", Modifier.semantics { heading() }, style = Type.headline)
                        Text("They come from Health Connect, a part of Android that this phone doesn't have or that needs an update.", Modifier.padding(top = 10.dp), style = Type.lead)
                    }
                }
                if (access == StepsAccess.NEEDS_PERMISSION) Pill("Allow steps", Field.ink, Color.White, onAllow, Modifier.padding(top = 16.dp))
            }
        }
        Column(Modifier.padding(horizontal = Gutter)) {
            if (days.isNotEmpty()) {
                SectionTitle("Last two weeks", Modifier.padding(top = 28.dp))
                val recent = (13L downTo 0L).map { days[today.minusDays(it)] }
                Text(stepsAverage(recent), Modifier.padding(top = 4.dp), color = palette.muted)
                Bars(recent, 120.dp, "Steps for each of the last 14 days", Modifier.padding(top = 16.dp), Field.effort, palette.rule, at = { dayText(today.minusDays(13L - it)) }) { "${count(it)} steps" }
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.SpaceBetween) {
                    Text(today.minusDays(13).show("d MMM"), style = Type.small, color = palette.muted)
                    Text("Today", style = Type.small, color = palette.muted)
                }
                Column(Modifier.padding(top = 16.dp)) {
                    (0L..13L).map { today.minusDays(it) }.forEach { date ->
                        val steps = days[date]
                        HorizontalDivider(color = palette.rule)
                        Row(Modifier.fillMaxWidth().padding(vertical = 13.dp).semantics(mergeDescendants = true) {}, Arrangement.SpaceBetween) {
                            Text(if (date == today) "Today" else date.show("EEE d MMM"), style = Type.strong)
                            Text(steps?.let(::count) ?: "Not measured", color = if (steps == null) palette.muted else palette.ink)
                        }
                    }
                }
            }
            Text("Steps without the phone on you are missing, so this can read low.", Modifier.padding(top = 20.dp), style = Type.small, color = palette.muted)
        }
    }
}

/** One bar for each slot. A slot without a value gets a dot on the ground line instead of a bar. */
@Composable
internal fun Bars(values: List<Int?>, height: Dp, description: String, modifier: Modifier = Modifier, colour: Color = Field.ink, ground: Color = Field.effortDeep, /** The day or time of a slot. */ at: (Int) -> String, /** For a slot without a value. */ missing: (Int) -> String = { "Not measured" }, show: (Int) -> String) {
    val known = values.filterNotNull()
    val words = if (known.isEmpty()) "$description, none measured" else "$description, up to ${show(known.max())}"
    val top = (known.maxOrNull() ?: 0).coerceAtLeast(1)
    fun Density.tall(size: Size, v: Int): Float = if (v <= 0) 0f else ((size.height - 6.dp.toPx()) * v / top).coerceAtLeast(3.dp.toPx())
    val readings = Readings(values.size, { size, i -> Place((i + 0.5f) * size.width / values.size, values[i]?.let { size.height - 6.dp.toPx() - tall(size, it) }) }) { i -> Reading(values[i]?.let(show) ?: missing(i), at(i)) }
    Chart(height, words, modifier, readings) {
        val slot = size.width / values.size
        val gap = 2.dp.toPx()
        val floor = size.height - 6.dp.toPx()
        values.forEachIndexed { i, v ->
            val x = i * slot + gap / 2
            when {
                v == null -> drawCircle(ground, 2.dp.toPx(), Offset(x + (slot - gap) / 2, floor + 3.dp.toPx()))
                v > 0 -> {
                    val tall = tall(size, v)
                    drawRoundRect(colour, Offset(x, floor - tall), Size(slot - gap, tall), CornerRadius.Zero)
                }
            }
        }
        drawLine(ground, Offset(0f, floor + 0.5.dp.toPx()), Offset(size.width, floor + 0.5.dp.toPx()), 1.dp.toPx())
    }
}

internal const val STEP_DAYS = 31L
