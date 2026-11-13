package com.rk.betanalyst.engine

import kotlin.math.exp
import kotlin.math.pow

/** Count distributions. Mirrors poisson_pmf / nb_pmf / convolve in tools/engine_reference.py. */
object Distributions {

    fun poissonPmf(lambda: Double, maxK: Int): DoubleArray {
        val out = DoubleArray(maxK + 1)
        out[0] = exp(-lambda)
        for (k in 1..maxK) out[k] = out[k - 1] * lambda / k.toDouble()
        return out
    }

    /** Negative binomial with the given mean and size k (variance = mean + mean^2 / k). */
    fun negBinPmf(mean: Double, k: Double, maxX: Int): DoubleArray {
        val out = DoubleArray(maxX + 1)
        val p = k / (k + mean)
        out[0] = p.pow(k)
        for (x in 1..maxX) out[x] = out[x - 1] * (x.toDouble() + k - 1.0) / x.toDouble() * (1.0 - p)
        return out
    }

    fun convolve(a: DoubleArray, b: DoubleArray): DoubleArray {
        val out = DoubleArray(a.size + b.size - 1)
        for (i in a.indices) {
            for (j in b.indices) out[i + j] += a[i] * b[j]
        }
        return out
    }

    /** P(X > line). */
    fun pOver(dist: DoubleArray, line: Double): Double {
        var s = 0.0
        for (x in dist.indices) if (x.toDouble() > line) s += dist[x]
        return s
    }

    /** P(X < line). Computed directly (not 1 - over) so truncation never inflates it. */
    fun pUnder(dist: DoubleArray, line: Double): Double {
        var s = 0.0
        for (x in dist.indices) if (x.toDouble() < line) s += dist[x]
        return s
    }

    /** P(X >= k) for a Poisson(lambda). */
    fun poissonAtLeast(lambda: Double, k: Int): Double {
        if (k <= 0) return 1.0
        val pmf = poissonPmf(lambda, k - 1)
        var s = 0.0
        for (v in pmf) s += v
        return (1.0 - s).coerceIn(0.0, 1.0)
    }
}
