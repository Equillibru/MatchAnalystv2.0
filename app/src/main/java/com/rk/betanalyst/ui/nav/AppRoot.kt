@file:OptIn(ExperimentalMaterial3Api::class)

package com.rk.betanalyst.ui.nav

import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.filled.Receipt
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rk.betanalyst.ui.common.AppVmFactory
import com.rk.betanalyst.ui.match.MatchDetailScreen
import com.rk.betanalyst.ui.onboarding.OnboardingOverlay
import com.rk.betanalyst.ui.onboarding.OnboardingStore
import com.rk.betanalyst.ui.onboarding.OnboardingTarget
import com.rk.betanalyst.ui.slip.BetSlipStore
import com.rk.betanalyst.ui.slip.SlipBar
import com.rk.betanalyst.ui.slip.SlipSheet
import com.rk.betanalyst.ui.slip.SlipViewModel
import com.rk.betanalyst.ui.stats.StatsScreen
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SportsSoccer
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import kotlinx.coroutines.flow.catch
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.rk.betanalyst.core.AppContainer
import com.rk.betanalyst.core.Tournament
import com.rk.betanalyst.ui.common.ActiveTournamentStore
import com.rk.betanalyst.ui.scan.ScanScreen
import com.rk.betanalyst.ui.settings.SettingsScreen
import com.rk.betanalyst.ui.suggestions.SuggestionDetailScreen
import com.rk.betanalyst.ui.suggestions.SuggestionsScreen
import com.rk.betanalyst.ui.tournaments.TournamentsScreen
import com.rk.betanalyst.ui.tracker.TrackerScreen

object Routes {
    const val TOURNAMENTS = "tournaments"
    const val SCAN = "scan"
    const val SUGGESTIONS = "suggestions"
    const val DETAIL = "suggestion/{id}"
    const val MATCH = "match/{sid}/{fid}"
    const val TRACKER = "tracker"
    const val STATS = "stats"
    const val SETTINGS = "settings"
    const val ACCOUNT = "account"
    const val MATCHES = "matches"
    const val SERVER_MATCH = "smatch/{id}"
    const val BUILDER = "builder"
    const val CREATE_TOURNAMENT = "tournament/new"
    const val EDIT_TOURNAMENT = "tournament/edit/{id}"
    fun editTournament(id: String) = "tournament/edit/$id"
    const val JOIN = "tournament/join"
    fun serverMatch(id: Long) = "smatch/$id"
    const val PROFILE = "profile"
    const val TERMS = "terms"
    const val AGENT = "agent"
    fun detail(id: Long) = "suggestion/$id"
    /** Fixture ids contain ':' (e.g. "fd:123"), so they are URL-encoded; navigation decodes the argument. */
    fun match(suggestionId: Long, fixtureId: String) = "match/$suggestionId/${Uri.encode(fixtureId)}"
}

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val TABS = listOf(
    Tab(Routes.MATCHES, "Matches", Icons.Filled.Home),
    Tab(Routes.TRACKER, "My bets", Icons.Filled.Receipt),
    Tab(Routes.AGENT, "Agent", Icons.Filled.AutoAwesome),
    Tab(Routes.TOURNAMENTS, "Tournaments", Icons.Filled.EmojiEvents),
    Tab(Routes.STATS, "Stats", Icons.Filled.Analytics),
)

private fun titleFor(route: String?): String = when (route) {
    Routes.TOURNAMENTS -> "Tournaments"
    Routes.SCAN -> "Scan for matches"
    Routes.SUGGESTIONS -> "My scanned picks"
    Routes.MATCHES -> "Matches"
    Routes.PROFILE -> "You"
    Routes.DETAIL -> "Suggestion"
    Routes.MATCH -> "Match"
    Routes.TRACKER -> "Bets"
    Routes.STATS -> "Stats"
    Routes.SETTINGS -> "Settings"
    Routes.ACCOUNT -> "Account"
    Routes.TERMS -> "Terms"
    Routes.AGENT -> "Agent"
    else -> "Match Analyst"
}

