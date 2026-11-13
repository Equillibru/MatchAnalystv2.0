package com.rk.betanalyst.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rk.betanalyst.core.ApiKeys
import com.rk.betanalyst.core.AppContainer
import com.rk.betanalyst.ui.common.attempt
import com.rk.betanalyst.ui.common.readable
import com.rk.betanalyst.work.ScanDiagnostics
import kotlinx.coroutines.Dispatchers
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

const val DEFAULT_CLAUDE_MODEL = "claude-sonnet-5-5"

data class SettingsUi(
    val loaded: Boolean = false,
    val anthropic: String = "",
    val footballData: String = "",
    val apiFootball: String = "",
    val oddsApi: String = "",
    val model: String = DEFAULT_CLAUDE_MODEL,
    val notifications: Boolean = true,
    val quotas: Map<String, String> = emptyMap(),
    val quotasLoading: Boolean = false,
    val message: String? = null,
    val diagnosticsRunning: Boolean = false,
    val diagnostics: List<String> = emptyList(),
    val aiLoaded: Boolean = false,
    val aiAvailable: Boolean = false,
    val ai: AiResearchSettings = AiResearchSettings(),
    val aiMessage: String? = null,
    val aiCanReset: Boolean = false,
)

class SettingsViewModel(private val container: AppContainer, appContext: Context) : ViewModel() {
    private val aiBridge = AiSettingsBridge(appContext)
    private val _state = MutableStateFlow(SettingsUi())
    val state: StateFlow<SettingsUi> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val r = attempt {
                withContext(Dispatchers.IO) {
                    val s = container.settings
                    val k = s.keys()
                    SettingsUi(
                        loaded = true,
                        anthropic = k.anthropic.orEmpty(),
                        footballData = k.footballData.orEmpty(),
                        apiFootball = k.apiFootball.orEmpty(),
                        oddsApi = k.oddsApi.orEmpty(),
                        model = s.claudeModel.ifBlank { DEFAULT_CLAUDE_MODEL },
                        notifications = s.notificationsEnabled,
                    )
                }
            }
            r.onSuccess { loaded -> _state.value = loaded }
                .onFailure { e -> _state.update { it.copy(loaded = true, message = "Could not read settings: ${e.readable()}") } }
            loadQuotas()
            loadAi()
        }
    }

    fun loadAi() {
        viewModelScope.launch {
            val r = attempt { withContext(Dispatchers.IO) { aiBridge.read(container.settings.claudeModel) } }
            _state.update {
                it.copy(
                    aiLoaded = true,
                    aiAvailable = aiBridge.available,
                    aiCanReset = aiBridge.canReset(),
                    ai = r.getOrElse { AiResearchSettings() },
                )
            }
        }
    }

    fun saveAi(s: AiResearchSettings) {
        viewModelScope.launch {
            val ok = attempt { withContext(Dispatchers.IO) { aiBridge.write(s) } }.getOrDefault(false)
            _state.update {
                it.copy(
                    ai = s.copy(monthSpendUsd = it.ai.monthSpendUsd, costPerFixtureUsd = it.ai.costPerFixtureUsd),
                    aiMessage = if (ok) "AI research settings saved." else "Could not save AI research settings (AI settings not available yet).",
                )
            }
            if (ok) loadAi()
        }
    }

    fun resetSpend() {
        viewModelScope.launch {
            val ok = attempt { withContext(Dispatchers.IO) { aiBridge.resetSpend() } }.getOrDefault(false)
            _state.update { it.copy(aiMessage = if (ok) "Spend estimate reset." else "Reset not available.") }
            if (ok) loadAi()
        }
    }

    fun clearAiMessage() {
        _state.update { it.copy(aiMessage = null) }
    }

    fun loadQuotas() {
        _state.update { it.copy(quotasLoading = true) }
        viewModelScope.launch {
            val q = attempt { withContext(Dispatchers.IO) { container.football.quotas() } }
            _state.update {
                it.copy(
                    quotasLoading = false,
                    quotas = q.getOrElse { e -> mapOf("Error" to e.readable()) },
                )
            }
        }
    }

    fun save(anthropic: String, footballData: String, apiFootball: String, oddsApi: String, model: String, notifications: Boolean) {
        viewModelScope.launch {
            val r = attempt {
                withContext(Dispatchers.IO) {
                    val s = container.settings
                    s.saveKeys(
                        ApiKeys(
                            anthropic = anthropic.trim().ifEmpty { null },
                            footballData = footballData.trim().ifEmpty { null },
                            apiFootball = apiFootball.trim().ifEmpty { null },
                            oddsApi = oddsApi.trim().ifEmpty { null },
                        )
                    )
                    s.claudeModel = model.trim().ifEmpty { DEFAULT_CLAUDE_MODEL }
                    s.notificationsEnabled = notifications
                }
            }
            _state.update {
                it.copy(
                    anthropic = anthropic.trim(),
                    footballData = footballData.trim(),
                    apiFootball = apiFootball.trim(),
                    oddsApi = oddsApi.trim(),
                    model = model.trim().ifEmpty { DEFAULT_CLAUDE_MODEL },
                    notifications = notifications,
                    message = if (r.isSuccess) "Saved." else "Save failed: ${r.exceptionOrNull()?.readable()}",
                )
            }
            if (r.isSuccess) loadQuotas()
        }
    }

    fun runDiagnostics() {
        if (_state.value.diagnosticsRunning) return
        _state.update { it.copy(diagnosticsRunning = true, diagnostics = emptyList()) }
        viewModelScope.launch {
            val r = attempt { withContext(Dispatchers.IO) { ScanDiagnostics.run(container) } }
            _state.update {
                it.copy(
                    diagnosticsRunning = false,
                    diagnostics = r.getOrElse { e -> listOf("Diagnostics crashed: ${e.readable()}") }
                        .ifEmpty { listOf("Diagnostics returned no output.") },
                )
            }
        }
    }

    fun clearMessage() {
        _state.update { it.copy(message = null) }
    }
}
