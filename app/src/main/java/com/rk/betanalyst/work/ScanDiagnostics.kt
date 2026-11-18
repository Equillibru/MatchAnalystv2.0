package com.rk.betanalyst.work

import android.content.Context
import android.os.PowerManager
import android.util.Log
import com.rk.betanalyst.ai.ClaudeAnalyst
import com.rk.betanalyst.core.AppContainer
import com.rk.betanalyst.core.DEFAULT_COMPETITIONS
import com.rk.betanalyst.core.DataResult
import com.rk.betanalyst.core.Tournament
import com.rk.betanalyst.data.remote.CompositeFootballGateway
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

/**
 * "Diagnostics" for the Settings screen: explains why a scan might fail.
 * Every line starts with "OK:", "WARN:" or "FAIL:" (or "INFO:"), and the function never throws (apart from cancellation).
 *
 * Quota cost: one fixtures lookup for the next 7 days. It goes through the gateway's cache (fixtures are cached
 * for 6 h, Odds API events for 30 min), so the next scan reuses it. There is no matchInput call. The Claude check
 * uses max_tokens = 1 (well under $0.001); the web research check does ONE search (about $0.01-0.02).
 *
 * Call from a coroutine, e.g. `viewModelScope.launch { lines = ScanDiagnostics.run(container) }`. Network work
 * runs on Dispatchers.IO inside the gateway and ClaudeAnalyst.
 */
object ScanDiagnostics {
    private const val TAG = "Scan"
    private const val DAY_MS = 24L * 60 * 60 * 1000

