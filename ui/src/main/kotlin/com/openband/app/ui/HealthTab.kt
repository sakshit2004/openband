package com.openband.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.openband.app.model.DailyMetrics
import com.openband.app.model.Fitness
import com.openband.app.model.StressPoint
import com.openband.app.model.Trend
import java.time.LocalDate

/** A value with its own page. Today and Health are lists of these, so a new feature only adds one more. */
internal data class Tile(val title: String, val value: String, val note: String, val onOpen: () -> Unit)

/** Two next to each other, as tall as the taller one. */
@Composable
internal fun Tiles(tiles: List<Tile>, modifier: Modifier = Modifier) {
    val palette = LocalPalette.current
    Column(modifier, Arrangement.spacedBy(12.dp)) {
        tiles.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(12.dp)) {
                pair.forEach { t ->
                    Surface(t.onOpen, Modifier.weight(1f).fillMaxHeight().heightIn(min = 104.dp), shape = RectangleShape, border = edge(), color = palette.panel, contentColor = palette.ink) {
                        Column(Modifier.padding(16.dp)) {
                            Text(t.title, style = Type.strong)
                            Text(t.value, Modifier.padding(top = 4.dp), style = Type.card)
                            Text(t.note, Modifier.padding(top = 2.dp), style = Type.small, color = palette.muted)
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

internal fun progress(nights: Int, needed: Int) = "$nights of $needed nights"

internal fun vitalTiles(readings: List<VitalReading>, onOpen: () -> Unit): List<Tile> = readings.map { r ->
    val note = when {
        r.usual == null -> if (r.nights >= r.nightsNeeded) "Usual range from tomorrow" else "Usual range: ${progress(r.nights, r.nightsNeeded)}"
        r.value == null -> "Not measured last night"
        r.side == 1 -> "Above your usual"
        r.side == -1 -> "Below your usual"
        else -> "In your usual range"
    }
    Tile(r.vital.label, r.value?.let { "${r.show(it)} ${r.vital.shortUnit}" } ?: NONE, note, onOpen)
}

/** [nights] is how many are known towards the usual night that stress is compared with. */
internal fun stressTile(day: DailyMetrics?, nights: Int, needed: Int, onOpen: () -> Unit): Tile = Tile(
    "Stress today", day?.stress?.let { "${decimal(it)} of 3" } ?: NONE,
    when {
        day?.stress != null -> "Average so far"
        nights < needed -> "${progress(nights, needed)} so far"
        nights == needed -> "Starts tomorrow"
        else -> "Not enough measured yet"
    },
    onOpen,
)

internal fun fitnessTile(fitness: Fitness?, onOpen: () -> Unit): Tile {
    val nights = fitness?.nights ?: 0
    val needed = fitness?.nightsNeeded ?: RECOVERY_NIGHTS
    return Tile(
        "Fitness",
        when (fitness?.restingHrTrend) {
            Trend.FALLING -> "Going down"
            Trend.STEADY -> "Steady"
            Trend.RISING -> "Going up"
            null -> NONE
        },
        when {
            fitness?.restingHrTrend != null -> "Resting heart rate"
            nights < needed -> progress(nights, needed)
            else -> "Shows a direction after four weeks"
        },
        onOpen,
    )
}

internal fun reportTile(rows: List<DailyMetrics>, today: LocalDate, onOpen: () -> Unit): Tile {
    val nights = rows.filter { it.date < today && it.date >= today.minusDays(7) }.mapNotNull { it.sleep?.asleepMs?.toDouble() }
    return Tile("Your week", nights.meanOrNull()?.let { duration(it.toLong()) } ?: NONE, if (nights.isEmpty()) "Report starts after one night" else "Average sleep. See the report", onOpen)
}

/** Everything about the body over time. Each part has its place from the first day and says what it still needs. */
@Composable
internal fun HealthTab(
    readings: List<VitalReading>,
    stress: List<StressPoint>,
    stressTile: Tile,
    fitness: Tile,
    onMonitor: () -> Unit,
    onTrends: () -> Unit,
    onReport: () -> Unit,
    more: List<Tile>,
) {
    val palette = LocalPalette.current
    Screen(palette.surface) {
        ColourField(Field.trend, Field.trendInk) {
            Column(Modifier.padding(start = Gutter, end = Gutter, top = 12.dp, bottom = 24.dp)) {
                Text("Health", style = Type.strong)
                Text(healthHeadline(readings), Modifier.padding(top = 16.dp).semantics { heading() }, style = Type.headline)
            }
        }
        Column(Modifier.padding(horizontal = Gutter)) {
            SectionTitle("Health monitor", Modifier.padding(top = 24.dp))
            Tiles(vitalTiles(readings, onMonitor) + Tile("All readings", if (looksUnusual(readings)) "Unusual" else "Last night", "Next to your usual range", onMonitor), Modifier.padding(top = 12.dp))

            SectionTitle("Stress through the day", Modifier.padding(top = 28.dp))
            Surface(stressTile.onOpen, Modifier.fillMaxWidth().padding(top = 12.dp), shape = RectangleShape, border = edge(), color = palette.panel, contentColor = palette.ink) {
                Column(Modifier.padding(16.dp)) {
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                        Text(stressTile.value, style = Type.card)
                        Text(stressTile.note, Modifier.weight(1f), style = Type.small, color = palette.muted)
                    }
                    if (stress.any { it.level != null }) StressChart(stress, 72.dp, Modifier.padding(top = 8.dp))
                }
            }

            SectionTitle("Over time", Modifier.padding(top = 28.dp))
            Tiles(
                listOf(
                    fitness,
                    Tile("Trends", "All days", "Sleep, recovery, strain and more", onTrends),
                    Tile("Reports", "Week, month", "Highest and lowest days, and what changed", onReport),
                ) + more,
                Modifier.padding(top = 12.dp),
            )
        }
    }
}

/** The bar at the top of a page opened from a tab. */
@Composable
internal fun PageBar(title: String, ink: Color, onBack: () -> Unit) {
    Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        GlyphButton(Glyph.BACK, "Back", onBack, ink)
        Text(title, style = Type.strong)
    }
}
