package com.openband.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.openband.app.model.Bleeding
import com.openband.app.model.CycleDay
import com.openband.app.model.CycleEstimate
import java.time.LocalDate

/** Only shown on this page and in the profile while the log is off. */
internal const val CYCLE_TITLE = "Cycle log"

private val offered = listOf("Cramps", "Headache", "Tired", "Sore breasts", "Bloated", "Low mood", "Irritable", "Acne", "Back pain")

private val Bleeding.word: String get() = when (this) { Bleeding.LIGHT -> "Light"; Bleeding.MEDIUM -> "Medium"; Bleeding.HEAVY -> "Heavy" }

private fun likely(from: LocalDate, to: LocalDate) = if (from == to) "likely around ${from.show("d MMM")}" else "likely between ${from.show("d MMM")} and ${to.show("d MMM")}"

/** Longer after the last start than this, a day was most likely not logged, so counting on would say nothing. */
private const val COUNT_DAYS = 60

internal fun cycleHeadline(estimate: CycleEstimate?, today: LocalDate): String {
    val last = estimate?.starts?.lastOrNull() ?: return "Tap a day to log it."
    val day = today.toEpochDay() - last.toEpochDay() + 1
    return if (day in 1..COUNT_DAYS) "Day $day" else "Last start: ${last.show("d MMM yyyy")}"
}

/** The next start as a range, or what it still needs. Never one date. */
internal fun cycleLine(estimate: CycleEstimate?): String {
    if (estimate == null || estimate.starts.isEmpty()) return "Mark the days you bleed. The first of them starts a cycle."
    val from = estimate.nextFrom
    val to = estimate.nextTo
    return when {
        from != null && to != null -> "Next start: ${likely(from, to)}. An estimate from ${estimate.cycles} logged cycles."
        estimate.cycles < estimate.cyclesNeeded -> "An estimate of the next start needs ${estimate.cyclesNeeded} whole cycles. ${if (estimate.cycles == 0) "None" else "${estimate.cycles}"} so far."
        else -> "No estimate right now. Your cycles may differ a lot in length, or the days it was for have passed."
    }
}

internal fun cycleTile(estimate: CycleEstimate?, today: LocalDate, onOpen: () -> Unit): Tile {
    val from = estimate?.nextFrom
    val to = estimate?.nextTo
    return Tile(CYCLE_TITLE, if (estimate == null) NONE else cycleHeadline(estimate, today).removePrefix("Last start: "), if (from != null && to != null) "Next start ${likely(from, to)}" else if (estimate == null) "Starts with your first entry" else "Since the last start", onOpen)
}

/** What the page can ask for. Everything is stored at once. */
internal class CycleActions(val onDay: (CycleDay) -> Unit, val onOn: (Boolean) -> Unit, val onDelete: () -> Unit)

/** @param days all logged ones, oldest first */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CycleScreen(on: Boolean, days: List<CycleDay>, estimate: CycleEstimate?, today: LocalDate, actions: CycleActions, onBack: () -> Unit) {
    val palette = LocalPalette.current
    var month by rememberSaveable { mutableStateOf(today.withDayOfMonth(1)) }
    var picked by rememberSaveable { mutableStateOf(today) }
    var asking by remember { mutableStateOf(false) }
    val byDate = remember(days) { days.associateBy { it.date } }
    Screen(palette.surface) {
        ColourField(Field.heart) {
            PageBar(CYCLE_TITLE, Field.ink, onBack)
            Column(Modifier.padding(start = Gutter, end = Gutter, top = 16.dp, bottom = 24.dp)) {
                Text(if (on) cycleHeadline(estimate, today) else "Off until you want it.", Modifier.semantics { heading() }, style = Type.headline)
                Text(
                    if (on) cycleLine(estimate) else "Log bleeding and symptoms, and see when your next period is likely to start. While it is off, nothing of it shows anywhere else in the app.",
                    Modifier.padding(top = 10.dp), style = Type.lead,
                )
                if (!on) Pill("Turn it on", Field.ink, Color.White, { actions.onOn(true) }, Modifier.padding(top = 16.dp))
            }
        }
        Column(Modifier.padding(horizontal = Gutter)) {
            if (on) {
                Row(Modifier.fillMaxWidth().padding(top = 20.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    GlyphButton(Glyph.BACK, "Month before", { month = month.minusMonths(1) }, palette.ink)
                    Text(month.show("MMMM yyyy"), Modifier.semantics { heading() }, style = Type.section)
                    GlyphButton(Glyph.FORWARD, "Month after", { month = month.plusMonths(1) }, palette.ink, enabled = month <= today)
                }
                val next = estimate?.nextFrom?.let { f -> estimate.nextTo?.let { t -> f..t } }
                CycleCalendar(month, byDate, next, picked, today) { picked = it }
                Text("One to three dots are light to heavy bleeding, a ring is a day with symptoms" + (if (next != null) ", and an outline is when the next start is likely." else "."), Modifier.padding(top = 8.dp), style = Type.small, color = palette.muted)

                val day = byDate[picked] ?: CycleDay(picked)
                SectionTitle(if (picked == today) "Today" else picked.show("EEEE d MMMM"), Modifier.padding(top = 28.dp))
                Text("Bleeding", Modifier.padding(top = 14.dp, bottom = 8.dp), style = Type.strong)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Bleeding.entries.forEach { b ->
                        val now = day.bleeding == b
                        // Tapped again, it is not logged any more.
                        Pill(b.word, if (now) Field.heart else palette.panel, if (now) Field.ink else palette.ink, { actions.onDay(day.copy(bleeding = b.takeIf { !now })) }, selected = now)
                    }
                }
                Text("Symptoms", Modifier.padding(top = 20.dp, bottom = 8.dp), style = Type.strong)
                // Own words come back as a choice on other days.
                val own = remember(days) { days.asReversed().flatMap { it.symptoms }.distinct().filter { it !in offered }.take(12) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    (offered + own + day.symptoms.filter { it !in offered && it !in own }).forEach { s ->
                        val now = s in day.symptoms
                        Pill(s, if (now) Field.heart else palette.panel, if (now) Field.ink else palette.ink, { actions.onDay(day.copy(symptoms = if (now) day.symptoms - s else day.symptoms + s)) }, selected = now)
                    }
                }
                var other by rememberSaveable(picked) { mutableStateOf("") }
                val add = {
                    val word = other.trim()
                    if (word.isNotEmpty()) actions.onDay(day.copy(symptoms = day.symptoms + (offered.firstOrNull { it.equals(word, ignoreCase = true) } ?: word)))
                    other = ""
                }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    OutlinedTextField(
                        other, { other = it.take(40) }, Modifier.weight(1f), label = { Text("Something else") }, textStyle = Type.body, singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), keyboardActions = KeyboardActions { add() },
                    )
                    GlyphButton(Glyph.PLUS, "Add this symptom", add, palette.ink, background = palette.panel, enabled = other.isNotBlank())
                }
            }
            Card(palette.panel, palette.ink, Modifier.padding(top = 28.dp)) {
                Text("Not for avoiding or planning a pregnancy", style = Type.strong)
                Text("The estimate only counts the days you logged. It knows nothing about ovulation, and it assumes natural cycles, so with hormonal contraception, in pregnancy or after a birth it means little. If something about your cycle worries you, ask a doctor.", Modifier.padding(top = 4.dp))
            }
            Text(
                "It stays on this phone. The assistant and Health Connect never get it. A backup you save holds it, and an export only when you tick it.",
                Modifier.padding(top = 16.dp), style = Type.small, color = palette.muted,
            )
            if (on) {
                NotedButton("Turn it off", "Hides it everywhere. What you logged is kept") { actions.onOn(false) }
                if (days.isNotEmpty()) WideButton("Delete the whole cycle log", { asking = true }, Color.Transparent, palette.ink)
            }
        }
    }
    if (asking) Confirm("Delete the whole cycle log?", "Every day you logged here is removed from this phone. That cannot be undone. Backups and exports you saved earlier still hold it.", "Delete it", "Keep it", palette, { asking = false }) { asking = false; actions.onDelete() }
}

