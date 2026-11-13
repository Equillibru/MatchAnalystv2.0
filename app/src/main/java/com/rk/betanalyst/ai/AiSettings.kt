package com.rk.betanalyst.ai

import android.content.Context
import android.content.SharedPreferences
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * AI research settings and a running monthly spend estimate (SharedPreferences "ai_settings").
 * With a null context everything works in memory only (nothing persists across restarts).
 *
 * The spend is an ESTIMATE from the API's usage block: input/output tokens x the model's list price plus
 * web searches x $0.01. It is not the bill; the Anthropic Console shows the real figure.
 */
class AiSettings(context: Context?) {

    private val prefs: SharedPreferences? = try {
        context?.applicationContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    } catch (t: Throwable) {
        null
    }
    private val mem = ConcurrentHashMap<String, String>()

    private fun getString(key: String): String? = prefs?.getString(key, null) ?: mem[key]
    private fun putString(key: String, value: String) {
        mem[key] = value
        prefs?.edit()?.putString(key, value)?.apply()
    }

    var researchEnabled: Boolean
        get() = getString(K_ENABLED)?.toBooleanStrictOrNull() ?: true
        set(v) = putString(K_ENABLED, v.toString())

    var maxFixturesResearchedPerScan: Int
        get() = (getString(K_MAX_FIX)?.toIntOrNull() ?: 6).coerceIn(0, 25)
        set(v) = putString(K_MAX_FIX, v.coerceIn(0, 25).toString())

    var maxSearchesPerFixture: Int
        get() = (getString(K_MAX_SEARCH)?.toIntOrNull() ?: 3).coerceIn(1, 10)
        set(v) = putString(K_MAX_SEARCH, v.coerceIn(1, 10).toString())

    var monthlyBudgetUsd: Double
        get() = (getString(K_BUDGET)?.toDoubleOrNull() ?: 5.0).let { if (it.isNaN() || it < 0.0) 5.0 else it }
        set(v) = putString(K_BUDGET, (if (v.isNaN() || v < 0.0) 0.0 else v).toString())

    /** Estimated USD spent on Claude (reviews + research) in the UTC month of [now]. */
    fun monthSpendUsd(now: Long = System.currentTimeMillis()): Double =
        getString(spendKey(now))?.toDoubleOrNull() ?: 0.0

    @Synchronized
    fun addSpend(usd: Double, now: Long = System.currentTimeMillis()) {
        if (usd.isNaN() || usd <= 0.0) return
        putString(spendKey(now), (monthSpendUsd(now) + usd).toString())
    }

    /** Sets this month's spend estimate back to $0 (e.g. after checking the real bill in the Console). */
    fun resetMonthSpend(): Unit = resetMonthSpend(System.currentTimeMillis())

    @Synchronized
    fun resetMonthSpend(now: Long) {
        putString(spendKey(now), "0.0")
    }

    fun overBudget(now: Long = System.currentTimeMillis()): Boolean = monthSpendUsd(now) >= monthlyBudgetUsd

    fun spendLine(now: Long = System.currentTimeMillis()): String =
        "AI spend this month (estimate): ${usd(monthSpendUsd(now))} of ${usd(monthlyBudgetUsd)} budget"

    companion object {
        private const val PREFS = "ai_settings"
        private const val K_ENABLED = "research_enabled"
        private const val K_MAX_FIX = "max_fixtures_researched"
        private const val K_MAX_SEARCH = "max_searches_per_fixture"
        private const val K_BUDGET = "monthly_budget_usd"

        /** Web search: $10 per 1,000 searches (platform.claude.com docs, checked 2026-11-10). */
        const val USD_PER_SEARCH = 0.01

        private fun spendKey(now: Long): String {
            val d = Instant.ofEpochMilli(now).atZone(ZoneOffset.UTC)
            return "spend_" + d.year + "-" + d.monthValue.toString().padStart(2, '0')
        }

        /**
         * List prices per million tokens (input, output), Nov 2026: Opus 5.5 $4/$20, Sonnet 5.5 $2/$10,
         * Haiku 5.5 $0.10/$0.50 (prompts <= 100k tokens). Unknown models are priced as Sonnet.
         * Cache reads/writes are counted as normal input (slight over-estimate, never under).
         */
        fun pricePerMTok(model: String): Pair<Double, Double> {
            val m = model.lowercase(Locale.ROOT)
            return when {
                m.contains("opus") -> Pair(4.0, 20.0)
                m.contains("haiku") -> Pair(0.10, 0.50)
                else -> Pair(2.0, 10.0)
            }
        }

        fun estimateUsd(model: String, inputTokens: Long, outputTokens: Long, searches: Long): Double {
            val (pin, pout) = pricePerMTok(model)
            return inputTokens * pin / 1_000_000.0 + outputTokens * pout / 1_000_000.0 + searches * USD_PER_SEARCH
        }

        fun usd(v: Double): String = String.format(Locale.US, "\$%.2f", v)
    }
}
