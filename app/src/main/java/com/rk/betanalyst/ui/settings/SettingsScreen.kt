package com.rk.betanalyst.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rk.betanalyst.core.AppContainer
import com.rk.betanalyst.ui.common.NumberField
import com.rk.betanalyst.ui.common.Fmt
import com.rk.betanalyst.ui.common.AppCard
import com.rk.betanalyst.ui.theme.LocalBetColors
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import com.rk.betanalyst.ui.common.AppVmFactory
import com.rk.betanalyst.ui.common.KeyValue
import com.rk.betanalyst.ui.common.SectionHeader
import com.rk.betanalyst.ui.common.SwitchRow
import com.rk.betanalyst.ui.onboarding.OnboardingStore

@Composable
fun SettingsScreen(
    container: AppContainer, modifier: Modifier = Modifier,
    onOpenThemes: () -> Unit = {}, onOpenTerms: () -> Unit = {},
) {
    val appContext = LocalContext.current.applicationContext
    val vm: SettingsViewModel = viewModel(factory = AppVmFactory(container) { SettingsViewModel(it, appContext) })
    val ui by vm.state.collectAsStateWithLifecycle()

    if (!ui.loaded) {
        Box(modifier.fillMaxSize()) { CircularProgressIndicator(Modifier.align(Alignment.Center)) }
        return
    }

    // Local editable copies, seeded once the stored values are loaded.
    var anthropic by rememberSaveable(ui.loaded) { mutableStateOf(ui.anthropic) }
    var footballData by rememberSaveable(ui.loaded) { mutableStateOf(ui.footballData) }
    var apiFootball by rememberSaveable(ui.loaded) { mutableStateOf(ui.apiFootball) }
    var oddsApi by rememberSaveable(ui.loaded) { mutableStateOf(ui.oddsApi) }
    var model by rememberSaveable(ui.loaded) { mutableStateOf(ui.model) }
    var notifications by rememberSaveable(ui.loaded) { mutableStateOf(ui.notifications) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Themes moved to the Profile screen (18 Nov); this keeps a way to find them from here.
        SectionHeader("Appearance")
        TextButton(onClick = onOpenThemes) { Text("Choose a theme (on your Profile screen)") }
        DensitySection()
        SectionHeader("Advanced: API keys")
        Text(
            "Stored encrypted on this phone. Free tiers are enough.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        KeyField(
            label = "Anthropic (Claude)",
            value = anthropic,
            onChange = { anthropic = it },
            howTo = "console.anthropic.com → API keys",
            url = "https://console.anthropic.com/settings/keys",
        )
        KeyField(
            label = "football-data.org",
            value = footballData,
            onChange = { footballData = it },
            howTo = "Free sign-up, token comes by email",
            url = "https://www.football-data.org/client/register",
        )
        KeyField(
            label = "API-Football (api-sports.io)",
            value = apiFootball,
            onChange = { apiFootball = it },
            howTo = "Free plan: 100 requests/day",
            url = "https://dashboard.api-football.com/register",
        )
        KeyField(
            label = "The Odds API",
            value = oddsApi,
            onChange = { oddsApi = it },
            howTo = "Free plan: 500 credits/month",
            url = "https://the-odds-api.com/",
        )

        SectionHeader("Claude")
        OutlinedTextField(
            value = model,
            onValueChange = { model = it },
            label = { Text("Model id") },
            supportingText = { Text("Default: $DEFAULT_CLAUDE_MODEL") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        AiResearchSection(ui, vm)

        SectionHeader("Alerts")
        SwitchRow("Notifications for scheduled scans", notifications, { notifications = it })

        Button(
            onClick = { vm.save(anthropic, footballData, apiFootball, oddsApi, model, notifications) },
            modifier = Modifier.fillMaxWidth().height(48.dp),
        ) { Text("Save") }
        ui.message?.let { msg ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(msg, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = { vm.clearMessage() }) { Text("OK") }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionHeader("Free-tier quotas", Modifier.weight(1f))
            IconButton(onClick = { vm.loadQuotas() }, enabled = !ui.quotasLoading) {
                Icon(Icons.Filled.Refresh, contentDescription = "Refresh quotas")
            }
        }
        AppCard {
            Column {
                when {
                    ui.quotasLoading -> LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    ui.quotas.isEmpty() -> Text("No quota info yet.", style = MaterialTheme.typography.bodyMedium)
                    else -> ui.quotas.forEach { (provider, value) -> KeyValue(provider, value) }
                }
            }
        }

        SectionHeader("Diagnostics")
        Text(
            "Checks keys, providers and a test fetch. Use it when a scan fails.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FilledTonalButton(
            onClick = { vm.runDiagnostics() },
            enabled = !ui.diagnosticsRunning,
            modifier = Modifier.fillMaxWidth().height(48.dp),
        ) {
            Icon(Icons.Filled.BugReport, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(if (ui.diagnosticsRunning) "Running…" else "Run diagnostics")
        }
        if (ui.diagnosticsRunning) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        if (ui.diagnostics.isNotEmpty()) {
            DiagnosticsReport(ui.diagnostics)
        }

        SectionHeader("About")
        Text("Match Analyst", style = MaterialTheme.typography.titleSmall)
        TextButton(onClick = onOpenTerms) { Text("Terms and age confirmation") }
        TextButton(onClick = { OnboardingStore.reset(appContext) }) { Text("Show the intro again") }
        Text(
            "Tool for a virtual-money tournament with friends. Probabilities are estimates from public " +
                "data and bookmaker prices. Nothing is guaranteed. Missing data is shown as missing, never invented.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun KeyField(label: String, value: String, onChange: (String) -> Unit, howTo: String, url: String) {
    var visible by rememberSaveable { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current
    Column {
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            label = { Text(label) },
            singleLine = true,
            visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                IconButton(onClick = { visible = !visible }) {
                    Icon(
                        if (visible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                        contentDescription = if (visible) "Hide" else "Show",
                    )
                }
            },
            supportingText = { Text(if (value.isBlank()) "Not set · $howTo" else "Set · $howTo") },
            modifier = Modifier.fillMaxWidth(),
        )
        TextButton(onClick = { runCatching { uriHandler.openUri(url) } }) {
            Text("Get key: ${url.removePrefix("https://").removeSuffix("/")}", fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun AiResearchSection(ui: SettingsUi, vm: SettingsViewModel) {
    val key = if (ui.aiLoaded) "ai-loaded" else "ai-wait"
    var enabled by rememberSaveable(key) { mutableStateOf(ui.ai.researchEnabled) }
    var maxFixtures by rememberSaveable(key) { mutableStateOf(ui.ai.maxFixturesPerScan.toString()) }
    var maxSearches by rememberSaveable(key) { mutableStateOf(ui.ai.maxSearchesPerFixture.toString()) }
    var budget by rememberSaveable(key) { mutableStateOf(Fmt.plain(ui.ai.monthlyBudgetUsd)) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }

    SectionHeader("AI research")
    Text(
        "Claude searches the web for team news (injuries, suspensions, lineups, motivation) on the matches you scan. Costs extra per match.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    AppCard {
        if (!ui.aiAvailable && ui.aiLoaded) {
            Text(
                "AI research settings are not available in this build yet.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        SwitchRow("Research enabled", enabled, { enabled = it })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberField(maxFixtures, { maxFixtures = it }, "Matches/scan (1–10)", Modifier.weight(1f), decimal = false)
            NumberField(maxSearches, { maxSearches = it }, "Searches/match (1–5)", Modifier.weight(1f), decimal = false)
        }
        NumberField(budget, { budget = it }, "Monthly budget \$", Modifier.fillMaxWidth())
        val spend = ui.ai.monthSpendUsd
        if (spend != null) {
            val over = spend >= ui.ai.monthlyBudgetUsd && ui.ai.monthlyBudgetUsd > 0
            KeyValue("Estimated spend this month", "${Fmt.money(spend)} of ${Fmt.money(ui.ai.monthlyBudgetUsd)}", strong = true)
            if (ui.ai.monthlyBudgetUsd > 0) {
                LinearProgressIndicator(
                    progress = { (spend / ui.ai.monthlyBudgetUsd).coerceIn(0.0, 1.0).toFloat() },
                    color = if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (over) {
                Text("Budget reached: research pauses until next month or a reset.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
        ui.ai.costPerFixtureUsd?.let { KeyValue("≈ per researched match", Fmt.money(it)) }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        ui.aiMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                val f = maxFixtures.trim().toIntOrNull()
                val n = maxSearches.trim().toIntOrNull()
                val b = Fmt.parseNum(budget)
                if (f == null || f !in 1..10) {
                    error = "Matches per scan: 1–10."
                } else if (n == null || n !in 1..5) {
                    error = "Searches per match: 1–5."
                } else if (b == null || b < 0.0) {
                    error = "Budget must be 0 or more."
                } else {
                    error = null
                    vm.saveAi(ui.ai.copy(researchEnabled = enabled, maxFixturesPerScan = f, maxSearchesPerFixture = n, monthlyBudgetUsd = b))
                }
            }) { Text("Save") }
            if (spend != null && ui.aiCanReset) {
                OutlinedButton(onClick = { vm.resetSpend() }) { Text("Reset spend") }
            }
        }
    }
}
