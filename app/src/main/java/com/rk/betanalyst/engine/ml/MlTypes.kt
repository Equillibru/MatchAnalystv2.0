package com.rk.betanalyst.engine.ml

/** Persistence boundary: the app stores one JSON string (e.g. in Room / DataStore / SharedPreferences). */
interface MlStateStore {
    fun load(): String?
    fun save(json: String)
}

/** Decimal odds offered for a fixture. Any field may be null; a market is used only if complete and all odds > 1. */
data class MlOdds(
    val home: Double? = null,
    val draw: Double? = null,
    val away: Double? = null,
    val over25: Double? = null,
    val under25: Double? = null
) {
    internal fun oneXTwo(): DoubleArray? {
        val h = home ?: return null
        val d = draw ?: return null
        val a = away ?: return null
        if (h <= 1.0 || d <= 1.0 || a <= 1.0) return null
        return doubleArrayOf(h, d, a)
    }

    internal fun overUnder(): DoubleArray? {
        val o = over25 ?: return null
        val u = under25 ?: return null
        if (o <= 1.0 || u <= 1.0) return null
        return doubleArrayOf(o, u)
    }
}

/** A full probability set. All derived markets come from home/draw/away/over25/bttsYes. */
data class MlProbs(
    val home: Double,
    val draw: Double,
    val away: Double,
    val over25: Double,
    val bttsYes: Double
) {
    val under25: Double get() = 1.0 - over25
    val bttsNo: Double get() = 1.0 - bttsYes
    val dc1X: Double get() = home + draw
    val dcX2: Double get() = draw + away
    val dc12: Double get() = home + away

    /** Fair (zero-margin) decimal odds for a probability. */
    fun fairOdds(p: Double): Double = if (p > 0.0) 1.0 / p else Double.POSITIVE_INFINITY

    internal companion object {
        fun of(a: DoubleArray): MlProbs = MlProbs(a[0], a[1], a[2], a[3], a[4])
    }
}

/** Expected value of a 1-unit stake at decimal [odds] given win probability [prob]: prob * odds - 1. */
fun mlExpectedValue(prob: Double, odds: Double): Double = prob * odds - 1.0

/** One priced selection with its EV under the engine's final probability. */
data class MlValue(
    val market: String,      // "1X2" or "OU2.5"
    val selection: String,   // "1","X","2","Over","Under"
    val probability: Double, // engine final probability
    val marketProbability: Double, // de-vigged bookmaker probability
    val odds: Double,
    val expectedValue: Double, // probability * odds - 1
    val isValue: Boolean       // expectedValue > MlEngine.valueThreshold
)

data class MlPrediction(
    val competition: String,      // canonical competition code (E0, UCL, INT_NL, ...)
    val homeKey: String,          // resolved team key "<pool>|<normalized name>"
    val awayKey: String,
    val homeKnown: Boolean,       // false => cold-start prior was used
    val awayKnown: Boolean,
    val lambdaHome: Double,       // expected goals
    val lambdaAway: Double,
    val mostLikelyScore: String,  // e.g. "1-0"
    val raw: MlProbs,             // ratings layer only (Dixon-Coles Poisson)
    val modelOnly: MlProbs,       // learning layer without market information
    val final: MlProbs,           // learning layer incl. market blend when odds were given (== modelOnly otherwise)
    val market1x2: DoubleArray?,  // de-vigged [home, draw, away] or null
    val marketOver25: Double?,    // de-vigged P(over 2.5) or null
    val values: List<MlValue>,
    val reasons: List<String>
)

data class MlSettledMatch(
    val home: String,
    val away: String,
    val competition: String,
    val epochDay: Long,           // java.time.LocalDate.toEpochDay() of kick-off
    val homeGoals: Int,           // 90-minute score
    val awayGoals: Int,
    val neutral: Boolean = false,
    val odds: MlOdds? = null,     // pre-match odds if known (improves the market-blend learning)
    val matchId: String? = null   // optional; duplicates are ignored if given
)
