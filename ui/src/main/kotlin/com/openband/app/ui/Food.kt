package com.openband.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.openband.app.model.FoodEntry
import com.openband.app.model.FoodLog
import com.openband.app.model.FoodNumbers
import com.openband.app.model.FoodSum
import com.openband.app.model.NumbersFrom
import com.openband.app.model.sumOf
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** How many days the food page draws, and how far back it offers what was eaten before. */
internal const val FOOD_DAYS = 14L

internal fun kcalText(kcal: Double): String = "%,d kcal".format(Locale.ROOT, kcal.roundToInt())

/** What a meal says about itself, or null when it has no numbers. */
internal fun foodNumbers(numbers: FoodNumbers?): String? {
    if (numbers == null) return null
    val parts = listOfNotNull(
        numbers.kcal?.let(::kcalText),
        numbers.proteinG?.let { "${plain(it)} g protein" },
        numbers.carbsG?.let { "${plain(it)} g carbs" },
        numbers.fatG?.let { "${plain(it)} g fat" },
    )
    return if (parts.isEmpty()) null else if (numbers.from == NumbersFrom.ESTIMATE) "About ${parts.joinToString()}. An estimate" else parts.joinToString()
}

private fun meals(n: Int) = "$n ${if (n == 1) "meal" else "meals"}"

/** What a sum leaves out and how sure it is, or null when it is complete and typed in. */
internal fun sumNote(sum: FoodSum, entries: List<FoodEntry>): String? {
    val guessed = entries.any { it.numbers?.kcal != null && it.numbers?.from == NumbersFrom.ESTIMATE }
    return listOfNotNull(
        "${sum.missing} of ${meals(entries.size)} ${if (sum.missing == 1) "has" else "have"} no calories, so the real sum is higher.".takeIf { sum.missing > 0 && sum.sum != null },
        "Some of it is an estimate.".takeIf { guessed },
    ).joinToString(" ").ifEmpty { null }
}

/** @param entries of today */
internal fun foodTile(entries: List<FoodEntry>, onOpen: () -> Unit): Tile {
    val kcal = entries.sumOf(FoodNumbers::kcal)
    return Tile(
        "Food", kcal.sum?.let(::kcalText) ?: if (entries.isEmpty()) NONE else meals(entries.size),
        when {
            entries.isEmpty() -> "Nothing logged today"
            kcal.sum == null -> "Logged today, without calories"
            kcal.missing > 0 -> "At least. ${kcal.missing} without calories"
            else -> "${meals(entries.size)} today"
        },
        onOpen,
    )
}

