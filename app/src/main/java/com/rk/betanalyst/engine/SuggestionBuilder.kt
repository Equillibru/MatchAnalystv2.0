package com.rk.betanalyst.engine

import com.rk.betanalyst.core.Builder
import com.rk.betanalyst.core.BuilderPreferences
import com.rk.betanalyst.core.Market
import com.rk.betanalyst.core.MatchAnalysis
import com.rk.betanalyst.core.ScanRequest
import com.rk.betanalyst.core.Selection
import com.rk.betanalyst.core.SuggestionSet
import com.rk.betanalyst.core.Tier
import com.rk.betanalyst.core.TournamentRules
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.min

/**
 * Builds the three-part SuggestionSet.
 *  - Single: 1, 2, 1X or X2 with a real bookmaker price > minSingleOdds (<= maxSingleOdds when set), from
 *    non-excluded matches. Ranked by probability in 2-point buckets, then double chance first (when
 *    preferDoubleChance), then efficiency ln(odds) / -ln(p). Alternatives: next two, other fixtures first.
 *  - Multi builders (LOW/MEDIUM/HIGH): [BuilderOptimiser.bestMulti] maximises the combined probability subject to
 *    combined odds >= the tier target (BuilderPreferences low/medium/highTargetOdds), 2..maxLegs legs, priced legs
 *    only, one leg per match when onePerMatchInMulti, corners/player props only when allowCornersAndProps.
 *    Candidates per match: top 6 priced legs by efficiency. Preference weights (score only, never the reported
 *    probability): edge x1.03; LOW_INFO match x0.97; straight win (1/2) in a DRAW_RISK match x0.97;
 *    DEAD_RUBBER match x0.98.
 *  - Same-game builder: the top 3 non-excluded fixtures by information are searched with
 *    [BuilderOptimiser.bestSameGame] (3-5 legs, fair-price legs allowed, joint probability from [Correlation],
 *    fair odds 1/joint in 2.0..4.0); the best in-range result wins.
 *  - One note per builder: "<title> — EV +x% at fair probability; rationale: ...".
 */
internal class SuggestionBuilder(private val optimiser: BuilderOptimiser = BuilderOptimiser()) {

    companion object {
        const val SGB_MIN_LEGS = 3
        const val SGB_MAX_LEGS = 5
        const val SGB_MIN_FAIR_ODDS = 2.0
        const val SGB_MAX_FAIR_ODDS = 4.0
        const val SGB_MIN_P = 0.45
        const val SGB_MAX_P = 0.95
        const val MULTI_MIN_LEGS = 2
        const val MULTI_CANDIDATES_PER_MATCH = 6
        const val EDGE_BONUS = 1.03
        const val LOW_INFO_PENALTY = 0.97
        const val DRAW_RISK_PENALTY = 0.97
        const val DEAD_RUBBER_PENALTY = 0.98

        val PROP_MARKETS: Set<Market> = setOf(
            Market.CORNERS_TOTAL, Market.TEAM_CORNERS, Market.PLAYER_SHOTS_ON_TARGET, Market.PLAYER_SCORE_OR_ASSIST,
        )
    }

