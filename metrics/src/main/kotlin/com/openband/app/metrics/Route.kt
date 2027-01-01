package com.openband.app.metrics

import com.openband.app.model.HeartSample
import com.openband.app.model.RoutePoint
import com.openband.app.model.RouteSummary
import com.openband.app.model.Split
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Distance from phone GPS. Positions wander by several metres even when nobody moves, so the way is
 * measured between points that are clearly apart. That cuts tight corners a little short.
 */
internal object Route {
    private const val MAX_ACCURACY_M = 40.0
    private const val MIN_POINTS = 10
    private const val LOST_AFTER_MS = 30_000L
    private const val MIN_STEP_M = 10.0

    /** So many positions in a row that agree with each other, but not with the last one, are a new start and not a jump. */
    private const val NEW_START_POINTS = 5
    /** Slower than this for a whole step means that the person stood still for part of it. */
    private const val STANDING_M_PER_S = 0.5
    private const val KM = 1000.0

    private class Step(val fromMs: Long, val toMs: Long, val distance: Double) {
        val movingMs: Double get() = minOf((toMs - fromMs).toDouble(), distance / STANDING_M_PER_S * 1000)
    }

    fun summary(points: List<RoutePoint>, samples: List<HeartSample>): RouteSummary? {
        val good = points.filter { it.accuracyM <= MAX_ACCURACY_M }.sortedBy { it.timeMs }.distinctBy { it.timeMs }
        if (good.size < MIN_POINTS) return null
        val parts = parts(good, fastest(good))
        if (parts.sumOf { it.size } < MIN_POINTS) return null
        val steps = parts.flatMap(::steps)
        // The signal can also be missing before the first good position and after the last.
        val measured = parts.sumOf { it.last().timeMs - it.first().timeMs }
        return RouteSummary(
            distanceM = steps.sumOf { it.distance },
            movingMs = steps.sumOf { it.movingMs }.toLong(),
            climbM = climb(parts),
            splits = splits(steps, clean(samples)),
            missingMs = points.maxOf { it.timeMs } - points.minOf { it.timeMs } - measured,
        )
    }

    /** Three times the usual speed, in m/s, within what a runner and a cyclist can reach. */
    private fun fastest(points: List<RoutePoint>): Double {
        val speeds = ArrayList<Double>()
        var from = points.first()
        for (p in points) {
            val ms = p.timeMs - from.timeMs
            if (ms < 10_000) continue
            if (ms <= LOST_AFTER_MS) speeds += distance(from, p) / ms * 1000
            from = p
        }
        return if (speeds.isEmpty()) 30.0 else (3 * median(speeds)).coerceIn(8.0, 30.0)
    }

    /** Leaves out jumps and splits the way where the signal was lost. */
    private fun parts(points: List<RoutePoint>, fastest: Double): List<List<RoutePoint>> {
        fun reachable(a: RoutePoint, b: RoutePoint) =
            distance(a, b) <= fastest * (b.timeMs - a.timeMs) / 1000 + (a.accuracyM + b.accuracyM) / 2
        val parts = arrayListOf(arrayListOf(points.first()))
        var odd = ArrayList<RoutePoint>()
        for (p in points.drop(1)) {
            val last = parts.last().last()
            when {
                p.timeMs - maxOf(last.timeMs, odd.lastOrNull()?.timeMs ?: 0) > LOST_AFTER_MS -> {
                    parts += arrayListOf(p)
                    odd = ArrayList()
                }
                p.timeMs - last.timeMs <= LOST_AFTER_MS && reachable(last, p) -> {
                    parts.last() += p
                    odd = ArrayList()
                }
                else -> {
                    if (odd.isNotEmpty() && !reachable(odd.last(), p)) odd = ArrayList()
                    odd += p
                    if (odd.size >= NEW_START_POINTS) {
                        parts += odd
                        odd = ArrayList()
                    }
                }
            }
        }
        return parts
    }

    private fun steps(part: List<RoutePoint>): List<Step> {
        val out = ArrayList<Step>()
        var from = part.first()
        for (p in part) {
            val d = distance(from, p)
            if (d < maxOf(MIN_STEP_M, (from.accuracyM + p.accuracyM) / 2)) continue
            out += Step(from.timeMs, p.timeMs, d)
            from = p
        }
        return out
    }

