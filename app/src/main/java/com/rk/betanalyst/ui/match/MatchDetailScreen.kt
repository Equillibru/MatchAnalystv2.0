@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.rk.betanalyst.ui.match

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rk.betanalyst.core.AppContainer
import com.rk.betanalyst.core.Market
import com.rk.betanalyst.core.ModelView
import com.rk.betanalyst.core.Selection
import com.rk.betanalyst.core.SuggestionSet
import com.rk.betanalyst.ui.common.AppCard
import com.rk.betanalyst.ui.common.AppVmFactory
import com.rk.betanalyst.ui.common.GapLine
import com.rk.betanalyst.ui.common.Speak
import com.rk.betanalyst.ui.common.speak
import com.rk.betanalyst.ui.common.ErrorCard
import com.rk.betanalyst.ui.common.Fmt
import com.rk.betanalyst.ui.common.Pill
import com.rk.betanalyst.ui.common.ProbChip
import com.rk.betanalyst.ui.common.SectionHeader
import com.rk.betanalyst.ui.common.attempt
import com.rk.betanalyst.ui.common.expectedValue
import com.rk.betanalyst.ui.common.readable
import com.rk.betanalyst.ui.slip.AddToSlipButton
import com.rk.betanalyst.ui.slip.BetSlipStore
import com.rk.betanalyst.ui.slip.slipItemForSingle
import com.rk.betanalyst.ui.slip.slipKeySingle
import com.rk.betanalyst.ui.suggestions.ExplainLine
import com.rk.betanalyst.ui.suggestions.WhyThisPick
import com.rk.betanalyst.ui.suggestions.isNewsLine
import com.rk.betanalyst.ui.suggestions.isResearchNote
import com.rk.betanalyst.ui.theme.LocalBetColors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

// ---------------------------------------------------------------------------------------------
// Pure data assembly (everything comes from the stored SuggestionSet; nothing is invented)
// ---------------------------------------------------------------------------------------------

/** One evaluated pick for this fixture and where it appears in the suggestion. */
data class MatchPick(val sel: Selection, val roles: List<String>)

data class Triple3P(val home: Double, val draw: Double, val away: Double)

data class TwoWay(val label: String, val model: Double?, val market: Double?)

data class MatchData(
    val fixtureId: String,
    val matchLabel: String,
    val home: String,
    val away: String,
    val kickoff: Long?,
    val competition: String?,
    val model: ModelView?,
    val picks: List<MatchPick>,
    val modelResult: Triple3P?,
    val marketResult: Triple3P?,
    val overUnder: TwoWay?,
    val btts: TwoWay?,
    val news: List<String>,
    val notes: List<String>,
    val stakeSuggestion: Double,
)

private fun splitTeams(label: String): Pair<String, String> {
    for (sep in listOf(" v ", " vs ", " vs. ", " - ", " – ")) {
        val i = label.indexOf(sep)
        if (i > 0) return label.substring(0, i).trim() to label.substring(i + sep.length).trim()
    }
    return label to ""
}

private fun picksFor(set: SuggestionSet, fixtureId: String): List<MatchPick> {
    val roles = LinkedHashMap<String, Pair<Selection, MutableList<String>>>()
    fun add(sel: Selection, role: String) {
        if (sel.fixtureId != fixtureId) return
        val k = "${sel.market.name}|${sel.pick}|${sel.line ?: ""}"
        val entry = roles.getOrPut(k) { sel to mutableListOf() }
        if (role !in entry.second) entry.second += role
    }
    set.single?.let { add(it, "Single pick") }
    set.singleAlternatives.forEach { add(it, "Alternative single") }
    set.sameGameBuilder?.legs?.forEach { add(it, "Same-game leg") }
    set.multiBuilders.forEach { b ->
        val tier = b.tier?.name?.lowercase()?.replaceFirstChar { it.uppercase() } ?: "Multi"
        b.legs.forEach { add(it, "$tier multi leg") }
    }
    return roles.values.map { (sel, r) -> MatchPick(sel, r.toList()) }
}

