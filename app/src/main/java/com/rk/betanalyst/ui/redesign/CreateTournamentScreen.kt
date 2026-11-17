@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.rk.betanalyst.ui.redesign

import com.rk.betanalyst.v2.CreateTournamentText
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rk.betanalyst.v2.Res
import com.rk.betanalyst.v2.TOURNAMENT_MARKETS
import com.rk.betanalyst.v2.TournamentFlow
import com.rk.betanalyst.v2.TournamentForm
import com.rk.betanalyst.v2.TournamentForms
import com.rk.betanalyst.v2.TournamentLimits
import com.rk.betanalyst.v2.TournamentSentences
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private val formSaver = listSaver<TournamentForm, String>(
    save = { f ->
        listOf(
            f.name, f.startDate.toString(), f.endDate.toString(), f.competitionIds.joinToString(","), f.startingBalance,
            f.markets.joinToString(","), f.staking.toString(), f.minSharePct, f.threshold, f.oddsCap, f.prizes.joinToString("\u0001"),
        )
    },
    restore = { l ->
        TournamentForm(
            name = l[0], startDate = LocalDate.parse(l[1]), endDate = LocalDate.parse(l[2]),
            competitionIds = l[3].split(",").mapNotNull { it.toIntOrNull() }.toSet(), startingBalance = l[4],
            markets = l[5].split(",").filter { it.isNotEmpty() }.toSet(), staking = l[6] == "true", minSharePct = l[7],
            threshold = l[8], oddsCap = l[9], prizes = l[10].split("\u0001"),
        )
    },
)

private val shortDate = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)

