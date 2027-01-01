package com.openband.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp

/** The line between two parts of the same grid. */
@Composable
internal fun HardLine() = HorizontalDivider(thickness = EdgeWidth, color = LocalPalette.current.ink)

@Composable
private fun HardSide() = VerticalDivider(Modifier.fillMaxHeight(), EdgeWidth, LocalPalette.current.ink)

/** One figure of the strip at the top of the first screen. [reason] stands in for a value that isn't there. */
internal data class BandFigure(val name: String, val value: String?, val reason: String, val onOpen: () -> Unit)

/** All of the band that the first screen shows: the day, the heart rate now, and three figures. Each opens its own page. */
@Composable
internal fun BandStrip(date: String, bpm: Int?, figures: List<BandFigure>, onDay: () -> Unit, onLive: () -> Unit) {
    val palette = LocalPalette.current
    Column {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            Surface(onDay, Modifier.weight(1f), color = Color.Transparent, contentColor = palette.ink) {
                Box(Modifier.heightIn(min = 48.dp).padding(horizontal = Gutter, vertical = 12.dp), Alignment.CenterStart) { Text(date, style = Type.strong) }
            }
            HardSide()
            Surface(onLive, color = Color.Transparent, contentColor = palette.ink) {
                Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Heart(if (bpm != null) Field.heart else palette.rule)
                    Text(bpm?.let { "$it bpm" } ?: "No signal", style = Type.strong)
                }
            }
        }
        HardLine()
        // Three figures share one row, so they stop growing before they no longer fit. TalkBack reads them in full.
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.15f))) { Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            figures.forEachIndexed { i, f ->
                if (i > 0) HardSide()
                // Hours and minutes are the longest.
                Surface(f.onOpen, Modifier.weight(if (i == 1) 1.35f else 1f).fillMaxHeight(), color = Color.Transparent, contentColor = palette.ink) {
                    Column(Modifier.padding(start = if (i == 0) Gutter else 12.dp, end = 8.dp, top = 10.dp, bottom = 12.dp)) {
                        Text(f.name, style = Type.small)
                        if (f.value != null) Text(f.value, style = Type.number, maxLines = 1, softWrap = false)
                        else Text(f.reason, Modifier.padding(top = 2.dp), style = Type.small, color = palette.muted)
                    }
                }
            }
        } }
        HardLine()
    }
}

/** The bottom of every main page except the assistant: the way back to it, and everything else. */
@Composable
internal fun TellBar(label: String, onTell: () -> Unit, onMore: () -> Unit, modifier: Modifier) {
    val palette = LocalPalette.current
    Surface(modifier.fillMaxWidth(), color = palette.surface, contentColor = palette.ink) {
        Column {
            HardLine()
            Row(Modifier.navigationBarsPadding().height(DockHeight)) {
                Surface(onTell, Modifier.weight(1f).fillMaxHeight(), color = Color.Transparent, contentColor = palette.ink) {
                    Box(Modifier.padding(horizontal = Gutter), Alignment.CenterStart) { Text(label, style = Type.strong) }
                }
                HardSide()
                MoreButton(onMore)
            }
        }
    }
}

@Composable
internal fun MoreButton(onMore: () -> Unit) = GlyphButton(Glyph.PLUS, MORE, onMore, LocalPalette.current.ink, size = DockHeight)

/** What the "+" is called, and the title of what it opens. */
internal const val MORE = "Everything else"

/** What is known about today before the person said anything, and how to begin. */
@Composable
internal fun Greeting(words: Headline?, hint: String, modifier: Modifier = Modifier, insight: String? = null, onInsight: () -> Unit = {}) {
    val palette = LocalPalette.current
    Column(modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        Column {
            if (words != null) {
                Text(words.title, Modifier.semantics { heading() }, style = Type.headline)
                Text(words.detail, Modifier.padding(top = 10.dp), style = Type.lead)
            }
            if (insight != null) Surface(onInsight, Modifier.fillMaxWidth().padding(top = 20.dp), color = palette.surface, contentColor = palette.ink, border = edge()) {
                Row(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Text(insight, Modifier.weight(1f), style = Type.strong)
                    Text("Why", style = Type.small, color = palette.muted)
                }
            }
        }
        Text(hint, Modifier.padding(top = 24.dp), color = palette.muted)
    }
}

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
