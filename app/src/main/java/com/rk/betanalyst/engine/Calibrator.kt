package com.rk.betanalyst.engine

import com.rk.betanalyst.core.Calibration

/**
 * Per-market calibration bins (LearnedParams.calibration[market.name]).
 * adjust(): when the bin holding p has >= 20 samples, move p toward p * actual/predicted, weighted by
 * n/(n+20) and capped at +-10 points. Mirrors calibrate() in tools/engine_reference.py.
 */
object Calibrator {
    const val MIN_SAMPLES = 20
    const val MAX_SHIFT = 0.10

    private fun usableBins(c: Calibration): Int {
        val a = minOf(c.bins.size - 1, c.predicted.size)
        val b = minOf(c.actual.size, c.count.size)
        return minOf(a, b)
    }

    /** Index of the bin holding p, or -1 when the calibration object is malformed. */
    fun binIndex(c: Calibration, p: Double): Int {
        val n = usableBins(c)
        if (n <= 0) return -1
        for (i in 0 until n) {
            if (p >= c.bins[i] && p < c.bins[i + 1]) return i
        }
        return if (p >= c.bins[n]) n - 1 else 0
    }

    fun adjust(p: Double, c: Calibration?): Double {
        if (c == null) return p
        val i = binIndex(c, p)
        if (i < 0) return p
        val count = c.count[i]
        val predicted = c.predicted[i]
        if (count < MIN_SAMPLES || predicted <= 0.0) return p
        val ratio = c.actual[i] / predicted
        val target = p * ratio
        var shift = (target - p) * count.toDouble() / (count.toDouble() + 20.0)
        shift = shift.coerceIn(-MAX_SHIFT, MAX_SHIFT)
        return (p + shift).coerceIn(0.01, 0.99)
    }

    fun add(c: Calibration, p: Double, won: Boolean): Calibration {
        val base = if (usableBins(c) > 0) c else Calibration()
        val i = binIndex(base, p)
        if (i < 0) return base
        val predicted = base.predicted.toMutableList()
        val actual = base.actual.toMutableList()
        val count = base.count.toMutableList()
        predicted[i] = predicted[i] + p
        actual[i] = actual[i] + (if (won) 1.0 else 0.0)
        count[i] = count[i] + 1
        return base.copy(predicted = predicted, actual = actual, count = count)
    }
}
