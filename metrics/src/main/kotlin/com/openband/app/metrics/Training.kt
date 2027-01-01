package com.openband.app.metrics

import com.openband.app.model.DailyMetrics
import com.openband.app.model.StrainTarget
import com.openband.app.model.TrainingLoad
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.exp
import kotlin.math.ln

/**
 * Our own indexes, not fitted to any reference. They compare the person with themselves and say
 * nothing about injury.
 */
internal class Training(private val strain: StrainModel) {

    /**
     * From the person's own last 28 days: the easier part of them after a poor recovery, the harder part
     * after a good one. Null without a recovery or with under two weeks of days.
     */
    fun target(history: List<DailyMetrics>, today: LocalDate): StrainTarget? {
        val recovery = history.lastOrNull { it.date == today }?.recovery ?: return null
        val usual = measured(history, today).filter { it.first < today }.map { it.second }
        if (usual.size < 14) return null
        val (from, to) = when {
            recovery < 33.5 -> 0.10 to 0.35
            recovery < 66.5 -> 0.35 to 0.65
            else -> 0.60 to 0.90
        }
        return StrainTarget(quantile(usual, from), quantile(usual, to))
    }

    /** [days] includes today, as far as it goes. */
    fun load(days: List<DailyMetrics>, today: LocalDate, nowMs: Long, zone: ZoneId): TrainingLoad {
        val loads = measured(days, today).map { (date, s) -> date to strain.loadOf(s) }
        val whole = loads.filter { it.first < today }
        val week = whole.filter { it.first >= today.minusDays(7) }.map { it.second }
        val usual = if (whole.isEmpty()) 0.0 else whole.map { it.second }.average()
        if (whole.size < DAYS_NEEDED || week.size < 5 || usual <= 0) {
            return TrainingLoad(null, null, whole.size, DAYS_NEEDED)
        }
        // Every day fades at the same pace. The export supports about a day: slower fading explained
        // the next day's recovery less well. The link is weak either way (r = -0.25).
        val left = loads.filter { it.first >= today.minusDays(10) }.sumOf { (date, load) ->
            val at = date.atTime(18, 0).atZone(zone).toInstant().toEpochMilli().coerceAtMost(nowMs)
            load * exp(-(nowMs - at) / FADE_MS)
        }
        val ordinary = usual / (1 - exp(-24 * 60 * MINUTE / FADE_MS))
        val hours = if (left <= ordinary) 0.0 else FADE_MS * ln(left / ordinary) / (60 * MINUTE)
        return TrainingLoad(week.average() / usual - 1, hours, whole.size, DAYS_NEEDED)
    }

    /** Strain of each day from 28 days before [today]. Days that were mostly not recorded would look too easy. */
    private fun measured(days: List<DailyMetrics>, today: LocalDate): List<Pair<LocalDate, Double>> =
        days.filter { it.date <= today && it.date >= today.minusDays(28) }
            .mapNotNull { d -> d.strain?.takeIf { d.coverage >= 0.5 }?.let { d.date to it } }

    private companion object {
        /** Of the last 28, so a few days without the band don't start the count again. */
        const val DAYS_NEEDED = 20
        const val FADE_MS = 24.0 * 60 * MINUTE
    }
}
