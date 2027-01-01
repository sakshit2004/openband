package com.openband.app.ai

import com.openband.app.model.DailyMetrics
import com.openband.app.model.Draft
import com.openband.app.model.FoodEntry
import com.openband.app.model.FoodNumbers
import com.openband.app.model.JournalKind
import com.openband.app.model.MetricsEngine
import com.openband.app.model.NumbersFrom
import com.openband.app.model.SampleStore
import com.openband.app.model.StressInput
import com.openband.app.model.StressPoint
import com.openband.app.model.Workout
import com.openband.app.model.sumOf
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first

/**
 * Finds what the band measured at the times the person talks about, and what it measured that they didn't mention.
 * Someone who tells about a whole day gets the two laid side by side.
 */
internal class Moments(private val store: SampleStore, private val engine: MetricsEngine?, private val clock: Clock, private val history: History) {
    /** Something the person said. [timed] is false when the time is only when they said it, and [complete] when its amount is still open. */
    class Told(val draft: Draft, val timed: Boolean, val complete: Boolean = true)

    suspend fun of(told: List<Told>): List<Fact> =
        told.groupBy { dateOf(it.draft) }.entries.sortedByDescending { it.key }.take(MAX_DAYS).flatMap { (date, list) -> day(date, list) }.distinctBy { it.text }

    private fun dateOf(d: Draft) = when (d) {
        is Draft.Journal -> history.wakingDay(d.entry.timeMs)
        is Draft.Exercise -> clock.date(d.workout.startMs)
        is Draft.Sleep -> d.correction.date
        is Draft.Measured -> history.wakingDay(d.measurement.timeMs)
        is Draft.HabitDone -> d.answer.date
        is Draft.Food -> history.wakingDay(d.entry.timeMs)
        is Draft.Change -> clock.today
    }

    private suspend fun day(date: LocalDate, told: List<Told>): List<Fact> {
        val from = clock.ms(date, LocalTime.MIN)
        val to = minOf(clock.ms(date.plusDays(1), LocalTime.MIN), clock.nowMs + 1)
        val samples = store.samples(from, to)
        val days = store.daily(date.minusDays(60), date.plusDays(1)).first()
        val day = days.find { it.date == date }
        val workouts = store.workouts(from, to).first()
        val stress = engine?.stressTimeline(StressInput(samples, days.filter { it.date < date && !history.leftOut(it.date) }, day, workouts, days.find { it.date > date })).orEmpty().filter { it.level != null }
        val name = if (date == clock.today) "today" else if (date == clock.today.minusDays(1)) "yesterday" else "on ${date.format(DATE)}"

        // One value a minute, so that a stretch with more readings doesn't count for more.
        val minutes = samples.groupBy { it.timeMs / 60_000 }.mapValues { (_, l) -> l.map { it.bpm }.average() }
        val asleepUntil = day?.sleep?.endMs ?: from
        val awake = minutes.filterKeys { m -> val t = m * 60_000; t >= asleepUntil && workouts.none { t in it.startMs - 600_000..it.endMs + 1_800_000 } }.values.toList()
        val middle = if (awake.size >= MIN_AWAKE) Stats.median(awake) else null

        val out = mutableListOf<Fact>()
        for (t in told) when (val d = t.draft) {
            is Draft.Exercise -> out += workout(d, workouts, minutes, middle, name)
            is Draft.Sleep, is Draft.Measured, is Draft.HabitDone, is Draft.Food, is Draft.Change -> Unit
            is Draft.Journal -> if (t.timed && middle != null) out += listOfNotNull(around(d, minutes, middle, stress, workouts, name, everything = told.size < WHOLE_DAY))
        }
        val feels = told.any { it.draft is Draft.Journal && it.draft.entry.kind in FEELINGS }
        if (stress.size >= MIN_STRESS && (feels || told.size >= WHOLE_DAY)) out += wholeDay(stress, name, date)
        if (told.size >= WHOLE_DAY) out += notMentioned(told, stress, workouts, minutes, asleepUntil, middle, name, date) + scores(date)
        // Last night and today are in every reply anyway.
        else if (date != clock.today) out += scores(date)
        else if (told.any { it.draft is Draft.Sleep }) out += scores(date).filter { Series.STRAIN.id !in it.seriesIds }
        return out
    }

