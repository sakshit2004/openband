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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.openband.app.model.DoseAnswer
import com.openband.app.model.Medicine
import com.openband.app.model.MedicineLog
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** One planned time of one day, or a time at which something was taken. @param taken null while it isn't answered */
internal data class Dose(val medicine: Medicine, val time: LocalTime, val taken: Boolean?, val planned: Boolean)

/**
 * What a day holds, by time. Nothing is expected from before a medicine was added, and an answer stays even when its time
 * was changed or the medicine is no longer taken.
 */
internal fun dosesOn(date: LocalDate, medicines: List<Medicine>, answers: List<DoseAnswer>, zone: ZoneId): List<Dose> = medicines.flatMap { m ->
    val planned = if (date < dayOf(m.addedMs, zone)) emptyList() else m.timesOn(date)
    val said = answers.filter { it.medicineId == m.id && it.date == date }.associate { it.time to it.taken }
    (planned + said.keys).distinct().map { Dose(m, it, said[it], it in planned) }
}.sortedWith(compareBy({ it.time }, { it.medicine.name }))

internal fun scheduleText(m: Medicine): String =
    if (m.times.isEmpty()) "When needed" else "${daysText(m.weekdays)} at ${m.times.distinct().sorted().joinToString { it.show() }}"

/** Counts what was said, and never what wasn't. */
internal fun answersText(m: Medicine, answers: List<DoseAnswer>): String? {
    val mine = answers.filter { it.medicineId == m.id }
    if (mine.isEmpty()) return null
    val skipped = mine.count { !it.taken }
    return "Last two weeks: taken ${mine.size - skipped}" + if (skipped > 0) ", skipped $skipped" else ""
}

/** @param doses of today  @param any whether there is a medicine at all */
internal fun medicineTile(doses: List<Dose>, any: Boolean, now: LocalTime, onOpen: () -> Unit): Tile {
    val planned = doses.filter { it.planned }
    val open = planned.filter { it.taken == null }
    val next = open.firstOrNull { it.time > now }
    return when {
        !any -> Tile("Medicine", NONE, "Add one to be reminded", onOpen)
        planned.isEmpty() -> Tile("Medicine", "Nothing planned", "Today", onOpen)
        open.isEmpty() -> Tile("Medicine", "All answered", "Today", onOpen)
        else -> Tile("Medicine", "${planned.size - open.size} of ${planned.size}", if (next != null) "Answered today. Next at ${next.time.show()}" else "Answered today", onOpen)
    }
}

/** What the page can ask for. Everything is stored at once. */
internal class MedicineActions(
    /** null for a new one. */
    val onEdit: (Medicine?) -> Unit,
    /** null takes the answer back. */
    val onAnswer: (Medicine, LocalDate, LocalTime, Boolean?) -> Unit,
    val onReminders: () -> Unit,
)

@Composable
internal fun MedicineRoute(
    log: MedicineLog, medicines: List<Medicine>?, answers: List<DoseAnswer>, reminding: String?, scope: CoroutineScope, snackbar: SnackbarHostState,
    date: LocalDate, today: LocalDate, zone: ZoneId, now: () -> Long, onReminders: () -> Unit, onDate: (LocalDate) -> Unit, onBack: () -> Unit,
) {
    var editing by rememberSaveable { mutableStateOf<Long?>(null) }
    MedicineScreen(
        medicines, answers, reminding, date, today, zone, Instant.ofEpochMilli(now()).atZone(zone).toLocalTime(),
        MedicineActions({ editing = it?.id ?: 0 }, { m, on, time, taken -> scope.launch { log.answerDose(m.id, on, time, taken) } }, onReminders), onDate, onBack,
    )
    val id = editing ?: return
    val stored = medicines.orEmpty().firstOrNull { it.id == id }
    // Read again after Android rebuilt the screen.
    if (id != 0L && stored == null) return
    val close = { editing = null }
    PageSheet(close) {
        MedicineForm(
            stored, now, close,
            onSave = {
                close()
                scope.launch {
                    log.saveMedicine(it)
                    if (stored != null && stored.archived != it.archived && it.archived && snackbar.undo("Moved to no longer taken")) log.saveMedicine(stored)
                }
            },
            onDelete = { close(); scope.launch { log.deleteMedicine(it.id) } },
        )
    }
}

