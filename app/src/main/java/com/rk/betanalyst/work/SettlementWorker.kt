package com.rk.betanalyst.work

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.rk.betanalyst.BetAnalystApp
import com.rk.betanalyst.core.AppContainer
import com.rk.betanalyst.core.Bet
import com.rk.betanalyst.core.BetStatus
import com.rk.betanalyst.core.DataResult
import com.rk.betanalyst.core.Fixture
import com.rk.betanalyst.core.FixtureStatus
import com.rk.betanalyst.core.LegResult
import com.rk.betanalyst.core.Selection
import com.rk.betanalyst.core.SettledSelection
import com.rk.betanalyst.core.SuggestionSet
import com.rk.betanalyst.core.Team
import com.rk.betanalyst.core.Tournament
import com.rk.betanalyst.engine.ml.LearningPredictionEngine
import com.rk.betanalyst.engine.ml.MlSettledMatch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.util.Locale

/** Outcome of settling one leg; [note] explains why a leg stays PENDING. */
data class LegOutcome(val result: LegResult, val note: String? = null)

/**
 * Periodic settlement:
 *  1. Pending bets: fetch final results of their fixtures, settle legs from the final score, update status/return.
 *  2. Recent suggestion sets: settle their selections the same way and record SettledSelection rows.
 *  3. Run the learner on the newly settled rows and save the params.
 *  4. Notify the user.
 * Only goal-based markets can be settled (the gateway exposes final score only). Other legs stay PENDING with a note.
 */
class SettlementWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {

    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val resultCache = HashMap<String, Fixture?>()
    private var lookups = 0

    override suspend fun doWork(): Result {
        val container: AppContainer = (applicationContext as BetAnalystApp).container
        return try {
            settle(container)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.e(TAG, "Settlement failed", t)
            Result.retry()
        }
    }

    private suspend fun settle(c: AppContainer) {
        val now = System.currentTimeMillis()
        val done: MutableSet<String> = HashSet(prefs.getStringSet(KEY_DONE, emptySet()) ?: emptySet())
        val newlySettled = ArrayList<SettledSelection>()
        val messages = ArrayList<String>()

        val tournaments = c.tracker.tournaments().first()
        for (t in tournaments) {
            // ---- bets
            val bets = c.tracker.bets(t.id).first().filter { it.status == BetStatus.PENDING }
            for (bet in bets) {
                val updated = settleBet(c, bet, now) ?: continue
                // The user may have settled/edited the bet while results were being fetched: never overwrite that.
                val fresh = c.tracker.bets(t.id).first().firstOrNull { it.id == bet.id }
                if (fresh == null || fresh.status != BetStatus.PENDING || fresh.legs != bet.legs) continue
                c.tracker.upsertBet(updated)
                if (updated.status != BetStatus.PENDING) {
                    val ret = updated.returnAmount ?: 0.0
                    messages.add("${t.name}: ${updated.description.take(60)} — ${updated.status.name}" +
                        " (return ${Notifications.money(ret)}, stake ${Notifications.money(updated.stake)})")
                }
                // Bets not linked to a suggestion still teach the learner.
                if (updated.suggestionId == null) {
                    updated.legs.forEachIndexed { i, leg ->
                        val key = "b:${bet.id}:$i"
                        val p = leg.probability
                        if (p != null && key !in done && (leg.result == LegResult.WON || leg.result == LegResult.LOST)) {
                            newlySettled.add(
                                SettledSelection(
                                    market = leg.market, pick = leg.selection, predicted = p,
                                    // 1/odds still contains the bookmaker margin, so it would skew the
                                    // learner's model-vs-market comparison: leave it unknown.
                                    marketProbability = null,
                                    won = leg.result == LegResult.WON, settledAt = now,
                                )
                            )
                            done.add(key)
                        }
                    }
                }
            }

            // ---- suggestions
            val sets = c.scans.suggestions(t.id).first()
                .filter { it.createdAt >= now - SUGGESTION_WINDOW_MS && "s:${it.id}" !in done }
            for (set in sets) {
                val (items, complete) = settleSuggestion(c, set, done, now)
                newlySettled.addAll(items)
                if (complete) done.add("s:${set.id}")
            }
        }

        // ---- v1.3: teach the learning ratings model from every analysed match (picked or not)
        try {
            val taught = teachModel(c, tournaments, done, now)
            if (taught > 0) messages.add("Learning model: ratings updated from $taught finished matches.")
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w(TAG, "learning model update failed", t)
        }

        // Persist the dedupe keys BEFORE storing/learning: if the learner or the DB write throws, Result.retry()
        // must not feed the same selections again (Learner.update expects only NEW items; bins are cumulative).
        prefs.edit().putStringSet(KEY_DONE, capKeys(done)).commit()

        if (newlySettled.isNotEmpty()) {
            c.scans.addSettled(newlySettled)
            val params = c.scans.learnedParams()
            val updated = c.learner.update(params, newlySettled)
            c.scans.saveLearnedParams(updated)
            val won = newlySettled.count { it.won }
            messages.add("Learning: $won of ${newlySettled.size} settled predictions won.")
            try {
                val lessons = c.learner.lessons(updated, c.scans.settledSince(now - LESSON_WINDOW_MS))
                lessons.take(2).forEach { messages.add("Lesson: $it") }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w(TAG, "lessons failed", t)
            }
        }

        prefs.edit().putStringSet(KEY_DONE, capKeys(done)).apply()

        if (messages.isNotEmpty() && c.settings.notificationsEnabled) {
            Notifications.showResults(applicationContext, "Results settled", messages.take(12).joinToString("\n"), null)
        }
    }