    fun build(
        request: ScanRequest,
        analyses: List<MatchAnalysis>,
        rules: TournamentRules,
        balance: Double,
        now: Long,
    ): SuggestionSet {
        val notes = mutableListOf<String>()
        val ids = request.fixtureIds.toSet()
        val wanted = if (ids.isEmpty()) analyses else analyses.filter { ids.contains(it.fixture.id) }
        val usable = wanted.filter { !it.excluded }
            .sortedWith(compareByDescending<MatchAnalysis> { infoScore(it) }.thenBy { it.fixture.kickoff })
        val prefs = request.builderPreferences
        val flagsByFixture = mutableMapOf<String, List<String>>()
        for (a in wanted) flagsByFixture[a.fixture.id] = a.flags
        val weight: (Selection) -> Double = { s -> legWeight(s, flagsByFixture[s.fixtureId] ?: emptyList()) }

        if (wanted.isEmpty()) notes.add("No fixtures were analysed for this request — nothing to suggest.")
        for (a in wanted) {
            val label = "${a.fixture.home.name} v ${a.fixture.away.name}"
            if (a.excluded) {
                val why = a.flags.filter { it == EngineFlags.COACH_CHANGE || it == EngineFlags.DERBY }
                    .joinToString("; ") { "${it}: ${EngineFlags.describe(it)}" }
                notes.add("Skipped $label: $why.")
            } else if (a.flags.contains(EngineFlags.LOW_INFO)) {
                notes.add("Limited data for $label (LOW_INFO: few recent matches or no odds) — treat its numbers with caution.")
            }
            if (!a.excluded && a.flags.contains(EngineFlags.AI_ADJ)) {
                notes.add("$label: probabilities include AI news adjustments (AI_ADJ, see the 'News:' reasons).")
            }
        }

        // ---- 1. single
        var single: Selection? = null
        var alternatives: List<Selection> = emptyList()
        if (request.wantSingle) {
            val ranked = rankSingles(usable, rules)
            single = ranked.firstOrNull()?.let { markBelowBreakEven(it) }
            alternatives = pickAlternatives(ranked, ranked.firstOrNull()).map { markBelowBreakEven(it) }
            val s = single
            if (s != null && s.flags.contains(EngineFlags.BELOW_BREAK_EVEN)) {
                notes.add("No value single: every 1/2/1X/X2 price above ${Fmt.odds(rules.minSingleOdds)} is below break-even by the model. " +
                    "The single shown is the best value available (${String.format(java.util.Locale.US, "%+.0f", expectedValue(s) * 100.0)}% expected return) — treat it as a weak pick.")
            }
            if (s == null) {
                val maxOdds = rules.maxSingleOdds
                val ceiling = if (maxOdds != null) " and at most ${Fmt.odds(maxOdds)}" else ""
                notes.add("No single: no 1/2/1X/X2 selection with a known bookmaker price above ${Fmt.odds(rules.minSingleOdds)}$ceiling.")
                if (usable.isNotEmpty() && usable.none { a -> a.selections.any { it.market == Market.DOUBLE_CHANCE && it.odds != null } }) {
                    notes.add("No double-chance prices were available; double chance only appears with fair odds, which cannot be checked against the odds floor.")
                }
            } else if (s.edge) {
                notes.add("Single ${s.matchLabel} ${s.pick}: model ${Fmt.pct(s.modelProbability)} vs bookmaker ${Fmt.pct(s.marketProbability ?: 0.0)} — a small edge backed by the reasons listed.")
            } else {
                val mp = s.marketProbability
                val vs = if (mp != null) " vs bookmaker ${Fmt.pct(mp)}" else ""
                notes.add("Single ${s.matchLabel} ${s.pick}: fair price, no edge (model ${Fmt.pct(s.modelProbability)}$vs) — chosen as the most likely qualifying outcome, not as value.")
            }
        }

        // ---- 2. same-game builder
        var sameGame: Builder? = null
        if (request.wantSameGameBuilder) {
            val r = bestSameGameBuilder(usable, prefs, weight)
            if (r == null) {
                notes.add("No same-game builder: no eligible match had 3 compatible legs between 45% and 95%.")
            } else {
                sameGame = r.first
                notes.add(r.second)
                notes.add("Builders: the bookmaker's builder price is usually below the product of single prices shown; compare with the fair odds ${Fmt.odds(1.0 / r.first.combinedProbability)}.")
            }
        }

        // ---- 3. multi builders
        val multis = mutableListOf<Builder>()
        if (request.wantMultiBuilders) {
            val targets = listOf(
                Pair(Tier.LOW, prefs.lowTargetOdds),
                Pair(Tier.MEDIUM, prefs.mediumTargetOdds),
                Pair(Tier.HIGH, prefs.highTargetOdds),
            )
            for (t in targets) {
                val r = multiBuilder(usable, t.first, t.second, prefs, weight)
                if (r == null) {
                    notes.add("No ${t.first.name} multi: odds ${Fmt.odds(t.second)} cannot be reached with at most ${maxLegs(prefs)} priced legs from ${usable.size} eligible matches.")
                } else {
                    multis.add(r.first)
                    notes.add(r.second)
                }
            }
            if (multis.isNotEmpty()) {
                notes.add("Builders: every extra leg adds roughly one bookmaker margin (about 5%); long multis are poor value even when each leg looks fair.")
            }
        }

        val allLegs = mutableListOf<Selection>()
        val chosenSingle = single
        if (chosenSingle != null) allLegs.add(chosenSingle)
        val sg = sameGame
        if (sg != null) allLegs.addAll(sg.legs)
        for (b in multis) allLegs.addAll(b.legs)
        if (allLegs.any { it.odds == null }) {
            notes.add("Legs without a bookmaker price show fair odds (1/probability); the real price is unknown and is usually lower.")
        }
        if (allLegs.isNotEmpty()) {
            notes.add("Odds move: prices were fetched at scan time — re-check before placing and skip any single that drops to ${Fmt.odds(rules.minSingleOdds)} or below.")
        }

        val risk = riskPreference(request.instruction)
        if (risk == "safe") notes.add("Safe mode requested: stick to the single or the LOW multi.")
        if (risk == "high") {
            val high = multis.firstOrNull { it.tier == Tier.HIGH }
            if (high != null) notes.add("High risk requested: the HIGH multi wins about ${Fmt.pct(high.combinedProbability)} of the time — expect to lose it most weeks.")
        }

        notes.addAll(Staking.notes(balance, rules))

        return SuggestionSet(
            scanRequestId = request.id,
            tournamentId = request.tournamentId,
            createdAt = now,
            single = single,
            singleAlternatives = alternatives,
            sameGameBuilder = sameGame,
            multiBuilders = multis,
            stakeSuggestion = Staking.stake(balance, rules),
            notes = notes.distinct(),
        )
    }

