package com.rk.betanalyst.ui.redesign

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import com.rk.betanalyst.v2.MatchDensity
import com.rk.betanalyst.v2.MatchRowText
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rk.betanalyst.BetAnalystApp
import com.rk.betanalyst.core.AppContainer
import com.rk.betanalyst.v2.CompetitionFilter
import com.rk.betanalyst.v2.CompetitionOrder
import com.rk.betanalyst.v2.Rounds
import com.rk.betanalyst.v2.DeclutterText
import com.rk.betanalyst.v2.TipFocus
import com.rk.betanalyst.v2.FixtureWithForecast
import com.rk.betanalyst.v2.MatchCardText
import com.rk.betanalyst.v2.MatchFilter
import com.rk.betanalyst.v2.MatchFilters
import com.rk.betanalyst.v2.ExpandedStrip
import com.rk.betanalyst.v2.MatchSort
import com.rk.betanalyst.v2.MatchSortLogic
import com.rk.betanalyst.v2.MyModelPhase
import com.rk.betanalyst.v2.MyModelResult
import com.rk.betanalyst.v2.MyModelText
import com.rk.betanalyst.v2.ServerMatches
import com.rk.betanalyst.v2.SessionStore
import com.rk.betanalyst.v2.SharedForecast
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal fun kickoffShort(iso: String): String = try {
    OffsetDateTime.parse(iso).atZoneSameInstant(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("EEE HH:mm"))
} catch (e: Exception) { iso }

internal fun kickoffLong(iso: String): String = try {
    OffsetDateTime.parse(iso).atZoneSameInstant(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("EEE d MMM, HH:mm"))
} catch (e: Exception) { iso }

@Composable
internal fun profileInitials(): String {
    val context = LocalContext.current
    val email = remember { SessionStore(context).load()?.email }
    val local = email?.substringBefore('@')?.filter { it.isLetter() }.orEmpty()
    return if (local.isEmpty()) "?" else local.take(2).uppercase()
}

