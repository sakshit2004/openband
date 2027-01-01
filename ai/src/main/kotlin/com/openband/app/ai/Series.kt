package com.openband.app.ai

import com.openband.app.model.DailyMetrics
import com.openband.app.model.Habit
import com.openband.app.model.HabitAnswer
import com.openband.app.model.JournalEntry
import com.openband.app.model.JournalKind
import com.openband.app.model.Measurement
import com.openband.app.model.MeasurementKind
import com.openband.app.model.RestPeriod
import com.openband.app.model.Workout
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** When in the day a value is measured. Decides which day a cause and its effect are paired on. */
internal enum class Timing { OVERNIGHT, DAYTIME }

/** One thing the coach can talk about: a band metric, or something the person logs. */
internal data class Series(
    val id: String,
    val label: String,
    val article: String,
    val timing: Timing,
    val format: (Double) -> String,
    val formatDifference: (Double) -> String = format,
    val up: String = "above",
    val down: String = "below",
    /** Smallest spread treated as normal, so a very steady person is not alarmed by tiny changes. */
    val minSpread: Double = 0.0,
    /** Accumulates over the day, so a day with little recording reads too low. */
    val needsCoverage: Boolean = false,
    /** Words that point to this series in a question. */
    val words: List<String> = emptyList(),
) {
    /** How the person says the day went, rather than something they did. */
    val isRating get() = id.startsWith(JOURNAL_PREFIX) && id.removePrefix(JOURNAL_PREFIX) !in setOf("caffeine", "alcohol", "water", "weight")
    val isJournal get() = id.startsWith(JOURNAL_PREFIX) || isHabit
    /** 1 for a day with a yes and 0 for a no. */
    val isHabit get() = id.startsWith(HABIT_PREFIX)

    companion object {
        const val JOURNAL_PREFIX = "journal:"

        val RECOVERY = Series("recovery", "recovery", "a", Timing.OVERNIGHT, { "${whole(it)}%" }, { "${whole(it)} points" },
            minSpread = 8.0, words = listOf("recovery", "recovered", "recover", "readiness"))
        val RESTING_HR = Series("resting_hr", "resting heart rate", "a", Timing.OVERNIGHT, { "${whole(it)} bpm" },
            minSpread = 2.0, words = listOf("resting heart rate", "resting hr", "rhr", "heart rate", "pulse"))
        val HRV = Series("hrv", "HRV", "an", Timing.OVERNIGHT, { "${whole(it)} ms" },
            minSpread = 6.0, words = listOf("hrv", "heart rate variability"))
        val SLEEP = Series("sleep", "sleep duration", "a", Timing.OVERNIGHT, ::duration,
            minSpread = 30.0, words = listOf("sleep", "slept", "sleeping", "asleep"))
        val BEDTIME = Series("bedtime", "bedtime", "a", Timing.OVERNIGHT, ::clockAfterNoon, ::duration, "later than", "earlier than",
            minSpread = 20.0, words = listOf("bedtime", "go to bed", "late night", "late nights"))
        val STRAIN = Series("strain", "strain", "a", Timing.DAYTIME, ::oneDecimal,
            minSpread = 1.5, needsCoverage = true, words = listOf("strain", "training", "exertion"))
        val STRESS = Series("stress", "stress level", "a", Timing.DAYTIME, ::oneDecimal,
            minSpread = 0.3, needsCoverage = true, words = listOf("stress", "stressed"))
        val WORKOUT = Series("workout_minutes", "workout time", "a", Timing.DAYTIME, ::duration,
            minSpread = 15.0, needsCoverage = true, words = listOf("workout", "workouts", "exercise", "gym"))

        val measured = listOf(RECOVERY, RESTING_HR, HRV, SLEEP, BEDTIME, STRAIN, STRESS, WORKOUT)

        /** What the person logs as a number. Meals, illness and notes are words, so they can't be compared. */
        private val logged = mapOf(
            JournalKind.FOCUS to Triple("focus rating", ::outOfFive, listOf("focus", "focused", "productive", "productivity", "concentration")),
            JournalKind.MOOD to Triple("mood rating", ::outOfFive, listOf("mood", "happy", "feeling")),
            JournalKind.ENERGY to Triple("energy rating", ::outOfFive, listOf("energy", "tired", "tiredness", "energetic", "fatigue")),
            JournalKind.STRESS to Triple("logged stress", ::outOfFive, listOf("logged stress", "stress", "stressed")),
            JournalKind.SORENESS to Triple("soreness rating", ::outOfFive, listOf("soreness", "sore")),
            JournalKind.CAFFEINE to Triple("caffeine", { v: Double -> "${whole(v)} mg" }, listOf("caffeine", "coffee", "coffees", "tea")),
            JournalKind.ALCOHOL to Triple("alcohol", { v: Double -> oneDecimal(v) + if (v == 1.0) " drink" else " drinks" }, listOf("alcohol", "drink", "drinks", "drinking", "beer", "wine")),
        )
        val journal: List<Series> = logged.map { (kind, t) ->
            Series(JOURNAL_PREFIX + kind.name.lowercase(), t.first, if (t.first.first() in "aeiou") "an" else "a", Timing.DAYTIME, t.second,
                { v -> if (t.second == ::outOfFive) "${oneDecimal(v)} points" else t.second(v) }, minSpread = 0.5, words = t.third)
        }
        val WATER = Series("${JOURNAL_PREFIX}water", "water intake", "a", Timing.DAYTIME, { "${oneDecimal(it / 1000)} litres" }, minSpread = 300.0, words = listOf("water", "hydration", "hydrated"))
        val WEIGHT = Series("${JOURNAL_PREFIX}weight", "weight", "a", Timing.DAYTIME, { "${oneDecimal(it)} kg" }, minSpread = 0.7, words = listOf("weight", "weigh"))
        /** What is logged as a number outside the journal. */
        val entered = listOf(WATER, WEIGHT)

        const val HABIT_PREFIX = "habit:"
        fun of(habit: Habit) = Series("$HABIT_PREFIX${habit.id}", "\"${habit.name}\"", "a", Timing.DAYTIME, { if (it >= 0.5) "done" else "not done" }, words = listOf(habit.name.lowercase()))

        fun of(kind: JournalKind) = journal.find { it.id == JOURNAL_PREFIX + kind.name.lowercase() }

        /**
         * Scores calculated from other series. A link inside one of these groups exists by
         * construction, so it says nothing about the person.
         */
        private val builtFrom = mapOf(
            "recovery" to setOf("hrv", "resting_hr", "sleep"),
            "stress" to setOf("hrv", "resting_hr"),
            "strain" to setOf("workout_minutes"),
        )

        fun linkedByFormula(a: Series, b: Series) =
            a.id == b.id || b.id in builtFrom[a.id].orEmpty() || a.id in builtFrom[b.id].orEmpty()
    }
}