    private fun splits(steps: List<Step>, samples: List<HeartSample>): List<Split> {
        val out = ArrayList<Split>()
        var metres = 0.0
        var moving = 0.0
        var spans = ArrayList<Pair<Long, Long>>()
        fun close() {
            out += Split(metres, moving.toLong(), bpm(samples, spans))
            metres = 0.0
            moving = 0.0
            spans = ArrayList()
        }
        for (s in steps) {
            var done = 0.0
            while (done < s.distance) {
                val take = minOf(s.distance - done, KM - metres)
                fun at(d: Double) = s.fromMs + ((s.toMs - s.fromMs) * d / s.distance).toLong()
                spans += at(done) to at(done + take)
                moving += s.movingMs * take / s.distance
                metres += take
                done += take
                if (KM - metres < 1e-6) close()
            }
        }
        if (metres >= 1) close()
        return out
    }

    private fun bpm(samples: List<HeartSample>, spans: List<Pair<Long, Long>>): Int? {
        // Steps follow each other, so most spans can be read as one.
        val joined = ArrayList<Pair<Long, Long>>()
        for (s in spans) {
            if (joined.lastOrNull()?.second == s.first) joined[joined.lastIndex] = joined.last().first to s.second else joined += s
        }
        var sum = 0.0
        var measured = 0L
        for ((from, to) in joined) samples.between(from, to).forEachHeld { x, hold ->
            sum += x.bpm.toDouble() * hold
            measured += hold
        }
        return if (measured == 0L || measured * 2 < joined.sumOf { it.second - it.first }) null else (sum / measured).roundToInt()
    }

    /**
     * GPS altitude is several times rougher than the position, so it is averaged over a minute and a
     * half and only climbs of [MIN_CLIMB_M] in one go count. Low hills are missed.
     */
    private fun climb(parts: List<List<RoutePoint>>): Double? {
        val known = parts.map { part -> part.mapNotNull { p -> p.altitudeM?.let { p.timeMs to it } } }
        if (known.sumOf { it.size } < parts.sumOf { it.size } * 0.8) return null
        var climb = 0.0
        var rough = 0.0
        for (part in known) {
            if (part.isEmpty()) continue
            var low = 0
            var high = 0
            var sum = 0.0
            var bottom = Double.MAX_VALUE
            var top = -Double.MAX_VALUE
            for ((time, altitude) in part) {
                while (high < part.size && part[high].first <= time + SMOOTH_MS / 2) sum += part[high++].second
                while (part[low].first < time - SMOOTH_MS / 2) sum -= part[low++].second
                val smooth = sum / (high - low)
                rough += abs(altitude - smooth)
                if (top - bottom >= MIN_CLIMB_M) {
                    // On a climb until it goes down by as much.
                    if (smooth > top) top = smooth
                    else if (top - smooth >= MIN_CLIMB_M) {
                        climb += top - bottom
                        bottom = smooth
                        top = smooth
                    }
                } else if (smooth < bottom) {
                    bottom = smooth
                    top = smooth
                } else top = maxOf(top, smooth)
            }
            if (top - bottom >= MIN_CLIMB_M) climb += top - bottom
        }
        return climb.takeIf { rough / known.sumOf { it.size } <= MAX_ROUGH_M }
    }

    private const val MIN_CLIMB_M = 15.0
    private const val SMOOTH_MS = 90_000L
    private const val MAX_ROUGH_M = 6.0

    /** Haversine, on a round earth. Within 0.5% of the true distance. */
    internal fun distance(a: RoutePoint, b: RoutePoint): Double {
        val lat = Math.toRadians(b.latitude - a.latitude)
        val lon = Math.toRadians(b.longitude - a.longitude)
        val h = sin(lat / 2).pow(2) + cos(Math.toRadians(a.latitude)) * cos(Math.toRadians(b.latitude)) * sin(lon / 2).pow(2)
        return 2 * 6_371_000 * asin(sqrt(h.coerceAtMost(1.0)))
    }
}
