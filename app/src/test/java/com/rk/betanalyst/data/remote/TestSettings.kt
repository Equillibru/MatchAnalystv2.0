package com.rk.betanalyst.data.remote

import com.rk.betanalyst.core.ApiKeys
import com.rk.betanalyst.core.SettingsStore

/** In-memory SettingsStore for parser tests (no network call is made by the tests). */
internal class TestSettings(private var k: ApiKeys = ApiKeys(oddsApi = "test", apiFootball = "test", footballData = "test")) : SettingsStore {
    override fun keys(): ApiKeys = k
    override fun saveKeys(k: ApiKeys) {
        this.k = k
    }
    override var claudeModel: String = "claude-sonnet-5-5"
    override var activeTournamentId: Long? = null
    override var notificationsEnabled: Boolean = true
}
