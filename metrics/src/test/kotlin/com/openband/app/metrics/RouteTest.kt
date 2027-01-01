package com.openband.app.metrics

import com.openband.app.model.RoutePoint
import java.util.Random
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RouteTest {
    private val engine = HeartMetricsEngine()

    /**
     * A big circle of 500 m radius in the sea, one point a second. The error wanders like that of a real
     * receiver: about [noise] metres, changing over half a minute.
     */
    private fun walk(seconds: Int, noise: Double = 4.0, altitude: ((Int) -> Double)? = null, speed: (Int) -> Double): List<RoutePoint> {
        val random = Random(7)
        var way = 0.0
        val error = DoubleArray(3)
        return (0 until seconds).map { t ->
            way += speed(t)
            for (i in error.indices) error[i] = 0.97 * error[i] + 0.243 * noise * random.nextGaussian()
            val x = 500 * cos(way / 500) + error[0]
            val y = 500 * sin(way / 500) + error[1]
            RoutePoint(t * 1000L, 10 + y / 111_195, 0 + x / (111_195 * cos(Math.toRadians(10.0))), 6.0, altitude?.let { it(t) + 1.5 * error[2] })
        }
    }

    @Test fun `distance, time and splits of a run`() {
        val r = engine.routeSummary(walk(1200) { 3.0 }, Synthetic.rate(0, 1_200_000, 150))!!
        assertEquals(3600.0, r.distanceM, 110.0)
        assertEquals(1_200_000.0, r.movingMs.toDouble(), 15_000.0)
        assertEquals(4, r.splits.size)
        assertTrue(r.splits.take(3).all { it.distanceM in 999.9..1000.1 && it.avgBpm == 150 })
        assertEquals(333_000.0, r.splits[1].durationMs.toDouble(), 15_000.0)
        assertEquals(r.distanceM, r.splits.sumOf { it.distanceM }, 1.0)
        assertEquals(0, r.missingMs)
        assertNull(r.climbM)
        assertTrue(engine.routeSummary(walk(1200) { 3.0 }, emptyList())!!.splits.all { it.avgBpm == null })
    }

    @Test fun `standing still adds little`() {
        assertTrue(engine.routeSummary(walk(600) { 0.0 }, emptyList())!!.distanceM < 100)
        val withBreak = engine.routeSummary(walk(1500) { if (it in 600 until 900) 0.0 else 1.4 }, emptyList())!!
        assertEquals(1680.0, withBreak.distanceM, 110.0)
        assertEquals(1_200_000.0, withBreak.movingMs.toDouble(), 110_000.0)
    }

    @Test fun `a jump is left out`() {
        val way = walk(1200) { 3.0 }
        val clean = engine.routeSummary(way, emptyList())!!.distanceM
        fun moved(range: IntRange) = way.mapIndexed { i, p -> if (i in range) p.copy(latitude = p.latitude + 0.01) else p }
        assertEquals(clean, engine.routeSummary(moved(500..502), emptyList())!!.distanceM, 30.0)
        assertEquals(clean, engine.routeSummary(moved(500..600), emptyList())!!.distanceM, 60.0)
        val rough = way.mapIndexed { i, p -> if (i in 500..502) p.copy(latitude = p.latitude + 0.01, accuracyM = 900.0) else p }
        assertEquals(clean, engine.routeSummary(rough, emptyList())!!.distanceM, 30.0)
    }

    @Test fun `a lost signal is reported and not bridged`() {
        val r = engine.routeSummary(walk(1200) { 3.0 }.filterIndexed { i, _ -> i !in 400 until 600 }, emptyList())!!
        assertEquals(201_000, r.missingMs)
        assertEquals(3000.0, r.distanceM, 110.0)
        assertNull(engine.routeSummary(walk(5) { 3.0 }, emptyList()))
        assertNull(engine.routeSummary(emptyList(), emptyList()))
    }

    @Test fun `climb counts hills and not noise`() {
        fun climb(noise: Double = 3.0, altitude: (Int) -> Double) = engine.routeSummary(walk(1800, noise, altitude) { 2.0 }, emptyList())!!.climbM
        assertTrue(climb { 100.0 }!! <= 20)
        // Up 60, down 60, up 60.
        assertEquals(120.0, climb { t -> if (t < 600) t / 10.0 else if (t < 1200) 120 - t / 10.0 else t / 10.0 - 120 }!!, 20.0)
        val wild = Random(3)
        assertNull(climb { 100 + 40 * wild.nextGaussian() })
        assertNotNull(climb { -5.0 })
    }
}
