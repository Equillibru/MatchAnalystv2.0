package com.rk.betanalyst.v2

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.io.IOException
import java.time.ZoneId
import java.util.UUID

/** Result of a call that shows its own plain-language failure. [field] names a form field when the server said so. */
sealed interface Res<out T> {
    data class Ok<T>(val value: T) : Res<T>
    data class Err(val message: String, val field: String? = null) : Res<Nothing>
}

private const val NO_CONNECTION = "No connection. Nothing was changed. Try again when you are online."
private const val SIGNED_OUT = "You are signed out. Sign in and try again."

/** One database-function call with the user's own token. Network and sign-in problems become plain text; errors keep their code. */
private sealed interface Raw {
    data class Body(val text: String) : Raw
    data class Fail(val error: BetError?, val text: String?) : Raw
}

private suspend fun callRpc(context: Context, name: String, body: String): Raw {
    val store = SessionStore(context)
    if (store.load() == null) return Raw.Fail(BetError("NOT_SIGNED_IN", null), SIGNED_OUT)
    val r = try { SupabaseApi(store).rpc(name, body) } catch (e: IOException) {
        return Raw.Fail(null, NO_CONNECTION)
    } catch (e: SupabaseException) {
        return Raw.Fail(BetError("NOT_SIGNED_IN", null), SIGNED_OUT)
    }
    if (r.code in 200..299) return Raw.Body(r.body)
    return Raw.Fail(BetParsers.error(r.code, r.body), null)
}

/**
 * Terms and age gate (A1, FLOWS 2.4). After sign-in the account must have confirmed age and accepted the current terms.
 * The screen is shown whenever the server record is missing or older than the server's version, and also when any call
 * answers TERMS_REQUIRED.
 *
 * What the gate does when it cannot decide (finding of 18 Nov, docs/v2/mobile/TERMS_FINDING.md):
 *  - the phone is offline or the request timed out: the gate stays quiet (the server enforces it anyway) and says why in [State.diagnostic];
 *  - the server answered but the answer is an error, or the settings row is missing, or the answer cannot be read: this used to be
 *    swallowed and the gate stayed quiet. Now the terms screen is shown with a plain line, because the person could not otherwise
 *    find out. Accepting calls accept_terms, which reports the real problem if there is one.
 */
