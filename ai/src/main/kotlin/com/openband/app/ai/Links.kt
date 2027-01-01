package com.openband.app.ai

import com.openband.app.model.JournalEntry
import com.openband.app.model.JournalKind
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/** Something the person said next to what the band measured. [text] makes sense by itself. */
internal data class Link(val id: String, val title: String, val text: String, val evidence: List<String>, val suggestion: String? = null,
    /** The person's part of it. */ val said: String = "") {
    val fact get() = Fact(id, text, Fact.Shape.SENTENCE)
}

/**
 * Puts what the person says beside what the band measured, from the first days on.
 *
 * [PatternFinder] needs weeks before it calls something a link. This only sets one day, or the few days there are, side
 * by side, and says that this is all it does.
 */
internal class LinkFinder(private val history: History, private val facts: FactBuilder = FactBuilder(history)) {
    private val today = history.today

    /** About today: how the person feels, and what they said about yesterday, beside last night. */
    fun today(): List<Link> = feelings() + afterYesterday()

    private fun entries(day: LocalDate): List<JournalEntry> = history.entries.filter { history.wakingDay(it.timeMs) == day }

    /** Direction 1 or -1 is the one that goes with a hard day. */
    private data class Sign(val series: Series, val hard: Int, val daysBack: Long = 0)

    private fun feelings(): List<Link> {
        val said = entries(today)
        val rated = SIGNS.mapNotNull { (kind, signs) ->
            val s = Series.of(kind)!!
            val value = history.raw(s, today) ?: return@mapNotNull null
            val high = value >= 4; val low = value <= 2
            if (!high && !low) return@mapNotNull null
            val hard = if (kind == JournalKind.STRESS || kind == JournalKind.SORENESS) high else low
            feeling(kind, hard, "You rated your ${kind.name.lowercase()} ${s.format(value)} today", signs)
        }
        val ill = said.lastOrNull { it.kind == JournalKind.ILLNESS }?.let { feeling(JournalKind.ILLNESS, true, "You logged \"${it.note.orEmpty().take(80)}\" today", BODY) }
        return rated + listOfNotNull(ill)
    }

    private fun feeling(kind: JournalKind, hard: Boolean, said: String, signs: List<Sign>) = compareFeeling(kind, hard, said, signs)?.copy(said = said)
    private fun compareFeeling(kind: JournalKind, hard: Boolean, said: String, signs: List<Sign>): Link? {
        val seen = signs.mapNotNull { sign -> facts.change(sign.series, today.minusDays(sign.daysBack), maxAge = 0)?.let { sign to it } }
        val off = seen.filter { (sign, c) -> c.direction == sign.hard }.map { it.second.fact.text }
        val name = if (kind == JournalKind.ILLNESS) "feeling unwell" else kind.name.lowercase()
        val id = "said.${kind.name.lowercase()}.$today"
        return when {
            off.isEmpty() && seen.size < 2 -> null
            hard && off.isNotEmpty() -> Link(id, "What you say and your band agree", "$said. Your band shows a harder day too: ${join(off)}.", off)
            hard -> seen.map { it.second.fact.text }.let { Link(id, "Your band doesn't show it", "$said, but nothing the band measured stands out: ${join(it)}. The reason may be something it can't measure.", it) }
            off.isNotEmpty() -> Link(id, "Better than your band suggests", "$said, although your band shows ${join(off)}.", off, "If you train today, start easy and see how it feels.")
            else -> seen.map { it.second.fact.text }.let { Link(id, "Good $name, and your band agrees".takeIf { hardIsLow(kind) } ?: "Low $name, and your band agrees", "$said, and what the band measured looks normal or better: ${join(it)}.", it) }
        }
    }

    private fun hardIsLow(kind: JournalKind) = kind != JournalKind.STRESS && kind != JournalKind.SORENESS

    private fun afterYesterday(): List<Link> {
        val said = entries(today.minusDays(1))
        fun hour(e: JournalEntry) = time(e).hour
        fun late(e: JournalEntry, from: Int) = hour(e) >= from || hour(e) < 4
        val drinks = said.filter { it.kind == JournalKind.ALCOHOL }.sumOf { it.value }
        val coffee = said.lastOrNull { it.kind == JournalKind.CAFFEINE && it.value > 0 && late(it, 14) }
        val meal = said.lastOrNull { it.kind == JournalKind.MEAL && late(it, 21) }
        val stress = history.raw(Series.of(JournalKind.STRESS)!!, today.minusDays(1))
        return listOfNotNull(
            if (drinks > 0) after("alcohol", "alcohol", "You logged ${Series.of(JournalKind.ALCOHOL)!!.format(drinks)} yesterday", BODY) else null,
            coffee?.let { after("caffeine", "late caffeine", "You logged caffeine at ${time(it).withSecond(0).withNano(0)} yesterday", REST) },
            meal?.let { after("meal", "a late meal", "You logged a meal at ${time(it).withSecond(0).withNano(0)} yesterday", BODY) },
            stress?.takeIf { it >= 4 }?.let { after("stress", "a stressful day", "You rated your stress ${Series.of(JournalKind.STRESS)!!.format(it)} yesterday", BODY) },
        )
    }