    // ------------------------------------------------------------------ bets

    /** Returns the updated bet if anything changed, else null. */
    private suspend fun settleBet(c: AppContainer, bet: Bet, now: Long): Bet? {
        var changed = false
        val notes = ArrayList<String>()
        val legs = bet.legs.map { leg ->
            if (leg.result != LegResult.PENDING) return@map leg
            if (leg.kickoff + MATCH_DURATION_MS > now) return@map leg
            val fx = finalResult(c, leg.fixtureId, leg.matchLabel, leg.kickoff) ?: return@map leg
            when (fx.status) {
                FixtureStatus.POSTPONED, FixtureStatus.CANCELLED -> {
                    notes.add("${leg.matchLabel} is ${fx.status.name.lowercase(Locale.ROOT)}: settle manually per bookmaker rules.")
                    leg
                }
                FixtureStatus.FINISHED -> {
                    val outcome = settleLeg(leg.market, leg.selection, leg.line, fx)
                    if (outcome.result == LegResult.PENDING) {
                        outcome.note?.let { notes.add("${leg.matchLabel} ${leg.selection}: $it") }
                        leg
                    } else {
                        changed = true
                        leg.copy(result = outcome.result)
                    }
                }
                else -> leg
            }
        }

        var status = bet.status
        var ret = bet.returnAmount
        if (legs.any { it.result == LegResult.LOST }) {
            status = BetStatus.LOST
            ret = 0.0
        } else if (legs.isNotEmpty() && legs.all { it.result != LegResult.PENDING }) {
            if (legs.all { it.result == LegResult.VOID }) {
                status = BetStatus.VOID
                ret = bet.stake
            } else if (legs.none { it.result == LegResult.VOID }) {
                status = BetStatus.WON
                ret = bet.stake * bet.odds
            } else {
                // Some legs void: recompute odds only if every winning leg has a known price.
                val wonLegs = legs.filter { it.result == LegResult.WON }
                if (wonLegs.all { it.odds != null }) {
                    var o = 1.0
                    wonLegs.forEach { o *= it.odds ?: 1.0 }
                    status = BetStatus.WON
                    ret = bet.stake * o
                    notes.add("Void leg(s): return recalculated from the remaining leg prices.")
                } else {
                    notes.add("Void leg(s) with unknown prices: enter the return manually.")
                }
            }
        }
        if (status != bet.status) changed = true

        val newNotes = notes.filter { !bet.note.contains(it) }
        if (!changed && newNotes.isEmpty()) return null
        val note = (listOf(bet.note) + newNotes).filter { it.isNotBlank() }.joinToString("\n")
        return bet.copy(legs = legs, status = status, returnAmount = ret, note = note)
    }

