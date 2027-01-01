package com.openband.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.openband.app.model.DailyMetrics
import com.openband.app.model.Goal
import com.openband.app.model.GoalKind
import com.openband.app.model.Habit
import com.openband.app.model.HabitAnswer
import com.openband.app.model.RestPeriod
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/** Everything the person planned, as stored. */
internal data class Plans(val habits: List<Habit> = emptyList(), val answers: List<HabitAnswer> = emptyList(), val goals: List<Goal> = emptyList(), val rests: List<RestPeriod> = emptyList()) {
    /** The ones still asked about. */
    val active: List<Habit> get() = habits.filter { !it.archived }
    fun rest(date: LocalDate): RestPeriod? = rests.lastOrNull { date in it }
    fun answer(habit: Long?, date: LocalDate): Boolean? = answers.lastOrNull { it.habitId == habit && it.date == date }?.done
}

/** What a goal is counted from. A day that is absent was not measured. */
internal class DayFacts(val rows: Map<LocalDate, DailyMetrics>, val steps: Map<LocalDate, Int>, val workouts: Set<LocalDate>)

internal enum class DayMark(val word: String) {
    REACHED("reached"), MISSED("not reached"),
    /** Not measured, or not answered. It is not held against the person. */
    UNKNOWN("not known"),
    REST("resting"),
    /** Still to come, or today while it can still be reached. */
    OPEN("still open"),
}

internal fun weekStart(date: LocalDate): LocalDate = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

/** Monday to Sunday of the week of [today]. */
internal fun marks(goal: Goal, plans: Plans, facts: DayFacts, today: LocalDate): List<DayMark> = (0L..6L).map { weekStart(today).plusDays(it) }.map { date ->
    val row = facts.rows[date]
    val reached: Boolean? = when (goal.kind) {
        GoalKind.SLEEP_MIN -> row?.sleep?.asleepMs?.let { it >= goal.target * MINUTE }
        GoalKind.STRAIN -> row?.strain?.let { it >= goal.target }
        GoalKind.STEPS -> facts.steps[date]?.let { it >= goal.target }
        GoalKind.WORKOUT -> date in facts.workouts
        GoalKind.HABIT -> plans.answer(goal.habitId, date)
    }
    when {
        date > today -> if (plans.rest(date) != null) DayMark.REST else DayMark.OPEN
        reached == true -> DayMark.REACHED
        plans.rest(date) != null -> DayMark.REST
        // Last night is over, everything else can still happen today.
        date == today && !(goal.kind == GoalKind.SLEEP_MIN && reached == false) -> DayMark.OPEN
        reached == null -> DayMark.UNKNOWN
        // Too little of the day was recorded to say that it didn't happen.
        goal.kind in fromBand && (row == null || row.coverage < 0.5) -> DayMark.UNKNOWN
        else -> DayMark.MISSED
    }
}

private val fromBand = setOf(GoalKind.SLEEP_MIN, GoalKind.STRAIN, GoalKind.WORKOUT)

internal fun goalTitle(goal: Goal, habits: List<Habit>): String = when (goal.kind) {
    GoalKind.SLEEP_MIN -> "Sleep ${duration((goal.target * MINUTE).toLong())} or more"
    GoalKind.STRAIN -> "Strain ${decimal(goal.target)} or more"
    GoalKind.STEPS -> "${count(goal.target.toInt())} steps or more"
    GoalKind.WORKOUT -> "A workout"
    GoalKind.HABIT -> habits.find { it.id == goal.habitId }?.name ?: "A habit"
}

private fun days(n: Int) = "$n ${if (n == 1) "day" else "days"}"

internal fun goalNote(goal: Goal, marks: List<DayMark>, resting: Boolean): String {
    val reached = marks.count { it == DayMark.REACHED }
    return when {
        reached >= goal.daysPerWeek -> "Reached: ${days(reached)}, and you wanted ${goal.daysPerWeek}"
        resting -> "$reached of ${days(goal.daysPerWeek)}. Paused while you rest"
        else -> "$reached of ${days(goal.daysPerWeek)} this week"
    }
}

