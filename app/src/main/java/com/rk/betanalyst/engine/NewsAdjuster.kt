package com.rk.betanalyst.engine

import com.rk.betanalyst.core.LearnedParams
import com.rk.betanalyst.core.Market
import com.rk.betanalyst.core.NewsInsight
import kotlin.math.abs

/**
 * Applies NewsInsight.adjustments ("MARKET|pick" -> delta) to the engine's probabilities.
 * Mirrors nudge_triplet / triplet_deltas in tools/engine_reference.py.
 *
 *  - Each raw delta is multiplied by insight.confidence (0..1) and by the learned AI trust
 *    (see [trustScale]) and clamped to +-0.05.
 *  - 1/X/2: nudges on "1","X","2" act on that outcome; double-chance nudges act on the complementary
 *    outcome ("DOUBLE_CHANCE|X2" +d == "1" -d). Each outcome change rescales the other two proportionally
 *    (sum stays 1), then the whole change vector is scaled so no outcome moves more than 0.05.
 *    Double chance is then derived from the nudged triplet, so 1X = 1 + X stays exact.
 *  - Two-way markets (totals, BTTS, team goals, corners, cards, ...): net = d(pick) - d(complement),
 *    clamped +-0.05; the pick gets +net, its complement -net.
 *  - Keys are matched case-insensitively on the exact pick strings the engine produces.
 */
class NewsAdjuster(insight: NewsInsight?, trust: Double) {

    companion object {
        const val MAX_NUDGE = 0.05
        const val MIN_TRUST_SAMPLES = 30

        fun key(market: Market, pick: String): String = market.name + "|" + pick.trim().lowercase()

        private fun normaliseKey(raw: String): String {
            val i = raw.indexOf('|')
            if (i < 0) return raw.trim().lowercase()
            return raw.substring(0, i).trim().uppercase() + "|" + raw.substring(i + 1).trim().lowercase()
        }

        /**
         * Trust in AI adjustments learned from settled AI-adjusted picks (calibration key "AI_ADJ:ALL"):
         * actual / predicted hit rate, clamped to 0..1, once there are >= 30 samples; 1.0 before that.
         */
        fun trustScale(params: LearnedParams): Double {
            val r = observedRatio(params) ?: return 1.0
            return r.coerceIn(0.0, 1.0)
        }

        /** actual / predicted over all bins of "AI_ADJ:ALL", or null below 30 samples. */
        fun observedRatio(params: LearnedParams): Double? {
            val c = params.calibration[EngineFlags.AI_CAL_ALL] ?: return null
            var n = 0
            var pred = 0.0
            var act = 0.0
            for (i in c.count.indices) {
                n += c.count[i]
                if (i < c.predicted.size) pred += c.predicted[i]
                if (i < c.actual.size) act += c.actual[i]
            }
            if (n < MIN_TRUST_SAMPLES || pred <= 0.0) return null
            return act / pred
        }

        /** Outcome-by-outcome nudge of (H, D, A), capped so no outcome moves more than [cap]. */
        fun nudgeTriplet(p: DoubleArray, deltas: DoubleArray, cap: Double = MAX_NUDGE): DoubleArray {
            val q = doubleArrayOf(p[0], p[1], p[2])
            for (i in 0 until 3) {
                val d = deltas[i]
                if (d == 0.0) continue
                val old = q[i]
                val nw = (old + d).coerceIn(0.01, 0.98)
                val rest = 1.0 - old
                val newRest = 1.0 - nw
                for (j in 0 until 3) {
                    if (j == i) continue
                    q[j] = if (rest > 0.0) q[j] * newRest / rest else newRest / 2.0
                }
                q[i] = nw
            }
            val delta = doubleArrayOf(q[0] - p[0], q[1] - p[1], q[2] - p[2])
            var m = 0.0
            for (x in delta) if (abs(x) > m) m = abs(x)
            val scale = if (m > cap) cap / m else 1.0
            return doubleArrayOf(p[0] + delta[0] * scale, p[1] + delta[1] * scale, p[2] + delta[2] * scale)
        }
    }

