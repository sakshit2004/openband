package com.openband.app

import android.content.Context
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

/** Remembers in which time zone the phone was on each day, because nights are stored without it. */
class ZoneLog(context: Context) {
    private val prefs = context.getSharedPreferences("zones", Context.MODE_PRIVATE)

    /** Days on which the zone changed, oldest first. The first also stands for all days before it. */
    private fun changes(): List<Pair<LocalDate, ZoneId>> = prefs.getString("changes", null).orEmpty().split('\n').mapNotNull { line ->
        runCatching { LocalDate.ofEpochDay(line.substringBefore(' ').toLong()) to ZoneId.of(line.substringAfter(' ')) }.getOrNull()
    }

    fun note(date: LocalDate, zone: ZoneId) {
        val before = changes()
        if (before.lastOrNull()?.second == zone) return
        prefs.edit().putString("changes", (before.takeLast(KEEP) + (date to zone)).joinToString("\n") { "${it.first.toEpochDay()} ${it.second.id}" }).apply()
    }

    /** True while most of the last two weeks were spent where the clock differs by two hours or more, so usual times don't fit yet. */
    fun isFarFromUsual(nowMs: Long, zone: ZoneId): Boolean {
        val now = Instant.ofEpochMilli(nowMs)
        val today = now.atZone(zone).toLocalDate()
        val changes = changes().ifEmpty { return false }
        fun offset(z: ZoneId) = z.rules.getOffset(now).totalSeconds
        // A night belongs to the day it ends on, so the night after landing already counts as spent here.
        val elsewhere = (1L..NIGHTS).count { back ->
            val there = (changes.lastOrNull { it.first <= today.minusDays(back) } ?: changes.first()).second
            abs(offset(there) - offset(zone)) >= FAR_SECONDS
        }
        return elsewhere * 2 > NIGHTS
    }

    private companion object {
        const val KEEP = 50
        const val NIGHTS = 14L
        const val FAR_SECONDS = 2 * 3600
    }
}
