package com.openband.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openband.app.model.StrainTarget

/** The line between two parts of the same grid. */
@Composable
internal fun HardLine() = HorizontalDivider(thickness = EdgeWidth, color = LocalPalette.current.ink)

@Composable
private fun HardSide() = VerticalDivider(Modifier.fillMaxHeight(), EdgeWidth, LocalPalette.current.ink)

/** One of the three scores. [reason] stands in for a value that isn't there. */
internal data class Score(val name: String, val value: String?, val note: String?, /** 0..1, null hides the bar. */ val part: Float?, val colour: Color, val ink: Color, val onOpen: () -> Unit)

/** One line worth reading today, and the page that says more. */
internal data class Remark(val title: String, val text: String?, val onOpen: () -> Unit)

/** Under the strain so far. Easy weeks give no range worth aiming for. */
internal fun strainNote(target: StrainTarget?): String = when {
    target?.isRange != true -> "Out of 21"
    whole(target.low) == whole(target.high) -> "Aim for about ${whole(target.low)}"
    else -> "Aim for ${whole(target.low)} to ${whole(target.high)}"
}

internal const val GLANCE_CELLS = 6

/** What was measured goes first, in the order given, so that a first look is never mostly blank. */
internal fun glanceCells(all: List<Tile>): List<Tile> = (all.filter { it.value != NONE } + all.filter { it.value == NONE }).take(GLANCE_CELLS)

/**
 * The first screen: the day at a glance, without scrolling unless the font is large. Every part opens its own page.
 *
 * @param notices what needs attention now, such as a lost band or a running workout
 */
@Composable
internal fun GlanceScreen(date: String, bpm: Int?, scores: List<Score>, cells: List<Tile>, remark: Remark?, onDay: () -> Unit, onLive: () -> Unit, notices: @Composable () -> Unit) {
    val palette = LocalPalette.current
    Surface(Modifier.fillMaxSize(), color = palette.surface, contentColor = palette.ink) {
        BoxWithConstraints(Modifier.statusBarsPadding().navigationBarsPadding().padding(bottom = DockHeight)) {
            Column(Modifier.verticalScroll(rememberScrollState()).heightIn(min = maxHeight).height(IntrinsicSize.Max)) {
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                    Surface(onDay, Modifier.weight(1f).fillMaxHeight(), color = Color.Transparent, contentColor = palette.ink) {
                        Box(Modifier.heightIn(min = 52.dp).padding(horizontal = Gutter, vertical = 12.dp), Alignment.CenterStart) { Text(date, style = Type.card) }
                    }
                    HardSide()
                    Surface(onLive, color = Color.Transparent, contentColor = palette.ink) {
                        Row(Modifier.heightIn(min = 52.dp).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                            Heart(if (bpm != null) Field.heart else palette.rule)
                            Text(bpm?.let { "$it bpm" } ?: "No signal", style = Type.strong)
                        }
                    }
                }
                HardLine()
                notices()
                scores.firstOrNull()?.let { ScoreField(it, Type.hero.copy(fontSize = 72.sp, lineHeight = 74.sp), Type.headline, Modifier.fillMaxWidth().weight(1.35f)) }
                HardLine()
                Row(Modifier.fillMaxWidth().weight(1f).height(IntrinsicSize.Max)) {
                    scores.drop(1).forEachIndexed { i, score ->
                        if (i > 0) HardSide()
                        ScoreField(score, Type.headline, Type.card, Modifier.weight(1f).fillMaxHeight())
                    }
                }
                HardLine()
                // Large text gets room instead of being cut.
                cells.chunked(if (LocalDensity.current.fontScale > 1.2f) 2 else 3).forEach { row ->
                    Row(Modifier.fillMaxWidth().weight(0.62f).height(IntrinsicSize.Max)) {
                        row.forEachIndexed { i, cell ->
                            if (i > 0) HardSide()
                            Surface(cell.onOpen, Modifier.weight(1f).fillMaxHeight(), color = Color.Transparent, contentColor = palette.ink) {
                                Column(Modifier.padding(start = if (i == 0) Gutter else 12.dp, end = 6.dp, top = 10.dp, bottom = 10.dp), Arrangement.SpaceBetween) {
                                    Text(cell.title, style = Type.small)
                                    if (cell.value != NONE) Text(cell.value, style = Type.card, maxLines = 1, softWrap = false)
                                    else Text(cell.note, style = Type.small, color = palette.muted)
                                }
                            }
                        }
                    }
                    HardLine()
                }
                if (remark != null) Surface(remark.onOpen, Modifier.fillMaxWidth(), color = Color.Transparent, contentColor = palette.ink) {
                    Column(Modifier.padding(horizontal = Gutter, vertical = 14.dp)) {
                        Text(remark.title, Modifier.semantics { heading() }, style = Type.card)
                        if (remark.text != null) Text(remark.text, style = Type.small)
                    }
                }
            }
        }
    }
}