    // ------------------------------------------------------------------ single

    fun rankSingles(usable: List<MatchAnalysis>, rules: TournamentRules): List<Selection> {
        val cands = mutableListOf<Selection>()
        for (a in usable) {
            for (s in a.selections) {
                val isStraight = s.market == Market.MATCH_RESULT && (s.pick == "1" || s.pick == "2")
                val isDc = s.market == Market.DOUBLE_CHANCE && (s.pick == "1X" || s.pick == "X2")
                if (!isStraight && !isDc) continue
                val o = s.odds ?: continue
                if (o <= rules.minSingleOdds) continue
                val maxOdds = rules.maxSingleOdds
                if (maxOdds != null && o > maxOdds) continue
                cands.add(s)
            }
        }
        val prefer = rules.preferDoubleChance
        // v1.3 (user decision): picks at or above break-even (EV >= 0) always rank first, in the usual order.
        // When none is at break-even, the best-value pick comes first and is marked BELOW_BREAK_EVEN in suggest().
        val positive = cands.filter { expectedValue(it) >= 0.0 }
            .sortedWith(Comparator<Selection> { x, y -> compareSingles(x, y, prefer) })
        val negative = cands.filter { expectedValue(it) < 0.0 }
            .sortedWith(Comparator<Selection> { x, y -> expectedValue(y).compareTo(expectedValue(x)) })
        return positive + negative
    }

    /** Expected return per unit staked at the bookmaker price: p * odds - 1 (fair odds when no price). */
    fun expectedValue(s: Selection): Double {
        val o = s.odds ?: s.fairOdds
        return s.modelProbability * o - 1.0
    }