/** Shows a message with Undo at once, not after an earlier one. True when the person wants it back. */
internal suspend fun SnackbarHostState.undo(text: String): Boolean {
    currentSnackbarData?.dismiss()
    return showSnackbar(text, "Undo", duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed
}

/** A sheet that belongs to one page. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PageSheet(onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) =
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = LocalPalette.current.surface, contentColor = LocalPalette.current.ink, content = content)

/** @param adding whether to start with the sheet for a new meal */
@Composable
internal fun FoodRoute(
    log: FoodLog, scope: CoroutineScope, snackbar: SnackbarHostState, date: LocalDate, today: LocalDate, zone: ZoneId, now: () -> Long,
    adding: Boolean, onAdding: (Boolean) -> Unit, /** null without an assistant. */ onTell: (() -> Unit)?, onBurned: () -> Unit, onDate: (LocalDate) -> Unit, onBack: () -> Unit,
) {
    val entries by remember(log, date, zone) {
        log.foods(date.minusDays(FOOD_DAYS - 1).atStartOfDay(zone).toInstant().toEpochMilli(), date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())
    }.collectAsStateWithLifecycle(null)
    var changing by remember { mutableStateOf<FoodEntry?>(null) }
    FoodScreen(entries, date, today, zone, { onAdding(true) }, { changing = it }, onTell, onBurned, onDate, onBack)
    val stored = changing
    if (adding || stored != null) {
        val close = { onAdding(false); changing = null }
        PageSheet(close) {
            FoodForm(
                stored, entries.orEmpty(), date, now(), zone, close,
                onSave = { close(); scope.launch { log.saveFood(it) } },
                onDelete = {
                    close()
                    scope.launch {
                        log.deleteFood(it.id)
                        if (snackbar.undo("Meal deleted")) log.saveFood(it.copy(id = 0))
                    }
                },
            )
        }
    }
}

/** @param entries up to [FOOD_DAYS] ending with [date], oldest first; null while they are being read */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FoodScreen(entries: List<FoodEntry>?, date: LocalDate, today: LocalDate, zone: ZoneId, onAdd: () -> Unit, onOpen: (FoodEntry) -> Unit, onTell: (() -> Unit)?, onBurned: () -> Unit, onDate: (LocalDate) -> Unit, onBack: () -> Unit) {
    val palette = LocalPalette.current
    val days = entries.orEmpty().groupBy { dayOf(it.timeMs, zone) }
    val mine = days[date].orEmpty()
    val kcal = mine.sumOf(FoodNumbers::kcal)
    Screen(palette.surface) {
        ColourField(Field.effort) {
            PageBar("Food", Field.ink, onBack)
            DayStepper(if (date == today) "Today" else date.show("EEE d MMM"), Field.ink, date < today, { onDate(date.minusDays(1)) }, { onDate(date.plusDays(1)) })
            Column(Modifier.padding(start = Gutter, end = Gutter, top = 12.dp, bottom = 24.dp)) {
                val sum = kcal.sum
                if (sum != null) {
                    if (kcal.missing > 0) Text("At least", style = Type.lead)
                    Text("%,d".format(Locale.ROOT, sum.roundToInt()), Modifier.semantics { heading() }, style = Type.hero)
                    Text("kcal eaten and drunk", style = Type.lead)
                    sumNote(kcal, mine)?.let { Text(it, Modifier.padding(top = 8.dp)) }
                } else {
                    Text(if (entries == null) "" else if (mine.isEmpty()) "Nothing logged${if (date == today) " today" else ""}." else "${meals(mine.size)}, no calories given.", Modifier.semantics { heading() }, style = Type.headline)
                    if (entries != null) Text(if (onTell != null) "Tell the assistant what you had, and it fills this in for you." else "Write what you had in your own words. Numbers are optional.", Modifier.padding(top = 10.dp), style = Type.lead)
                }
                val others = listOf("Protein" to mine.sumOf(FoodNumbers::proteinG), "Carbs" to mine.sumOf(FoodNumbers::carbsG), "Fat" to mine.sumOf(FoodNumbers::fatG))
                if (others.any { it.second.sum != null }) Row(Modifier.fillMaxWidth().padding(top = 16.dp), Arrangement.spacedBy(12.dp)) {
                    others.forEach { (name, n) ->
                        Figure(name, n.sum?.let { "${it.roundToInt()} g" } ?: NONE, if (n.sum == null) "Not given" else if (n.missing > 0) "At least" else null, Modifier.weight(1f), muted = Field.ink)
                    }
                }
                if (onTell == null) Pill("Add food or a drink", Field.ink, Color.White, onAdd, Modifier.padding(top = 16.dp))
                else FlowRow(Modifier.padding(top = 16.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                    Pill("Tell the assistant", Field.ink, Color.White, onTell)
                    Pill("Type it in yourself", Color.Transparent, Field.ink, onAdd, border = Field.ink)
                }
            }
        }
        Column(Modifier.padding(horizontal = Gutter)) {
            if (mine.isNotEmpty()) SectionTitle("Meals", Modifier.padding(top = 28.dp, bottom = 4.dp))
            mine.forEachIndexed { i, entry ->
                if (i > 0) HorizontalDivider(color = palette.rule)
                Surface({ onOpen(entry) }, Modifier.fillMaxWidth(), color = Color.Transparent, contentColor = palette.ink) {
                    Row(Modifier.padding(vertical = 14.dp), Arrangement.spacedBy(12.dp)) {
                        Text(clock(entry.timeMs, zone), Modifier.widthIn(min = 44.dp), color = palette.muted)
                        Column(Modifier.weight(1f)) {
                            Text(entry.what.ifBlank { "A meal" }, style = Type.strong)
                            Text(foodNumbers(entry.numbers) ?: "No numbers. Tap to add them", style = Type.small, color = palette.muted)
                        }
                    }
                }
            }
            val sums = (FOOD_DAYS - 1 downTo 0).map { days[date.minusDays(it)]?.sumOf(FoodNumbers::kcal)?.sum?.roundToInt() }
            if (sums.any { it != null }) {
                SectionTitle("Two weeks", Modifier.padding(top = 28.dp))
                Bars(sums, 120.dp, "Calories eaten on each of 14 days", Modifier.padding(top = 16.dp), Field.effortDeep, palette.rule, at = { dayText(date.minusDays(FOOD_DAYS - 1 - it)) }, missing = { "No calories logged" }) { kcalText(it.toDouble()) }
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.SpaceBetween) {
                    Text(date.minusDays(FOOD_DAYS - 1).show("d MMM"), style = Type.small, color = palette.muted)
                    Text(if (date == today) "Today" else date.show("d MMM"), style = Type.small, color = palette.muted)
                }
                Text("Dots are days without calories. A bar holds only the meals you gave a number for.", Modifier.padding(top = 6.dp), style = Type.small, color = palette.muted)
            }
            NotedButton("Calories burned", "Your band's rough estimate, on its own page", onBurned)
            Text("Both numbers are too rough to subtract one from the other. Meals from your journal and from the assistant are in this list too.", Modifier.padding(top = 20.dp), style = Type.small, color = palette.muted)
        }
    }
}

private fun Double?.asField(): String = this?.let(::plain).orEmpty()

/** @param entry null for a new one  @param before what was eaten lately, offered again */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FoodForm(entry: FoodEntry?, before: List<FoodEntry>, date: LocalDate, nowMs: Long, zone: ZoneId, onClose: () -> Unit, onSave: (FoodEntry) -> Unit, onDelete: (FoodEntry) -> Unit) {
    val palette = LocalPalette.current
    fun time(ms: Long): LocalTime = Instant.ofEpochMilli(ms).atZone(zone).toLocalTime().withSecond(0).withNano(0)
    val first = entry?.timeMs ?: nowMs.takeIf { dayOf(it, zone) == date }
    var what by rememberSaveable { mutableStateOf(entry?.what.orEmpty()) }
    /** null until the person has said when it was. */
    var at by rememberSaveable { mutableStateOf(first?.let(::time)) }
    var kcal by rememberSaveable { mutableStateOf(entry?.numbers?.kcal.asField()) }
    var protein by rememberSaveable { mutableStateOf(entry?.numbers?.proteinG.asField()) }
    var carbs by rememberSaveable { mutableStateOf(entry?.numbers?.carbsG.asField()) }
    var fat by rememberSaveable { mutableStateOf(entry?.numbers?.fatG.asField()) }
    var guess by rememberSaveable { mutableStateOf(entry?.numbers?.from == NumbersFrom.ESTIMATE) }
    var picking by rememberSaveable { mutableStateOf(false) }

    val kcalV = field(kcal, 0.0..9999.0)
    val rest = listOf(protein, carbs, fat).map { field(it, 0.0..999.0) }
    val given = listOf(kcalV) + rest
    // An untouched time keeps its seconds.
    val timeMs = at?.let { t -> if (first != null && t == time(first)) first else date.atTime(t).atZone(zone).toInstant().toEpochMilli() }
    val late = timeMs != null && timeMs > nowMs
    val ready = what.isNotBlank() && timeMs != null && !late && given.all { it.isSuccess }
    Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(start = Gutter, end = Gutter, bottom = 24.dp)) {
        SheetTitle(if (entry == null) "What did you have?" else "Change this meal", onClose)
        val known = if (entry == null) before.asReversed().filter { it.what.isNotBlank() && it.what.length <= 40 }.distinctBy { it.what.trim().lowercase(Locale.ROOT) }.take(6) else emptyList()
        if (known.isNotEmpty()) FlowRow(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
            known.forEach { k ->
                val on = k.what == what
                Pill(k.what, if (on) Field.effort else palette.panel, if (on) Field.ink else palette.ink, {
                    what = k.what
                    kcal = k.numbers?.kcal.asField()
                    protein = k.numbers?.proteinG.asField()
                    carbs = k.numbers?.carbsG.asField()
                    fat = k.numbers?.fatG.asField()
                    guess = k.numbers?.from == NumbersFrom.ESTIMATE
                }, selected = on)
            }
        }
        OutlinedTextField(
            what, { what = it }, Modifier.fillMaxWidth().padding(top = 12.dp), label = { Text("In your own words") }, textStyle = Type.body, maxLines = 4,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        )
        TimeButton("When", at, Modifier.fillMaxWidth().padding(top = 12.dp)) { picking = true }
        if (late) Text("That is still to come. Pick an earlier time.", Modifier.padding(top = 6.dp))
        Text("Numbers, if you know them", Modifier.padding(top = 20.dp), style = Type.strong)
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
            Amount("Calories, kcal", kcal, kcalV.isFailure, Modifier.weight(1f)) { kcal = it }
            Amount("Protein, g", protein, rest[0].isFailure, Modifier.weight(1f)) { protein = it }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
            Amount("Carbs, g", carbs, rest[1].isFailure, Modifier.weight(1f)) { carbs = it }
            Amount("Fat, g", fat, rest[2].isFailure, Modifier.weight(1f)) { fat = it }
        }
        val some = given.any { it.getOrNull() != null }
        if (some) ToggleRow("These numbers are a guess", "They are then shown as an estimate. Leave it off for numbers from a label.", guess) { guess = it }
        WideButton(
            "Save",
            {
                val numbers = FoodNumbers(kcalV.getOrNull(), rest[0].getOrNull(), rest[1].getOrNull(), rest[2].getOrNull(), if (guess) NumbersFrom.ESTIMATE else NumbersFrom.PERSON)
                if (timeMs != null) onSave(FoodEntry(timeMs, what.trim(), numbers.takeIf { some }, entry?.id ?: 0))
            },
            if (ready) palette.strong else palette.panel, if (ready) palette.onStrong else palette.muted, Modifier.padding(top = 16.dp), enabled = ready,
        )
        if (entry != null) WideButton("Delete this meal", { onDelete(entry) }, Color.Transparent, palette.ink)
    }
    if (picking) PickTime("When was it?", "Use this time", at ?: LocalTime.NOON, { picking = false }) { at = it; picking = false }
}

@Composable
private fun Amount(label: String, text: String, wrong: Boolean, modifier: Modifier, onChange: (String) -> Unit) = OutlinedTextField(
    text, onChange, modifier.padding(top = 8.dp), label = { Text(label) }, textStyle = Type.body, singleLine = true, isError = wrong,
    supportingText = if (wrong) { { Text("Check this number") } } else null,
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
)
