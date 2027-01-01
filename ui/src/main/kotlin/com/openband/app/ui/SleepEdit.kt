package com.openband.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.openband.app.model.Measurement
import com.openband.app.model.MeasurementKind
import com.openband.app.model.SleepCorrection
import com.openband.app.model.SleepSession
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** A night belongs to the day it ends on, and nothing before this time is read for it. */
private val earliest = LocalTime.of(18, 0)

/**
 * The night that ends on [date], from two clock times. Falling asleep at a later clock time than waking up means
 * the evening before. null when it starts before 18:00 that evening, is empty, or has not ended yet.
 */
internal fun correctedNight(date: LocalDate, asleep: LocalTime, awake: LocalTime, nowMs: Long, zone: ZoneId): SleepCorrection? {
    if (asleep == awake || (asleep > awake && asleep < earliest)) return null
    val start = (if (asleep > awake) date.minusDays(1) else date).atTime(asleep).atZone(zone).toInstant().toEpochMilli()
    val end = date.atTime(awake).atZone(zone).toInstant().toEpochMilli()
    return if (end in (start + 1)..nowMs) SleepCorrection(date, start, end) else null
}

/** Stored by itself rather than as a correction, because a corrected night is scored differently. */
internal fun confirmation(night: SleepSession, right: Boolean) =
    Measurement(night.endMs, MeasurementKind.SLEEP_CONFIRMED, if (right) night.inBedMs.toDouble() else 0.0, "person")

/** True only for exactly these times, so a night the app has changed since is open again. */
internal fun isConfirmed(night: SleepSession, said: List<Measurement>): Boolean =
    said.any { it.source == "person" && it.timeMs == night.endMs && it.value == night.inBedMs.toDouble() }

/** @param night null when the app found none, so both times start out empty rather than guessed */
@Composable
internal fun EditSleepSheet(
    date: LocalDate,
    night: SleepSession?,
    corrected: Boolean,
    nowMs: Long,
    zone: ZoneId,
    onClose: () -> Unit,
    onSave: (SleepCorrection) -> Unit,
    onAutomatic: () -> Unit,
) {
    val palette = LocalPalette.current
    fun time(ms: Long): LocalTime = Instant.ofEpochMilli(ms).atZone(zone).toLocalTime().withSecond(0).withNano(0)
    val asleepBefore = night?.let { time(it.startMs) }
    val awakeBefore = night?.let { time(it.endMs) }
    var asleep by rememberSaveable { mutableStateOf(asleepBefore) }
    var awake by rememberSaveable { mutableStateOf(awakeBefore) }
    /** 1 picks falling asleep, 2 waking up. */
    var picking by rememberSaveable { mutableIntStateOf(0) }
    val from = asleep
    val to = awake
    val changed = from != asleepBefore || to != awakeBefore
    val result = if (from != null && to != null) correctedNight(date, from, to, nowMs, zone) else null
    val ready = changed && result != null
    Column(Modifier.verticalScroll(rememberScrollState()).padding(start = Gutter, end = Gutter, bottom = 24.dp)) {
        SheetTitle(if (night == null) "Add this night" else "Correct this night", onClose)
        Text("Night to ${date.show("EEE d MMM")}. Give the times you fell asleep and woke up for good, not when you lay down. As close as you remember.", Modifier.padding(top = 4.dp), color = palette.muted)
        Row(Modifier.fillMaxWidth().padding(top = 20.dp), Arrangement.spacedBy(12.dp)) {
            TimeButton("Fell asleep", from, Modifier.weight(1f)) { picking = 1 }
            TimeButton("Woke up", to, Modifier.weight(1f)) { picking = 2 }
        }
        Text(
            when {
                from == null || to == null -> "Set both times."
                result == null -> "Check the times. A night starts after 18:00 the evening before and has to be over."
                else -> "${duration(result.endMs - result.startMs)} from falling asleep to waking up. Sleep and recovery are worked out again from these times."
            },
            Modifier.padding(top = 10.dp),
            color = if (result == null) palette.ink else palette.muted,
        )
        WideButton(
            "Save", { result?.let(onSave) },
            if (ready) palette.strong else palette.panel, if (ready) palette.onStrong else palette.muted, Modifier.padding(top = 16.dp), enabled = ready,
        )
        if (corrected) WideButton("Use the automatic times", onAutomatic, Color.Transparent, palette.ink)
    }
    if (picking != 0) {
        // Only where the dial starts. Nothing is set until the person confirms it.
        val start = if (picking == 1) from ?: LocalTime.of(23, 0) else to ?: LocalTime.of(7, 0)
        PickTime(if (picking == 1) "Fell asleep at" else "Woke up at", "Use this time", start, { picking = 0 }) {
            if (picking == 1) asleep = it else awake = it
            picking = 0
        }
    }
}
