package com.rk.betanalyst.v2

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/*
 * Phase 1 task 2: terms gate, tournament creation, invites, join and the creator's "Void bet".
 * Everything here is pure so it is unit tested without Android. Functions used (migrations 0003 and 0004, all
 * POST /rest/v1/rpc/<name> with the user's own token): accept_terms, create_tournament, create_invite, revoke_invite,
 * get_invite, preview_invite, join_tournament, correct_bet, get_visible_bets.
 * The phone sends no on-device model number to any of them.
 */

// ---------------------------------------------------------------------------------------------------------------
// Terms and age (A1)
// ---------------------------------------------------------------------------------------------------------------

object TermsLogic {
    /** True when a failed answer is the server's TERMS_REQUIRED (PostgREST error body whose message is that code). 2xx is never one. */
    fun isTermsRequired(httpCode: Int, body: String): Boolean =
        httpCode !in 200..299 && BetParsers.error(httpCode, body)?.code == "TERMS_REQUIRED"

    /**
     * The gate's decision at app start from the two rows it reads. No acceptance (empty timestamps, older version) or a row that cannot
     * be read = Needed, so a signed-in account that has not accepted sees the terms screen on the very next start.
     */
    fun stateFor(profileSettingsBody: String, appConfigBody: String): TermsGate.State {
        val rec = evaluate(profileSettingsBody, appConfigBody)
            ?: return TermsGate.State(TermsGate.Status.Needed, unreadable = true, message = TermsText.CHECK_FAILED,
                diagnostic = unreadableDiagnostic(unreadableReason(profileSettingsBody, appConfigBody)))
        return if (rec.needed) TermsGate.State(
            TermsGate.Status.Needed, outdated = outdated(rec.serverVersion), accepted = false, acceptedAt = rec.acceptedAt,
            unreadable = false, diagnostic = diagnostic(rec),
        ) else TermsGate.State(TermsGate.Status.Ok, accepted = true, acceptedAt = rec.acceptedAt, diagnostic = diagnostic(rec))
    }

    /**
     * True when the account still has to confirm age and accept the current terms. [current] is app_config.terms_version.
     * A missing value counts as not accepted.
     */
    fun needed(ageConfirmedAt: String?, termsAcceptedAt: String?, acceptedVersion: String?, current: String): Boolean =
        ageConfirmedAt.isNullOrBlank() || termsAcceptedAt.isNullOrBlank() || acceptedVersion != current

    fun acceptBody(termsVersion: String): String = buildJsonObject {
        put("p_age_confirmed", true)
        put("p_terms_version", termsVersion)
    }.toString()

    /** The version this app build shows terms for. If the server has moved on, the app cannot record acceptance. */
    fun outdated(serverVersion: String?): Boolean = serverVersion != null && serverVersion != V2Config.TERMS_VERSION

    private val json = Json { ignoreUnknownKeys = true }

    /** profile_settings row (own) and app_config row, as read under row-level security. Null when a row is missing. */
    fun parseNeeded(profileSettingsBody: String, appConfigBody: String): Boolean? = try {
        val ps = json.parseToJsonElement(profileSettingsBody).jsonArray.firstOrNull()?.jsonObject
        val cfg = json.parseToJsonElement(appConfigBody).jsonArray.firstOrNull()?.jsonObject
        if (ps == null || cfg == null) null else {
            val current = (cfg["terms_version"] as? JsonPrimitive)?.contentOrNull
            if (current == null) null else needed(
                (ps["age_confirmed_at"] as? JsonPrimitive)?.contentOrNull,
                (ps["terms_accepted_at"] as? JsonPrimitive)?.contentOrNull,
                (ps["terms_version"] as? JsonPrimitive)?.contentOrNull,
                current,
            )
        }
    } catch (e: Exception) { null }

    /** What the server holds about this account's acceptance, plus the server's current version. */
    data class Record(
        val needed: Boolean, val ageConfirmedAt: String?, val acceptedAt: String?, val acceptedVersion: String?, val serverVersion: String,
    )