    private fun after(id: String, name: String, said: String, signs: List<Sign>) = compareNight(id, name, said, signs)?.copy(said = said)
    private fun compareNight(id: String, name: String, said: String, signs: List<Sign>): Link? {
        val seen = signs.mapNotNull { sign -> facts.change(sign.series, today, maxAge = 0)?.let { sign to it } }
        val off = seen.filter { (sign, c) -> c.direction == sign.hard }.map { it.second.fact.text }
        return when {
            off.isNotEmpty() -> Link("after.$id.$today", "The night after $name", "$said, and then had ${join(off)}. One night can't show whether they belong together.", off)
            seen.size >= 2 -> seen.map { it.second.fact.text }.let { Link("after.$id.$today", "A normal night after $name", "$said, and the night after looked normal for you: ${join(it)}.", it) }
            else -> null
        }
    }

    /**
     * Averages from the few days there are, for pairs that studies support, and only when they point the way studies do.
     * [PatternFinder] takes over once there is enough.
     */
    fun early(): List<Link> = afterHabits() + withRatings()

    private fun afterHabits(): List<Link> = HABITS.mapNotNull { (kind, s, hard) ->
        val label = kind.name.lowercase()
        // Only days on which something was logged, since silence doesn't mean there was none.
        val used = history.entries.groupBy { history.wakingDay(it.timeMs) }.filterKeys { it >= today.minusDays(EARLY_DAYS) }
        val (with, without) = used.mapNotNull { (d, list) ->
            history.comparable(s, d.plusDays(1))?.let { v -> list.any { it.kind == kind && it.value > 0 } to v }
        }.partition { it.first }
        if (!worthIt(s, with.size, without.size, (with.map { it.second }.average() - without.map { it.second }.average()) * hard)) return@mapNotNull null
        val a = with.map { it.second }.average(); val b = without.map { it.second }.average()
        Link("early.$label.${s.id}", "An early sign: $label and your ${s.label}",
            "On the ${with.size} nights after you logged $label, your ${s.label} averaged ${s.format(a)}, against ${s.format(b)} on ${without.size} other nights.",
            listOf("${with.size + without.size} nights after days on which you logged something. That is few, so it can still be chance."))
    }

    private fun withRatings(): List<Link> = listOf(JournalKind.ENERGY, JournalKind.FOCUS, JournalKind.MOOD).flatMap { kind ->
        val rating = Series.of(kind)!!
        val days = (0..EARLY_DAYS).map { today.minusDays(it) }.mapNotNull { d -> history.raw(rating, d)?.let { d to it } }
        listOf(Series.SLEEP to 1, Series.HRV to 1, Series.RESTING_HR to -1).mapNotNull { (s, good) ->
            val low = days.filter { it.second <= 2 }.mapNotNull { history.comparable(s, it.first) }
            val high = days.filter { it.second >= 4 }.mapNotNull { history.comparable(s, it.first) }
            if (!worthIt(s, low.size, high.size, (high.average() - low.average()) * good)) return@mapNotNull null
            val label = kind.name.lowercase()
            Link("early.$label.${s.id}", "An early sign: your $label and your ${s.label}",
                "On the ${high.size} days you rated your $label high, your ${s.label} averaged ${s.format(high.average())}, against ${s.format(low.average())} on the ${low.size} days you rated it low.",
                listOf("${high.size + low.size} days with a high or low rating. That is few, so it can still be chance."))
        }.take(1)
    }

    private fun worthIt(s: Series, a: Int, b: Int, difference: Double) = a >= MIN_DAYS && b >= MIN_DAYS && difference >= 1.5 * s.minSpread

    private fun time(e: JournalEntry): LocalTime = Instant.ofEpochMilli(e.timeMs).atZone(history.zone).toLocalTime()

    private fun join(parts: List<String>) = when (parts.size) { 1 -> parts[0]; else -> parts.dropLast(1).joinToString("; ") + "; and " + parts.last() }

    private companion object {
        const val MIN_DAYS = 4
        const val EARLY_DAYS = 60L
        val BODY = listOf(Sign(Series.RESTING_HR, 1), Sign(Series.HRV, -1), Sign(Series.SLEEP, -1))
        val REST = listOf(Sign(Series.SLEEP, -1), Sign(Series.BEDTIME, 1))
        private val TRAINING = listOf(Sign(Series.STRAIN, 1, 1), Sign(Series.WORKOUT, 1, 1))
        val SIGNS = listOf(
            JournalKind.ENERGY to listOf(Sign(Series.SLEEP, -1), Sign(Series.RESTING_HR, 1), Sign(Series.HRV, -1), Sign(Series.STRAIN, 1, 1)),
            JournalKind.MOOD to BODY,
            JournalKind.FOCUS to BODY,
            JournalKind.STRESS to BODY,
            JournalKind.SORENESS to TRAINING,
        )
        val HABITS = listOf(
            Triple(JournalKind.ALCOHOL, Series.RESTING_HR, 1), Triple(JournalKind.ALCOHOL, Series.HRV, -1), Triple(JournalKind.CAFFEINE, Series.SLEEP, -1),
        )
    }
}