    // ------------------------------------------------------------------ suggestions

    /** Returns newly settled selections and whether the whole set is finished (nothing left to try). */
    private suspend fun settleSuggestion(
        c: AppContainer,
        set: SuggestionSet,
        done: MutableSet<String>,
        now: Long,
    ): Pair<List<SettledSelection>, Boolean> {
        val all = ArrayList<Selection>()
        set.single?.let { all.add(it) }
        set.sameGameBuilder?.let { all.addAll(it.legs) }
        set.multiBuilders.forEach { all.addAll(it.legs) }
        val unique = all.distinctBy { "${it.fixtureId}|${it.market}|${it.pick}|${it.line}" }

        val out = ArrayList<SettledSelection>()
        var complete = true
        for (s in unique) {
            val key = "s:${set.id}:${s.fixtureId}:${s.market}:${s.pick}:${s.line}"
            if (key in done) continue
            if (s.kickoff + MATCH_DURATION_MS > now) { complete = false; continue }
            val fx = finalResult(c, s.fixtureId, s.matchLabel, s.kickoff, s.competition.orEmpty())
            if (fx == null) { complete = false; continue }
            if (fx.status != FixtureStatus.FINISHED) {
                // Postponed/cancelled matches teach nothing; drop them once clearly abandoned.
                if (fx.status == FixtureStatus.POSTPONED || fx.status == FixtureStatus.CANCELLED) done.add(key)
                else complete = false
                continue
            }
            val outcome = settleLeg(s.market, s.pick, s.line, fx)
            when (outcome.result) {
                LegResult.WON, LegResult.LOST -> out.add(
                    SettledSelection(
                        market = s.market, pick = s.pick, predicted = s.modelProbability,
                        marketProbability = s.marketProbability, won = outcome.result == LegResult.WON,
                        flags = (s.flags + listOfNotNull(resultFlag(fx), aiFlag(s))).distinct(), settledAt = now,
                        learnedProbability = s.learnedProbability,
                    )
                )
                else -> Unit // VOID or unsettleable (no stats): nothing to learn
            }
            done.add(key)
        }
        return Pair(out, complete)
    }

    /**
     * "AI_ADJ" when the selection's probability included an AI research nudge. The engine marks such selections
     * with a reason line starting "News:" (or "AI_ADJ"), so the learner can compare adjusted vs unadjusted calibration.
     */
    private fun aiFlag(s: Selection): String? =
        if (s.reasons.any { r -> r.trimStart().startsWith("News:") || r.trimStart().startsWith(AI_ADJ_FLAG) }) AI_ADJ_FLAG else null

    /** Final-result flag the learner uses to spot straight-win picks beaten by a draw. */
    private fun resultFlag(fx: Fixture): String? {
        val h = fx.homeGoals ?: return null
        val a = fx.awayGoals ?: return null
        return when {
            h > a -> com.rk.betanalyst.engine.EngineFlags.RESULT_HOME
            h < a -> com.rk.betanalyst.engine.EngineFlags.RESULT_AWAY
            else -> com.rk.betanalyst.engine.EngineFlags.RESULT_DRAW
        }
    }

    // ------------------------------------------------------------------ learning model

