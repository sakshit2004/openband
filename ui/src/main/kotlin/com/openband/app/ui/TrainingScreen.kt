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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.openband.app.model.PlanChoice
import com.openband.app.model.PlannedSession
import com.openband.app.model.Routine
import com.openband.app.model.RoutineExercise
import com.openband.app.model.StrengthSet
import com.openband.app.model.TrainingPlan
import com.openband.app.model.TrainingStore
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** What the page can ask for. Choices are stored at once. */
internal class TrainingActions(
    val onStart: (PlannedSession) -> Unit,
    val onStartRoutine: (Routine) -> Unit,
    /** null goes back to the plan. */
    val onChoose: (LocalDate, PlanChoice?) -> Unit,
    /** null for a new one. */
    val onRoutine: (Routine?) -> Unit,
    /** Opens the sheet for [START_RUNNING] or [STRENGTH_THREE], or for a plan of the person's own when null. */
    val onPlan: (String?) -> Unit,
    val onEnd: () -> Unit,
)

/** Which sheet is open. */
private enum class TrainingSheet { ROUTINE, OWN, RUN, STRENGTH }

@Composable
internal fun TrainingRoute(
    store: TrainingStore, data: TrainingData, unit: WeightUnit, known: List<String>, rests: Plans, workouts: Set<LocalDate>, recovery: Double?, running: Boolean,
    scope: CoroutineScope, today: LocalDate, now: () -> Long, onStart: (type: String, routine: Long?) -> Unit, onBack: () -> Unit,
) {
    var sheet by rememberSaveable { mutableStateOf<TrainingSheet?>(null) }
    var editing by rememberSaveable { mutableStateOf<Long?>(null) }
    TrainingScreen(
        data, unit, rests, workouts, recovery, running, today,
        TrainingActions(
            onStart = { s -> onStart(if (s.routineId != null) STRENGTH else s.type ?: activities.last(), s.routineId?.takeIf { id -> data.routines.any { it.id == id } }) },
            onStartRoutine = { onStart(STRENGTH, it.id) },
            onChoose = { date, choice -> scope.launch { store.choose(date, choice) } },
            onRoutine = { editing = it?.id; sheet = TrainingSheet.ROUTINE },
            onPlan = { sheet = when (it) { START_RUNNING -> TrainingSheet.RUN; STRENGTH_THREE -> TrainingSheet.STRENGTH; else -> TrainingSheet.OWN } },
            onEnd = { scope.launch { store.saveTrainingPlan(null) } },
        ),
        onBack,
    )
    val open = sheet ?: return
    val close = { sheet = null }
    PageSheet(close) {
        when (open) {
            TrainingSheet.ROUTINE -> {
                val stored = data.routines.firstOrNull { it.id == editing }
                RoutineForm(stored, known, unit, now, close, { close(); scope.launch { store.saveRoutine(it) } }) { close(); scope.launch { store.deleteRoutine(it.id) } }
            }
            TrainingSheet.OWN -> PlanForm(data.plan?.takeIf { today < it.start.plusWeeks(it.weeks.toLong()) }, data.routines, today, close) { close(); scope.launch { store.saveTrainingPlan(it) } }
            TrainingSheet.RUN, TrainingSheet.STRENGTH -> StarterForm(if (open == TrainingSheet.RUN) START_RUNNING else STRENGTH_THREE, today, close) { start, days ->
                close()
                scope.launch {
                    if (open == TrainingSheet.RUN) {
                        store.saveTrainingPlan(runningPlan(start, days))
                    } else {
                        // Started a second time, it uses the routines that are there, with the weights the person gave them.
                        val (a, b) = startingRoutines(now()).map { r -> data.routines.firstOrNull { it.name == r.name && !it.archived }?.id ?: store.saveRoutine(r) }
                        store.saveTrainingPlan(strengthPlan(start, days, a, b))
                    }
                }
            }
        }
    }
}