/** Matches tab: Compact (default): one short row per match under sticky day headers; Comfortable: the full cards. */
@OptIn(ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun MatchesScreen(
    container: AppContainer,
    tournamentName: String?,
    onOpenMatch: (Long) -> Unit,
    onOpenAccount: () -> Unit,
    onScan: () -> Unit,
    onScannedPicks: () -> Unit,
) {
    val context = LocalContext.current
    val c = rd()
    val st by ServerMatches.state.collectAsState()
    var refreshTick by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    LaunchedEffect(refreshTick) { ServerMatches.refresh(context, container) }

    val today = remember { LocalDate.now() }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val list = st.fixtures
    val filter = chosen?.let { runCatching { MatchFilter.valueOf(it) }.getOrNull() }
        ?: (list?.let { MatchFilters.default(it, today) } ?: MatchFilter.ALL)
    var info by remember { mutableStateOf<InfoKind?>(null) }
    androidx.compose.runtime.remember { MatchDensityStore.init(context) }
    val density by MatchDensityStore.id.collectAsState()
    val compact = density == MatchDensity.COMPACT
    val stacked = MatchRowText.stackedForecast(LocalDensity.current.fontScale, LocalConfiguration.current.screenWidthDp)
    var expandedId by rememberSaveable { mutableStateOf<Long?>(null) }
    androidx.compose.runtime.remember { MatchSortStore.init(context) }
    androidx.compose.runtime.remember { MatchGroupStore.init(context) }
    val grouped by MatchGroupStore.on.collectAsState()
    androidx.compose.runtime.remember { CompetitionFoldStore.init(context) }
    val foldedKeys by CompetitionFoldStore.collapsed.collectAsState()
    val sort by MatchSortStore.sort.collectAsState()
    androidx.compose.runtime.remember { MatchCompetitionStore.init(context) }
    val savedComps by MatchCompetitionStore.selected.collectAsState()
    // A saved competition with no match loaded any more is ignored, so the list is never empty because of an old choice.
    val comps = CompetitionFilter.clean(savedComps, list)
    val setComps: (Set<String>) -> Unit = { MatchCompetitionStore.set(context, it) }
    val inComps = list?.let { CompetitionFilter.apply(it, comps) }
    val setSort: (MatchSort) -> Unit = { MatchSortStore.set(context, it.normalised()) }
    var sortOpen by remember { mutableStateOf(false) }
    var filterOpen by remember { mutableStateOf(false) }
    // Sorting and filtering only re-order and narrow what is already loaded: no network call, My model numbers stay on the phone.
    val myProbs: (Long) -> com.rk.betanalyst.engine.ml.MlProbs? = { id -> ExpandedStrip.myProbs(st.my, id) }
    // Opening a match from the list clears a tip highlight left by an earlier tap on a tip card.
    val openMatch: (Long) -> Unit = { id -> TipFocus.clear(); onOpenMatch(id) }

    Column(Modifier.fillMaxSize().background(c.bg)) {
        if (compact) {
            CompactTopBar(sort, onOpenSort = { sortOpen = true }, onOpenFilter = { filterOpen = true }, competitions = comps) { AvatarButton(profileInitials(), onOpenAccount) }
        } else {
            ScreenHeader("Matches", tournamentName?.let { "Tournament: $it" } ?: "No tournament yet") {
                AvatarButton(profileInitials(), onOpenAccount)
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MatchFilter.values().forEach { f -> RdChip(f.label, f == filter) { chosen = f.name } }
                SortFilterButtons(sort, { sortOpen = true }, { filterOpen = true }, comps)
            }
        }
        // Drag the list down to refresh the matches (same as "Refresh matches" below the list).
        androidx.compose.material3.pulltorefresh.PullToRefreshBox(
            isRefreshing = st.loading && list != null,
            onRefresh = { refreshTick++ },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = if (compact) PaddingValues(start = 12.dp, end = 12.dp, top = 0.dp, bottom = 16.dp)
            else PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 16.dp),
            verticalArrangement = if (compact) Arrangement.spacedBy(0.dp) else Arrangement.spacedBy(14.dp),
        ) {
            when {
                !st.signedIn -> item { NoticeCard("Sign in to see the shared forecasts.", "Sign in", onOpenAccount) }
                st.error != null -> item { NoticeCard(st.error ?: "", "Try again") { refreshTick++ } }
                list == null -> item { Text(if (st.loading) "Loading matches..." else "", color = c.muted) }
                else -> {
                    val compList = inComps ?: list
                    val shown = compList.filter { MatchFilters.matches(filter, it.kickoffAt, today) }
                    if (compList.isNotEmpty()) item(key = "tips") {
                        TipsSection(compList, st.my, filter, today) { t -> TipFocus.set(t.fixture.id, t.pick.code); onOpenMatch(t.fixture.id) }
                    }
                    if (shown.isEmpty()) {
                        item {
                            Text(
                                if (list.isEmpty()) "No matches on the server yet."
                                else if (comps.isNotEmpty()) "No matches in the chosen competitions for ${filter.label.lowercase()}."
                                else "No matches for ${filter.label.lowercase()}.",
                                color = c.muted, fontSize = 15.sp,
                            )
                        }
                    }
                    val ranked = MatchSortLogic.apply(shown, sort, myProbs)
                    if (shown.isNotEmpty() && ranked.isEmpty()) item { Text(MatchSortLogic.emptyMessage(sort, st.my), color = c.muted, fontSize = 15.sp) }
                    if (compact && sort.ranking) {
                        if (ranked.isNotEmpty()) stickyHeader(key = "sort-header") { SortedHeader(sort, ranked.size) { setSort(MatchSortLogic.setMarket(sort, null)) } }
                        items(ranked, key = { it.id }) { f ->
                            CompactMatchRow(
                                f, st.my, expanded = expandedId == f.id, stacked = stacked, sort = sort,
                                onToggle = { expandedId = if (expandedId == f.id) null else f.id },
                                onOpen = { openMatch(f.id) }, onInfo = { info = it },
                            )
                        }
                    } else if (compact && grouped) {
                        // Default: one section per competition and round. Every loaded match of that round is in it, on any day,
                        // each row with its own date and time. The day filter only chooses which sections show (Rounds.kt).
                        val visible = MatchSortLogic.apply(compList, sort, myProbs).map { it.id }.toSet()
                        val sections = Rounds.sections(compList, visible) { MatchFilters.matches(filter, it.kickoffAt, today) }
                        sections.forEach { sec ->
                            val folded = sec.key in foldedKeys
                            item(key = "comp-${sec.id}") {
                                CompetitionHeader(sec.flag, Rounds.title(sec), sec.items.size, folded) { CompetitionFoldStore.toggle(context, sec.key) }
                            }
                            if (!folded) items(sec.items, key = { it.id }) { f ->
                                CompactMatchRow(
                                    f, st.my, expanded = expandedId == f.id, stacked = stacked, sort = MatchSort.DEFAULT,
                                    onToggle = { expandedId = if (expandedId == f.id) null else f.id },
                                    onOpen = { openMatch(f.id) }, onInfo = { info = it }, withDate = true,
                                )
                            }
                        }
                    } else if (compact) {
                        MatchRowText.byDay(ranked).forEach { g ->
                            stickyHeader(key = "day-${g.date}") { DayHeader(MatchRowText.dayLabel(g.date, today), g.items.size) }
                            items(g.items, key = { it.id }) { f ->
                                CompactMatchRow(
                                    f, st.my, expanded = expandedId == f.id, stacked = stacked, sort = MatchSort.DEFAULT,
                                    onToggle = { expandedId = if (expandedId == f.id) null else f.id },
                                    onOpen = { openMatch(f.id) }, onInfo = { info = it },
                                )
                            }
                        }
                    } else {
                        items(ranked, key = { it.id }) { f ->
                            MatchCard(f, st.my, onClick = { openMatch(f.id) }, onInfo = { info = it }, longTime = sort.ranking)
                        }
                    }
                }
            }
            item {
                RdMore(DeclutterText.MORE, Modifier.padding(top = 4.dp)) {
                    LinkRow("Scan for new matches", onScan)
                    LinkRow("My scanned picks", onScannedPicks)
                    LinkRow(if (st.loading) "Refreshing..." else "Refresh matches") { refreshTick++ }
                }
            }
        }
        }
    }
    if (sortOpen) {
        val dayShown = inComps?.filter { MatchFilters.matches(filter, it.kickoffAt, today) } ?: emptyList()
        SortSheet(sort, setSort, count = { MatchSortLogic.apply(dayShown, it.normalised(), myProbs).size }, onDismiss = { sortOpen = false })
    }
    if (filterOpen) {
        FilterSheet(
            sort, setSort, filter, onDay = { chosen = it.name }, tournamentName = tournamentName,
            count = { s, d -> MatchSortLogic.apply(inComps?.filter { MatchFilters.matches(d, it.kickoffAt, today) } ?: emptyList(), s.normalised(), myProbs).size },
            onResetDay = { chosen = null }, onDismiss = { filterOpen = false },
            grouped = grouped, onGrouped = { MatchGroupStore.set(context, it) },
            competitionSections = CompetitionFilter.sections(list ?: emptyList(), list?.filter { MatchFilters.matches(filter, it.kickoffAt, today) } ?: emptyList()),
            competitions = comps, onCompetitions = setComps,
            foldKeys = if (grouped && !sort.ranking && inComps != null) {
                val vis = MatchSortLogic.apply(inComps, sort, myProbs).map { it.id }.toSet()
                Rounds.sections(inComps, vis) { MatchFilters.matches(filter, it.kickoffAt, today) }.map { it.key }.distinct()
            } else emptyList(),
            onFoldAll = { keys, fold -> CompetitionFoldStore.setAll(context, keys, fold) },
        )
    }
    info?.let { k -> InfoDialog(k, (st.my as? MyModelPhase.Ready)?.learnedFrom, onDismiss = { info = null }) }
}