    /** Like [parseNeeded] but keeps the details so the app can show "Accepted on <date>" and a diagnostic line. Null when unreadable. */
    fun evaluate(profileSettingsBody: String, appConfigBody: String): Record? = try {
        val ps = json.parseToJsonElement(profileSettingsBody).jsonArray.firstOrNull()?.jsonObject
        val cfg = json.parseToJsonElement(appConfigBody).jsonArray.firstOrNull()?.jsonObject
        val current = (cfg?.get("terms_version") as? JsonPrimitive)?.contentOrNull
        if (ps == null || current == null) null else {
            val age = (ps["age_confirmed_at"] as? JsonPrimitive)?.contentOrNull
            val at = (ps["terms_accepted_at"] as? JsonPrimitive)?.contentOrNull
            val ver = (ps["terms_version"] as? JsonPrimitive)?.contentOrNull
            Record(needed(age, at, ver, current), age, at, ver, current)
        }
    } catch (e: Exception) { null }

    /** Why [evaluate] returned null, in words a person can read out. */
    fun unreadableReason(profileSettingsBody: String, appConfigBody: String): String = try {
        val ps = json.parseToJsonElement(profileSettingsBody).jsonArray.firstOrNull()
        val cfg = json.parseToJsonElement(appConfigBody).jsonArray.firstOrNull()
        when {
            ps == null -> "the server returned no settings row for this account"
            cfg == null -> "the server returned no app settings row"
            else -> "the server answer had no terms version"
        }
    } catch (e: Exception) { "the server answer could not be read" }

    /** One plain line for the Terms screen's small print: what the phone read and decided. No codes, no JSON. */
    fun diagnostic(r: Record): String =
        if (!r.needed) "Terms check: accepted ${dateOf(r.acceptedAt) ?: "(date unknown)"}, version ${r.acceptedVersion}, server version ${r.serverVersion}."
        else "Terms check: not accepted (age ${if (r.ageConfirmedAt.isNullOrBlank()) "not confirmed" else "confirmed"}, " +
            "terms ${if (r.acceptedAt.isNullOrBlank()) "not accepted" else "accepted"}, accepted version ${r.acceptedVersion ?: "none"}, server version ${r.serverVersion})."

    fun unreadableDiagnostic(reason: String): String = "Terms check could not finish: $reason."

