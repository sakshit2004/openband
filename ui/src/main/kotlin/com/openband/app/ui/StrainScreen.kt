package com.openband.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.openband.app.model.DailyMetrics
import com.openband.app.model.HeartZones
import com.openband.app.model.ImportedDay
import com.openband.app.model.ImportedWorkout
import com.openband.app.model.LoggedWorkout
import com.openband.app.model.StrainTarget
import com.openband.app.model.UserProfile
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToLong

internal fun workoutName(startMs: Long, zone: ZoneId): String = when (Instant.ofEpochMilli(startMs).atZone(zone).hour) {
    in 5..11 -> "Morning workout"
    in 12..16 -> "Afternoon workout"
    in 17..21 -> "Evening workout"
    else -> "Night workout"
}

@Composable
internal fun StrainScreen(day: DayData?, history: List<DailyMetrics>, zone: ZoneId, today: LocalDate, profile: UserProfile?, limits: HeartZones?, /** Only for today. */ aim: StrainTarget?, /** Pauses it. */ resting: Boolean, actions: WorkoutActions?, strength: StrengthActions?, tiles: List<Tile>, whoop: List<ImportedDay>, whoopWorkouts: List<ImportedWorkout>, /** The route under a workout, if it has one. */ route: @Composable (WorkoutItem) -> Unit, onProfile: () -> Unit, onDate: (LocalDate) -> Unit) {
    val target = aim?.takeIf { it.isRange }
    val needsProfile = profile != null && !profile.canScoreStrain()
    val palette = LocalPalette.current
    Screen(palette.surface) {
        ColourField(Field.effort, minHeight = if (day == null) 220.dp else 0.dp) {
            if (day == null) return@ColourField
            DayStepper(
                if (day.isToday) "Strain so far today" else day.date.show("EEE d MMM"),
                Field.ink, day.date < today, { onDate(day.date.minusDays(1)) }, { onDate(day.date.plusDays(1)) },
            )
            Column(Modifier.padding(start = Gutter, end = Gutter, top = 16.dp, bottom = 24.dp)) {
                val strain = day.metrics?.strain
                val usual = history.filter { it.date < day.date }.mapNotNull { it.strain }.takeIf { it.size >= 3 }?.average()
                Text(if (strain == null) "Not measured" else decimal(strain), Modifier.semantics { heading() }, style = if (strain == null) Type.headline else Type.hero)
                Text(
                    when {
                        strain == null && needsProfile -> "Strain and workouts need your birth year or your highest heart rate."
                        strain == null && history.none { it.sleep != null } -> "Strain and workouts start after your first recorded night."
                        strain == null -> "Strain needs heart rate from more of the day."
                        usual != null -> "Your average for a full day is ${decimal(usual)}."
                        else -> "Out of 21. An average appears after three days."
                    },
                    Modifier.padding(top = 6.dp),
                    style = Type.lead,
                )
                if (day.isToday && !needsProfile) {
                    Text(
                        if (resting) "You are resting, so there is no strain to aim for." else targetText(aim),
                        Modifier.padding(top = 8.dp),
                    )
                }
                if (needsProfile) Pill("Add it", Field.ink, Color.White, onProfile, Modifier.padding(top = 12.dp))
                if (strain != null) {
                    Canvas(Modifier.fillMaxWidth().padding(top = 20.dp).height(14.dp).semantics { contentDescription = "${decimal(strain)} out of 21" + if (target != null) ", aim for ${decimal(target.low)} to ${decimal(target.high)}" else "" }) {
                        val r = CornerRadius(size.height / 2)
                        drawRoundRect(Field.effortDeep, cornerRadius = r)
                        drawRoundRect(Field.ink, size = Size((size.width * strain / 21).toFloat().coerceIn(size.height, size.width), size.height), cornerRadius = r)
                        if (day.isToday && target != null) listOf(target.low, target.high).forEach { edge ->
                            val x = (size.width * edge / 21).toFloat()
                            drawLine(Field.effort, Offset(x, 0f), Offset(x, size.height), 6.dp.toPx())
                            drawLine(Field.ink, Offset(x, -5.dp.toPx()), Offset(x, size.height + 5.dp.toPx()), 2.dp.toPx())
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.SpaceBetween) {
                        Text("0", style = Type.small)
                        Text("21", style = Type.small)
                    }
                    if (profile != null && profile.maxHr == null && profile.birthYear != null) {
                        Text("Uses a highest heart rate estimated from your age, so it is approximate.", Modifier.padding(top = 8.dp), style = Type.small)
                    }
                }
            }
        }
        if (day == null) return@Screen
        if (actions != null && day.isToday) {
            val spot = Modifier.padding(start = Gutter, end = Gutter, top = 20.dp)
            if (actions.running != null) RunningRow(actions.running, actions.now, actions.onOpen, actions.onFinishLate, spot)
            else WideButton("Start a workout", actions.onStart, palette.strong, palette.onStrong, spot)
        }
        val span = day.endMs - day.startMs
        val dayZones = zoneTime(day.metrics?.zoneMs, day.metrics?.let { (it.coverage * span).roundToLong() }, span)
        Column(Modifier.padding(start = Gutter, end = Gutter, top = 28.dp)) {
            SectionTitle(if (day.isToday) "Time in zones today" else "Time in zones")
            if (dayZones != null) {
                ZoneBars(dayZones, limits, Modifier.padding(top = 8.dp))
            } else {
                Text(
                    when {
                        needsProfile -> "Five zones show how hard your heart worked. They need your birth year or your highest heart rate."
                        history.none { it.sleep != null } -> "Five zones show how hard your heart worked. They start after your first recorded night."
                        else -> "Zones were not worked out for this day."
                    },
                    Modifier.padding(top = 8.dp), color = palette.muted,
                )
            }
        }
        if (day.workouts.isEmpty()) {
            Column(Modifier.padding(horizontal = Gutter, vertical = 28.dp)) {
                SectionTitle(if (day.isToday) "No workouts yet" else "No workouts")
                Text("Keep the band on and connected while you move. ${if (needsProfile) "Workouts are found by themselves once the app knows your birth year." else "Workouts are found from your heart rate."}${if (actions != null && day.isToday) " You can also start one yourself." else ""}", Modifier.padding(top = 8.dp), color = palette.muted)
            }
        }
        day.workouts.sortedByDescending { it.startMs }.forEach { WorkoutBlock(it, day, zone, limits, dayZones == null, actions, strength, route) }
        Column(Modifier.padding(horizontal = Gutter)) {
            whoop.forEach { ImportedCard(it.source, null, strainLines(it), palette.panel, palette.ink, Modifier.padding(top = 20.dp)) }
            whoopWorkouts.forEach { ImportedCard(it.source, it.type ?: "Workout", workoutLines(it, zone), palette.panel, palette.ink, Modifier.padding(top = 12.dp)) }
            if (day.isToday && tiles.isNotEmpty()) Tiles(tiles, Modifier.padding(top = 28.dp))
        }
    }
}

/** What the person can do about workouts. null hides all of it. */
internal class WorkoutActions(
    val running: LoggedWorkout?,
    val now: () -> Long,
    val onStart: () -> Unit,
    val onOpen: () -> Unit,
    /** Finishes one that was never stopped, by asking when it ended. */
    val onFinishLate: () -> Unit,
    val onEdit: (WorkoutItem) -> Unit,
)

@Composable
private fun WorkoutBlock(item: WorkoutItem, day: DayData, zone: ZoneId, limits: HeartZones?, explainZones: Boolean, actions: WorkoutActions?, strength: StrengthActions?, route: @Composable (WorkoutItem) -> Unit) {
    val palette = LocalPalette.current
    val name = item.type ?: workoutName(item.startMs, zone)
    Column(Modifier.padding(start = Gutter, end = Gutter, top = 28.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                SectionTitle(name)
                Text("${duration(item.durationMs)}, ${if (item.logged == null) "found automatically" else "logged by you"}", color = palette.muted)
            }
            if (actions != null) Pill("Edit", palette.panel, palette.ink, { actions.onEdit(item) }, Modifier.semantics { contentDescription = "Edit $name" })
        }
        val workout = item.result
        if (workout == null) {
            Text(unscoredText(item, day), Modifier.padding(top = 10.dp))
        } else {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.spacedBy(12.dp)) {
                Figure("Strain", decimal(workout.strain), null, Modifier.weight(1f))
                Figure("Average", workout.avgBpm.toString(), "bpm", Modifier.weight(1f))
                Figure("Peak", workout.maxBpm.toString(), "bpm", Modifier.weight(1f))
                // A calm one can come out as 0, which would read as measured.
                workout.kcal?.takeIf { it >= 0.5 }?.let { Figure("Energy", whole(it), "kcal", Modifier.weight(1f)) }
            }
            workout.hrDropFirstMinute?.let { Text("Around the end, your heart rate fell by $it beats in one minute.", Modifier.padding(top = 12.dp)) }
        }
        val line = remember(item, day) { HeartLine(item.startMs, item.endMs, slots(item.startMs, item.endMs, 200), day.samples) }
        if (line.runs.isNotEmpty()) {
            HeartChart(line, Field.effort, palette.ink, "Heart rate during the workout", 140.dp, Modifier.padding(top = 16.dp)) { data, i -> heartReading(data, i, zone) }
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.SpaceBetween) {
                Text(clock(item.startMs, zone), style = Type.small, color = palette.muted)
                Text(clock(item.endMs, zone), style = Type.small, color = palette.muted)
            }
        }
        route(item)
        zoneTime(workout?.zoneMs, workout?.measuredMs, item.durationMs)?.let { ZoneBars(it, limits, Modifier.padding(top = 12.dp), explainZones) }
        val logged = item.logged
        if (strength != null && logged != null && (logged.type == STRENGTH || strength.sets.any { it.workoutId == logged.id })) {
            WorkoutSets(logged.id, strength, false, palette.panel, palette.ink, Modifier.padding(top = 20.dp))
        }
    }
}
