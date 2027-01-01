package com.openband.app.metrics

import com.openband.app.model.DailyMetrics
import com.openband.app.model.HeartSample
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** Invented signals only. No real recordings or exports belong in this module. */
internal object Synthetic {
    val zone: ZoneId = ZoneId.of("America/Denver")
    val date: LocalDate = LocalDate.of(2030, 5, 15)

    fun at(day: LocalDate, hour: Int, minute: Int = 0): Long =
        day.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    /**
     * One reading a second, holding the beats that ended in it. Breathing moves the intervals by
     * [swingMs], which gives a known RMSSD: see [expectedRmssd].
     */
    fun beats(start: Long, seconds: Int, bpm: Double, swingMs: Double = 60.0): List<HeartSample> {
        val mean = 60_000.0 / bpm
        val bySecond = HashMap<Int, MutableList<Int>>()
        var t = 0.0
        var k = 0
        while (t < seconds * 1000.0) {
            val rr = (mean + swingMs * sin(2 * PI * k / 5)).roundToInt()
            t += rr
            k++
            if (t < seconds * 1000.0) bySecond.getOrPut((t / 1000).toInt()) { ArrayList() } += rr
        }
        return List(seconds) { HeartSample(start + (it + 1) * 1000L, bpm.roundToInt(), bySecond[it].orEmpty()) }
    }

    /** Successive differences of a sine with a five-beat period. */
    fun expectedRmssd(swingMs: Double): Double = 2 * swingMs * sin(PI / 5) / sqrt(2.0)

    /** Heart rate without beat timing, wandering a little around [bpm]. */
    fun rate(start: Long, end: Long, bpm: Int, random: Random = Random(1)): List<HeartSample> =
        List(((end - start) / 1000).toInt()) { HeartSample(start + it * 1000L, bpm + random.nextInt(-2, 3)) }

    /** Evening from 18:00, sleep 23:00 to 07:00, then a day until [until] on [date]. */
    fun day(until: Int = 20, sleepBpm: Double = 54.0, swingMs: Double = 60.0): List<HeartSample> {
        val eve = date.minusDays(1)
        val sleepStart = at(eve, 23)
        val wake = at(date, 7)
        return rate(at(eve, 18), sleepStart, 76) +
            beats(sleepStart, ((wake - sleepStart) / 1000).toInt() - 1, sleepBpm, swingMs) +
            beats(wake, ((at(date, until) - wake) / 1000).toInt() - 1, 74.0, 25.0)
    }

    fun history(days: Int): List<DailyMetrics> = (days downTo 1).map {
        DailyMetrics(
            date = date.minusDays(it.toLong()),
            hrvMs = 70.0 + if (it % 2 == 0) 8 else -8,
            restingHr = 55.0 + if (it % 2 == 0) 2 else -2,
            coverage = 1.0,
        )
    }

    fun List<HeartSample>.without(start: Long, end: Long) = filter { it.timeMs < start || it.timeMs >= end }

}
