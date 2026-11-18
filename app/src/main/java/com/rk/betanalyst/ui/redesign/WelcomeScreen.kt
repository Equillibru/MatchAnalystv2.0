package com.rk.betanalyst.ui.redesign

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rk.betanalyst.v2.GoogleSignIn
import com.rk.betanalyst.v2.SessionStore
import com.rk.betanalyst.v2.SupabaseApi
import kotlinx.coroutines.launch

/** First run (redesign Welcome.dc.html). [onDone] is called after sign-in or "Continue without signing in". */
@Composable
fun WelcomeScreen(onDone: () -> Unit) {
    val c = rd()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var showTerms by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize().background(c.bg)) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 28.dp, end = 28.dp, top = 72.dp, bottom = 340.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Box(Modifier.size(64.dp).clip(RoundedCornerShape(18.dp)).background(c.green), contentAlignment = Alignment.Center) {
                Text("M", color = c.onGreen, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold)
            }
            Text("Match Analyst", color = c.text, fontSize = 34.sp, fontWeight = FontWeight.Bold)
            Text("Football forecasts and friendly tournaments with virtual money. Nothing here uses real money.", color = c.muted, fontSize = 17.sp)
            Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Point(Icons.Filled.Star, c.green, "One forecast for everyone", "The same numbers for every player, so tournaments stay fair.")
                Point(Icons.Filled.Visibility, c.blue, "Your own model", "Learns on your phone from finished matches. Shown beside the shared forecast, never used for prices.")
                Point(Icons.Filled.EmojiEvents, c.green, "Invite-only tournaments", "Play with friends. Prizes are trophy titles your group chooses.")
            }
        }
        if (showTerms) androidx.compose.ui.window.Dialog(
            onDismissRequest = { showTerms = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) { TermsInfoScreen(onClose = { showTerms = false }) }
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(c.bg).padding(start = 28.dp, end = 28.dp, bottom = 36.dp, top = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("You confirm your age and accept the terms on the next screen.", color = c.muted, fontSize = 14.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            RdPrimaryButton(if (busy) "Signing in..." else "Sign in with Google", enabled = !busy, onClick = {
                val activity = GoogleSignIn.activityOf(context)
                if (activity == null) { message = "Cannot open sign-in here."; return@RdPrimaryButton }
                scope.launch {
                    busy = true; message = null
                    try {
                        val store = SessionStore(context)
                        val api = SupabaseApi(store)
                        val g = GoogleSignIn.request(activity)
                        api.signInWithGoogle(g.idToken, g.rawNonce)
                        com.rk.betanalyst.v2.TermsGate.refresh(context)
                        com.rk.betanalyst.v2.ProfileStore.refresh(context)
                        onDone()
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
            })
            message?.let { Text(it, color = c.muted, fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) }
            // The terms are always readable, before signing in too (owner request 18 Nov).
            Text(
                com.rk.betanalyst.v2.DeclutterText.TERMS_READ, color = c.blue, fontSize = 14.sp, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { showTerms = true }.padding(vertical = 12.dp),
            )
            Text(
                "API keys and other settings can wait: they live under Settings, Advanced.",
                color = c.muted, fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
            )
            // Not in the mockup: a way past the screen for people who only want the older on-phone features.
            Text(
                "Continue without signing in", color = c.blue, fontSize = 14.sp, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().clickable(onClick = onDone).padding(vertical = 12.dp),
            )
        }
    }
}

@Composable
private fun Point(icon: ImageVector, tint: androidx.compose.ui.graphics.Color, title: String, body: String) {
    val c = rd()
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.Top) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(26.dp))
        Column {
            Text(title, color = c.text, fontWeight = FontWeight.Bold)
            Text(body, color = c.muted, fontSize = 14.sp)
        }
    }
}
