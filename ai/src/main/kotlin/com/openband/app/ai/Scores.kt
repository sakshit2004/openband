package com.openband.app.ai

import com.openband.app.model.DailyMetrics
import com.openband.app.model.GoalKind
import com.openband.app.model.ImportStore
import com.openband.app.model.MeasurementKind
import com.openband.app.model.MeasurementStore
import com.openband.app.model.MetricsEngine
import com.openband.app.model.PlanStore
import com.openband.app.model.RestPeriod
import com.openband.app.model.SampleStore
import com.openband.app.model.StressGap
import com.openband.app.model.StressInput
import com.openband.app.model.Trend
import com.openband.app.model.UsualNight
import com.openband.app.model.UserProfile
import com.openband.app.model.forUsual
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first

/** Scores the app works out besides the daily series. [words] point to them in a question. */
internal enum class Score(val words: String) {
    SLEEP_NEED("(?:sleep|hours).*\\bneed|need.*\\bsleep|sleep (?:debt|need)|(?:when|what time) should i (?:go to|be in) (?:bed|sleep)|when should i sleep"),
    STRAIN_TARGET("strain target|how hard (?:should|can)|how much (?:strain|should i train)|should i (?:train|work ?out|exercise|run|rest)|ready (?:to|for)"),
    TRAINING_LOAD("training load|overtrain\\w*|recovery time|training too (?:much|hard)|fully recovered"),
    FITNESS("fitness|fitter|vo2 ?(?:max)?|cardio"),
    SLEEP_RHYTHM("rhythm|weekends?|sleep schedule|regular"),
    STRESS_TODAY("stress(?:ed)? (?:today|through|during)|most stressed|calmest"),
    ENERGY_TODAY("energy (?:left|today|through|during|level)"),
    STEPS("steps?|walked"),
    WHOOP_HISTORY("whoop|last year|old data"),
    /** Goals and habits of this week. */
    PLANS("goals?|habits?|streak");

    val id = name.lowercase()

    companion object {
        fun of(id: String?) = entries.find { it.id == id }
        fun mentioned(question: String) = entries.filter { Regex("\\b(?:${it.words})\\b", RegexOption.IGNORE_CASE).containsMatchIn(question) }
    }
}

