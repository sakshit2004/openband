package com.openband.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.openband.app.model.HeartSample
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** What a chart shows at one place: the value, and the time or day it belongs to. */
internal data class Reading(val value: String, val at: String)

/**
 * The places of a chart that can be touched, from left to right. A place without a measurement is one too,
 * so that a touch there says so and never jumps to a neighbour.
 *
 * @param place where the value is drawn. y is null when there is no value to point at.
 */
internal class Readings(val count: Int, val place: Density.(Size, Int) -> Place, val read: (Int) -> Reading)

internal data class Place(val x: Float, val y: Float?)

/** How long a reading stays after the finger is gone. */
private const val STAYS_MS = 6_000L

/**
 * A drawing that says its value where it is touched: with a tap, by sliding sideways, or by holding and then sliding.
 * Moving up or down still scrolls the page. Screen readers step through the same values.
 *
 * @param readings null for a small picture that is part of a button
 */
@Composable
internal fun Chart(height: Dp, description: String, modifier: Modifier = Modifier, readings: Readings?, draw: DrawScope.() -> Unit) {
    val sized = modifier.fillMaxWidth().height(height)
    if (readings == null || readings.count == 0) {
        Canvas(sized.semantics { contentDescription = description }, draw)
        return
    }
    val now by rememberUpdatedState(readings)
    // Another day or range starts without a reading.
    var chosen by remember(readings.count, readings.read(0).at) { mutableStateOf<Int?>(null) }
    val choose by rememberUpdatedState { i: Int? -> chosen = i }
    val current by rememberUpdatedState(chosen)
    var touching by remember { mutableStateOf(false) }
    var above by remember { mutableFloatStateOf(0f) }
    val patience = LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(STAYS_MS, containsText = true) ?: STAYS_MS
    LaunchedEffect(chosen, touching) {
        if (chosen == null || touching) return@LaunchedEffect
        delay(patience)
        chosen = null
    }
    val ink = LocalContentColor.current
    val measurer = rememberTextMeasurer()
    val last = readings.count - 1
    val reading = chosen?.coerceAtMost(last)?.let(readings.read)
    Canvas(
        sized
            .onGloballyPositioned { above = it.positionInRoot().y }
            .pointerInput(Unit) {
                fun nearest(x: Float) = (0 until now.count).minBy { abs(now.place(this, size.toSize(), it).x - x) }
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    try {
                        val start = try {
                            withTimeout(viewConfiguration.longPressTimeoutMillis) {
                                awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                            }
                        } catch (_: PointerEventTimeoutCancellationException) {
                            down
                        }
                        if (start == null) {
                            // Lifted without moving is a tap. Otherwise the page took over and scrolls.
                            val up = currentEvent.changes.firstOrNull { it.id == down.id }
                            if (up != null && !up.pressed && !up.isConsumed) {
                                up.consume()
                                val i = nearest(up.position.x)
                                choose(if (i == current) null else i)
                            }
                            return@awaitEachGesture
                        }
                        touching = true
                        choose(nearest(start.position.x))
                        drag(start.id) {
                            it.consume()
                            choose(nearest(it.position.x))
                        }
                        // So that letting go is not a tap on something below.
                        currentEvent.changes.forEach { it.consume() }
                    } finally {
                        touching = false
                    }
                }
            }
            .semantics {
                contentDescription = description
                stateDescription = reading?.let { "${it.value}, ${it.at}" } ?: "No point chosen"
                progressBarRangeInfo = ProgressBarRangeInfo((chosen ?: 0).coerceAtMost(last).toFloat(), 0f..last.coerceAtLeast(1).toFloat(), (last - 1).coerceAtLeast(0))
                setProgress { value -> chosen = value.roundToInt().coerceIn(0, last); true }
            },
    ) {
        draw()
        val i = chosen?.coerceAtMost(last) ?: return@Canvas
        val at = readings.place(this, size, i)
        drawLine(ink, Offset(at.x, 0f), Offset(at.x, size.height), 1.5.dp.toPx())
        val onInk = if (ink.luminance() < 0.5f) Color.White else Field.ink
        at.y?.let {
            drawCircle(onInk, 7.dp.toPx(), Offset(at.x, it))
            drawCircle(ink, 5.dp.toPx(), Offset(at.x, it))
        }
        val words = readings.read(i)
        val value = measurer.measure(words.value, Type.strong.copy(color = onInk))
        val time = measurer.measure(words.at, Type.small.copy(color = onInk))
        val side = 12.dp.toPx()
        val box = Size(maxOf(value.size.width, time.size.width) + 2 * side, value.size.height + time.size.height + 12.dp.toPx())
        // Above the chart, away from the finger, unless that is off the screen.
        val gap = 4.dp.toPx()
        val top = if (above > box.height + gap + 32.dp.toPx()) -box.height - gap else 0f
        val edge = 4.dp.toPx()
        val left = (at.x - box.width / 2).coerceIn(edge, (size.width - box.width - edge).coerceAtLeast(edge))
        drawRoundRect(ink, Offset(left, top), box, CornerRadius(12.dp.toPx()))
        drawText(value, topLeft = Offset(left + side, top + 6.dp.toPx()))
        drawText(time, topLeft = Offset(left + side, top + 6.dp.toPx() + value.size.height))
    }
}

/** The minute, or from when to when if the drawing puts more than that into one place. */
internal fun timeText(startMs: Long, endMs: Long, zone: ZoneId): String =
    if (endMs - startMs <= MINUTE) clock(startMs, zone) else "${clock(startMs, zone)} to ${clock(endMs, zone)}"

/** Heart rate averaged over equal slots of a time. */
internal class HeartLine(val startMs: Long, val endMs: Long, val slots: Int, samples: List<HeartSample>) {
    /** Cut wherever a slot is empty. */
    val runs: List<List<HeartPoint>> = heartRuns(samples, startMs, endMs, slots)
    private val bpm = arrayOfNulls<Float>(slots).also { all -> runs.flatten().forEach { all[(it.at * slots).toInt().coerceAtMost(slots - 1)] = it.bpm } }
    fun bpm(slot: Int): Float? = bpm[slot]
    /** When a slot begins. Slot [slots] is the end. */
    fun time(slot: Int): Long = startMs + (endMs - startMs) * slot / slots
}

internal fun heartReading(line: HeartLine, slot: Int, zone: ZoneId): Reading {
    val bpm = line.bpm(slot)
    val from = line.time(slot)
    val to = line.time(slot + 1)
    val time = timeText(from, to, zone)
    return Reading(bpm?.let { "${it.roundToInt()} bpm" } ?: "Not recorded", if (bpm != null && to - from > MINUTE) "Average, $time" else time)
}
