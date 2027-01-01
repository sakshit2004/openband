package com.openband.app.ui

import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openband.app.model.AlarmState
import com.openband.app.model.BuzzResult
import com.openband.app.model.HapticsAccess
import com.openband.app.model.WakeAlarm
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

private val windows = listOf(0, 15, 30, 45)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AlarmScreen(
    alarm: WakeAlarm,
    state: AlarmState,
    access: HapticsAccess,
    /** The last test, or null before one. */
    buzz: BuzzResult?,
    buzzing: Boolean,
    /** True when Android refused the last change. */
    refused: Boolean,
    recording: Boolean,
    /** False when notifications are off, which would also silence the phone. */
    canRing: Boolean,
    zone: ZoneId,
    nowMs: Long,
    onChange: (WakeAlarm) -> Unit,
    onBuzz: () -> Unit,
    onPair: () -> Unit,
    onAllow: () -> Unit,
    onRecord: () -> Unit,
    onNotifications: () -> Unit,
    onBack: () -> Unit,
) {
    var picking by rememberSaveable { mutableStateOf(false) }
    Surface(Modifier.fillMaxSize(), color = Field.night, contentColor = Field.nightInk) {
        Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
            Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                GlyphButton(Glyph.BACK, "Back", onBack, Field.nightInk)
                Text("Silent wake alarm", Modifier.semantics { heading() }, style = Type.strong)
            }
            Column(Modifier.padding(horizontal = Gutter)) {
                BuzzCard(access, recording, buzz, buzzing, onBuzz, onPair, onRecord)

                Row(Modifier.fillMaxWidth().padding(top = 20.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Surface({ picking = true }, Modifier.semantics { contentDescription = "Wake up by ${alarm.time.show()}. Change the time." }, color = Color.Transparent, contentColor = if (alarm.enabled) Field.nightInk else Color(0xFFA9ACDD)) {
                        Text(alarm.time.show(), style = Type.hero.copy(fontSize = 84.sp, lineHeight = 88.sp))
                    }
                    Toggle(alarm.enabled, "Alarm") { onChange(alarm.copy(enabled = it)) }
                }
                WindowBar(alarm.windowMin, Modifier.padding(top = 8.dp))
                Text(windowText(alarm), Modifier.padding(top = 10.dp))
                Pill("Change time", Field.nightPanel, Field.nightInk, { picking = true }, Modifier.padding(top = 8.dp))

                val line = alarmLine(alarm, state, access, recording, canRing, nowMs, zone)
                Card(if (line.ready) Field.asleep else Field.nightPanel, if (line.ready) Field.ink else Field.nightInk, Modifier.padding(top = 20.dp)) {
                    if (refused) {
                        Text("Not saved. Android does not let this app set exact alarms yet. Allow \"Alarms & reminders\", then set it again.", style = Type.strong)
                        Pill("Open the setting", Field.heart, Field.ink, onAllow, Modifier.padding(top = 10.dp))
                    } else {
                        Text(line.text, style = Type.strong)
                    }
                }

                Label("Wake me earlier if I seem awake")
                FlowRow(Modifier, Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                    (windows + alarm.windowMin).distinct().sorted().forEach { w ->
                        val on = w == alarm.windowMin
                        Pill(if (w == 0) "Exact time" else "Up to $w min", if (on) Field.nightInk else Field.nightPanel, if (on) Field.night else Field.nightInk, { onChange(alarm.copy(windowMin = w)) }, selected = on)
                    }
                }

                Label("Repeat")
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
                    DayOfWeek.entries.forEach { d ->
                        val on = d in alarm.days
                        val name = d.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
                        Surface(
                            selected = on, onClick = { onChange(alarm.copy(days = if (on) alarm.days - d else alarm.days + d)) },
                            modifier = Modifier.weight(1f).semantics { contentDescription = name },
                            shape = RoundedCornerShape(16.dp), color = if (on) Field.nightInk else Field.nightPanel, contentColor = if (on) Field.night else Field.nightInk,
                        ) {
                            Column(Modifier.heightIn(min = 48.dp), Arrangement.Center, Alignment.CenterHorizontally) { Text(name.take(1), style = Type.strong) }
                        }
                    }
                }
                Text(daysText(alarm.days), Modifier.padding(top = 6.dp), style = Type.small)

                Row(
                    Modifier.fillMaxWidth().padding(top = 24.dp).toggleable(alarm.phoneBackup, role = Role.Switch) { onChange(alarm.copy(phoneBackup = it)) },
                    Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Phone rings if the band cannot wake you", style = Type.strong)
                        Text(
                            if (alarm.phoneBackup) "Out loud, if the band is out of reach or 2 minutes of buzzing do not get you up. So it is not always silent."
                            else "Off. If the band is out of reach, nothing will wake you.",
                            style = Type.small,
                        )
                    }
                    Toggle(alarm.phoneBackup, null, null)
                }

                if (alarm.phoneBackup && !canRing) {
                    Card(Field.awake, Field.ink, Modifier.padding(top = 12.dp)) {
                        Text("Your phone would stay silent. Notifications are off for this app, and it needs them to ring.", style = Type.strong)
                        Pill("Turn on notifications", Field.ink, Color.White, onNotifications, Modifier.padding(top = 10.dp))
                    }
                }

                Label("For it to work")
                Text("Your phone keeps the time and sends the buzz, so leave it near the bed with Bluetooth and recording on. If it restarts during the night, unlock it once, or the alarm will not go off.")
                Text("The band buzzes every 8 seconds. Tap it or press Stop on the phone to end it. It gives up after 10 minutes.", Modifier.padding(top = 10.dp))
            }
        }
    }
    if (picking) PickTime("Wake me by", "Set alarm", alarm.time, { picking = false }) { picking = false; onChange(alarm.copy(time = it, enabled = true)) }
}

