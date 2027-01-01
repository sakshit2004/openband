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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.openband.app.model.Fitness
import com.openband.app.model.FitnessPoint
import com.openband.app.model.Trend
import com.openband.app.model.UserProfile
import kotlin.math.abs

internal fun fitnessWords(fitness: Fitness?): Headline {
    val change = fitness?.restingHrChange?.let { abs(it) }
    return when {
        fitness == null || fitness.nights < fitness.nightsNeeded ->
            Headline("Fitness starts after ${fitness?.nightsNeeded ?: RECOVERY_NIGHTS} nights", "${progress(fitness?.nights ?: 0, fitness?.nightsNeeded ?: RECOVERY_NIGHTS)} so far, out of the last 14. It follows your resting heart rate while you sleep.")
        fitness.restingHrTrend == Trend.FALLING -> Headline("Your resting heart rate is going down.", "By about ${decimal(change)} bpm. That often goes with getting fitter.")
        fitness.restingHrTrend == Trend.RISING -> Headline("Your resting heart rate is going up.", "By about ${decimal(change)} bpm. Less training can do this, and so can stress, poor sleep, alcohol or being ill.")
        fitness.restingHrTrend == Trend.STEADY -> Headline("Your resting heart rate is steady.", "It has stayed about the same.")
        else -> Headline("A direction needs four weeks.", "Your resting heart rate is known. Keep wearing the band at night to see where it is going.")
    }
}

@Composable
internal fun FitnessScreen(fitness: Fitness?, profile: UserProfile?, onProfile: () -> Unit, onBack: () -> Unit) {
    val palette = LocalPalette.current
    val words = fitnessWords(fitness)
    val points = fitness?.points.orEmpty()
    Screen(palette.surface) {
        ColourField(Field.trend, Field.trendInk) {
            PageBar("Fitness", Field.trendInk, onBack)
            Column(Modifier.padding(start = Gutter, end = Gutter, top = 16.dp, bottom = 24.dp)) {
                Text(words.title, Modifier.semantics { heading() }, style = Type.headline)
                Text(words.detail, Modifier.padding(top = 10.dp), style = Type.lead)
                if (points.size > 1) {
                    RestingChart(points)
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.SpaceBetween) {
                        Text(points.first().date.show("d MMM"), style = Type.small)
                        Text(points.last().date.show("d MMM"), style = Type.small)
                    }
                    Text("Resting heart rate, now ${whole(points.last().restingHr)} bpm. Each point is the middle of 14 nights.", Modifier.padding(top = 6.dp), style = Type.small)
                }
            }
        }
        Column(Modifier.padding(horizontal = Gutter)) {
            SectionTitle("Oxygen uptake (VO2 max)", Modifier.padding(top = 28.dp))
            val low = fitness?.vo2MaxLow
            val high = fitness?.vo2MaxHigh
            if (low != null && high != null) {
                Text("${whole(low)} to ${whole(high)}", Modifier.padding(top = 8.dp), style = Type.number)
                Text("ml per kg per minute. This is a rough guess from your highest and your resting heart rate, and probably reads high. Watch where it goes, and don't compare it with other people or with a lab test.", Modifier.padding(top = 4.dp), color = palette.muted)
            } else {
                Text(
                    if (profile?.maxHr == null) "This needs your measured highest heart rate, for example the peak of a very hard run. An estimate from your age is not good enough here." else "This needs enough recorded nights.",
                    Modifier.padding(top = 8.dp), color = palette.muted,
                )
                if (profile?.maxHr == null) Pill("Add it", palette.strong, palette.onStrong, onProfile, Modifier.padding(top = 12.dp))
            }
        }
    }
}

@Composable
private fun RestingChart(points: List<FitnessPoint>) {
    val low = points.minOf { it.restingHr }
    val high = points.maxOf { it.restingHr }
    // At least 6 bpm tall, so a small wobble does not look like a change.
    val span = maxOf(6.0, high - low)
    val base = (low + high - span) / 2
    val first = points.first().date.toEpochDay()
    val days = (points.last().date.toEpochDay() - first).coerceAtLeast(1)
    fun Density.dot(size: Size, p: FitnessPoint): Offset {
        val stroke = 2.5.dp.toPx()
        return Offset(
            stroke + (p.date.toEpochDay() - first).toFloat() / days * (size.width - 2 * stroke),
            (stroke + (1 - (p.restingHr - base) / span) * (size.height - 2 * stroke)).toFloat(),
        )
    }
    val readings = Readings(points.size, { size, i -> dot(size, points[i]).let { Place(it.x, it.y) } }) { Reading("${decimal(points[it].restingHr)} bpm", "Middle of 14 nights, to ${dayText(points[it].date)}") }
    Chart(140.dp, "Resting heart rate, from ${whole(low)} to ${whole(high)} bpm", Modifier.padding(top = 20.dp), readings) {
        val stroke = 2.5.dp.toPx()
        fun at(p: FitnessPoint) = dot(size, p)
        points.zipWithNext { a, b ->
            // Longer breaks stay open.
            if (b.date.toEpochDay() - a.date.toEpochDay() <= 7) drawLine(Field.trendInk, at(a), at(b), stroke, StrokeCap.Round)
        }
        drawCircle(Field.trendInk, 5.dp.toPx(), at(points.last()).let { Offset(it.x - 3.dp.toPx(), it.y) })
    }
}