internal fun planTile(plans: Plans, facts: DayFacts, today: LocalDate, onOpen: () -> Unit): Tile {
    val left = plans.active.count { plans.answer(it.id, today) == null }
    val reached = plans.goals.count { g -> marks(g, plans, facts, today).count { it == DayMark.REACHED } >= g.daysPerWeek }
    val asks = when {
        plans.active.isEmpty() -> null
        left == 0 -> "All habits answered today"
        else -> "$left ${if (left == 1) "habit" else "habits"} to answer today"
    }
    return when {
        plans.rest(today) != null -> Tile(PLAN_TITLE, "Resting", "Goals are paused", onOpen)
        plans.goals.isNotEmpty() -> Tile(PLAN_TITLE, "$reached of ${plans.goals.size}", asks ?: "Goals reached this week", onOpen)
        asks != null -> Tile(PLAN_TITLE, "${plans.active.size - left} of ${plans.active.size}", asks, onOpen)
        else -> Tile(PLAN_TITLE, NONE, "Set your first one", onOpen)
    }
}

internal const val PLAN_TITLE = "Goals and habits"

/** Days in a row, up to yesterday, with at least half of the day recorded. Today is not over yet. */
internal fun streak(rows: List<DailyMetrics>, today: LocalDate): Int {
    val good = rows.filter { it.coverage >= 0.5 }.map { it.date }.toSet()
    return generateSequence(today.minusDays(1)) { it.minusDays(1) }.takeWhile { it in good }.count()
}

internal fun streakTile(rows: List<DailyMetrics>, today: LocalDate, onOpen: () -> Unit): Tile {
    val n = streak(rows, today)
    return Tile("Recorded in a row", if (n == 0) NONE else days(n), if (n == 0) "Starts with a day that is at least half recorded" else "At least half of each day, up to yesterday", onOpen)
}

/** What the page can ask for. Everything is stored at once. */
internal class PlanActions(
    val onGoal: (Goal?) -> Unit,
    val onHabit: (Habit?) -> Unit,
    /** null takes the answer back. */
    val onAnswer: (Habit, LocalDate, Boolean?) -> Unit,
    val onRest: (RestPeriod) -> Unit,
    val onDeleteRest: (RestPeriod) -> Unit,
)