@Composable
internal fun TrainingScreen(data: TrainingData, unit: WeightUnit, rests: Plans, workouts: Set<LocalDate>, recovery: Double?, running: Boolean, today: LocalDate, actions: TrainingActions, onBack: () -> Unit) {
    val palette = LocalPalette.current
    val plan = data.plan
    val week = plan?.let { weekOf(it, today) }
    val over = plan != null && week == null && today > plan.start
    val resting = rests.rest(today) != null
    val sessions = plan?.sessionsOn(today).orEmpty()
    val choice = data.choices[today]
    val done = today in workouts
    var asking by remember { mutableStateOf(false) }
    Screen(palette.surface) {
        ColourField(Field.effort) {
            PageBar("Training", Field.ink, onBack)
            Column(Modifier.padding(start = Gutter, end = Gutter, top = 16.dp, bottom = 24.dp)) {
                Text(
                    when {
                        plan == null -> "Follow a plan, or save your own routines."
                        over -> "The ${plan.weeks} weeks of your plan are over."
                        week == null -> "Your plan starts on ${plan.start.show("EEE d MMM")}."
                        resting -> "Your plan is paused while you rest."
                        sessions.isEmpty() -> "Nothing planned today."
                        else -> "Today: ${sessions.joinToString { sessionName(it, data.routines) }}"
                    },
                    Modifier.semantics { heading() }, style = Type.headline,
                )
                Text(
                    when {
                        plan == null -> "You always decide on the day. The app never changes a plan by itself."
                        over -> plan.name
                        week == null -> "${plan.name}, ${plan.weeks} weeks"
                        else -> "${plan.name}, week $week of ${plan.weeks}"
                    },
                    Modifier.padding(top = 10.dp), style = Type.lead,
                )
                if (!resting) sessions.forEach { s ->
                    dayState(today, choice, false, workouts)?.let { Text(it, Modifier.padding(top = 14.dp), style = Type.strong) }
                    if (choice != PlanChoice.SKIPPED) {
                        sessionNote(s, data.routines, unit, choice)?.let { Text(it, Modifier.padding(top = 14.dp)) }
                        Pill(if (running) "See your workout" else "Start ${sessionName(s, data.routines)}", if (done) Color.Transparent else Field.ink, if (done) Field.ink else Color.White, { actions.onStart(s) }, Modifier.padding(top = 16.dp), border = if (done) Field.effortDeep else null)
                    }
                }
                if (!resting && !done && sessions.isNotEmpty()) ChoicePills(choice, Field.effortDeep, Field.ink, Modifier.padding(top = 8.dp)) { actions.onChoose(today, it) }
            }
        }
        Column(Modifier.padding(horizontal = Gutter)) {
            if (offersEasier(data, today, recovery, resting, workouts)) {
                Card(Field.heart, Field.ink, Modifier.padding(top = 20.dp)) {
                    Text("Your recovery is low today, ${whole(recovery)} of 100.", style = Type.card)
                    Text("An easier day is possible: about half the time, or one set less of each exercise. The plan stays as it is unless you choose that.", Modifier.padding(top = 4.dp))
                    Pill("Make today easier", Field.ink, Color.White, { actions.onChoose(today, PlanChoice.EASIER) }, Modifier.padding(top = 12.dp))
                }
            }
            if (plan != null && !over) PlanWeeks(plan, data, unit, rests, workouts, today, week ?: 1, actions)
            if (plan == null || over) {
                SectionTitle("Pick a plan", Modifier.padding(top = 28.dp))
                NotedButton(START_RUNNING, "8 weeks, 3 days a week. From one minute of running to 25") { actions.onPlan(START_RUNNING) }
                NotedButton(STRENGTH_THREE, "8 weeks. Two routines for the whole body take turns") { actions.onPlan(STRENGTH_THREE) }
                NotedButton("Your own plan", "Choose the days, and a routine or a workout for each") { actions.onPlan(null) }
            } else {
                if (picksOf(plan) != null) WideButton("Change this plan", { actions.onPlan(null) }, palette.panel, palette.ink, Modifier.padding(top = 16.dp))
                WideButton("End this plan", { asking = true }, Color.Transparent, palette.ink)
            }

            SectionTitle("Routines", Modifier.padding(top = 28.dp, bottom = 4.dp))
            val (gone, own) = data.routines.partition { it.archived }
            if (own.isEmpty()) Text("A list of exercises with sets, reps and weight. When you start one, it only waits for you to confirm each set.", Modifier.padding(top = 4.dp), color = palette.muted)
            own.forEachIndexed { i, r ->
                if (i > 0) HorizontalDivider(color = palette.rule)
                Column(Modifier.padding(vertical = 14.dp)) {
                    Text(r.name, style = Type.strong)
                    Text(r.exercises.joinToString("\n") { exerciseText(it, unit) }, style = Type.small, color = palette.muted)
                    Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp)) {
                        if (!running) Pill("Start", palette.strong, palette.onStrong, { actions.onStartRoutine(r) }, Modifier.semantics { contentDescription = "Start ${r.name}" })
                        Pill("Change", palette.panel, palette.ink, { actions.onRoutine(r) }, Modifier.semantics { contentDescription = "Change ${r.name}" })
                    }
                }
            }
            WideButton("Add a routine", { actions.onRoutine(null) }, palette.panel, palette.ink, Modifier.padding(top = 12.dp))
            if (gone.isNotEmpty()) Text("No longer used", Modifier.padding(top = 20.dp), style = Type.strong)
            gone.forEach { r ->
                Surface({ actions.onRoutine(r) }, Modifier.fillMaxWidth().heightIn(min = 48.dp), color = Color.Transparent, contentColor = palette.ink) {
                    Row(Modifier.padding(vertical = 12.dp), Arrangement.SpaceBetween) { Text(r.name, Modifier.weight(1f)); Text("Change", style = Type.strong) }
                }
            }
            Text("The plans are general and not made for you. If you have a health problem or pain, or haven't trained for a long time, ask a doctor first.", Modifier.padding(top = 24.dp), style = Type.small, color = palette.muted)
        }
    }
    if (asking) Confirm("End this plan?", "Its days and what you chose for them are removed. Your routines and workouts stay.", "End it", "Keep it", palette, { asking = false }) { asking = false; actions.onEnd() }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChoicePills(choice: PlanChoice?, panel: Color, ink: Color, modifier: Modifier = Modifier, onChoose: (PlanChoice?) -> Unit) =
    FlowRow(modifier, Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
        listOf(PlanChoice.EASIER to "Easier day", PlanChoice.SKIPPED to "Skip it").forEach { (c, word) ->
            val on = choice == c
            // Tapped again, the plan counts as it was.
            Pill(word, if (on) panel else Color.Transparent, ink, { onChoose(c.takeIf { !on }) }, selected = on, border = panel)
        }
    }

