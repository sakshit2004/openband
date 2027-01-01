package com.openband.app.ui

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlinx.coroutines.delay

/** Six breaths a minute. */
internal const val BREATH_MS = 10_000L

/** How full the lungs are, 0..1, and whether the breath goes in. */
internal fun breathAt(elapsedMs: Long): Pair<Float, Boolean> {
    val part = elapsedMs % BREATH_MS / BREATH_MS.toDouble()
    return ((1 - cos(2 * PI * part)) / 2).toFloat() to (part < 0.5)
}

internal fun breathResult(before: Int?, after: Int?): String = when {
    before == null || after == null -> "Your heart rate was not measured the whole time, so there is nothing to compare."
    after < before -> "Your heart rate went from $before to $after bpm."
    after == before -> "Your heart rate stayed at $after bpm."
    else -> "Your heart rate went from $before to $after bpm. That happens too, for example after moving."
}

private const val AROUND_MS = 20_000L

/** The average of what arrived in the last [AROUND_MS]. null with fewer than 5 readings. */
private fun List<Pair<Long, Int>>.recent(nowMs: Long): Int? = filter { it.first > nowMs - AROUND_MS }.map { it.second }.takeIf { it.size >= 5 }?.average()?.let { Math.round(it).toInt() }

@Composable
internal fun BreathingScreen(live: LiveData?, onBack: () -> Unit) {
    var minutes by remember { mutableIntStateOf(3) }
    var startMs by remember { mutableStateOf<Long?>(null) }
    var spent by remember { mutableLongStateOf(0L) }
    var before by remember { mutableStateOf<Int?>(null) }
    var result by remember { mutableStateOf<String?>(null) }
    val readings = remember { ArrayDeque<Pair<Long, Int>>() }
    val current by rememberUpdatedState(live)
    // Read once a second, since a steady heart rate does not change the state.
    LaunchedEffect(Unit) {
        while (true) {
            current?.bpm?.let { readings.addLast(SystemClock.elapsedRealtime() to it) }
            while (readings.size > 60) readings.removeFirst()
            delay(1_000)
        }
    }
    LaunchedEffect(startMs) {
        val from = startMs ?: return@LaunchedEffect
        while (spent < minutes * MINUTE) {
            spent = SystemClock.elapsedRealtime() - from
            delay(32)
        }
        result = breathResult(before, readings.recent(SystemClock.elapsedRealtime()))
        startMs = null
    }
    val view = LocalView.current
    val running = startMs != null
    DisposableEffect(running) {
        view.keepScreenOn = running
        onDispose { view.keepScreenOn = false }
    }
    Screen(Field.night) {
        ColourField(Field.night, Field.nightInk) {
            PageBar("Breathing", Field.nightInk, onBack)
            Column(Modifier.fillMaxWidth().padding(horizontal = Gutter), horizontalAlignment = Alignment.CenterHorizontally) {
                val (full, inwards) = breathAt(if (running) spent else 0)
                Box(Modifier.padding(top = 24.dp).size(260.dp), Alignment.Center) {
                    Canvas(Modifier.size(260.dp)) {
                        drawCircle(Field.nightPanel)
                        drawCircle(Field.asleep, size.minDimension / 2 * (0.35f + 0.65f * full))
                    }
                    if (running) Text(if (inwards) "Breathe in" else "Breathe out", Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = Field.night, style = Type.card)
                }
                Text(
                    when {
                        running -> elapsed(minutes * MINUTE - spent)
                        result != null -> "Done"
                        else -> "Breathe slowly"
                    },
                    Modifier.padding(top = 24.dp).semantics { heading() }, style = Type.headline,
                )
                Text(
                    if (running) live?.bpm?.let { "$it bpm" } ?: "No heart rate right now"
                    else result ?: "Follow the circle: in while it grows, out while it shrinks. About six breaths a minute. Stop if you feel dizzy.",
                    Modifier.padding(top = 8.dp), style = Type.lead, textAlign = TextAlign.Center,
                )
                if (!running) {
                    Row(Modifier.padding(top = 20.dp), Arrangement.spacedBy(8.dp)) {
                        listOf(1, 3, 5).forEach { n -> Pill("$n min", if (n == minutes) Field.nightInk else Color.Transparent, if (n == minutes) Field.night else Field.nightInk, { minutes = n }, selected = n == minutes, border = Field.nightInk) }
                    }
                }
                WideButton(
                    if (running) "Stop" else if (result != null) "Go again" else "Start",
                    {
                        if (running) { startMs = null } else {
                            before = readings.recent(SystemClock.elapsedRealtime())
                            result = null
                            spent = 0
                            startMs = SystemClock.elapsedRealtime()
                        }
                    },
                    Field.nightInk, Field.night, Modifier.padding(top = 20.dp),
                )
            }
        }
    }
}
