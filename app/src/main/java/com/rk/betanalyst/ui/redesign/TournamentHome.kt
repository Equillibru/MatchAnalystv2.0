package com.rk.betanalyst.ui.redesign

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rk.betanalyst.core.Tournament
import com.rk.betanalyst.core.TournamentRules
import com.rk.betanalyst.ui.common.Fmt
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Plain-sentence wording of a local (v1.3) tournament for the Tournament home. Pure, unit tested. */
object TournamentText {
    fun subtitle(t: Tournament): String {
        val started = DateTimeFormatter.ofPattern("d MMM").format(Instant.ofEpochMilli(t.createdAt).atZone(ZoneId.systemDefault()))
        return "On this phone  ·  started $started  ·  1 player"
    }

    fun rules(t: Tournament): String {
        val r: TournamentRules = t.rules
        val parts = ArrayList<String>()
        parts.add("Start with ${Fmt.money(t.startBalance)}.")
        if (t.goalBalance > 0) parts.add("Goal ${Fmt.money(t.goalBalance)}.")
        parts.add(
            if (r.maxSingleOdds == null) "Odds of at least ${Fmt.odds(r.minSingleOdds)}."
            else "Odds between ${Fmt.odds(r.minSingleOdds)} and ${Fmt.odds(r.maxSingleOdds)}.",
        )
        parts.add("Stake at least ${Math.round(r.minStakeFraction * 100)}% of your balance until it passes ${Fmt.money(r.stakeThreshold)}.")
        if (r.oneBetAtATime) parts.add("One bet at a time.")
        parts.add("${r.allowedCompetitions.size} competitions.")
        return parts.joinToString(" ")
    }
}

/** Tournament home (redesign Tournament.dc.html), filled from the local tournament. Server standings are a placeholder. */
@Composable
fun TournamentHome(t: Tournament, balance: Double, onEdit: () -> Unit) {
    val c = rd()
    Column(Modifier.padding(horizontal = 4.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.card).padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text("Your balance", color = c.muted, fontSize = 13.sp)
                Text(Fmt.money(balance), color = c.text, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("Goal", color = c.muted, fontSize = 13.sp)
                Text(if (t.goalBalance > 0) Fmt.money(t.goalBalance) else "-", color = c.green, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            }
        }
        // The only real standing in this build is yours.
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.inner)
                .border(1.5.dp, c.green, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("1", color = c.muted, fontWeight = FontWeight.Bold, modifier = Modifier.width(22.dp))
            TeamBadge("You")
            Text("You", color = c.text, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(Fmt.money(balance), color = c.text, fontWeight = FontWeight.Bold)
        }
        Text(
            "Placeholder: friends and the ranking appear when invite-only tournaments run on the server. " +
                "This build has no server tournaments yet, so only you are listed.",
            color = c.muted, fontSize = 13.sp,
        )
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.card).clickable(onClick = onEdit).padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Rules", color = c.text, fontWeight = FontWeight.Bold)
                Text("Edit", color = c.blue, fontSize = 14.sp)
            }
            Text(TournamentText.rules(t), color = c.muted, fontSize = 14.sp)
        }
    }
}