/** Full-screen create form (FLOWS 4): form, then a review in sentences, then Create. The server decides; nothing is stored here. */
@Composable
fun CreateTournamentScreen(onClose: () -> Unit, onCreated: (id: String) -> Unit) {
    val c = rd()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val zone = remember { ZoneId.systemDefault() }
    val flow by TournamentFlow.state.collectAsState()
    var form by rememberSaveable(stateSaver = formSaver) { mutableStateOf(TournamentForm.initial(LocalDate.now(zone))) }
    var review by rememberSaveable { mutableStateOf(false) }
    var problems by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var serverError by remember { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf<String?>(null) } // "start" or "end"
    val scroll = rememberScrollState()

    LaunchedEffect(Unit) { TournamentFlow.loadCompetitions(context) }
    val comps = flow.competitions
    val names = remember(comps) { comps.orEmpty().associate { it.id to it.name } }

    fun submitReview() {
        val p = TournamentForms.validate(form, LocalDate.now(zone))
        problems = p.associate { it.field to it.message }
        if (p.isEmpty()) { review = true; serverError = null } else scope.launch { scroll.animateScrollTo(0) }
    }

    Column(Modifier.fillMaxSize().background(c.bg)) {
        RdFormHeader(if (review) "Check the rules" else "New tournament", "Invite-only  ·  virtual money", onClose = { if (review) review = false else onClose() })
        if (review) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                RdCard(heading = form.name.trim()) {
                    TournamentSentences.fromForm(form, names, zone).forEach { Text(it, color = c.text, fontSize = 15.sp) }
                }
                Text(CreateTournamentText.RULES_NOTE, color = c.muted, fontSize = 14.sp)
                Text(CreateTournamentText.VIRTUAL, color = c.muted, fontSize = 14.sp)
                serverError?.let { Text(it, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
            }
            Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RdPrimaryButton(if (flow.creating) "Creating..." else "Create tournament", enabled = !flow.creating, onClick = {
                    scope.launch {
                        when (val r = TournamentFlow.create(context, form, zone)) {
                            is Res.Ok -> onCreated(r.value.id)
                            is Res.Err -> {
                                if (r.field != null) { problems = mapOf(r.field to r.message); review = false; scroll.animateScrollTo(0) }
                                else serverError = r.message
                            }
                        }
                    }
                })
                RdSecondaryButton("Back to edit", onClick = { review = false }, modifier = Modifier.fillMaxWidth())
            }
        } else {
            Column(Modifier.weight(1f).verticalScroll(scroll).padding(horizontal = 20.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(CreateTournamentText.RULES_NOTE, color = c.muted, fontSize = 14.sp)
                if (problems.isNotEmpty()) Text("Fix the points marked below.", color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)

                RdCard(heading = "Name") {
                    RdTextField(form.name, { form = form.copy(name = it.take(TournamentLimits.NAME_MAX + 10)) }, "Tournament name",
                        supporting = problems["name"] ?: "${TournamentLimits.NAME_MIN} to ${TournamentLimits.NAME_MAX} characters", isError = "name" in problems)
                }
                RdCard(heading = "Dates") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        RdSecondaryButton("Start  ${shortDate.format(form.startDate)}", onClick = { picking = "start" }, modifier = Modifier.weight(1f))
                        RdSecondaryButton("End  ${shortDate.format(form.endDate)}", onClick = { picking = "end" }, modifier = Modifier.weight(1f))
                    }
                    Text(problems["dates"] ?: "Times are in your time zone (${zone.id}). The tournament ends at the end of the last day.",
                        color = if ("dates" in problems) c.text else c.muted, fontSize = 13.sp)
                }
                RdCard(heading = "Competitions") {
                    when {
                        comps == null && flow.competitionsError == null -> Text("Loading competitions...", color = c.muted, fontSize = 14.sp)
                        comps == null -> {
                            Text(flow.competitionsError ?: "", color = c.text, fontSize = 14.sp)
                            RdLink("Retry", onClick = { scope.launch { TournamentFlow.loadCompetitions(context) } })
                        }
                        else -> {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                RdChip("Select all", form.competitionIds.size == comps.size && comps.isNotEmpty(), onClick = { form = form.copy(competitionIds = comps.map { it.id }.toSet()) })
                                RdChip("Clear", false, onClick = { form = form.copy(competitionIds = emptySet()) })
                            }
                            listOf("Club leagues and cups" to comps.filter { !it.isInternational }, "National teams" to comps.filter { it.isInternational }).forEach { (title, list) ->
                                if (list.isNotEmpty()) {
                                    Text(title, color = c.muted, fontSize = 13.sp)
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        list.forEach { comp ->
                                            val on = comp.id in form.competitionIds
                                            RdChip(comp.name, on, onClick = { form = form.copy(competitionIds = if (on) form.competitionIds - comp.id else form.competitionIds + comp.id) })
                                        }
                                    }
                                }
                            }
                            Text(problems["competition_ids"] ?: "${form.competitionIds.size} of ${comps.size} chosen",
                                color = if ("competition_ids" in problems) c.text else c.muted, fontSize = 13.sp)
                        }
                    }
                }
                RdCard(heading = "Starting balance") {
                    RdTextField(form.startingBalance, { form = form.copy(startingBalance = it.take(12)) }, "Virtual money each member starts with",
                        keyboard = KeyboardType.Decimal, supporting = problems["starting_balance"] ?: "Above 0, at most 1,000,000", isError = "starting_balance" in problems)
                }
                RdCard(heading = "Allowed markets") {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        TOURNAMENT_MARKETS.forEach { (key, label) ->
                            val on = key in form.markets
                            RdChip(label, on, onClick = { form = form.copy(markets = if (on) form.markets - key else form.markets + key) })
                        }
                    }
                    problems["allowed_markets"]?.let { Text(it, color = c.text, fontSize = 13.sp) }
                }
                RdCard(heading = "Staking rule") {
                    RdCheckRow(!form.staking, CreateTournamentText.NO_RULE) { form = form.copy(staking = false) }
                    RdCheckRow(form.staking, CreateTournamentText.MIN_SHARE) { form = form.copy(staking = true) }
                    if (form.staking) {
                        RdTextField(form.minSharePct, { form = form.copy(minSharePct = it.filter { ch -> ch.isDigit() }.take(3)) }, "Minimum share of balance (%)", keyboard = KeyboardType.Number)
                        RdTextField(form.threshold, { form = form.copy(threshold = it.take(12)) }, "Threshold: balance above which the rule stops",
                            keyboard = KeyboardType.Decimal, supporting = problems["staking_rule"], isError = "staking_rule" in problems)
                    }
                }
                RdCard(heading = "Odds limit") {
                    RdTextField(form.oddsCap, { form = form.copy(oddsCap = it.take(8)) }, "One bet can pay at most this many times its stake",
                        keyboard = KeyboardType.Decimal, supporting = problems["odds_cap"] ?: "From 2 to 500", isError = "odds_cap" in problems)
                }
                RdCard(heading = "Prizes (optional)") {
                    Text(CreateTournamentText.PRIZE_HELP, color = c.muted, fontSize = 13.sp)
                    form.prizes.forEachIndexed { i, title ->
                        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(Modifier.padding(top = 18.dp).width(40.dp)) { Text(TournamentSentences.ordinal(i + 1), color = c.muted, fontWeight = FontWeight.Bold) }
                            RdTextField(title, { v -> form = form.copy(prizes = form.prizes.toMutableList().also { it[i] = v.take(TournamentLimits.PRIZE_TITLE_MAX + 5) }) },
                                "Title for ${TournamentSentences.ordinal(i + 1)} place", modifier = Modifier.weight(1f))
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        if (form.prizes.size < TournamentLimits.PRIZES_MAX) RdLink("Add rank", onClick = { form = form.copy(prizes = form.prizes + "") })
                        if (form.prizes.size > 1) RdLink("Remove last", onClick = { form = form.copy(prizes = form.prizes.dropLast(1)) })
                    }
                    problems["prizes"]?.let { Text(it, color = c.text, fontSize = 13.sp) }
                }
            }
            Box(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) { RdPrimaryButton("Review", onClick = { submitReview() }) }
        }
    }

    picking?.let { which ->
        val initial = if (which == "start") form.startDate else form.endDate
        val state = rememberDatePickerState(initialSelectedDateMillis = initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { picking = null },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { ms ->
                        val d = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()
                        form = if (which == "start") form.copy(startDate = d, endDate = if (form.endDate.isBefore(d)) d.plusDays(30) else form.endDate)
                        else form.copy(endDate = d)
                    }
                    picking = null
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { picking = null }) { Text("Cancel") } },
        ) { DatePicker(state = state) }
    }
}
