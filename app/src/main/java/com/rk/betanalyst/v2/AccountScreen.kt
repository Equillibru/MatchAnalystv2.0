package com.rk.betanalyst.v2

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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

    suspend fun loadData() {
        val s = session ?: return
        try {
            profile = api.myProfile(s.userId)
            fixtures = api.upcomingFixtures()
            message = null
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
                items(list, key = { it.id }) { f -> FixtureCard(f) }
                item { Text("Bets are priced from the shared forecast.", style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

@Composable
private fun FixtureCard(f: FixtureWithForecast) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("${f.homeName} v ${f.awayName}", style = MaterialTheme.typography.titleSmall)
            Text("${f.competition} - ${kickoffText(f.kickoffAt)}", style = MaterialTheme.typography.bodySmall)
            val fc = f.forecast
            if (fc == null) {
                Text("No forecast yet.", style = MaterialTheme.typography.bodyMedium)
            } else {
                Text("Shared forecast", style = MaterialTheme.typography.labelLarge)
                Text("The same for everyone. Every bet is priced from this.", style = MaterialTheme.typography.bodySmall)
                Text("Home ${pct(fc.home)}   Draw ${pct(fc.draw)}   Away ${pct(fc.away)}")
                Text("Over 2.5 goals ${pct(fc.over25)}   Both teams to score ${pct(fc.bttsYes)}")
            }
        }
    }
}