    suspend fun run(container: AppContainer): List<String> {
        val out = ArrayList<String>()
        val ctx: Context? = (container.scheduler as? WorkManagerScanScheduler)?.context
        val now = System.currentTimeMillis()

        // ---- 1. keys
        try {
            val k = container.settings.keys()
            fun line(name: String, v: String?, required: String): String =
                if (v.isNullOrBlank()) "FAIL: $name key not set ($required)."
                else if (v != v.trim()) "WARN: $name key has spaces at the start or end — paste it again."
                else "OK: $name key set (…${v.trim().takeLast(4)})."
            val noFixtureKey = k.apiFootball.isNullOrBlank() && k.footballData.isNullOrBlank() && k.oddsApi.isNullOrBlank()
            out += line("API-Football", k.apiFootball, "UEFA cups, Nations League, stats, odds")
            out += line("football-data.org", k.footballData, "fixtures/results for Champions League and big leagues")
            out += line("The Odds API", k.oddsApi, "bookmaker prices; needed for singles above 1.35")
            val claude = line("Anthropic (Claude)", k.anthropic, "optional AI review")
            out += if (claude.startsWith("FAIL")) claude.replaceFirst("FAIL:", "INFO:") else claude
            if (noFixtureKey) out += "FAIL: No fixtures key at all — scans cannot work until one is added."
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            out += "FAIL: could not read keys: ${DefaultScanRunner.describe(t)}"
        }

        // ---- 2. tournament
        var tournament: Tournament? = null
        try {
            val id = container.settings.activeTournamentId
            tournament = if (id != null) container.tracker.tournament(id) else null
            val t = tournament
            if (t == null) {
                out += "FAIL: no active tournament — create or pick one before scanning."
            } else {
                val bal = container.tracker.currentBalance(t.id)
                out += "OK: active tournament \"${t.name}\", balance ${Notifications.money(bal)}, " +
                    "${t.rules.allowedCompetitions.size} allowed competitions."
                if (t.rules.allowedCompetitions.isEmpty()) out += "WARN: the tournament allows no competitions; all defaults will be used."
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            out += "FAIL: could not read the tournament: ${DefaultScanRunner.describe(t)}"
        }

        // ---- 3. instruction parser sanity
        try {
            val rules = tournament?.rules ?: com.rk.betanalyst.core.TournamentRules()
            val r = container.parser.parse("this week", tournament?.id ?: 0L, now, rules)
            out += "OK: \"this week\" searches ${DefaultScanRunner.windowLabel(r.fromTime, r.toTime)} (phone time zone)."
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            out += "FAIL: the instruction parser crashed: ${DefaultScanRunner.describe(t)}"
        }

        // ---- 4. quotas (local counters, no network)
        try {
            for ((provider, text) in container.football.quotas()) {
                val lower = text.lowercase()
                val level = when {
                    lower.startsWith("no key") -> "INFO"
                    lower.startsWith("0 of") -> "WARN"
                    // The free plan refusing the current season is expected; the fallback providers cover it.
                    lower.contains("free-plan mode") -> "INFO"
                    else -> "OK"
                }
                out += "$level: $provider quota: $text"
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            out += "WARN: quota check failed: ${DefaultScanRunner.describe(t)}"
        }

        // ---- 5. fixtures per competition, next 7 days (one cached gateway call)
        val comps = tournament?.rules?.allowedCompetitions?.takeIf { it.isNotEmpty() } ?: DEFAULT_COMPETITIONS
        try {
            when (val r = container.football.fixtures(comps, now, now + 7 * DAY_MS)) {
                is DataResult.Err -> {
                    out += "FAIL: fixtures (next 7 days): ${r.message}"
                    r.missingKey?.let { out += "FAIL: add your ${DefaultScanRunner.providerName(it)} key in Settings." }
                }
                is DataResult.Ok -> {
                    val byComp = r.value.groupBy { it.competition }
                    val scope = if (tournament != null) "the ${comps.size} competitions of \"${tournament?.name}\"" else "the default competitions"
                    out += (if (r.value.isEmpty()) "INFO: " else "OK: ") + "${r.value.size} fixtures in the next 7 days for $scope " +
                        "(${DefaultScanRunner.windowLabel(now, now + 7 * DAY_MS)}). Other competitions are not checked here."
                    // One line per provider-wide note (e.g. API-Football free plan), not repeated per competition.
                    r.warnings.filter { w -> comps.none { w.startsWith("$it:") } && !w.startsWith("Failed competitions") }
                        .distinct().take(5).forEach { w ->
                            out += (if (w.startsWith(CompositeFootballGateway.AF_FREE_PLAN_NOTE)) "INFO: " else "WARN: ") + w
                        }
                    var quiet = 0
                    for (c in comps) {
                        val list = byComp[c].orEmpty()
                        val upcoming = list.count { DefaultScanRunner.isUpcoming(it, now) }
                        if (list.isNotEmpty()) {
                            out += "OK: $c — ${list.size} fixtures ($upcoming not started yet)."
                            continue
                        }
                        val mine = r.warnings.filter { it.startsWith("$c:") }.map { it.removePrefix("$c:").trim() }.distinct()
                        val noMatches = mine.any { it.contains(CompositeFootballGateway.NO_MATCHES_MARKER) }
                        val next = mine.firstOrNull { it.startsWith("next match listed") }
                        val problems = mine.filter { !it.contains(CompositeFootballGateway.NO_MATCHES_MARKER) && !it.startsWith("next match listed") }
                        if (noMatches && problems.isEmpty()) {
                            quiet++
                            out += "INFO: $c — no matches in the next 7 days (providers answered; international break or no matchday)" +
                                (if (next != null) "; $next" else ".")
                        } else {
                            out += "WARN: $c — 0 fixtures: " + (problems.ifEmpty { mine }).take(2).joinToString("; ")
                        }
                    }
                    if (quiet > 0 && quiet == comps.size) {
                        out += "INFO: none of the tournament's competitions play in the next 7 days. " +
                            "To scan international matches, add \"UEFA Nations League\" to the tournament's competitions (or pick it in the scan calendar)."
                    } else if (tournament != null && "UEFA Nations League" !in comps) {
                        out += "INFO: \"UEFA Nations League\" is not in this tournament's competitions, so it is not checked here."
                    }
                    byComp.keys.filter { it !in comps }.forEach { out += "INFO: extra competition \"$it\": ${byComp[it]?.size ?: 0} fixtures." }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.e(TAG, "diagnostics fixtures failed", t)
            out += "FAIL: fixtures lookup crashed: ${DefaultScanRunner.describe(t)}"
        }

        // ---- 6. Claude
        try {
            val claude = container.ai as? ClaudeAnalyst
            if (claude != null) {
                val line = claude.ping()
                out += if (line.contains("no key set")) line.replaceFirst("FAIL:", "INFO:") else line
                // One tiny web-search request (max_uses = 1, about $0.01-0.02) — only when the user runs diagnostics.
                if (line.startsWith("OK:")) out += claude.researchPing()
                val a = claude.aiSettings
                out += (if (a.overBudget()) "WARN: " else "INFO: ") + a.spendLine() +
                    (if (a.overBudget()) " — research is paused until next month or a higher budget." else ".")
                out += "INFO: AI research ${if (a.researchEnabled) "on" else "off"}: up to ${a.maxFixturesResearchedPerScan} fixtures per scan, " +
                    "${a.maxSearchesPerFixture} searches each."
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            out += "WARN: Claude check crashed: ${DefaultScanRunner.describe(t)}"
        }

        // ---- 7. notifications + background
        if (ctx != null) try {
            out += if (Notifications.canNotify(ctx)) "OK: notifications allowed."
            else "WARN: notifications are blocked — allow them in Android Settings > Apps > Match Analyst > Notifications."
            if (!container.settings.notificationsEnabled) out += "INFO: notifications are switched off in the app's Settings."
            val pm = ctx.getSystemService(PowerManager::class.java)
            if (pm != null && !pm.isIgnoringBatteryOptimizations(ctx.packageName)) {
                out += "WARN: battery optimisation is on — scheduled scans may run late. Set Battery to \"Unrestricted\" for Match Analyst."
            } else if (pm != null) {
                out += "OK: battery optimisation off (scheduled scans run on time)."
            }
            val schedules = container.scans.schedules().first()
            out += "INFO: ${schedules.count { it.enabled }} of ${schedules.size} schedules enabled."
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            out += "WARN: device checks failed: ${DefaultScanRunner.describe(t)}"
        }
        return out
    }
}
