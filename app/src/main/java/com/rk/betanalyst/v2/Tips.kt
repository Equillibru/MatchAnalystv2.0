package com.rk.betanalyst.v2

import com.rk.betanalyst.engine.ml.MlProbs
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Tips of the day (docs/v2/mobile/TIPS.md). Pure Kotlin, unit tested on the JVM; everything runs on the phone, from data already
 * loaded: no network call, and My model numbers never leave the phone.
 *
 * Rule (owner, 18 Nov): a pick qualifies only when the bookmaker quote stored for it is at least 1.35. Allowed picks are the match
 * winner (1 or 2) and the double chances 1X, X2, 12. A draw alone (X) is not a pick. Per match the qualifying pick with the highest
 * model probability is chosen; matches are ranked by that probability, highest first; the top 5 are shown.
 * Nothing is invented: an outcome with no stored quote, or no probability from the chosen source, is skipped.
 */
enum class TipPick(val code: String) {
    HOME("1"), AWAY("2"), DC_1X("1X"), DC_X2("X2"), DC_12("12");

    /** The label under the card's pick line: "Arsenal to win", "1X · Home or draw". */
    fun label(home: String, away: String): String = when (this) {
        HOME -> "$home to win"
        AWAY -> "$away to win"
        DC_1X -> "1X · Home or draw"
        DC_X2 -> "X2 · Draw or away"
        DC_12 -> "12 · Home or away"
    }
}

/** The user's choice in the small chip: [AUTO] = My model where it covers the match, else Shared. The other two force one source. */
enum class TipSource(val chip: String) {
    AUTO("Source: Auto"), MY_MODEL("Source: My model"), SHARED("Source: Shared");

    fun next(): TipSource = values()[(ordinal + 1) % values().size]

    companion object { fun fromName(n: String?): TipSource = values().firstOrNull { it.name == n } ?: AUTO }
}

/** Where a tip's probability actually came from; the card says so. */
enum class TipBasis(val label: String) { MY_MODEL("My model"), SHARED("Shared") }

data class Tip(
    val fixture: FixtureWithForecast,
    val pick: TipPick,
    val probability: Double,
    /** The whole percent shown on the card; ranking uses this number. */
    val percent: Int,
    /** The stored quote, rounded to two decimals as shown. */
    val quote: Double,
    val basis: TipBasis,
)

enum class NoTipsReason { NO_MATCHES, NO_QUOTES, NONE_REACH, NO_MY_MODEL }

data class TipsResult(
    /** The day the tips are for; null when no match is left to play. */
    val day: LocalDate?,
    val tips: List<Tip>,
    val reason: NoTipsReason?,
)

object TipsLogic {
    /** The quote threshold, in cents so that 1.35 itself qualifies and doubles cannot misjudge it. */
    const val MIN_QUOTE_CENTS = 135
    const val MIN_QUOTE_TEXT = "1.35"
    const val MAX_TIPS = 5

    private fun epoch(iso: String): Long? = try { OffsetDateTime.parse(iso).toInstant().toEpochMilli() } catch (e: Exception) { null }
    private fun dayOf(iso: String, zone: ZoneId): LocalDate? =
        try { OffsetDateTime.parse(iso).atZoneSameInstant(zone).toLocalDate() } catch (e: Exception) { null }

    /** A price in cents, or null when it is missing, not a number or not above 1. */
    fun cents(q: Double?): Int? = if (q == null || q.isNaN() || q.isInfinite() || q <= 1.0) null else (q * 100).roundToInt()

    fun qualifies(q: Double?): Boolean = (cents(q) ?: 0) >= MIN_QUOTE_CENTS

    fun quoteOf(o: ServerOdds?, pick: TipPick): Double? = when (pick) {
        TipPick.HOME -> o?.home
        TipPick.AWAY -> o?.away
        TipPick.DC_1X -> o?.dc1X
        TipPick.DC_X2 -> o?.dcX2
        TipPick.DC_12 -> o?.dc12
    }