/** Puts the scores of [MetricsEngine] into words. Says what is missing instead of leaving a score out. */
internal class ScoreFacts(
    private val engine: MetricsEngine,
    private val store: SampleStore,
    private val measurements: MeasurementStore?,
    private val imports: ImportStore?,
    private val clock: Clock,
    private val plans: PlanStore? = null,
    private val rests: List<RestPeriod> = emptyList(),
) {
    private val today = clock.today
    private var days: List<DailyMetrics>? = null
    private suspend fun days() = days ?: store.daily(today.minusDays(DAYS), today).first()
        .let { all -> val usual = all.forUsual(rests).map { it.date }.toSet(); all.filter { it.date == today || it.date in usual } }.also { days = it }
    private suspend fun profile(): UserProfile = store.profile().first()

    suspend fun of(score: Score): List<Fact> = when (score) {
        Score.SLEEP_NEED -> sleepNeed()
        Score.STRAIN_TARGET -> if (rests.any { today in it }) listOf(missing(score, "There is no strain target while you are taking a break.")) else listOf(engine.strainTarget(days(), today)?.let { fact(score, "Your strain target for today is ${one(it.low)} to ${one(it.high)}, an estimate from this morning's recovery and your last weeks.") }
            ?: missing(score, "There is no strain target for today yet. It needs this morning's recovery and about two weeks of measured days."))
        Score.TRAINING_LOAD -> trainingLoad()
        Score.FITNESS -> fitness()
        Score.SLEEP_RHYTHM -> rhythm()
        Score.STRESS_TODAY -> stress()
        Score.ENERGY_TODAY -> energy()
        Score.STEPS -> steps()
        Score.WHOOP_HISTORY -> whoop()
        Score.PLANS -> plans()
    }

    private suspend fun plans(): List<Fact> {
        val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val habits = plans?.habits()?.first().orEmpty()
        val goals = plans?.goals()?.first().orEmpty()
        if (goals.isEmpty() && habits.none { !it.archived }) return listOf(missing(Score.PLANS, "You haven't set any goals or habits yet."))
        val answers = plans!!.habitAnswers(monday, today).first()
        val week = store.daily(monday, today).first()
        val fromMs = clock.ms(monday, LocalTime.MIN)
        val steps = measurements?.measurements(MeasurementKind.STEPS, fromMs, clock.nowMs + 1)?.first().orEmpty().groupBy { clock.date(it.timeMs) }.mapValues { (_, l) -> l.sumOf { it.value } }
        val exercise = store.workouts(fromMs, clock.nowMs + 1).first().map { clock.date(it.startMs) }.toSet()
        fun yes(id: Long?) = answers.filter { it.habitId == id && it.done }.map { it.date }.toSet()
        val lines = goals.mapNotNull { g ->
            val (name, reached) = when (g.kind) {
                GoalKind.SLEEP_MIN -> "${length(g.target.roundToInt())} of sleep" to week.filter { d -> (d.sleep?.asleepMs ?: 0) >= g.target * 60_000 }.size
                GoalKind.STRAIN -> "a strain of ${one(g.target)}" to week.count { (it.strain ?: 0.0) >= g.target }
                GoalKind.STEPS -> "${g.target.roundToInt()} steps" to steps.count { it.value >= g.target }
                GoalKind.WORKOUT -> "a workout" to exercise.size
                GoalKind.HABIT -> "\"${habits.find { it.id == g.habitId }?.name ?: return@mapNotNull null}\"" to yes(g.habitId).size
            }
            "Your goal of $name on ${days(g.daysPerWeek)} a week: reached on ${days(reached)} so far this week."
        } + habits.filter { h -> !h.archived && goals.none { it.habitId == h.id } }.map { h -> "Your habit \"${h.name}\": yes on ${days(yes(h.id).size)} so far this week." }
        return lines.mapIndexed { i, l -> Fact("score.plans.$i", l, Fact.Shape.SENTENCE) }
    }
    private fun days(n: Int) = if (n == 1) "1 day" else "$n days"

    private suspend fun sleepNeed(): List<Fact> {
        // Just after midnight, tonight is still the night after yesterday.
        val date = if (clock.local(clock.nowMs).hour < 4 && days().find { it.date == today }?.sleep == null) today.minusDays(1) else today
        val need = engine.sleepNeed(days().filter { it.date <= date }, date, profile(), clock.zone) ?: return listOf(missing(Score.SLEEP_NEED, "There is not enough recorded to say how much sleep you need tonight."))
        val parts = listOfNotNull(
            "${length(need.baseMin)} as your base",
            need.strainMin?.takeIf { it > 0 }?.let { "${length(it)} for the day's strain" },
            need.debtMin?.takeIf { it > 0 }?.let { "${length(it)} carried over from last night" },
        ).joinToString(", ") + if (need.napMin > 0) ", less ${length(need.napMin)} of naps" else ""
        val unsure = if (need.debtMin == null) " Last night's sleep debt isn't known, so it could be more." else ""
        val bed = need.usualWake?.let { wake ->
            val wakeMs = clock.ms(today, wake).let { if (it > clock.nowMs + need.totalMin * 60_000L / 2) it else clock.ms(today.plusDays(1), wake) }
            val bedMs = need.bedtimeMs(wakeMs)
            if (bedMs > clock.nowMs) " To get that by your usual wake time of ${clock.show(wakeMs)}, be in bed by ${clock.show(bedMs)}." else " Your usual wake time is ${clock.show(wakeMs)}, so there is no longer time for all of it."
        }.orEmpty()
        return listOf(fact(Score.SLEEP_NEED, "You need ${if (need.debtMin == null) "at least" else "about"} ${length(need.totalMin)} of sleep tonight, an estimate made up of $parts.$unsure$bed"))
    }

    private suspend fun trainingLoad(): List<Fact> {
        val load = engine.trainingLoad(days(), today, clock.nowMs, clock.zone)
        val change = load?.change ?: return listOf(missing(Score.TRAINING_LOAD, "Your training load can't be compared yet" + if (load == null) "." else ": ${load.daysMeasured} of ${load.daysNeeded} needed days are measured."))
        val percent = (abs(change) * 100).roundToInt()
        val hours = load.recoveryHours?.roundToInt()
        return listOf(fact(Score.TRAINING_LOAD, (if (percent < 5) "Your training over the last 7 days is about the same as over the last 28." else "Your training over the last 7 days is $percent% ${if (change > 0) "higher" else "lower"} than over the last 28.") +
            when { hours == null -> ""; hours <= 0 -> " The strain of the last days has roughly faded."; else -> " The strain of the last days fades in roughly $hours hours." } + " This is an estimate and says nothing about injury."))
    }

    private suspend fun fitness(): List<Fact> {
        val f = engine.fitness(days(), today, profile())
        if (f == null || f.nights < f.nightsNeeded) return listOf(missing(Score.FITNESS, "Your fitness trend isn't known yet" + if (f == null) "." else ": ${f.nights} of ${f.nightsNeeded} needed nights are recorded."))
        val change = f.restingHrChange
        val trend = when (f.restingHrTrend) {
            null -> "It takes at least four weeks of nights to say where your fitness is going."
            Trend.STEADY -> "Your resting heart rate has been steady over the last weeks, so your fitness looks unchanged."
            Trend.FALLING -> "Your resting heart rate fell by ${one(abs(change!!))} bpm over the last weeks, which usually goes with getting fitter."
            Trend.RISING -> "Your resting heart rate rose by ${one(abs(change!!))} bpm over the last weeks, which usually goes with losing some fitness or with strain."
        }
        val vo2 = if (f.vo2MaxLow != null && f.vo2MaxHigh != null) " A rough guess of your VO2 max is ${f.vo2MaxLow!!.roundToInt()} to ${f.vo2MaxHigh!!.roundToInt()}." else ""
        return listOf(fact(Score.FITNESS, trend + vo2))
    }

    private suspend fun rhythm(): List<Fact> {
        val r = engine.sleepRhythm(days(), today, clock.zone)
        fun night(n: UsualNight) = "asleep around ${n.asleep.format(HM)} and awake around ${n.wake.format(HM)} (${n.nights} nights)"
        val parts = listOfNotNull(r?.weekdays?.let { "On weekdays you are usually ${night(it)}." }, r?.weekend?.let { "At weekends you are usually ${night(it)}." },
            r?.weekendShiftMin?.let { if (abs(it) < 15) "Your sleep hardly shifts at weekends." else "At weekends the middle of your sleep is ${length(abs(it))} ${if (it > 0) "later" else "earlier"}." })
        return listOf(if (parts.isEmpty()) missing(Score.SLEEP_RHYTHM, "There are too few nights to compare weekdays with weekends.") else fact(Score.SLEEP_RHYTHM, parts.joinToString(" ")))
    }

    private suspend fun samplesToday() = store.samples(clock.ms(today, java.time.LocalTime.MIN), clock.nowMs + 1)

    private suspend fun stress(): List<Fact> {
        val points = engine.stressTimeline(StressInput(samplesToday(), days().filter { it.date < today }, days().find { it.date == today },
            store.workouts(clock.ms(today, java.time.LocalTime.MIN), clock.nowMs + 1).first()))
        val known = points.filter { it.level != null }
        if (known.isEmpty()) return listOf(missing(Score.STRESS_TODAY, if (points.any { it.gap == StressGap.NO_BASELINE }) "Stress through the day can't be worked out yet, because your usual nights aren't known. It takes about 7 nights." else "No stress was measured today."))
        fun time(from: Double, to: Double) = known.filter { it.level!! >= from && it.level!! < to }.sumOf { it.endMs - it.startMs }
        val top = known.maxBy { it.level!! }
        val high = time(2.0, 4.0); val some = time(1.0, 2.0); val low = time(0.0, 1.0)
        return listOf(fact(Score.STRESS_TODAY, "Your measured stress today averaged ${one(known.map { it.level!! }.average())} out of 3, with ${ms(low)} low, ${ms(some)} medium and ${ms(high)} high. It was highest around ${clock.show(top.startMs)}, at ${one(top.level!!)}. Time asleep, in motion or not worn isn't counted."))
    }

    private suspend fun energy(): List<Fact> {
        val day = days().find { it.date == today }
        val points = day?.let { engine.energyTimeline(samplesToday(), it, days().filter { d -> d.date < today }, profile()) }.orEmpty().filter { it.level != null }
        if (points.size < 2) return listOf(missing(Score.ENERGY_TODAY, "Energy through the day can't be worked out today. It needs a recovery, a recorded night and your highest heart rate."))
        val a = points.first(); val b = points.last()
        return listOf(fact(Score.ENERGY_TODAY, "The app's own energy estimate went from ${a.level!!.roundToInt()} out of 100 at ${clock.show(a.startMs)} to ${b.level!!.roundToInt()} at ${clock.show(b.endMs)}. Its shape says more than the number."))
    }

    private suspend fun steps(): List<Fact> {
        val from = today.minusDays(7)
        val byDay = measurements?.measurements(MeasurementKind.STEPS, clock.ms(from, java.time.LocalTime.MIN), clock.nowMs + 1)?.first().orEmpty().groupBy { clock.date(it.timeMs) }.mapValues { (_, l) -> l.sumOf { it.value }.roundToInt() }
        if (byDay.isEmpty()) return listOf(missing(Score.STEPS, "No steps are recorded. They come from the phone, once it is allowed to count them."))
        val before = byDay.filterKeys { it < today }.values
        return listOf(fact(Score.STEPS, listOfNotNull(byDay[today]?.let { "Your phone counted $it steps so far today" }, byDay[today.minusDays(1)]?.let { "$it yesterday" },
            before.takeIf { it.size >= 3 }?.let { "an average of ${it.average().roundToInt()} a day over the ${it.size} counted days before today" }).joinToString(", ").replaceFirstChar(Char::uppercaseChar) + ". Steps without the phone are missing."))
    }

    /** Never "your usual", because Whoop measures differently from this app. */
    private suspend fun whoop(): List<Fact> {
        val all = imports?.importedDays(LocalDate.of(2000, 1, 1), today)?.first().orEmpty()
        if (all.isEmpty()) return listOf(missing(Score.WHOOP_HISTORY, "No Whoop history has been imported."))
        fun line(name: String, list: List<com.openband.app.model.ImportedDay>): String {
            fun mean(v: (com.openband.app.model.ImportedDay) -> Double?) = list.mapNotNull(v).takeIf { it.size >= 5 }?.average()
            val parts = listOfNotNull(mean { it.sleep?.asleepMin?.toDouble() }?.let { "${length(it.roundToInt())} of sleep" }, mean { it.recovery }?.let { "${it.roundToInt()}% recovery" },
                mean { it.restingHr }?.let { "${it.roundToInt()} bpm resting heart rate" }, mean { it.hrvMs }?.let { "${it.roundToInt()} ms HRV" }, mean { it.strain }?.let { "${one(it)} strain" })
            return if (parts.isEmpty()) "" else " $name, Whoop measured on average ${parts.joinToString(", ")}."
        }
        val last = all.maxOf { it.date }
        return listOf(fact(Score.WHOOP_HISTORY, "Your imported Whoop history runs from ${all.minOf { it.date }.format(DATE)} to ${last.format(DATE)}.${line("Over all of it", all)}${line("In its last 30 days", all.filter { it.date > last.minusDays(30) })} Whoop measures differently from this app, so compare only roughly."))
    }

    private fun fact(s: Score, text: String) = Fact("score.${s.id}", text, Fact.Shape.SENTENCE)
    private fun missing(s: Score, text: String) = Fact("score.${s.id}", text, Fact.Shape.SENTENCE, measured = false)
    private fun one(v: Double) = String.format(Locale.ROOT, "%.1f", v).removeSuffix(".0")
    private fun length(min: Int) = Series.SLEEP.format(min.toDouble())
    private fun ms(v: Long) = length((v / 60_000).toInt())

    private companion object {
        const val DAYS = 430L
        val HM: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
        val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
    }
}
