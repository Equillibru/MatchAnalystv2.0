package com.rk.betanalyst.v2

import java.time.Duration
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Wording of bookmaker quotes (docs/v2/mobile/ODDS_FINDING.md). Pure Kotlin, unit tested on the JVM.
 *
 * A quote is a decimal price from the server's stored `market` odds row (Pinnacle's own price, or the lower median of the other
 * bookmakers; see ODDS_FINDING.md). Nothing here estimates, converts or invents a price: a missing quote is said to be missing.
 */
object OddsText {
    const val LABEL = "Odds"
    const val NO_QUOTE = "No quote yet"
    const val CELL_NA = "n/a"
    const val SHARED_LABEL = "Shared"

    /** A server price is a decimal number above 1. Anything else is "no quote". */
    fun quote(v: Double?): String? =
        if (v == null || v.isNaN() || v.isInfinite() || v <= 1.0) null else String.format(Locale.US, "%.2f", v)

    /** Tile text of a market: the quote, or "No quote yet". */
    fun tile(v: Double?): String = quote(v) ?: NO_QUOTE

    private fun epoch(iso: String?): Long? = try { if (iso == null) null else OffsetDateTime.parse(iso).toInstant().toEpochMilli() } catch (e: Exception) { null }

    /** When the stored price was last confirmed current: `last_seen_at`, else `fetched_at`. */
    fun seenAt(o: ServerOdds?): Long? = epoch(o?.lastSeenAt) ?: epoch(o?.fetchedAt)

    /** "just now", "25 min ago", "2 h ago", "3 days ago"; null when the time is unknown. */
    fun ago(nowMs: Long, o: ServerOdds?): String? {
        val seen = seenAt(o) ?: return null
        val mins = Duration.ofMillis(nowMs - seen).toMinutes().coerceAtLeast(0)
        return when {
            mins < 1 -> "just now"
            mins < 60 -> "$mins min ago"
            mins < 48 * 60 -> "${Math.round(mins / 60.0)} h ago"
            else -> "${Math.round(mins / (24 * 60.0))} days ago"
        }
    }

    /** "as of 09:30" for today, "as of Fri 09:30" for another day; null when the time is unknown. */
    fun asOf(nowMs: Long, o: ServerOdds?, zone: ZoneId = ZoneId.systemDefault()): String? {
        val seen = seenAt(o) ?: return null
        val t = java.time.Instant.ofEpochMilli(seen).atZone(zone)
        val today = java.time.Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val pat = if (t.toLocalDate() == today) "HH:mm" else "EEE HH:mm"
        return "as of " + t.format(DateTimeFormatter.ofPattern(pat, Locale.ENGLISH))
    }

    /** Older than this and the server refuses new bets on the match until the odds are refreshed (default `freshness_hours` = 36). */
    const val STALE_HOURS = 36

    fun isStale(nowMs: Long, o: ServerOdds?): Boolean {
        val seen = seenAt(o) ?: return false
        return (nowMs - seen) / 3_600_000L >= STALE_HOURS
    }

    /** Home / Draw / Away quotes for the opened row: "1.85", "3.60", "4.20"; a missing one reads "n/a". Null when the match has no 1X2 quote at all. */
    fun stripCells(o: ServerOdds?): Triple<String, String, String>? {
        val h = quote(o?.home); val d = quote(o?.draw); val a = quote(o?.away)
        if (h == null && d == null && a == null) return null
        return Triple(h ?: CELL_NA, d ?: CELL_NA, a ?: CELL_NA)
    }

    /** One line, for TalkBack and for places that have no columns: "Odds 1.85 · 3.60 · 4.20, 2 h ago". */
    fun oneLine(nowMs: Long, o: ServerOdds?): String {
        val c = stripCells(o) ?: return "$LABEL $NO_QUOTE"
        val age = ago(nowMs, o)
        return "$LABEL ${c.first} · ${c.second} · ${c.third}" + (age?.let { ", $it" } ?: "")
    }

