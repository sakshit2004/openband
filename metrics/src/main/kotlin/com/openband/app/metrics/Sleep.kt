package com.openband.app.metrics

import com.openband.app.model.HeartSample
import com.openband.app.model.SleepSession
import kotlin.math.abs

data class AwakeSpan(val startMs: Long, val endMs: Long)

/** A main sleep found from heart rate alone. Light, deep and REM are deliberately not guessed. */
data class SleepSpan(
    val startMs: Long,
    val endMs: Long,
    val awake: List<AwakeSpan>,
    /** 0..1. Lower with recording gaps or little difference between day and night heart rate. */
    val confidence: Double,
    /** False when too little was recorded to say when the person was awake, so [awake] means nothing. */
    val staged: Boolean = true,
    /** Long holes in the recording, where nobody knows. Neither asleep nor in [awake]. */
    val unknown: List<AwakeSpan> = emptyList(),
) {
    val inBedMin: Double get() = (endMs - startMs) / 60_000.0
    private val knownMin: Double get() = inBedMin - unknown.sumOf { it.endMs - it.startMs } / 60_000.0
    val asleepMin: Double get() = knownMin - awake.sumOf { it.endMs - it.startMs } / 60_000.0
    val efficiency: Double get() = if (knownMin > 0) 100 * asleepMin / knownMin else 0.0
}

class SleepModel(private val c: Calibration = Calibration()) {

    /**
     * Longest stretch of at least three hours that is loosely calm throughout and deeply calm for two
     * of them. One limit can't do both: a loose one calls quiet afternoons sleep, and a strict one
     * misses the early night, when the heart is still slowing. Calm is measured from [usualResting],
     * or from the calmest tenth of the recording until that is known. In that case two hours must
     * also fall in [isNight], because the calmest tenth of an ordinary day looks just the same.
     *
     * Lying still while awake looks like sleep, so [phone] use settles when the night began and ended.
     * Without any, it begins at the first 45 deeply calm minutes and can still come out early.
     *
     * A hole in the recording ends the stretch like being up does, unless [acrossHoles] is set and the
     * heart was calm on both sides of it.
     */
    fun detect(
        samples: List<HeartSample>,
        usualResting: Double? = null,
        phone: List<PhoneUse> = emptyList(),
        acrossHoles: Boolean = false,
        isNight: (Long) -> Boolean = { false },
    ): SleepSpan? {
        val s = clean(samples)
        val raw = bins(s, BIN_MS)
        if (raw.size < MIN_SLEEP_MS / BIN_MS) return null
        val smooth = raw.mapIndexed { i, b ->
            val near = raw.subList(maxOf(0, i - 1), minOf(raw.size, i + 2))
                .filter { abs(it.startMs - b.startMs) <= BIN_MS }
            b.copy(bpm = median(near.map { it.bpm }))
        }
        val low = quantile(smooth.map { it.bpm }, 0.10)
        val contrast = quantile(smooth.map { it.bpm }, 0.90) - low
        val resting = usualResting ?: low

        val holes = if (acrossHoles) holes(s, smooth, phone, resting) else emptyList()
        fun recorded(from: Long, to: Long) = to - from - holes.sumOf { (minOf(to, it.endMs) - maxOf(from, it.startMs)).coerceAtLeast(0) }

        val calm = smooth.filter { it.bpm <= resting + CALM_ABOVE }
        var best: Pair<Long, Long>? = null
        var from = 0
        for (i in calm.indices) {
            val ends = i == calm.lastIndex || recorded(calm[i].startMs, calm[i + 1].startMs) > MAX_BREAK_MS + BIN_MS
            if (!ends) continue
            val run = calm.subList(from, i + 1)
            from = i + 1
            val span = run.first().startMs to run.last().startMs + BIN_MS
            val deep = run.count { it.bpm <= resting + DEEP_ABOVE } * BIN_MS
            if (recorded(span.first, span.second) < MIN_SLEEP_MS || deep < MIN_DEEP_MS) continue
            if (usualResting == null && run.count { isNight(it.startMs) } * BIN_MS < MIN_DEEP_MS) continue
            if (best == null || recorded(span.first, span.second) > recorded(best.first, best.second)) best = span
        }
        if (best == null) return null
        val uses = PhoneUse.joined(phone.map { awakeDuring(it, smooth, resting) }, ONE_WAKING_MS)
        val bed = inBed(best.first, best.second, uses, resting, ::recorded) { from, to -> smooth.filter { it.startMs in from until to }.map { it.bpm } }
        val inBedFrom = if (bed.startKnown) bed.start else settled(smooth, bed.start, bed.end, resting) ?: bed.start

        val minutes = AwakeMinutes.find(s, inBedFrom, bed.end, bed.startKnown)
        for (u in bed.wakings) for (i in minutes.indices) {
            val at = inBedFrom + i * MINUTE
            if (at + MINUTE > u.startMs && at < u.endMs) minutes[i] = true
        }
        // The sleep runs from falling asleep to waking up, like in other trackers.
        val asleep = minutes.indices.filter { i ->
            val at = inBedFrom + i * MINUTE
            !minutes[i] && holes.none { at + MINUTE > it.startMs && at < it.endMs }
        }
        if (asleep.size * MINUTE < MIN_DEEP_MS) {
            // The phone may sharpen a night but never remove one.
            return if (phone.isEmpty()) null else detect(samples, usualResting, emptyList(), isNight = isNight)
        }
        val first = asleep.first()
        val last = asleep.last()
        val start = inBedFrom + first * MINUTE
        val end = inBedFrom + (last + 1) * MINUTE

        val share = measuredMs(s.between(start, end)).toDouble() / (end - start)
        if (share < 0.5) return null
        // Heart rate alone never earns full confidence.
        var confidence = (if (bed.startKnown) 0.8 else 0.6) * share.coerceAtMost(1.0) * (contrast / 25).coerceIn(0.5, 1.0)
        // With no recording just before or after, the real bedtime or wake time is unknown.
        if (s.between(start - EDGE_MS, start).isEmpty()) confidence *= 0.8
        if (s.between(end, end + EDGE_MS).isEmpty()) confidence *= 0.8
        val unknown = holes.filter { it.startMs > start && it.endMs < end }
        val awake = spans(minutes, inBedFrom, first, last)
        return SleepSpan(start, end, unknown.fold(awake) { left, hole -> left.flatMap { it.without(hole) } }, confidence, unknown = unknown)
    }

