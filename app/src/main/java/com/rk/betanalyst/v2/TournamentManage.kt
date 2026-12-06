package com.rk.betanalyst.v2

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

/**
 * Edit, delete and leave a server tournament (migration 0009, owner request of 6 Dec). Pure, unit tested.
 *
 * Server rules: the creator may always rename and move the end date later; every other rule only while no bet exists
 * (hasBets). Delete: creator, no open bet, no other member has bet. Leave: a member who is not the creator, no open bet of theirs.
 * Bets and balances are never erased: a deleted tournament is closed and hidden; a member who leaves keeps their history in it.
 */
object TournamentManage {
    const val MANAGE = "Manage"
    const val EDIT = "Edit"
    const val DELETE = "Delete"
    const val LEAVE = "Leave"
    const val LOCKED_NOTE = "Bets have been placed in this tournament, so only its name and a later end date can change."

    enum class Action { EDIT, DELETE, LEAVE }

    /** The actions offered on a card: creator Edit and Delete, member Leave. A closed tournament offers none (it is not listed). */
    fun actions(t: ServerTournament, creator: Boolean): List<Action> = when {
        t.status != "open" -> emptyList()
        creator -> listOf(Action.EDIT, Action.DELETE)
        else -> listOf(Action.LEAVE)
    }

    /** Why Delete cannot be done now, or null when it can (the server checks again). */
    fun deleteBlocked(t: ServerTournament): String? = when {
        (t.myPendingBets ?: 0) > 0 -> "You have an open bet in it. Delete it after that bet is settled, or cancel the bet first."
        t.othersHaveBets == true -> "Other members have placed bets, so it cannot be deleted. Their bets stay part of its history."
        else -> null
    }

    fun leaveBlocked(t: ServerTournament): String? =
        if ((t.myPendingBets ?: 0) > 0) "You have an open bet in it. Leave after that bet is settled." else null

    fun deleteTitle(t: ServerTournament) = "Delete ${t.name}?"
    fun deleteText(t: ServerTournament): String {
        val others = (t.memberCount ?: 1) - 1
        return "It closes for everyone" + (if (others > 0) ", including the $others other ${if (others == 1) "member" else "members"}" else "") +
            ", and leaves every list. Invite codes stop working. Your settled bets stay in your history. This cannot be undone."
    }

    fun leaveTitle(t: ServerTournament) = "Leave ${t.name}?"
    const val LEAVE_TEXT = "It leaves your list. Your bets and balance stay in the tournament's history and the other members still see " +
        "them. You can come back with an invite code."

    // ---- edit form ----

    private fun localDate(iso: String, zone: ZoneId, fallback: LocalDate): LocalDate =
        runCatching { OffsetDateTime.parse(iso).atZoneSameInstant(zone).toLocalDate() }.getOrDefault(fallback)

    fun plain(d: Double): String = BigDecimal.valueOf(d).stripTrailingZeros().let { if (it.scale() < 0) it.setScale(0) else it }.toPlainString()

    /** The create form, filled from the tournament as it is. */
    fun formFrom(t: ServerTournament, zone: ZoneId, today: LocalDate): TournamentForm {
        val start = localDate(t.startsAt, zone, today)
        val maxRank = t.prizes.maxOfOrNull { it.first } ?: 0
        return TournamentForm(
            name = t.name,
            startDate = start,
            endDate = localDate(t.endsAt, zone, start.plusDays(30)),
            competitionIds = t.competitionIds.toSet(),
            startingBalance = plain(t.startingBalance),
            markets = t.allowedMarkets.toSet(),
            staking = t.stakingRule == "min_share_until_threshold",
            minSharePct = t.minStakeShare?.let { plain(it * 100) } ?: "50",
            threshold = t.stakeThreshold?.let { plain(it) } ?: "",
            oddsCap = plain(t.oddsCap),
            prizes = if (maxRank == 0) listOf("") else (1..maxRank).map { r -> t.prizes.firstOrNull { it.first == r }?.second ?: "" },
        )
    }

    /**
     * Form problems for an edit: as for a new tournament, except that a start date already in the past is fine when it was not
     * changed (a running tournament keeps its start).
     */
    fun validate(form: TournamentForm, original: TournamentForm, today: LocalDate): List<FormProblem> {
        val all = TournamentForms.validate(form, today)
        return if (form.startDate == original.startDate) all.filterNot { it.field == "dates" && it.message.startsWith("The start date cannot be in the past") } else all
    }

