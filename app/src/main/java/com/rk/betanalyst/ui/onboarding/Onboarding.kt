package com.rk.betanalyst.ui.onboarding

import android.content.Context
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** First-run intro state in SharedPreferences ("ui_onboarding"), observable so Settings can show it again. */
object OnboardingStore {
    private const val PREFS = "ui_onboarding"
    private const val KEY_DONE = "done_v1"

    /** null until loaded. */
    private val _done = MutableStateFlow<Boolean?>(null)
    val done: StateFlow<Boolean?> = _done.asStateFlow()

    fun load(context: Context) {
        if (_done.value != null) return
        _done.value = try {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_DONE, false)
        } catch (e: Exception) {
            true // never block the app on a prefs failure
        }
    }

    fun finish(context: Context) = write(context, true)

    fun reset(context: Context) = write(context, false)

    private fun write(context: Context, value: Boolean) {
        _done.value = value
        try {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_DONE, value).apply()
        } catch (e: Exception) {
            // in-memory value still applies for this session
        }
    }
}

enum class OnboardingTarget { SETTINGS, TOURNAMENTS, SCAN }

private data class Step(
    val title: String,
    val body: String,
    val action: String,
    val icon: ImageVector,
    val target: OnboardingTarget,
)

private val STEPS = listOf(
    Step(
        title = "Add your API keys",
        body = "Fixtures come from football-data.org, prices from The Odds API, stats and news from API-Football. " +
            "A Claude key adds a written review. All have free plans; keys stay encrypted on this phone.",
        action = "Open Settings",
        icon = Icons.Filled.Settings,
        target = OnboardingTarget.SETTINGS,
    ),
    Step(
        title = "Create your tournament",
        body = "Enter the start balance, the goal and the staking rule you agreed with your friends. " +
            "You can run several tournaments; switch between them from the top bar.",
        action = "Open Tournaments",
        icon = Icons.Filled.EmojiEvents,
        target = OnboardingTarget.TOURNAMENTS,
    ),
    Step(
        title = "Find your first matches",
        body = "Pick dates, tick the matches you care about and scan. Add the picks you like to the bet builder, " +
            "then place them in one tap and mark them Won or Lost on the Bets tab.",
        action = "Open Matches",
        icon = Icons.Filled.Search,
        target = OnboardingTarget.SCAN,
    ),
)

/**
 * Three-card first-run intro. [doneSteps] marks steps already completed (e.g. keys set, a tournament exists).
 * [onFinish] is called with a target when the user taps a step's action, or null for Skip / Done.
 */
@Composable
fun OnboardingOverlay(doneSteps: Set<OnboardingTarget>, onFinish: (OnboardingTarget?) -> Unit) {
    var index by rememberSaveable { mutableIntStateOf(0) }
    val cs = MaterialTheme.colorScheme
    Surface(color = cs.background, modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp, vertical = 16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Match Analyst", style = MaterialTheme.typography.titleLarge, color = cs.primary, modifier = Modifier.weight(1f))
                TextButton(onClick = { onFinish(null) }) { Text("Skip") }
            }
            Spacer(Modifier.height(24.dp))
            Text(
                "Three steps to your first tracked bet",
                style = MaterialTheme.typography.headlineMedium,
            )
            Spacer(Modifier.height(24.dp))
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Crossfade(targetState = index, animationSpec = tween(250), label = "onboardingStep") { i ->
                    val step = STEPS[i]
                    StepCard(i, step, done = step.target in doneSteps, onAction = { onFinish(step.target) })
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                    STEPS.indices.forEach { i ->
                        Surface(
                            shape = CircleShape,
                            color = if (i == index) cs.primary else cs.outlineVariant,
                            modifier = Modifier.size(if (i == index) 10.dp else 8.dp),
                        ) {}
                    }
                }
                if (index > 0) TextButton(onClick = { index -= 1 }) { Text("Back") }
                Spacer(Modifier.width(8.dp))
                if (index < STEPS.size - 1) {
                    OutlinedButton(onClick = { index += 1 }) { Text("Next") }
                } else {
                    OutlinedButton(onClick = { onFinish(null) }) { Text("Done") }
                }
            }
        }
    }
}

@Composable
private fun StepCard(i: Int, step: Step, done: Boolean, onAction: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        color = cs.surfaceContainerHigh,
        shape = RoundedCornerShape(28.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = CircleShape, color = cs.primaryContainer, contentColor = cs.onPrimaryContainer, modifier = Modifier.size(56.dp)) {
                    Box(contentAlignment = Alignment.Center) { Icon(step.icon, contentDescription = null, modifier = Modifier.size(28.dp)) }
                }
                Spacer(Modifier.width(14.dp))
                Text("Step ${i + 1} of ${STEPS.size}", style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
            }
            Text(step.title, style = MaterialTheme.typography.headlineSmall)
            Text(step.body, style = MaterialTheme.typography.bodyLarge)
            if (done) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = cs.primary, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Already done", style = MaterialTheme.typography.bodyMedium, color = cs.primary)
                }
            }
            Button(onClick = onAction, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text(step.action) }
        }
    }
}