    /**
     * Feeds finished matches from recent suggestion sets ([SuggestionSet.modelViews]) to the learning model, oldest
     * first. Keys "m:<fixtureId>" make it once-only; [com.rk.betanalyst.engine.ml.MlEngine] also ignores duplicate
     * match ids. Runs after bets and suggestions so they get the result-lookup budget first.
     */
    private suspend fun teachModel(c: AppContainer, tournaments: List<Tournament>, done: MutableSet<String>, now: Long): Int {
        val ml = c.ml ?: return 0
        val matches = ArrayList<MlSettledMatch>()
        val keys = ArrayList<String>()
        val seenFixtures = HashSet<String>()
        for (t in tournaments) {
            val sets = c.scans.suggestions(t.id).first().filter { it.createdAt >= now - SUGGESTION_WINDOW_MS }
            for (set in sets) {
                for ((fid, v) in set.modelViews) {
                    val key = "m:$fid"
                    if (key in done || !seenFixtures.add(fid)) continue
                    if (v.kickoff <= 0L || v.homeTeam.isBlank() || v.awayTeam.isBlank()) { done.add(key); continue }
                    if (v.kickoff + MATCH_DURATION_MS > now) continue
                    val fx = finalResult(c, fid, "${v.homeTeam} v ${v.awayTeam}", v.kickoff, v.competition)
                    if (fx == null) {
                        // Free result sources only look back about 3 days: give up after that.
                        if (now - v.kickoff > MODEL_GIVE_UP_MS) done.add(key)
                        continue
                    }
                    val h = fx.homeGoals
                    val a = fx.awayGoals
                    if (fx.status == FixtureStatus.FINISHED && h != null && a != null) {
                        matches.add(
                            MlSettledMatch(
                                home = v.homeTeam, away = v.awayTeam,
                                competition = LearningPredictionEngine.mlCompetition(v.competition),
                                epochDay = Math.floorDiv(v.kickoff, DAY_MS),
                                homeGoals = h, awayGoals = a,
                                neutral = false,
                                odds = null,
                                matchId = fid,
                            )
                        )
                        keys.add(key)
                    } else if (fx.status == FixtureStatus.POSTPONED || fx.status == FixtureStatus.CANCELLED ||
                        now - v.kickoff > MODEL_GIVE_UP_MS
                    ) {
                        done.add(key)
                    }
                }
            }
        }
        if (matches.isEmpty()) return 0
        val n = ml.updateAll(matches.sortedBy { it.epochDay })
        done.addAll(keys)
        return n
    }

    // ------------------------------------------------------------------ results

    private suspend fun finalResult(
        c: AppContainer,
        fixtureId: String,
        label: String,
        kickoff: Long,
        competition: String = "",
    ): Fixture? {
        if (resultCache.containsKey(fixtureId)) return resultCache[fixtureId]
        if (lookups >= MAX_LOOKUPS) return null
        lookups++
        val (home, away) = splitLabel(label)
        val stub = Fixture(
            id = fixtureId,
            competition = competition,
            home = Team(id = "", name = home),
            away = Team(id = "", name = away),
            kickoff = kickoff,
            providerIds = providerIdsOf(fixtureId),
        )
        val fx = when (val r = c.football.result(stub)) {
            is DataResult.Ok -> r.value
            is DataResult.Err -> {
                Log.w(TAG, "result($fixtureId) failed: ${r.message}")
                null
            }
        }
        resultCache[fixtureId] = fx
        return fx
    }

    private fun capKeys(done: MutableSet<String>): Set<String> =
        if (done.size <= MAX_DONE_KEYS) HashSet(done) else HashSet(done.toList().takeLast(MAX_DONE_KEYS))

