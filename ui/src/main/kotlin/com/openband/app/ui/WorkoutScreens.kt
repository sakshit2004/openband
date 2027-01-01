package com.openband.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.openband.app.model.HEART_ZONES
import com.openband.app.model.HeartZones
import com.openband.app.model.LoggedWorkout
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.delay

/** One hue, darker with effort. The number and name beside each bar carry the meaning. */
private val zoneColours = listOf(Color(0xFFFFE2A3), Color(0xFFFFD071), Field.effort, Field.effortDeep, Color(0xFFB36F00))

/** Time in each zone, hardest first. Time without heart rate is named, never spread over the zones. */
@Composable
internal fun ZoneBars(time: ZoneTime, limits: HeartZones?, modifier: Modifier = Modifier, explain: Boolean = true) {
    val palette = LocalPalette.current
    val longest = time.zoneMs.max().coerceAtLeast(1)
    Column(modifier) {
        for (zone in HEART_ZONES downTo 1) {
            val ms = time.zoneMs[zone - 1]
            Column(Modifier.padding(vertical = 5.dp).clearAndSetSemantics { contentDescription = listOfNotNull("Zone $zone", zoneNames[zone - 1], limits?.text(zone), duration(ms)).joinToString() }) {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                    Text("Zone $zone", Modifier.alignByBaseline(), style = Type.strong)
                    Text(limits?.text(zone).orEmpty(), Modifier.weight(1f).alignByBaseline(), style = Type.small, color = palette.muted)
                    Text(duration(ms), Modifier.alignByBaseline(), style = Type.strong)
                }
                Canvas(Modifier.fillMaxWidth().padding(top = 4.dp).height(12.dp)) {
                    val r = CornerRadius(4.dp.toPx())
                    drawRoundRect(palette.panel, cornerRadius = r)
                    if (ms > 0) drawRoundRect(zoneColours[zone - 1], size = Size((size.width * ms / longest).coerceAtLeast(4.dp.toPx()), size.height), cornerRadius = r)
                }
            }
        }
        val rest = listOfNotNull(
            "${duration(time.belowMs)} below zone 1.".takeIf { time.belowMs >= MINUTE },
            "${duration(time.missingMs)} not recorded.".takeIf { time.missingMs >= MINUTE },
        )
        if (rest.isNotEmpty()) Text(rest.joinToString(" "), Modifier.padding(top = 6.dp), style = Type.small, color = palette.muted)
        if (explain && limits != null) Text(maximumText(limits), Modifier.padding(top = 6.dp), style = Type.small, color = palette.muted)
    }
}

internal fun maximumText(limits: HeartZones): String =
    if (limits.maxHrEstimated) "Based on a highest heart rate of ${limits.maxHr}, estimated from your age. Yours may differ by 10 or more, so the zones are approximate."
    else "Based on your highest heart rate of ${limits.maxHr}."

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PickActivity(type: String?, onPick: (String) -> Unit) {
    val palette = LocalPalette.current
    val known = if (type == null || type in activities) activities else activities + type
    FlowRow(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
        known.forEach { name ->
            val on = name == type
            Pill(name, if (on) Field.effort else palette.panel, if (on) Field.ink else palette.ink, { onPick(name) }, selected = on)
        }
    }
}

@Composable
internal fun StartWorkoutSheet(recording: Boolean, onClose: () -> Unit, /** The switch for the route. */ route: @Composable () -> Unit = {}, onStart: (String) -> Unit) {
    val palette = LocalPalette.current
    var type by rememberSaveable { mutableStateOf(activities.first()) }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(start = Gutter, end = Gutter, bottom = 24.dp)) {
        SheetTitle("What are you doing?", onClose)
        PickActivity(type) { type = it }
        Column(Modifier.padding(top = 12.dp)) { route() }
        if (!recording) Text("Recording is off, so this workout would have no heart rate. Starting it turns recording on.", Modifier.padding(top = 16.dp), color = palette.muted)
        WideButton("Start", { onStart(type) }, palette.strong, palette.onStrong, Modifier.padding(top = 20.dp))
    }
}

@Composable
private fun ticking(now: () -> Long, everyMs: Long): Long {
    var t by remember { mutableLongStateOf(now()) }
    LaunchedEffect(now, everyMs) { while (true) { t = now(); delay(everyMs) } }
    return t
}