private fun NavHostController.goTab(route: String) {
    val start = graph.findStartDestination().id
    when (TabNav.planFor(currentBackStackEntry?.destination?.route, route)) {
        TabNav.Plan.STAY -> Unit
        TabNav.Plan.POP_TO_START -> {
            // Back to the Matches tab: drop everything above it (Settings, Account, match detail, Builder ...).
            if (!popBackStack(start, inclusive = false)) navigate(route) { launchSingleTop = true }
        }
        TabNav.Plan.OPEN_FRESH -> navigate(route) {
            // Leaving Settings / Account / profile: pop them and do not restore a saved stack that might hold them again.
            popUpTo(start) { saveState = false }
            launchSingleTop = true
            restoreState = false
        }
        TabNav.Plan.OPEN_KEEPING_STATE -> navigate(route) {
            popUpTo(start) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }
}

/**
 * Root UI: top bar (title, active tournament switcher, settings), bottom navigation with 5 tabs.
 * [openSuggestionId] opens a suggestion (e.g. from a notification); [onSuggestionOpened] clears it.
 */
@Composable
fun AppRoot(container: AppContainer, openSuggestionId: Long?, onSuggestionOpened: () -> Unit) {
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route

    val activeStore = remember(container) { ActiveTournamentStore.get(container) }
    val activeId by activeStore.id.collectAsStateWithLifecycle()
    val tournamentsFlow = remember(container) {
        container.tracker.tournaments().catch { emit(emptyList()) }
    }
    val tournaments by tournamentsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val activeTournament = tournaments.firstOrNull { it.id == activeId }

    // Wait until NavHost has set its graph (back stack non-empty) before navigating.
    val graphReady = backStack != null
    LaunchedEffect(openSuggestionId, graphReady) {
        val id = openSuggestionId
        if (id != null && graphReady) {
            nav.navigate(Routes.detail(id)) { launchSingleTop = true }
            onSuggestionOpened()
        }
    }

    val showBack = TabNav.showsBack(route)

    val context = LocalContext.current
    val slipVm: SlipViewModel = viewModel(factory = AppVmFactory(container) { SlipViewModel(it) })
    val slipItems by BetSlipStore.items.collectAsStateWithLifecycle()
    var slipOpen by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) { OnboardingStore.load(context) }
    val onboardingDone by OnboardingStore.done.collectAsStateWithLifecycle()
    val showOnboarding = onboardingDone == false

    // Redesigned screens draw their own header (title, subtitle, avatar); the others keep the app bar.
    val ownHeader = route == Routes.MATCHES || route == Routes.TOURNAMENTS || route == Routes.STATS ||
        route == Routes.SERVER_MATCH || route == Routes.BUILDER || route == Routes.CREATE_TOURNAMENT || route == Routes.EDIT_TOURNAMENT || route == Routes.JOIN ||
        route == Routes.AGENT
    val rdc = com.rk.betanalyst.ui.redesign.rd()
    Box(Modifier.fillMaxSize()) {
    Scaffold(
        containerColor = if (ownHeader) rdc.bg else MaterialTheme.colorScheme.background,
        topBar = {
            if (!ownHeader) TopAppBar(
                title = {
                    TitleWithSwitcher(
                        title = titleFor(route),
                        active = activeTournament,
                        tournaments = tournaments,
                        onPick = { activeStore.set(it) },
                        onCreateOrJoin = { nav.goTab(Routes.TOURNAMENTS) },
                    )
                },
                navigationIcon = {
                    if (showBack) {
                        IconButton(onClick = { nav.popBackStack() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    }
                },
                actions = {
                    // S4: one profile button; Account and Settings are entries on the screen it opens.
                    if (route != Routes.PROFILE && route != Routes.ACCOUNT && route != Routes.SETTINGS && route != Routes.TERMS) {
                        IconButton(onClick = { nav.navigate(Routes.PROFILE) { launchSingleTop = true } }) {
                            val pr by com.rk.betanalyst.v2.ProfileStore.state.collectAsStateWithLifecycle()
                            val photo by com.rk.betanalyst.v2.LocalPhotoStore.bitmap.collectAsStateWithLifecycle()
                            com.rk.betanalyst.ui.profile.AvatarView(
                                if (pr.signedIn) pr.avatarId else com.rk.betanalyst.v2.AvatarCatalog.DEFAULT_ID,
                                if (pr.signedIn) pr.initials else "?", 32.dp,
                                Modifier.semantics { contentDescription = "Your profile, themes and settings" },
                                photo = if (pr.signedIn) photo else null,
                            )
                        }
                    }
                },
            )
        },
        bottomBar = {
            Column {
            AnimatedVisibility(
                visible = slipItems.isNotEmpty(),
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                SlipBar(slipItems, onOpen = { slipOpen = true })
            }
            // The bet slip of server matches, docked above the menu on every screen except the full slip itself.
            if (route != Routes.BUILDER) {
                com.rk.betanalyst.ui.redesign.SlipDock(onOpenBuilder = { nav.navigate(Routes.BUILDER) { launchSingleTop = true } })
            }
            // M3: five labels cannot fit at 200% font size. The bar's text is capped at 130% (the icon and the
            // spoken label stay), which keeps "Tournaments" readable instead of clipped. Body text still scales fully.
            val density = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides
                    androidx.compose.ui.unit.Density(density.density, density.fontScale.coerceAtMost(1.3f)),
            ) {
            NavigationBar(containerColor = rdc.nav, contentColor = rdc.muted) {
                TABS.forEach { tab ->
                    val selected = TabNav.selectedTab(route) == tab.route
                    NavigationBarItem(
                        colors = androidx.compose.material3.NavigationBarItemDefaults.colors(
                            selectedIconColor = rdc.green, selectedTextColor = rdc.green,
                            unselectedIconColor = rdc.muted, unselectedTextColor = rdc.muted,
                            indicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                        ),
                        selected = selected,
                        onClick = { nav.goTab(tab.route) },
                        icon = { Icon(tab.icon, contentDescription = null) },
                        label = { Text(tab.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                }
            }
            }
            }
        },
    ) { padding ->
        NavHost(
            navController = nav,
            startDestination = Routes.MATCHES,
            modifier = Modifier.padding(padding).then(if (ownHeader) Modifier.statusBarsPadding() else Modifier),
        ) {
            composable(Routes.MATCHES) {
                com.rk.betanalyst.ui.redesign.MatchesScreen(
                    container = container,
                    tournamentName = activeTournament?.name,
                    onOpenMatch = { id -> nav.navigate(Routes.serverMatch(id)) },
                    onOpenAccount = { nav.navigate(Routes.PROFILE) { launchSingleTop = true } },
                    onScan = { nav.navigate(Routes.SCAN) { launchSingleTop = true } },
                    onScannedPicks = { nav.navigate(Routes.SUGGESTIONS) { launchSingleTop = true } },
                )
            }
            composable(Routes.TOURNAMENTS) {
                TournamentsScreen(
                    container,
                    onCreateServer = { nav.navigate(Routes.CREATE_TOURNAMENT) { launchSingleTop = true } },
                    onJoinServer = { nav.navigate(Routes.JOIN) { launchSingleTop = true } },
                    onOpenBuilder = { nav.navigate(Routes.BUILDER) { launchSingleTop = true } },
                    onEditServer = { id -> nav.navigate(Routes.editTournament(id)) { launchSingleTop = true } },
                )
            }
            composable(Routes.EDIT_TOURNAMENT) { entry ->
                val id = entry.arguments?.getString("id").orEmpty()
                val t = com.rk.betanalyst.v2.BetFlow.state.collectAsState().value.tournaments.firstOrNull { it.id == id }
                if (t == null) {
                    // Gone from the list (deleted or left elsewhere): back to the Tournaments tab.
                    LaunchedEffect(id) { nav.popBackStack() }
                } else {
                    com.rk.betanalyst.ui.redesign.CreateTournamentScreen(
                        onClose = { nav.popBackStack() },
                        onCreated = { _ -> nav.popBackStack() },
                        editing = t,
                    )
                }
            }
            composable(Routes.CREATE_TOURNAMENT) {
                com.rk.betanalyst.ui.redesign.CreateTournamentScreen(
                    onClose = { nav.popBackStack() },
                    onCreated = { _ -> nav.goTab(Routes.TOURNAMENTS) },
                )
            }
            composable(Routes.JOIN) {
                com.rk.betanalyst.ui.redesign.JoinScreen(
                    onClose = { nav.popBackStack() },
                    onJoined = { nav.goTab(Routes.TOURNAMENTS) },
                )
            }
            composable(Routes.SCAN) {
                ScanScreen(
                    container = container,
                    onOpenSuggestion = { id -> nav.navigate(Routes.detail(id)) },
                    onOpenSettings = { nav.navigate(Routes.SETTINGS) { launchSingleTop = true } },
                )
            }
            composable(Routes.SUGGESTIONS) {
                SuggestionsScreen(
                    container = container,
                    onOpen = { id -> nav.navigate(Routes.detail(id)) },
                    onGoScan = { nav.navigate(Routes.SCAN) { launchSingleTop = true } },
                    onGoTournaments = { nav.goTab(Routes.TOURNAMENTS) },
                )
            }
            composable(
                Routes.DETAIL,
                arguments = listOf(navArgument("id") { type = NavType.LongType }),
            ) { entry ->
                val id = entry.arguments?.getLong("id") ?: 0L
                SuggestionDetailScreen(
                    container = container,
                    suggestionId = id,
                    onOpenMatch = { fid -> nav.navigate(Routes.match(id, fid)) },
                )
            }
            composable(
                Routes.MATCH,
                arguments = listOf(
                    navArgument("sid") { type = NavType.LongType },
                    navArgument("fid") { type = NavType.StringType },
                ),
            ) { entry ->
                val sid = entry.arguments?.getLong("sid") ?: 0L
                val fid = entry.arguments?.getString("fid") ?: ""
                MatchDetailScreen(container, sid, fid)
            }
            composable(Routes.AGENT) {
                com.rk.betanalyst.ui.redesign.AgentScreen(
                    container,
                    onOpenBuilder = { nav.navigate(Routes.BUILDER) { launchSingleTop = true } },
                    onOpenSettings = { nav.navigate(Routes.SETTINGS) { launchSingleTop = true } },
                )
            }
            composable(Routes.TRACKER) {
                com.rk.betanalyst.ui.redesign.MyBetsScreen(container, onGoTournaments = { nav.goTab(Routes.TOURNAMENTS) })
            }
            composable(Routes.STATS) {
                StatsScreen(
                    container = container,
                    onGoTournaments = { nav.goTab(Routes.TOURNAMENTS) },
                    onGoBets = { nav.goTab(Routes.TRACKER) },
                )
            }
            composable(Routes.PROFILE) {
                com.rk.betanalyst.ui.profile.ProfileScreen(
                    onAccount = { nav.navigate(Routes.ACCOUNT) { launchSingleTop = true } },
                    onTerms = { nav.navigate(Routes.TERMS) { launchSingleTop = true } },
                    onSettings = { nav.navigate(Routes.SETTINGS) { launchSingleTop = true } },
                )
            }
            composable(Routes.TERMS) {
                com.rk.betanalyst.ui.redesign.TermsInfoScreen(onClose = null)
            }
            composable(
                Routes.SERVER_MATCH,
                arguments = listOf(navArgument("id") { type = NavType.LongType }),
            ) { entry ->
                com.rk.betanalyst.ui.redesign.MatchDetailServerScreen(
                    fixtureId = entry.arguments?.getLong("id") ?: 0L,
                    onBack = { nav.popBackStack() },
                    onOpenBuilder = { nav.navigate(Routes.BUILDER) { launchSingleTop = true } },
                )
            }
            composable(Routes.BUILDER) {
                com.rk.betanalyst.ui.redesign.BuilderScreen(
                    container, onClose = { nav.popBackStack() }, onViewBets = { nav.goTab(Routes.TRACKER) },
                    onJoin = { nav.navigate(Routes.JOIN) { launchSingleTop = true } },
                )
            }
            composable(Routes.ACCOUNT) {
                com.rk.betanalyst.v2.AccountScreen()
            }
            composable(Routes.SETTINGS) {
                SettingsScreen(
                    container,
                    onOpenThemes = { nav.navigate(Routes.PROFILE) { launchSingleTop = true } },
                    onOpenTerms = { nav.navigate(Routes.TERMS) { launchSingleTop = true } },
                )
            }
        }
    }

    if (slipOpen) {
        SlipSheet(
            vm = slipVm,
            onDismiss = { slipOpen = false },
            onToast = { msg -> Toast.makeText(context, msg, Toast.LENGTH_SHORT).show() },
        )
    }

    if (showOnboarding) {
        com.rk.betanalyst.ui.redesign.WelcomeScreen(onDone = {
            OnboardingStore.finish(context)
            nav.goTab(Routes.MATCHES)
        })
    }

    // A1: an invite link opens the join screen with its code; the rules are shown before anything is joined.
    val joinCode by com.rk.betanalyst.v2.JoinLink.code.collectAsStateWithLifecycle()
    LaunchedEffect(joinCode, graphReady) {
        if (joinCode != null && graphReady) nav.navigate(Routes.JOIN) { launchSingleTop = true }
    }

    // A1: the terms screen covers everything until age and the current terms are confirmed on the server.
    LaunchedEffect(Unit) {
        com.rk.betanalyst.v2.TermsGate.refresh(context)
        com.rk.betanalyst.v2.ProfileStore.refresh(context)
    }
    val terms by com.rk.betanalyst.v2.TermsGate.state.collectAsStateWithLifecycle()
    if (terms.status == com.rk.betanalyst.v2.TermsGate.Status.Needed) {
        com.rk.betanalyst.ui.redesign.TermsScreen()
    }
    }
}

@Composable
private fun TitleWithSwitcher(
    title: String,
    active: Tournament?,
    tournaments: List<Tournament>,
    onPick: (Long) -> Unit,
    onCreateOrJoin: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        Column {
            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // S4: the tournament chip is always visible and always tappable, even with one tournament.
            androidx.compose.material3.Surface(
                onClick = { open = true },
                shape = androidx.compose.foundation.shape.RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                ) {
                    Text(
                        active?.name ?: "No tournament",
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Icon(Icons.Filled.ArrowDropDown, contentDescription = "Switch tournament, or create or join one")
                }
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("Create or join a tournament") },
                onClick = {
                    open = false
                    onCreateOrJoin()
                },
            )
            tournaments.forEach { t ->
                DropdownMenuItem(
                    text = { Text(t.name) },
                    onClick = {
                        onPick(t.id)
                        open = false
                    },
                    leadingIcon = if (t.id == active?.id) {
                        { Icon(Icons.Filled.Check, contentDescription = null) }
                    } else {
                        null
                    },
                )
            }
        }
    }
}
