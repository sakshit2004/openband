package com.openband.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.openband.app.model.JournalEntry
import com.openband.app.model.JournalKind
import com.openband.app.model.Sex
import com.openband.app.model.UserProfile

private val rated = setOf(JournalKind.FOCUS, JournalKind.MOOD, JournalKind.ENERGY, JournalKind.STRESS, JournalKind.SORENESS)
private val written = setOf(JournalKind.MEAL, JournalKind.ILLNESS, JournalKind.NOTE)

/** The five quick amounts for a kind, or none when it takes words instead. */
internal fun amounts(kind: JournalKind): List<Double> = when (kind) {
    JournalKind.CAFFEINE -> listOf(50.0, 100.0, 150.0, 200.0, 300.0)
    in written -> emptyList()
    else -> listOf(1.0, 2.0, 3.0, 4.0, 5.0)
}

@Composable
internal fun SheetTitle(text: String, onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f).semantics { heading() }, style = Type.section)
        GlyphButton(Glyph.CLOSE, "Close", onClose, LocalPalette.current.ink)
    }
}

/** Everything the person can add, in one place. A new feature adds one more entry. */
@Composable
internal fun AddSheet(choices: List<Triple<String, String, () -> Unit>>, onClose: () -> Unit, title: String = "Add or start") {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(start = Gutter, end = Gutter, bottom = 24.dp)) {
        SheetTitle(title, onClose)
        choices.forEach { (label, note, onClick) -> NotedButton(label, note, onClick) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun JournalSheet(onAssistant: (() -> Unit)?, onClose: () -> Unit, now: () -> Long, title: String = "How are you right now?", onSave: (JournalEntry) -> Unit) {
    val palette = LocalPalette.current
    var kind by rememberSaveable { mutableStateOf(JournalKind.FOCUS) }
    var value by rememberSaveable { mutableStateOf<Double?>(null) }
    var note by rememberSaveable { mutableStateOf("") }
    Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(start = Gutter, end = Gutter, bottom = 24.dp)) {
        SheetTitle(title, onClose)
        if (onAssistant != null) Pill("Tell the assistant instead", Field.talk, Field.talkInk, onAssistant, Modifier.padding(top = 8.dp))
        FlowRow(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
            JournalKind.entries.forEach { k ->
                val on = k == kind
                Pill(k.label, if (on) palette.strong else palette.panel, if (on) palette.onStrong else palette.ink, { kind = k; value = null }, selected = on)
            }
        }
        val options = amounts(kind)
        if (options.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(top = 20.dp), Arrangement.spacedBy(8.dp)) {
                options.forEach { v ->
                    val on = v == value
                    Pill(whole(v), if (on) Field.heart else palette.panel, if (on) Field.ink else palette.ink, { value = v }, Modifier.weight(1f), selected = on)
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.SpaceBetween) {
                val ends = when (kind) {
                    JournalKind.CAFFEINE -> "Milligrams. A coffee is about 100." to ""
                    JournalKind.ALCOHOL -> "Standard drinks" to ""
                    else -> "Low" to "High"
                }
                Text(ends.first, style = Type.small, color = palette.muted)
                Text(ends.second, style = Type.small, color = palette.muted)
            }
        }
        OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth().padding(top = 12.dp), label = { Text(if (options.isEmpty()) "What was it?" else "Add a note, if you like") }, textStyle = Type.body, maxLines = 4)
        val ready = if (options.isEmpty()) note.isNotBlank() else value != null
        WideButton(
            "Save",
            { onSave(JournalEntry(now(), kind, value ?: 1.0, note.trim().ifEmpty { null })) },
            if (ready) palette.strong else palette.panel,
            if (ready) palette.onStrong else palette.muted,
            Modifier.padding(top = 16.dp),
            enabled = ready,
        )
    }
}

/** Accepts only plausible values. An empty field means "not given", never zero. */
internal fun field(text: String, range: ClosedFloatingPointRange<Double>): Result<Double?> {
    if (text.isBlank()) return Result.success(null)
    val v = text.trim().replace(',', '.').toDoubleOrNull()
    return if (v != null && v in range) Result.success(v) else Result.failure(IllegalArgumentException(text))
}

