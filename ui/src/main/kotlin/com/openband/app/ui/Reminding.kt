package com.openband.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.openband.app.model.HomeWidget
import com.openband.app.model.ReminderKind
import com.openband.app.model.ReminderSettings

internal val ReminderKind.title: String
    get() = when (this) {
        ReminderKind.MORNING_REPORT -> "Morning report"
        ReminderKind.BEDTIME -> "Time for bed"
        ReminderKind.JOURNAL -> "How was your day?"
        ReminderKind.BAND_BATTERY -> "Band battery low"
        ReminderKind.RECORDING_STOPPED -> "No heart rate for an hour"
        ReminderKind.HIGH_HEART_RATE -> "High heart rate"
        ReminderKind.LOW_HEART_RATE -> "Low heart rate"
        ReminderKind.MEDICINE -> "Medicine"
    }

internal fun reminderNote(kind: ReminderKind, s: ReminderSettings): String = when (kind) {
    ReminderKind.MORNING_REPORT -> "Your night, once it is scored."
    ReminderKind.BEDTIME -> "Half an hour before you should be in bed to get the sleep you need. Starts once the app knows when you usually wake up."
    ReminderKind.JOURNAL -> "At ${s.journalAt.show()}, unless you already logged something that day."
    ReminderKind.BAND_BATTERY -> "At 20 percent or less."
    ReminderKind.RECORDING_STOPPED -> "Although recording is on and you didn't take the band off."
    ReminderKind.HIGH_HEART_RATE -> "Above ${s.highBpm} bpm for ten minutes without a workout."
    ReminderKind.LOW_HEART_RATE -> "Below ${s.lowBpm} bpm for ten minutes."
    ReminderKind.MEDICINE -> "At the times you set, also at night. It never says which one. A phone can fail to remind, so don't rely on it alone."
}

internal fun remindersLine(s: ReminderSettings, allowed: Boolean): String = when {
    s.on.isEmpty() -> "All off"
    !allowed -> "Android doesn't allow notifications yet"
    else -> "${s.on.size} of ${ReminderKind.entries.size} on"
}

@Composable
internal fun RemindersScreen(settings: ReminderSettings, allowed: Boolean, onChange: (ReminderSettings) -> Unit, onAllow: () -> Unit, onBack: () -> Unit) {
    val palette = LocalPalette.current
    @Composable fun one(kind: ReminderKind) {
        val on = kind in settings.on
        ToggleRow(kind.title, reminderNote(kind, settings), on) { onChange(settings.copy(on = if (it) settings.on + kind else settings.on - kind)) }
        if (on) when (kind) {
            ReminderKind.JOURNAL -> settings.journalAt.let { at ->
                val minute = at.hour * 60 + at.minute
                // Kept inside the day, and out of the quiet hours.
                Stepper(at.show(), "Half an hour earlier", "Half an hour later", minute > 7 * 60 + 29, minute < 22 * 60 + 30, { onChange(settings.copy(journalAt = at.minusMinutes(30))) }, { onChange(settings.copy(journalAt = at.plusMinutes(30))) })
            }
            ReminderKind.HIGH_HEART_RATE -> Stepper("${settings.highBpm} bpm", "Lower limit by 5", "Higher limit by 5", settings.highBpm > 90, settings.highBpm < 180, { onChange(settings.copy(highBpm = settings.highBpm - 5)) }, { onChange(settings.copy(highBpm = settings.highBpm + 5)) })
            ReminderKind.LOW_HEART_RATE -> Stepper("${settings.lowBpm} bpm", "Lower limit by 5", "Higher limit by 5", settings.lowBpm > 30, settings.lowBpm < 60, { onChange(settings.copy(lowBpm = settings.lowBpm - 5)) }, { onChange(settings.copy(lowBpm = settings.lowBpm + 5)) })
            else -> Unit
        }
        HorizontalDivider(Modifier.padding(top = 8.dp), color = palette.rule)
    }
    Screen(palette.surface) {
        ColourField(Field.heart) {
            PageBar("Reminders", Field.ink, onBack)
            Column(Modifier.padding(start = Gutter, end = Gutter, top = 16.dp, bottom = 24.dp)) {
                Text(if (allowed) "Only the ones you want." else "Android doesn't let this app notify you yet.", Modifier.semantics { heading() }, style = Type.headline)
                Text("From 23:00 to 7:00 only the ones for bedtime and medicine can come. The wake alarm is separate.", Modifier.padding(top = 10.dp), style = Type.lead)
                if (!allowed) Pill("Allow notifications", Field.ink, Color.White, onAllow, Modifier.padding(top = 16.dp))
            }
        }
        Column(Modifier.padding(start = Gutter, end = Gutter, top = 12.dp)) {
            (ReminderKind.entries - alerts).forEach { one(it) }
            SectionTitle("Heart rate alerts", Modifier.padding(top = 28.dp))
            Text("Worth a look, not a sign of an illness. The app doesn't watch over you: it needs the band on and connected.", Modifier.padding(top = 8.dp), color = palette.muted)
            alerts.forEach { one(it) }
        }
    }
}

private val alerts = listOf(ReminderKind.HIGH_HEART_RATE, ReminderKind.LOW_HEART_RATE)

/** Which tiles Today shows, and the widget. @param tiles all there are, in their order */
@Composable
internal fun TilesScreen(tiles: List<Tile>, hidden: Set<String>, onHidden: (Set<String>) -> Unit, widget: HomeWidget?, onBack: () -> Unit) {
    val palette = LocalPalette.current
    Screen(palette.surface) {
        ColourField(Field.heart) {
            PageBar("Your Today screen", Field.ink, onBack)
            Text("Pick what you want to see first.", Modifier.padding(start = Gutter, end = Gutter, top = 16.dp, bottom = 24.dp).semantics { heading() }, style = Type.headline)
        }
        Column(Modifier.padding(start = Gutter, end = Gutter, top = 12.dp)) {
            tiles.forEach { t ->
                ToggleRow(t.title, null, t.title !in hidden) { onHidden(if (it) hidden - t.title else hidden + t.title) }
                HorizontalDivider(color = palette.rule)
            }
            Text("Everything stays in its own tab or in this list, also when it is off here.", Modifier.padding(top = 12.dp), style = Type.small, color = palette.muted)
            if (widget != null) {
                SectionTitle("On your home screen", Modifier.padding(top = 28.dp))
                Text(
                    if (widget.canOffer) "A widget with your recovery, sleep and strain, and when they were read." else "There is a widget with your recovery, sleep and strain. To add it, hold a free spot on your home screen, tap Widgets and look for OpenBand.",
                    Modifier.padding(top = 8.dp),
                )
                if (widget.canOffer) WideButton("Add the widget", widget::offer, palette.strong, palette.onStrong, Modifier.padding(top = 12.dp))
            }
        }
    }
}
