package com.rk.betanalyst.engine.ml

import kotlin.math.exp
import kotlin.math.ln

/** Numeric helpers; identical formulas and operation order to src/engine.py. */
object MlMath {
    const val EPS = 1e-6

    fun clamp(x: Double, lo: Double, hi: Double): Double {
        if (x < lo) return lo
        if (x > hi) return hi
        return x
    }

    fun logit(p: Double): Double {
        val q = clamp(p, EPS, 1.0 - EPS)
        return ln(q / (1.0 - q))
    }

    fun sigmoid(x: Double): Double {
        if (x >= 0.0) return 1.0 / (1.0 + exp(-x))
        val e = exp(x)
        return e / (1.0 + e)
    }

    /** Proportional (multiplicative) de-vig of decimal odds. */
    fun devig(odds: DoubleArray): DoubleArray {
        val inv = DoubleArray(odds.size)
        for (i in odds.indices) inv[i] = 1.0 / odds[i]
        var s = 0.0
        for (v in inv) s += v
        val out = DoubleArray(odds.size)
        for (i in inv.indices) out[i] = inv[i] / s
        return out
    }

    /**
     * Dixon-Coles adjusted Poisson score matrix summary.
     * Returns [P(home win), P(draw), P(away win), P(over 2.5), P(both teams score)].
     */
    fun scoreProbs(lh: Double, la: Double, rho: Double, maxGoals: Int): DoubleArray {
        val ph = DoubleArray(maxGoals + 1)
        val pa = DoubleArray(maxGoals + 1)
        ph[0] = exp(-lh)
        pa[0] = exp(-la)
        for (i in 1..maxGoals) {
            ph[i] = ph[i - 1] * lh / i
            pa[i] = pa[i - 1] * la / i
        }
        var tot = 0.0
        var hw = 0.0
        var dr = 0.0
        var aw = 0.0
        var ov = 0.0
        var bt = 0.0
        for (i in 0..maxGoals) {
            for (j in 0..maxGoals) {
                var p = ph[i] * pa[j]
                var tau = if (i == 0 && j == 0) {
                    1.0 - lh * la * rho
                } else if (i == 0 && j == 1) {
                    1.0 + lh * rho
                } else if (i == 1 && j == 0) {
                    1.0 + la * rho
                } else if (i == 1 && j == 1) {
                    1.0 - rho
                } else {
                    1.0
                }
                if (tau < 0.0) tau = 0.0
                p = p * tau
                tot += p
                if (i > j) hw += p else if (i == j) dr += p else aw += p
                if (i + j >= 3) ov += p
                if (i >= 1 && j >= 1) bt += p
            }
        }
        return doubleArrayOf(hw / tot, dr / tot, aw / tot, ov / tot, bt / tot)
    }

    /** Most likely exact score (for display); same matrix as [scoreProbs]. */
    fun mostLikelyScore(lh: Double, la: Double, rho: Double, maxGoals: Int): IntArray {
        val ph = DoubleArray(maxGoals + 1)
        val pa = DoubleArray(maxGoals + 1)
        ph[0] = exp(-lh)
        pa[0] = exp(-la)
        for (i in 1..maxGoals) {
            ph[i] = ph[i - 1] * lh / i
            pa[i] = pa[i - 1] * la / i
        }
        var best = -1.0
        var bi = 0
        var bj = 0
        for (i in 0..maxGoals) {
            for (j in 0..maxGoals) {
                var tau = 1.0
                if (i == 0 && j == 0) {
                    tau = 1.0 - lh * la * rho
                } else if (i == 0 && j == 1) {
                    tau = 1.0 + lh * rho
                } else if (i == 1 && j == 0) {
                    tau = 1.0 + la * rho
                } else if (i == 1 && j == 1) {
                    tau = 1.0 - rho
                }
                if (tau < 0.0) tau = 0.0
                val p = ph[i] * pa[j] * tau
                if (p > best) { best = p; bi = i; bj = j }
            }
        }
        return intArrayOf(bi, bj)
    }
}