@Composable
private fun CycleCalendar(month: LocalDate, days: Map<LocalDate, CycleDay>, next: ClosedRange<LocalDate>?, picked: LocalDate, today: LocalDate, onPick: (LocalDate) -> Unit) {
    val palette = LocalPalette.current
    val first = weekStart(month)
    val weeks = ((month.plusMonths(1).toEpochDay() - first.toEpochDay() + 6) / 7).toInt()
    Column(Modifier.padding(top = 8.dp)) {
        Row { listOf("M", "T", "W", "T", "F", "S", "S").forEach { Text(it, Modifier.weight(1f), style = Type.small, color = palette.muted, textAlign = TextAlign.Center) } }
        repeat(weeks) { week ->
            Row {
                (0L..6L).map { first.plusDays(week * 7 + it) }.forEach { date ->
                    if (date.month != month.month) {
                        Spacer(Modifier.weight(1f))
                    } else {
                        val day = days[date]
                        val likely = next != null && date in next && date >= today
                        val chosen = date == picked
                        val said = listOfNotNull(date.show("EEE d MMM"), day?.bleeding?.let { "${it.word.lowercase()} bleeding" }, "symptoms".takeIf { !day?.symptoms.isNullOrEmpty() }, "next start likely".takeIf { likely }, "chosen".takeIf { chosen })
                        Surface(
                            { onPick(date) }, Modifier.weight(1f).padding(1.dp).heightIn(min = 52.dp).semantics { contentDescription = said.joinToString() }, enabled = date <= today,
                            shape = RoundedCornerShape(16.dp), color = if (chosen) palette.strong else if (day?.bleeding != null) Field.heart else Color.Transparent,
                            contentColor = if (chosen) palette.onStrong else if (day?.bleeding != null) Field.ink else if (date > today) palette.muted else palette.ink,
                            border = if (likely) BorderStroke(1.5.dp, Field.heartDeep) else null,
                        ) {
                            Column(Modifier.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(date.dayOfMonth.toString(), style = if (day == null) Type.small else Type.strong)
                                val ink = if (chosen) Field.heart else Field.ink
                                CycleMarks(day, ink, if (day?.bleeding != null || chosen) ink else palette.ink)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CycleMarks(day: CycleDay?, dots: Color, ring: Color) = Canvas(Modifier.padding(top = 2.dp).size(32.dp, 8.dp)) {
    val n = when (day?.bleeding) { null -> 0; Bleeding.LIGHT -> 1; Bleeding.MEDIUM -> 2; Bleeding.HEAVY -> 3 }
    val all = n + if (day?.symptoms.isNullOrEmpty()) 0 else 1
    val step = 8.dp.toPx()
    val r = 2.5.dp.toPx()
    repeat(all) { i ->
        val at = Offset(size.width / 2 + (i - (all - 1) / 2f) * step, size.height / 2)
        if (i < n) drawCircle(dots, r, at) else drawCircle(ring, r, at, style = Stroke(1.5.dp.toPx()))
    }
}
