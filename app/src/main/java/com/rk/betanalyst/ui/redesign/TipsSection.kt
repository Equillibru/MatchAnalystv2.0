package com.rk.betanalyst.ui.redesign

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rk.betanalyst.v2.ExpandedStrip
import com.rk.betanalyst.v2.FixtureWithForecast
import com.rk.betanalyst.v2.MatchFilter
import com.rk.betanalyst.v2.MatchRowText
import com.rk.betanalyst.v2.MyModelPhase
import com.rk.betanalyst.v2.StringKv
import com.rk.betanalyst.v2.Tip
import com.rk.betanalyst.v2.TipBasis
import com.rk.betanalyst.v2.TipSource
import com.rk.betanalyst.v2.TipsLogic
import com.rk.betanalyst.v2.TipsPref
import com.rk.betanalyst.v2.TipsText
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.LocalDate

/** Collapsed state and source of the Tips section, remembered on this phone only (SharedPreferences "ui_tips"). Never sent anywhere. */
object TipsStore {
    private val _collapsed = MutableStateFlow(false)
    val collapsed: StateFlow<Boolean> = _collapsed.asStateFlow()
    private val _source = MutableStateFlow(TipSource.AUTO)
    val source: StateFlow<TipSource> = _source.asStateFlow()
    @Volatile private var loaded = false

    private fun pref(context: Context) = TipsPref(object : StringKv {
        private val sp = context.applicationContext.getSharedPreferences("ui_tips", Context.MODE_PRIVATE)
        override fun get(key: String): String? = sp.getString(key, null)
        override fun put(key: String, value: String) { sp.edit().putString(key, value).apply() }
    })

    fun init(context: Context) {
        if (loaded) return
        loaded = true
        val p = pref(context)
        _collapsed.value = p.collapsed(); _source.value = p.source()
    }

    fun setCollapsed(context: Context, v: Boolean) { _collapsed.value = v; loaded = true; pref(context).setCollapsed(v) }
    fun setSource(context: Context, s: TipSource) { _source.value = s; loaded = true; pref(context).setSource(s) }
}

/**
 * Tips of the day (docs/v2/mobile/TIPS.md): header (title and day, source chip, info icon, fold arrow) and, when open, a row of compact
 * cards you scroll sideways. All of it is computed on the phone from the matches already loaded; no request is made.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun TipsSection(
    fixtures: List<FixtureWithForecast>, my: MyModelPhase, filter: MatchFilter, today: LocalDate, onOpenTip: (Tip) -> Unit,
) {
    val c = rd()
    val context = LocalContext.current
    androidx.compose.runtime.remember { TipsStore.init(context) }
    val collapsed by TipsStore.collapsed.collectAsState()
    val source by TipsStore.source.collectAsState()
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    // A match that kicks off while the screen is open drops out of the tips within a minute.
    LaunchedEffect(Unit) { while (true) { delay(60_000); nowMs = System.currentTimeMillis() } }
    var info by remember { mutableStateOf(false) }
    val result = remember(fixtures, my, source, filter, today, nowMs / 60_000) {
        TipsLogic.select(fixtures, nowMs, today, source, { id -> ExpandedStrip.myProbs(my, id) }, filter)
    }

    Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 4.dp)) {
        FlowRow(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Row(
                Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(10.dp)).clickable { TipsStore.setCollapsed(context, !collapsed) }
                    .semantics(mergeDescendants = true) { role = Role.Button; stateDescription = if (collapsed) "Collapsed" else "Expanded" }
                    .padding(end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(TipsText.heading(result.day, today), color = c.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
                Icon(if (collapsed) Icons.Filled.ExpandMore else Icons.Filled.ExpandLess, contentDescription = if (collapsed) TipsText.EXPAND else TipsText.COLLAPSE, tint = c.muted)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(16.dp)).clickable { TipsStore.setSource(context, source.next()) }
                        .semantics { contentDescription = TipsText.sourceSpoken(source); role = Role.Button }
                        .padding(vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        source.chip, color = c.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(c.inner).padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
                Box(
                    Modifier.size(44.dp).clip(RoundedCornerShape(22.dp)).clickable { info = true }
                        .semantics { contentDescription = TipsText.INFO_BUTTON; role = Role.Button },
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.Info, contentDescription = null, tint = c.muted, modifier = Modifier.size(20.dp)) }
            }
        }
        if (!collapsed) {
            if (result.tips.isEmpty()) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp).clip(RoundedCornerShape(12.dp)).background(c.card).padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(TipsText.noTips(result.day, today), color = c.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text(TipsText.reason(result.reason), color = c.muted, fontSize = 13.sp)
                }
            } else {
                val widthDp = TipsText.cardWidthDp(LocalConfiguration.current.screenWidthDp)
                val heightDp = TipsText.cardHeightDp(LocalDensity.current.fontScale)
                val listState = rememberLazyListState()
                // Snaps to a card; the next card shows as a peek (its first words), never as clipped text inside one card.
                LazyRow(
                    Modifier.fillMaxWidth(), state = listState, flingBehavior = rememberSnapFlingBehavior(listState),
                    contentPadding = PaddingValues(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) { items(result.tips, key = { it.fixture.id }) { TipCard(it, widthDp, heightDp) { onOpenTip(it) } } }
            }
        }
    }
    if (info) AlertDialog(
        onDismissRequest = { info = false },
        title = { Text(TipsText.INFO_TITLE) },
        text = { Text(TipsText.INFO_BODY) },
        confirmButton = { TextButton(onClick = { info = false }) { Text(TipsText.CLOSE) } },
    )
}

/**
 * One tip. Every card has the same width and height (TipsText.cardWidthDp / cardHeightDp) and the same four lines, each on ONE line with an
 * ellipsis: kickoff with both crests; "home v away"; the pick; "62%  ·  1.45  ·  My model". The height grows with the font scale, for all cards alike.
 */
@Composable
private fun TipCard(t: Tip, widthDp: Int, heightDp: Int, onClick: () -> Unit) {
    val c = rd()
    val f = t.fixture
    val time = MatchRowText.time(f.kickoffAt)
    val accent = if (t.basis == TipBasis.MY_MODEL) c.blue else c.green
    val lines = TipsText.cardLines(t, time)
    Column(
        Modifier.width(widthDp.dp).height(heightDp.dp).clip(RoundedCornerShape(12.dp)).background(c.card).clickable(onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = TipsText.spoken(t, time); role = Role.Button }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(lines[0], color = c.muted, fontSize = 12.sp, maxLines = 1)
            TeamBadge(f.homeName, size = 16, fontSp = 7, imageUrl = f.homeImage)
            TeamBadge(f.awayName, size = 16, fontSp = 7, imageUrl = f.awayImage)
        }
        Text(lines[1], color = c.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(lines[2], color = c.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(lines[3], color = accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