@Composable
internal fun LinkRow(text: String, onClick: () -> Unit) {
    val c = rd()
    Box(
        Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(24.dp)).background(c.inner).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
}

@Composable
private fun NoticeCard(text: String, action: String, onAction: () -> Unit) {
    val c = rd()
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.card).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(text, color = c.text, fontSize = 15.sp)
        RdPrimaryButton(action, onAction)
    }
}

enum class InfoKind { FORECASTS, GAP }

/** One match card: kickoff, two team rows with badges, Shared forecast, My model. Nothing else (gap, odds age, competition: match detail). */
@Composable
fun MatchCard(f: FixtureWithForecast, my: MyModelPhase, onClick: () -> Unit, onInfo: (InfoKind) -> Unit, longTime: Boolean = false) {
    val c = rd()
    val fc = f.forecast
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.card).clickable(onClick = onClick).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(if (longTime) kickoffLong(f.kickoffAt) else kickoffShort(f.kickoffAt), color = c.muted, fontSize = 13.sp)
        TeamRow(f.homeName, f.homeImage)
        TeamRow(f.awayName, f.awayImage)
        if (fc == null) {
            Text("No forecast yet.", color = c.muted, fontSize = 14.sp)
        } else {
            ForecastBlock("Shared forecast", "same for everyone", c.green, fc.home, fc.draw, fc.away, big = true) { onInfo(InfoKind.FORECASTS) }
            MyModelBlock(fc, my, f.id, big = false, onInfo = { onInfo(InfoKind.FORECASTS) })
        }
    }
}

