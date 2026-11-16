package com.rk.betanalyst.v2

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.rk.betanalyst.ui.common.oneStop
import com.rk.betanalyst.ui.common.speak
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

private fun pct(p: Double?): String = if (p == null) "-" else "${(p * 100).roundToInt()}%"

private fun kickoffText(iso: String): String = try {
    OffsetDateTime.parse(iso).atZoneSameInstant(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("EEE d MMM HH:mm"))
} catch (e: Exception) { iso }

/** Account (Google sign-in) and a read-only list of fixtures with the Shared forecast. */
@Composable
fun AccountScreen() {
    val context = LocalContext.current
    val store = remember { SessionStore(context) }
    val api = remember { SupabaseApi(store) }
    val scope = rememberCoroutineScope()

    var session by remember { mutableStateOf(store.load()) }
    var profile by remember { mutableStateOf<Profile?>(null) }
    var fixtures by remember { mutableStateOf<List<FixtureWithForecast>?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var adultAndTerms by remember { mutableStateOf(false) }
    var termsNote by remember { mutableStateOf<String?>(null) }
    var myPhase by remember { mutableStateOf<MyModelPhase>(MyModelPhase.Loading) }
    val myModel = remember {
        MyModelController(context, (context.applicationContext as com.rk.betanalyst.BetAnalystApp).container, api)
    }

    suspend fun loadData() {
        val s = session ?: return
        try {
            profile = api.myProfile(s.userId)
            val list = api.upcomingFixtures()
            fixtures = list
            message = null
            // My model runs on its own: the shared forecast above never waits for it.
            myPhase = MyModelPhase.Loading
            scope.launch { myPhase = myModel.refresh(list) { myPhase = it } }
        } catch (e: SupabaseException) {
            if (e.code == 401) { session = null; store.clear() }
            message = e.message
        } catch (e: java.io.IOException) {
            message = "No connection. Shared forecasts need internet; the rest of the app still works offline."
        } catch (e: Exception) {
            message = "Could not read data: ${e.message}"
        }
    }

    LaunchedEffect(session?.userId) { if (session != null) { busy = true; loadData(); busy = false } }

    LazyColumn(
        Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            if (session == null) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Sign in", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Bet Analyst is a simulation with virtual money. Signing in with Google lets you see the " +
                            "shared forecasts. Your existing on-device data and features are not affected.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = adultAndTerms, onCheckedChange = { adultAndTerms = it })
                        Text("I am 18 or older and accept the terms of this game (virtual money only).",
                            style = MaterialTheme.typography.bodyMedium)
                    }
                    Button(
                        enabled = adultAndTerms && !busy,
                        onClick = {
                            val activity = GoogleSignIn.activityOf(context)
                            if (activity == null) { message = "Cannot open sign-in here."; return@Button }
                            scope.launch {
                                busy = true; message = null
                                try {
                                    val g = GoogleSignIn.request(activity)
                                    session = api.signInWithGoogle(g.idToken, g.rawNonce)
                                    termsNote = if (api.acceptTerms()) null
                                    else "Age and terms were not recorded on the server yet (function not deployed)."
                                } catch (e: androidx.credentials.exceptions.GetCredentialCancellationException) {
                                    message = "Sign-in cancelled."
                                } catch (e: androidx.credentials.exceptions.GetCredentialException) {
                                    message = "Google sign-in failed: ${e.type} ${e.message ?: ""}".trim()
                                } catch (e: java.io.IOException) {
                                    message = e.message ?: "Network problem."
                                } catch (e: Exception) {
                                    message = "Sign-in failed: ${e.message}"
                                }
                                busy = false
                            }
                        },
                    ) { Text(if (busy) "Signing in..." else "Sign in with Google") }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Account", style = MaterialTheme.typography.titleLarge)
                    Text("Signed in as ${session?.email ?: session?.userId}")
                    Text(
                        profile?.let { "Profile: ${it.displayName} (avatar ${it.avatarId})" } ?: "Profile: loading or not found",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    termsNote?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(enabled = !busy, onClick = {
                            scope.launch { busy = true; loadData(); busy = false }
                        }) { Text("Refresh") }
                        OutlinedButton(onClick = {
                            store.clear(); session = null; profile = null; fixtures = null; message = null
                        }) { Text("Sign out") }
                    }
                }
            }
        }
        message?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }

        if (session != null) {
            item { Text("Upcoming matches", style = MaterialTheme.typography.titleMedium) }
            val list = fixtures
            if (list == null) {
                item { Text(if (busy) "Loading..." else "") }
            } else if (list.isEmpty()) {
                item { Text("No upcoming matches on the server yet.") }
            } else {
                items(list, key = { it.id }) { f -> FixtureCard(f, myPhase) }
                item { Text("Bets are priced from the shared forecast.", style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

@Composable
private fun FixtureCard(f: FixtureWithForecast, myPhase: MyModelPhase) {
    val now = remember { System.currentTimeMillis() }
    val fc = f.forecast
    val mine = ((myPhase as? MyModelPhase.Ready)?.results?.get(f.id) as? MyModelResult.Ready)?.probs
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = if (fc != null) Modifier.speak(MatchCardText.spoken(f, fc, mine)) else Modifier.oneStop(),
            ) {
                Text("${f.competition} - ${kickoffText(f.kickoffAt)}", style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Badge(f.homeName)
                    Text(f.homeName, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f, fill = false))
                    Text("v", style = MaterialTheme.typography.bodyMedium)
                    Badge(f.awayName)
                    Text(f.awayName, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f, fill = false))
                }
                // Flag row: data age and time to kickoff (PRD: a flag with every match).
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Flag(MatchCardText.oddsAge(now, f.odds))
                    Flag(MatchCardText.kickoffIn(now, f.kickoffAt))
                }
                if (fc == null) {
                    Text("No forecast yet.", style = MaterialTheme.typography.bodyMedium)
                } else {
                    Text("Shared forecast", style = MaterialTheme.typography.labelLarge)
                    Text("The same for everyone. Every bet is priced from this.", style = MaterialTheme.typography.bodySmall)
                    ForecastRow(fc.home, fc.draw, fc.away)
                    Text("Over 2.5 goals ${pct(fc.over25)}   Both teams to score ${pct(fc.bttsYes)}", style = MaterialTheme.typography.bodyMedium)
                    MatchCardText.homePays(f.odds)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    MyModelRow(fc, myPhase, f.id)
                    Text(MyModelText.UNDER_BOTH, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

/** Placeholder badge: three letters. Real club badges arrive with team image URLs (M6). */
@Composable
private fun Badge(name: String) {
    androidx.compose.material3.Surface(
        shape = androidx.compose.foundation.shape.CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.size(36.dp).clearAndSetSemantics {},
    ) {
        androidx.compose.foundation.layout.Box(contentAlignment = Alignment.Center) {
            Text(MatchCardText.initials(name), style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun Flag(text: String) {
    if (text.isBlank()) return
    androidx.compose.material3.Surface(
        shape = androidx.compose.foundation.shape.RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    ) { Text(text, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) }
}

/** Home / Draw / Away: whole percent over a bar. The same style for the Shared forecast and My model rows. */
@Composable
private fun ForecastRow(home: Double?, draw: Double?, away: Double?) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        listOf("Home" to home, "Draw" to draw, "Away" to away).forEach { (label, p) ->
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(pct(p), style = MaterialTheme.typography.titleLarge)
                Text(label, style = MaterialTheme.typography.bodySmall)
                androidx.compose.material3.LinearProgressIndicator(
                    progress = { (p ?: 0.0).toFloat().coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/** The "My model" row under the shared row (C27). No Add button, no colour, nothing sent anywhere. */
@Composable
private fun MyModelRow(fc: SharedForecast, phase: MyModelPhase, fixtureId: Long) {
    Text(MyModelText.LABEL, style = MaterialTheme.typography.labelLarge)
    Text(MyModelText.EXPLAINER, style = MaterialTheme.typography.bodySmall)
    when (phase) {
        MyModelPhase.Loading -> Text("...", style = MaterialTheme.typography.bodyMedium)
        is MyModelPhase.CatchingUp -> Text(MyModelText.catchingUp(phase.n), style = MaterialTheme.typography.bodyMedium)
        MyModelPhase.Error -> Text(MyModelText.NOT_AVAILABLE, style = MaterialTheme.typography.bodyMedium)
        is MyModelPhase.Ready -> when (val r = phase.results[fixtureId]) {
            null, MyModelResult.Unavailable -> Text(MyModelText.NOT_AVAILABLE_FOR_MATCH, style = MaterialTheme.typography.bodyMedium)
            MyModelResult.NotCovered -> Text(MyModelText.NOT_COVERED, style = MaterialTheme.typography.bodyMedium)
            MyModelResult.TeamNotMatched -> Text(MyModelText.TEAM_NOT_MATCHED, style = MaterialTheme.typography.bodyMedium)
            is MyModelResult.Ready -> {
                val p = r.probs
                ForecastRow(p.home, p.draw, p.away)
                Text("Over 2.5 goals ${pct(p.over25)}   Both teams to score ${pct(p.bttsYes)}", style = MaterialTheme.typography.bodyMedium)
                if (r.limited) Text(MyModelText.LIMITED, style = MaterialTheme.typography.bodySmall)
                Text(MyModelText.learnedFrom(phase.learnedFrom), style = MaterialTheme.typography.bodySmall)
                for (line in MyModelText.disagreements(fc, p)) Text(line, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