    fun probOf(p: Probs3?, pick: TipPick): Double? {
        val v = when (pick) {
            TipPick.HOME -> p?.home
            TipPick.AWAY -> p?.away
            TipPick.DC_1X -> p?.dc1X
            TipPick.DC_X2 -> p?.dcX2
            TipPick.DC_12 -> p?.dc12
        }
        return if (v == null || v.isNaN()) null else v
    }

    private fun pc(p: Double) = (p * 100).roundToInt()

    /**
     * Which forecast prices this match: [TipSource.AUTO] takes My model when it has numbers for the match, else the Shared forecast;
     * a forced source is used alone (a match it has no numbers for is simply not tipped).
     */
    fun basisFor(f: FixtureWithForecast, source: TipSource, myProbs: (Long) -> MlProbs?): Pair<TipBasis, Probs3?>? {
        val mine = MatchSortLogic.mine(myProbs(f.id))
        val shared = MatchSortLogic.shared(f)
        return when (source) {
            TipSource.MY_MODEL -> mine?.let { TipBasis.MY_MODEL to it }
            TipSource.SHARED -> shared?.let { TipBasis.SHARED to it }
            TipSource.AUTO -> if (mine != null) TipBasis.MY_MODEL to mine else shared?.let { TipBasis.SHARED to it }
        }
    }

    /**
     * The best qualifying pick of one match, or null. Highest whole-percent probability wins; a tie goes to the higher quote, then to
     * the order 1, 2, 1X, X2, 12.
     */
    fun bestFor(f: FixtureWithForecast, source: TipSource, myProbs: (Long) -> MlProbs?): Tip? {
        val (basis, p) = basisFor(f, source, myProbs) ?: return null
        var best: Tip? = null
        for (pick in TipPick.values()) {
            val qc = cents(quoteOf(f.odds, pick)) ?: continue
            if (qc < MIN_QUOTE_CENTS) continue
            val prob = probOf(p, pick) ?: continue
            val cand = Tip(f, pick, prob, pc(prob), qc / 100.0, basis)
            val b = best
            if (b == null || cand.percent > b.percent || (cand.percent == b.percent && qc > (cents(b.quote) ?: 0))) best = cand
        }
        return best
    }

    /** Matches that have not started: kickoff strictly after [nowMs]. An unreadable date is not a match to tip. */
    fun notStarted(list: List<FixtureWithForecast>, nowMs: Long): List<FixtureWithForecast> =
        list.filter { (epoch(it.kickoffAt) ?: Long.MIN_VALUE) > nowMs }

    /**
     * The day the tips are for. The Matches filter Tomorrow / Weekend asks for that day (the first weekend day with a match left);
     * Today and All leagues use the default: today when a match is still to be played today, otherwise the next day with one.
     */
    fun tipsDay(
        list: List<FixtureWithForecast>, nowMs: Long, today: LocalDate, filter: MatchFilter = MatchFilter.TODAY, zone: ZoneId = ZoneId.systemDefault(),
    ): LocalDate? {
        val days = notStarted(list, nowMs).mapNotNull { dayOf(it.kickoffAt, zone) }.filter { !it.isBefore(today) }.distinct().sorted()
        return when (filter) {
            MatchFilter.TOMORROW -> today.plusDays(1).takeIf { it in days }
            MatchFilter.WEEKEND -> days.firstOrNull { it.dayOfWeek == java.time.DayOfWeek.SATURDAY || it.dayOfWeek == java.time.DayOfWeek.SUNDAY }
            else -> if (today in days) today else days.firstOrNull()
        }
    }