    /** Adds the BELOW_BREAK_EVEN flag and a plain-words risk line when the pick's expected value is negative. */
    fun markBelowBreakEven(s: Selection): Selection {
        val o = s.odds ?: return s
        val ev = expectedValue(s)
        if (ev >= 0.0) return s
        if (s.flags.contains(EngineFlags.BELOW_BREAK_EVEN)) return s
        val needed = 100.0 / o
        val line = "${EngineFlags.BELOW_BREAK_EVEN}: odds ${Fmt.odds(o)} need " +
            "${String.format(java.util.Locale.US, "%.1f", needed)}% to break even; model gives " +
            "${String.format(java.util.Locale.US, "%.1f", s.modelProbability * 100.0)}% " +
            "(expected return ${String.format(java.util.Locale.US, "%+.0f", ev * 100.0)}%)."
        return s.copy(flags = s.flags + EngineFlags.BELOW_BREAK_EVEN, risks = s.risks + line)
    }

    private fun compareSingles(x: Selection, y: Selection, preferDc: Boolean): Int {
        val bx = floor(x.modelProbability * 50.0).toInt()
        val by = floor(y.modelProbability * 50.0).toInt()
        if (bx != by) return by.compareTo(bx)
        if (preferDc) {
            val dx = if (x.market == Market.DOUBLE_CHANCE) 1 else 0
            val dy = if (y.market == Market.DOUBLE_CHANCE) 1 else 0
            if (dx != dy) return dy.compareTo(dx)
        }
        return efficiency(y).compareTo(efficiency(x))
    }

    /** ln(odds) / -ln(p): log-return per unit of log-risk. Higher is better (1.0 = fair price). */
    fun efficiency(s: Selection): Double {
        val o = s.odds ?: s.fairOdds
        val p = s.modelProbability.coerceIn(0.001, 0.999)
        return ln(o) / -ln(p)
    }

    private fun pickAlternatives(ranked: List<Selection>, single: Selection?): List<Selection> {
        if (single == null) return emptyList()
        val out = mutableListOf<Selection>()
        val usedFixtures = mutableSetOf(single.fixtureId)
        for (s in ranked) {
            if (out.size >= 2) break
            if (usedFixtures.contains(s.fixtureId)) continue
            out.add(s)
            usedFixtures.add(s.fixtureId)
        }
        for (s in ranked) {
            if (out.size >= 2) break
            if (s === single || out.contains(s)) continue
            out.add(s)
        }
        return out
    }

    // ------------------------------------------------------------------ weights / scores

    fun infoScore(a: MatchAnalysis): Double {
        val priced = a.selections.count { it.marketProbability != null }
        val markets = a.selections.map { it.market }.distinct().size
        var s = markets * 2.0 + min(priced, 20) * 0.5
        if (a.flags.contains(EngineFlags.LOW_INFO)) s -= 10.0
        if (a.flags.contains(EngineFlags.MISSING_KEY_PLAYERS)) s -= 2.0
        return s
    }

    /** Preference factor used only for ranking legs (documented in the class KDoc). */
    fun legWeight(s: Selection, flags: List<String>): Double {
        var w = 1.0
        if (s.edge) w *= EDGE_BONUS
        if (flags.contains(EngineFlags.LOW_INFO)) w *= LOW_INFO_PENALTY
        val straight = s.market == Market.MATCH_RESULT && (s.pick == "1" || s.pick == "2")
        if (straight && flags.contains(EngineFlags.DRAW_RISK)) w *= DRAW_RISK_PENALTY
        if (flags.contains(EngineFlags.DEAD_RUBBER)) w *= DEAD_RUBBER_PENALTY
        return w
    }

    private fun marketAllowed(m: Market, prefs: BuilderPreferences): Boolean =
        prefs.allowCornersAndProps || !PROP_MARKETS.contains(m)