    /**
     * Last night and today so far, for every reply. A new user has nothing to compare with yet, but what was measured
     * can still be set beside what they say.
     */
    suspend fun soFar(foods: List<FoodEntry>, waterMl: Double?, steps: Int?): List<Fact> {
        val date = clock.today
        val from = clock.ms(date, LocalTime.MIN)
        val samples = store.samples(from, clock.nowMs + 1)
        val days = store.daily(date.minusDays(60), date.plusDays(1)).first()
        val day = days.find { it.date == date }
        val workouts = store.workouts(from, clock.nowMs + 1).first()
        val out = mutableListOf<Fact>()
        fun add(id: String, text: String, measured: Boolean = true) { out += Fact("now.$id", text, Fact.Shape.SENTENCE, measured = measured) }
        val night = day?.sleep
        if (night == null) add("sleep", "The band has no night that ended today.", false)
        else add("sleep", "Last night the band saw sleep from ${clock.show(night.startMs)} to ${clock.show(night.endMs)}.")
        val f = FactBuilder(history)
        for (s in listOf(Series.SLEEP, Series.RECOVERY, Series.RESTING_HR, Series.HRV)) {
            val text = f.change(s, date, maxAge = 0)?.fact?.text ?: history.raw(s, date)?.let { "${s.article} ${s.label} of ${s.format(it)} last night, with too few nights before it to say what is usual" } ?: continue
            add(s.id, text.replaceFirstChar(Char::uppercaseChar) + ".")
        }
        day?.strain?.let { add("strain", "Strain so far today is ${one(it)} out of 21.") }
        val awake = samples.filter { it.timeMs >= (night?.endMs ?: from) }.groupBy { it.timeMs / 60_000 }.mapValues { (_, l) -> l.map { it.bpm }.average() }
        if (awake.size >= MIN_AWAKE) add("heart", "The middle value of the heart rate while awake today is ${Stats.median(awake.values.toList()).roundToInt()} bpm.")
        awake.filterKeys { it * 60_000 > clock.nowMs - 20 * 60_000 }.values.takeIf { it.size >= 5 }?.let { add("heart.last", "In the last 20 min it averaged ${it.average().roundToInt()} bpm.") }
        for (w in workouts.sortedByDescending { it.strain }.take(3)) add("workout.${w.startMs}", "The band saw exercise today from ${clock.show(w.startMs)} to ${clock.show(w.endMs)}, with an average heart rate of ${w.avgBpm} bpm and a strain of ${one(w.strain)}.")
        val stress = engine?.stressTimeline(StressInput(samples, days.filter { it.date < date && !history.leftOut(it.date) }, day, workouts, null)).orEmpty().filter { it.level != null }
        if (stress.size >= MIN_STRESS) out += wholeDay(stress, "today", date).copy(id = "now.stress")
        steps?.let { add("steps", "The phone counted $it steps so far today.") }
        history.entries.filter { history.wakingDay(it.timeMs) == history.wakingDay(clock.nowMs) && it.kind != JournalKind.MEAL }.takeLast(8).takeIf { it.isNotEmpty() }?.let { l ->
            add("journal", "Logged today: ${l.joinToString("; ") { e -> "${clock.show(e.timeMs)} ${Series.of(e.kind)?.let { "${it.label} ${it.format(e.value)}" } ?: e.kind.name.lowercase()}${e.note?.let { " (${it.take(60)})" }.orEmpty()}" }}.")
        }
        foodLine(foods)?.let { add("food", it) }
        waterMl?.let { add("water", "Water logged today: ${Series.WATER.format(it)}.") }
        return out
    }

