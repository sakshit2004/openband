package com.openband.app.ai

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

internal object Stats {
    fun median(v: List<Double>): Double {
        require(v.isNotEmpty())
        val s = v.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }

    /** Median absolute deviation, scaled to match a standard deviation on normal data. */
    fun spread(v: List<Double>): Double { val m = median(v); return 1.4826 * median(v.map { abs(it - m) }) }

    fun pearson(x: List<Double>, y: List<Double>): Double? {
        val mx = x.average(); val my = y.average()
        var sxy = 0.0; var sxx = 0.0; var syy = 0.0
        for (i in x.indices) { val a = x[i] - mx; val b = y[i] - my; sxy += a * b; sxx += a * a; syy += b * b }
        return if (sxx < 1e-12 || syy < 1e-12) null else (sxy / sqrt(sxx * syy)).coerceIn(-1.0, 1.0)
    }

    fun ranks(v: List<Double>): List<Double> {
        val order = v.indices.sortedBy { v[it] }
        val out = DoubleArray(v.size)
        var i = 0
        while (i < order.size) {
            var j = i
            while (j + 1 < order.size && v[order[j + 1]] == v[order[i]]) j++
            for (k in i..j) out[order[k]] = (i + j) / 2.0 + 1
            i = j + 1
        }
        return out.toList()
    }

    /** Two-sided p-value for a rank correlation (Fisher transform). */
    fun correlationP(rho: Double, n: Double): Double {
        if (n <= 4) return 1.0
        val r = abs(rho).coerceAtMost(0.999999)
        val z = 0.5 * ln((1 + r) / (1 - r)) * sqrt((n - 3) / 1.06)
        return (2 * upperTail(z)).coerceIn(0.0, 1.0)
    }

    /** Upper tail of the standard normal, Zelen and Severo approximation (error below 1e-7). */
    private fun upperTail(z: Double): Double {
        val t = 1 / (1 + 0.2316419 * z)
        val poly = t * (0.319381530 + t * (-0.356563782 + t * (1.781477937 + t * (-1.821255978 + t * 1.330274429))))
        return exp(-z * z / 2) / sqrt(2 * Math.PI) * poly
    }

    /** Benjamini-Hochberg adjusted p-values, in the input order. */
    fun adjust(p: List<Double>): List<Double> {
        val order = p.indices.sortedByDescending { p[it] }
        val out = DoubleArray(p.size)
        var running = 1.0
        order.forEachIndexed { i, idx ->
            running = minOf(running, p[idx] * p.size / (p.size - i))
            out[idx] = running
        }
        return out.toList()
    }

    /** What is left of [y] after the best straight-line fit on [controls]. */
    fun residuals(y: List<Double>, controls: List<List<Double>>): List<Double> {
        // Orthogonalises one control after another. One that adds nothing new is skipped.
        val basis = mutableListOf<DoubleArray>()
        fun strip(v: DoubleArray) = repeat(2) {
            for (b in basis) { val dot = v.indices.sumOf { v[it] * b[it] }; for (i in v.indices) v[i] -= dot * b[i] }
        }
        for (c in controls) {
            val v = c.toDoubleArray(); val before = sqrt(v.sumOf { it * it })
            strip(v)
            val size = sqrt(v.sumOf { it * it })
            if (size > 1e-8 * before && size > 0) basis += DoubleArray(v.size) { v[it] / size }
        }
        return y.toDoubleArray().also(::strip).toList()
    }
}
