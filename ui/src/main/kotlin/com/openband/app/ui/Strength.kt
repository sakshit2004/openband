package com.openband.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.openband.app.model.StrengthSet
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import kotlin.math.roundToInt

/** The workout type that asks for sets. */
internal const val STRENGTH = "Strength"

/** Sets are always stored in kilograms. */
internal enum class WeightUnit(val word: String, val kg: Double, val step: Double) { KG("kg", 1.0, 2.5), LB("lb", 0.45359237, 5.0) }

/** Without a needless ".0", so 60 and 62.5. */
internal fun plain(value: Double): String = "%.1f".format(Locale.ROOT, value).removeSuffix(".0")

internal fun setText(set: StrengthSet, unit: WeightUnit): String =
    set.weightKg?.let { "${plain(it / unit.kg)} ${unit.word} x ${set.reps}" } ?: "${set.reps} ${if (set.reps == 1) "rep" else "reps"}, body weight"

private fun key(exercise: String) = exercise.trim().lowercase(Locale.ROOT)

internal fun sameExercise(a: String, b: String) = key(a) == key(b)

/** By time, then by the order they were added in, for sets added later to a finished workout. */
private val order = compareBy<StrengthSet>({ it.timeMs }, { it.id })

/** Most recent first, one spelling each. */
internal fun exercises(sets: List<StrengthSet>): List<String> = sets.sortedWith(order.reversed()).distinctBy { key(it.exercise) }.map { it.exercise }

/** The heaviest set, and of equal ones the one with most reps. Body weight counts only where nothing heavier was done. */
internal fun best(sets: List<StrengthSet>, exercise: String): StrengthSet? =
    sets.filter { key(it.exercise) == key(exercise) }.maxWithOrNull(compareBy<StrengthSet>({ it.weightKg ?: 0.0 }, { it.reps }).thenByDescending { it.timeMs })

internal fun lastOf(sets: List<StrengthSet>, exercise: String): StrengthSet? = sets.filter { key(it.exercise) == key(exercise) }.maxWithOrNull(order)

/** Weight times reps. Body weight sets are left out, because their weight is not known. */
internal fun volumeKg(sets: List<StrengthSet>): Double = sets.sumOf { (it.weightKg ?: 0.0) * it.reps }

/** Mondays, the oldest first, ending with this week. */
internal fun weekStarts(today: LocalDate, weeks: Int): List<LocalDate> =
    today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).let { m -> (weeks - 1 downTo 0).map { m.minusWeeks(it.toLong()) } }

private fun StrengthSet.date(zone: ZoneId) = Instant.ofEpochMilli(timeMs).atZone(zone).toLocalDate()

internal fun setsSince(sets: List<StrengthSet>, from: LocalDate, zone: ZoneId) = sets.filter { it.date(zone) >= from }

internal fun strengthTile(sets: List<StrengthSet>, today: LocalDate, zone: ZoneId, onOpen: () -> Unit): Tile {
    val n = setsSince(sets, weekStarts(today, 1).single(), zone).size
    return Tile("Strength log", if (sets.isEmpty()) NONE else "$n ${if (n == 1) "set" else "sets"}", if (sets.isEmpty()) "Starts with your first set" else "This week", onOpen)
}

/** What a set must hold to be saved. */
internal fun readReps(text: String): Int? = text.trim().toIntOrNull()?.takeIf { it in 1..999 }

/** Empty means body weight. A failure means the text is no weight. */
internal fun readWeight(text: String, unit: WeightUnit): Result<Double?> {
    if (text.isBlank()) return Result.success(null)
    val value = text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it > 0 && it <= 999 } ?: return Result.failure(NumberFormatException())
    return Result.success(value * unit.kg)
}

/** What can be done with sets. null hides all of it. */
internal class StrengthActions(
    /** Oldest first, from all workouts that were not deleted. */
    val sets: List<StrengthSet>,
    val unit: WeightUnit,
    /** For the workout with this id. */
    val onAdd: (Long) -> Unit,
    val onRepeat: (StrengthSet) -> Unit,
    val onEdit: (StrengthSet) -> Unit,
)