@Composable
internal fun PlanScreen(plans: Plans, facts: DayFacts, today: LocalDate, actions: PlanActions, onBack: () -> Unit) {
    val palette = LocalPalette.current
    val rest = plans.rest(today)
    Screen(palette.surface) {
        ColourField(Field.heart) {
            PageBar(PLAN_TITLE, Field.ink, onBack)
            Column(Modifier.padding(start = Gutter, end = Gutter, top = 16.dp, bottom = 24.dp)) {
                val done = plans.goals.count { g -> marks(g, plans, facts, today).count { it == DayMark.REACHED } >= g.daysPerWeek }
                Text(
                    when {
                        rest != null -> "You are resting."
                        plans.goals.isEmpty() -> "What do you want to do more often?"
                        else -> "$done of ${plans.goals.size} ${if (plans.goals.size == 1) "goal" else "goals"} reached this week."
                    },
                    Modifier.semantics { heading() }, style = Type.headline,
                )
                Text(
                    when {
                        rest != null -> "Goals and the strain to aim for are paused. Recording goes on."
                        plans.goals.isEmpty() -> "Set a goal for a number of days a week, or keep an eye on a habit with yes or no."
                        else -> "The week runs from Monday to Sunday."
                    },
                    Modifier.padding(top = 10.dp), style = Type.lead,
                )
            }
        }
        Column(Modifier.padding(horizontal = Gutter)) {
            SectionTitle("Goals this week", Modifier.padding(top = 28.dp))
            plans.goals.forEachIndexed { i, goal ->
                if (i > 0) HorizontalDivider(color = palette.rule)
                GoalRow(goal, plans, marks(goal, plans, facts, today), rest != null) { actions.onGoal(goal) }
            }
            if (plans.goals.isEmpty()) Text("None yet.", Modifier.padding(top = 8.dp), color = palette.muted)
            else Text("A filled dot is a day you reached it, a ring one you didn't, a small dot one that wasn't measured or answered" + (if (plans.rests.any { r -> (0L..6L).any { weekStart(today).plusDays(it) in r } }) ", a dash a day of rest." else "."), Modifier.padding(top = 8.dp), style = Type.small, color = palette.muted)
            WideButton("Add a goal", { actions.onGoal(null) }, palette.panel, palette.ink, Modifier.padding(top = 12.dp))

            SectionTitle("Habits", Modifier.padding(top = 28.dp))
            plans.active.forEachIndexed { i, habit ->
                if (i > 0) HorizontalDivider(color = palette.rule)
                HabitRow(habit, plans, today, actions)
            }
            if (plans.active.isEmpty()) Text("Anything in your own words, such as \"No phone in bed\". The app asks yes or no each day.", Modifier.padding(top = 8.dp), color = palette.muted)
            WideButton("Add a habit", { actions.onHabit(null) }, palette.panel, palette.ink, Modifier.padding(top = 12.dp))
            val archived = plans.habits.filter { it.archived }
            if (archived.isNotEmpty()) {
                Text("No longer asked about", Modifier.padding(top = 20.dp), style = Type.strong)
                archived.forEach { h ->
                    Surface({ actions.onHabit(h) }, Modifier.fillMaxWidth().heightIn(min = 48.dp), color = Color.Transparent, contentColor = palette.ink) {
                        Row(Modifier.padding(vertical = 12.dp), Arrangement.SpaceBetween) { Text(h.name, Modifier.weight(1f)); Text("Change", style = Type.strong) }
                    }
                }
            }

            SectionTitle("Rest", Modifier.padding(top = 28.dp))
            RestPart(rest, plans.rests.filter { it != rest }, today, actions)
        }
    }
}

@Composable
private fun GoalRow(goal: Goal, plans: Plans, marks: List<DayMark>, resting: Boolean, onOpen: () -> Unit) {
    val palette = LocalPalette.current
    val names = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    Surface(onOpen, Modifier.fillMaxWidth(), color = Color.Transparent, contentColor = palette.ink) {
        Column(Modifier.padding(vertical = 14.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
                Text(goalTitle(goal, plans.habits), Modifier.weight(1f), style = Type.strong)
                Text("Change", style = Type.strong, color = palette.muted)
            }
            Text(goalNote(goal, marks, resting), style = Type.small, color = palette.muted)
            Row(Modifier.fillMaxWidth().padding(top = 10.dp).semantics { contentDescription = marks.mapIndexed { i, m -> "${names[i]} ${m.word}" }.joinToString() }) {
                marks.forEachIndexed { i, m ->
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Canvas(Modifier.size(20.dp)) { mark(m, Field.heart, palette.ink, palette.rule) }
                        Text(names[i].take(1), style = Type.small, color = palette.muted)
                    }
                }
            }
        }
    }
}

private fun DrawScope.mark(mark: DayMark, full: Color, ink: Color, rule: Color) {
    val r = size.minDimension / 2
    when (mark) {
        DayMark.REACHED -> drawCircle(full, r)
        DayMark.MISSED -> drawCircle(ink, r - 1.dp.toPx(), style = Stroke(1.5.dp.toPx()))
        DayMark.UNKNOWN -> drawCircle(ink, 2.5.dp.toPx())
        DayMark.REST -> drawLine(ink, Offset(r * 0.6f, r), Offset(r * 1.4f, r), 2.dp.toPx(), StrokeCap.Round)
        DayMark.OPEN -> drawCircle(rule, r)
    }
}