    private fun maxLegs(prefs: BuilderPreferences): Int = prefs.maxLegs.coerceIn(MULTI_MIN_LEGS, 12)

    // ------------------------------------------------------------------ same-game builder

    private fun bestSameGameBuilder(
        usable: List<MatchAnalysis>,
        prefs: BuilderPreferences,
        weight: (Selection) -> Double,
    ): Pair<Builder, String>? {
        var best: OptimisedLegs? = null
        var bestInRange = false
        var bestAnalysis: MatchAnalysis? = null
        for (a in usable.take(3)) {
            val cands = a.selections.filter {
                marketAllowed(it.market, prefs) && it.modelProbability >= SGB_MIN_P && it.modelProbability <= SGB_MAX_P
            }
            val r = optimiser.bestSameGame(cands, SGB_MIN_LEGS, SGB_MAX_LEGS, SGB_MIN_FAIR_ODDS, SGB_MAX_FAIR_ODDS, weight) ?: continue
            val fair = 1.0 / r.probability
            val inRange = fair >= SGB_MIN_FAIR_ODDS - 1e-9 && fair <= SGB_MAX_FAIR_ODDS + 1e-9
            val b = best
            if (b == null || (inRange && !bestInRange) || (inRange == bestInRange && r.score > b.score)) {
                best = r
                bestInRange = inRange
                bestAnalysis = a
            }
        }
        val r = best ?: return null
        val a = bestAnalysis ?: return null
        val label = "${a.fixture.home.name} v ${a.fixture.away.name}"
        val odds = combinedOdds(r.legs)
        var product = 1.0
        for (l in r.legs) product *= l.modelProbability
        val title = "Bet builder — $label (${r.legs.size} legs @ ${Fmt.odds(odds)})"
        val builder = Builder(
            title = title,
            tier = null,
            legs = r.legs,
            combinedOdds = odds,
            combinedProbability = r.probability,
            weakestLeg = weakest(r.legs),
        )
        val target = "${Fmt.odds(SGB_MIN_FAIR_ODDS)}–${Fmt.odds(SGB_MAX_FAIR_ODDS)}"
        val fairText = Fmt.odds(1.0 / r.probability)
        val range = if (bestInRange) {
            "fair odds $fairText inside the $target target"
        } else {
            "closest to the $target fair-odds target (fair $fairText)"
        }
        val note = "$title — EV ${evText(r.probability, odds)} at fair probability; rationale: highest correlation-adjusted chance " +
            "(${Fmt.pct(r.probability)} vs ${Fmt.pct(product)} as independent legs) with $range; weakest leg ${builder.weakestLeg}."
        return Pair(builder, note)
    }

    // ------------------------------------------------------------------ multi builders

    fun multiCandidates(a: MatchAnalysis, prefs: BuilderPreferences): List<Selection> =
        a.selections.filter {
            it.odds != null && marketAllowed(it.market, prefs) && it.modelProbability >= 0.05 && it.modelProbability <= 0.97
        }.sortedWith(Comparator<Selection> { x, y ->
            val ex = efficiency(x)
            val ey = efficiency(y)
            if (ex > ey + 1e-12) -1 else if (ex < ey - 1e-12) 1 else BuilderOptimiser.legKey(x).compareTo(BuilderOptimiser.legKey(y))
        }).take(MULTI_CANDIDATES_PER_MATCH)

    /** Two legs of the same match in one multi (allowed only when onePerMatchInMulti is false). */
    private fun compatibleInMulti(legs: List<Selection>, s: Selection): Boolean {
        val same = legs.filter { it.fixtureId == s.fixtureId }
        if (same.isEmpty()) return true
        val g = optimiser.sameGameGroup(s)
        if (same.any { optimiser.sameGameGroup(it) == g }) return false
        return !optimiser.contradicts(same + s)
    }

