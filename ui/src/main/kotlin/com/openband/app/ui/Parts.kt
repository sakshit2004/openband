package com.openband.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal val DockSpace = 88.dp

/** Every line that holds something together. */
internal val EdgeWidth = 2.dp

/** A hard edge around [background]. Solid black or white needs none of its own. */
@Composable
internal fun edge(background: Color = LocalPalette.current.panel, ink: Color = LocalContentColor.current): BorderStroke =
    BorderStroke(EdgeWidth, if (background == Field.ink && ink != LocalPalette.current.ink || background == LocalPalette.current.strong) background else ink)

/** The dock itself, without the system's navigation bar below it. */
internal val DockHeight = 64.dp
internal val Gutter = 20.dp

/** A scrolling screen that leaves room for the dock. */
@Composable
internal fun Screen(background: Color, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier.fillMaxSize(), color = background, contentColor = LocalPalette.current.ink) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            content()
            Spacer(Modifier.height(DockSpace + 24.dp))
        }
    }
}

/** The colour field at the top of a screen. It reaches under the status bar. */
@Composable
internal fun ColourField(colour: Color, ink: Color = Field.ink, minHeight: Dp = 0.dp, content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), color = colour, contentColor = ink) {
        Column(Modifier.statusBarsPadding().padding(top = 12.dp).heightIn(min = minHeight), content = content)
    }
}

@Composable
internal fun Pill(
    label: String,
    background: Color,
    ink: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean? = null,
    border: Color? = null,
) {
    val shape = RectangleShape
    val stroke = if (background == Color.Transparent) border?.let { BorderStroke(EdgeWidth, it) } else edge(background, border ?: ink)
    val content: @Composable () -> Unit = {
        Box(Modifier.heightIn(min = 44.dp).padding(horizontal = 16.dp, vertical = 10.dp), Alignment.Center) {
            Text(label, style = Type.strong, textAlign = TextAlign.Center)
        }
    }
    if (selected == null) {
        Surface(onClick, modifier, shape = shape, color = background, contentColor = ink, border = stroke, content = content)
    } else {
        Surface(selected, onClick, modifier, shape = shape, color = background, contentColor = ink, border = stroke, content = content)
    }
}

@Composable
internal fun WideButton(label: String, onClick: () -> Unit, background: Color, ink: Color, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Surface(onClick, modifier.fillMaxWidth(), enabled = enabled, shape = RectangleShape, border = if (background == Color.Transparent) null else edge(background, ink), color = background, contentColor = ink) {
        Box(Modifier.heightIn(min = 56.dp).padding(16.dp), Alignment.Center) { Text(label, style = Type.strong.copy(fontSize = Type.lead.fontSize)) }
    }
}

@Composable
internal fun Card(background: Color, ink: Color, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier.fillMaxWidth(), shape = RectangleShape, border = edge(background, ink), color = background, contentColor = ink) {
        Column(Modifier.padding(18.dp), content = content)
    }
}

@Composable
internal fun SectionTitle(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier.semantics { heading() }, style = Type.section)

internal enum class Glyph { BACK, FORWARD, CLOSE, PLUS, MINUS, PERSON, SEND, MIC }

@Composable
internal fun GlyphButton(glyph: Glyph, label: String, onClick: () -> Unit, ink: Color, modifier: Modifier = Modifier, background: Color = Color.Transparent, size: Dp = 48.dp, enabled: Boolean = true) {
    Surface(onClick, modifier.size(size).semantics { contentDescription = label; role = Role.Button }, enabled = enabled, shape = RectangleShape, color = background, contentColor = ink) {
        Box(contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(24.dp)) { glyph(glyph, if (enabled) ink else ink.copy(alpha = 0.35f)) }
        }
    }
}

private fun DrawScope.glyph(glyph: Glyph, colour: Color) {
    val u = size.width / 24f
    val width = 2.6f * u
    fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
        drawLine(colour, Offset(x1 * u, y1 * u), Offset(x2 * u, y2 * u), width, StrokeCap.Square)
    when (glyph) {
        Glyph.BACK -> { line(15f, 5f, 8f, 12f); line(8f, 12f, 15f, 19f) }
        Glyph.FORWARD -> { line(9f, 5f, 16f, 12f); line(16f, 12f, 9f, 19f) }
        Glyph.CLOSE -> { line(6f, 6f, 18f, 18f); line(18f, 6f, 6f, 18f) }
        Glyph.PLUS -> { line(12f, 5f, 12f, 19f); line(5f, 12f, 19f, 12f) }
        Glyph.MINUS -> line(5f, 12f, 19f, 12f)
        Glyph.SEND -> { line(12f, 19f, 12f, 5f); line(6f, 11f, 12f, 5f); line(18f, 11f, 12f, 5f) }
        Glyph.MIC -> {
            drawLine(colour, Offset(12f * u, 6.5f * u), Offset(12f * u, 11f * u), 6f * u, StrokeCap.Round)
            drawArc(colour, 0f, 180f, false, Offset(5.5f * u, 5f * u), Size(13f * u, 13f * u), style = Stroke(width, cap = StrokeCap.Round))
            line(12f, 18f, 12f, 21f)
        }
        Glyph.PERSON -> {
            drawCircle(colour, 4f * u, Offset(12f * u, 8f * u), style = Stroke(width))
            drawArc(colour, 180f, 180f, false, Offset(4.5f * u, 14f * u), Size(15f * u, 13f * u), style = Stroke(width, cap = StrokeCap.Round))
        }
    }
}

