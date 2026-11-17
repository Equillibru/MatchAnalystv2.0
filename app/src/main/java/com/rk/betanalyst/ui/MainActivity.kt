package com.rk.betanalyst.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rk.betanalyst.BetAnalystApp
import com.rk.betanalyst.R
import com.rk.betanalyst.ui.nav.AppRoot
import com.rk.betanalyst.ui.theme.BetAnalystTheme
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {

    /** Suggestion to open, from a notification tap ("suggestionId" Long extra). */
    private val pendingSuggestionId = MutableStateFlow<Long?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        // Window background matching the Compose theme (light/dark). The launch frame itself also needs
        // android:theme="@style/Theme.BetAnalyst" in the manifest (requested in NOTES_UI.md, Round 4).
        setTheme(R.style.Theme_BetAnalyst)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as BetAnalystApp).container
        if (savedInstanceState == null) { readSuggestionExtra(intent); readJoinLink(intent) }

        setContent {
            BetAnalystTheme {
                NotificationPermissionRequest()
                val pending by pendingSuggestionId.collectAsStateWithLifecycle()
                AppRoot(
                    container = container,
                    openSuggestionId = pending,
                    onSuggestionOpened = { pendingSuggestionId.value = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readSuggestionExtra(intent)
        readJoinLink(intent)
    }

    /** betanalyst://join/CODE opens the join screen with the code; nothing is joined until the user taps Join. */
    private fun readJoinLink(intent: Intent?) {
        val code = com.rk.betanalyst.v2.InviteApi.codeFromLink(intent?.dataString) ?: return
        com.rk.betanalyst.v2.JoinLink.set(code)
        intent?.data = null
    }

    private fun readSuggestionExtra(intent: Intent?) {
        if (intent == null || !intent.hasExtra(EXTRA_SUGGESTION_ID)) return
        val id = intent.getLongExtra(EXTRA_SUGGESTION_ID, -1L)
        if (id > 0L) pendingSuggestionId.value = id
        intent.removeExtra(EXTRA_SUGGESTION_ID)
    }

    companion object {
        const val EXTRA_SUGGESTION_ID = "suggestionId"
    }
}

@Composable
private fun NotificationPermissionRequest() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { /* no-op */ }
    LaunchedEffect(Unit) {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}