object TermsGate {
    enum class Status { Unknown, Ok, Needed }
    data class State(
        val status: Status = Status.Unknown, val busy: Boolean = false, val message: String? = null, val outdated: Boolean = false,
        /** terms_accepted_at as the server stored it, when the account has accepted the current version. */
        val acceptedAt: String? = null,
        /** True when the server says this account has accepted the current version. */
        val accepted: Boolean = false,
        /** The check could not be completed although the server answered. */
        val unreadable: Boolean = false,
        /** One plain line saying what the last check read; shown in small print on the Terms screen. */
        val diagnostic: String? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    fun markNeeded() { _state.value = _state.value.copy(status = Status.Needed, accepted = false) }
    fun reset() { _state.value = State() }
    fun clearMessage() { _state.value = _state.value.copy(message = null) }

    suspend fun refresh(context: Context) {
        val store = SessionStore(context)
        val session = store.load()
        if (session == null) { _state.value = State(Status.Ok, diagnostic = "Terms check: not signed in."); return }
        try {
            val api = SupabaseApi(store)
            val ps = api.read("profile_settings", listOf("select" to "age_confirmed_at,terms_accepted_at,terms_version", "user_id" to "eq.${session.userId}"))
            val cfg = api.read("app_config", listOf("select" to "terms_version"))
            _state.value = TermsLogic.stateFor(ps, cfg)
        } catch (e: SupabaseException) {
            if (e.code == 401) {
                _state.value = _state.value.copy(diagnostic = TermsLogic.unreadableDiagnostic("your sign-in has expired; sign in again"))
            } else {
                // The server is reachable and refused or failed the read. Do not hide that.
                _state.value = State(Status.Needed, unreadable = true, message = TermsText.CHECK_FAILED,
                    diagnostic = TermsLogic.unreadableDiagnostic("the server answered ${e.code}"))
            }
        } catch (e: IOException) {
            // Offline or timed out: do not block the app. place_bet, join and create answer TERMS_REQUIRED if it matters.
            _state.value = _state.value.copy(diagnostic = TermsLogic.unreadableDiagnostic("the phone could not reach the server"))
        } catch (e: Exception) {
            _state.value = _state.value.copy(diagnostic = TermsLogic.unreadableDiagnostic("unexpected problem reading the answer"))
        }
    }

    /** Records age and terms. The app only ever sends `true` after the user ticked both boxes. */
    suspend fun accept(context: Context) {
        if (_state.value.busy) return
        _state.value = _state.value.copy(busy = true, message = null)
        when (val r = callRpc(context, "accept_terms", TermsLogic.acceptBody(V2Config.TERMS_VERSION))) {
            is Raw.Body -> {
                val at = TermsLogic.parseAcceptedAt(r.text)
                _state.value = State(Status.Ok, accepted = true, acceptedAt = at,
                    diagnostic = "Terms check: accepted ${TermsLogic.dateOf(at) ?: "just now"}, version ${V2Config.TERMS_VERSION}.")
            }
            is Raw.Fail -> _state.value = _state.value.copy(
                busy = false,
                outdated = _state.value.outdated || r.error?.code == "TERMS_VERSION_MISMATCH",
                message = r.text ?: TermsLogic.errorText(r.error),
            )
        }
    }
}

/** A deep link betanalyst://join/CODE waiting to open the Join screen. */
object JoinLink {
    private val _code = MutableStateFlow<String?>(null)
    val code: StateFlow<String?> = _code.asStateFlow()
    fun set(code: String?) { _code.value = code }
}

/**
 * Process-wide state of server tournaments: competitions for the form, creating, invite codes, join preview and the
 * creator's list of settled bets that can be voided. The phone sends the creator's choices only; it never changes a balance.
 */
object TournamentFlow {
    data class InviteState(val loaded: Boolean = false, val busy: Boolean = false, val invite: Invite? = null, val message: String? = null)
    data class CorrectState(val loading: Boolean = false, val bets: List<CorrectableBet>? = null, val message: String? = null)
    data class State(
        val competitions: List<Competition>? = null,
        val competitionsError: String? = null,
        val creating: Boolean = false,
        val invites: Map<String, InviteState> = emptyMap(),
        val corrections: Map<String, CorrectState> = emptyMap(),
        val requestId: String = UUID.randomUUID().toString(),
        val requestKey: String = "",
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    private val json = Json { ignoreUnknownKeys = true }

    fun clear() { _state.value = State() }

    // ---- competitions for the form (read under row-level security: the 22 seeded, active ones) ----

    suspend fun loadCompetitions(context: Context) {
        val store = SessionStore(context)
        if (store.load() == null) { _state.value = _state.value.copy(competitionsError = SIGNED_OUT); return }
        try {
            val body = SupabaseApi(store).read("competitions", listOf(
                "select" to "id,name,is_international,is_active", "is_active" to "eq.true", "order" to "name.asc",
            ))
            val list = json.parseToJsonElement(body).jsonArray.mapNotNull {
                val o = it as? JsonObject ?: return@mapNotNull null
                Competition(
                    id = (o["id"] as? JsonPrimitive)?.doubleOrNull?.toInt() ?: return@mapNotNull null,
                    name = (o["name"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null,
                    isInternational = (o["is_international"] as? JsonPrimitive)?.contentOrNull == "true",
                )
            }
            _state.value = _state.value.copy(competitions = list, competitionsError = if (list.isEmpty()) "The server has no competitions yet." else null)
        } catch (e: IOException) {
            _state.value = _state.value.copy(competitionsError = "No connection. The competitions could not be loaded.")
        } catch (e: Exception) {
            _state.value = _state.value.copy(competitionsError = "The competitions could not be loaded.")
        }
    }

    // ---- create (T1, T2). One request id per form content: a retry returns the original tournament (replayed). ----

    suspend fun create(context: Context, form: TournamentForm, zone: ZoneId): Res<CreatedTournament> {
        if (_state.value.creating) return Res.Err("Creating the tournament. Wait a moment.")
        val problems = TournamentForms.validate(form, java.time.LocalDate.now(zone))
        if (problems.isNotEmpty()) return Res.Err(problems.first().message, problems.first().field)
        val st = _state.value
        val key = TournamentForms.createBody(form, "", zone)
        val requestId = if (st.requestKey == key) st.requestId else UUID.randomUUID().toString()
        _state.value = st.copy(creating = true, requestId = requestId, requestKey = key)
        val body = TournamentForms.createBody(form, requestId, zone)
        val out: Res<CreatedTournament> = when (val r = callRpc(context, "create_tournament", body)) {
            is Raw.Body -> InviteApi.parseCreated(r.text)?.let { Res.Ok(it) } ?: Res.Err("Something went wrong. Check My tournaments before you try again.")
            is Raw.Fail -> Res.Err(r.text ?: TournamentForms.createErrorText(r.error), TournamentForms.errorField(r.error))
        }
        _state.value = _state.value.copy(creating = false)
        if (out is Res.Ok) {
            // New id for the next tournament; the created one becomes the one the builder uses.
            _state.value = _state.value.copy(requestId = UUID.randomUUID().toString(), requestKey = "")
            BetFlow.loadTournaments(context)
            BetFlow.select(out.value.id)
        }
        return out
    }

    // ---- 0009: edit, delete, leave ----

    /** Saves an edit. Ok = the server took it and the list has been reloaded. */
    suspend fun update(context: Context, t: ServerTournament, form: TournamentForm, original: TournamentForm, zone: ZoneId): Res<Unit> {
        val problems = TournamentManage.validate(form, original, java.time.LocalDate.now(zone))
        if (problems.isNotEmpty()) return Res.Err(problems.first().message, problems.first().field)
        val out: Res<Unit> = when (val r = callRpc(context, "update_tournament", TournamentManage.updateBody(t, form, original, zone))) {
            is Raw.Body -> Res.Ok(Unit)
            is Raw.Fail -> Res.Err(r.text ?: TournamentManage.errorText(r.error, TournamentManage.Action.EDIT),
                r.error?.takeIf { it.code == "INVALID_REQUEST" || it.code == "RULES_LOCKED" }?.let { TournamentForms.fieldOf(it) })
        }
        if (out is Res.Ok) BetFlow.loadTournaments(context)
        return out
    }

    /** Deletes (creator) or leaves (member). Ok = done and the list has been reloaded; Err carries the plain reason. */
    suspend fun remove(context: Context, t: ServerTournament, action: TournamentManage.Action): Res<Unit> {
        val (fn, body) = when (action) {
            TournamentManage.Action.LEAVE -> "leave_tournament" to TournamentManage.leaveBody(t.id)
            else -> "delete_tournament" to TournamentManage.deleteBody(t.id)
        }
        val out: Res<Unit> = when (val r = callRpc(context, fn, body)) {
            is Raw.Body -> Res.Ok(Unit)
            is Raw.Fail -> Res.Err(r.text ?: TournamentManage.errorText(r.error, action))
        }
        if (out is Res.Ok) {
            if (BetFlow.state.value.selectedTournamentId == t.id) BetFlow.select(null)
            BetFlow.loadTournaments(context)
        }
        return out
    }

    // ---- invites (create_invite, get_invite, revoke_invite) ----

    private fun setInvite(tid: String, f: (InviteState) -> InviteState) {
        val cur = _state.value
        _state.value = cur.copy(invites = cur.invites + (tid to f(cur.invites[tid] ?: InviteState())))
    }

    suspend fun loadInvite(context: Context, tid: String) {
        setInvite(tid) { it.copy(busy = true, message = null) }
        when (val r = callRpc(context, "get_invite", InviteApi.getBody(tid))) {
            is Raw.Body -> setInvite(tid) { InviteState(loaded = true, invite = InviteApi.parseInvite(r.text)) }
            is Raw.Fail -> setInvite(tid) { it.copy(busy = false, loaded = true, message = r.text ?: InviteApi.errorText(r.error)) }
        }
    }

    /** [revokeOthers] true is "New code": every other active code stops working for people who have not joined. */
    suspend fun createInvite(context: Context, tid: String, revokeOthers: Boolean) {
        setInvite(tid) { it.copy(busy = true, message = null) }
        when (val r = callRpc(context, "create_invite", InviteApi.createBody(tid, revokeOthers))) {
            is Raw.Body -> {
                val inv = InviteApi.parseInvite(r.text)
                setInvite(tid) { InviteState(loaded = true, invite = inv, message = if (inv == null) "Something went wrong. No code was made." else null) }
            }
            is Raw.Fail -> setInvite(tid) { it.copy(busy = false, message = r.text ?: InviteApi.errorText(r.error)) }
        }
    }

    suspend fun revokeInvite(context: Context, tid: String, invite: Invite) {
        setInvite(tid) { it.copy(busy = true, message = null) }
        when (val r = callRpc(context, "revoke_invite", InviteApi.revokeBody(invite.id))) {
            is Raw.Body -> setInvite(tid) { InviteState(loaded = true, invite = null, message = "That code no longer works. People who already joined stay in.") }
            is Raw.Fail -> setInvite(tid) { it.copy(busy = false, message = r.text ?: InviteApi.errorText(r.error)) }
        }
    }

    // ---- join: preview first, then join_tournament ----

    suspend fun preview(context: Context, code: String): Res<InvitePreview> {
        val clean = InviteApi.normalizeCode(code)
        if (clean.length < 4) return Res.Err("Enter the invite code you were given.")
        return when (val r = callRpc(context, "preview_invite", InviteApi.codeBody(clean))) {
            is Raw.Body -> InviteApi.parsePreview(r.text)?.let { Res.Ok(it) } ?: Res.Err("Something went wrong. Try again.")
            is Raw.Fail -> Res.Err(r.text ?: InviteApi.errorText(r.error))
        }
    }

    /** Joins; BetFlow.join reloads the tournaments and selects the new one. Null = joined. */
    suspend fun join(context: Context, code: String): String? = BetFlow.join(context, InviteApi.normalizeCode(code))

    // ---- creator: settled bets that can be voided (T7), and the void itself ----

    private fun setCorrect(tid: String, f: (CorrectState) -> CorrectState) {
        val cur = _state.value
        _state.value = cur.copy(corrections = cur.corrections + (tid to f(cur.corrections[tid] ?: CorrectState())))
    }

    /** get_visible_bets (the S2 safe path), narrowed to won and lost bets shown in full, then names and legs for them. */
    suspend fun loadCorrectable(context: Context, tid: String) {
        setCorrect(tid) { it.copy(loading = true, message = null) }
        val bets = when (val r = callRpc(context, "get_visible_bets", CorrectionApi.visibleBetsBody(tid))) {
            is Raw.Body -> CorrectionApi.parseCorrectable(r.text)
            is Raw.Fail -> { setCorrect(tid) { it.copy(loading = false, message = r.text ?: "The bets could not be loaded.") }; return }
        }
        if (bets.isEmpty()) { setCorrect(tid) { CorrectState(bets = emptyList()) }; return }
        val store = SessionStore(context)
        val api = SupabaseApi(store)
        val profilesBody = try {
            api.read("profiles", listOf("select" to "id,display_name,avatar_id", "id" to "in.(${bets.map { it.userId }.distinct().joinToString(",")})"))
        } catch (e: Exception) { "[]" }
        val names = CorrectionApi.parseNames(profilesBody)
        val avatars = CorrectionApi.parseAvatars(profilesBody)
        val legsBody = try {
            api.read("bet_legs", listOf(
                "select" to "bet_id,leg_no,fixture_label,kickoff_at_placement,market,selection,line,odds_at_placement,result",
                "bet_id" to "in.(${bets.joinToString(",") { it.betId }})", "order" to "leg_no.asc",
            ))
        } catch (e: Exception) { "[]" }
        val legs = legsByBet(legsBody)
        setCorrect(tid) {
            CorrectState(bets = bets.map { b -> b.copy(name = names[b.userId], avatarId = avatars[b.userId], legs = legs[b.betId] ?: emptyList()) })
        }
    }

    private fun legsByBet(body: String): Map<String, List<ServerBetLeg>> {
        val arr = try { json.parseToJsonElement(body).jsonArray } catch (e: Exception) { JsonArray(emptyList()) }
        val ids = arr.mapNotNull { ((it as? JsonObject)?.get("bet_id") as? JsonPrimitive)?.contentOrNull }.distinct()
        // BetParsers.bets joins legs to bet rows by id; reuse it with one synthetic row per bet.
        val rows = "[" + ids.joinToString(",") { "{\"id\":\"$it\"}" } + "]"
        return BetParsers.bets(rows, body).associate { it.id to it.legs }
    }

    /** Voids one settled bet. The server decides; the phone only shows what came back and then reloads. */
    suspend fun voidBet(context: Context, tid: String, bet: CorrectableBet, reason: String): Res<CorrectionResult> {
        CorrectionApi.reasonProblem(reason)?.let { return Res.Err(it) }
        val out: Res<CorrectionResult> = when (val r = callRpc(context, "correct_bet", CorrectionApi.voidBody(bet.betId, reason))) {
            is Raw.Body -> CorrectionApi.parseResult(r.text)?.let { Res.Ok(it) } ?: Res.Err("Something went wrong. Reload the list to see whether the bet was voided.")
            is Raw.Fail -> Res.Err(r.text ?: CorrectionApi.errorText(r.error))
        }
        if (out is Res.Ok) { loadCorrectable(context, tid); BetFlow.loadTournaments(context) }
        return out
    }
}
