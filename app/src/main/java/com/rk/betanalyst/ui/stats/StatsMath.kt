package com.rk.betanalyst.ui.stats

import com.rk.betanalyst.core.Bet
import com.rk.betanalyst.core.BetStatus
import com.rk.betanalyst.core.SettledSelection
import com.rk.betanalyst.core.Tournament
import com.rk.betanalyst.ui.common.Fmt
import com.rk.betanalyst.ui.tracker.BetMath

/** Pure statistics for the Stats tab. No Android imports; everything derived from stored bets / settled picks. */

data class GroupRow(
    val label: String,
    val bets: Int,
    val wins: Int,
    val losses: Int,
    val profit: Double,
    val staked: Double,
) {
    val hitRate: Double? get() = if (wins + losses == 0) null else wins.toDouble() / (wins + losses)
    val roi: Double? get() = if (staked <= 0.0) null else profit / staked
}

data class BetStats(
    val settled: Int = 0,
    val pending: Int = 0,
    val wins: Int = 0,
    val losses: Int = 0,
    val profit: Double = 0.0,
    val staked: Double = 0.0,
    val avgOdds: Double? = null,
    val avgPredicted: Double? = null,
    /** > 0: current run of wins, < 0: current run of losses, 0: none. */
    val currentStreak: Int = 0,
    val longestWin: Int = 0,
    val longestLoss: Int = 0,
    val byType: List<GroupRow> = emptyList(),
    val balanceSeries: List<Double> = emptyList(),
) {
    val hitRate: Double? get() = if (wins + losses == 0) null else wins.toDouble() / (wins + losses)
    val roi: Double? get() = if (staked <= 0.0) null else profit / staked
}

/** Bet type from its legs (Bet has no tier field; multis made from builders carry the tier in the description). */
fun betType(b: Bet): String {
    if (b.legs.size <= 1) return "Single"
    if (b.legs.map { it.fixtureId }.distinct().size == 1) return "Same game"
    val d = b.description
    return when {
        Regex("""\bLOW\b""").containsMatchIn(d) -> "Multi, low risk"
        Regex("""\bMEDIUM\b""").containsMatchIn(d) -> "Multi, medium risk"
        Regex("""\bHIGH\b""").containsMatchIn(d) -> "Multi, high risk"
        else -> "Multi"
    }
}

fun betStats(t: Tournament, bets: List<Bet>): BetStats {
    val ordered = bets.sortedBy { it.placedAt }
    val settled = ordered.filter { it.status != BetStatus.PENDING }
    val decided = settled.filter { it.status == BetStatus.WON || it.status == BetStatus.LOST }
    val wins = decided.count { it.status == BetStatus.WON }
    val counted = settled.filter { it.status != BetStatus.VOID }
    val profit = settled.sumOf { BetMath.net(it) }
    val staked = counted.sumOf { it.stake }

    var cur = 0
    var bestW = 0
    var bestL = 0
    decided.forEach { b ->
        cur = if (b.status == BetStatus.WON) {
            if (cur > 0) cur + 1 else 1
        } else {
            if (cur < 0) cur - 1 else -1
        }
        if (cur > bestW) bestW = cur
        if (-cur > bestL) bestL = -cur
    }

    val byType = settled.groupBy { betType(it) }.map { (label, list) ->
        GroupRow(
            label = label,
            bets = list.size,
            wins = list.count { it.status == BetStatus.WON },
            losses = list.count { it.status == BetStatus.LOST },
            profit = list.sumOf { BetMath.net(it) },
            staked = list.filter { it.status != BetStatus.VOID }.sumOf { it.stake },
        )
    }.sortedByDescending { it.bets }

    val preds = decided.mapNotNull { it.modelProbability }
    return BetStats(
        settled = settled.size,
        pending = ordered.count { it.status == BetStatus.PENDING },
        wins = wins,
        losses = decided.size - wins,
        profit = profit,
        staked = staked,
        avgOdds = if (decided.isEmpty()) null else decided.map { it.odds }.average(),
        avgPredicted = if (preds.isEmpty()) null else preds.average(),
        currentStreak = cur,
        longestWin = bestW,
        longestLoss = bestL,
        byType = byType,
        balanceSeries = BetMath.series(t, bets),
    )
}