@Composable
private fun ScoreField(score: Score, size: TextStyle, /** For the reason, when there is no value. */ missing: TextStyle, modifier: Modifier) {
    Surface(score.onOpen, modifier, color = score.colour, contentColor = score.ink) {
        Column(Modifier.padding(start = Gutter, end = 12.dp, top = 12.dp, bottom = 14.dp), Arrangement.SpaceBetween) {
            Text(score.name, style = Type.strong)
            Column {
                if (score.value != null) Text(score.value, style = size, maxLines = 1, softWrap = false)
                if (score.note != null) Text(score.note, style = if (score.value == null) missing else Type.small)
                if (score.part != null) Canvas(Modifier.fillMaxWidth().padding(top = 8.dp, end = 8.dp).height(12.dp)) {
                    drawRect(score.ink, size = Size(this.size.width * score.part.coerceIn(0f, 1f), this.size.height))
                    drawRect(score.ink, style = Stroke(EdgeWidth.toPx()))
                }
            }
        }
    }
}

/** At the bottom of every main page: the day, the assistant, and everything else. */
@Composable
internal fun Dock(tab: Tab, assistant: Boolean, onHome: () -> Unit, onAssistant: () -> Unit, onMore: () -> Unit, modifier: Modifier = Modifier) {
    val palette = LocalPalette.current
    Surface(modifier.fillMaxWidth(), color = palette.surface, contentColor = palette.ink) {
        Column {
            HardLine()
            Row(Modifier.navigationBarsPadding().height(DockHeight)) {
                DockTab("Today", tab == Tab.HOME, onHome, Modifier.weight(1f))
                if (assistant) {
                    HardSide()
                    DockTab("Assistant", tab == Tab.AI, onAssistant, Modifier.weight(1f))
                }
                HardSide()
                MoreButton(onMore)
            }
        }
    }
}

@Composable
private fun DockTab(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val palette = LocalPalette.current
    Surface(selected, onClick, modifier.fillMaxHeight(), color = if (selected) palette.strong else Color.Transparent, contentColor = if (selected) palette.onStrong else palette.ink) {
        Box(contentAlignment = Alignment.Center) { Text(label, style = Type.strong) }
    }
}

/** A sideways swipe between the first two screens. Nothing on them moves sideways by itself. */
@Composable
internal fun Modifier.swipe(onLeft: (() -> Unit)?, onRight: (() -> Unit)?): Modifier {
    val moved = remember { floatArrayOf(0f) }
    val far = with(LocalDensity.current) { 64.dp.toPx() }
    val left by rememberUpdatedState(onLeft)
    val right by rememberUpdatedState(onRight)
    return draggable(
        rememberDraggableState { moved[0] += it }, Orientation.Horizontal, onDragStarted = { moved[0] = 0f },
        onDragStopped = { if (moved[0] < -far) left?.invoke() else if (moved[0] > far) right?.invoke() },
    )
}

@Composable
internal fun MoreButton(onMore: () -> Unit) = GlyphButton(Glyph.PLUS, MORE, onMore, LocalPalette.current.ink, size = DockHeight)

/** What the "+" is called, and the title of what it opens. */
internal const val MORE = "Everything else"

internal class IndexGroup(val name: String, val rows: List<Tile>)

/** Every page of the app, and logging by hand. The assistant does both, so this is for looking closer. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun IndexSheet(log: List<Pair<String, () -> Unit>>, groups: List<IndexGroup>, news: (@Composable () -> Unit)?, onClose: () -> Unit) {
    val palette = LocalPalette.current
    Column(Modifier.verticalScroll(rememberScrollState()).padding(start = Gutter, end = Gutter, bottom = 32.dp)) {
        SheetTitle(MORE, onClose)
        news?.invoke()
        SectionTitle("Log by hand", Modifier.padding(top = 16.dp))
        FlowRow(Modifier.padding(top = 10.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
            log.forEach { (name, onClick) -> Pill(name, palette.panel, palette.ink, onClick) }
        }
        groups.filter { it.rows.isNotEmpty() }.forEach { group ->
            SectionTitle(group.name, Modifier.padding(top = 28.dp, bottom = 8.dp))
            HardLine()
            group.rows.forEach { row ->
                Surface(row.onOpen, Modifier.fillMaxWidth(), color = Color.Transparent, contentColor = palette.ink) {
                    Row(Modifier.heightIn(min = 52.dp).padding(vertical = 8.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                        Text(row.title, Modifier.weight(1f), style = Type.strong)
                        // What is missing is more use than a dash.
                        IndexValue(if (row.value == NONE) row.note else row.value, row.value == NONE)
                    }
                }
                HorizontalDivider(color = palette.rule)
            }
        }
    }
}

@Composable
private fun RowScope.IndexValue(text: String, missing: Boolean) =
    Box(Modifier.weight(1.2f), Alignment.CenterEnd) { Text(text, style = if (missing) Type.small else Type.body, color = if (missing) LocalPalette.current.muted else LocalPalette.current.ink, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End) }

/** On is filled and to the right. */
@Composable
internal fun HardSwitch(on: Boolean, ink: Color, ground: Color, modifier: Modifier = Modifier) {
    Box(modifier.size(52.dp, 28.dp).background(if (on) ink else ground).border(EdgeWidth, ink).padding(6.dp), if (on) Alignment.CenterEnd else Alignment.CenterStart) {
        Box(Modifier.width(16.dp).height(16.dp).background(if (on) ground else ink))
    }
}