    private fun foodLine(foods: List<FoodEntry>): String? {
        if (foods.isEmpty()) return null
        val kcal = foods.sumOf(FoodNumbers::kcal); val protein = foods.sumOf(FoodNumbers::proteinG)
        val sums = listOfNotNull(kcal.sum?.let { "${it.roundToInt()} kcal" }, protein.sum?.let { "${it.roundToInt()} g protein" })
        return "Food logged today: ${foods.takeLast(8).joinToString("; ") { "${clock.show(it.timeMs)} ${it.what.take(60)}" }}." + (if (sums.isEmpty()) "" else
            " Together ${if (kcal.missing > 0) "at least " else ""}${sums.joinToString(" and ")}${if (foods.any { it.numbers?.from == NumbersFrom.ESTIMATE }) ", estimated" else ""}.")
    }

    private fun around(d: Draft.Journal, minutes: Map<Long, Double>, middle: Double, stress: List<StressPoint>, workouts: List<Workout>, name: String, everything: Boolean): Fact? {
        val start = d.entry.timeMs; val end = start + WINDOW_MS
        if (workouts.any { it.startMs < end && it.endMs > start }) return null
        val then = (start / 60_000 until end / 60_000).mapNotNull(minutes::get)
        if (then.size < MIN_MINUTES) return null
        val mean = then.average().roundToInt(); val usual = middle.roundToInt(); val diff = mean - usual
        // The heart beats a little faster after most meals and drinks, so only a clear change is worth a word.
        // Someone who mentions only one or two things still likes to hear what happened then.
        if (!everything && d.entry.kind in INTAKE && abs(diff) < CLEAR_BPM) return null
        val level = stress.filter { it.startMs < end && it.endMs > start }.mapNotNull { it.level }.takeIf { it.isNotEmpty() }?.average()
        return Fact("moment.${d.entry.kind}.$start", "They said \"${d.entry.note.orEmpty().take(80)}\". In the 45 min from ${clock.show(start)} $name the heart rate averaged $mean bpm, " +
            (if (abs(diff) < CLOSE_BPM) "close to the middle value of $usual bpm while awake that day" else "${abs(diff)} bpm ${if (diff > 0) "above" else "below"} your middle waking heart rate of $usual bpm that day") +
            (level?.let { ", and measured stress was ${one(it)} out of 3" } ?: "") + ".", Fact.Shape.SENTENCE)
    }

    private fun workout(d: Draft.Exercise, workouts: List<Workout>, minutes: Map<Long, Double>, middle: Double?, name: String): List<Fact> {
        val w = d.workout; val end = w.endMs ?: return emptyList()
        val label = (w.type ?: "Workout").lowercase()
        val said = "They said the $label $name was from ${clock.show(w.startMs)} to ${clock.show(end)}."
        val id = "moment.workout.${w.startMs}"
        workouts.filter { it.startMs < end && it.endMs > w.startMs }.maxByOrNull { minOf(it.endMs, end) - maxOf(it.startMs, w.startMs) }?.let {
            return listOf(Fact(id, "$said The band saw exercise from ${clock.show(it.startMs)} to ${clock.show(it.endMs)}, with an average heart rate of ${it.avgBpm} bpm, a highest of ${it.maxBpm} bpm and a strain of ${one(it.strain)}.", Fact.Shape.SENTENCE))
        }
        val then = (w.startMs / 60_000 until end / 60_000).mapNotNull(minutes::get)
        if (then.size < MIN_MINUTES || middle == null) return listOf(Fact(id, "$said The band recorded too little then to say how hard it was.", Fact.Shape.SENTENCE, measured = false))
        return listOf(Fact(id, "$said The band saw no clear exercise then: the heart rate averaged ${then.average().roundToInt()} bpm, against a middle value of ${middle.roundToInt()} bpm while awake that day.", Fact.Shape.SENTENCE))
    }

    private fun wholeDay(stress: List<StressPoint>, name: String, date: LocalDate): Fact {
        val top = stress.maxBy { it.level!! }; val calm = stress.minBy { it.level!! }
        return Fact("moment.stress.$date", "Measured stress $name averaged ${one(stress.map { it.level!! }.average())} out of 3. It was highest around ${clock.show(top.startMs)}, at ${one(top.level!!)}, and lowest around ${clock.show(calm.startMs)}, at ${one(calm.level!!)}.", Fact.Shape.SENTENCE)
    }