    /**
     * update_tournament body. An unchanged date is sent exactly as the server has it, so a locked tournament's start (and an
     * unchanged end) compare equal on the server.
     */
    fun updateBody(t: ServerTournament, form: TournamentForm, original: TournamentForm, zone: ZoneId): String = buildJsonObject {
        put("p_tournament_id", t.id)
        put("p_name", form.name.trim())
        put("p_starts_at", if (form.startDate == original.startDate) t.startsAt else TournamentForms.startsAt(form, zone).toString())
        put("p_ends_at", if (form.endDate == original.endDate) t.endsAt else TournamentForms.endsAt(form, zone).toString())
        put("p_competition_ids", buildJsonArray { form.competitionIds.sorted().forEach { add(JsonPrimitive(it)) } })
        put("p_starting_balance", JsonPrimitive(TournamentForms.parseAmount(form.startingBalance)!!.setScale(2)))
        put("p_allowed_markets", buildJsonArray { TOURNAMENT_MARKETS.map { it.first }.filter { it in form.markets }.forEach { add(JsonPrimitive(it)) } })
        put("p_staking_rule", if (!form.staking) buildJsonObject { put("type", "none") } else buildJsonObject {
            put("type", "min_share_until_threshold")
            put("min_stake_share", JsonPrimitive(BigDecimal(form.minSharePct.trim().toInt()).movePointLeft(2)))
            put("stake_threshold", JsonPrimitive(TournamentForms.parseAmount(form.threshold)!!.setScale(2)))
        })
        put("p_odds_cap", JsonPrimitive(TournamentForms.parseAmount(form.oddsCap)!!))
        put("p_prizes", buildJsonArray {
            TournamentForms.cleanPrizes(form.prizes).forEach { (rank, title) -> add(buildJsonObject { put("final_rank", rank); put("title", title) }) }
        })
    }.toString()

    fun deleteBody(id: String): String = buildJsonObject { put("p_tournament_id", id) }.toString()
    fun leaveBody(id: String): String = deleteBody(id)

    private val fieldNames = mapOf(
        "dates" to "the dates", "competition_ids" to "the competitions", "starting_balance" to "the starting balance",
        "allowed_markets" to "the bet types", "staking_rule" to "the minimum stake rule", "odds_cap" to "the odds limit", "prizes" to "the prizes",
    )

    fun errorText(e: BetError?, action: Action): String = when (e?.code) {
        "RULES_LOCKED" -> {
            val f = TournamentForms.fieldOf(e)
            "Bets have been placed, so ${fieldNames[f] ?: "that rule"} can no longer change. Only the name and a later end date can."
        }
        "NOT_CREATOR" -> "Only the person who created the tournament can do that."
        "NOT_FOUND" -> "This tournament is no longer in your list. Pull down on Tournaments to refresh."
        "TOURNAMENT_CLOSED" -> "The tournament has closed, so it cannot be changed."
        "PENDING_BETS" -> if (action == Action.LEAVE) "You have an open bet in it. Leave after that bet is settled."
            else "A bet in it is still open. Try again once it is settled."
        "OTHERS_HAVE_BETS" -> "Other members have placed bets, so it cannot be deleted."
        "CREATOR_CANNOT_LEAVE" -> "You created it, so you cannot leave it. Delete it instead."
        "INVALID_REQUEST" -> TournamentForms.createErrorText(e).replace("was not created", "was not changed")
        "TERMS_REQUIRED" -> "Confirm your age and accept the terms first."
        "NOT_SIGNED_IN" -> "You are signed out. Sign in and try again."
        null -> "No connection. Nothing was changed."
        else -> if (serverNotUpdated(e)) SERVER_NOT_UPDATED else when (action) {
            Action.EDIT -> "Something went wrong. The tournament was not changed."
            Action.DELETE -> "Something went wrong. The tournament was not deleted."
            Action.LEAVE -> "Something went wrong. You are still in the tournament."
        }
    }

    const val SERVER_NOT_UPDATED = "The server has not been updated for this yet, so nothing was changed. The app's owner needs " +
        "to run the Deploy database step once."

    /** PostgREST answers 404 "Could not find the function ..." when a migration (here 0009) has not been deployed. */
    fun serverNotUpdated(e: BetError): Boolean =
        e.httpCode == 404 || e.code.startsWith("PGRST202") || e.code.startsWith("Could not find the function")

    /** The Tournaments header line when only server tournaments exist (the phone's own list is empty). */
    fun headerSubtitle(serverCount: Int): String = when (serverCount) {
        0 -> "Create one to start"
        1 -> "1 tournament with friends"
        else -> "$serverCount tournaments with friends"
    }
}
