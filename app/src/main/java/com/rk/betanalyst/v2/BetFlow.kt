package com.rk.betanalyst.v2

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.util.UUID

sealed interface PriceState {
    data object Idle : PriceState
    data object Loading : PriceState
    data class Ready(val price: ServerPrice) : PriceState
    data class Failed(val message: String, val canRetry: Boolean) : PriceState
}

/**
 * Process-wide state of placing and listing bets on server matches. All prices, limits and rules come from the server
 * (price_builder, place_bet, cancel_bet, join_tournament over PostgREST with the user's own token). The phone computes
 * no price and sends no model number.
 */
object BetFlow {
    data class State(
        val signedIn: Boolean = false,
        val tournaments: List<ServerTournament> = emptyList(),
        val tournamentsLoaded: Boolean = false,
        val selectedTournamentId: String? = null, // null = Practice
        val price: PriceState = PriceState.Idle,
        val placing: Boolean = false,
        val notice: String? = null,
        /** Set when place_bet answered ODDS_CHANGED: the odds the user had seen. The user must confirm again at the new price. */
        val reconfirmFrom: Double? = null,
        val receipt: String? = null,
        val requestId: String = UUID.randomUUID().toString(),
        val requestKey: String = "",
        val bets: List<ServerBetRow>? = null,
        val betsLoading: Boolean = false,
        val betsError: String? = null,
        val betsNotice: String? = null,
        /** Which slip ([priceKey]) the current price, or the call in flight, belongs to. A price for another slip is never shown or used. */
        val pricedKey: String = "",
        /** Bumped whenever the price is thrown away, so the Builder asks the server again (the screen keys its pricing effect on it). */
        val priceNonce: Int = 0,
    ) {
        val selected: ServerTournament? get() = tournaments.firstOrNull { it.id == selectedTournamentId }
        val isPractice: Boolean get() = selected == null
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private fun api(context: Context): SupabaseApi? {
        val store = SessionStore(context)
        return if (store.load() == null) null else SupabaseApi(store)
    }

    fun clear() { _state.value = State() }

    fun select(id: String?) {
        val cur = _state.value
        _state.value = cur.copy(selectedTournamentId = id, price = PriceState.Idle, notice = null, reconfirmFrom = null, priceNonce = cur.priceNonce + 1)
    }

    /** The identity of a slip for pricing: its legs and the tournament (null = Practice). */
    fun priceKey(legs: List<ServerLeg>, tournamentId: String?): String = legs.joinToString("|") { it.key } + "#" + (tournamentId ?: "practice")

    /** The server price for exactly this slip, or null while it is being priced (or was priced for another slip). */
    fun priceFor(st: State, legs: List<ServerLeg>): ServerPrice? =
        (st.price as? PriceState.Ready)?.price?.takeIf { st.pricedKey == priceKey(legs, st.selected?.id) }

    fun dismissNotice() { _state.value = _state.value.copy(notice = null) }
    fun dismissReceipt() { _state.value = _state.value.copy(receipt = null) }
    fun dismissReconfirm() { _state.value = _state.value.copy(reconfirmFrom = null) }
    fun dismissBetsNotice() { _state.value = _state.value.copy(betsNotice = null) }

    private fun ctx(legs: List<ServerLeg>, oldOdds: Double? = null) = ErrorContext(_state.value.selected, legs, oldOdds)

    // ---- tournaments the user is a member of (read under row-level security) ----

    suspend fun loadTournaments(context: Context) {
        val api = api(context)
        if (api == null) { _state.value = _state.value.copy(signedIn = false, tournaments = emptyList(), tournamentsLoaded = true); return }
        try {
            val b = try { BetParsers.balances(api.read("my_balances", listOf("select" to "tournament_id,balance"))) } catch (e: Exception) { emptyMap() }
            // list_my_tournaments gives the member count (contract 4.2a). If it fails for any reason, the plain read is used (no count).
            val fromRpc = try {
                val r = api.rpc("list_my_tournaments", "{}")
                if (r.code in 200..299) BetParsers.myTournaments(r.body, b) else null
            } catch (e: Exception) { null }
            val list = fromRpc ?: BetParsers.tournaments(api.read("tournaments", listOf(
                "select" to "id,creator_id,name,starts_at,ends_at,starting_balance,allowed_markets,staking_rule,min_stake_share,stake_threshold,odds_cap,status",
                "status" to "eq.open", "order" to "starts_at.asc",
            )), b)
            val cur = _state.value
            val sel = if (cur.selectedTournamentId != null && list.any { it.id == cur.selectedTournamentId }) cur.selectedTournamentId
                else if (!cur.tournamentsLoaded) list.firstOrNull()?.id else cur.selectedTournamentId?.takeIf { id -> list.any { it.id == id } }
            _state.value = cur.copy(signedIn = true, tournaments = list, tournamentsLoaded = true, selectedTournamentId = sel)
        } catch (e: Exception) {
            // No connection or a read problem: Practice still works if the price call works.
            _state.value = _state.value.copy(signedIn = true, tournamentsLoaded = true)
        }
    }

    /** Joins with an invite code. Returns null on success, else the plain-language reason. */
    suspend fun join(context: Context, code: String): String? {
        val api = api(context) ?: return "Sign in to join a tournament."
        val r = try { api.rpc("join_tournament", BetRequests.joinTournament(code)) } catch (e: IOException) {
            return "No connection. Try again when you are online."
        } catch (e: SupabaseException) { return BetErrors.text(BetError("NOT_SIGNED_IN", null), ctx(emptyList())) }
        if (r.code in 200..299) {
            val id = BetParsers.joinedTournamentId(r.body)
            loadTournaments(context)
            if (id != null) select(id)
            return null
        }
        val e = BetParsers.error(r.code, r.body) ?: return "Something went wrong. You did not join."
        return when (e.code) {
            "TOURNAMENT_CLOSED", "TOURNAMENT_ENDED" -> "This tournament has ended and cannot be joined."
            else -> BetErrors.text(e, ctx(emptyList()))
        }
    }

    // ---- live preview: the server's price ----

    private fun unavailable() = PriceState.Failed("Price unavailable. Check your connection and try again.", true)

    /**
     * Asks the server to price [legs] for the selected tournament (or Practice). Safe to call again at any time: an answer that
     * arrives for a slip that has since changed is dropped, and a cancelled call never leaves the screen stuck on "Pricing…".
     */
    suspend fun reprice(context: Context, legs: List<ServerLeg>) {
        val tid = _state.value.selected?.id
        val key = priceKey(legs, tid)
        if (legs.isEmpty()) { _state.value = _state.value.copy(price = PriceState.Idle, pricedKey = key); return }
        val api = api(context)
        if (api == null) { _state.value = _state.value.copy(price = PriceState.Failed("Sign in to place a bet.", false), pricedKey = key); return }
        _state.value = _state.value.copy(price = PriceState.Loading, pricedKey = key)
        fun current() = _state.value.pricedKey == key
        val r = try { api.rpc("price_builder", BetRequests.priceBuilder(legs, tid)) } catch (e: CancellationException) {
            // The screen asked again (new pick, other tournament) or closed: let the next call take over.
            if (current() && _state.value.price is PriceState.Loading) _state.value = _state.value.copy(price = PriceState.Idle)
            throw e
        } catch (e: IOException) {
            if (current()) _state.value = _state.value.copy(price = unavailable()); return
        } catch (e: SupabaseException) {
            if (current()) _state.value = _state.value.copy(price = PriceState.Failed("Sign in to place a bet.", false)); return
        }
        if (!current()) return
        if (r.code in 200..299) {
            val p = try { BetParsers.priceBuilder(r.body) } catch (e: Exception) { _state.value = _state.value.copy(price = unavailable()); return }
            _state.value = _state.value.copy(price = PriceState.Ready(p))
            return
        }
        val e = BetParsers.error(r.code, r.body)
        if (e == null) { _state.value = _state.value.copy(price = unavailable()); return }
        handleRefusal(e, legs, canRetry = false)
    }

    /** A refused call: a started match removes its pick (C7); every refusal shows its plain wording. */
    private fun handleRefusal(e: BetError, legs: List<ServerLeg>, canRetry: Boolean, oldOdds: Double? = null) {
        val text = BetErrors.text(e, ctx(legs, oldOdds))
        if (BetErrors.removesLeg(e)) legs.getOrNull((e.int("leg_no") ?: 0) - 1)?.let { ServerBetStore.remove(it.key) }
        _state.value = _state.value.copy(price = PriceState.Failed(text, canRetry), notice = if (BetErrors.removesLeg(e)) text else _state.value.notice, placing = false)
    }

    // ---- placing ----

    private fun slipKey(legs: List<ServerLeg>, tid: String?, stake: Double) = legs.joinToString("|") { it.key } + "#" + tid + "#" + stake

    /** Places the bet at the price the user is looking at. Idempotent on the request id; one tap can never place two bets. */
    suspend fun place(context: Context, legs: List<ServerLeg>, stake: Double) {
        val st = _state.value
        if (st.placing) return
        val price = priceFor(st, legs) ?: return
        val api = api(context) ?: run { _state.value = st.copy(notice = "Sign in to place a bet."); return }
        val tid = st.selected?.id
        val key = slipKey(legs, tid, stake)
        val requestId = if (st.requestKey == key) st.requestId else UUID.randomUUID().toString()
        _state.value = st.copy(placing = true, notice = null, requestId = requestId, requestKey = key)
        val body = BetRequests.placeBet(requestId, tid, legs, stake, price.odds)
        val r = try { api.rpc("place_bet", body) } catch (e: IOException) {
            // No reply: do not assume either result. Ask the server whether the bet exists before anything else.
            _state.value = _state.value.copy(notice = "Checking whether your bet was placed…")
            checkPlaced(context, api, requestId, legs)
            return
        } catch (e: SupabaseException) {
            _state.value = _state.value.copy(placing = false, notice = "Sign in to place a bet."); return
        }
        if (r.code in 200..299) {
            val res = try { BetParsers.place(r.body) } catch (e: Exception) {
                _state.value = _state.value.copy(notice = "Checking whether your bet was placed…")
                checkPlaced(context, api, requestId, legs); return
            }
            onPlaced(context, res, price.odds, stake)
            return
        }
        val e = BetParsers.error(r.code, r.body)
        if (e == null) {
            _state.value = _state.value.copy(placing = false, notice = "Something went wrong. Nothing was placed.")
            return
        }
        if (e.code == "ODDS_CHANGED") {
            val np = e.newPrice()
            _state.value = _state.value.copy(
                placing = false,
                reconfirmFrom = price.odds,
                price = if (np != null) PriceState.Ready(np.copy(limits = price.limits)) else PriceState.Idle,
                priceNonce = if (np != null) _state.value.priceNonce else _state.value.priceNonce + 1,
                notice = BetErrors.text(e, ctx(legs, price.odds)),
            )
            return
        }
        val text = BetErrors.text(e, ctx(legs, price.odds))
        if (BetErrors.removesLeg(e)) legs.getOrNull((e.int("leg_no") ?: 0) - 1)?.let { ServerBetStore.remove(it.key) }
        _state.value = _state.value.copy(placing = false, notice = text, reconfirmFrom = null, price = PriceState.Idle, priceNonce = _state.value.priceNonce + 1)
    }

    private suspend fun checkPlaced(context: Context, api: SupabaseApi, requestId: String, legs: List<ServerLeg>) {
        val found = try {
            val body = api.read("bets", listOf("select" to "id,status,stake,odds_at_placement,tournament_id", "client_request_id" to "eq.$requestId"))
            BetParsers.bets(body, "[]").firstOrNull()
        } catch (e: Exception) {
            _state.value = _state.value.copy(
                placing = false,
                notice = "We could not check. Look in My bets before you try again, so one tap never places two bets.",
            )
            return
        }
        if (found == null) {
            _state.value = _state.value.copy(placing = false, notice = "Your bet was not placed. Nothing was taken from your balance.")
        } else {
            onPlaced(context, PlaceResult(found.id, found.status, found.odds, found.stake, null, true), found.odds, found.stake ?: 0.0)
        }
    }

    private suspend fun onPlaced(context: Context, res: PlaceResult, shownOdds: Double, stake: Double) {
        val t = _state.value.selected
        val odds = BetErrors.odds(if (res.odds > 0) res.odds else shownOdds)
        val text = if (t != null)
            "Bet placed in ${t.name}. Odds $odds, stake ${BetErrors.num(res.stake ?: stake)}." + (res.balance?.let { " Balance now ${BetErrors.num(it)}." } ?: "")
        else "Practice bet saved. It uses no balance, settles by itself after the match, and is not counted in your record. Only you can see it unless you share it."
        ServerBetStore.clear()
        _state.value = _state.value.copy(
            placing = false, receipt = text, notice = null, reconfirmFrom = null, price = PriceState.Idle, priceNonce = _state.value.priceNonce + 1,
            requestId = UUID.randomUUID().toString(), requestKey = "", bets = null,
        )
        loadTournaments(context) // new balance, read from the server
    }

    // ---- My bets (server) ----

    suspend fun loadBets(context: Context) {
        val store = SessionStore(context)
        val session = store.load()
        if (session == null) { _state.value = _state.value.copy(signedIn = false, bets = null); return }
        val api = SupabaseApi(store)
        _state.value = _state.value.copy(betsLoading = true, betsError = null, signedIn = true)
        try {
            val bets = api.read("bets", listOf(
                "select" to "id,tournament_id,status,stake,odds_at_placement,payout,placed_at,cancelled_at",
                "user_id" to "eq.${session.userId}", "origin" to "eq.app", "order" to "placed_at.desc", "limit" to "50",
            ))
            val ids = BetParsers.bets(bets, "[]").map { it.id }
            val legs = if (ids.isEmpty()) "[]" else api.read("bet_legs", listOf(
                "select" to "bet_id,leg_no,fixture_label,kickoff_at_placement,market,selection,line,odds_at_placement,result",
                "bet_id" to "in.(${ids.joinToString(",")})", "order" to "leg_no.asc",
            ))
            _state.value = _state.value.copy(bets = BetParsers.bets(bets, legs), betsLoading = false)
        } catch (e: IOException) {
            _state.value = _state.value.copy(betsLoading = false, betsError = "No connection. Your server bets need internet.")
        } catch (e: Exception) {
            _state.value = _state.value.copy(betsLoading = false, betsError = "Could not read your bets.")
        }
    }

    /** cancel_bet. The server decides by its own clock; a bet that has locked answers BET_LOCKED. */
    suspend fun cancel(context: Context, bet: ServerBetRow) {
        val api = api(context) ?: return
        val r = try { api.rpc("cancel_bet", BetRequests.cancelBet(bet.id)) } catch (e: IOException) {
            _state.value = _state.value.copy(betsNotice = "Checking whether your bet was cancelled…")
            loadBets(context)
            val now = _state.value.bets?.firstOrNull { it.id == bet.id }
            _state.value = _state.value.copy(betsNotice = if (now?.status == "cancelled") "Bet cancelled." else "Your bet was not cancelled. It is still placed.")
            return
        } catch (e: SupabaseException) { return }
        if (r.code in 200..299) {
            val c = try { BetParsers.cancel(r.body) } catch (e: Exception) { null }
            val text = if (c?.refunded != null && c.balance != null)
                "Bet cancelled. ${BetErrors.num(c.refunded)} is back in your balance. Balance now ${BetErrors.num(c.balance)}."
            else "Bet cancelled."
            _state.value = _state.value.copy(betsNotice = text)
            loadBets(context); loadTournaments(context)
            return
        }
        val e = BetParsers.error(r.code, r.body)
        val text = if (e != null) BetErrors.text(e, ctx(emptyList())) else "Something went wrong. Your bet was not cancelled."
        _state.value = _state.value.copy(betsNotice = text)
        loadBets(context)
    }
}

/** Display rules of the My bets list, pure so they are tested. The server decides what is really allowed. */
object BetStatusText {
    /** Open (before the first kickoff), Locked, Won, Lost, Void, Cancelled. [nowMs] is the phone clock: display only. */
    fun pill(bet: ServerBetRow, nowMs: Long): String = when (bet.status) {
        "pending" -> if (canCancelNow(bet, nowMs)) "Open" else "Locked"
        "won" -> "Won"; "lost" -> "Lost"; "void" -> "Void"; "cancelled" -> "Cancelled"; "cashed_out" -> "Cashed out"
        else -> bet.status.replaceFirstChar { it.uppercase() }
    }

    /** Whether to show the Cancel button: pending and no leg has kicked off by the phone's clock. */
    fun canCancelNow(bet: ServerBetRow, nowMs: Long): Boolean {
        if (bet.status != "pending") return false
        val first = bet.earliestKickoff ?: return true
        val ms = try { java.time.OffsetDateTime.parse(first).toInstant().toEpochMilli() } catch (e: Exception) { return true }
        return nowMs < ms
    }
}