// ---------------- model accuracy ----------------

data class RollPoint(val hit: Double, val predicted: Double)

data class CalBin(val lo: Double, val hi: Double, val count: Int, val avgPredicted: Double, val actual: Double)

data class BrierRow(val label: String, val score: Double, val n: Int)

/** A Brier comparison on the same items: ours vs another source (market or learning model). */
data class BrierPair(val ours: BrierRow, val other: BrierRow)

data class MarketRow(val label: String, val n: Int, val hitRate: Double, val avgPredicted: Double, val brier: Double)

data class ModelStats(
    val n: Int = 0,
    val hitRate: Double? = null,
    val avgPredicted: Double? = null,
    val brierModel: Double? = null,
    val vsMarket: BrierPair? = null,
    val vsLearned: BrierPair? = null,
    val window: Int = 0,
    val rolling: List<RollPoint> = emptyList(),
    val calibration: List<CalBin> = emptyList(),
    val byMarket: List<MarketRow> = emptyList(),
)

private fun outcome(s: SettledSelection): Double = if (s.won) 1.0 else 0.0

private fun clampP(p: Double): Double = p.coerceIn(0.0, 1.0)

fun brier(items: List<SettledSelection>, p: (SettledSelection) -> Double): Double =
    items.sumOf { val d = clampP(p(it)) - outcome(it); d * d } / items.size

private val CAL_EDGES = listOf(0.0, 0.4, 0.5, 0.6, 0.7, 0.8, 0.9, 1.0001)

fun modelStats(all: List<SettledSelection>): ModelStats {
    val items = all.filter { !it.predicted.isNaN() }.sortedBy { it.settledAt }
    if (items.isEmpty()) return ModelStats()
    val n = items.size

    val withMarket = items.filter { it.marketProbability != null }
    val vsMarket = if (withMarket.isEmpty()) null else BrierPair(
        BrierRow("Our model", brier(withMarket) { it.predicted }, withMarket.size),
        BrierRow("Market", brier(withMarket) { it.marketProbability ?: it.predicted }, withMarket.size),
    )
    val withLearned = items.filter { it.learnedProbability != null }
    val vsLearned = if (withLearned.isEmpty()) null else BrierPair(
        BrierRow("Our model", brier(withLearned) { it.predicted }, withLearned.size),
        BrierRow("Learning model", brier(withLearned) { it.learnedProbability ?: it.predicted }, withLearned.size),
    )

    val window = when {
        n >= 60 -> 20
        n >= 20 -> 10
        else -> 0
    }
    val rolling = if (window == 0) emptyList() else (window - 1 until n).map { end ->
        val slice = items.subList(end - window + 1, end + 1)
        RollPoint(hit = slice.sumOf { outcome(it) } / window, predicted = slice.sumOf { it.predicted } / window)
    }

    val calibration = (0 until CAL_EDGES.size - 1).mapNotNull { i ->
        val lo = CAL_EDGES[i]
        val hi = CAL_EDGES[i + 1]
        val bin = items.filter { it.predicted >= lo && it.predicted < hi }
        if (bin.isEmpty()) null
        else CalBin(lo, minOf(hi, 1.0), bin.size, bin.sumOf { it.predicted } / bin.size, bin.sumOf { outcome(it) } / bin.size)
    }

    val byMarket = items.groupBy { it.market }.map { (m, list) ->
        MarketRow(
            label = Fmt.market(m),
            n = list.size,
            hitRate = list.sumOf { outcome(it) } / list.size,
            avgPredicted = list.sumOf { it.predicted } / list.size,
            brier = brier(list) { it.predicted },
        )
    }.sortedByDescending { it.n }

    return ModelStats(
        n = n,
        hitRate = items.sumOf { outcome(it) } / n,
        avgPredicted = items.sumOf { it.predicted } / n,
        brierModel = brier(items) { it.predicted },
        vsMarket = vsMarket,
        vsLearned = vsLearned,
        window = window,
        rolling = rolling,
        calibration = calibration,
        byMarket = byMarket,
    )
}