    /**
     * The tips for one day. Ranking: whole-percent probability descending, then earlier kickoff, then higher quote, then fixture id.
     * At most [MAX_TIPS]. When there are none, [TipsResult.reason] says why in terms of what the phone actually holds.
     */
    fun select(
        list: List<FixtureWithForecast>, nowMs: Long, today: LocalDate, source: TipSource, myProbs: (Long) -> MlProbs?,
        filter: MatchFilter = MatchFilter.TODAY, zone: ZoneId = ZoneId.systemDefault(),
    ): TipsResult {
        val day = tipsDay(list, nowMs, today, filter, zone) ?: return TipsResult(null, emptyList(), NoTipsReason.NO_MATCHES)
        val dayMatches = notStarted(list, nowMs).filter { dayOf(it.kickoffAt, zone) == day }
        val tips = dayMatches.mapNotNull { bestFor(it, source, myProbs) }
            .sortedWith(
                compareByDescending<Tip> { it.percent }
                    .thenBy { epoch(it.fixture.kickoffAt) ?: Long.MAX_VALUE }
                    .thenByDescending { cents(it.quote) ?: 0 }
                    .thenBy { it.fixture.id },
            )
            .take(MAX_TIPS)
        if (tips.isNotEmpty()) return TipsResult(day, tips, null)
        val reason = when {
            source == TipSource.MY_MODEL && dayMatches.none { MatchSortLogic.mine(myProbs(it.id)) != null } -> NoTipsReason.NO_MY_MODEL
            dayMatches.none { m -> TipPick.values().any { cents(quoteOf(m.odds, it)) != null } } -> NoTipsReason.NO_QUOTES
            else -> NoTipsReason.NONE_REACH
        }
        return TipsResult(day, emptyList(), reason)
    }
}

/** Wording of the Tips section. Plain sentences; kept here so the banned-word test reads every string. */
object TipsText {
    const val TITLE = "Tips of the day"
    const val INFO_TITLE = "How tips are chosen"
    const val INFO_BODY = "A tip is the outcome the model rates most likely for a match, out of: either team to win (1 or 2) or a double chance " +
        "(1X, X2, 12). Only outcomes with a bookmaker quote of ${TipsLogic.MIN_QUOTE_TEXT} or more count. We show the 5 most likely, from matches that " +
        "have not started. Tips use My model where it covers the match, otherwise the Shared forecast. " +
        "Tips are estimates and often wrong. They are not betting advice, and all money in this app is virtual."
    const val EXPAND = "Show tips"
    const val COLLAPSE = "Hide tips"
    const val QUOTE_LABEL = "Quote"
    const val NO_MATCHES = "No matches left to play."
    const val NO_QUOTES = "No bookmaker quotes are stored for these matches yet."
    const val NONE_REACH = "No outcome has a quote of ${TipsLogic.MIN_QUOTE_TEXT} or more."
    const val NO_MY_MODEL = "My model has no numbers for these matches. Try Source: Auto."
    const val INFO_BUTTON = "How tips are chosen"
    const val CLOSE = "Close"

    fun sourceSpoken(s: TipSource) = "${s.chip}. Tap to change."

    fun noTips(day: LocalDate?, today: LocalDate): String = when (day) {
        null, today -> "No tips today"
        today.plusDays(1) -> "No tips tomorrow"
        else -> "No tips for ${day.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH))}"
    }

    fun reason(r: NoTipsReason?): String = when (r) {
        NoTipsReason.NO_MATCHES -> NO_MATCHES
        NoTipsReason.NO_QUOTES -> NO_QUOTES
        NoTipsReason.NONE_REACH -> NONE_REACH
        NoTipsReason.NO_MY_MODEL -> NO_MY_MODEL
        null -> ""
    }

    /** "Tips of the day  ·  Today" / "Sat 21 Nov". */
    fun heading(day: LocalDate?, today: LocalDate): String =
        if (day == null) TITLE else "$TITLE  ·  ${MatchRowText.dayLabel(day, today)}"

    fun quote(t: Tip): String = String.format(Locale.US, "%.2f", t.quote)

    /** Third line of a card: "62%  ·  1.45  ·  My model". */
    fun statLine(t: Tip): String = "${t.percent}%  ·  ${quote(t)}  ·  ${t.basis.label}"

