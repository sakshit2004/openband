package com.openband.app.ai

import com.openband.app.model.Insight
import com.openband.app.model.InsightConfidence
import com.openband.app.model.InsightEngine
import com.openband.app.model.InsightInput
import com.openband.app.model.JournalKind
import java.time.Instant
import java.time.LocalDate
import kotlin.math.sqrt

/** Finds what is worth saying, on the phone and without a model. */
class PersonalInsights : InsightEngine {

    override suspend fun insights(input: InsightInput): List<Insight> {
        val today = Instant.ofEpochMilli(input.nowMs).atZone(input.zone).toLocalDate()
        val history = History.of(input.history + listOfNotNull(input.today), input.workouts, input.journal, today, input.zone, Own(input.habits, input.habitAnswers, input.rests, input.measurements))
        val facts = FactBuilder(history)
        val links = LinkFinder(history, facts)
        val patterns = PatternFinder(history).findAll().filter { it.verdict == Verdict.LINKED }.take(3)
        val proven = patterns.map { it.pair.cause.id to it.pair.effect.id }
        val early = links.early().filter { l -> proven.none { (x, y) -> l.id == "early.${x.removePrefix(Series.JOURNAL_PREFIX)}.$y" || l.id == "early.${y.removePrefix(Series.JOURNAL_PREFIX)}.$x" } }
        return listOfNotNull(somethingIsOff(history, input, today)) + links.today().take(2).map { it.insight(input) } + early.take(2).map { it.insight(input, ".$today") } +
            patterns.map { p ->
                val fact = facts.pattern(p)
                Insight(
                    id = "${fact.id}.$today", createdMs = input.nowMs,
                    title = if (p.pair.cause.isHabit) "${p.pair.cause.label.trim('"')} and your ${p.pair.effect.label}" else "Your ${p.pair.cause.label} and ${p.pair.effect.label}",
                    body = fact.text,
                    confidence = if (p.days >= 2 * p.needed && p.pValue < 0.01) InsightConfidence.HIGH else InsightConfidence.MEDIUM,
                    evidence = listOf("${p.days} days compared, ${p.highDays} with ${if (p.pair.cause.isHabit) "a yes" else "more"} and ${p.lowDays} with ${if (p.pair.cause.isHabit) "a no" else "less"}. Weekends and slow changes are taken out."),
                )
            }
    }

    /**
     * Resting heart rate up and HRV down, both far from usual, two nights running. The research behind the app uses
     * more signals than the band gives, so this version is unproven and always low confidence.
     */
    private fun somethingIsOff(history: History, input: InsightInput, today: LocalDate): Insight? {
        val nights = listOf(today.minusDays(1), today)
        val scores = nights.map { d -> (far(history, Series.RESTING_HR, d) ?: return null) to (far(history, Series.HRV, d) ?: return null) }
        if (scores.any { (hr, hrv) -> hr < LIMIT || hrv > -LIMIT }) return null
        val since = today.minusDays(2).atStartOfDay(input.zone).toInstant().toEpochMilli()
        val drank = input.journal.any { it.kind == JournalKind.ALCOHOL && it.value > 0 && it.timeMs >= since }
        fun line(s: Series) = "${s.label.replaceFirstChar(Char::uppercaseChar)} ${s.format(history.raw(s, today)!!)}, usually ${s.format(usual(history, s, today)!!.average())}"
        return Insight(
            id = "off.$today", createdMs = input.nowMs,
            title = "Two unusual nights in a row",
            body = "Your resting heart rate was well above your usual and your HRV well below it, two nights running." +
                if (drank) " You logged alcohol in that time, which often goes with this." else " Hard exercise, alcohol, travel and poor sleep often go with this. Did any of these happen?",
            confidence = InsightConfidence.LOW,
            evidence = listOf(line(Series.RESTING_HR), line(Series.HRV)),
            suggestion = "Take it easier today if you can.",
        )
    }

    private fun Link.insight(input: InsightInput, day: String = "") =
        Insight(id + day, input.nowMs, title, text, InsightConfidence.LOW, evidence.map { it.replaceFirstChar(Char::uppercaseChar) }, suggestion)

    private fun usual(history: History, s: Series, date: LocalDate) =
        history.window(s, date.minusDays(1), 28).map { it.second }.takeIf { it.size >= 14 }

    /** Standard deviations from the 28 days before. */
    private fun far(history: History, s: Series, date: LocalDate): Double? {
        val value = history.comparable(s, date) ?: return null
        val before = usual(history, s, date) ?: return null
        val mean = before.average()
        val spread = maxOf(sqrt(before.sumOf { (it - mean) * (it - mean) } / (before.size - 1)), s.minSpread / 1.5)
        return (value - mean) / spread
    }

    private companion object { const val LIMIT = 1.5 }
}