@Composable
private fun HabitRow(habit: Habit, plans: Plans, today: LocalDate, actions: PlanActions) {
    val palette = LocalPalette.current
    var open by rememberSaveable(habit.id) { mutableStateOf(false) }
    val answer = plans.answer(habit.id, today)
    Column(Modifier.padding(vertical = 14.dp)) {
        Text(habit.name, style = Type.strong)
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            listOf(true to "Yes", false to "No").forEach { (value, word) ->
                val on = answer == value
                // Tapped again, it is not answered any more.
                Pill(word, if (on) Field.heart else palette.panel, if (on) Field.ink else palette.ink, { actions.onAnswer(habit, today, value.takeIf { !on }) }, selected = on)
            }
            Text(if (answer == null) "Today?" else "Today", Modifier.weight(1f), style = Type.small, color = palette.muted)
            Pill(if (open) "Hide days" else "Days", Color.Transparent, palette.ink, { open = !open })
        }
        if (open) {
            HabitCalendar(habit, plans, today) { date -> actions.onAnswer(habit, date, when (plans.answer(habit.id, date)) { null -> true; true -> false; false -> null }) }
            Pill("Change or remove", palette.panel, palette.ink, { actions.onHabit(habit) }, Modifier.padding(top = 8.dp))
        }
    }
}

/** Five weeks. A tap goes from open to yes, to no, and back. */
@Composable
private fun HabitCalendar(habit: Habit, plans: Plans, today: LocalDate, onDay: (LocalDate) -> Unit) {
    val palette = LocalPalette.current
    val first = weekStart(today).minusWeeks(CALENDAR_WEEKS - 1)
    Column(Modifier.padding(top = 12.dp)) {
        Row { listOf("M", "T", "W", "T", "F", "S", "S").forEach { Text(it, Modifier.weight(1f), style = Type.small, color = palette.muted, textAlign = TextAlign.Center) } }
        (0L until CALENDAR_WEEKS).forEach { week ->
            Row {
                (0L..6L).map { first.plusWeeks(week).plusDays(it) }.forEach { date ->
                    val said = plans.answer(habit.id, date)
                    val word = when (said) { true -> "yes"; false -> "no"; null -> "not answered" }
                    Surface(
                        { onDay(date) }, Modifier.weight(1f).heightIn(min = 48.dp).semantics { contentDescription = "${date.show("EEE d MMM")}, $word" }, enabled = date <= today,
                        shape = RoundedCornerShape(16.dp), color = if (said == true) Field.heart else Color.Transparent, contentColor = if (said == true) Field.ink else if (date > today) palette.muted else palette.ink,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            // Not by colour alone: a no is crossed out.
                            if (said == false) Canvas(Modifier.size(26.dp)) { drawLine(palette.ink, Offset(0f, size.height), Offset(size.width, 0f), 2.dp.toPx(), StrokeCap.Round) }
                            Text(date.dayOfMonth.toString(), style = if (said == null) Type.small else Type.strong)
                        }
                    }
                }
            }
        }
        Text("Coral is yes, crossed out is no, plain is not answered. Tap a day to change it.", Modifier.padding(top = 6.dp), style = Type.small, color = palette.muted)
    }
}

internal const val CALENDAR_WEEKS = 5L