    private fun notMentioned(told: List<Told>, stress: List<StressPoint>, workouts: List<Workout>, minutes: Map<Long, Double>, asleepUntil: Long, middle: Double?, name: String, date: LocalDate): List<Fact> {
        val times = told.filter { it.timed }.mapNotNull { t -> when (val d = t.draft) {
            is Draft.Journal -> if (d.entry.kind in INTAKE) null else d.entry.timeMs..d.entry.timeMs + WINDOW_MS
            is Draft.Exercise -> d.workout.startMs..(d.workout.endMs ?: d.workout.startMs)
            is Draft.Sleep, is Draft.Measured, is Draft.HabitDone, is Draft.Food, is Draft.Change -> null
        } }
        fun covered(from: Long, to: Long) = times.any { it.first < to + NEAR_MS && it.last > from - NEAR_MS }
        val exercise = workouts.filter { !covered(it.startMs, it.endMs) }.maxByOrNull { it.strain }?.let {
            Fact("moment.unsaid.workout.$date", "The band saw exercise from ${clock.show(it.startMs)} to ${clock.show(it.endMs)} $name that they didn't mention, with an average heart rate of ${it.avgBpm} bpm.", Fact.Shape.SENTENCE)
        }
        val tense = stress.filter { it.level!! >= HIGH_STRESS && !covered(it.startMs, it.endMs) }.maxByOrNull { it.level!! }?.let {
            Fact("moment.unsaid.stress.$date", "Measured stress was high around ${clock.show(it.startMs)} $name, at ${one(it.level!!)} out of 3, and nothing they said is about that time.", Fact.Shape.SENTENCE)
        }
        // Stress needs a week of nights first. Until then a raised heart rate is all there is to ask about.
        val raised = if (tense != null || stress.isNotEmpty() || middle == null) null else minutes.entries.filter { it.key * 60_000 >= asleepUntil }.groupBy { it.key / STEP_MIN }
            .filter { (step, list) -> val at = step * STEP_MIN * 60_000; val end = at + STEP_MIN * 60_000
                list.size >= STEP_MIN * 2 / 3 && !covered(at, end) && workouts.none { it.startMs - AFTER_MS < end && it.endMs + AFTER_MS > at } }
            .mapValues { (_, list) -> list.map { it.value }.average() }.maxByOrNull { it.value }?.takeIf { it.value >= middle + RAISED_BPM }?.let { (step, bpm) ->
                Fact("moment.unsaid.heart.$date", "The heart rate was raised around ${clock.show(step * STEP_MIN * 60_000)} $name, at ${bpm.roundToInt()} bpm, and nothing they said is about that time. The band can't tell whether that was stress or moving about.", Fact.Shape.SENTENCE)
            }
        return listOfNotNull(exercise, tense, raised)
    }

    /** The night before the day, and how hard the day was. */
    private fun scores(date: LocalDate): List<Fact> = FactBuilder(history).let { f ->
        listOf(Series.SLEEP, Series.RECOVERY, Series.RESTING_HR, Series.HRV, Series.STRAIN).mapNotNull { f.change(it, date, maxAge = 0)?.fact }
    }

    private fun one(v: Double) = String.format(Locale.ROOT, "%.1f", v).removeSuffix(".0")

    companion object {
        /** From this many things about one day on, it is an account of the day. */
        const val WHOLE_DAY = 4
        private const val MAX_DAYS = 3
        private const val WINDOW_MS = 45 * 60_000L
        private const val NEAR_MS = 15 * 60_000L
        private const val MIN_MINUTES = 15
        private const val MIN_AWAKE = 90
        private const val MIN_STRESS = 8
        private const val CLOSE_BPM = 5
        private const val RAISED_BPM = 15
        private const val STEP_MIN = 15L
        private const val AFTER_MS = 30 * 60_000L
        private const val CLEAR_BPM = 10
        private const val HIGH_STRESS = 2.0
        private val INTAKE = setOf(JournalKind.MEAL, JournalKind.CAFFEINE, JournalKind.ALCOHOL)
        private val FEELINGS = setOf(JournalKind.STRESS, JournalKind.MOOD, JournalKind.FOCUS, JournalKind.ENERGY)
        private val DATE = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
    }
}
