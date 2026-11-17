package com.rk.betanalyst.ui.stats

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rk.betanalyst.core.AppContainer
import com.rk.betanalyst.ui.common.AppCard
import com.rk.betanalyst.ui.common.AppVmFactory
import com.rk.betanalyst.ui.common.EmptyState
import com.rk.betanalyst.ui.common.ErrorCard
import com.rk.betanalyst.ui.common.Fmt
import com.rk.betanalyst.ui.common.SectionHeader
import com.rk.betanalyst.ui.common.Stat
import com.rk.betanalyst.ui.theme.LocalBetColors
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun StatsScreen(container: AppContainer, onGoTournaments: () -> Unit, onGoBets: () -> Unit, modifier: Modifier = Modifier) {
    val vm: StatsViewModel = viewModel(factory = AppVmFactory(container) { StatsViewModel(it) })
    val ui by vm.state.collectAsStateWithLifecycle()

    val rdc = com.rk.betanalyst.ui.redesign.rd()
    Column(modifier.fillMaxSize().background(rdc.bg)) {
    com.rk.betanalyst.ui.redesign.ScreenHeader("Stats", "Forecasts and your bets")
    Box(Modifier.weight(1f).fillMaxWidth()) {
        val t = ui.tournament
        when {
            ui.loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            else -> LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                ui.error?.let { msg -> item(key = "err") { ErrorCard(msg) } }
                item(key = "rd-accuracy") { com.rk.betanalyst.ui.redesign.AccuracyBlock() }
                if (t != null) item(key = "rd-bets") {
                    com.rk.betanalyst.ui.redesign.BetsBlock(
                        t.name, ui.bets.settled + ui.bets.pending, ui.bets.wins, ui.bets.losses, ui.bets.profit,
                    )
                }
                if (t == null) {
                    item(key = "no-t") {
                        EmptyState(
                            "No active tournament",
                            "Pick or create one to see your results.",
                            "Tournaments",
                            onGoTournaments,
                            Icons.Filled.EmojiEvents,
                        )
                    }
                } else if (ui.bets.settled == 0) {
                    item(key = "no-bets") {
                        EmptyState(
                            "No settled bets yet",
                            if (ui.bets.pending > 0) {
                                "You have ${ui.bets.pending} pending. Mark them Won or Lost on the Bets tab and your results appear here."
                            } else {
                                "Place a bet from Picks, settle it on the Bets tab, and your results appear here."
                            },
                            "Open Bets",
                            onGoBets,
                            Icons.Filled.Analytics,
                        )
                    }
                } else {
                    item(key = "results") { ResultsCard(ui) }
                    item(key = "bankroll") { BankrollCard(ui) }
                    if (ui.bets.byType.isNotEmpty()) item(key = "types") { ByTypeCard(ui.bets.byType) }
                }
                item(key = "model-head") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            SectionHeader("Model accuracy")
                            Text(
                                "Every settled pick the app suggested, all tournaments.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = { vm.refreshModel() }, enabled = !ui.modelLoading) {
                            Icon(Icons.Filled.Refresh, contentDescription = "Refresh model accuracy")
                        }
                    }
                }
                val m = ui.model
                when {
                    ui.modelLoading -> item(key = "model-loading") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    m.n == 0 -> item(key = "model-empty") {
                        AppCard {
                            Text(
                                "Nothing settled yet. After matches finish, the app settles its own picks and this section " +
                                    "compares what it predicted with what happened.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    else -> {
                        item(key = "model-summary") { ModelSummaryCard(m) }
                        item(key = "brier") { BrierCard(m) }
                        if (m.calibration.isNotEmpty()) item(key = "calibration") { CalibrationCard(m) }
                        if (m.byMarket.isNotEmpty()) item(key = "markets") { ByMarketCard(m.byMarket) }
                    }
                }
            }
        }
    }
    }
}

// ---------------- results ----------------