private fun resultTriple(picks: List<MatchPick>, market: Boolean): Triple3P? {
    fun p(pick: String): Double? {
        val sel = picks.firstOrNull { it.sel.market == Market.MATCH_RESULT && it.sel.pick == pick }?.sel ?: return null
        return if (market) sel.marketProbability else sel.modelProbability
    }
    val h = p("1") ?: return null
    val d = p("X") ?: return null
    val a = p("2") ?: return null
    return Triple3P(h, d, a)
}

private fun isLine25(sel: Selection): Boolean =
    sel.line?.let { kotlin.math.abs(it - 2.5) < 1e-6 } ?: sel.pick.contains("2.5")

/** Over 2.5 from ModelView, else from an evaluated Over/Under 2.5 pick (Under converted as 1 − p). */
private fun overUnder(mv: ModelView?, picks: List<MatchPick>): TwoWay? {
    val sel = picks.map { it.sel }.firstOrNull { it.market == Market.TOTAL_GOALS && isLine25(it) }
    val under = sel?.pick?.trim()?.startsWith("Under", ignoreCase = true) == true
    val selModel = sel?.modelProbability?.let { if (under) 1.0 - it else it }
    val selMarket = sel?.marketProbability?.let { if (under) 1.0 - it else it }
    val model = mv?.pOver25 ?: selModel
    if (model == null && selMarket == null) return null
    return TwoWay("Over 2.5 goals", model, selMarket)
}

private fun bothScore(mv: ModelView?, picks: List<MatchPick>): TwoWay? {
    val sel = picks.map { it.sel }.firstOrNull { it.market == Market.BTTS }
    val no = sel?.pick?.trim()?.let { it.equals("No", true) || it.startsWith("BTTS No", true) } == true
    val selModel = sel?.modelProbability?.let { if (no) 1.0 - it else it }
    val selMarket = sel?.marketProbability?.let { if (no) 1.0 - it else it }
    val model = mv?.pBtts ?: selModel
    if (model == null && selMarket == null) return null
    return TwoWay("Both teams score", model, selMarket)
}

fun buildMatchData(set: SuggestionSet, fixtureId: String): MatchData? {
    val picks = picksFor(set, fixtureId)
    val mv = set.modelViews[fixtureId]
    val first = picks.firstOrNull()?.sel
    if (first == null && mv == null) return null
    val label = first?.matchLabel ?: fixtureId
    val (home, away) = splitTeams(label)
    val modelResult = mv?.let { Triple3P(it.pHome, it.pDraw, it.pAway) } ?: resultTriple(picks, market = false)
    val mh = mv?.marketHome
    val md = mv?.marketDraw
    val ma = mv?.marketAway
    val marketResult = if (mh != null && md != null && ma != null) Triple3P(mh, md, ma) else resultTriple(picks, market = true)
    val news = picks.flatMap { p -> p.sel.reasons.filter { isNewsLine(it) } }.distinct()
    val names = listOf(home, away).filter { it.length >= 3 }
    val notes = set.notes.filter { n ->
        isResearchNote(n) && names.any { n.contains(it, ignoreCase = true) }
    }
    return MatchData(
        fixtureId = fixtureId,
        matchLabel = label,
        home = home,
        away = away,
        kickoff = first?.kickoff,
        competition = set.competitions[fixtureId] ?: picks.firstNotNullOfOrNull { it.sel.competition },
        model = mv,
        picks = picks,
        modelResult = modelResult,
        marketResult = marketResult,
        overUnder = overUnder(mv, picks),
        btts = bothScore(mv, picks),
        news = news,
        notes = notes,
        stakeSuggestion = set.stakeSuggestion,
    )
}

// ---------------------------------------------------------------------------------------------
// ViewModel
// ---------------------------------------------------------------------------------------------

data class MatchUi(
    val loading: Boolean = true,
    val set: SuggestionSet? = null,
    val data: MatchData? = null,
    val error: String? = null,
)