    companion object {
        private const val TAG = "SettlementWorker"
        const val AI_ADJ_FLAG = "AI_ADJ"
        private const val PREFS = "settlement"
        private const val KEY_DONE = "done_keys"
        private const val MATCH_DURATION_MS = 150L * 60 * 1000          // kickoff + 2.5 h
        private const val SUGGESTION_WINDOW_MS = 14L * 24 * 60 * 60 * 1000
        private const val LESSON_WINDOW_MS = 90L * 24 * 60 * 60 * 1000
        private const val MAX_LOOKUPS = 30
        private const val DAY_MS = 24L * 60 * 60 * 1000
        private const val MODEL_GIVE_UP_MS = 4L * 24 * 60 * 60 * 1000
        private const val MAX_DONE_KEYS = 5000

        fun splitLabel(label: String): Pair<String, String> {
            for (sep in listOf(" v ", " vs ", " vs. ", " - ", " – ", " — ")) {
                val i = label.indexOf(sep)
                if (i > 0) return Pair(label.substring(0, i).trim(), label.substring(i + sep.length).trim())
            }
            return Pair(label, "")
        }

        fun providerIdsOf(fixtureId: String): Map<String, String> {
            val i = fixtureId.indexOf(':')
            return if (i > 0) mapOf(fixtureId.substring(0, i) to fixtureId.substring(i + 1)) else emptyMap()
        }

        /**
         * Settles one leg from the final score only. Returns PENDING (with a note) whenever the market needs
         * statistics the gateway does not expose, or the pick text cannot be read unambiguously. Never guesses.
         */
        fun settleLeg(market: com.rk.betanalyst.core.Market, pick: String, line: Double?, fx: Fixture): LegOutcome {
            val hg = fx.homeGoals
            val ag = fx.awayGoals
            if (hg == null || ag == null) return LegOutcome(LegResult.PENDING, "final score not available yet")
            val p = pick.trim().uppercase(Locale.ROOT)
            return when (market) {
                com.rk.betanalyst.core.Market.MATCH_RESULT -> when (p) {
                    "1", "HOME" -> win(hg > ag)
                    "X", "DRAW" -> win(hg == ag)
                    "2", "AWAY" -> win(ag > hg)
                    else -> LegOutcome(LegResult.PENDING, "could not read pick '$pick'")
                }
                com.rk.betanalyst.core.Market.DOUBLE_CHANCE -> when (p.replace(" ", "")) {
                    "1X", "X1" -> win(hg >= ag)
                    "X2", "2X" -> win(ag >= hg)
                    "12", "21" -> win(hg != ag)
                    else -> LegOutcome(LegResult.PENDING, "could not read pick '$pick'")
                }
                com.rk.betanalyst.core.Market.TOTAL_GOALS -> overUnder(p, line, (hg + ag).toDouble(), pick)
                com.rk.betanalyst.core.Market.BTTS -> {
                    val yes = Regex("\\bYES\\b").containsMatchIn(p)
                    val no = Regex("\\bNO\\b").containsMatchIn(p)
                    val both = hg > 0 && ag > 0
                    when {
                        yes && !no -> win(both)
                        no && !yes -> win(!both)
                        else -> LegOutcome(LegResult.PENDING, "could not read pick '$pick'")
                    }
                }
                com.rk.betanalyst.core.Market.TEAM_GOALS -> {
                    val side = teamSide(p, fx) ?: return LegOutcome(LegResult.PENDING, "could not tell which team '$pick' refers to")
                    overUnder(p, line, (if (side == 0) hg else ag).toDouble(), pick)
                }
                else -> LegOutcome(LegResult.PENDING, "needs match statistics (${market.name}); settle manually")
            }
        }

        private fun win(b: Boolean) = LegOutcome(if (b) LegResult.WON else LegResult.LOST)

        private fun overUnder(p: String, line: Double?, value: Double, original: String): LegOutcome {
            val over = p.contains("OVER") || Regex("(^|\\s)O\\s?\\d").containsMatchIn(p)
            val under = p.contains("UNDER") || Regex("(^|\\s)U\\s?\\d").containsMatchIn(p)
            if (over == under) return LegOutcome(LegResult.PENDING, "could not read over/under in '$original'")
            val l = line ?: Regex("(\\d+(?:\\.\\d+)?)").findAll(p).lastOrNull()?.value?.toDoubleOrNull()
                ?: return LegOutcome(LegResult.PENDING, "no line in '$original'")
            val frac = l - Math.floor(l)
            if (Math.abs(frac - 0.25) < 1e-9 || Math.abs(frac - 0.75) < 1e-9) {
                return LegOutcome(LegResult.PENDING, "quarter line $l: settle manually")
            }
            if (Math.abs(value - l) < 1e-9) return LegOutcome(LegResult.VOID, "push on whole line $l")
            return win(if (over) value > l else value < l)
        }

        /** 0 = home, 1 = away, null = ambiguous. */
        private fun teamSide(p: String, fx: Fixture): Int? {
            val h = fx.home.name.uppercase(Locale.ROOT)
            val a = fx.away.name.uppercase(Locale.ROOT)
            val hasHome = h.isNotBlank() && p.contains(h)
            val hasAway = a.isNotBlank() && p.contains(a)
            if (hasHome != hasAway) return if (hasHome) 0 else 1
            val first = p.split(" ").firstOrNull().orEmpty()
            if (first == "HOME") return 0
            if (first == "AWAY") return 1
            if (first.length == 3) {
                val hm = h.startsWith(first)
                val am = a.startsWith(first)
                if (hm != am) return if (hm) 0 else 1
            }
            return null
        }
    }
}