@Composable
private fun TeamRow(name: String, imageUrl: String?) {
    val c = rd()
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        TeamBadge(name, imageUrl = imageUrl)
        Text(name, color = c.text, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    }
}

/** My model: smaller and blue, or one muted line when there is nothing to show. No Add button, ever. */
@Composable
fun MyModelBlock(fc: SharedForecast, phase: MyModelPhase, fixtureId: Long, big: Boolean, onInfo: () -> Unit) {
    val c = rd()
    when (phase) {
        MyModelPhase.Loading -> Text("My model: loading...", color = c.muted, fontSize = 13.sp)
        is MyModelPhase.CatchingUp -> Text(MyModelText.catchingUp(phase.n), color = c.muted, fontSize = 13.sp)
        MyModelPhase.Error -> Text(MyModelText.NOT_AVAILABLE, color = c.muted, fontSize = 13.sp)
        is MyModelPhase.Ready -> when (val r = phase.results[fixtureId]) {
            null, MyModelResult.Unavailable -> Text(MyModelText.NOT_AVAILABLE_FOR_MATCH, color = c.muted, fontSize = 13.sp)
            MyModelResult.NotCovered -> Text(MyModelText.NOT_COVERED, color = c.muted, fontSize = 13.sp)
            MyModelResult.TeamNotMatched -> Text(MyModelText.TEAM_NOT_MATCHED, color = c.muted, fontSize = 13.sp)
            is MyModelResult.Ready -> ForecastBlock(
                "My model", "on your phone", c.blue,
                r.probs.home, r.probs.draw, r.probs.away, big = big, onInfo = onInfo,
            )
        }
    }
}

@Composable
fun InfoDialog(kind: InfoKind, learnedFrom: Int?, onDismiss: () -> Unit) {
    val body = when (kind) {
        InfoKind.FORECASTS -> buildString {
            append("Shared forecast: The same for everyone. Every bet is priced from this.\n\n")
            append("My model: ").append(MyModelText.EXPLAINER)
            if (learnedFrom != null) append("\n\n").append(MyModelText.learnedFrom(learnedFrom))
            append("\n\n").append(MyModelText.UNDER_BOTH)
        }
        InfoKind.GAP -> MyModelText.GAP_HELP
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (kind == InfoKind.GAP) "What the gap means" else "Two forecasts") },
        text = { Text(body) },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
