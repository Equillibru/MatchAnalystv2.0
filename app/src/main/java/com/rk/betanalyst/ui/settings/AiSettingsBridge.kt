package com.rk.betanalyst.ui.settings

import android.content.Context
import com.rk.betanalyst.ai.AiSettings

/** Snapshot of the AI research settings for the UI. */
data class AiResearchSettings(
    val researchEnabled: Boolean = true,
    val maxFixturesPerScan: Int = 6,
    val maxSearchesPerFixture: Int = 3,
    val monthlyBudgetUsd: Double = 5.0,
    val monthSpendUsd: Double? = null,
    val costPerFixtureUsd: Double? = null,
)

/**
 * THE ONLY place the UI touches `com.rk.betanalyst.ai.AiSettings`. Keep all usage here.
 * Per-match cost is a rough estimate: ~15k input + ~1.5k output tokens plus the searches.
 */
class AiSettingsBridge(context: Context) {
    private val ai: AiSettings? = try {
        AiSettings(context.applicationContext)
    } catch (e: Exception) {
        null
    }

    val available: Boolean get() = ai != null

    fun read(model: String? = null): AiResearchSettings {
        val a = ai ?: return AiResearchSettings()
        return try {
            val searches = a.maxSearchesPerFixture
            AiResearchSettings(
                researchEnabled = a.researchEnabled,
                maxFixturesPerScan = a.maxFixturesResearchedPerScan,
                maxSearchesPerFixture = searches,
                monthlyBudgetUsd = a.monthlyBudgetUsd,
                monthSpendUsd = a.monthSpendUsd(),
                costPerFixtureUsd = AiSettings.estimateUsd(
                    model?.takeIf { it.isNotBlank() } ?: "claude-sonnet-5-5",
                    EST_INPUT_TOKENS,
                    EST_OUTPUT_TOKENS,
                    searches.toLong(),
                ),
            )
        } catch (e: Exception) {
            AiResearchSettings()
        }
    }

    fun write(s: AiResearchSettings): Boolean {
        val a = ai ?: return false
        return try {
            a.researchEnabled = s.researchEnabled
            a.maxFixturesResearchedPerScan = s.maxFixturesPerScan
            a.maxSearchesPerFixture = s.maxSearchesPerFixture
            a.monthlyBudgetUsd = s.monthlyBudgetUsd
            true
        } catch (e: Exception) {
            false
        }
    }

    /**
     * AiSettings has no reset method yet (addSpend ignores negative values). Looked up by name so this
     * compiles now and works as soon as the AI agent adds e.g. `fun resetMonthSpend()`.
     */
    fun canReset(): Boolean = resetMethod() != null

    fun resetSpend(): Boolean {
        val a = ai ?: return false
        val m = resetMethod() ?: return false
        return try {
            m.invoke(a)
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun resetMethod(): java.lang.reflect.Method? =
        AiSettings::class.java.methods.firstOrNull { it.parameterTypes.isEmpty() && it.name.lowercase().contains("reset") }

    private companion object {
        const val EST_INPUT_TOKENS = 15_000L
        const val EST_OUTPUT_TOKENS = 1_500L
    }
}
