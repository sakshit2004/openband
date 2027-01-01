package com.openband.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.openband.app.model.BandState
import java.time.ZoneId

@Composable
internal fun LiveScreen(live: LiveData?, band: BandState, zone: ZoneId, onBack: () -> Unit) {
    Surface(Modifier.fillMaxSize(), color = Field.heart, contentColor = Field.ink) {
        Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 8.dp)) {
                GlyphButton(Glyph.BACK, "Back", onBack, Field.ink)
                Text("Live heart rate", style = Type.strong)
            }
            Column(Modifier.padding(horizontal = Gutter)) {
                Text(statusText(band, zone), Modifier.padding(top = 16.dp), style = Type.strong)
                Text(live?.bpm?.toString() ?: NONE, style = Type.live)
                Text(if (live?.bpm != null) "beats per minute" else "No reading in the last 10 seconds", style = Type.lead)
                val line = live?.let { HeartLine(it.nowMs - LIVE_CHART_MS, it.nowMs + 1, 20, it.recent) }
                HeartChart(line, Field.heartDeep, Field.ink, "Heart rate over the last minute", 150.dp, Modifier.padding(top = 20.dp)) { data, i ->
                    val ago = (data.endMs - data.time(i + 1)) / 1000
                    Reading(heartReading(data, i, zone).value, if (ago < 1) "Just now" else "About $ago seconds ago")
                }
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.SpaceBetween) {
                    Text("1 minute ago", style = Type.small)
                    Text("now", style = Type.small)
                }
                Card(Color.White, Field.ink, Modifier.padding(top = 24.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Figure("Variability", live?.hrvMs?.let { "${whole(it)} ms" } ?: NONE, null, Modifier.weight(1f), Color(0xFF6B4A4E))
                        Figure("Stress", live?.stress?.let { "${decimal(it)} of 3" } ?: NONE, null, Modifier.weight(1f), Color(0xFF6B4A4E))
                    }
                    val note = when {
                        live == null || live.bpm == null -> null
                        !live.hasBeatTiming -> "The band is not sending the exact time between beats, so variability stays empty."
                        live.hrvMs == null || live.stress == null -> "Sit still for a few minutes to fill these in."
                        else -> null
                    }
                    if (note != null) Text(note, Modifier.padding(top = 10.dp), style = Type.small)
                }
            }
        }
    }
}