/** The way back to a running workout, on Today and Strain. */
@Composable
internal fun RunningRow(workout: LoggedWorkout, now: () -> Long, onOpen: () -> Unit, onFinishLate: () -> Unit, modifier: Modifier = Modifier) {
    val nowMs = ticking(now, 10_000)
    Surface(onOpen, modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = Field.effort, contentColor = Field.ink) {
        val ranMs = (nowMs - workout.startMs).coerceAtLeast(0)
        val forgotten = ranMs > FORGOTTEN_MS
        Column(Modifier.padding(18.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(workout.type ?: "Workout", style = Type.strong)
                    Text(if (forgotten) "Still running. Forgot to stop it?" else "Going on now. Tap to see or finish it.", style = Type.small)
                }
                Text(duration(ranMs), style = Type.number)
            }
            if (forgotten) Pill("Set when it ended", Field.ink, Color.White, onFinishLate, Modifier.padding(top = 12.dp))
        }
    }
}

@Composable
internal fun RunningScreen(workout: LoggedWorkout, now: () -> Long, bpm: Int?, limits: HeartZones?, status: String?, onFinish: () -> Unit, onDiscard: () -> Unit, onBack: () -> Unit, /** What is happening with the route. */ route: String? = null, /** The sets, for a strength workout. */ sets: (@Composable () -> Unit)? = null) {
    var confirm by rememberSaveable { mutableStateOf(false) }
    val palette = LocalPalette.current
    val ranMs = ticking(now, 1_000) - workout.startMs
    BackHandler(onBack = onBack)
    Surface(Modifier.fillMaxSize(), color = Field.effort, contentColor = Field.ink) {
        Column(Modifier.safeDrawingPadding()) {
            Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                GlyphButton(Glyph.BACK, "Back, the workout goes on", onBack, Field.ink)
                Text(workout.type ?: "Workout", Modifier.semantics { heading() }, style = Type.strong)
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Gutter)) {
                Text(elapsed(ranMs), Modifier.padding(top = 16.dp), style = Type.hero)
                if (ranMs > FORGOTTEN_MS) Text("Forgot to stop it? Finish it and set when it really ended.", Modifier.padding(top = 4.dp))
                Text(bpm?.toString() ?: NONE, Modifier.padding(top = 12.dp), style = if (sets == null) Type.live else Type.hero)
                Text(if (bpm != null) "beats per minute" else status ?: "No reading in the last 10 seconds", style = Type.lead)
                if (route != null) Text(route, Modifier.padding(top = 12.dp), style = Type.strong)
                // First, since they are what the person comes back for between lifts.
                sets?.invoke()
                if (limits != null) {
                    val zone = bpm?.let { limits.zoneOf(it) ?: 0 }
                    ZoneStrip(zone, Modifier.padding(top = 28.dp))
                    Text(
                        when (zone) {
                            null -> "The zone shows when heart rate arrives"
                            0 -> "Below zone 1"
                            else -> "Zone $zone, ${zoneNames[zone - 1].lowercase()}"
                        },
                        Modifier.padding(top = 12.dp), style = Type.section,
                    )
                    if (zone != null) Text(if (zone == 0) "Zone 1 starts at ${limits.fromBpm.first()} bpm" else limits.text(zone), Modifier.padding(top = 2.dp))
                    if (limits.maxHrEstimated) Text("Your highest heart rate is estimated from your age, so zones are approximate.", Modifier.padding(top = 12.dp), style = Type.small)
                } else {
                    Text("Zones need your birth year or your highest heart rate.", Modifier.padding(top = 24.dp))
                }
            }
            Column(Modifier.padding(Gutter)) {
                WideButton("Finish", onFinish, Field.ink, Color.White)
                WideButton("Discard", { confirm = true }, Color.Transparent, Field.ink)
            }
        }
    }
    if (confirm) {
        Confirm("Discard this workout?", "It is not saved${if (sets != null) ", and neither are its sets" else ""}. Your heart rate stays recorded, so the app may still find a workout in this time by itself.", "Discard", "Keep going", palette, { confirm = false }) { confirm = false; onDiscard() }
    }
}

/** Five blocks that grow with effort. The current one is solid and tall, the others are faint. */
@Composable
private fun ZoneStrip(zone: Int?, modifier: Modifier) = Canvas(modifier.fillMaxWidth().height(56.dp)) {
    val gap = 6.dp.toPx()
    val width = (size.width - gap * (HEART_ZONES - 1)) / HEART_ZONES
    for (i in 1..HEART_ZONES) {
        val on = i == zone
        val height = if (on) size.height else 20.dp.toPx()
        drawRoundRect(if (on) Field.ink else Field.effortDeep, Offset((i - 1) * (width + gap), size.height - height), Size(width, height), CornerRadius(8.dp.toPx()))
    }
}