/** One week of the plan at a time. */
@Composable
private fun PlanWeeks(plan: TrainingPlan, data: TrainingData, unit: WeightUnit, rests: Plans, workouts: Set<LocalDate>, today: LocalDate, now: Int, actions: TrainingActions) {
    val palette = LocalPalette.current
    var week by rememberSaveable(plan.start, now) { mutableIntStateOf(now) }
    var open by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    val shown = week.coerceIn(1, plan.weeks)
    Row(Modifier.fillMaxWidth().padding(top = 20.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        GlyphButton(Glyph.BACK, "Week before", { week = shown - 1 }, palette.ink, enabled = shown > 1)
        Text(if (shown == now && today >= plan.start) "This week" else "Week $shown of ${plan.weeks}", Modifier.semantics { heading() }, style = Type.section)
        GlyphButton(Glyph.FORWARD, "Week after", { week = shown + 1 }, palette.ink, enabled = shown < plan.weeks)
    }
    val days = (0L..6L).map { plan.start.plusDays((shown - 1) * 7 + it) }.filter { plan.sessionsOn(it).isNotEmpty() }
    if (days.isEmpty()) Text("Nothing planned in this week.", Modifier.padding(top = 8.dp), color = palette.muted)
    days.forEachIndexed { i, date ->
        if (i > 0) HorizontalDivider(color = palette.rule)
        val choice = data.choices[date]
        val state = dayState(date, choice, rests.rest(date) != null, workouts)
        Column {
            Surface({ open = date.takeIf { open != date } }, Modifier.fillMaxWidth(), color = Color.Transparent, contentColor = palette.ink) {
                Row(Modifier.padding(vertical = 14.dp), Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.widthIn(min = 52.dp)) {
                        Text(if (date == today) "Today" else date.show("EEE"), style = Type.strong)
                        Text(date.show("d MMM"), style = Type.small, color = palette.muted)
                    }
                    Column(Modifier.weight(1f)) {
                        plan.sessionsOn(date).forEach { s ->
                            Text(sessionName(s, data.routines), style = Type.strong)
                            if (choice != PlanChoice.SKIPPED) sessionNote(s, data.routines, unit, choice)?.let { Text(it, style = Type.small, color = palette.muted) }
                        }
                        if (state != null) Text(state, Modifier.padding(top = 2.dp), style = Type.strong)
                    }
                }
            }
            // Today's are at the top of the page.
            if (open == date && date != today) ChoicePills(choice, palette.panel, palette.ink, Modifier.padding(bottom = 14.dp)) { actions.onChoose(date, it) }
        }
    }
    if (days.any { it != today }) Text("Tap a day to make it easier or to skip it." + if (days.any { rests.rest(it) != null }) " Paused days are not moved to a later week." else "", Modifier.padding(top = 6.dp), style = Type.small, color = palette.muted)
}

