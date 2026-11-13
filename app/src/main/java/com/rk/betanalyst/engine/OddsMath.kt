package com.rk.betanalyst.engine

/**
 * Bookmaker margin removal (basic normalisation). Mirrors margin_free_* in tools/engine_reference.py.
 * Invalid prices (<= 1.0) return null rather than a guess.
 */
object OddsMath {

    /** 1 / X / 2 (or any three-way market): implied probabilities scaled to sum 1. */
    fun marginFree3(a: Double, b: Double, c: Double): DoubleArray? {
        if (a <= 1.0 || b <= 1.0 || c <= 1.0) return null
        val ia = 1.0 / a
        val ib = 1.0 / b
        val ic = 1.0 / c
        val s = ia + ib + ic
        return doubleArrayOf(ia / s, ib / s, ic / s)
    }

    /** Double chance 1X / 12 / X2: each outcome is covered twice, so the three probabilities sum to 2. */
    fun marginFreeDoubleChance(dc1x: Double, dc12: Double, dcx2: Double): DoubleArray? {
        if (dc1x <= 1.0 || dc12 <= 1.0 || dcx2 <= 1.0) return null
        val i1 = 1.0 / dc1x
        val i2 = 1.0 / dc12
        val i3 = 1.0 / dcx2
        val s = i1 + i2 + i3
        return doubleArrayOf(2.0 * i1 / s, 2.0 * i2 / s, 2.0 * i3 / s)
    }

    /** Two-way market (over/under, yes/no): [pOver, pUnder] summing to 1. */
    fun marginFree2(over: Double, under: Double): DoubleArray? {
        if (over <= 1.0 || under <= 1.0) return null
        val io = 1.0 / over
        val iu = 1.0 / under
        val s = io + iu
        return doubleArrayOf(io / s, iu / s)
    }

    /** Sum of implied probabilities; 1.05 means a 5% book margin. */
    fun overround(prices: List<Double>): Double {
        var s = 0.0
        for (p in prices) if (p > 0.0) s += 1.0 / p
        return s
    }

    /** Fair decimal odds 1/p, rounded to 2 decimals and capped at 1000. */
    fun fairOdds(p: Double): Double {
        if (p <= 0.001) return 1000.0
        return Fmt.round2(1.0 / p)
    }
}