/** The sets of one workout. While it runs ([repeat]) the newest comes first. */
@Composable
internal fun WorkoutSets(workoutId: Long, strength: StrengthActions, repeat: Boolean, panel: Color, ink: Color, modifier: Modifier = Modifier) {
    val mine = strength.sets.filter { it.workoutId == workoutId }.sortedWith(order)
    Column(modifier) {
        Text(if (mine.isEmpty()) "No sets yet" else "${mine.size} ${if (mine.size == 1) "set" else "sets"}", Modifier.semantics { heading() }, style = Type.card)
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(Modifier.padding(top = 10.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
            Pill("Add a set", panel, ink, { strength.onAdd(workoutId) })
            if (repeat) mine.lastOrNull()?.let { last -> Pill("Same set again", panel, ink, { strength.onRepeat(last) }) }
        }
        (if (repeat) mine.reversed() else mine).forEachIndexed { i, set ->
            if (i > 0) HorizontalDivider(color = panel)
            Surface({ strength.onEdit(set) }, Modifier.fillMaxWidth(), color = Color.Transparent, contentColor = ink) {
                Row(Modifier.heightIn(min = 48.dp).padding(vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Text(set.exercise, Modifier.weight(1f), style = Type.strong)
                    Text(setText(set, strength.unit))
                }
            }
        }
    }
}

/** An empty set to fill in, or a stored one to change. @param from what a new one starts with, instead of the last set */
internal data class SetDraft(val workoutId: Long, val timeMs: Long, val stored: StrengthSet? = null, val from: StrengthSet? = null)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SetSheet(draft: SetDraft, sets: List<StrengthSet>, unit: WeightUnit, zone: ZoneId, onUnit: (WeightUnit) -> Unit, onClose: () -> Unit, onSave: (StrengthSet) -> Unit, onDelete: (StrengthSet) -> Unit) {
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = LocalPalette.current.surface, contentColor = LocalPalette.current.ink) {
        SetForm(draft, sets, unit, zone, onUnit, onClose, onSave, onDelete)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SetForm(draft: SetDraft, sets: List<StrengthSet>, unit: WeightUnit, zone: ZoneId, onUnit: (WeightUnit) -> Unit, onClose: () -> Unit, onSave: (StrengthSet) -> Unit, onDelete: (StrengthSet) -> Unit) {
    val palette = LocalPalette.current
    val known = remember(sets) { exercises(sets) }
    // A new set starts from the last one, since the next is most often the same.
    val start = draft.stored ?: draft.from ?: sets.maxWithOrNull(order)
    fun shown(kg: Double?) = kg?.let { plain(it / unit.kg) }.orEmpty()
    var exercise by remember(draft) { mutableStateOf(start?.exercise.orEmpty()) }
    var weight by remember(draft) { mutableStateOf(shown(start?.weightKg)) }
    var reps by remember(draft) { mutableStateOf(start?.reps?.toString().orEmpty()) }
    /** The stored weight, kept exactly unless the person changes the text. */
    var exactKg by remember(draft) { mutableStateOf(start?.weightKg) }
    fun pick(name: String) {
        exercise = name
        val last = lastOf(sets, name)
        exactKg = last?.weightKg
        weight = shown(last?.weightKg)
        reps = last?.reps?.toString().orEmpty()
    }
    val read = readWeight(weight, unit)
    val kg = if (exactKg != null && weight == shown(exactKg)) Result.success(exactKg) else read
    val count = readReps(reps)
    val ready = exercise.isNotBlank() && kg.isSuccess && count != null
    Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(start = Gutter, end = Gutter, bottom = 24.dp)) {
        SheetTitle(if (draft.stored == null) "Add a set" else "Change this set", onClose)
        val offered = (known + common.filter { c -> known.none { key(it) == key(c) } }).take(8)
        FlowRow(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
            offered.forEach { name ->
                val on = key(name) == key(exercise)
                Pill(name, if (on) Field.effort else palette.panel, if (on) Field.ink else palette.ink, { pick(name) }, selected = on)
            }
        }
        OutlinedTextField(
            exercise, { exercise = it }, Modifier.fillMaxWidth().padding(top = 12.dp), label = { Text("Exercise") }, textStyle = Type.body, singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        )
        Amount("Weight in ${unit.word}", "Leave empty for body weight", weight, kg.isFailure, KeyboardType.Decimal, { weight = it }) { up ->
            val now = readWeight(weight, unit).getOrNull()?.div(unit.kg) ?: 0.0
            val next = now + if (up) unit.step else -unit.step
            weight = if (next <= 0) "" else plain(next.coerceAtMost(999.0))
        }
        Amount("Reps", null, reps, reps.isNotBlank() && count == null, KeyboardType.Number, { reps = it }) { up ->
            reps = ((count ?: 0) + if (up) 1 else -1).coerceIn(1, 999).toString()
        }
        lastOf(sets.filter { it.id != draft.stored?.id }, exercise)?.let {
            Text("Last time: ${setText(it, unit)}, on ${it.date(zone).show("d MMM")}.", Modifier.padding(top = 12.dp), color = palette.muted)
        }
        Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp)) {
            WeightUnit.entries.forEach { u ->
                val on = u == unit
                Pill(u.word, if (on) palette.strong else palette.panel, if (on) palette.onStrong else palette.ink, {
                    if (!on) {
                        kg.getOrNull()?.let { exactKg = it; weight = plain(it / u.kg) }
                        onUnit(u)
                    }
                }, selected = on)
            }
        }
        WideButton(
            "Save set",
            { if (count != null) onSave(StrengthSet(draft.workoutId, exercise.trim(), count, kg.getOrNull(), draft.timeMs, draft.stored?.id ?: 0)) },
            if (ready) palette.strong else palette.panel, if (ready) palette.onStrong else palette.muted, Modifier.padding(top = 20.dp), enabled = ready,
        )
        draft.stored?.let { WideButton("Delete this set", { onDelete(it) }, Color.Transparent, palette.ink) }
    }
}