private fun DayOfWeek.name() = getDisplayName(TextStyle.FULL, Locale.ENGLISH)

/** The Mondays a plan can start on. Next week first, unless today is one. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StartPills(today: LocalDate, start: LocalDate, onStart: (LocalDate) -> Unit) {
    val palette = LocalPalette.current
    Text("Week 1 starts on", Modifier.padding(top = 20.dp, bottom = 8.dp), style = Type.strong)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(weekStart(today), weekStart(today).plusWeeks(1)).forEach { d ->
            val on = d == start
            Pill(d.show("EEE d MMM"), if (on) palette.strong else palette.panel, if (on) palette.onStrong else palette.ink, { onStart(d) }, selected = on)
        }
    }
}

private fun firstStart(today: LocalDate) = weekStart(today).let { if (it == today) it else it.plusWeeks(1) }

@Composable
internal fun StarterForm(name: String, today: LocalDate, onClose: () -> Unit, onStart: (LocalDate, Set<DayOfWeek>) -> Unit) {
    val palette = LocalPalette.current
    var start by rememberSaveable { mutableStateOf(firstStart(today)) }
    var days by rememberSaveable { mutableStateOf(arrayListOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY)) }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(start = Gutter, end = Gutter, bottom = 24.dp)) {
        SheetTitle(name, onClose)
        Text(
            if (name == START_RUNNING) "Each time you walk for 5 minutes, then run and walk in turns. The runs get longer every week, until week 8 is 25 minutes in one go. If a week was hard, do it again: end the plan and start it later, or skip days."
            else "Two routines take turns: squat, bench press and row, then deadlift, overhead press and lat pulldown. Pick weights that leave you two or three reps in reserve, and add a little when all sets feel easy. You can change the routines.",
            Modifier.padding(top = 8.dp), color = palette.muted,
        )
        Text("Three days, best with one in between", Modifier.padding(top = 20.dp, bottom = 8.dp), style = Type.strong)
        WeekdayPills(days.toSet()) { days = ArrayList(it) }
        StartPills(today, start) { start = it }
        val ready = days.size == 3
        WideButton("Start this plan", { onStart(start, days.toSet()) }, if (ready) palette.strong else palette.panel, if (ready) palette.onStrong else palette.muted, Modifier.padding(top = 20.dp), enabled = ready)
        if (!ready) Text("Pick three days.", Modifier.padding(top = 6.dp), style = Type.small, color = palette.muted)
    }
}

/** @param plan the one to change, or null for a new one */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlanForm(plan: TrainingPlan?, routines: List<Routine>, today: LocalDate, onClose: () -> Unit, onSave: (TrainingPlan) -> Unit) {
    val palette = LocalPalette.current
    var name by rememberSaveable { mutableStateOf(plan?.name ?: "My plan") }
    var weeks by rememberSaveable { mutableIntStateOf(plan?.weeks ?: 8) }
    var start by rememberSaveable { mutableStateOf(plan?.start ?: firstStart(today)) }
    var picks by rememberSaveable { mutableStateOf(HashMap(plan?.let(::picksOf).orEmpty())) }
    var open by rememberSaveable { mutableStateOf<DayOfWeek?>(null) }
    fun set(day: DayOfWeek, pick: DayPick?) { picks = HashMap(picks).apply { if (pick == null) remove(day) else put(day, pick) } }
    fun word(p: DayPick?) = if (p == null) "Nothing" else p.routineId?.let { id -> routines.firstOrNull { it.id == id }?.name ?: "A deleted routine" } ?: listOfNotNull(p.type, p.minutes?.let { "$it min" }).joinToString()
    Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(start = Gutter, end = Gutter, bottom = 24.dp)) {
        SheetTitle(if (plan == null) "Your own plan" else "Change this plan", onClose)
        OutlinedTextField(name, { name = it.take(60) }, Modifier.fillMaxWidth().padding(top = 12.dp), label = { Text("Name") }, textStyle = Type.body, singleLine = true)
        Stepper(if (weeks == 1) "For 1 week" else "For $weeks weeks", "Fewer weeks", "More weeks", weeks > 1, weeks < 26, { weeks-- }, { weeks++ })
        if (plan == null) StartPills(today, start) { start = it }
        Text("The same every week", Modifier.padding(top = 20.dp), style = Type.strong)
        DayOfWeek.entries.forEach { day ->
            val pick = picks[day]
            Surface({ open = day.takeIf { open != day } }, Modifier.fillMaxWidth(), color = Color.Transparent, contentColor = palette.ink) {
                Row(Modifier.heightIn(min = 52.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Text(day.name(), Modifier.weight(1f))
                    Text(word(pick), style = if (pick == null) Type.body else Type.strong, color = if (pick == null) palette.muted else palette.ink)
                }
            }
            if (open == day) {
                FlowRow(Modifier.padding(bottom = 12.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                    val used = routines.filter { !it.archived || it.id == pick?.routineId }
                    (listOf(null) + used.map { DayPick(it.id) } + activities.map { DayPick(type = it) }).forEach { p ->
                        val on = p?.routineId == pick?.routineId && p?.type == pick?.type
                        Pill(word(p), if (on) Field.effort else palette.panel, if (on) Field.ink else palette.ink, { set(day, p) }, selected = on)
                    }
                }
                if (pick?.type != null) Stepper(
                    pick.minutes?.let { "$it min" } ?: "No set time", "Shorter", "Longer", pick.minutes != null, (pick.minutes ?: 0) < 300,
                    { set(day, pick.copy(minutes = pick.minutes?.minus(5)?.takeIf { it > 0 })) }, { set(day, pick.copy(minutes = pick.minutes?.plus(5) ?: 30)) },
                )
            }
            HorizontalDivider(color = palette.rule)
        }
        if (plan != null) Text("Days you skipped or made easier go back to the plan.", Modifier.padding(top = 12.dp), style = Type.small, color = palette.muted)
        val ready = name.isNotBlank() && picks.isNotEmpty()
        WideButton("Save", { onSave(ownPlan(name.trim(), start, weeks, picks)) }, if (ready) palette.strong else palette.panel, if (ready) palette.onStrong else palette.muted, Modifier.padding(top = 20.dp), enabled = ready)
    }
}

/** An exercise while it is typed. @param exactKg the stored weight, kept exactly unless the text changes */
private data class ExerciseDraft(val name: String = "", val sets: Int = 3, val reps: Int = 8, val weight: String = "", val exactKg: Double? = null) : java.io.Serializable

/** @param routine null for a new one  @param known exercises the person has logged, most recent first */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RoutineForm(routine: Routine?, known: List<String>, unit: WeightUnit, now: () -> Long, onClose: () -> Unit, onSave: (Routine) -> Unit, onDelete: (Routine) -> Unit) {
    val palette = LocalPalette.current
    fun shown(kg: Double?) = kg?.let { plain(it / unit.kg) }.orEmpty()
    var name by rememberSaveable { mutableStateOf(routine?.name.orEmpty()) }
    var rows by rememberSaveable { mutableStateOf(ArrayList(routine?.exercises?.map { ExerciseDraft(it.name, it.sets, it.reps, shown(it.weightKg), it.weightKg) } ?: emptyList())) }
    var asking by remember { mutableStateOf(false) }
    fun set(i: Int, row: ExerciseDraft?) { rows = ArrayList(rows).apply { if (row == null) removeAt(i) else set(i, row) } }
    fun kg(row: ExerciseDraft): Result<Double?> = if (row.exactKg != null && row.weight == shown(row.exactKg)) Result.success(row.exactKg) else readWeight(row.weight, unit)
    val ready = name.isNotBlank() && rows.isNotEmpty() && rows.all { it.name.isNotBlank() && kg(it).isSuccess }
    val words = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences)
    Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(start = Gutter, end = Gutter, bottom = 24.dp)) {
        SheetTitle(if (routine == null) "Add a routine" else "Change this routine", onClose)
        OutlinedTextField(name, { name = it.take(60) }, Modifier.fillMaxWidth().padding(top = 12.dp), label = { Text("Name, such as Legs") }, textStyle = Type.body, singleLine = true, keyboardOptions = words)
        rows.forEachIndexed { i, row ->
            val called = row.name.ifBlank { "exercise ${i + 1}" }
            Card(palette.panel, palette.ink, Modifier.padding(top = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(row.name, { set(i, row.copy(name = it.take(60))) }, Modifier.weight(1f), label = { Text("Exercise") }, textStyle = Type.body, singleLine = true, keyboardOptions = words)
                    GlyphButton(Glyph.CLOSE, "Remove $called", { set(i, null) }, palette.muted)
                }
                Count("${row.sets} ${if (row.sets == 1) "set" else "sets"}", "sets of $called", row.sets, 1..20) { set(i, row.copy(sets = it)) }
                Count("${row.reps} ${if (row.reps == 1) "rep" else "reps"}", "reps of $called", row.reps, 1..100) { set(i, row.copy(reps = it)) }
                val wrong = kg(row).isFailure
                OutlinedTextField(
                    row.weight, { set(i, row.copy(weight = it)) }, Modifier.fillMaxWidth().padding(top = 8.dp), label = { Text("Weight in ${unit.word}") }, textStyle = Type.body, singleLine = true, isError = wrong,
                    supportingText = { Text(if (wrong) "Check this number" else "Empty for body weight, or to decide on the day") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
            }
        }
        Text(if (rows.isEmpty()) "Pick the exercises" else "Add another", Modifier.padding(top = 20.dp, bottom = 8.dp), style = Type.strong)
        val offered = (known + common).distinctBy { it.trim().lowercase(Locale.ROOT) }.filter { o -> rows.none { sameExercise(it.name, o) } }.take(8)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            offered.forEach { o -> Pill(o, palette.panel, palette.ink, { rows = ArrayList(rows + ExerciseDraft(o)) }) }
            Pill("Another one", palette.panel, palette.ink, { rows = ArrayList(rows + ExerciseDraft()) })
        }
        WideButton(
            "Save",
            { onSave(Routine(name.trim(), rows.map { RoutineExercise(it.name.trim(), it.sets, it.reps, kg(it).getOrNull()) }, routine?.addedMs ?: now(), routine?.archived ?: false, routine?.id ?: 0)) },
            if (ready) palette.strong else palette.panel, if (ready) palette.onStrong else palette.muted, Modifier.padding(top = 20.dp), enabled = ready,
        )
        if (routine != null) {
            NotedButton(if (routine.archived) "Use it again" else "Stop using it", if (routine.archived) "It comes back to your routines" else "It leaves the list. Plans and past workouts keep it") { onSave(routine.copy(archived = !routine.archived)) }
            WideButton("Delete this routine", { asking = true }, Color.Transparent, palette.ink)
        }
    }
    if (asking && routine != null) Confirm("Delete \"${routine.name}\"?", "Days of your plan that use it then have no exercises. Sets you already logged stay. That cannot be undone.", "Delete it", "Keep it", palette, { asking = false }) { asking = false; onDelete(routine) }
}