@Composable
private fun RestPart(rest: RestPeriod?, others: List<RestPeriod>, today: LocalDate, actions: PlanActions) {
    val palette = LocalPalette.current
    if (rest == null) {
        Text("Ill, injured or on holiday? Resting pauses your goals and the strain to aim for. Your band keeps recording.", Modifier.padding(top = 8.dp), color = palette.muted)
        WideButton("Start resting today", { actions.onRest(RestPeriod(today, null)) }, palette.panel, palette.ink, Modifier.padding(top = 12.dp))
    } else {
        Card(palette.panel, palette.ink, Modifier.padding(top = 12.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text("Since ${rest.from.show("EEE d MMM")}", Modifier.weight(1f), style = Type.card)
                GlyphButton(Glyph.MINUS, "Started a day earlier", { actions.onRest(rest.copy(from = rest.from.minusDays(1))) }, palette.ink)
                GlyphButton(Glyph.PLUS, "Started a day later", { actions.onRest(rest.copy(from = rest.from.plusDays(1))) }, palette.ink, enabled = rest.from < today)
            }
            ToggleRow("Keep these days out of what is usual for you", "Your scores are then worked out again without them. Useful when you were ill.", rest.leaveOutOfUsual) { actions.onRest(rest.copy(leaveOutOfUsual = it)) }
            Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp)) {
                Pill("Today is the last day", palette.strong, palette.onStrong, { actions.onRest(rest.copy(to = today)) })
                Pill("Remove", Color.Transparent, palette.ink, { actions.onDeleteRest(rest) })
            }
            if (rest.to != null) Text("Ends after today.", Modifier.padding(top = 8.dp), style = Type.small)
        }
    }
    others.asReversed().take(5).forEach { r ->
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("${r.from.show("d MMM")} to ${r.to?.show("d MMM") ?: "now"}", style = Type.strong)
                if (r.leaveOutOfUsual) Text("Not part of what is usual for you", style = Type.small, color = palette.muted)
            }
            GlyphButton(Glyph.CLOSE, "Remove the rest from ${r.from.show("d MMM")}", { actions.onDeleteRest(r) }, palette.muted)
        }
    }
}

@Composable
internal fun ToggleRow(title: String, note: String?, on: Boolean, onChange: (Boolean) -> Unit) {
    val palette = LocalPalette.current
    Row(Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange).padding(vertical = 12.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.strong)
            if (note != null) Text(note, style = Type.small, color = palette.muted)
        }
        Switch(on, null, colors = SwitchDefaults.colors(checkedTrackColor = palette.strong, checkedThumbColor = palette.onStrong, uncheckedTrackColor = palette.panel, uncheckedThumbColor = palette.muted, uncheckedBorderColor = palette.muted))
    }
}

private fun GoalKind.start(): Double = when (this) { GoalKind.SLEEP_MIN -> 450.0; GoalKind.STRAIN -> 10.0; GoalKind.STEPS -> 8000.0; else -> 1.0 }
private fun GoalKind.step(): Double = when (this) { GoalKind.SLEEP_MIN -> 15.0; GoalKind.STRAIN -> 1.0; GoalKind.STEPS -> 500.0; else -> 0.0 }
private fun GoalKind.range(): ClosedFloatingPointRange<Double> = when (this) { GoalKind.SLEEP_MIN -> 240.0..720.0; GoalKind.STRAIN -> 1.0..20.0; GoalKind.STEPS -> 500.0..50_000.0; else -> 1.0..1.0 }

