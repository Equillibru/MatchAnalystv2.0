package com.rk.betanalyst.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.rk.betanalyst.core.ApiKeys
import com.rk.betanalyst.core.SettingsStore

/**
 * API keys and small settings in EncryptedSharedPreferences (AES256_GCM master key).
 * Falls back to plain SharedPreferences if the keystore / encrypted prefs cannot be created.
 */
class EncryptedSettingsStore(context: Context) : SettingsStore {

    private val appContext: Context = context.applicationContext

    /** True when the encrypted store could not be created and plain prefs are used. */
    val usingFallback: Boolean

    private val prefs: SharedPreferences

    init {
        var fallback = false
        prefs = try {
            val masterKey = MasterKey.Builder(appContext)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                appContext,
                SECURE_FILE,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        } catch (e: Exception) {
            fallback = true
            appContext.getSharedPreferences(PLAIN_FILE, Context.MODE_PRIVATE)
        }
        usingFallback = fallback
    }

    // Encrypted prefs can throw on read/write (e.g. keystore reset after restore). Every access is guarded so
    // a broken store reads as "not set" instead of crashing a scan.

    override fun keys(): ApiKeys = ApiKeys(
        anthropic = clean(readString(K_ANTHROPIC)),
        footballData = clean(readString(K_FOOTBALL_DATA)),
        apiFootball = clean(readString(K_API_FOOTBALL)),
        oddsApi = clean(readString(K_ODDS_API)),
    )

    override fun saveKeys(k: ApiKeys) {
        write {
            putOrRemove(K_ANTHROPIC, clean(k.anthropic))
            putOrRemove(K_FOOTBALL_DATA, clean(k.footballData))
            putOrRemove(K_API_FOOTBALL, clean(k.apiFootball))
            putOrRemove(K_ODDS_API, clean(k.oddsApi))
        }
    }

    override var claudeModel: String
        get() = clean(readString(K_MODEL)) ?: DEFAULT_MODEL
        set(value) {
            write { putString(K_MODEL, value.trim().ifEmpty { DEFAULT_MODEL }) }
        }

    override var activeTournamentId: Long?
        get() = try {
            if (prefs.contains(K_ACTIVE_TOURNAMENT)) prefs.getLong(K_ACTIVE_TOURNAMENT, -1L).takeIf { it > 0L } else null
        } catch (e: Exception) {
            null
        }
        set(value) {
            write { if (value == null) remove(K_ACTIVE_TOURNAMENT) else putLong(K_ACTIVE_TOURNAMENT, value) }
        }

    override var notificationsEnabled: Boolean
        get() = try {
            prefs.getBoolean(K_NOTIFICATIONS, true)
        } catch (e: Exception) {
            true
        }
        set(value) {
            write { putBoolean(K_NOTIFICATIONS, value) }
        }

    private fun readString(key: String): String? = try {
        prefs.getString(key, null)
    } catch (e: Exception) {
        null
    }

    private fun write(block: SharedPreferences.Editor.() -> Unit) {
        try {
            val editor = prefs.edit()
            editor.block()
            editor.apply()
        } catch (e: Exception) {
            // ignore: settings stay unchanged
        }
    }

    private fun clean(s: String?): String? = s?.trim()?.takeIf { it.isNotEmpty() }

    private fun SharedPreferences.Editor.putOrRemove(key: String, value: String?): SharedPreferences.Editor =
        if (value == null) remove(key) else putString(key, value)

    companion object {
        const val DEFAULT_MODEL = "claude-sonnet-5-5"
        private const val SECURE_FILE = "betanalyst_secure_prefs"
        private const val PLAIN_FILE = "betanalyst_prefs"
        private const val K_ANTHROPIC = "key_anthropic"
        private const val K_FOOTBALL_DATA = "key_football_data"
        private const val K_API_FOOTBALL = "key_api_football"
        private const val K_ODDS_API = "key_odds_api"
        private const val K_MODEL = "claude_model"
        private const val K_ACTIVE_TOURNAMENT = "active_tournament_id"
        private const val K_NOTIFICATIONS = "notifications_enabled"
    }
}