@Composable
internal fun Heart(colour: Color, modifier: Modifier = Modifier) = Canvas(modifier.size(16.dp)) {
    val u = size.width / 16f
    val path = Path().apply {
        moveTo(8 * u, 14 * u)
        lineTo(2 * u, 8 * u)
        cubicTo(-0.6f * u, 5 * u, 3.6f * u, 0.4f * u, 8 * u, 3.8f * u)
        cubicTo(12.4f * u, 0.4f * u, 16.6f * u, 5 * u, 14 * u, 8 * u)
        close()
    }
    drawPath(path, colour)
}

/** Heart rate as a landscape. Runs are drawn separately, so missing time stays empty. */
@Composable
internal fun HeartChart(
    data: HeartLine?,
    fill: Color,
    line: Color,
    description: String,
    height: Dp,
    modifier: Modifier = Modifier,
    markGaps: Boolean = false,
    /** The words for one slot of [data]. */
    read: (HeartLine, Int) -> Reading,
) {
    val runs = data?.runs.orEmpty()
    val points = remember(data) { runs.flatten() }
    val low = points.minOfOrNull { it.bpm } ?: 0f
    // At least 30 bpm tall, so a calm minute does not look like a workout.
    val span = maxOf(30f, (points.maxOfOrNull { it.bpm } ?: 0f) - low)
    fun Density.up(size: Size, bpm: Float): Float {
        val floor = size.height * 0.75f
        return floor - (bpm - low) / span * (floor - 2.dp.toPx())
    }
    val readings = data?.takeIf { points.isNotEmpty() }?.let { line ->
        Readings(line.slots, { size, i -> Place((i + 0.5f) / line.slots * size.width, line.bpm(i)?.let { up(size, it) }) }) { read(line, it) }
    }
    Chart(height, description, modifier, readings) {
        if (points.isEmpty()) return@Chart
        val stroke = 2.dp.toPx()
        fun x(p: HeartPoint) = p.at * size.width
        fun y(p: HeartPoint) = up(size, p.bpm)
        runs.forEach { run ->
            if (run.size == 1) {
                drawCircle(line, stroke, Offset(x(run[0]), y(run[0])))
                return@forEach
            }
            val top = Path().apply { run.forEachIndexed { i, p -> if (i == 0) moveTo(x(p), y(p)) else lineTo(x(p), y(p)) } }
            val area = Path().apply {
                addPath(top)
                lineTo(x(run.last()), size.height)
                lineTo(x(run.first()), size.height)
                close()
            }
            drawPath(area, fill)
            drawPath(top, line, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        if (markGaps) {
            val y = size.height - 12.dp.toPx()
            val inset = 3.dp.toPx()
            runs.zipWithNext { a, b ->
                val from = x(a.last()) + inset
                val to = x(b.first()) - inset
                if (to > from) drawLine(line, Offset(from, y), Offset(to, y), 3.dp.toPx())
            }
        }
    }
}

@Composable
internal fun Figure(name: String, value: String, note: String?, modifier: Modifier = Modifier, muted: Color = LocalPalette.current.muted, /** The button around it reads the words. */ inButton: Boolean = false) {
    Column(if (inButton) modifier else modifier.semantics(mergeDescendants = true) {}) {
        Text(name, style = Type.small.copy(fontSize = Type.body.fontSize), color = muted)
        Text(value, style = Type.number)
        if (note != null) Text(note, style = Type.small, color = muted)
    }
}

/** Steps between days. Forward stops at today. */
@Composable
internal fun DayStepper(label: String, ink: Color, canGoForward: Boolean, onBack: () -> Unit, onForward: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(PaddingValues(start = 8.dp, end = 8.dp)), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        GlyphButton(Glyph.BACK, "Day before", onBack, ink)
        Text(label, Modifier.widthIn(max = 240.dp), style = Type.strong, textAlign = TextAlign.Center)
        GlyphButton(Glyph.FORWARD, "Day after", onForward, ink, enabled = canGoForward)
    }
}