class MatchDetailViewModel(
    private val container: AppContainer,
    private val suggestionId: Long,
    private val fixtureId: String,
) : ViewModel() {
    private val _state = MutableStateFlow(MatchUi())
    val state: StateFlow<MatchUi> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val r = attempt { container.scans.suggestion(suggestionId) }
            val set = r.getOrNull()
            _state.value = when {
                r.isFailure -> MatchUi(loading = false, error = "Could not load: ${r.exceptionOrNull()?.readable() ?: "unknown error"}")
                set == null -> MatchUi(loading = false, error = "Suggestion not found.")
                else -> {
                    val d = buildMatchData(set, fixtureId)
                    MatchUi(loading = false, set = set, data = d, error = if (d == null) "This match is not part of the suggestion." else null)
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Screen
// ---------------------------------------------------------------------------------------------

@Composable
fun MatchDetailScreen(container: AppContainer, suggestionId: Long, fixtureId: String, modifier: Modifier = Modifier) {
    val vm: MatchDetailViewModel = viewModel(
        key = "match-$suggestionId-$fixtureId",
        factory = AppVmFactory(container) { MatchDetailViewModel(it, suggestionId, fixtureId) },
    )
    val ui by vm.state.collectAsStateWithLifecycle()
    val slip by BetSlipStore.items.collectAsStateWithLifecycle()
    var help by rememberSaveable { mutableStateOf(false) }

    Box(modifier.fillMaxSize()) {
        val set = ui.set
        val d = ui.data
        when {
            ui.loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            set == null || d == null -> Column(Modifier.padding(16.dp)) { ErrorCard(ui.error ?: "Match not found.") }
            else -> LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                item(key = "header") { Scoreboard(d, onHelp = { help = true }) }
                item(key = "probs") { ProbabilityCard(d) }
                val reasons = d.model?.reasons ?: emptyList()
                if (reasons.isNotEmpty()) {
                    item(key = "model-why") {
                        AppCard {
                            SectionHeader("What the model sees")
                            reasons.forEach { ExplainLine(it, "›", MaterialTheme.colorScheme.primary) }
                        }
                    }
                }
                if (d.news.isNotEmpty() || d.notes.isNotEmpty()) {
                    item(key = "news") {
                        AppCard {
                            SectionHeader("News and sources")
                            d.news.forEach { ExplainLine(it, "", Color.Unspecified, news = true) }
                            d.notes.filter { it !in d.news }.forEach {
                                ExplainLine(it, "•", MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                item(key = "picks-head") {
                    Column {
                        SectionHeader("Picks evaluated for this match (${d.picks.size})")
                        Text(
                            "Sorted by the gap between the model and the bookmaker price. Tap Add to put one in the bet builder as a single.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (d.picks.isEmpty()) {
                    item(key = "no-picks") {
                        Text(
                            "No picks from this match made it into the suggestion.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                val sorted = d.picks.sortedWith(
                    compareByDescending<MatchPick> { it.sel.edge }
                        .thenByDescending { expectedValue(it.sel.modelProbability, it.sel.odds) ?: -9.0 }
                        .thenByDescending { it.sel.modelProbability },
                )
                items(sorted, key = { "${it.sel.market.name}|${it.sel.pick}|${it.sel.line ?: ""}" }) { p ->
                    val key = slipKeySingle(set, p.sel)
                    PickCard(
                        pick = p,
                        inSlip = slip.any { it.key == key },
                        onSlip = { BetSlipStore.toggle(slipItemForSingle(set, p.sel, "Single")) },
                    )
                }
                item(key = "foot") {
                    Text(
                        "Estimates only, not guarantees. Virtual-money tournament.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }

    if (help) HowToReadSheet(onDismiss = { help = false })
}

/** Header styled like a scoreboard: the "score" is each side's expected goals, when the model has them. */
@Composable
private fun Scoreboard(d: MatchData, onHelp: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val mv = d.model
    AppCard(container = cs.surfaceContainerHighest) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                d.competition ?: "Competition not given",
                style = MaterialTheme.typography.labelLarge,
                color = cs.tertiary,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (mv != null) ConfidenceBadge(mv.confidence)
            TextButton(onClick = onHelp) {
                Icon(Icons.Filled.Info, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("How to read")
            }
        }
        TeamLine(d.home, mv?.expectedHomeGoals, mv?.homeRating)
        if (d.away.isNotBlank()) TeamLine(d.away, mv?.expectedAwayGoals, mv?.awayRating)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                d.kickoff?.let { "Kickoff ${Fmt.dateTime(it)}" } ?: "Kickoff time unknown",
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            if (mv != null) {
                Text("expected goals", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun TeamLine(name: String, xg: Double?, rating: Double?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (rating != null) {
                Text(
                    "Rating " + String.format(java.util.Locale.US, "%.2f", rating),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (xg != null) {
            Text(
                String.format(java.util.Locale.US, "%.2f", xg),
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun ConfidenceBadge(level: String) {
    val bc = LocalBetColors.current
    val cs = MaterialTheme.colorScheme
    when (level.uppercase()) {
        "HIGH" -> Pill("High confidence", bc.high, bc.onHigh)
        "MEDIUM" -> Pill("Medium confidence", bc.mid, bc.onMid)
        else -> Pill("Low confidence", cs.surfaceVariant, cs.onSurfaceVariant)
    }
}

@Composable
private fun ProbabilityCard(d: MatchData) {
    val model = d.modelResult
    val market = d.marketResult
    if (model == null && market == null && d.overUnder == null && d.btts == null) {
        AppCard {
            SectionHeader("Result chances")
            Text(
                "No 1X2 probabilities were stored for this match. Newer scans include them.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    // One orchestrated moment: the bars fill once when the screen opens.
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val fill by animateFloatAsState(if (shown) 1f else 0f, animationSpec = tween(700), label = "probFill")

    AppCard {
        SectionHeader("Result chances")
        if (model != null || market != null) {
            Row(Modifier.fillMaxWidth()) {
                Text("Home", style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                Text("Draw", style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
                Text("Away", style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f), textAlign = TextAlign.End)
            }
            if (model != null) ResultBar("Model", model, fill)
            if (market != null) ResultBar("Market", market, fill)
            if (model != null && market != null) {
                val diffs = listOf(
                    "home" to model.home - market.home,
                    "draw" to model.draw - market.draw,
                    "away" to model.away - market.away,
                )
                val (which, gap) = diffs.maxByOrNull { kotlin.math.abs(it.second) } ?: ("" to 0.0)
                val pts = kotlin.math.round(gap * 100).toInt()
                if (kotlin.math.abs(pts) >= 3) {
                    Text(
                        "Biggest difference: model rates the $which ${kotlin.math.abs(pts)} points " +
                            (if (pts > 0) "higher" else "lower") + " than the market.",
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalBetColors.current.accent,
                    )
                } else {
                    Text(
                        "Model and market agree within 3 points.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else if (market == null) {
                Text(
                    "No bookmaker 1X2 price for this match.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        d.overUnder?.let { TwoWayRow(it, fill) }
        d.btts?.let { TwoWayRow(it, fill) }
    }
}

@Composable
private fun ResultBar(label: String, p: Triple3P, fill: Float) {
    val cs = MaterialTheme.colorScheme
    val homeC = cs.primary
    val drawC = cs.outline
    val awayC = cs.tertiary
    val total = (p.home + p.draw + p.away).takeIf { it > 0.0 } ?: 1.0
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.width(56.dp))
            Text(Fmt.pct(p.home), style = MaterialTheme.typography.titleSmall, color = homeC, modifier = Modifier.weight(1f))
            Text(Fmt.pct(p.draw), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
            Text(Fmt.pct(p.away), style = MaterialTheme.typography.titleSmall, color = awayC, modifier = Modifier.weight(1f), textAlign = TextAlign.End)
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(12.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(cs.surfaceVariant),
        ) {
            Row(Modifier.fillMaxWidth(fill.coerceIn(0.001f, 1f)).height(12.dp)) {
                Box(Modifier.weight((p.home / total).toFloat().coerceAtLeast(0.001f)).height(12.dp).background(homeC))
                Box(Modifier.weight((p.draw / total).toFloat().coerceAtLeast(0.001f)).height(12.dp).background(drawC))
                Box(Modifier.weight((p.away / total).toFloat().coerceAtLeast(0.001f)).height(12.dp).background(awayC))
            }
        }
    }
}

@Composable
private fun TwoWayRow(t: TwoWay, fill: Float) {
    val cs = MaterialTheme.colorScheme
    val bc = LocalBetColors.current
    HorizontalDivider(color = cs.outlineVariant, modifier = Modifier.padding(vertical = 4.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(t.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(
            listOfNotNull(
                t.model?.let { "${Fmt.pct(it)} model" },
                t.market?.let { "${Fmt.pct(it)} market" },
            ).joinToString("  "),
            style = MaterialTheme.typography.titleSmall,
        )
    }
    t.model?.let { MiniBar(it, bc.seriesModel, fill) }
    t.market?.let { MiniBar(it, bc.seriesMarket, fill) }
}

@Composable
private fun MiniBar(p: Double, color: Color, fill: Float) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Box(
            Modifier
                .fillMaxWidth((p.toFloat() * fill).coerceIn(0.001f, 1f))
                .height(6.dp)
                .background(color),
        )
    }
}

@Composable
private fun PickCard(pick: MatchPick, inSlip: Boolean, onSlip: () -> Unit) {
    val sel = pick.sel
    val cs = MaterialTheme.colorScheme
    val bc = LocalBetColors.current
    val gapPts = Fmt.gapPoints(sel.modelProbability, sel.odds)
    val gap = sel.marketProbability?.let { sel.modelProbability - it }
    AppCard(container = cs.surfaceContainerHigh) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.speak(
                Speak.join(
                    Fmt.market(sel.market), sel.pick,
                    if (sel.odds != null) Speak.odds(sel.odds) else "no bookmaker price, fair odds ${Fmt.odds(sel.fairOdds)}",
                    Speak.percent(sel.modelProbability)?.let { "model chance $it" },
                    sel.marketProbability?.let { m -> Speak.percent(m)?.let { "market $it" } },
                ),
            ),
        ) {
            Column(Modifier.weight(1f)) {
                Text(Fmt.market(sel.market), style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                Text(sel.pick, style = MaterialTheme.typography.titleLarge)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    sel.odds?.let { Fmt.odds(it) } ?: "fair ${Fmt.odds(sel.fairOdds)}",
                    style = MaterialTheme.typography.titleLarge,
                    color = if (sel.odds == null) cs.onSurfaceVariant else cs.onSurface,
                )
                Text(if (sel.odds != null) "odds" else "no price", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ProbChip(sel.modelProbability, suffix = " model")
            sel.marketProbability?.let { Pill("${Fmt.pct(it)} market", cs.surfaceVariant, cs.onSurfaceVariant) }
            sel.learnedProbability?.let { Pill("${Fmt.pct(it)} learning", cs.surfaceVariant, cs.onSurfaceVariant) }
        }
        GapLine(gapPts, sel.odds)
        if (gap != null) {
            val pts = kotlin.math.round(gap * 100).toInt()
            Text(
                when {
                    pts > 0 -> "Model is $pts points above the market"
                    pts < 0 -> "Model is ${-pts} points below the market"
                    else -> "Model matches the market"
                },
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        }
        Text(
            pick.roles.joinToString(", "),
            style = MaterialTheme.typography.labelSmall,
            color = cs.tertiary,
        )
        WhyThisPick(sel, "Why")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.weight(1f))
            AddToSlipButton(inSlip = inSlip, onClick = onSlip, compact = true)
        }
    }
}

@Composable
private fun HowToReadSheet(onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("How to read this", style = MaterialTheme.typography.headlineSmall)
            HelpItem(
                "Expected goals",
                "The big numbers next to each team are the goals the model expects on average. 1.60 against 0.90 means the home side should create clearly more.",
            )
            HelpItem(
                "Model and market bars",
                "Model is our estimate. Market is the bookmaker's price with its margin removed. Where they differ by 3 points or more, one of them is probably wrong.",
            )
            HelpItem(
                "Gap",
                "The model's chance minus the chance the bookmaker's price implies (1 ÷ odds), in points. At odds 2.00 the price implies 50%. It shows how far two estimates are apart. It is not a recommendation.",
            )
            HelpItem(
                "Confidence",
                "How much data the learning model has on both teams. Low confidence means the numbers are rougher.",
            )
            HelpItem(
                "Fair price",
                "When there is no bookmaker price the app shows the fair price (1 ÷ chance). Enter the real odds when you bet.",
            )
            Text(
                "Missing numbers are left out, never invented.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun HelpItem(title: String, body: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        Text(body, style = MaterialTheme.typography.bodyMedium)
    }
}
