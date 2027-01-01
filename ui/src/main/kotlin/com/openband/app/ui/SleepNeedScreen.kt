package com.openband.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.openband.app.model.AlarmState
import com.openband.app.model.SleepNeed
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/** @param byAlarm false when it is the person's usual time */
internal data class Wake(val ms: Long, val byAlarm: Boolean)

/** An alarm in the next hours belongs to the night that is ending, not to the coming one. */
private const val SAME_NIGHT_MS = 180 * MINUTE

/** When the coming night ends: at the alarm, or at the usual time. null when neither is known. */
internal fun nextWake(alarm: AlarmState, usual: LocalTime?, nowMs: Long, zone: ZoneId): Wake? {
    val set = (alarm as? AlarmState.Waiting)?.nextMs
    // One that is more than a day away leaves this night free.
    if (set != null && set - nowMs in SAME_NIGHT_MS..24 * 60 * MINUTE) return Wake(set, true)
    val time = usual ?: return null
    val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    return (0L..2L).map { today.plusDays(it).atTime(time).atZone(zone).toInstant().toEpochMilli() }.first { it - nowMs >= SAME_NIGHT_MS }.let { Wake(it, false) }
}

internal fun minutes(min: Int): String = duration(min * MINUTE)

/** The need as far as it is known. */
internal fun needText(need: SleepNeed): String = (if (need.debtMin == null || need.strainMin == null) "At least " else "") + minutes(need.totalMin)

/** Names everything that is left out, and what it takes to have it. */
internal fun needNote(need: SleepNeed, canScoreStrain: Boolean): String = listOfNotNull(
    "is what you need tonight.",
    "Sleep you still owe is not in here yet, because that takes two recorded nights in a row.".takeIf { need.debtMin == null },
    if (need.strainMin != null) null else if (canScoreStrain) "Today's strain is not measured, so it is not in here." else "Strain is not in here. It needs your birth year or highest heart rate.",
).joinToString(" ")

internal fun bedtimeText(need: SleepNeed, wake: Wake?, share: Double, nowMs: Long, zone: ZoneId): String? {
    val bed = need.bedtimeMs((wake ?: return null).ms, share)
    return if (bed <= nowMs) "Already past" else "In bed by ${clock(bed, zone)}"
}

internal fun needTile(need: SleepNeed?, wake: Wake?, nowMs: Long, zone: ZoneId, onOpen: () -> Unit): Tile = Tile(
    "Sleep tonight", need?.let(::needText) ?: NONE,
    if (need == null) "Not known yet" else bedtimeText(need, wake, 1.0, nowMs, zone) ?: "Set an alarm to see a bedtime",
    onOpen,
)

@Composable
internal fun SleepNeedScreen(need: SleepNeed?, wake: Wake?, ownBase: Boolean, canScoreStrain: Boolean, nowMs: Long, zone: ZoneId, /** Usual times are from home. */ away: Boolean, onAlarm: (() -> Unit)?, onProfile: () -> Unit, onBack: () -> Unit) {
    val palette = LocalPalette.current
    Screen(palette.surface) {
        ColourField(Field.night, Field.nightInk) {
            PageBar("Sleep tonight", Field.nightInk, onBack)
            Column(Modifier.padding(start = Gutter, end = Gutter, top = 16.dp, bottom = 24.dp)) {
                Text(need?.let(::needText) ?: "Not known yet", Modifier.semantics { heading() }, style = Type.headline)
                Text(
                    if (need == null) "This starts once the app has recorded something." else needNote(need, canScoreStrain),
                    Modifier.padding(top = 10.dp), style = Type.lead,
                )
            }
        }
        if (need == null) return@Screen
        Column(Modifier.padding(horizontal = Gutter)) {
            SectionTitle("When to go to bed", Modifier.padding(top = 28.dp))
            if (wake == null) {
                Text(if (away) "Your usual time to get up is from home, so there is no bedtime while you are away. Set an alarm to see one." else "The app needs to know when you get up. It learns your usual time after a few nights, or you can set an alarm.", Modifier.padding(top = 8.dp), color = palette.muted)
            } else {
                Text("To wake up at ${clock(wake.ms, zone)}, ${if (wake.byAlarm) "when your alarm goes off" else "your usual time"}.", Modifier.padding(top = 8.dp), color = palette.muted)
                listOf(1.0 to "All you need", 0.85 to "Most of it", 0.7 to "Just getting by").forEach { (share, name) ->
                    Surface(Modifier.fillMaxWidth().padding(top = 10.dp), shape = RoundedCornerShape(16.dp), color = palette.panel, contentColor = palette.ink) {
                        Row(Modifier.padding(16.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(name, style = Type.strong)
                                Text("${minutes((need.totalMin * share).toInt())} asleep", style = Type.small, color = palette.muted)
                            }
                            Text(bedtimeText(need, wake, share, nowMs, zone).orEmpty(), style = Type.strong)
                        }
                    }
                }
                need.usualAwakeMin?.let { Text("Includes the $it minutes you usually lie awake.", Modifier.padding(top = 10.dp), style = Type.small, color = palette.muted) }
            }
            if (onAlarm != null) Pill(if (wake?.byAlarm == true) "Change the alarm" else "Set an alarm", palette.strong, palette.onStrong, onAlarm, Modifier.padding(top = 16.dp))

            SectionTitle("How it adds up", Modifier.padding(top = 28.dp))
            Part(if (ownBase) "Your own need" else "A usual need", minutes(need.baseMin))
            Part("Strain so far today", need.strainMin?.let { "+ ${minutes(it)}" } ?: if (canScoreStrain) "Not measured" else "Needs your birth year")
            Part("Owed from last night", need.debtMin?.let { "+ ${minutes(it)}" } ?: "Needs two nights in a row")
            if (need.napMin > 0) Part("Naps today", "- ${minutes(need.napMin)}")
            if (!ownBase) {
                Text("8 hours is assumed. If you know you need more or less, set your own.", Modifier.padding(top = 12.dp), color = palette.muted)
                Pill("Set your own", palette.panel, palette.ink, onProfile, Modifier.padding(top = 8.dp))
            }
            Text("An estimate, fitted on one person's earlier data. How you feel counts more.", Modifier.padding(top = 16.dp), style = Type.small, color = palette.muted)
        }
    }
}

@Composable
private fun Part(name: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(top = 12.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(12.dp)) {
        Text(name, Modifier.weight(1f), style = Type.strong)
        Text(value, textAlign = TextAlign.End)
    }
}
