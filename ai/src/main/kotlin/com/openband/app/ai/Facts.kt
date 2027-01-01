package com.openband.app.ai

import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/**
 * Something calculated from the person's data, already in words. A model may reword it, and
 * [ReplyGuard] checks that the figures stay as they are.
 */
internal data class Fact(
    val id: String,
    val text: String,
    val shape: Shape,
    val seriesIds: List<String> = emptyList(),
    /** False when this only says that data is missing. */
    val measured: Boolean = true,
) {
    enum class Shape { PHRASE, SENTENCE }
}

internal class FactBuilder(private val history: History) {
    private val today = history.today

    fun build(plan: QueryPlan): List<Fact> = plan.items.flatMap(::build).distinctBy { it.id }.distinctBy { it.text }

    private fun build(q: Query): List<Fact> {
        if (q.op == Op.ENTRIES) return listOf(entries(today.minusDays(q.ago.toLong()), q.days))
        val s = history.series(q.series) ?: return emptyList()
        val end = today.minusDays(q.ago.toLong())
        if (s.isHabit && q.op !in setOf(Op.RELATE, Op.PATTERNS)) return listOf(habit(s, end, q.days))
        return when (q.op) {
            Op.LATEST -> listOfNotNull(latest(s, end) ?: missing(s))
            Op.COMPARE -> listOfNotNull(compare(s, end) ?: missing(s, "to say what is usual"))
            Op.AVERAGE -> listOf(average(s, end, q.days))
            Op.TREND -> listOf(trend(s, end, q.days))
            Op.HIGHEST, Op.LOWEST -> listOf(extreme(s, end, q.days, q.op == Op.HIGHEST))
            Op.RELATE -> {
                val other = q.with?.let(history::series) ?.takeIf { it.id != s.id } ?: return emptyList()
                listOf(pattern(PatternFinder(history).evaluate(PatternFinder.pair(s, other))))
            }
            Op.ENTRIES, Op.SCORE -> emptyList()
            Op.PATTERNS -> {
                val found = PatternFinder(history).findAll()
                    .filter { it.verdict == Verdict.LINKED && (it.pair.cause.id == s.id || it.pair.effect.id == s.id) }.take(3)
                if (found.isEmpty()) listOf(sentence("patterns.${s.id}", "Nothing you record shows a clear link with your ${s.label} yet.", s, measured = false))
                else found.map(::pattern)
            }
        }
    }

    private fun habit(s: Series, end: LocalDate, days: Int): Fact {
        val v = (0 until days).mapNotNull { history.raw(s, end.minusDays(it.toLong())) }
        return sentence("habit.${s.id}.$end.$days", if (v.isEmpty()) "You haven't answered ${s.label} ${period(end, days)}."
            else "You answered yes to ${s.label} on ${v.count { it >= 0.5 }} of ${v.size} answered ${plural(v.size, "day")} ${period(end, days)}.", s, v.isNotEmpty())
    }

    private fun entries(end: LocalDate, days: Int): Fact {
        val found = history.entries.filter { Instant.ofEpochMilli(it.timeMs).atZone(history.zone).toLocalDate() in end.minusDays(days - 1L)..end }.takeLast(MAX_ENTRIES)
        val list = found.joinToString("; ") { e ->
            val at = Instant.ofEpochMilli(e.timeMs).atZone(history.zone)
            val what = Series.of(e.kind)?.let { "${it.label} ${it.format(e.value)}" } ?: e.kind.name.lowercase()
            "${at.format(DATE)} ${at.format(TIME)} $what${e.note?.let { " (${it.take(100)})" }.orEmpty()}"
        }
        return Fact("entries.$end.$days", if (found.isEmpty()) "Your journal has nothing ${period(end, days)}." else "Your journal ${period(end, days)}: $list.",
            Fact.Shape.SENTENCE, measured = found.isNotEmpty())
    }

    fun latest(s: Series, end: LocalDate = today): Fact? {
        val date = (0L..6L).map { end.minusDays(it) }.firstOrNull { history.raw(s, it) != null } ?: return null
        val thin = s.needsCoverage && date != today && history.comparable(s, date) == null
        return phrase("latest.${s.id}.$date", "${s.article} ${s.label} of ${s.format(history.raw(s, date)!!)} ${whenText(s, date)}" +
            if (thin) ", from a partly recorded day" else "", s)
    }

    data class Change(val fact: Fact, /** -1, 0 or 1; 0 means within this person's normal range. */ val direction: Int)

    /** The most recent day against the 28 days before it, or against the few there are, said as such. */
    fun change(s: Series, end: LocalDate = today, maxAge: Long = 6): Change? {
        val date = (0L..maxAge).map { end.minusDays(it) }.firstOrNull { history.comparable(s, it) != null } ?: return null
        val before = history.window(s, date.minusDays(1), 28).map { it.second }
        if (before.size < MIN_EARLY) return null
        val few = before.size < MIN_BASELINE
        val usual = if (few) before.average() else Stats.median(before)
        val diff = history.comparable(s, date)!! - usual
        val spread = if (few) 1.5 * s.minSpread else maxOf(Stats.spread(before), s.minSpread)
        val direction = if (abs(diff) < spread) 0 else if (diff > 0) 1 else -1
        val now = "${s.article} ${s.label} of ${s.format(history.comparable(s, date)!!)} ${whenText(s, date)}"
        val text = if (few) {
            val than = "your average of ${s.format(usual)} over the ${before.size} recorded ${if (s.timing == Timing.OVERNIGHT) "nights" else "days"} before"
            if (direction == 0) "$now, close to $than" else "$now, ${s.formatDifference(abs(diff))} ${if (diff > 0) s.up else s.down} $than"
        } else if (direction == 0) "$now, within your usual range around ${s.format(usual)}"
        else "$now, ${s.formatDifference(abs(diff))} ${if (diff > 0) s.up else s.down} your usual ${s.format(usual)}"
        return Change(phrase("compare.${s.id}.$date", text, s), direction)
    }