    fun pickLabel(t: Tip): String = t.pick.label(t.fixture.homeName, t.fixture.awayName)

    /** Whitespace (including line breaks and non-breaking spaces) of a name folded into single spaces, so a name can never add a line. */
    fun oneLine(s: String): String = s.replace(Regex("[\\s\\u00A0]+"), " ").trim()

    /** "ES Troyes AC v Le Havre AC": shown on ONE line; the screen ellipsizes it when it is too long. */
    fun matchLine(t: Tip): String = "${oneLine(t.fixture.homeName)} v ${oneLine(t.fixture.awayName)}"

    /**
     * The four lines of a card, always in this order and always four, whatever the team names: kickoff, "home v away", the pick, and
     * "62% · 1.45 · My model". The card draws each on one line (ellipsis), so every card has the same layout.
     */
    fun cardLines(t: Tip, kickoff: String): List<String> = listOf(kickoff, matchLine(t), oneLine(pickLabel(t)), statLine(t))

    const val CARD_LINES = 4
    const val CARD_PEEK_DP = 44
    const val CARD_MIN_DP = 240
    const val CARD_MAX_DP = 360

    /** Same for every card: the screen width less the list padding and a peek of the next card. */
    fun cardWidthDp(screenDp: Int): Int = (screenDp - 16 - CARD_PEEK_DP - 8).coerceIn(CARD_MIN_DP, CARD_MAX_DP)

    /**
     * Same for every card: padding 16 and three 2 dp gaps (22 dp) plus the four lines (about 60 sp at normal text) scaled by the font
     * scale. It depends on the font scale only, never on a name, so cards never differ in height and nothing clips at 200% text.
     */
    fun cardHeightDp(fontScale: Float): Int = (22 + 62 * fontScale.coerceIn(1f, 3f)).toInt() + 1

    /** TalkBack text of a card. */
    fun spoken(t: Tip, kickoff: String): String =
        "${t.fixture.homeName} v ${t.fixture.awayName}, kickoff $kickoff. ${pickLabel(t)}, ${t.percent} percent, quote ${quote(t)}, ${t.basis.label}."

    val all: List<String> = listOf(
        TITLE, INFO_TITLE, INFO_BODY, EXPAND, COLLAPSE, QUOTE_LABEL, NO_MATCHES, NO_QUOTES, NONE_REACH, NO_MY_MODEL, INFO_BUTTON, CLOSE,
        TipSource.AUTO.chip, TipSource.MY_MODEL.chip, TipSource.SHARED.chip, "No tips today", "No tips tomorrow",
    )
}

/** The Tips section's saved choices (collapsed or open, source) on this phone only, through the same key-value seam as the other settings. */
class TipsPref(private val kv: StringKv) {
    fun collapsed(): Boolean = kv.get(KEY_COLLAPSED) == "1"
    fun setCollapsed(v: Boolean) = kv.put(KEY_COLLAPSED, if (v) "1" else "0")
    fun source(): TipSource = TipSource.fromName(kv.get(KEY_SOURCE))
    fun setSource(s: TipSource) = kv.put(KEY_SOURCE, s.name)
    companion object { const val KEY_COLLAPSED = "tips_collapsed"; const val KEY_SOURCE = "tips_source" }
}

/** The tip the person tapped, so the match detail can highlight that outcome's tile. Cleared when a match is opened from the list. */
object TipFocus {
    @Volatile private var fixtureId: Long? = null
    @Volatile private var pickCode: String? = null
    fun set(id: Long, code: String) { fixtureId = id; pickCode = code }
    fun clear() { fixtureId = null; pickCode = null }
    /** The market-row key ("1", "2", "1X", "X2", "12") to highlight for this match, or null. Keys equal [TipPick.code]. */
    fun codeFor(id: Long): String? = if (fixtureId == id) pickCode else null
}