private fun Double?.asText(): String = this?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() }.orEmpty()

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ProfileSheet(
    profile: UserProfile,
    thisYear: Int,
    recording: Boolean,
    onClose: () -> Unit,
    onSave: (UserProfile) -> Unit,
    onRecording: (Boolean) -> Unit,
    onDeleteAll: () -> Unit,
    updateLine: String? = null,
    onUpdates: () -> Unit = {},
    backupLine: String? = null,
    onBackup: () -> Unit = {},
    assistantLine: String? = null,
    onAssistant: () -> Unit = {},
    more: List<Triple<String, String, () -> Unit>> = emptyList(),
    /** Whether the app can write to Health Connect. */
    shares: Boolean = false,
) {
    val palette = LocalPalette.current
    var year by rememberSaveable { mutableStateOf(profile.birthYear?.toString().orEmpty()) }
    var sex by rememberSaveable { mutableStateOf(profile.sex) }
    var weight by rememberSaveable { mutableStateOf(profile.weightKg.asText()) }
    var height by rememberSaveable { mutableStateOf(profile.heightCm.asText()) }
    var maxHr by rememberSaveable { mutableStateOf(profile.maxHr?.toString().orEmpty()) }
    var need by rememberSaveable { mutableStateOf(profile.sleepNeedMin?.let { it / 60.0 }.asText()) }
    var confirm by rememberSaveable { mutableStateOf(false) }

    val yearV = field(year, 1900.0..thisYear.toDouble())
    val weightV = field(weight, 20.0..400.0)
    val heightV = field(height, 80.0..250.0)
    val maxV = field(maxHr, 100.0..240.0)
    val needV = field(need, 4.0..12.0)

    Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(start = Gutter, end = Gutter, bottom = 24.dp)) {
        SheetTitle("About you", onClose)
        Text("Strain and heart rate zones need your birth year or highest heart rate. Sleep is compared with the hours you need. Calories also need your sex and weight, and get closer with your height. Leave out anything you would rather not give. It is all kept on this phone. If the assistant is on, your weight goes along only when it fits what you write.", color = palette.muted)
        Entry("Year you were born", year, yearV) { year = it }
        Text("Sex", Modifier.padding(top = 16.dp, bottom = 8.dp), style = Type.strong)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(Sex.FEMALE to "Female", Sex.MALE to "Male", null to "Not given").forEach { (s, label) ->
                val on = s == sex
                Pill(label, if (on) palette.strong else palette.panel, if (on) palette.onStrong else palette.ink, { sex = s }, selected = on)
            }
        }
        Entry("Weight in kg", weight, weightV) { weight = it }
        Entry("Height in cm", height, heightV) { height = it }
        Entry("Highest heart rate, or leave empty to estimate", maxHr, maxV) { maxHr = it }
        Entry("Hours of sleep you need, before catching up. 8 if left empty", need, needV) { need = it }
        val ready = listOf(yearV, weightV, heightV, maxV, needV).all { it.isSuccess }
        WideButton(
            "Save",
            {
                onSave(
                    UserProfile(
                        birthYear = yearV.getOrNull()?.toInt(),
                        sex = sex,
                        weightKg = weightV.getOrNull(),
                        heightCm = heightV.getOrNull(),
                        maxHr = maxV.getOrNull()?.toInt(),
                        sleepNeedMin = needV.getOrNull()?.let { Math.round(it * 60).toInt() },
                    ),
                )
            },
            if (ready) palette.strong else palette.panel,
            if (ready) palette.onStrong else palette.muted,
            Modifier.padding(top = 20.dp),
            enabled = ready,
        )
        WideButton(if (recording) "Stop recording" else "Start recording", { onRecording(!recording) }, palette.panel, palette.ink, Modifier.padding(top = 8.dp))
        if (assistantLine != null) NotedButton("AI assistant", assistantLine, onAssistant)
        more.forEach { (label, note, onClick) -> NotedButton(label, note, onClick) }
        if (backupLine != null) NotedButton("Backup", backupLine, onBackup)
        if (updateLine != null) NotedButton("App updates", updateLine, onUpdates)
        WideButton("Delete everything recorded", { confirm = true }, Color.Transparent, palette.ink)
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Delete everything?", style = Type.section) },
            text = { Text("Heart rate, nights, workouts, routes, your journal, your chat and everything else you entered are removed from this phone. They cannot be brought back." + if (shares) " What was written to Health Connect stays there. To remove it, take it back on the Health Connect page first." else "") },
            confirmButton = { TextButton({ confirm = false; onDeleteAll() }) { Text("Delete everything", color = palette.ink, style = Type.strong) } },
            dismissButton = { TextButton({ confirm = false }) { Text("Keep it", color = palette.ink, style = Type.strong) } },
            containerColor = palette.surface,
        )
    }
}

/** A wide button with its current state under the name. */
@Composable
internal fun NotedButton(label: String, note: String, onClick: () -> Unit) {
    val palette = LocalPalette.current
    Surface(onClick, Modifier.fillMaxWidth().padding(top = 8.dp), shape = RoundedCornerShape(28.dp), color = palette.panel, contentColor = palette.ink) {
        Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, style = Type.strong.copy(fontSize = Type.lead.fontSize))
            Text(note, style = Type.small, color = palette.muted, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun Entry(label: String, text: String, value: Result<Double?>, onChange: (String) -> Unit) {
    OutlinedTextField(
        text, onChange, Modifier.fillMaxWidth().padding(top = 12.dp),
        label = { Text(label) }, textStyle = Type.body, singleLine = true, isError = value.isFailure,
        supportingText = if (value.isFailure) { { Text("Check this number") } } else null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
    )
}