private fun outOfFive(v: Double) = "${oneDecimal(v)} out of 5"
private fun whole(v: Double) = v.roundToInt().toString()
private fun oneDecimal(v: Double): String {
    val s = String.format(Locale.ROOT, "%.1f", v)
    return if (s == "-0.0") "0" else s.removeSuffix(".0")
}
private fun duration(minutes: Double): String {
    val m = minutes.roundToInt()
    return when {
        abs(m) < 60 -> "$m min"
        m % 60 == 0 -> "${m / 60} h"
        else -> "${m / 60} h ${m % 60} min"
    }
}
private fun clockAfterNoon(minutes: Double): String {
    val m = Math.floorMod(minutes.roundToInt() + 12 * 60, 24 * 60)
    return String.format(Locale.ROOT, "%02d:%02d", m / 60, m % 60)
}

/** One calendar day. A series that was not measured is absent, never zero. */
internal data class Day(val date: LocalDate, val values: Map<String, Double>, val coverage: Double)

/** What the person plans and enters besides the journal. */
internal class Own(val habits: List<Habit> = emptyList(), val answers: List<HabitAnswer> = emptyList(), val rests: List<RestPeriod> = emptyList(), val measurements: List<Measurement> = emptyList())

internal class History(days: List<Day>, val today: LocalDate, val entries: List<JournalEntry> = emptyList(), val zone: ZoneId = ZoneId.of("UTC"),
    /** The person's habits. */ val habits: List<Series> = emptyList(), private val rests: List<RestPeriod> = emptyList()) {
    private val byDate = days.filter { it.date <= today }.associateBy { it.date }
    val days: List<Day> = byDate.values.sortedBy { it.date }

    fun series(id: String): Series? = (Series.measured + Series.journal + Series.entered + habits).find { it.id == id }

    /** Raw value, including a day still in progress or thinly recorded. */
    fun raw(s: Series, date: LocalDate): Double? = byDate[date]?.values?.get(s.id)?.takeIf { it.isFinite() }

    /** Value that is fair to compare with other days. */
    fun comparable(s: Series, date: LocalDate): Double? {
        if (s.needsCoverage && (date == today || (byDate[date]?.coverage ?: 0.0) < MIN_COVERAGE)) return null
        return raw(s, date)
    }

    /** The person asked not to count this day in what is usual, for example because they were ill. */
    fun leftOut(date: LocalDate) = rests.any { it.leaveOutOfUsual && date in it }

    /** What is usual is found from this. [everything] also has the days that are left out of that. */
    fun window(s: Series, end: LocalDate, days: Int, everything: Boolean = false): List<Pair<LocalDate, Double>> =
        (days - 1 downTo 0).mapNotNull { back ->
            val d = end.minusDays(back.toLong())
            if (!everything && leftOut(d)) return@mapNotNull null
            comparable(s, d)?.let { d to it }
        }

    /** The day a moment counts for. Until 4 am, that is still the evening before. */
    fun wakingDay(ms: Long): LocalDate = wakingDay(ms, zone)

    companion object {
        const val MIN_COVERAGE = 0.6
        fun wakingDay(ms: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).minusHours(4).toLocalDate()

        fun of(daily: List<DailyMetrics>, workouts: List<Workout>, journal: List<JournalEntry>, today: LocalDate, zone: ZoneId, own: Own = Own()): History {
            fun date(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
            val exercise = workouts.groupBy { date(it.startMs) }
            val logged = journal.groupBy { wakingDay(it.timeMs, zone) }
            val metrics = daily.associateBy { it.date }
            val answers = own.answers.groupBy { it.date }
            val water = own.measurements.filter { it.kind == MeasurementKind.WATER_ML }.groupBy { wakingDay(it.timeMs, zone) }.mapValues { (_, l) -> l.sumOf { it.value } }
            val weight = own.measurements.filter { it.kind == MeasurementKind.WEIGHT_KG }.sortedBy { it.timeMs }.associate { date(it.timeMs) to it.value }
            val days = (metrics.keys + logged.keys + answers.keys + water.keys + weight.keys).map { d ->
                val m = metrics[d]
                Day(d, buildMap {
                    fun put(s: Series, v: Double?) { if (v != null) put(s.id, v) }
                    if (m != null) {
                        put(Series.RECOVERY, m.recovery); put(Series.RESTING_HR, m.restingHr); put(Series.HRV, m.hrvMs)
                        put(Series.STRAIN, m.strain); put(Series.STRESS, m.stress)
                        put(Series.SLEEP, m.sleep?.asleepMs?.let { it / 60_000.0 })
                        put(Series.BEDTIME, m.sleep?.let { Duration.between(d.minusDays(1).atTime(12, 0).atZone(zone).toInstant(), Instant.ofEpochMilli(it.startMs)).toMinutes().toDouble() })
                        put(Series.WORKOUT, exercise[d].orEmpty().sumOf { it.durationMs } / 60_000.0)
                    }
                    answers[d].orEmpty().forEach { put("${Series.HABIT_PREFIX}${it.habitId}", if (it.done) 1.0 else 0.0) }
                    put(Series.WATER, water[d]?.takeIf { it > 0 }); put(Series.WEIGHT, weight[d])
                    logged[d].orEmpty().groupBy { it.kind }.forEach { (kind, list) ->
                        val s = Series.of(kind) ?: return@forEach
                        val v = list.map { it.value }
                        put(s.id, if (kind == JournalKind.CAFFEINE || kind == JournalKind.ALCOHOL) v.sum() else v.average())
                    }
                }, m?.coverage ?: 0.0)
            }
            return History(days, today, journal.sortedBy { it.timeMs }, zone, own.habits.map(Series::of), own.rests)
        }
    }
}