    /** "17 Nov 2026" from an ISO timestamp, or null if it cannot be read. */
    fun dateOf(iso: String?): String? = try {
        if (iso.isNullOrBlank()) null
        else java.time.OffsetDateTime.parse(iso).format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.ENGLISH))
    } catch (e: Exception) { null }

    /** The line shown on the Terms screen reached from the profile menu. */
    fun statusLine(acceptedAt: String?, accepted: Boolean): String =
        if (accepted) "Accepted on ${dateOf(acceptedAt) ?: "an earlier date"}" else "Not accepted yet"

    /** accept_terms returns the stored timestamps; this reads terms_accepted_at from that answer. */
    fun parseAcceptedAt(body: String): String? = try {
        val e = json.parseToJsonElement(body)
        ((if (e is JsonArray) e.firstOrNull() else e) as? JsonObject)?.get("terms_accepted_at")?.let { (it as? JsonPrimitive)?.contentOrNull }
    } catch (e: Exception) { null }

    fun serverVersion(appConfigBody: String): String? = try {
        (json.parseToJsonElement(appConfigBody).jsonArray.firstOrNull()?.jsonObject?.get("terms_version") as? JsonPrimitive)?.contentOrNull
    } catch (e: Exception) { null }

    /** Plain wording for a failed accept_terms. Never shows a code or JSON. */
    fun errorText(e: BetError?): String = when (e?.code) {
        "AGE_NOT_CONFIRMED" -> "Tick the box to confirm that you are 18 or older."
        "TERMS_VERSION_MISMATCH" -> "The terms have changed since this version of the app was made. Update the app to continue."
        "NOT_FOUND" -> "Your account is not ready yet. Wait a minute and try again."
        "NOT_SIGNED_IN" -> "You are signed out. Sign in again."
        else -> "Something went wrong. Nothing was saved. Try again."
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Create tournament (T1, T2)
// ---------------------------------------------------------------------------------------------------------------

data class Competition(val id: Int, val name: String, val isInternational: Boolean)

object TournamentLimits {
    const val NAME_MIN = 3
    const val NAME_MAX = 40
    /** UX limit (FLOWS 4.2). The backend allows 20; the app enforces 10. */
    const val PRIZES_MAX = 10
    const val PRIZE_TITLE_MAX = 40
    const val ODDS_CAP_MIN = 2.0
    const val ODDS_CAP_MAX = 500.0
    const val BALANCE_MAX = 1_000_000.0
    const val MAX_DAYS = 365L
    const val REASON_MIN = 10
    const val REASON_MAX = 200
}

/** First-release markets the creator can allow (saves and offsides are not offered in the pilot). Server value to label. */
val TOURNAMENT_MARKETS: List<Pair<String, String>> = listOf(
    "match_result" to "Match result",
    "double_chance" to "Double chance",
    "total_goals" to "Over/under goals",
    "btts" to "Both teams to score",
)

data class FormProblem(val field: String, val message: String)

data class TournamentForm(
    val name: String = "",
    val startDate: LocalDate,
    val endDate: LocalDate,
    val competitionIds: Set<Int> = emptySet(),
    val startingBalance: String = "100",
    val markets: Set<String> = TOURNAMENT_MARKETS.map { it.first }.toSet(),
    val staking: Boolean = false,
    val minSharePct: String = "50",
    val threshold: String = "",
    val oddsCap: String = "500",
    val prizes: List<String> = listOf(""),
) {
    companion object {
        fun initial(today: LocalDate) = TournamentForm(startDate = today, endDate = today.plusDays(30))
    }
}

object TournamentForms {
    /** A decimal with at most [maxDecimals] places, comma or dot. Null when it is not a plain number. */
    fun parseAmount(text: String, maxDecimals: Int = 2): BigDecimal? {
        val t = text.trim().replace(',', '.')
        if (t.isEmpty() || !Regex("^[0-9]+(\\.[0-9]+)?$").matches(t)) return null
        val v = BigDecimal(t).stripTrailingZeros()
        if (v.scale() > maxDecimals) return null
        return if (v.scale() < 0) v.setScale(0) else v
    }

    fun cleanPrizes(rows: List<String>): List<Pair<Int, String>> =
        rows.mapIndexedNotNull { i, r -> r.trim().takeIf { it.isNotEmpty() }?.let { (i + 1) to it } }

    /** Every problem with the form, first problem of each field only, in form order. Empty = ready to review. */
    fun validate(f: TournamentForm, today: LocalDate): List<FormProblem> {
        val out = ArrayList<FormProblem>()
        val n = f.name.trim().length
        if (n < TournamentLimits.NAME_MIN || n > TournamentLimits.NAME_MAX)
            out.add(FormProblem("name", "Give the tournament a name of ${TournamentLimits.NAME_MIN} to ${TournamentLimits.NAME_MAX} characters."))
        when {
            f.startDate.isBefore(today) -> out.add(FormProblem("dates", "The start date cannot be in the past."))
            f.endDate.isBefore(f.startDate) -> out.add(FormProblem("dates", "The end date must be on or after the start date."))
            java.time.temporal.ChronoUnit.DAYS.between(f.startDate, f.endDate) > TournamentLimits.MAX_DAYS ->
                out.add(FormProblem("dates", "A tournament can run for at most ${TournamentLimits.MAX_DAYS} days."))
        }
        if (f.competitionIds.isEmpty()) out.add(FormProblem("competition_ids", "Choose at least one competition."))
        val bal = parseAmount(f.startingBalance)
        if (bal == null || bal.signum() <= 0 || bal.toDouble() > TournamentLimits.BALANCE_MAX)
            out.add(FormProblem("starting_balance", "Enter a starting balance above 0 and up to 1,000,000, with at most two decimals."))
        if (f.markets.isEmpty()) out.add(FormProblem("allowed_markets", "Allow at least one market."))
        if (f.staking) {
            val pct = f.minSharePct.trim().toIntOrNull()
            val thr = parseAmount(f.threshold)
            if (pct == null || pct < 1 || pct > 100)
                out.add(FormProblem("staking_rule", "Enter a minimum share between 1 and 100 percent."))
            else if (thr == null || thr.signum() <= 0 || thr.toDouble() > TournamentLimits.BALANCE_MAX)
                out.add(FormProblem("staking_rule", "Enter a balance above 0 for the staking rule threshold."))
        }
        val cap = parseAmount(f.oddsCap)
        if (cap == null || cap.toDouble() < TournamentLimits.ODDS_CAP_MIN || cap.toDouble() > TournamentLimits.ODDS_CAP_MAX)
            out.add(FormProblem("odds_cap", "Enter an odds limit from 2 to 500."))
        val prizes = cleanPrizes(f.prizes)
        if (f.prizes.size > TournamentLimits.PRIZES_MAX || prizes.any { it.second.length > TournamentLimits.PRIZE_TITLE_MAX })
            out.add(FormProblem("prizes", "At most ${TournamentLimits.PRIZES_MAX} prizes, each up to ${TournamentLimits.PRIZE_TITLE_MAX} characters."))
        return out
    }

    fun startsAt(f: TournamentForm, zone: ZoneId): Instant = f.startDate.atStartOfDay(zone).toInstant()
    fun endsAt(f: TournamentForm, zone: ZoneId): Instant = f.endDate.atTime(23, 59).atZone(zone).toInstant()

    /** create_tournament body. [requestId] makes a retry safe: the server returns the original tournament. */
    fun createBody(f: TournamentForm, requestId: String, zone: ZoneId): String = buildJsonObject {
        put("p_client_request_id", requestId)
        put("p_name", f.name.trim())
        put("p_starts_at", startsAt(f, zone).toString())
        put("p_ends_at", endsAt(f, zone).toString())
        put("p_competition_ids", buildJsonArray { f.competitionIds.sorted().forEach { add(JsonPrimitive(it)) } })
        put("p_starting_balance", JsonPrimitive(parseAmount(f.startingBalance)!!.setScale(2)))
        put("p_allowed_markets", buildJsonArray { TOURNAMENT_MARKETS.map { it.first }.filter { it in f.markets }.forEach { add(JsonPrimitive(it)) } })
        put("p_staking_rule", if (!f.staking) buildJsonObject { put("type", "none") } else buildJsonObject {
            put("type", "min_share_until_threshold")
            put("min_stake_share", JsonPrimitive(BigDecimal(f.minSharePct.trim().toInt()).movePointLeft(2)))
            put("stake_threshold", JsonPrimitive(parseAmount(f.threshold)!!.setScale(2)))
        })
        put("p_odds_cap", JsonPrimitive(parseAmount(f.oddsCap)!!))
        put("p_prizes", buildJsonArray {
            cleanPrizes(f.prizes).forEach { (rank, title) ->
                add(buildJsonObject { put("final_rank", rank); put("title", title) })
            }
        })
    }.toString()

    /** Which form field a server `INVALID_REQUEST` detail names, mapped to the form's own field keys. */
    fun fieldOf(e: BetError): String? = (e.details?.get("field") as? JsonPrimitive)?.contentOrNull

    fun createErrorText(e: BetError?): String = when (e?.code) {
        "INVALID_REQUEST" -> when (fieldOf(e)) {
            "name" -> "The name is not accepted. Use ${TournamentLimits.NAME_MIN} to ${TournamentLimits.NAME_MAX} characters."
            "dates" -> "The dates are not accepted. The end must be after the start and still ahead."
            "competition_ids" -> "One of the chosen competitions is not available. Choose again."
            "starting_balance" -> "The starting balance is not accepted."
            "allowed_markets" -> "The allowed markets are not accepted."
            "staking_rule" -> "The staking rule is not accepted."
            "odds_cap" -> "The odds limit is not accepted."
            "prizes" -> "The prizes are not accepted."
            else -> "The tournament could not be read. Check the form and try again."
        }
        "TOO_MANY_TOURNAMENTS" -> "You already have ${e.int("max_open") ?: 5} open tournaments that you created. Wait for one to end before creating another."
        "TERMS_REQUIRED" -> "Confirm your age and accept the terms first."
        "NOT_SIGNED_IN" -> "You are signed out. Sign in and try again."
        else -> "Something went wrong. The tournament was not created."
    }

    /** Which form field to bring into view for an error, or null. */
    fun errorField(e: BetError?): String? = if (e?.code == "INVALID_REQUEST") fieldOf(e) else null
}

data class CreatedTournament(val id: String, val name: String, val replayed: Boolean)

// ---------------------------------------------------------------------------------------------------------------
// Invites and join (T1)
// ---------------------------------------------------------------------------------------------------------------

data class Invite(val id: String, val code: String, val link: String, val expiresAt: String?, val maxUses: Int?, val useCount: Int)

data class PrizeRow(val rank: Int, val title: String)

data class InvitePreview(
    val tournamentId: String,
    val alreadyMember: Boolean,
    val name: String,
    val startsAt: String,
    val endsAt: String,
    val startingBalance: Double,
    val allowedMarkets: List<String>,
    val competitions: List<String>,
    val minSharePct: Int?,
    val stakeThreshold: Double?,
    val oddsCap: Double,
    val prizes: List<PrizeRow>,
    val memberCount: Int,
    val creatorName: String?,
    val creatorAvatarId: Int?,
)

object InviteApi {
    private val json = Json { ignoreUnknownKeys = true }
    private fun str(e: JsonElement?): String? = (e as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
    private fun dbl(e: JsonElement?): Double? = (e as? JsonPrimitive)?.doubleOrNull
    private fun int(e: JsonElement?): Int? = (e as? JsonPrimitive)?.intOrNull

    /** Letters and digits only, upper case: case and spaces are ignored (FLOWS 5.2). */
    fun normalizeCode(text: String): String = text.filter { !it.isWhitespace() }.uppercase()

    /** The code out of a betanalyst://join/CODE link, or null when [uri] is not one. */
    fun codeFromLink(uri: String?): String? {
        if (uri == null) return null
        val m = Regex("^betanalyst://join/([A-Za-z0-9]{4,24})/?$").matchEntire(uri.trim()) ?: return null
        return normalizeCode(m.groupValues[1])
    }

    fun createBody(tournamentId: String, revokeOthers: Boolean): String = buildJsonObject {
        put("p_tournament_id", tournamentId)
        put("p_revoke_others", revokeOthers)
    }.toString()

    fun getBody(tournamentId: String): String = buildJsonObject { put("p_tournament_id", tournamentId) }.toString()
    fun revokeBody(inviteId: String): String = buildJsonObject { put("p_invite_id", inviteId) }.toString()
    fun codeBody(code: String): String = buildJsonObject { put("p_code", normalizeCode(code)) }.toString()

    private fun invite(o: JsonObject): Invite? {
        val code = str(o["code"]) ?: return null
        return Invite(str(o["id"]) ?: "", code, str(o["link"]) ?: "betanalyst://join/$code", str(o["expires_at"]), int(o["max_uses"]), int(o["use_count"]) ?: 0)
    }

    /** create_invite / get_invite answer {"invite": {...} | null}. A flat invite object is accepted too. Null = no usable code. */
    fun parseInvite(body: String): Invite? = try {
        val o = json.parseToJsonElement(body).jsonObject
        val inv = o["invite"]
        if (inv is JsonObject) invite(inv) else if (inv == null && o.containsKey("code")) invite(o) else null
    } catch (e: Exception) { null }

    fun parsePreview(body: String): InvitePreview? {
      return try {
        val o = json.parseToJsonElement(body).jsonObject
        val t = (o["tournament"] as? JsonObject) ?: return null
        val rule = t["staking_rule"] as? JsonObject
        val staked = str(rule?.get("type")) == "min_share_until_threshold"
        InvitePreview(
            tournamentId = str(o["tournament_id"]) ?: str(t["id"]) ?: return null,
            alreadyMember = (o["already_member"] as? JsonPrimitive)?.contentOrNull == "true",
            name = str(t["name"]) ?: return null,
            startsAt = str(t["starts_at"]) ?: "", endsAt = str(t["ends_at"]) ?: "",
            startingBalance = dbl(t["starting_balance"]) ?: 0.0,
            allowedMarkets = (t["allowed_markets"] as? JsonArray)?.mapNotNull { str(it) } ?: emptyList(),
            competitions = (t["competitions"] as? JsonArray)?.mapNotNull { str((it as? JsonObject)?.get("name")) } ?: emptyList(),
            minSharePct = if (staked) dbl(rule?.get("min_stake_share"))?.let { Math.round(it * 100).toInt() } else null,
            stakeThreshold = if (staked) dbl(rule?.get("stake_threshold")) else null,
            oddsCap = dbl(t["odds_cap"]) ?: 500.0,
            prizes = (t["prizes"] as? JsonArray)?.mapNotNull {
                val p = it as? JsonObject ?: return@mapNotNull null
                PrizeRow(int(p["final_rank"]) ?: return@mapNotNull null, str(p["title"]) ?: return@mapNotNull null)
            }?.sortedBy { it.rank } ?: emptyList(),
            memberCount = int(t["member_count"]) ?: 0,
            creatorName = str(o["creator_display_name"]), creatorAvatarId = int(o["creator_avatar_id"]),
        )
      } catch (e: Exception) { null }
    }

    /** create_tournament answer: the Tournament object (plus replayed). A {"tournament": {...}} wrapper is accepted too. */
    fun parseCreated(body: String): CreatedTournament? {
      return try {
        val root = json.parseToJsonElement(body).jsonObject
        val t = (root["tournament"] as? JsonObject) ?: root
        CreatedTournament(
            id = str(t["id"]) ?: return null, name = str(t["name"]) ?: "",
            replayed = (root["replayed"] as? JsonPrimitive)?.contentOrNull == "true" || (t["replayed"] as? JsonPrimitive)?.contentOrNull == "true",
        )
      } catch (e: Exception) { null }
    }

    /** Every failure of preview and join (and the invite calls) in one place. INVITE_NOT_FOUND is one neutral message (C14). */
    fun errorText(e: BetError?): String = when (e?.code) {
        "INVITE_NOT_FOUND" -> "No tournament matches that code. Check it and try again."
        "TOURNAMENT_CLOSED", "TOURNAMENT_ENDED" -> "This tournament has ended and cannot be joined."
        "INVITE_USED_UP" -> "That code has been used up. Ask for a new one."
        "TOURNAMENT_FULL" -> "That tournament is full."
        "RATE_LIMITED" -> "Too many tries. Wait a while and try again."
        "TERMS_REQUIRED" -> "Confirm your age and accept the terms first."
        "NOT_SIGNED_IN" -> "You are signed out. Sign in and try again."
        "NOT_CREATOR" -> "Only the creator of this tournament can do that."
        "TOO_MANY_INVITES" -> "This tournament has reached its limit of codes."
        "NOT_FOUND" -> "That tournament could not be found."
        else -> "Something went wrong. Try again."
    }

    /** Text placed in the Android share sheet (COPY C13). */
    fun shareText(tournamentName: String, invite: Invite): String =
        "Join my Match Analyst tournament \"$tournamentName\". Code: ${invite.code}. ${invite.link}\nVirtual money only, adults only."
}

// ---------------------------------------------------------------------------------------------------------------
// Rules in plain sentences (COPY C12), used by the review step and the join preview
// ---------------------------------------------------------------------------------------------------------------

data class RuleSet(
    val startsAt: Instant?,
    val endsAt: Instant?,
    val competitionNames: List<String>,
    val startingBalance: Double,
    val markets: List<String>,
    val minSharePct: Int?,
    val stakeThreshold: Double?,
    val oddsCap: Double,
    val prizes: List<Pair<Int, String>>,
)

object TournamentSentences {
    private val day = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

    fun amount(v: Double): String =
        if (v == Math.floor(v)) String.format(Locale.US, "%,.0f", v) else String.format(Locale.US, "%,.2f", v)

    fun ordinal(n: Int): String {
        val s = if (n % 100 in 11..13) "th" else when (n % 10) { 1 -> "st"; 2 -> "nd"; 3 -> "rd"; else -> "th" }
        return "$n$s"
    }

    fun marketLabel(key: String): String = TOURNAMENT_MARKETS.firstOrNull { it.first == key }?.second ?: key.replace('_', ' ')

    fun rules(r: RuleSet, zone: ZoneId): List<String> {
        val out = ArrayList<String>()
        if (r.startsAt != null && r.endsAt != null)
            out.add("Runs from ${day.format(r.startsAt.atZone(zone))} to ${day.format(r.endsAt.atZone(zone))}.")
        val n = r.competitionNames.size
        out.add(if (n in 1..6) "Covers $n ${if (n == 1) "competition" else "competitions"}: ${r.competitionNames.joinToString(", ")}." else "Covers $n competitions.")
        out.add("Everyone starts with ${amount(r.startingBalance)} of virtual money.")
        out.add("Allowed markets: ${r.markets.joinToString(", ") { marketLabel(it) }.lowercase()}.")
        out.add(
            if (r.minSharePct != null && r.stakeThreshold != null)
                "Stake at least ${r.minSharePct}% of your balance on every bet until your balance is above €${amount(r.stakeThreshold)}."
            else "Members choose any stake up to their balance.",
        )
        out.add("One bet can pay at most ${amount(r.oddsCap)} times its stake.")
        out.add(
            if (r.prizes.isEmpty()) "No prizes are set."
            else "Prizes: " + r.prizes.sortedBy { it.first }.joinToString("; ") { "${ordinal(it.first)} — ${it.second}" } + ". Prizes are virtual and have no value.",
        )
        return out
    }

    fun fromForm(f: TournamentForm, names: Map<Int, String>, zone: ZoneId): List<String> = rules(
        RuleSet(
            startsAt = TournamentForms.startsAt(f, zone), endsAt = TournamentForms.endsAt(f, zone),
            competitionNames = f.competitionIds.mapNotNull { names[it] }.sorted(),
            startingBalance = TournamentForms.parseAmount(f.startingBalance)?.toDouble() ?: 0.0,
            markets = TOURNAMENT_MARKETS.map { it.first }.filter { it in f.markets },
            minSharePct = if (f.staking) f.minSharePct.trim().toIntOrNull() else null,
            stakeThreshold = if (f.staking) TournamentForms.parseAmount(f.threshold)?.toDouble() else null,
            oddsCap = TournamentForms.parseAmount(f.oddsCap)?.toDouble() ?: 500.0,
            prizes = TournamentForms.cleanPrizes(f.prizes),
        ),
        zone,
    )

    fun fromPreview(p: InvitePreview, zone: ZoneId): List<String> = rules(
        RuleSet(
            startsAt = runCatching { java.time.OffsetDateTime.parse(p.startsAt).toInstant() }.getOrNull(),
            endsAt = runCatching { java.time.OffsetDateTime.parse(p.endsAt).toInstant() }.getOrNull(),
            competitionNames = p.competitions, startingBalance = p.startingBalance, markets = p.allowedMarkets,
            minSharePct = p.minSharePct, stakeThreshold = p.stakeThreshold, oddsCap = p.oddsCap,
            prizes = p.prizes.map { it.rank to it.title },
        ),
        zone,
    )
}

// ---------------------------------------------------------------------------------------------------------------
// Creator-only "Void bet" (T7)
// ---------------------------------------------------------------------------------------------------------------

/** One row of get_visible_bets that the creator may correct: won or lost, shown in full. */
data class CorrectableBet(
    val betId: String, val userId: String, val status: String, val stake: Double, val odds: Double?, val payout: Double?,
    val name: String? = null, val legs: List<ServerBetLeg> = emptyList(), val avatarId: Int? = null,
) {
    /** How the member's balance moves if the bet is voided: stake back, payout taken back. */
    val balanceChange: Double get() = stake - (payout ?: 0.0)
}

data class CorrectionResult(val betId: String, val correctionId: String?, val balanceChange: Double?, val newStatus: String?, val already: Boolean)

object CorrectionApi {
    private val json = Json { ignoreUnknownKeys = true }
    private fun str(e: JsonElement?): String? = (e as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
    private fun dbl(e: JsonElement?): Double? = (e as? JsonPrimitive)?.doubleOrNull

    fun reasonProblem(text: String): String? {
        val n = text.trim().length
        return if (n < TournamentLimits.REASON_MIN || n > TournamentLimits.REASON_MAX)
            "Write a reason of ${TournamentLimits.REASON_MIN} to ${TournamentLimits.REASON_MAX} characters. All members will see it."
        else null
    }

    fun voidBody(betId: String, reason: String): String = buildJsonObject {
        put("p_bet_id", betId)
        put("p_action", "void_bet")
        put("p_reason", reason.trim())
    }.toString()

    fun visibleBetsBody(tournamentId: String): String = buildJsonObject { put("p_tournament_id", tournamentId) }.toString()

    /** get_visible_bets rows the creator can void: visibility full, status won or lost. Newest first as the server sends them. */
    fun parseCorrectable(body: String): List<CorrectableBet> = try {
        json.parseToJsonElement(body).jsonArray.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val status = str(o["status"]) ?: return@mapNotNull null
            if (status != "won" && status != "lost") return@mapNotNull null
            if (str(o["visibility"]) != "full") return@mapNotNull null
            CorrectableBet(
                betId = str(o["bet_id"]) ?: return@mapNotNull null, userId = str(o["user_id"]) ?: "", status = status,
                stake = dbl(o["stake"]) ?: return@mapNotNull null, odds = dbl(o["odds_at_placement"]), payout = dbl(o["payout"]),
            )
        }
    } catch (e: Exception) { emptyList() }

    /** profiles rows: id to display name. */
    fun parseNames(body: String): Map<String, String> = try {
        json.parseToJsonElement(body).jsonArray.mapNotNull {
            val o = it as? JsonObject ?: return@mapNotNull null
            (str(o["id"]) ?: return@mapNotNull null) to (str(o["display_name"]) ?: return@mapNotNull null)
        }.toMap()
    } catch (e: Exception) { emptyMap() }

    /** profiles rows: id to preset avatar id (only valid 1..64 ids; others are left out so the app draws the default). */
    fun parseAvatars(body: String): Map<String, Int> = try {
        json.parseToJsonElement(body).jsonArray.mapNotNull {
            val o = it as? JsonObject ?: return@mapNotNull null
            val a = (o["avatar_id"] as? JsonPrimitive)?.intOrNull?.takeIf { n -> AvatarCatalog.isValid(n) } ?: return@mapNotNull null
            (str(o["id"]) ?: return@mapNotNull null) to a
        }.toMap()
    } catch (e: Exception) { emptyMap() }

    fun parseResult(body: String): CorrectionResult? = try {
        val e = json.parseToJsonElement(body)
        val o = (if (e is JsonArray) e.first() else e).jsonObject
        CorrectionResult(
            betId = str(o["bet_id"]) ?: "", correctionId = str(o["correction_id"]), balanceChange = dbl(o["balance_change"]),
            newStatus = str(o["new_status"]), already = (o["already_corrected"] as? JsonPrimitive)?.contentOrNull == "true",
        )
    } catch (e: Exception) { null }

    fun errorText(e: BetError?): String = when (e?.code) {
        "NOT_CREATOR" -> "Only the creator of this tournament can void a bet."
        "NOT_CORRECTABLE" -> "This bet cannot be voided. Only bets that are won or lost can be."
        "TOURNAMENT_CLOSED" -> "This tournament is closed. Bets can no longer be corrected."
        "NOT_FOUND" -> "That bet could not be found."
        "INVALID_REQUEST" -> "Write a reason of ${TournamentLimits.REASON_MIN} to ${TournamentLimits.REASON_MAX} characters."
        "TERMS_REQUIRED" -> "Confirm your age and accept the terms first."
        "NOT_SIGNED_IN" -> "You are signed out. Sign in and try again."
        else -> "Something went wrong. The bet was not voided."
    }

    /** The sheet's effect line (COPY C19). The balance before and after is not read by the phone, so the change is stated. */
    fun effectText(who: String, b: CorrectableBet): String {
        val change = b.balanceChange
        val move = when {
            change > 0.004 -> "goes up by €${TournamentSentences.amount(change)}"
            change < -0.004 -> "goes down by €${TournamentSentences.amount(-change)}"
            else -> "does not change"
        }
        return "The stake of ${BetErrors.num(b.stake)} is returned and the payout of ${BetErrors.num(b.payout ?: 0.0)} is taken back. " +
            "$who's balance $move. Every member will see this correction and your reason. It cannot be undone."
    }
}