@Composable
private fun ResultsCard(ui: StatsUi) {
    val b = ui.bets
    val bc = LocalBetColors.current
    val cs = MaterialTheme.colorScheme
    AppCard {
        Text("Profit", style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
        Text(
            Fmt.signedMoney(b.profit),
            style = MaterialTheme.typography.displaySmall,
            color = when {
                b.profit > 0.005 -> bc.win
                b.profit < -0.005 -> bc.loss
                else -> cs.onSurface
            },
        )
        Text(
            "from ${Fmt.money(b.staked)} staked on ${b.settled} settled bet${if (b.settled == 1) "" else "s"}" +
                (if (b.pending > 0) ", ${b.pending} pending" else ""),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Stat(Fmt.signedPct(b.roi), "ROI", Modifier.weight(1f))
            Stat(Fmt.pct(b.hitRate), "hit rate", Modifier.weight(1f))
            Stat(Fmt.odds(b.avgOdds), "avg odds", Modifier.weight(1f))
            Stat("${b.wins}–${b.losses}", "won–lost", Modifier.weight(1f))
        }
        val streak = b.currentStreak
        val streakText = when {
            streak > 0 -> "On a run of $streak win${if (streak == 1) "" else "s"}"
            streak < 0 -> "On a run of ${-streak} loss${if (streak == -1) "" else "es"}"
            else -> "No streak yet"
        }
        Text(
            "$streakText. Best run ${b.longestWin} won, worst run ${b.longestLoss} lost.",
            style = MaterialTheme.typography.bodyMedium,
        )
        val hr = b.hitRate
        val ap = b.avgPredicted
        if (hr != null && ap != null) {
            val gap = ((hr - ap) * 100).roundToInt()
            Text(
                when {
                    b.wins + b.losses < 10 -> "Predicted ${Fmt.pct(ap)} on average. Too few bets to judge yet."
                    gap <= -5 -> "Winning ${abs(gap)} points less often than predicted (${Fmt.pct(ap)}). Be stricter."
                    gap >= 5 -> "Winning $gap points more often than predicted (${Fmt.pct(ap)})."
                    else -> "Winning about as often as predicted (${Fmt.pct(ap)})."
                },
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun BankrollCard(ui: StatsUi) {
    val t = ui.tournament ?: return
    val series = ui.bets.balanceSeries
    val bc = LocalBetColors.current
    val cs = MaterialTheme.colorScheme
    AppCard {
        SectionHeader("Bankroll")
        Text(
            "Balance now ${Fmt.money(ui.balance)}" +
                if (t.goalBalance > 0) ", goal ${Fmt.money(t.goalBalance)}" else "",
            style = MaterialTheme.typography.bodyMedium,
        )
        if (series.size < 2) {
            Text("The line appears after the first settled bet.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        } else {
            val maxV = series.maxOrNull() ?: 0.0
            val refs = buildList {
                add(RefLine(t.startBalance, "Start ${Fmt.money(t.startBalance)}", cs.onSurfaceVariant))
                if (t.goalBalance > 0 && t.goalBalance <= maxV * 3 + 1) add(RefLine(t.goalBalance, "Goal ${Fmt.money(t.goalBalance)}", bc.chartGoal))
            }
            LineChart(
                series = listOf(ChartSeries("Balance", series, bc.seriesModel)),
                yFormat = { Fmt.money(it) },
                xLabel = { i -> if (i == 0) "Start" else "After bet $i" },
                refLines = refs,
                yMinFloor = 0.0,
            )
        }
    }
}

@Composable
private fun TableHeader(vararg cols: Pair<String, Float>) {
    Row(Modifier.fillMaxWidth()) {
        cols.forEachIndexed { i, (label, w) ->
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(w),
                textAlign = if (i == 0) TextAlign.Start else TextAlign.End,
            )
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun RowScope.Cell(text: String, weight: Float, first: Boolean = false, color: Color = Color.Unspecified) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = color,
        modifier = Modifier.weight(weight),
        textAlign = if (first) TextAlign.Start else TextAlign.End,
        maxLines = 1,
    )
}

@Composable
private fun ByTypeCard(rows: List<GroupRow>) {
    val bc = LocalBetColors.current
    AppCard {
        SectionHeader("By bet type")
        TableHeader("Type" to 2.2f, "Bets" to 0.8f, "Hit" to 0.9f, "Profit" to 1.4f, "ROI" to 1f)
        rows.forEach { r ->
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                Cell(r.label, 2.2f, first = true)
                Cell(r.bets.toString(), 0.8f)
                Cell(Fmt.pct(r.hitRate), 0.9f)
                Cell(
                    Fmt.signedMoney(r.profit), 1.4f,
                    color = if (r.profit < 0) bc.loss else if (r.profit > 0) bc.win else Color.Unspecified,
                )
                Cell(Fmt.signedPct(r.roi), 1f)
            }
        }
    }
}

// ---------------- model accuracy ----------------

@Composable
private fun ModelSummaryCard(m: ModelStats) {
    val bc = LocalBetColors.current
    val cs = MaterialTheme.colorScheme
    AppCard {
        Row(Modifier.fillMaxWidth()) {
            Stat(m.n.toString(), "settled picks", Modifier.weight(1f))
            Stat(Fmt.pct(m.hitRate), "won", Modifier.weight(1f))
            Stat(Fmt.pct(m.avgPredicted), "predicted", Modifier.weight(1f))
        }
        val hr = m.hitRate
        val ap = m.avgPredicted
        if (hr != null && ap != null) {
            val gap = ((hr - ap) * 100).roundToInt()
            Text(
                when {
                    m.n < 20 -> "Only ${m.n} picks so far: differences are mostly luck."
                    gap <= -4 -> "Picks win ${abs(gap)} points less than predicted: the model is overconfident."
                    gap >= 4 -> "Picks win $gap points more than predicted: the model is cautious."
                    else -> "Picks win about as often as predicted."
                },
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        }
        if (m.rolling.size >= 2) {
            SectionHeader("Over time")
            Text(
                "Rolling average of the last ${m.window} picks.",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
            LineChart(
                series = listOf(
                    ChartSeries("Won", m.rolling.map { it.hit }, bc.seriesActual),
                    ChartSeries("Predicted", m.rolling.map { it.predicted }, bc.seriesModel, dashed = true),
                ),
                yFormat = { Fmt.pct(it) },
                xLabel = { i -> "Picks ${i + 1}–${i + m.window}" },
                yMinFloor = 0.3,
                yMaxCeil = 1.0,
            )
        } else {
            Text(
                "The trend line appears after 20 settled picks.",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun BrierCard(m: ModelStats) {
    val bc = LocalBetColors.current
    val cs = MaterialTheme.colorScheme
    AppCard {
        SectionHeader("Brier score")
        Text(
            "Average squared error of the predicted chance. Lower is better; 0.25 is a coin flip at 50%. " +
                "Each comparison uses only picks where both numbers exist.",
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        val vsMarket = m.vsMarket
        val vsLearned = m.vsLearned
        if (vsMarket == null && vsLearned == null) {
            m.brierModel?.let { BrierBars(listOf(BrierRow("Our model", it, m.n) to bc.seriesModel)) }
            Text(
                "No market or learning-model numbers stored yet, so there is nothing to compare against.",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        }
        if (vsMarket != null) {
            Text("Against the bookmaker (${vsMarket.ours.n} picks)", style = MaterialTheme.typography.titleSmall)
            BrierBars(listOf(vsMarket.ours to bc.seriesModel, vsMarket.other to bc.seriesMarket))
            Text(verdict(vsMarket, "the market"), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
        if (vsLearned != null) {
            Text("Against the learning model (${vsLearned.ours.n} picks)", style = MaterialTheme.typography.titleSmall)
            BrierBars(listOf(vsLearned.ours to bc.seriesModel, vsLearned.other to bc.seriesLearned))
            Text(verdict(vsLearned, "the learning model"), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
    }
}

private fun verdict(p: BrierPair, other: String): String {
    val d = p.other.score - p.ours.score
    return when {
        p.ours.n < 30 -> "Fewer than 30 picks: too early to call."
        d > 0.005 -> "Our model is more accurate than $other here."
        d < -0.005 -> "$other is more accurate than our model here.".replaceFirstChar { it.uppercase() }
        else -> "About the same accuracy as $other."
    }
}

@Composable
private fun CalibrationCard(m: ModelStats) {
    AppCard {
        SectionHeader("Calibration")
        Text(
            "When the app says 70%, does it win about 70% of the time? Dots on the dashed line mean yes. " +
                "Dots below it mean the app was too confident.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        CalibrationChart(m.calibration, Modifier.fillMaxWidth())
        TableHeader("Predicted" to 1.4f, "Picks" to 0.8f, "Avg pred." to 1f, "Won" to 1f)
        m.calibration.forEach { b ->
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                Cell("${Fmt.pct(b.lo)}–${Fmt.pct(b.hi)}", 1.4f, first = true)
                Cell(b.count.toString(), 0.8f)
                Cell(Fmt.pct(b.avgPredicted), 1f)
                Cell(Fmt.pct(b.actual), 1f)
            }
        }
    }
}

@Composable
private fun ByMarketCard(rows: List<MarketRow>) {
    AppCard {
        SectionHeader("By market")
        TableHeader("Market" to 1.8f, "Picks" to 0.8f, "Won" to 0.9f, "Pred." to 0.9f, "Brier" to 1f)
        rows.forEach { r ->
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                Cell(r.label, 1.8f, first = true)
                Cell(r.n.toString(), 0.8f)
                Cell(Fmt.pct(r.hitRate), 0.9f)
                Cell(Fmt.pct(r.avgPredicted), 0.9f)
                Cell(String.format(java.util.Locale.US, "%.3f", r.brier), 1f)
            }
        }
        Text(
            "Markets with few picks swing a lot; read them as hints.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}
