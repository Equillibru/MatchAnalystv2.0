package com.rk.betanalyst.data

import android.content.Context
import com.rk.betanalyst.core.ApiKeys
import com.rk.betanalyst.core.SettingsStore

/**
 * API keys and small settings in encrypted storage that fails closed (QA M-2, M-4): if the encrypted store cannot be opened,
 * values live in memory only and are never written to plain preferences. A key typed in that state is lost when the app closes.
 */
class EncryptedSettingsStore(context: Context) : SettingsStore {

    private val kv: FailClosedKv = SecureKvFactory.create(context.applicationContext, SECURE_FILE)

    /** True when secure storage could not be opened and values are kept in memory only. */
    val usingFallback: Boolean get() = kv.degraded

    override fun keys(): ApiKeys = ApiKeys(
        anthropic = clean(kv.get(K_ANTHROPIC)),
        footballData = clean(kv.get(K_FOOTBALL_DATA)),
        apiFootball = clean(kv.get(K_API_FOOTBALL)),
        oddsApi = clean(kv.get(K_ODDS_API)),
    )

    override fun saveKeys(k: ApiKeys) {
        kv.put(mapOf(
            K_ANTHROPIC to clean(k.anthropic), K_FOOTBALL_DATA to clean(k.footballData),
            K_API_FOOTBALL to clean(k.apiFootball), K_ODDS_API to clean(k.oddsApi),
        ))
    }

    override var claudeModel: String
        get() = clean(kv.get(K_MODEL)) ?: DEFAULT_MODEL
        set(value) { kv.put(mapOf(K_MODEL to value.trim().ifEmpty { DEFAULT_MODEL })) }

    override var activeTournamentId: Long?
        get() = kv.get(K_ACTIVE_TOURNAMENT)?.toLongOrNull()?.takeIf { it > 0L }
        set(value) { kv.put(mapOf(K_ACTIVE_TOURNAMENT to value?.toString())) }

    override var notificationsEnabled: Boolean
        get() = kv.get(K_NOTIFICATIONS)?.toBooleanStrictOrNull() ?: true
        set(value) { kv.put(mapOf(K_NOTIFICATIONS to value.toString())) }

    private fun clean(s: String?): String? = s?.trim()?.takeIf { it.isNotEmpty() }

    companion object {
        const val DEFAULT_MODEL = "claude-sonnet-5-5"
        private const val SECURE_FILE = "betanalyst_secure_prefs"
        private const val K_ANTHROPIC = "key_anthropic"
        private const val K_FOOTBALL_DATA = "key_football_data"
        private const val K_API_FOOTBALL = "key_api_football"
        private const val K_ODDS_API = "key_odds_api"
        private const val K_MODEL = "claude_model"
        private const val K_ACTIVE_TOURNAMENT = "active_tournament_id"
        private const val K_NOTIFICATIONS = "notifications_enabled"
    }
}