    /** confidence x trust, the factor applied to every raw delta. */
    val scale: Double = if (insight == null) 0.0 else insight.confidence.coerceIn(0.0, 1.0) * trust.coerceIn(0.0, 1.0)

    private val deltas: Map<String, Double>
    private val reasons: Map<String, String>

    /** True once any non-zero nudge has been handed out. */
    var used: Boolean = false
        private set

    init {
        val d = mutableMapOf<String, Double>()
        val r = mutableMapOf<String, String>()
        if (insight != null && scale > 0.0) {
            for (e in insight.adjustments.entries) {
                val v = (e.value * scale).coerceIn(-MAX_NUDGE, MAX_NUDGE)
                if (v.isNaN() || v == 0.0) continue
                val k = normaliseKey(e.key)
                d[k] = v
                val why = insight.adjustmentReasons[e.key]?.trim().orEmpty()
                r[k] = if (why.isNotEmpty()) why else insight.summary.trim().take(160)
            }
        }
        deltas = d
        reasons = r
    }

    val isEmpty: Boolean get() = deltas.isEmpty()

    fun raw(market: Market, pick: String): Double = deltas[key(market, pick)] ?: 0.0

    /** Deltas for (H, D, A) from 1X2 and double-chance keys, each clamped to +-0.05. */
    fun tripletDeltas(): DoubleArray {
        val h = raw(Market.MATCH_RESULT, "1") - raw(Market.DOUBLE_CHANCE, "X2")
        val d = raw(Market.MATCH_RESULT, "X") - raw(Market.DOUBLE_CHANCE, "12")
        val a = raw(Market.MATCH_RESULT, "2") - raw(Market.DOUBLE_CHANCE, "1X")
        return doubleArrayOf(
            h.coerceIn(-MAX_NUDGE, MAX_NUDGE),
            d.coerceIn(-MAX_NUDGE, MAX_NUDGE),
            a.coerceIn(-MAX_NUDGE, MAX_NUDGE),
        )
    }

    /** Net nudge for [pick] of a two-way market whose other side is [complement]. */
    fun pair(market: Market, pick: String, complement: String): Double =
        (raw(market, pick) - raw(market, complement)).coerceIn(-MAX_NUDGE, MAX_NUDGE)

    /** Reason lines ("News: ...") for the given keys; marks the adjuster as used. */
    fun reasonLines(market: Market, picks: List<String>, appliedDelta: Double): List<String> {
        if (abs(appliedDelta) < 1e-4) return emptyList()
        used = true
        val out = mutableListOf<String>()
        for (p in picks) {
            val k = key(market, p)
            val why = reasons[k] ?: continue
            val d = deltas[k] ?: continue
            out.add(EngineFlags.NEWS_PREFIX + why + " (AI_ADJ ${signedPts(d)} on $p, confidence-weighted)")
        }
        if (out.isEmpty()) out.add(EngineFlags.NEWS_PREFIX + "related AI adjustment moved this by ${signedPts(appliedDelta)} (AI_ADJ)")
        return out
    }

    /** Reason lines for anything in the 1X2/double-chance family. */
    fun resultFamilyLines(appliedDelta: Double): List<String> {
        if (abs(appliedDelta) < 1e-4) return emptyList()
        used = true
        val out = mutableListOf<String>()
        for (pair in listOf(
            Pair(Market.MATCH_RESULT, "1"), Pair(Market.MATCH_RESULT, "X"), Pair(Market.MATCH_RESULT, "2"),
            Pair(Market.DOUBLE_CHANCE, "1X"), Pair(Market.DOUBLE_CHANCE, "12"), Pair(Market.DOUBLE_CHANCE, "X2"),
        )) {
            val k = key(pair.first, pair.second)
            val why = reasons[k] ?: continue
            val d = deltas[k] ?: continue
            out.add(EngineFlags.NEWS_PREFIX + why + " (AI_ADJ ${signedPts(d)} on ${pair.second})")
        }
        return out
    }

    private fun signedPts(d: Double): String {
        val pts = Fmt.dec(abs(d) * 100.0, 1)
        return (if (d >= 0.0) "+" else "-") + pts + " pts"
    }
}