    fun compare(s: Series, end: LocalDate = today) = change(s, end)?.fact

    private fun average(s: Series, end: LocalDate, days: Int): Fact {
        val v = history.window(s, end, days, everything = true)
        if (v.size < needed(days)) return missing(s, "for an average ${period(end, days)}", v.size, days)
        return phrase("average.${s.id}.$end.$days", "an average ${s.label} of ${s.format(v.map { it.second }.average())} ${period(end, days)}, " +
            "from ${v.size} recorded ${plural(v.size, "day")}", s)
    }

    private fun trend(s: Series, end: LocalDate, days: Int): Fact {
        val now = history.window(s, end, days, everything = true).map { it.second }
        val before = history.window(s, end.minusDays(days.toLong()), days, everything = true).map { it.second }
        if (now.size < needed(days) || before.size < needed(days)) return missing(s, "to compare the two periods", minOf(now.size, before.size), days)
        return phrase("trend.${s.id}.$end.$days", "an average ${s.label} of ${s.format(now.average())} ${period(end, days)}, " +
            "against ${s.format(before.average())} in the $days days before that", s)
    }

    private fun extreme(s: Series, end: LocalDate, days: Int, highest: Boolean): Fact {
        val v = history.window(s, end, days, everything = true)
        if (v.isEmpty()) return missing(s, period(end, days), 0, days)
        val pick = if (highest) v.maxBy { it.second } else v.minBy { it.second }
        val word = when {
            s.id != Series.BEDTIME.id -> if (highest) "highest" else "lowest"
            else -> if (highest) "latest" else "earliest"
        }
        return phrase("$word.${s.id}.$end.$days", "your $word ${s.label} ${period(end, days)}, ${s.format(pick.second)} on ${pick.first.format(DATE)}", s)
    }

    fun pattern(p: Pattern): Fact {
        val x = p.pair.cause; val y = p.pair.effect
        val id = "link.${x.id}.${y.id}"
        val text = when (p.verdict) {
            Verdict.LINKED_BY_FORMULA -> "Your ${x.label} and ${y.label} are partly calculated from the same readings, so they move together by design and that link says nothing new about you."
            Verdict.TOO_FEW_DAYS -> "There are ${p.days} days with both ${x.label} and ${y.label} so far, and it takes at least ${p.needed} to say whether they are linked."
            Verdict.NO_CLEAR_LINK -> "Across ${p.days} days there is no clear link between your ${x.label} and your ${y.label}${nextDay(p)}."
            Verdict.LINKED -> "${sideText(p)}, your ${y.label} averaged ${y.format(p.whenHigh!!)}, against ${y.format(p.whenLow!!)} ${if (x.isHabit) "after a no" else "on the other days"} " +
                "(${p.highDays} and ${p.lowDays} days). The two go together in your data, which does not prove that one causes the other."
        }
        return Fact(id, text, Fact.Shape.SENTENCE, listOf(x.id, y.id), measured = p.verdict == Verdict.LINKED || p.verdict == Verdict.NO_CLEAR_LINK)
    }

    private fun sideText(p: Pattern): String {
        val x = p.pair.cause
        if (x.isHabit) return if (p.pair.lagDays == 0) "On days you answered yes to ${x.label}" else "After days you answered yes to ${x.label}"
        val word = if (x.id == Series.BEDTIME.id) "a later" else "a higher"
        return if (p.pair.lagDays == 0) "On days with $word ${x.label} than your middle value" else "The day after $word ${x.label} than your middle value"
    }

    private fun nextDay(p: Pattern) = if (p.pair.lagDays == 1) " the next day" else ""

    private fun missing(s: Series, purpose: String = "in the last week", have: Int? = null, of: Int? = null) =
        sentence("missing.${s.id}", "There is not enough ${s.label} recorded $purpose" +
            (if (have != null && of != null) " ($have of $of days)." else "."), s, measured = false)

    private fun phrase(id: String, text: String, s: Series) = Fact(id, text, Fact.Shape.PHRASE, listOf(s.id))
    private fun sentence(id: String, text: String, s: Series, measured: Boolean) = Fact(id, text, Fact.Shape.SENTENCE, listOf(s.id), measured)

    private fun needed(days: Int) = maxOf(1, minOf(3, days), (days * 0.4).toInt())
    private fun plural(n: Int, w: String) = if (n == 1) w else w + "s"

    private fun period(end: LocalDate, days: Int) = when {
        end == today -> if (days == 1) "today" else "over the last $days days"
        days == 1 -> "on ${end.format(DATE)}"
        else -> "over the $days days to ${end.format(DATE)}"
    }

    private fun whenText(s: Series, d: LocalDate) = when {
        d == today && s.timing == Timing.OVERNIGHT -> "last night"
        d == today -> "so far today"
        d == today.minusDays(1) && s.timing == Timing.DAYTIME -> "yesterday"
        s.timing == Timing.OVERNIGHT -> "on the night before ${d.format(DATE)}"
        else -> "on ${d.format(DATE)}"
    }

    companion object {
        /** From here on "your usual" means something. */
        const val MIN_BASELINE = 7
        const val MIN_EARLY = 3
        const val MAX_ENTRIES = 20
        private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
        private val DATE = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
    }
}
