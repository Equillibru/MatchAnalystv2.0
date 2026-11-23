package com.rk.betanalyst.v2

import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Wording of the docked bet-slip bar (owner's choice 23 Nov: option A). Pure, unit tested.
 * One pick: the pick, its match and kickoff, its quote. Several: how many, the first kickoff, the quotes multiplied
 * (only when every pick is in a different match and has a quote; picks in one match are priced by the server).
 */
object SlipDockText {
    data class Collapsed(val badge: String, val title: String, val subtitle: String, val odds: String, val spoken: String)

    private fun time(iso: String, zone: ZoneId): String = try {
        OffsetDateTime.parse(iso).atZoneSameInstant(zone).format(DateTimeFormatter.ofPattern("EEE HH:mm", Locale.ENGLISH))
    } catch (e: Exception) { "" }

    fun odds(v: Double?): String = if (v == null || v <= 1.0) "-" else String.format(Locale.US, "%.2f", v)

    fun collapsed(legs: List<ServerLeg>, zone: ZoneId = ZoneId.systemDefault()): Collapsed? {
        if (legs.isEmpty()) return null
        if (legs.size == 1) {
            val l = legs[0]
            val sub = listOf(l.matchLabel, time(l.kickoffIso, zone)).filter { it.isNotEmpty() }.joinToString("  ·  ")
            val o = odds(l.odds)
            return Collapsed("1", l.title, sub, o, "Your bet: ${l.title}, ${l.matchLabel}, odds $o. Tap to see it.")
        }
        val matches = legs.map { it.fixtureId }.distinct().size
        val first = legs.minByOrNull { it.kickoffIso }?.let { time(it.kickoffIso, zone) }.orEmpty()
        val title = "${legs.size} picks" + if (matches != legs.size) " · $matches ${if (matches == 1) "match" else "matches"}" else ""
        val sub = if (first.isEmpty()) "Tap to see them" else "From $first"
        val o = odds(OddsText.combinedPreview(legs))
        return Collapsed(legs.size.toString(), title, sub, o,
            "Your bet: ${legs.size} picks, " + (if (o == "-") "priced in the bet slip" else "combined odds $o") + ". Tap to see them.")
    }

    /** The line under the picks in the opened panel. */
    fun combinedLine(legs: List<ServerLeg>): String =
        OddsText.combinedPreview(legs)?.let { "Combined odds" } ?: "Combined odds are worked out in the bet slip"
}
