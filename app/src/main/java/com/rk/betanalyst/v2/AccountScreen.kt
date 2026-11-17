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

/** Account: a small profile and sign-out screen. Matches and forecasts live on the Matches tab. */
@Composable
fun AccountScreen() {
    val context = LocalContext.current
    val store = remember { SessionStore(context) }
    val api = remember { SupabaseApi(store) }
    val scope = rememberCoroutineScope()

    var session by remember { mutableStateOf(store.load()) }
    var profile by remember { mutableStateOf<Profile?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var adultAndTerms by remember { mutableStateOf(false) }
    var termsNote by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(session?.userId) {
        val s = session ?: return@LaunchedEffect
        try { profile = api.myProfile(s.userId) } catch (e: SupabaseException) {
            if (e.code == 401) { session = null; store.clear() }
            message = e.message
        } catch (e: java.io.IOException) {
            message = "No connection. The rest of the app still works offline."
        } catch (e: Exception) { message = "Could not read your profile: ${e.message}" }
    }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (session == null) {
            Text("Sign in", style = MaterialTheme.typography.titleLarge)
            Text(
                "Bet Analyst is a simulation with virtual money. Signing in with Google lets you see the " +
                    "shared forecasts. Your existing on-device data and features are not affected.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = adultAndTerms, onCheckedChange = { adultAndTerms = it })
                Text("I am 18 or older and accept the terms of this game (virtual money only).", style = MaterialTheme.typography.bodyMedium)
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
        } else {
            Text("Account", style = MaterialTheme.typography.titleLarge)
            Text("Signed in as ${session?.email ?: session?.userId}")
            Text(
                profile?.let { "Profile: ${it.displayName} (avatar ${it.avatarId})" } ?: "Profile: loading or not found",
                style = MaterialTheme.typography.bodyMedium,
            )
            termsNote?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            OutlinedButton(onClick = {
                store.clear(); session = null; profile = null; message = null; ServerMatches.clear(); BetFlow.clear(); ServerBetStore.clear()
            }) { Text("Sign out") }
        }
        message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (store.memoryOnly) Text(SessionStore.MEMORY_ONLY_NOTE, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