@Composable
private fun BuzzCard(access: HapticsAccess, recording: Boolean, buzz: BuzzResult?, buzzing: Boolean, onBuzz: () -> Unit, onPair: () -> Unit, onRecord: () -> Unit) {
    Card(Field.heart, Field.ink, Modifier.padding(top = 8.dp)) {
        Text("Feel it first", Modifier.semantics { heading() }, style = Type.card)
        Text(
            when {
                !recording -> "Recording is off. The band can only buzz while it is on."
                access == HapticsAccess.NOT_PAIRED -> buzzText(BuzzResult.NOT_PAIRED)
                access == HapticsAccess.NOT_CONNECTED -> buzzText(BuzzResult.NOT_CONNECTED)
                buzz != null -> buzzText(buzz)
                else -> "One short buzz on your wrist, to check that the band can wake you."
            },
            Modifier.padding(top = 6.dp, bottom = 14.dp),
        )
        if (!recording) {
            WideButton("Start recording", onRecord, Field.ink, Color.White)
        } else if (access == HapticsAccess.NOT_PAIRED) {
            WideButton("Pair the band", onPair, Field.ink, Color.White)
        } else {
            val ready = access == HapticsAccess.READY && !buzzing
            WideButton(if (buzzing) "Buzzing" else "Test buzz", onBuzz, if (ready) Field.ink else Color(0xFF8A4538), Color.White, enabled = ready)
        }
    }
}

/** Covers everything while the alarm goes off. The button is large, for someone who has just woken up. */
@Composable
internal fun GoingOffScreen(state: AlarmState.GoingOff, zone: ZoneId, onStop: () -> Unit) {
    Surface(Modifier.fillMaxSize(), color = Field.heart, contentColor = Field.ink) {
        Column(Modifier.safeDrawingPadding().padding(Gutter)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Text("Time to wake up", Modifier.padding(top = 32.dp).semantics { heading() }, style = Type.headline)
                Text(clock(state.sinceMs, zone), style = Type.live.copy(fontSize = 112.sp, lineHeight = 120.sp))
                Text(if (state.onPhone) "Your phone is ringing, because the band did not wake you." else "Your band is buzzing. Tap it, or stop it here.", style = Type.lead)
            }
            Surface(onStop, Modifier.fillMaxWidth(), shape = RoundedCornerShape(36.dp), color = Field.ink, contentColor = Color.White) {
                Column(Modifier.heightIn(min = 144.dp), Arrangement.Center, Alignment.CenterHorizontally) { Text("Stop", style = Type.headline) }
            }
        }
    }
}

/** The way in, on Today and Sleep. */
@Composable
internal fun AlarmRow(entry: AlarmEntry, modifier: Modifier = Modifier, background: Color = Field.night) {
    val on = entry.alarm?.enabled == true
    Surface(entry.onOpen, modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = background, contentColor = Field.nightInk) {
        Row(Modifier.padding(18.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Silent wake alarm", style = Type.strong)
                Text(if (on) entry.line else "Wake up to a buzz on your wrist", style = Type.small)
            }
            Text(if (on) entry.alarm!!.time.show() else "Set", style = Type.number)
        }
    }
}

internal data class AlarmEntry(val alarm: WakeAlarm?, val line: String, val onOpen: () -> Unit)

@Composable
private fun Label(text: String) = Text(text, Modifier.padding(top = 24.dp, bottom = 10.dp).semantics { heading() }, style = Type.card)

/** A null [onChange] leaves the tap to the row around it. */
@Composable
private fun Toggle(on: Boolean, label: String?, onChange: ((Boolean) -> Unit)?) = Switch(
    on, onChange, if (label == null) Modifier else Modifier.semantics { contentDescription = label },
    colors = SwitchDefaults.colors(
        checkedThumbColor = Field.ink, checkedTrackColor = Field.heart, checkedBorderColor = Field.heart,
        uncheckedThumbColor = Field.asleep, uncheckedTrackColor = Field.nightPanel, uncheckedBorderColor = Field.asleep,
    ),
)

/** The hour up to the alarm, with the part in which it may buzz filled in. */
@Composable
private fun WindowBar(windowMin: Int, modifier: Modifier) = Canvas(modifier.fillMaxWidth().height(28.dp)) {
    val middle = size.height / 2
    val end = size.width - 8.dp.toPx()
    drawLine(Field.nightRule, Offset(0f, middle), Offset(size.width, middle), 2.dp.toPx())
    val from = end - end * windowMin / 60f
    val bar = 14.dp.toPx()
    if (windowMin > 0) drawRoundRect(Field.asleep, Offset(from, middle - bar / 2), Size(end - from, bar), CornerRadius(bar / 2))
    drawCircle(Field.heart, 8.dp.toPx(), Offset(end, middle))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PickTime(title: String, confirm: String, time: LocalTime, onClose: () -> Unit, onPick: (LocalTime) -> Unit) {
    val palette = LocalPalette.current
    val state = rememberTimePickerState(time.hour, time.minute, DateFormat.is24HourFormat(LocalContext.current))
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title, style = Type.section) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { TimePicker(state) } },
        confirmButton = { TextButton({ onPick(LocalTime.of(state.hour, state.minute)) }) { Text(confirm, color = palette.ink, style = Type.strong) } },
        dismissButton = { TextButton(onClose) { Text("Cancel", color = palette.ink, style = Type.strong) } },
        containerColor = palette.surface,
    )
}
