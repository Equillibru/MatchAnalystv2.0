package com.rk.betanalyst.engine

import kotlin.math.max

/**
 * Exact-score probability grid: independent Poisson goals with a Dixon-Coles low-score correction,
 * renormalised, then the diagonal (draws) multiplied by drawInflation and renormalised again.
 * cells[i][j] = P(home scores i, away scores j). Mirrors score_matrix in tools/engine_reference.py.
 */
class ScoreMatrix private constructor(val cells: Array<DoubleArray>) {

    val size: Int get() = cells.size

    fun total(): Double {
        var s = 0.0
        for (row in cells) for (v in row) s += v
        return s
    }

    fun homeWin(): Double {
        var s = 0.0
        for (i in cells.indices) for (j in cells.indices) if (i > j) s += cells[i][j]
        return s
    }

    fun draw(): Double {
        var s = 0.0
        for (i in cells.indices) s += cells[i][i]
        return s
    }

    fun awayWin(): Double {
        var s = 0.0
        for (i in cells.indices) for (j in cells.indices) if (i < j) s += cells[i][j]
        return s
    }

    fun totalOver(line: Double): Double {
        var s = 0.0
        for (i in cells.indices) for (j in cells.indices) if ((i + j).toDouble() > line) s += cells[i][j]
        return s
    }

    fun totalUnder(line: Double): Double {
        var s = 0.0
        for (i in cells.indices) for (j in cells.indices) if ((i + j).toDouble() < line) s += cells[i][j]
        return s
    }

    fun btts(): Double {
        var s = 0.0
        for (i in 1 until cells.size) for (j in 1 until cells.size) s += cells[i][j]
        return s
    }

    fun teamOver(home: Boolean, line: Double): Double {
        var s = 0.0
        for (i in cells.indices) for (j in cells.indices) {
            val goals = if (home) i else j
            if (goals.toDouble() > line) s += cells[i][j]
        }
        return s
    }

    fun teamUnder(home: Boolean, line: Double): Double {
        var s = 0.0
        for (i in cells.indices) for (j in cells.indices) {
            val goals = if (home) i else j
            if (goals.toDouble() < line) s += cells[i][j]
        }
        return s
    }

    companion object {
        const val DEFAULT_RHO = -0.10
        const val MAX_GOALS = 10

        fun tau(i: Int, j: Int, lh: Double, la: Double, rho: Double): Double {
            if (i == 0 && j == 0) return 1.0 - lh * la * rho
            if (i == 0 && j == 1) return 1.0 + lh * rho
            if (i == 1 && j == 0) return 1.0 + la * rho
            if (i == 1 && j == 1) return 1.0 - rho
            return 1.0
        }

        fun build(
            lambdaHome: Double,
            lambdaAway: Double,
            rho: Double = DEFAULT_RHO,
            drawInflation: Double = 1.0,
            maxGoals: Int = MAX_GOALS,
        ): ScoreMatrix {
            val n = maxGoals + 1
            val ph = Distributions.poissonPmf(lambdaHome, maxGoals)
            val pa = Distributions.poissonPmf(lambdaAway, maxGoals)
            val m = Array(n) { DoubleArray(n) }
            var s = 0.0
            for (i in 0 until n) {
                for (j in 0 until n) {
                    val v = max(0.0, ph[i] * pa[j] * tau(i, j, lambdaHome, lambdaAway, rho))
                    m[i][j] = v
                    s += v
                }
            }
            for (i in 0 until n) for (j in 0 until n) m[i][j] = m[i][j] / s
            val infl = if (drawInflation > 0.0) drawInflation else 1.0
            for (i in 0 until n) m[i][i] = m[i][i] * infl
            var s2 = 0.0
            for (i in 0 until n) for (j in 0 until n) s2 += m[i][j]
            for (i in 0 until n) for (j in 0 until n) m[i][j] = m[i][j] / s2
            return ScoreMatrix(m)
        }
    }
}