    /** The night exactly as the person gave it. Only the time awake inside it comes from the recording. */
    fun corrected(samples: List<HeartSample>, startMs: Long, endMs: Long, phone: List<PhoneUse> = emptyList()): SleepSpan {
        val s = clean(samples).between(startMs, endMs)
        if (endMs - startMs < 2 * BIN_MS || measuredMs(s) < (endMs - startMs) / 2) {
            return SleepSpan(startMs, endMs, emptyList(), confidence = 1.0, staged = false)
        }
        val minutes = AwakeMinutes.find(s, startMs, endMs, bedtimeKnown = false)
        for (u in phone) for (i in minutes.indices) {
            val at = startMs + i * MINUTE
            if (at + MINUTE > u.startMs && at < u.endMs) minutes[i] = true
        }
        return SleepSpan(startMs, endMs, spans(minutes, startMs, 0, minutes.lastIndex), confidence = 1.0)
    }

    private fun AwakeSpan.without(hole: AwakeSpan): List<AwakeSpan> = listOf(
        AwakeSpan(startMs, minOf(endMs, hole.startMs)),
        AwakeSpan(maxOf(startMs, hole.endMs), endMs),
    ).filter { it.endMs > it.startMs }

    /**
     * Times without any reading that are long enough to end a stretch, but are calm right before and
     * after: deeply before, or a quiet evening would become part of the night. On the lab nights with a
     * hole cut into the sleep, this took the error in time asleep from 94 to 115 minutes down to 30 to 43. A phone that was in use when the recording stopped may have stayed in use, so that
     * hole isn't one of them. Use seen inside a hole is left to [inBed].
     */
    private fun holes(samples: List<HeartSample>, bins: List<Bin>, phone: List<PhoneUse>, resting: Double): List<AwakeSpan> =
        samples.zipWithNext().filter { (a, b) -> b.timeMs - a.timeMs in MAX_BREAK_MS + 1..MAX_HOLE_MS }
            .map { (a, b) -> AwakeSpan(a.timeMs, b.timeMs) }
            .filter { hole ->
                val before = bins.filter { it.startMs <= hole.startMs }.takeLast(SIDE_BINS).map { it.bpm }
                val after = bins.filter { it.startMs + BIN_MS > hole.endMs }.take(SIDE_BINS).map { it.bpm }
                before.size == SIDE_BINS && after.size == SIDE_BINS &&
                    median(before) <= resting + DEEP_ABOVE && median(after) <= resting + CALM_ABOVE &&
                    phone.none { it.startMs <= hole.startMs && it.endMs >= hole.startMs }
            }

