package com.rk.betanalyst.ui.redesign

import com.rk.betanalyst.v2.DeclutterText
import com.rk.betanalyst.v2.TermsText
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rk.betanalyst.v2.BetFlow
import com.rk.betanalyst.v2.ServerBetStore
import com.rk.betanalyst.v2.ServerMatches
import com.rk.betanalyst.v2.SessionStore
import com.rk.betanalyst.v2.TermsGate
import com.rk.betanalyst.v2.TournamentFlow
import kotlinx.coroutines.launch

/** First sign-in and any later change of terms (FLOWS 2.4). Two separate unticked boxes; Continue only when both are ticked. */
@Composable
fun TermsScreen() {
    val c = rd()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val st by TermsGate.state.collectAsState()
    var age by rememberSaveable { mutableStateOf(false) }
    var terms by rememberSaveable { mutableStateOf(false) }
    // The screen blocks everything under it: taps outside its own controls must not reach the app behind.
    Box(Modifier.fillMaxSize().background(c.bg).pointerInput(Unit) { detectTapGestures { } }) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 28.dp, end = 28.dp, top = 72.dp, bottom = 300.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(TermsText.HEADING, color = c.text, fontSize = 30.sp, fontWeight = FontWeight.Bold)
            Text(DeclutterText.TERMS_SHORT, color = c.text, fontSize = 17.sp)
            RdMore(DeclutterText.TERMS_READ) {
                Text(TermsText.STATEMENT, color = c.muted, fontSize = 15.sp)
                TermsText.POINTS.forEach { Text("•  $it", color = c.muted, fontSize = 15.sp) }
            }
            st.diagnostic?.let { Text(it, color = c.muted, fontSize = 12.sp) }
        }
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(c.bg).padding(start = 28.dp, end = 28.dp, bottom = 36.dp, top = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            RdCheckRow(age, TermsText.AGE) { age = !age }
            RdCheckRow(terms, TermsText.TERMS) { terms = !terms }
            Text(TermsText.UNDER_18, color = c.muted, fontSize = 13.sp)
            if (st.outdated) Text(TermsText.OUTDATED, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            st.message?.let { Text(it, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
            RdPrimaryButton(
                if (st.busy) "Saving..." else "Continue",
                enabled = age && terms && !st.busy && !st.outdated,
                onClick = { scope.launch { TermsGate.accept(context) } },
                modifier = Modifier.padding(top = 8.dp),
            )
            Text(
                "Sign out", color = c.blue, fontSize = 14.sp, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().clickable {
                    SessionStore(context).clear(); ServerMatches.clear(); BetFlow.clear(); ServerBetStore.clear(); TournamentFlow.clear(); TermsGate.reset(); com.rk.betanalyst.v2.ProfileStore.clear(); com.rk.betanalyst.v2.LocalPhotoStore.clear(context)
                    age = false; terms = false
                }.padding(vertical = 12.dp),
            )
        }
    }
}