/**
 * @param type null for a workout the app found, until the person names it
 * @param onSave gets null for a type that was never chosen
 */
@Composable
internal fun EditWorkoutSheet(type: String?, startMs: Long, endMs: Long, nowMs: Long, zone: ZoneId, onClose: () -> Unit, onSave: (String?, Long, Long) -> Unit, onDelete: () -> Unit) {
    val palette = LocalPalette.current
    fun time(ms: Long): LocalTime = Instant.ofEpochMilli(ms).atZone(zone).toLocalTime().withSecond(0).withNano(0)
    var picked by rememberSaveable { mutableStateOf(type) }
    var start by rememberSaveable { mutableStateOf(time(startMs)) }
    var end by rememberSaveable { mutableStateOf(time(endMs)) }
    /** 1 picks the start, 2 the end. */
    var picking by rememberSaveable { mutableStateOf(0) }
    var confirm by rememberSaveable { mutableStateOf(false) }
    val untouched = start == time(startMs) && end == time(endMs)
    // One left running for days cannot be saved as it is.
    val tooLong = untouched && endMs - startMs > 24 * 60 * MINUTE
    // Untouched times keep their seconds.
    val range = if (tooLong) null else if (untouched) startMs..endMs else editedRange(startMs, start, end, nowMs, zone)
    Column(Modifier.verticalScroll(rememberScrollState()).padding(start = Gutter, end = Gutter, bottom = 24.dp)) {
        SheetTitle("Edit workout", onClose)
        PickActivity(picked) { picked = it }
        Row(Modifier.fillMaxWidth().padding(top = 20.dp), Arrangement.spacedBy(12.dp)) {
            TimeButton("Started", start, Modifier.weight(1f)) { picking = 1 }
            TimeButton("Ended", end, Modifier.weight(1f)) { picking = 2 }
        }
        Text(
            if (tooLong) "This was left running for ${duration(endMs - startMs)}. Set when it really ended."
            else if (range == null) "Check the times. A workout has to end after it starts, and not in the future."
            else "${duration(range.last - range.first)}. Strain and zones are worked out again from the heart rate in this time.",
            Modifier.padding(top = 10.dp), color = if (range == null) palette.ink else palette.muted,
        )
        val ready = range != null
        WideButton(
            "Save", { range?.let { onSave(picked, it.first, it.last) } },
            if (ready) palette.strong else palette.panel, if (ready) palette.onStrong else palette.muted, Modifier.padding(top = 16.dp), enabled = ready,
        )
        WideButton("Delete workout", { confirm = true }, Color.Transparent, palette.ink)
    }
    if (picking != 0) {
        PickTime(if (picking == 1) "Started at" else "Ended at", "Use this time", if (picking == 1) start else end, { picking = 0 }) {
            if (picking == 1) start = it else end = it
            picking = 0
        }
    }
    if (confirm) {
        Confirm("Delete this workout?", "The workout is removed. Your heart rate stays recorded.", "Delete workout", "Keep it", palette, { confirm = false }) { confirm = false; onDelete() }
    }
}

@Composable
internal fun TimeButton(label: String, time: LocalTime?, modifier: Modifier, onClick: () -> Unit) {
    val palette = LocalPalette.current
    Surface(onClick, modifier, shape = RoundedCornerShape(20.dp), color = palette.panel, contentColor = palette.ink) {
        Column(Modifier.padding(16.dp)) {
            Text(label, style = Type.small, color = palette.muted)
            Text(time?.show() ?: "Set", style = Type.number)
        }
    }
}

@Composable
internal fun Confirm(title: String, text: String, yes: String, no: String, palette: Palette, onNo: () -> Unit, onYes: () -> Unit) = AlertDialog(
    onDismissRequest = onNo,
    title = { Text(title, style = Type.section) },
    text = { Text(text) },
    confirmButton = { TextButton(onYes) { Text(yes, color = palette.ink, style = Type.strong) } },
    dismissButton = { TextButton(onNo) { Text(no, color = palette.ink, style = Type.strong) } },
    containerColor = palette.surface,
)