    private class InBed(val start: Long, val end: Long, val startKnown: Boolean, val wakings: List<PhoneUse>)

    /**
     * Cuts a calm stretch down to the night around its longest time without the phone. A short use with
     * calm hours on both sides is a waking in the night; any other use is before bed or after getting up.
     */
    private fun inBed(from: Long, to: Long, uses: List<PhoneUse>, resting: Double, recorded: (Long, Long) -> Long, bpm: (Long, Long) -> List<Double>): InBed {
        val inside = uses.filter { it.endMs > from && it.startMs < to }
        // Times without the phone; number i lies between uses i - 1 and i.
        val free = (0..inside.size).map { i ->
            (inside.getOrNull(i - 1)?.endMs ?: from).coerceIn(from, to) to (inside.getOrNull(i)?.startMs ?: to).coerceIn(from, to)
        }
        fun isWaking(u: PhoneUse) = u.endMs - u.startMs <= ONE_WAKING_MS
        val longest = free.indices.maxBy { recorded(free[it].first, free[it].second) }
        val usual = median(bpm(free[longest].first, free[longest].second).ifEmpty { listOf(0.0) })
        // An evening on the sofa is calm too, but higher than the night and without deep calm. The early
        // night can be a little like that, so hours of it count anyway.
        fun asleepIn(i: Int): Boolean {
            val (sideFrom, sideTo) = free[i]
            if (sideTo - sideFrom < MIN_CALM_SIDE_MS) return false
            val side = bpm(sideFrom, sideTo)
            if (side.isEmpty() || median(side) > usual + EVENING_ABOVE) return false
            return sideTo - sideFrom >= LONG_CALM_MS || side.count { it <= resting + DEEP_ABOVE } >= SOME_DEEP * side.size
        }
        var a = longest
        while (a > 0 && isWaking(inside[a - 1]) && asleepIn(a - 1)) a--
        var b = longest
        while (b < inside.size && isWaking(inside[b]) && asleepIn(b + 1)) b++
        val justBefore = uses.any { it.endMs <= from && from - it.endMs <= SETTLING_MS }
        return InBed(free[a].first, free[b].second, a > 0 || justBefore, inside.subList(a, b))
    }

    /**
     * A screen can stay on while its owner sleeps. Unlocking it takes someone awake, but
     * from half an hour later, lasting deep calm says more than the phone does.
     */
    private fun awakeDuring(use: PhoneUse, bins: List<Bin>, resting: Double): PhoneUse {
        if (use.endMs - use.startMs <= SCREEN_TRUSTED_MS) return use
        val from = bins.filter { it.startMs >= use.startMs + SCREEN_TRUSTED_MS }.windowed((ASLEEP_ANYWAY_MS / BIN_MS).toInt())
            .firstOrNull { w -> w.all { it.bpm <= resting + ASLEEP_ANYWAY_ABOVE } }?.first()?.startMs
        return if (from == null || from >= use.endMs) use else use.copy(endMs = from)
    }

