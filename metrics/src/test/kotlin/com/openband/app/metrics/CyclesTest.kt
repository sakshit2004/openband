package com.openband.app.metrics

import com.openband.app.model.Bleeding
import com.openband.app.model.CycleDay
import java.time.LocalDate
import java.time.temporal.ChronoUnit.DAYS
import java.util.Random
import kotlin.math.roundToLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CyclesTest {
    private val engine = HeartMetricsEngine()
    private val first = LocalDate.of(2025, 1, 1)

    private fun period(start: LocalDate, vararg strength: Bleeding? = arrayOf(Bleeding.LIGHT, Bleeding.HEAVY, Bleeding.MEDIUM, Bleeding.LIGHT)) =
        strength.mapIndexed { i, b -> CycleDay(start.plusDays(i.toLong()), b) }

    /** First days that are [lengths] apart. */
    private fun firstDays(vararg lengths: Int) = lengths.runningFold(first) { d, n -> d.plusDays(n.toLong()) }
    private fun logged(vararg lengths: Int) = firstDays(*lengths).flatMap { period(it) }
    private fun estimate(days: List<CycleDay>, today: LocalDate = days.last().date) = engine.cycle(days, today)

    @Test fun `a range follows after three whole cycles`() {
        val two = estimate(logged(28, 29))!!
        assertEquals(listOf(2, 3), listOf(two.cycles, two.cyclesNeeded))
        assertNull(two.nextFrom ?: two.nextTo)
        val three = estimate(logged(28, 29, 27))!!
        assertEquals(firstDays(28, 29, 27), three.starts)
        val last = three.starts.last()
        assertTrue(last.plusDays(28) in three.nextFrom!!..three.nextTo!!)
        assertTrue(DAYS.between(three.nextFrom, three.nextTo) in 5..8, "$three")
    }

    @Test fun `nothing logged gives nothing`() {
        assertNull(engine.cycle(emptyList(), first))
        assertNull(engine.cycle(listOf(CycleDay(first, null, setOf("cramps"))), first), "symptoms alone")
        assertNull(engine.cycle(period(first.plusDays(1)), first), "still to come")
    }

    @Test fun `a pause within one bleeding is not a new start`() {
        val m = Bleeding.MEDIUM
        assertEquals(listOf(first), estimate(period(first, m, null, m, null, null, m))!!.starts)
        assertEquals(listOf(first), estimate(period(first) + period(first.plusDays(10), m))!!.starts, "too soon for a new cycle")
    }

    @Test fun `light bleeding between cycles is not a start, but a light period is`() {
        val light = Bleeding.LIGHT
        val between = (logged(28, 28, 28) + period(first.plusDays(14), light, light)).sortedBy { it.date }
        assertEquals(firstDays(28, 28, 28), estimate(between)!!.starts)
        assertEquals(listOf(first.plusDays(14)), estimate(period(first, light) + period(first.plusDays(14)))!!.starts, "before the first one")
        val onlyLight = firstDays(28, 28, 28).flatMap { period(it, light, light) }
        assertEquals(3, estimate(onlyLight)!!.cycles)
        assertEquals(2, estimate(period(first) + period(first.plusDays(28), light))!!.starts.size, "a period that begins light")
    }

    @Test fun `a forgotten month is not one long cycle`() {
        val e = estimate(logged(28, 57, 29, 28))!!
        assertEquals(3, e.cycles)
        assertEquals(5, e.starts.size)
        assertNotNull(e.nextFrom)
        assertNull(estimate(logged(57, 28, 29))!!.nextFrom, "only two whole ones")
        assertEquals(3, estimate(logged(28, 200, 29, 28))!!.cycles)
    }

    @Test fun `no range when cycles differ too much`() {
        val e = estimate(logged(24, 36, 28, 31))!!
        assertEquals(4, e.cycles)
        assertNull(e.nextFrom)
        assertNotNull(estimate(logged(24, 36, 28, 29, 28, 27, 28, 29))!!.nextFrom, "long ago")
    }

    @Test fun `the range never lies in the past`() {
        val days = logged(28, 28, 28)
        val e = estimate(days)!!
        val within = estimate(days, e.nextTo!!)!!
        assertEquals(e.nextTo to e.nextTo, within.nextFrom to within.nextTo)
        val late = estimate(days, e.nextTo!!.plusDays(1))!!
        assertNull(late.nextFrom ?: late.nextTo)
        assertEquals(3, late.cycles)
    }

    @Test fun `the range catches most starts of made-up cycles`() {
        val random = Random(5)
        for (known in listOf(3, 6)) {
            var asked = 0
            var caught = 0
            repeat(2000) {
                val usual = 29 + 2 * random.nextGaussian()
                val lengths = IntArray(known + 1) { (usual + 2.7 * random.nextGaussian()).roundToLong().toInt() }
                val e = estimate(logged(*lengths.copyOf(known)))!!
                if (e.nextFrom != null) {
                    asked++
                    if (e.starts.last().plusDays(lengths.last().toLong()) in e.nextFrom!!..e.nextTo!!) caught++
                }
            }
            assertTrue(caught / asked.toDouble() in 0.75..0.92, "$known: $caught of $asked")
            assertTrue(asked > 1500, "$known: $asked")
        }
    }
}
