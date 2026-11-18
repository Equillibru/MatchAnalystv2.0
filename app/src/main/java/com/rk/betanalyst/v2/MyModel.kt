package com.rk.betanalyst.v2

import com.rk.betanalyst.engine.ml.MlEngine
import com.rk.betanalyst.engine.ml.MlOdds
import com.rk.betanalyst.engine.ml.MlProbs
import com.rk.betanalyst.engine.ml.MlSettledMatch
import java.time.OffsetDateTime
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * "My model" (Option A of HYBRID_OPTIONS, wording of COPY C27 / FORECAST_LABELS).
 *
 * The v1.3 learning model (engine.ml) runs on the phone, learns from finished matches read from the server and is shown
 * beside the Shared forecast. Its numbers are for information only: nothing in this file or in [SupabaseApi] sends them
 * anywhere, and nothing prices a bet from them.
 */

/** Competition columns the server stores, as read from `competitions`. */
data class ServerCompetition(
    val name: String,
    val footballDataCode: String?,
    val oddsSportKey: String?,
    val pilotStatus: String?,
    /** `competitions.display_order` (smallint, ascending) when the server has it (migration 0006); null before. */
    val displayOrder: Int? = null,
)

/** The server's derived `market` odds row (decimal odds, margin 0). Any price may be missing. */
data class ServerOdds(
    val home: Double?, val draw: Double?, val away: Double?,
    val over25: Double?, val under25: Double?,
    val fetchedAt: String? = null,
    val lastSeenAt: String? = null,
    val bttsYes: Double? = null, val bttsNo: Double? = null,
    val dc1X: Double? = null, val dcX2: Double? = null, val dc12: Double? = null,
)

/** A finished fixture with its 90-minute score, as read from the server. */
data class SettledFixture(
    val id: Long,
    val kickoffAt: String,
    val competition: ServerCompetition?,
    val homeName: String,
    val awayName: String,
    val homeGoals: Int,
    val awayGoals: Int,
    val stage: String?,
    val scoreBasis: String?,
    val odds: ServerOdds? = null,
)

sealed interface CompMapping {
    /** [limited] is true when the server marks the competition "limited" in the pilot. */
    data class Covered(val code: String, val limited: Boolean) : CompMapping
    object NotCovered : CompMapping
    /** Provider identifiers disagree or are missing: do not guess. */
    object Uncertain : CompMapping
}

sealed interface MyModelResult {
    data class Ready(val probs: MlProbs, val limited: Boolean, val usedOdds: Boolean) : MyModelResult
    object NotCovered : MyModelResult
    object TeamNotMatched : MyModelResult
    /** Mapping uncertain or the model failed for this match. */
    object Unavailable : MyModelResult
}

/** Maps server fixtures (names, provider codes) to what the on-device model expects. Conservative by design. */
class MyModelMapper(private val engine: MlEngine) {

    /**
     * Server competition to model code. Every identifier the server has (football-data code, Odds API sport key, name) that
     * the model knows must give the same code; none known means not covered; a disagreement means uncertain.
     * 'out' competitions and Romania (the model has seed values only, no feed) are not covered.
     */
    fun competition(c: ServerCompetition?): CompMapping {
        if (c == null) return CompMapping.Uncertain
        if (c.pilotStatus == "out") return CompMapping.NotCovered
        val ids = listOfNotNull(c.footballDataCode, c.oddsSportKey, c.name).filter { it.isNotBlank() }
        val codes = ids.mapNotNull { engine.knownCompetition(it) }.toSet()
        if (codes.isEmpty()) return CompMapping.NotCovered
        if (codes.size > 1) return CompMapping.Uncertain
        val code = codes.first()
        if (code in NOT_COVERED_CODES) return CompMapping.NotCovered
        return CompMapping.Covered(code, limited = c.pilotStatus == "limited")
    }

    /** Neutral venue rule of v1.3 (only finals). */
    private fun neutral(stage: String?) = stage?.equals("FINAL", ignoreCase = true) == true

    private fun epochDay(iso: String): Long? = try {
        Math.floorDiv(OffsetDateTime.parse(iso).toInstant().epochSecond, 86_400L)
    } catch (e: Exception) { null }

    fun toMlOdds(o: ServerOdds?): MlOdds? {
        if (o == null) return null
        if (o.home == null && o.over25 == null) return null
        return MlOdds(home = o.home, draw = o.draw, away = o.away, over25 = o.over25, under25 = o.under25)
    }

    /** Odds older than this are not given to the model as "the market" for an upcoming match. */
    private fun fresh(o: ServerOdds?, nowMs: Long): ServerOdds? {
        if (o == null) return null
        val seen = try { OffsetDateTime.parse(o.lastSeenAt ?: o.fetchedAt ?: return null).toInstant().toEpochMilli() } catch (e: Exception) { return null }
        return if (nowMs - seen <= ODDS_MAX_AGE_MS) o else null
    }