/**
 * @param medicines null while they are being read
 * @param answers the two weeks up to [date]
 * @param reminding why no reminder can come, or null when they can
 */
@Composable
internal fun MedicineScreen(medicines: List<Medicine>?, answers: List<DoseAnswer>, reminding: String?, date: LocalDate, today: LocalDate, zone: ZoneId, now: LocalTime, actions: MedicineActions, onDate: (LocalDate) -> Unit, onBack: () -> Unit) {
    val palette = LocalPalette.current
    var picking by rememberSaveable { mutableStateOf<Long?>(null) }
    var late by rememberSaveable(date) { mutableStateOf(false) }
    val all = medicines.orEmpty()
    val doses = dosesOn(date, all, answers, zone)
    val planned = doses.filter { it.planned }
    val day = if (date == today) "today" else "on ${date.show("EEE d MMM")}"
    Screen(palette.surface) {
        ColourField(Field.trend, Field.trendInk) {
            PageBar("Medicine", Field.trendInk, onBack)
            if (all.isNotEmpty()) DayStepper(if (date == today) "Today" else date.show("EEE d MMM"), Field.trendInk, date < today, { onDate(date.minusDays(1)) }, { onDate(date.plusDays(1)) })
            Column(Modifier.padding(start = Gutter, end = Gutter, top = 12.dp, bottom = 24.dp)) {
                val answered = planned.count { it.taken != null }
                Text(
                    when {
                        medicines == null -> ""
                        all.isEmpty() -> "What do you take, and when?"
                        planned.isEmpty() -> "Nothing planned $day."
                        answered == planned.size -> "All answered $day."
                        else -> "$answered of ${planned.size} answered $day."
                    },
                    Modifier.semantics { heading() }, style = Type.headline,
                )
                if (medicines != null && all.isEmpty()) Text("Add it with its times. Your phone reminds you, and you say if you took it.", Modifier.padding(top = 10.dp), style = Type.lead)
                Pill("Add a medicine", Field.trendInk, Color.White, { actions.onEdit(null) }, Modifier.padding(top = 16.dp))
            }
        }
        Column(Modifier.padding(horizontal = Gutter)) {
            if (reminding != null && all.any { !it.archived && it.times.isNotEmpty() }) {
                Card(Field.effort, Field.ink, Modifier.padding(top = 20.dp)) {
                    Text(reminding, style = Type.strong)
                    Pill("Open reminders", Field.ink, Color.White, actions.onReminders, Modifier.padding(top = 12.dp))
                }
            }
            val listed = doses.filter { it.medicine.times.isNotEmpty() || !it.planned }
            if (listed.isNotEmpty()) SectionTitle("At these times", Modifier.padding(top = 28.dp, bottom = 4.dp))
            listed.forEachIndexed { i, dose ->
                if (i > 0) HorizontalDivider(color = palette.rule)
                DoseRow(dose) { actions.onAnswer(dose.medicine, date, dose.time, it) }
            }
            val needed = all.filter { !it.archived && it.times.isEmpty() && date >= dayOf(it.addedMs, zone) }
            if (needed.isNotEmpty()) {
                SectionTitle("When needed", Modifier.padding(top = 28.dp))
                needed.forEach { m ->
                    Text(listOfNotNull(m.name, m.dose).joinToString(", "), Modifier.padding(top = 14.dp), style = Type.strong)
                    Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp)) {
                        if (date == today) Pill("Taken now", palette.strong, palette.onStrong, { actions.onAnswer(m, date, now.withSecond(0).withNano(0), true) }, Modifier.semantics { contentDescription = "${m.name}, taken now" })
                        Pill(if (date == today) "Taken earlier" else "Add a time", palette.panel, palette.ink, { late = false; picking = m.id })
                    }
                }
                if (late) Text("That time is still to come. Pick an earlier one.", Modifier.padding(top = 8.dp))
            }
            val (gone, taking) = all.partition { it.archived }
            if (taking.isNotEmpty()) SectionTitle("Your medicines", Modifier.padding(top = 28.dp, bottom = 4.dp))
            taking.forEachIndexed { i, m ->
                if (i > 0) HorizontalDivider(color = palette.rule)
                MedicineRow(m, listOfNotNull(m.dose, scheduleText(m), answersText(m, answers))) { actions.onEdit(m) }
            }
            if (gone.isNotEmpty()) Text("No longer taken", Modifier.padding(top = 20.dp), style = Type.strong)
            gone.forEach { m -> MedicineRow(m, emptyList()) { actions.onEdit(m) } }
            Text(
                "Reminders also come at night. They never say which medicine it is. A phone can fail to remind you, for example when it is off or saving power, so don't rely on it alone for one you must not miss. " +
                    "This app keeps your list and says nothing about doses or about medicines taken together. Ask your doctor or pharmacist. The assistant never sees this page.",
                Modifier.padding(top = 24.dp), style = Type.small, color = palette.muted,
            )
        }
    }
    val asked = all.firstOrNull { it.id == picking }
    if (asked != null) PickTime("When did you take it?", "Use this time", now, { picking = null }) { time ->
        picking = null
        late = date == today && time > now
        if (!late) actions.onAnswer(asked, date, time, true)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DoseRow(dose: Dose, onAnswer: (Boolean?) -> Unit) {
    val palette = LocalPalette.current
    val name = listOfNotNull(dose.medicine.name, dose.medicine.dose).joinToString(", ")
    Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), Arrangement.spacedBy(12.dp)) {
        Text(dose.time.show(), Modifier.widthIn(min = 44.dp), style = Type.strong)
        Column(Modifier.weight(1f)) {
            Text(name, style = Type.strong)
            Text(when (dose.taken) { true -> "Taken"; false -> "Skipped"; null -> "Not answered" }, style = Type.small, color = palette.muted)
            FlowRow(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                // What was taken when needed can only be taken back.
                listOfNotNull(true to "Taken", (false to "Skipped").takeIf { dose.planned || dose.taken == false }).forEach { (value, word) ->
                    val on = dose.taken == value
                    // Tapped again, it is not answered any more.
                    Pill(word, if (on) Field.trend else palette.panel, if (on) Field.trendInk else palette.ink, { onAnswer(value.takeIf { !on }) }, Modifier.semantics { contentDescription = "$word, ${dose.medicine.name} at ${dose.time.show()}" }, selected = on)
                }
            }
        }
    }
}

