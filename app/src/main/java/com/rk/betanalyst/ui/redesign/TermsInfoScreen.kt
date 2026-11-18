package com.rk.betanalyst.ui.redesign

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rk.betanalyst.v2.SessionStore
import com.rk.betanalyst.v2.TermsGate
import com.rk.betanalyst.v2.TermsLogic
import com.rk.betanalyst.v2.TermsText
import kotlinx.coroutines.launch

/**
 * "Terms and disclaimer": the same terms text as the first-sign-in gate (COPY C28, wording unchanged), always reachable.
 * Shows the acceptance state ("Accepted on <date>" or "Not accepted yet"); when not accepted and signed in, the two boxes and an
 * Accept button that calls accept_terms. Signed out, the text can still be read.
 * [onClose] non-null draws its own header with a Close button (used as an overlay on the sign-in screen); null when the
 * app bar above already has a Back button (used as a route from the profile).
 */
@Composable
fun TermsInfoScreen(onClose: (() -> Unit)?) {
    val c = rd()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val st by TermsGate.state.collectAsState()
    val signedIn = remember { SessionStore(context).load() != null }
    LaunchedEffect(Unit) { if (signedIn) TermsGate.refresh(context) }
    var age by rememberSaveable { mutableStateOf(false) }
    var terms by rememberSaveable { mutableStateOf(false) }

    val status = when {
        !signedIn -> "Sign in to see whether you have accepted the terms."
        st.accepted -> TermsLogic.statusLine(st.acceptedAt, true)
        st.status == TermsGate.Status.Unknown && st.diagnostic == null -> "Checking..."
        else -> TermsLogic.statusLine(null, false)
    }

    Box(
        Modifier.fillMaxSize().background(c.bg).pointerInput(Unit) { detectTapGestures { } },
    ) {
        Column(Modifier.fillMaxSize()) {
            if (onClose != null) RdFormHeader(TermsText.MENU_TITLE, null, onClose)
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(TermsText.HEADING, color = c.text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                Text(status, color = c.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text(TermsText.STATEMENT, color = c.text, fontSize = 15.sp)
                Text(TermsText.SHORT_POINTS_HEADING, color = c.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                TermsText.POINTS.forEach { Text("•  $it", color = c.muted, fontSize = 15.sp) }
                Text(TermsText.UNDER_18, color = c.muted, fontSize = 13.sp)
                Text(TermsText.DISCLAIMER_HEADING, color = c.text, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                Text(TermsText.DISCLAIMER_LEAD, color = c.text, fontSize = 15.sp)
                TermsText.DISCLAIMER_POINTS.forEach { Text("•  $it", color = c.muted, fontSize = 15.sp) }
                st.diagnostic?.let { Text(it, color = c.muted, fontSize = 12.sp) }
            }
            if (signedIn && !st.accepted) {
                Column(Modifier.fillMaxWidth().background(c.bg).padding(start = 20.dp, end = 20.dp, bottom = 24.dp, top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    RdCheckRow(age, TermsText.AGE) { age = !age }
                    RdCheckRow(terms, TermsText.TERMS) { terms = !terms }
                    if (st.outdated) Text(TermsText.OUTDATED, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    st.message?.let { Text(it, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
                    RdPrimaryButton(
                        if (st.busy) "Saving..." else "Accept",
                        enabled = age && terms && !st.busy && !st.outdated,
                        onClick = { scope.launch { TermsGate.accept(context) } },
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            } else if (!signedIn) {
                Text(TermsText.SIGN_IN_TO_ACCEPT, color = c.muted, fontSize = 13.sp, modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 24.dp))
            }
        }
    }
}
