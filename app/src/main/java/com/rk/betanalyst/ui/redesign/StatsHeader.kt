package com.rk.betanalyst.ui.redesign

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import kotlin.math.abs
import kotlin.math.roundToInt

object StatsText {
    /** "Net result: minus 186 virtual. Losses are shown as plainly as wins." Words, not colour, carry the sign. */
    fun net(profit: Double): String {
        val n = abs(profit).roundToInt()
        val word = when {
            profit > 0.5 -> "plus $n"
            profit < -0.5 -> "minus $n"
            else -> "0"
        }
        return "Net result: $word virtual. Losses are shown as plainly as wins."
    }
}

/** Accuracy block of the redesign. Shows no numbers until real scored forecasts exist; nothing is invented. */
@Composable
fun AccuracyBlock() {
    val c = rd()
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.card).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("How often the forecast was right", color = c.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Text("Share of results where the most likely outcome happened.", color = c.muted, fontSize = 13.sp)
        listOf("Shared forecast" to c.green, "My model" to c.blue, "Bookmakers" to c.muted).forEach { (label, color) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(label, color = c.muted, fontSize = 14.sp, modifier = Modifier.width(104.dp))
                Box(Modifier.weight(1f).height(14.dp).clip(RoundedCornerShape(7.dp)).background(c.inner))
                Text("collecting data", color = color, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        Text(
            "Placeholder: the server has not scored enough finished matches yet, so no percentages are shown.",
            color = c.muted, fontSize = 13.sp,
        )
    }
}

/** "Your bets in <tournament>": placed, won, lost and the net result, from the bets on this phone. */
@Composable
fun BetsBlock(tournamentName: String, placed: Int, won: Int, lost: Int, profit: Double) {
    val c = rd()
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.card).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Your bets in $tournamentName", color = c.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf("placed" to placed, "won" to won, "lost" to lost).forEach { (l, n) ->
                Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(c.inner).padding(12.dp)) {
                    Text("$n", color = c.text, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
                    Text(l, color = c.muted, fontSize = 13.sp)
                }
            }
        }
        Text(StatsText.net(profit), color = c.muted, fontSize = 13.sp)
    }
}