    /** TalkBack sentence of the odds line of the opened row. */
    fun spoken(nowMs: Long, o: ServerOdds?): String {
        val c = stripCells(o) ?: return "Odds: no quote yet"
        fun say(x: String) = if (x == CELL_NA) "not available" else x
        val age = ago(nowMs, o)
        return "Odds: home ${say(c.first)}, draw ${say(c.second)}, away ${say(c.third)}" + (age?.let { ", $it" } ?: "")
    }

    /**
     * One line saying why a match has no quote, for the match detail screen. Chosen from facts the phone has, never guessed:
     * a failed read, a competition without an odds source, or the server's schedule (odds are looked up from about two days before kickoff).
     */
    fun missingReason(f: FixtureWithForecast, nowMs: Long, readFailed: Boolean): String {
        if (readFailed) return "Odds could not be loaded just now. Tap Refresh matches on the Matches tab."
        val key = f.competitionInfo?.oddsSportKey
        if (f.competitionInfo != null && key.isNullOrBlank()) return "Odds are not available for this competition."
        val ko = epoch(f.kickoffAt)
        if (ko != null && ko - nowMs > 48L * 3_600_000L) return "Odds are usually added about two days before kickoff."
        return "No bookmaker odds are stored for this match yet. They are looked up a few times a week."
    }

    /**
     * Why one market has no quote when the match does have a stored odds row: the row has no price under that key (the contract
     * says a key is absent when there is no price; double chance and BTTS keys appear once the server builds the row from API-Football).
     */
    const val MARKET_NOT_QUOTED = "Not quoted for this market."

    /** The reason line under a market tile that has no quote, or null when the quote is there. */
    fun tileReason(r: MarketRow, f: FixtureWithForecast, nowMs: Long, readFailed: Boolean): String? = when {
        r.odds != null -> null
        f.odds != null -> MARKET_NOT_QUOTED
        else -> missingReason(f, nowMs, readFailed)
    }

    /** Small label above the freshness line in match detail: "Odds as of Fri 09:30 (2 h ago)". Null when unknown. */
    fun detailAge(nowMs: Long, o: ServerOdds?, zone: ZoneId = ZoneId.systemDefault()): String? {
        val a = asOf(nowMs, o, zone) ?: return null
        val g = ago(nowMs, o)
        val base = "Odds $a" + (g?.let { " ($it)" } ?: "")
        return if (isStale(nowMs, o)) "$base. They may have changed." else base
    }

    /** "Shared 61%" under a market title; null when there is no number. */
    fun sharedChance(p: Double?): String? = if (p == null || p.isNaN()) null else "$SHARED_LABEL ${Math.round(p * 100)}%"

    /** The leg's own quote in the bet: "Odds 1.85", or "No quote" until the server has priced it. */
    fun legQuote(v: Double?): String? = quote(v)

    /**
     * What the quotes multiply to: only when every leg is in a different match and has a quote. Legs in one match are priced together
     * by the server (they are not independent), so no product is shown for them. Rounded like a quote.
     */
    fun combinedPreview(legs: List<ServerLeg>): Double? {
        if (legs.isEmpty() || legs.any { it.odds <= 1.0 }) return null
        if (legs.map { it.fixtureId }.distinct().size != legs.size) return null
        return legs.fold(1.0) { acc, l -> acc * l.odds }
    }

    /** Every fixed string, for the wording scan. */
    val allStrings: List<String>
        get() = listOf(LABEL, NO_QUOTE, CELL_NA, SHARED_LABEL, MARKET_NOT_QUOTED,
            "Odds could not be loaded just now. Tap Refresh matches on the Matches tab.",
            "Odds are not available for this competition.",
            "Odds are usually added about two days before kickoff.",
            "No bookmaker odds are stored for this match yet. They are looked up a few times a week.")
}