/** A number that can be typed or stepped. */
@Composable
private fun Amount(label: String, help: String?, text: String, wrong: Boolean, keyboard: KeyboardType, onChange: (String) -> Unit, onStep: (up: Boolean) -> Unit) {
    val palette = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.spacedBy(8.dp), Alignment.Top) {
        OutlinedTextField(
            text, onChange, Modifier.weight(1f), label = { Text(label) }, textStyle = Type.body, singleLine = true, isError = wrong,
            supportingText = if (wrong) { { Text("Check this number") } } else help?.let { { Text(it) } },
            keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        )
        GlyphButton(Glyph.MINUS, "$label, less", { onStep(false) }, palette.ink, Modifier.padding(top = 10.dp), palette.panel)
        GlyphButton(Glyph.PLUS, "$label, more", { onStep(true) }, palette.ink, Modifier.padding(top = 10.dp), palette.panel)
    }
}

/** Only offered as names until the person has their own. */
internal val common = listOf("Squat", "Bench press", "Deadlift", "Overhead press", "Row", "Pull-up")

@Composable
internal fun StrengthScreen(sets: List<StrengthSet>, unit: WeightUnit, today: LocalDate, zone: ZoneId, canStart: Boolean, onLog: () -> Unit, onEdit: (StrengthSet) -> Unit, onBack: () -> Unit) {
    val palette = LocalPalette.current
    val weeks = weekStarts(today, WEEKS)
    val thisWeek = setsSince(sets, weeks.last(), zone)
    Screen(palette.surface) {
        ColourField(Field.effort) {
            PageBar("Strength log", Field.ink, onBack)
            Column(Modifier.padding(start = Gutter, end = Gutter, top = 16.dp, bottom = 24.dp)) {
                val names = exercises(thisWeek).size
                Text(
                    if (sets.isEmpty()) "Write down what you lift." else if (thisWeek.isEmpty()) "No sets yet this week." else "${thisWeek.size} ${if (thisWeek.size == 1) "set" else "sets"} this week.",
                    Modifier.semantics { heading() }, style = Type.headline,
                )
                Text(
                    if (sets.isEmpty()) "Add your sets while you train. Next time, the last weight and reps are filled in for you, and your bests are kept here."
                    else if (thisWeek.isEmpty()) "Your last was ${sets.maxWith(order).let { "${it.exercise}, ${setText(it, unit)}, on ${it.date(zone).show("d MMM")}" }}."
                    else "$names ${if (names == 1) "exercise" else "exercises"} since Monday.",
                    Modifier.padding(top = 10.dp), style = Type.lead,
                )
                WideButton(if (canStart) "Start lifting" else "Add to your workout", onLog, Field.ink, Color.White, Modifier.padding(top = 16.dp))
            }
        }
        Column(Modifier.padding(horizontal = Gutter)) {
            SectionTitle("Weight lifted each week", Modifier.padding(top = 28.dp))
            if (sets.isEmpty()) {
                Text("Appears with your first set.", Modifier.padding(top = 8.dp), color = palette.muted)
            } else {
                val first = sets.minOf { it.date(zone) }
                val volume = weeks.map { from -> if (from.plusWeeks(1) <= first) null else (volumeKg(sets.filter { it.date(zone) >= from && it.date(zone) < from.plusWeeks(1) }) / unit.kg).roundToInt() }
                Text("${count(volume.last() ?: 0)} ${unit.word} so far this week", Modifier.padding(top = 8.dp), style = Type.card)
                Bars(volume, 110.dp, "Weight lifted in each of the last $WEEKS weeks, in ${unit.word}", Modifier.padding(top = 12.dp), Field.effort, palette.rule, at = { "Week of ${weeks[it].show("d MMM")}" }, missing = { "Nothing logged yet" }) { "${count(it)} ${unit.word}" }
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.SpaceBetween) {
                    Text("Week of ${weeks.first().show("d MMM")}", style = Type.small, color = palette.muted)
                    Text("This week", style = Type.small, color = palette.muted)
                }
                Text("Weight times reps. Body weight sets are not in it.", Modifier.padding(top = 6.dp), style = Type.small, color = palette.muted)
            }
            SectionTitle("Your bests", Modifier.padding(top = 28.dp))
            if (sets.isEmpty()) Text("The heaviest set of each exercise.", Modifier.padding(top = 8.dp), color = palette.muted)
            exercises(sets).forEachIndexed { i, name ->
                val top = best(sets, name) ?: return@forEachIndexed
                if (i > 0) HorizontalDivider(color = palette.rule)
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(name, style = Type.strong)
                        val all = sets.count { key(it.exercise) == key(name) }
                        Text("On ${top.date(zone).show("d MMM yyyy")}. $all ${if (all == 1) "set" else "sets"} in all", style = Type.small, color = palette.muted)
                    }
                    Text(setText(top, unit), style = Type.strong)
                }
            }
            if (sets.isNotEmpty()) {
                SectionTitle("Last sets", Modifier.padding(top = 28.dp))
                sets.sortedWith(order.reversed()).take(20).forEachIndexed { i, set ->
                    if (i > 0) HorizontalDivider(color = palette.rule)
                    Surface({ onEdit(set) }, Modifier.fillMaxWidth(), color = Color.Transparent, contentColor = palette.ink) {
                        Row(Modifier.heightIn(min = 56.dp).padding(vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(set.exercise, style = Type.strong)
                                Text(set.date(zone).show("EEE d MMM"), style = Type.small, color = palette.muted)
                            }
                            Text(setText(set, unit))
                        }
                    }
                }
            }
        }
    }
}

private const val WEEKS = 8