@Composable
private fun MedicineRow(m: Medicine, notes: List<String>, onOpen: () -> Unit) {
    val palette = LocalPalette.current
    Surface(onOpen, Modifier.fillMaxWidth().heightIn(min = 48.dp), color = Color.Transparent, contentColor = palette.ink) {
        Row(Modifier.padding(vertical = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(m.name, style = Type.strong)
                notes.forEach { Text(it, style = Type.small, color = palette.muted) }
            }
            Text("Change", style = Type.strong, color = palette.muted)
        }
    }
}

/** @param medicine null for a new one */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MedicineForm(medicine: Medicine?, now: () -> Long, onClose: () -> Unit, onSave: (Medicine) -> Unit, onDelete: (Medicine) -> Unit) {
    val palette = LocalPalette.current
    var name by rememberSaveable { mutableStateOf(medicine?.name.orEmpty()) }
    var dose by rememberSaveable { mutableStateOf(medicine?.dose.orEmpty()) }
    var needed by rememberSaveable { mutableStateOf(medicine != null && medicine.times.isEmpty()) }
    var times by rememberSaveable { mutableStateOf(ArrayList(medicine?.times.orEmpty().distinct().sorted())) }
    var weekdays by rememberSaveable { mutableStateOf(ArrayList(medicine?.weekdays ?: DayOfWeek.entries)) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    val ready = name.isNotBlank() && (needed || (times.isNotEmpty() && weekdays.isNotEmpty()))
    val words = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences)
    Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(start = Gutter, end = Gutter, bottom = 24.dp)) {
        SheetTitle(if (medicine == null) "Add a medicine" else "Change this medicine", onClose)
        OutlinedTextField(name, { name = it.take(80) }, Modifier.fillMaxWidth().padding(top = 12.dp), label = { Text("Name") }, textStyle = Type.body, singleLine = true, keyboardOptions = words)
        OutlinedTextField(dose, { dose = it.take(80) }, Modifier.fillMaxWidth().padding(top = 8.dp), label = { Text("Dose, in your own words, if you like") }, textStyle = Type.body, singleLine = true, keyboardOptions = words)
        Row(Modifier.padding(top = 16.dp), Arrangement.spacedBy(8.dp)) {
            listOf(false to "At set times", true to "When needed").forEach { (value, label) ->
                val on = needed == value
                Pill(label, if (on) palette.strong else palette.panel, if (on) palette.onStrong else palette.ink, { needed = value }, selected = on)
            }
        }
        if (needed) {
            Text("It is never reminded of. You note it when you took it.", Modifier.padding(top = 10.dp), color = palette.muted)
        } else {
            Text("Times", Modifier.padding(top = 20.dp), style = Type.strong)
            times.forEach { t ->
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Text(t.show(), style = Type.number)
                    GlyphButton(Glyph.CLOSE, "Remove ${t.show()}", { times = ArrayList(times - t) }, palette.muted)
                }
            }
            Pill("Add a time", palette.panel, palette.ink, { picking = true }, Modifier.padding(top = 8.dp))
            Text("Days", Modifier.padding(top = 20.dp, bottom = 8.dp), style = Type.strong)
            WeekdayPills(weekdays.toSet()) { weekdays = ArrayList(it) }
        }
        WideButton(
            "Save",
            { onSave(Medicine(name.trim(), dose.trim().ifEmpty { null }, if (needed) emptyList() else times.sorted(), if (needed) DayOfWeek.entries.toSet() else weekdays.toSet(), medicine?.addedMs ?: now(), medicine?.archived ?: false, medicine?.id ?: 0)) },
            if (ready) palette.strong else palette.panel, if (ready) palette.onStrong else palette.muted, Modifier.padding(top = 20.dp), enabled = ready,
        )
        if (medicine != null) {
            NotedButton(if (medicine.archived) "I take it again" else "I no longer take it", if (medicine.archived) "It comes back to your list" else "No more reminders. Its earlier answers stay") { onSave(medicine.copy(archived = !medicine.archived)) }
            WideButton("Delete it with its answers", { asking = true }, Color.Transparent, palette.ink)
        }
    }
    if (picking) PickTime("When do you take it?", "Add this time", times.lastOrNull() ?: LocalTime.of(8, 0), { picking = false }) { t -> times = ArrayList((times + t).distinct().sorted()); picking = false }
    if (asking && medicine != null) Confirm("Delete \"${medicine.name}\"?", "Everything you answered about it goes too. That cannot be undone.", "Delete it", "Keep it", palette, { asking = false }) { asking = false; onDelete(medicine) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WeekdayPills(days: Set<DayOfWeek>, onDays: (Set<DayOfWeek>) -> Unit) {
    val palette = LocalPalette.current
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        DayOfWeek.entries.forEach { d ->
            val on = d in days
            Pill(d.getDisplayName(TextStyle.SHORT, Locale.ENGLISH), if (on) palette.strong else palette.panel, if (on) palette.onStrong else palette.ink, { onDays(if (on) days - d else days + d) }, selected = on)
        }
    }
}