    fun multiBuilder(
        usable: List<MatchAnalysis>,
        tier: Tier,
        targetOdds: Double,
        prefs: BuilderPreferences,
        weight: (Selection) -> Double,
    ): Pair<Builder, String>? {
        val stages = mutableListOf<List<Selection>>()
        for (a in usable) {
            val c = multiCandidates(a, prefs)
            if (c.isEmpty()) continue
            if (prefs.onePerMatchInMulti) {
                stages.add(c)
            } else {
                for (s in c) stages.add(listOf(s))
            }
        }
        val maxL = maxLegs(prefs)
        val anyLegs: (List<Selection>, Selection) -> Boolean = { _, _ -> true }
        val sameMatchRules: (List<Selection>, Selection) -> Boolean = { legs, s -> compatibleInMulti(legs, s) }
        val compatible = if (prefs.onePerMatchInMulti) anyLegs else sameMatchRules
        val r = optimiser.bestMulti(stages, maxOf(targetOdds, 1.01), MULTI_MIN_LEGS, maxL, weight, compatible) ?: return null
        val legs = r.legs.sortedBy { it.kickoff }
        val odds = combinedOdds(legs)
        val title = "${tier.name} risk — ${legs.size} legs @ ${Fmt.odds(odds)}"
        val builder = Builder(
            title = title,
            tier = tier,
            legs = legs,
            combinedOdds = odds,
            combinedProbability = r.probability,
            weakestLeg = weakest(legs),
        )
        val edgeLegs = legs.count { it.edge }
        var penalised = 0
        for (l in legs) if (legWeight(l, emptyList()) > legWeight(l, flagsOf(usable, l.fixtureId))) penalised++
        val extra = mutableListOf<String>()
        if (edgeLegs > 0) extra.add("$edgeLegs edge leg(s)")
        if (penalised > 0) extra.add("$penalised leg(s) from DRAW_RISK/LOW_INFO/DEAD_RUBBER matches kept despite the penalty")
        val extraText = if (extra.isEmpty()) "" else "; " + extra.joinToString(", ")
        val note = "$title — EV ${evText(r.probability, odds)} at fair probability; rationale: highest-probability priced combination " +
            "reaching odds ${Fmt.odds(targetOdds)} (chance ${Fmt.pct(r.probability)}, beam search over ${stages.size} " +
            "${if (prefs.onePerMatchInMulti) "matches" else "legs"}$extraText); weakest leg ${builder.weakestLeg}."
        return Pair(builder, note)
    }

    private fun flagsOf(usable: List<MatchAnalysis>, fixtureId: String): List<String> =
        usable.firstOrNull { it.fixture.id == fixtureId }?.flags ?: emptyList()

    // ------------------------------------------------------------------ helpers

    private fun evText(p: Double, odds: Double): String {
        val ev = p * odds - 1.0
        val pts = Fmt.dec(kotlin.math.abs(ev) * 100.0, 1)
        return (if (ev >= 0.0) "+" else "-") + pts + "%"
    }

    private fun combinedOdds(legs: List<Selection>): Double {
        var o = 1.0
        for (l in legs) o *= (l.odds ?: l.fairOdds)
        return Fmt.round2(o)
    }

    private fun weakest(legs: List<Selection>): String {
        val w = legs.minByOrNull { it.modelProbability } ?: return ""
        val o = w.odds
        val price = if (o != null) "@ ${Fmt.odds(o)}" else "fair ${Fmt.odds(w.fairOdds)}"
        return "${w.matchLabel}: ${w.pick} (${Fmt.pct(w.modelProbability)}, $price)"
    }

    /** "safe", "high" or "" from free text; ScanRequest has no risk field, so the instruction is read here. */
    fun riskPreference(instruction: String): String {
        val t = instruction.lowercase()
        if (t.contains("high risk") || t.contains("high-risk") || t.contains("risky") || t.contains("long shot")) return "high"
        if (t.contains("safe") || t.contains("low risk") || t.contains("low-risk")) return "safe"
        return ""
    }
}