@Composable
private fun Count(label: String, of: String, value: Int, range: IntRange, onChange: (Int) -> Unit) =
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = Type.strong)
        GlyphButton(Glyph.MINUS, "Fewer $of", { onChange(value - 1) }, LocalPalette.current.ink, enabled = value > range.first)
        GlyphButton(Glyph.PLUS, "More $of", { onChange(value + 1) }, LocalPalette.current.ink, enabled = value < range.last)
    }

/**
 * What the routine still has in store for a running workout. Nothing counts until the person confirms it.
 *
 * @param mine the sets this workout already has
 * @param onDone saves the set as planned
 * @param onOther opens the form, for other numbers or when the routine has no weight
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RoutineSets(routine: Routine, easier: Boolean, mine: List<StrengthSet>, unit: WeightUnit, onDone: (RoutineExercise) -> Unit, onOther: (RoutineExercise) -> Unit, modifier: Modifier = Modifier) {
    val shown = if (easier) easier(routine) else routine
    Column(modifier) {
        Text(routine.name, Modifier.semantics { heading() }, style = Type.card)
        if (easier) Text("Easier day: one set less of each")
        shown.exercises.forEachIndexed { i, e ->
            if (i > 0) HorizontalDivider(color = Field.effortDeep)
            val done = doneOf(e, mine)
            Column(Modifier.padding(vertical = 12.dp)) {
                Text(e.name, style = Type.strong)
                Text("$done of ${e.sets} sets done. " + (e.weightKg?.let { "${plain(it / unit.kg)} ${unit.word} x ${e.reps}" } ?: "${e.reps} reps, weight up to you"))
                if (done < e.sets) FlowRow(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                    if (e.weightKg != null) Pill("Set done", Field.ink, Color.White, { onDone(e) }, Modifier.semantics { contentDescription = "${e.name}, set done" })
                    Pill(if (e.weightKg != null) "It was different" else "Log a set", Field.effortDeep, Field.ink, { onOther(e) }, Modifier.semantics { contentDescription = "${e.name}, ${if (e.weightKg != null) "it was different" else "log a set"}" })
                }
            }
        }
    }
}