/** @param goal null for a new one */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GoalSheet(goal: Goal?, habits: List<Habit>, hasSteps: Boolean, now: () -> Long, onClose: () -> Unit, onSave: (Goal) -> Unit, onDelete: (Goal) -> Unit) {
    val palette = LocalPalette.current
    var kind by rememberSaveable { mutableStateOf(goal?.kind ?: GoalKind.SLEEP_MIN) }
    var target by rememberSaveable { mutableDoubleStateOf(goal?.target ?: kind.start()) }
    var perWeek by rememberSaveable { mutableIntStateOf(goal?.daysPerWeek ?: 5) }
    var habit by rememberSaveable { mutableStateOf(goal?.habitId) }
    fun pick(k: GoalKind, h: Long? = null) { if (k != kind) target = k.start(); kind = k; habit = h }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(start = Gutter, end = Gutter, bottom = 24.dp)) {
        SheetTitle(if (goal == null) "Add a goal" else "Change this goal", onClose)
        FlowRow(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
            listOfNotNull(GoalKind.SLEEP_MIN to "Sleep", GoalKind.STRAIN to "Strain", (GoalKind.STEPS to "Steps").takeIf { hasSteps }, GoalKind.WORKOUT to "Workout").forEach { (k, name) ->
                val on = k == kind
                Pill(name, if (on) palette.strong else palette.panel, if (on) palette.onStrong else palette.ink, { pick(k) }, selected = on)
            }
            habits.filter { !it.archived || it.id == goal?.habitId }.forEach { h ->
                val on = kind == GoalKind.HABIT && habit == h.id
                Pill(h.name, if (on) palette.strong else palette.panel, if (on) palette.onStrong else palette.ink, { pick(GoalKind.HABIT, h.id) }, selected = on)
            }
        }
        val draft = Goal(kind, target, perWeek, goal?.addedMs ?: 0, habit, goal?.id ?: 0)
        if (kind.step() > 0) {
            Stepper(goalTitle(draft, habits), "Less", "More", target > kind.range().start, target < kind.range().endInclusive, { target -= kind.step() }, { target += kind.step() })
        }
        Stepper("On ${days(perWeek)} a week", "Fewer days", "More days", perWeek > 1, perWeek < 7, { perWeek-- }, { perWeek++ })
        WideButton("Save", { onSave(if (goal == null) draft.copy(addedMs = now()) else draft) }, palette.strong, palette.onStrong, Modifier.padding(top = 20.dp))
        if (goal != null) WideButton("Remove this goal", { onDelete(goal) }, Color.Transparent, palette.ink)
    }
}

@Composable
internal fun Stepper(label: String, less: String, more: String, canLess: Boolean, canMore: Boolean, onLess: () -> Unit, onMore: () -> Unit) {
    val palette = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(top = 16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = Type.card)
        GlyphButton(Glyph.MINUS, less, onLess, palette.ink, background = palette.panel, enabled = canLess)
        GlyphButton(Glyph.PLUS, more, onMore, palette.ink, background = palette.panel, enabled = canMore)
    }
}

/** @param habit null for a new one */
@Composable
internal fun HabitSheet(habit: Habit?, now: () -> Long, onClose: () -> Unit, onSave: (Habit) -> Unit, onDelete: (Habit) -> Unit) {
    val palette = LocalPalette.current
    var name by rememberSaveable { mutableStateOf(habit?.name.orEmpty()) }
    var asking by remember { mutableStateOf(false) }
    Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(start = Gutter, end = Gutter, bottom = 24.dp)) {
        SheetTitle(if (habit == null) "Add a habit" else "Change this habit", onClose)
        OutlinedTextField(name, { name = it.take(60) }, Modifier.fillMaxWidth().padding(top = 12.dp), label = { Text("What do you want to do?") }, textStyle = Type.body, singleLine = true)
        Text("Put it so that yes is a good day, such as \"Read before bed\" or \"No alcohol\".", Modifier.padding(top = 6.dp), style = Type.small, color = palette.muted)
        val ready = name.isNotBlank()
        WideButton("Save", { onSave(habit?.copy(name = name.trim()) ?: Habit(name.trim(), now())) }, if (ready) palette.strong else palette.panel, if (ready) palette.onStrong else palette.muted, Modifier.padding(top = 16.dp), enabled = ready)
        if (habit != null) {
            NotedButton(if (habit.archived) "Ask about it again" else "Stop asking", if (habit.archived) "It comes back to your habits" else "Its earlier answers stay") { onSave(habit.copy(archived = !habit.archived)) }
            WideButton("Delete it with its answers", { asking = true }, Color.Transparent, palette.ink)
        }
    }
    if (asking && habit != null) Confirm("Delete \"${habit.name}\"?", "All its answers go too, and any goal for it. That cannot be undone.", "Delete it", "Keep it", palette, { asking = false }) { asking = false; onDelete(habit) }
}
