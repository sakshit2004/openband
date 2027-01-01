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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Last night's vitals against the person's own range. */
@Composable
internal fun HealthScreen(readings: List<VitalReading>, hasNight: Boolean, onJournal: () -> Unit, onBack: () -> Unit) {
    val palette = LocalPalette.current
    Screen(palette.surface) {
        ColourField(Field.heart) {
            Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                GlyphButton(Glyph.BACK, "Back", onBack, Field.ink)
                Text("Health monitor", style = Type.strong)
            }
            Column(Modifier.padding(start = Gutter, end = Gutter, top = 16.dp, bottom = 24.dp)) {
                Text(healthHeadline(readings), Modifier.semantics { heading() }, style = Type.headline)
                Text(if (readings.all { it.value == null }) "These are read while you sleep, so wear the band to bed with the phone close by." else "Measured while you slept last night, next to your own recent nights.", Modifier.padding(top = 10.dp), style = Type.lead)
            }
        }
        if (looksUnusual(readings)) {
            Card(palette.panel, palette.ink, Modifier.padding(start = Gutter, end = Gutter, top = 20.dp)) {
                Text("Last night looks different from usual", Modifier.semantics { heading() }, style = Type.card)
                Text("Did you have hard exercise, alcohol, travel or poor sleep? Any of these can do this. Adding it to your journal helps you spot what does.", Modifier.padding(top = 8.dp))
                Pill("Add to journal", palette.strong, palette.onStrong, onJournal, Modifier.padding(top = 12.dp))
            }
        }
        Column(Modifier.padding(horizontal = Gutter, vertical = 8.dp)) {
            readings.forEachIndexed { i, r ->
                if (i > 0) HorizontalDivider(color = palette.rule)
                VitalBlock(r, hasNight)
            }
            Text("These are compared only with your own nights, not with other people. This is not a medical check.", Modifier.padding(top = 12.dp), style = Type.small, color = palette.muted)
        }
    }
}

@Composable
private fun VitalBlock(r: VitalReading, hasNight: Boolean) {
    val palette = LocalPalette.current
    Column(Modifier.padding(vertical = 18.dp).semantics(mergeDescendants = true) {}) {
        Text(r.vital.label, style = Type.strong)
        Row(Modifier.padding(top = 2.dp), Arrangement.spacedBy(8.dp)) {
            Text(r.value?.let(r::show) ?: NONE, Modifier.alignByBaseline(), style = Type.headline)
            if (r.value != null) Text(r.vital.unit, Modifier.alignByBaseline(), color = palette.muted)
        }
        val value = r.value
        val usual = r.usual
        if (value != null && usual != null) RangeStrip(value, usual, r.side != 0, Modifier.padding(top = 10.dp))
        Text(vitalNote(r, hasNight), Modifier.padding(top = 8.dp), color = palette.muted)
    }
}

/** The usual range as a wide bar and last night as a dot. A dot outside the range is hollow as well as off the bar. */
@Composable
private fun RangeStrip(value: Double, usual: ClosedFloatingPointRange<Double>, outside: Boolean, modifier: Modifier) {
    val palette = LocalPalette.current
    Canvas(modifier.fillMaxWidth().height(28.dp)) {
        val margin = (usual.endInclusive - usual.start).coerceAtLeast(1.0) * 0.8
        val low = minOf(usual.start - margin, value - margin / 4)
        val high = maxOf(usual.endInclusive + margin, value + margin / 4)
        val dot = 9.dp.toPx()
        fun x(v: Double) = dot + ((v - low) / (high - low)).toFloat() * (size.width - 2 * dot)
        val middle = size.height / 2
        val bar = 14.dp.toPx()
        drawLine(palette.rule, Offset(0f, middle), Offset(size.width, middle), 3.dp.toPx())
        drawRoundRect(Field.heart, Offset(x(usual.start), middle - bar / 2), Size(x(usual.endInclusive) - x(usual.start), bar), CornerRadius(bar / 2))
        drawCircle(palette.surface, dot + 3.dp.toPx(), Offset(x(value), middle))
        drawCircle(palette.ink, dot, Offset(x(value), middle))
        if (outside) drawCircle(palette.surface, dot - 3.dp.toPx(), Offset(x(value), middle))
    }
}