    /** Start of the first deeply calm [SETTLED_MS]. */
    private fun settled(bins: List<Bin>, from: Long, to: Long, resting: Double): Long? {
        val part = bins.filter { it.startMs in from until to }
        val need = (SETTLED_MS / BIN_MS).toInt()
        return part.windowed(need).firstOrNull { w -> w.all { it.bpm <= resting + DEEP_ABOVE } }?.first()?.startMs
    }

    private fun spans(minutes: BooleanArray, origin: Long, first: Int, last: Int): List<AwakeSpan> {
        val out = ArrayList<AwakeSpan>()
        var i = first
        while (i <= last) {
            if (!minutes[i]) { i++; continue }
            val from = i
            while (i <= last && minutes[i]) i++
            out += AwakeSpan(origin + from * MINUTE, origin + i * MINUTE)
        }
        return out
    }

    /**
     * Mean of the calmest third of the night. Null with under an hour of usable sleep.
     */
    fun restingHr(samples: List<HeartSample>, sleep: SleepSpan): Double? {
        val b = bins(clean(samples).between(sleep.startMs, sleep.endMs), BIN_MS).map { it.bpm }.sorted()
        return if (b.size < 12) null else b.take(b.size / 3).average()
    }

    /** 0..100. [previous] holds earlier nights, newest last; consistency joins in from the fourth. */
    fun score(
        sleep: SleepSpan,
        needMin: Double,
        previous: List<SleepSession>,
        minuteOfDay: (Long) -> Int,
    ): Double {
        val duration = (100 * sleep.asleepMin / needMin).coerceAtMost(100.0)
        val recent = previous.takeLast(CONSISTENCY_NIGHTS)
        val score = if (recent.size < CONSISTENCY_NIGHTS) {
            c.sleepNoConsistencyIntercept + c.sleepNoConsistencyDuration * duration +
                c.sleepNoConsistencyEfficiency * sleep.efficiency
        } else {
            val shift = recent.map {
                (clockDistance(minuteOfDay(it.startMs), minuteOfDay(sleep.startMs)) +
                    clockDistance(minuteOfDay(it.endMs), minuteOfDay(sleep.endMs))) / 2.0
            }.average()
            val consistency = (c.consistencyIntercept + c.consistencyPerMinute * shift).coerceIn(0.0, 100.0)
            c.sleepIntercept + c.sleepDuration * duration + c.sleepEfficiency * sleep.efficiency +
                c.sleepConsistency * consistency
        }
        return score.coerceIn(0.0, 100.0)
    }

    private fun clockDistance(a: Int, b: Int): Int = abs(a - b).let { minOf(it, 1440 - it) }

    internal companion object {
        const val BIN_MS = 5 * MINUTE
        const val MIN_SLEEP_MS = 180 * MINUTE
        const val MAX_BREAK_MS = 45 * MINUTE
        /** With more missing than this, the two sides may not be one night. */
        const val MAX_HOLE_MS = 180 * MINUTE
        /** Half an hour on each side of a hole. */
        const val SIDE_BINS = 6
        const val EDGE_MS = 30 * MINUTE
        const val MIN_DEEP_MS = 120 * MINUTE
        const val SETTLED_MS = 45 * MINUTE
        const val ONE_WAKING_MS = 45 * MINUTE
        const val MIN_CALM_SIDE_MS = 60 * MINUTE
        const val SETTLING_MS = 60 * MINUTE
        const val LONG_CALM_MS = 150 * MINUTE
        const val SOME_DEEP = 0.15
        const val EVENING_ABOVE = 12.0
        const val SCREEN_TRUSTED_MS = 30 * MINUTE
        const val ASLEEP_ANYWAY_MS = 30 * MINUTE
        const val ASLEEP_ANYWAY_ABOVE = 6.0

        // In bpm. Checked on 31 public lab-scored nights measured with another device, not on nights from a band.
        const val CALM_ABOVE = 16.0
        const val DEEP_ABOVE = 8.0
        const val CONSISTENCY_NIGHTS = 4
    }
}