    fun forecast(f: FixtureWithForecast, nowMs: Long): MyModelResult {
        val cm = competition(f.competitionInfo)
        val comp = when (cm) {
            is CompMapping.Covered -> cm
            CompMapping.NotCovered -> return MyModelResult.NotCovered
            CompMapping.Uncertain -> return MyModelResult.Unavailable
        }
        val day = epochDay(f.kickoffAt) ?: return MyModelResult.Unavailable
        val hk = engine.resolveTeamExact(f.homeName, comp.code) ?: return MyModelResult.TeamNotMatched
        val ak = engine.resolveTeamExact(f.awayName, comp.code) ?: return MyModelResult.TeamNotMatched
        if (hk == ak) return MyModelResult.TeamNotMatched
        val odds = toMlOdds(fresh(f.odds, nowMs))
        val p = try {
            engine.predict(f.homeName, f.awayName, comp.code, odds, day, neutral(f.stage))
        } catch (e: Exception) { return MyModelResult.Unavailable }
        if (p.homeKey != hk || p.awayKey != ak) return MyModelResult.TeamNotMatched
        // Same choice as v1.3: the market-blended set when 1X2 prices were available, else the model-only set.
        val probs = if (p.market1x2 != null) p.final else p.modelOnly
        return MyModelResult.Ready(probs, comp.limited, usedOdds = p.market1x2 != null)
    }

    /** A finished server fixture as a learning example, or null when anything about it is uncertain. */
    fun settled(s: SettledFixture): MlSettledMatch? {
        val comp = competition(s.competition) as? CompMapping.Covered ?: return null
        if (s.scoreBasis == "unverified") return null
        val day = epochDay(s.kickoffAt) ?: return null
        val hk = engine.resolveTeamExact(s.homeName, comp.code) ?: return null
        val ak = engine.resolveTeamExact(s.awayName, comp.code) ?: return null
        if (hk == ak) return null
        return MlSettledMatch(
            home = s.homeName, away = s.awayName, competition = comp.code, epochDay = day,
            homeGoals = s.homeGoals, awayGoals = s.awayGoals, neutral = neutral(s.stage),
            odds = toMlOdds(s.odds), matchId = "sv:${s.id}",
        )
    }

    companion object {
        /** Seed values only and no results feed in the pilot. */
        val NOT_COVERED_CODES = setOf("RO1")
        const val ODDS_MAX_AGE_MS = 48L * 3_600_000L
    }
}

/** The 5-point neutral disagreement sentences of C27. Pure text, no colour or ordering by size. */
object MyModelText {
    const val THRESHOLD_POINTS = 5

    const val LABEL = "My model"
    const val EXPLAINER = "Learns on this phone from finished matches. Not used for prices."
    const val UNDER_BOTH = "Bets are priced from the shared forecast."
    const val NOT_COVERED = "My model does not cover this competition."
    const val LIMITED = "Limited data here. Treat as rough."
    const val TEAM_NOT_MATCHED = "My model could not match one of these teams."
    const val NOT_AVAILABLE = "My model is not available right now."
    /** Not in C27 (flagged in the handoff): the mapping of this match is uncertain. */
    const val NOT_AVAILABLE_FOR_MATCH = "My model is not available for this match."
    fun catchingUp(n: Int) = "My model is catching up on $n finished matches."
    fun learnedFrom(n: Int) = "Learned from $n matches."

    private fun points(p: Double) = (p * 100).roundToInt()

    /**
     * One sentence per outcome (fixed order: home, draw, away, over 2.5, both teams to score) whose rounded percentages
     * differ by [THRESHOLD_POINTS] or more. Compares the numbers as displayed, so the sentence always matches the rows.
     */
    fun disagreements(shared: SharedForecast, mine: MlProbs): List<String> {
        val rows = listOf(
            Triple("Home win", shared.home, mine.home),
            Triple("Draw", shared.draw, mine.draw),
            Triple("Away win", shared.away, mine.away),
            Triple("Over 2.5 goals", shared.over25, mine.over25),
            Triple("Both teams to score", shared.bttsYes, mine.bttsYes),
        )
        val out = ArrayList<String>()
        for ((name, s, m) in rows) {
            if (s == null) continue
            val diff = points(m) - points(s)
            if (abs(diff) < THRESHOLD_POINTS) continue
            val dir = if (diff > 0) "higher" else "lower"
            out.add("My model is ${abs(diff)} points $dir than the shared forecast for $name.")
        }
        return out
    }

    /**
     * The single neutral gap line of the Matches card (redesign): the 1X2 outcome where My model and the Shared
     * forecast differ most, only when the rounded gap is [THRESHOLD_POINTS] or more. "Gap: +7 points on Away win";
     * the sign is My model minus Shared forecast. Null otherwise.
     */
    fun gapLine(shared: SharedForecast, mine: MlProbs): String? {
        val rows = listOf(
            Triple("Home win", shared.home, mine.home),
            Triple("Draw", shared.draw, mine.draw),
            Triple("Away win", shared.away, mine.away),
        )
        var best: Pair<String, Int>? = null
        for ((name, s, m) in rows) {
            if (s == null) continue
            val diff = points(m) - points(s)
            if (abs(diff) < THRESHOLD_POINTS) continue
            if (best == null || abs(diff) > abs(best.second)) best = name to diff
        }
        val b = best ?: return null
        val sign = if (b.second > 0) "+" else "\u2212"
        return "Gap: $sign${abs(b.second)} points on ${b.first}"
    }

    const val GAP_HELP = "The gap is how far My model is from the Shared forecast, in percentage points. " +
        "A plus means My model gives that outcome a higher chance. It is not a recommendation, and either estimate can be wrong."

    /** "Odds 9 h old" only when the stored odds are older than 6 hours; null otherwise (no tag). */
    fun staleOddsTag(odds: ServerOdds?, nowMs: Long): String? {
        val seen = try {
            OffsetDateTime.parse(odds?.lastSeenAt ?: odds?.fetchedAt ?: return null).toInstant().toEpochMilli()
        } catch (e: Exception) { return null }
        val hours = (nowMs - seen) / 3_600_000L
        return if (hours > 6) "Odds $hours h old" else null
    }
}
