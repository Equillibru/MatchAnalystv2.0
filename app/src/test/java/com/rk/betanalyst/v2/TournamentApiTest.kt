package com.rk.betanalyst.v2

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

private val TODAY: LocalDate = LocalDate.of(2026, 11, 17)
private val UTC: ZoneId = ZoneId.of("UTC")

private fun form(f: TournamentForm.() -> TournamentForm = { this }) =
    TournamentForm(name = "Winter Cup", startDate = TODAY, endDate = TODAY.plusDays(30), competitionIds = setOf(3, 7)).f()

private fun err(code: String, details: String? = null) = BetError(code, details?.let { Json.parseToJsonElement(it).jsonObject })

class TermsGateTest {
    private val cfg1 = """[{"terms_version":"1"}]"""
    private val acceptedRow = """[{"age_confirmed_at":"2026-11-17T10:00:00.123456+00:00","terms_accepted_at":"2026-11-17T10:00:00.123456+00:00","terms_version":"1"}]"""

    @Test fun evaluateKeepsTheDetailsForTheAcceptedOnLine() {
        val r = TermsLogic.evaluate(acceptedRow, cfg1)!!
        assertFalse(r.needed); assertEquals("1", r.acceptedVersion); assertEquals("1", r.serverVersion)
        assertEquals("17 Nov 2026", TermsLogic.dateOf(r.acceptedAt))
        assertEquals("Accepted on 17 Nov 2026", TermsLogic.statusLine(r.acceptedAt, true))
        assertEquals("Not accepted yet", TermsLogic.statusLine(null, false))
        assertEquals("Accepted on an earlier date", TermsLogic.statusLine("garbage", true))
        assertNull(TermsLogic.dateOf(null)); assertNull(TermsLogic.dateOf("garbage"))
    }

    @Test fun evaluateSaysNeededForAnOlderVersionAndTheDiagnosticNamesWhy() {
        val old = """[{"age_confirmed_at":"2026-11-16T10:00:00+00:00","terms_accepted_at":"2026-11-16T10:00:00+00:00","terms_version":"0"}]"""
        val r = TermsLogic.evaluate(old, cfg1)!!
        assertTrue(r.needed)
        val d = TermsLogic.diagnostic(r)
        assertTrue(d, d.contains("not accepted") && d.contains("accepted version 0") && d.contains("server version 1"))
        assertTrue(TermsLogic.diagnostic(TermsLogic.evaluate(acceptedRow, cfg1)!!).contains("accepted 17 Nov 2026"))
        val none = TermsLogic.evaluate("""[{"age_confirmed_at":null,"terms_accepted_at":null,"terms_version":null}]""", cfg1)!!
        assertTrue(TermsLogic.diagnostic(none).contains("age not confirmed") && TermsLogic.diagnostic(none).contains("accepted version none"))
    }

    @Test fun anUnreadableAnswerIsNullWithAReasonInsteadOfSilentlyPassing() {
        // These three used to leave the gate quiet. The caller now shows the terms screen with the reason.
        assertNull(TermsLogic.evaluate("[]", cfg1)); assertEquals("the server returned no settings row for this account", TermsLogic.unreadableReason("[]", cfg1))
        assertNull(TermsLogic.evaluate(acceptedRow, "[]")); assertEquals("the server returned no app settings row", TermsLogic.unreadableReason(acceptedRow, "[]"))
        assertNull(TermsLogic.evaluate("not json", cfg1)); assertEquals("the server answer could not be read", TermsLogic.unreadableReason("not json", cfg1))
        assertNull(TermsLogic.evaluate(acceptedRow, """[{"other":1}]"""))
        assertTrue(TermsLogic.unreadableDiagnostic("x").startsWith("Terms check could not finish"))
    }

    @Test fun acceptAnswerCarriesTheTimestamp() {
        assertEquals("2026-11-18T09:00:00+00:00", TermsLogic.parseAcceptedAt("""{"age_confirmed_at":"a","terms_accepted_at":"2026-11-18T09:00:00+00:00","terms_version":"1"}"""))
        assertNull(TermsLogic.parseAcceptedAt("nope")); assertNull(TermsLogic.parseAcceptedAt("""{"terms_accepted_at":null}"""))
    }

    @Test fun theAppNameIsMatchAnalystInTheTermsAndShareText() {
        assertTrue(TermsText.STATEMENT.startsWith("Match Analyst"))
        assertTrue(TermsText.UNDER_18.startsWith("Match Analyst"))
        assertEquals("Terms and disclaimer", TermsText.MENU_TITLE)
    }

    @Test fun neededWhenAnythingIsMissingOrOld() {
        assertTrue(TermsLogic.needed(null, null, null, "1"))
        assertTrue(TermsLogic.needed("2026-11-17T10:00:00Z", null, "1", "1"))
        assertTrue(TermsLogic.needed(null, "2026-11-17T10:00:00Z", "1", "1"))
        assertTrue(TermsLogic.needed("2026-11-17T10:00:00Z", "2026-11-17T10:00:00Z", "1", "2")) // terms changed later
        assertFalse(TermsLogic.needed("2026-11-17T10:00:00Z", "2026-11-17T10:00:00Z", "1", "1"))
    }

    @Test fun readsTheTwoRowsAsTheServerSendsThem() {
        val cfg = """[{"terms_version":"1"}]"""
        assertEquals(true, TermsLogic.parseNeeded("""[{"age_confirmed_at":null,"terms_accepted_at":null,"terms_version":null}]""", cfg))
        assertEquals(false, TermsLogic.parseNeeded("""[{"age_confirmed_at":"2026-11-17T10:00:00+00:00","terms_accepted_at":"2026-11-17T10:00:00+00:00","terms_version":"1"}]""", cfg))
        assertNull(TermsLogic.parseNeeded("[]", cfg)) // no row: the gate stays quiet, the server still enforces
        assertNull(TermsLogic.parseNeeded("not json", cfg))
        assertEquals("1", TermsLogic.serverVersion(cfg))
    }

    @Test fun serverVersionAheadOfTheAppMeansUpdate() {
        assertFalse(TermsLogic.outdated(V2Config.TERMS_VERSION))
        assertTrue(TermsLogic.outdated("99"))
        assertFalse(TermsLogic.outdated(null))
    }

    @Test fun acceptBodyIsExactlyTheContract() {
        val o = Json.parseToJsonElement(TermsLogic.acceptBody("1")).jsonObject
        assertEquals(setOf("p_age_confirmed", "p_terms_version"), o.keys)
        assertEquals("true", o["p_age_confirmed"]!!.jsonPrimitive.content)
        assertEquals("1", o["p_terms_version"]!!.jsonPrimitive.content)
    }

    @Test fun realErrorShapeBecomesPlainWords() {
        // PostgREST answers {"code": <sqlstate>, "message": "<OUR CODE>", "details": "<json text>", "hint": null}
        val e = BetParsers.error(409, """{"code":"P0001","details":"{\"current_version\":\"2\"}","hint":null,"message":"TERMS_VERSION_MISMATCH"}""")!!
        assertEquals("TERMS_VERSION_MISMATCH", e.code)
        assertEquals("The terms have changed since this version of the app was made. Update the app to continue.", TermsLogic.errorText(e))
        listOf("AGE_NOT_CONFIRMED", "TERMS_VERSION_MISMATCH", "NOT_FOUND", "NOT_SIGNED_IN", "SOMETHING_NEW").forEach {
            val t = TermsLogic.errorText(err(it))
            assertFalse(it, t.contains("{") || t.contains("_") || t.contains("code"))
        }
        assertTrue(TermsLogic.errorText(null).startsWith("Something went wrong"))
        val termsRequired = BetParsers.error(403, """{"code":"42501","details":"{}","hint":null,"message":"TERMS_REQUIRED"}""")!!
        assertEquals("TERMS_REQUIRED", termsRequired.code)
        assertEquals("Confirm your age and accept the terms first.", BetErrors.text(termsRequired, ErrorContext(null, emptyList())))
    }
}

class CreateTournamentTest {
    @Test fun aCompleteFormHasNoProblems() {
        assertTrue(TournamentForms.validate(form(), TODAY).isEmpty())
    }

    @Test fun eachFieldIsChecked() {
        fun fields(f: TournamentForm) = TournamentForms.validate(f, TODAY).map { it.field }
        assertEquals(listOf("name"), fields(form { copy(name = "ab") }))
        assertEquals(listOf("name"), fields(form { copy(name = "x".repeat(41)) }))
        assertEquals(emptyList<String>(), fields(form { copy(name = "  abc  ") })) // trimmed
        assertEquals(listOf("dates"), fields(form { copy(startDate = TODAY.minusDays(1)) }))
        assertEquals(listOf("dates"), fields(form { copy(endDate = TODAY.minusDays(1)) }))
        assertEquals(listOf("dates"), fields(form { copy(endDate = TODAY.plusDays(366)) }))
        assertEquals(emptyList<String>(), fields(form { copy(endDate = TODAY.plusDays(365)) }))
        assertEquals(emptyList<String>(), fields(form { copy(endDate = TODAY) })) // one-day tournament
        assertEquals(listOf("competition_ids"), fields(form { copy(competitionIds = emptySet()) }))
        assertEquals(listOf("starting_balance"), fields(form { copy(startingBalance = "0") }))
        assertEquals(listOf("starting_balance"), fields(form { copy(startingBalance = "10.005") }))
        assertEquals(listOf("starting_balance"), fields(form { copy(startingBalance = "1000001") }))
        assertEquals(listOf("starting_balance"), fields(form { copy(startingBalance = "abc") }))
        assertEquals(emptyList<String>(), fields(form { copy(startingBalance = "100,50") }))
        assertEquals(listOf("allowed_markets"), fields(form { copy(markets = emptySet()) }))
        assertEquals(listOf("odds_cap"), fields(form { copy(oddsCap = "1.5") }))
        assertEquals(listOf("odds_cap"), fields(form { copy(oddsCap = "501") }))
        assertEquals(emptyList<String>(), fields(form { copy(oddsCap = "2") }))
    }

    @Test fun stakingRuleNeedsShareAndThreshold() {
        fun fields(f: TournamentForm) = TournamentForms.validate(f, TODAY).map { it.field }
        assertEquals(emptyList<String>(), fields(form { copy(staking = true, minSharePct = "50", threshold = "200") }))
        assertEquals(listOf("staking_rule"), fields(form { copy(staking = true, minSharePct = "0", threshold = "200") }))
        assertEquals(listOf("staking_rule"), fields(form { copy(staking = true, minSharePct = "101", threshold = "200") }))
        assertEquals(listOf("staking_rule"), fields(form { copy(staking = true, minSharePct = "50", threshold = "") }))
        assertEquals(emptyList<String>(), fields(form { copy(staking = false, minSharePct = "", threshold = "") })) // ignored when off
    }

    @Test fun tenPrizesAreTheAppLimitEvenThoughTheServerAllowsTwenty() {
        fun fields(f: TournamentForm) = TournamentForms.validate(f, TODAY).map { it.field }
        assertEquals(emptyList<String>(), fields(form { copy(prizes = List(10) { "Title $it" }) }))
        assertEquals(listOf("prizes"), fields(form { copy(prizes = List(11) { "Title $it" }) }))
        assertEquals(listOf("prizes"), fields(form { copy(prizes = listOf("x".repeat(41))) }))
        assertEquals(emptyList<String>(), fields(form { copy(prizes = listOf("x".repeat(40))) }))
        assertEquals(10, TournamentLimits.PRIZES_MAX)
    }

    @Test fun prizeRowsKeepTheirRankAndSkipBlanks() {
        assertEquals(listOf(1 to "Golden Boot", 3 to "Wooden Spoon"), TournamentForms.cleanPrizes(listOf(" Golden Boot ", "  ", "Wooden Spoon")))
        assertTrue(TournamentForms.cleanPrizes(listOf("")).isEmpty())
    }

    @Test fun bodyIsExactlyTheContractWithPlainNumbers() {
        val f = form { copy(name = " Winter Cup ", competitionIds = setOf(7, 3), startingBalance = "100", oddsCap = "500", prizes = listOf("Golden Boot", "", "Spoon")) }
        val body = TournamentForms.createBody(f, "11111111-1111-1111-1111-111111111111", UTC)
        val o = Json.parseToJsonElement(body).jsonObject
        assertEquals(
            setOf("p_client_request_id", "p_name", "p_starts_at", "p_ends_at", "p_competition_ids", "p_starting_balance", "p_allowed_markets", "p_staking_rule", "p_odds_cap", "p_prizes"),
            o.keys,
        )
        assertEquals("11111111-1111-1111-1111-111111111111", o["p_client_request_id"]!!.jsonPrimitive.content)
        assertEquals("Winter Cup", o["p_name"]!!.jsonPrimitive.content)
        assertEquals("2026-11-17T00:00:00Z", o["p_starts_at"]!!.jsonPrimitive.content)
        assertEquals("2026-12-17T23:59:00Z", o["p_ends_at"]!!.jsonPrimitive.content)
        assertEquals(listOf("3", "7"), o["p_competition_ids"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals("100.00", o["p_starting_balance"]!!.jsonPrimitive.content)
        assertEquals("500", o["p_odds_cap"]!!.jsonPrimitive.content) // not 5E+2
        assertEquals(listOf("match_result", "double_chance", "total_goals", "btts"), o["p_allowed_markets"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals("none", o["p_staking_rule"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        val prizes = o["p_prizes"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("1", "3"), prizes.map { it["final_rank"]!!.jsonPrimitive.content })
        assertEquals(listOf("Golden Boot", "Spoon"), prizes.map { it["title"]!!.jsonPrimitive.content })
    }

    @Test fun stakingRuleIsSentAsAFractionAndAThreshold() {
        val f = form { copy(staking = true, minSharePct = "25", threshold = "2000") }
        val rule = Json.parseToJsonElement(TournamentForms.createBody(f, "r", UTC)).jsonObject["p_staking_rule"]!!.jsonObject
        assertEquals("min_share_until_threshold", rule["type"]!!.jsonPrimitive.content)
        assertEquals(0.25, rule["min_stake_share"]!!.jsonPrimitive.content.toDouble(), 1e-9)
        assertEquals("2000.00", rule["stake_threshold"]!!.jsonPrimitive.content)
        val full = Json.parseToJsonElement(TournamentForms.createBody(form { copy(staking = true, minSharePct = "100", threshold = "1") }, "r", UTC)).jsonObject["p_staking_rule"]!!.jsonObject
        assertEquals(1.0, full["min_stake_share"]!!.jsonPrimitive.content.toDouble(), 1e-9)
    }

    @Test fun onlyChosenMarketsAreSentInAFixedOrder() {
        val f = form { copy(markets = setOf("btts", "match_result")) }
        val m = Json.parseToJsonElement(TournamentForms.createBody(f, "r", UTC)).jsonObject["p_allowed_markets"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf("match_result", "btts"), m)
        // saves and offsides are not offered in the pilot
        assertFalse(TOURNAMENT_MARKETS.any { it.first == "goalkeeper_saves" || it.first == "offsides" })
    }

    @Test fun theSameFormGivesTheSameBodyApartFromTheRequestId() {
        val a = TournamentForms.createBody(form(), "id-1", UTC)
        val b = TournamentForms.createBody(form(), "id-1", UTC)
        assertEquals(a, b) // a retry with the same id repeats the same request, which the server answers with the original
        assertTrue(TournamentForms.createBody(form { copy(name = "Other") }, "", UTC) != TournamentForms.createBody(form(), "", UTC))
    }

    @Test fun nothingButTheCreatorsChoicesLeavesThePhone() {
        // No model number, probability or odds from the phone: only the ten parameters of the contract (see bodyIsExactlyTheContract).
        val body = TournamentForms.createBody(form(), "r", UTC).lowercase()
        assertFalse(body.contains("probab") || body.contains("my_model") || body.contains("mymodel"))
    }

    @Test fun serverErrorsNameTheFieldAndStayInPlainWords() {
        val e = BetParsers.error(400, """{"code":"22023","details":"{\"field\":\"dates\"}","hint":null,"message":"INVALID_REQUEST"}""")!!
        assertEquals("dates", TournamentForms.errorField(e))
        assertTrue(TournamentForms.createErrorText(e).startsWith("The dates are not accepted"))
        val many = BetParsers.error(409, """{"code":"23001","details":"{\"max_open\":5}","hint":null,"message":"TOO_MANY_TOURNAMENTS"}""")!!
        assertTrue(TournamentForms.createErrorText(many).startsWith("You already have 5 open tournaments"))
        assertNull(TournamentForms.errorField(many))
        listOf("INVALID_REQUEST", "TOO_MANY_TOURNAMENTS", "TERMS_REQUIRED", "NOT_SIGNED_IN", "WHATEVER", "INTERNAL").forEach {
            val t = TournamentForms.createErrorText(err(it))
            assertFalse(it, t.contains("{") || Regex("[A-Z]{3,}_[A-Z]+").containsMatchIn(t))
        }
    }

    @Test fun createdTournamentIsReadFlatOrWrapped() {
        val flat = InviteApi.parseCreated("""{"id":"t-1","name":"Winter Cup","status":"open","replayed":false}""")!!
        assertEquals("t-1", flat.id); assertFalse(flat.replayed)
        val replay = InviteApi.parseCreated("""{"id":"t-1","name":"Winter Cup","replayed":true}""")!!
        assertTrue(replay.replayed)
        val wrapped = InviteApi.parseCreated("""{"tournament":{"id":"t-2","name":"X"},"server_time":"2026-11-17T10:00:00Z"}""")!!
        assertEquals("t-2", wrapped.id)
        assertNull(InviteApi.parseCreated("[]"))
    }
}

class InviteTest {
    private val inv = """{"invite":{"id":"i-1","code":"K7QW3MPA","link":"betanalyst://join/K7QW3MPA","expires_at":null,"max_uses":null,"use_count":0,"created_at":"2026-11-17T10:00:00Z"},"server_time":"2026-11-17T10:00:00Z"}"""

    @Test fun readsTheInviteTheServerSends() {
        val i = InviteApi.parseInvite(inv)!!
        assertEquals("K7QW3MPA", i.code); assertEquals("i-1", i.id); assertEquals(0, i.useCount)
        assertEquals("betanalyst://join/K7QW3MPA", i.link)
        assertNull(InviteApi.parseInvite("""{"invite":null}""")) // no usable code
        assertNull(InviteApi.parseInvite("garbage"))
    }

    @Test fun bodiesAreExactlyTheContract() {
        assertEquals(setOf("p_tournament_id", "p_revoke_others"), Json.parseToJsonElement(InviteApi.createBody("t", true)).jsonObject.keys)
        assertEquals("true", Json.parseToJsonElement(InviteApi.createBody("t", true)).jsonObject["p_revoke_others"]!!.jsonPrimitive.content)
        assertEquals(setOf("p_tournament_id"), Json.parseToJsonElement(InviteApi.getBody("t")).jsonObject.keys)
        assertEquals(setOf("p_invite_id"), Json.parseToJsonElement(InviteApi.revokeBody("i")).jsonObject.keys)
        assertEquals("K7QW3MPA", Json.parseToJsonElement(InviteApi.codeBody(" k7qw 3mpa ")).jsonObject["p_code"]!!.jsonPrimitive.content)
    }

    @Test fun codesIgnoreCaseAndSpaces() {
        assertEquals("K7QW3MPA", InviteApi.normalizeCode(" k7qw 3mpa\n"))
    }

    @Test fun onlyOurLinkOpensTheJoinScreen() {
        assertEquals("K7QW3MPA", InviteApi.codeFromLink("betanalyst://join/K7QW3MPA"))
        assertEquals("K7QW3MPA", InviteApi.codeFromLink("betanalyst://join/k7qw3mpa/"))
        assertNull(InviteApi.codeFromLink("https://evil.example/join/K7QW3MPA"))
        assertNull(InviteApi.codeFromLink("betanalyst://other/K7QW3MPA"))
        assertNull(InviteApi.codeFromLink("betanalyst://join/K7QW3MPA?x=1"))
        assertNull(InviteApi.codeFromLink("betanalyst://join/ab"))
        assertNull(InviteApi.codeFromLink(null))
    }

    @Test fun shareTextFollowsCopyC13() {
        val i = InviteApi.parseInvite(inv)!!
        assertEquals(
            "Join my Match Analyst tournament \"Winter Cup\". Code: K7QW3MPA. betanalyst://join/K7QW3MPA\nVirtual money only, adults only.",
            InviteApi.shareText("Winter Cup", i),
        )
    }

    private val preview = """{"tournament_id":"t-1","already_member":false,"tournament":{"name":"Winter Cup","starts_at":"2026-11-17T00:00:00+00:00","ends_at":"2026-12-17T23:59:00+00:00","status":"open","starting_balance":1000.00,"allowed_markets":["match_result","btts"],"competitions":[{"id":3,"name":"Premier League"},{"id":7,"name":"La Liga"}],"staking_rule":{"type":"min_share_until_threshold","min_stake_share":0.5,"stake_threshold":2000.00},"odds_cap":500,"prizes":[{"final_rank":2,"title":"Spoon"},{"final_rank":1,"title":"Golden Boot"}],"member_count":3},"creator_display_name":"Mara","creator_avatar_id":4,"server_time":"2026-11-17T10:00:00Z"}"""

    @Test fun readsThePreviewAndWritesTheRulesInSentences() {
        val p = InviteApi.parsePreview(preview)!!
        assertEquals("t-1", p.tournamentId); assertEquals("Mara", p.creatorName); assertEquals(3, p.memberCount)
        assertEquals(50, p.minSharePct); assertEquals(2000.0, p.stakeThreshold!!, 1e-9)
        assertEquals(listOf(1, 2), p.prizes.map { it.rank })
        val s = TournamentSentences.fromPreview(p, UTC)
        assertEquals("Runs from 17 Nov 2026 to 17 Dec 2026.", s[0])
        assertEquals("Covers 2 competitions: Premier League, La Liga.", s[1])
        assertEquals("Everyone starts with 1,000 of virtual money.", s[2])
        assertEquals("Allowed markets: match result, both teams to score.", s[3])
        assertEquals("Stake at least 50% of your balance on every bet until your balance is above €2,000.", s[4])
        assertEquals("One bet can pay at most 500 times its stake.", s[5])
        assertEquals("Prizes: 1st — Golden Boot; 2nd — Spoon. Prizes are virtual and have no value.", s[6])
    }

    @Test fun noStakingRuleNoPrizeSentences() {
        val s = TournamentSentences.fromForm(form(), mapOf(3 to "A", 7 to "B"), UTC)
        assertTrue(s.contains("Members choose any stake up to their balance."))
        assertTrue(s.contains("No prizes are set."))
        assertTrue(s.contains("Everyone starts with 100 of virtual money."))
    }

    @Test fun manyCompetitionsAreCounted() {
        val names = (1..22).associateWith { "Comp $it" }
        val s = TournamentSentences.fromForm(form { copy(competitionIds = names.keys) }, names, UTC)
        assertTrue(s.contains("Covers 22 competitions."))
    }

    @Test fun ordinals() {
        assertEquals(listOf("1st", "2nd", "3rd", "4th", "11th", "12th", "13th", "21st", "22nd"), listOf(1, 2, 3, 4, 11, 12, 13, 21, 22).map { TournamentSentences.ordinal(it) })
    }

    @Test fun everyInviteFailureOfAnUnknownCodeIsOneNeutralMessage() {
        val neutral = "No tournament matches that code. Check it and try again."
        assertEquals(neutral, InviteApi.errorText(err("INVITE_NOT_FOUND")))
        // wrong, revoked, expired code, deleted creator and a block all arrive as the same code, so they read the same
        val real = BetParsers.error(404, """{"code":"P0002","details":"{}","hint":null,"message":"INVITE_NOT_FOUND"}""")!!
        assertEquals(neutral, InviteApi.errorText(real))
        assertEquals(neutral, BetErrors.text(real, ErrorContext(null, emptyList())))
        assertTrue(InviteApi.errorText(err("TOURNAMENT_ENDED")).startsWith("This tournament has ended"))
        listOf("INVITE_USED_UP", "TOURNAMENT_FULL", "RATE_LIMITED", "TERMS_REQUIRED", "NOT_CREATOR", "TOO_MANY_INVITES", "MYSTERY").forEach {
            val t = InviteApi.errorText(err(it))
            assertFalse(it, t.contains("{") || Regex("[A-Z]{3,}_[A-Z]+").containsMatchIn(t))
        }
    }
}

class VoidBetTest {
    private val visible = """[
      {"bet_id":"b1","user_id":"u1","tournament_id":"t","visibility":"full","status":"won","stake":50.00,"legs_total":1,"legs_hidden":0,"odds_at_placement":3.00,"payout":150.00,"placed_at":"2026-11-18T10:00:00Z"},
      {"bet_id":"b2","user_id":"u2","tournament_id":"t","visibility":"full","status":"lost","stake":20.00,"legs_total":1,"legs_hidden":0,"odds_at_placement":2.00,"payout":0,"placed_at":"2026-11-18T10:00:00Z"},
      {"bet_id":"b3","user_id":"u2","tournament_id":"t","visibility":"full","status":"pending","stake":20.00,"legs_total":1,"legs_hidden":0,"odds_at_placement":2.00,"payout":null,"placed_at":"2026-11-18T10:00:00Z"},
      {"bet_id":"b4","user_id":"u3","tournament_id":"t","visibility":"partial","status":"pending","stake":10.00,"legs_total":2,"legs_hidden":1,"odds_at_placement":null,"payout":null,"placed_at":null},
      {"bet_id":"b5","user_id":"u3","tournament_id":"t","visibility":"full","status":"void","stake":10.00,"legs_total":1,"legs_hidden":0,"odds_at_placement":2.00,"payout":10.00,"placed_at":"2026-11-18T10:00:00Z"}]"""

    @Test fun onlyWonAndLostBetsShownInFullCanBeVoided() {
        val l = CorrectionApi.parseCorrectable(visible)
        assertEquals(listOf("b1", "b2"), l.map { it.betId })
        assertEquals(-100.0, l[0].balanceChange, 1e-9) // stake back, payout taken back
        assertEquals(20.0, l[1].balanceChange, 1e-9)
        assertTrue(CorrectionApi.parseCorrectable("garbage").isEmpty())
    }

    @Test fun namesAreReadFromProfiles() {
        assertEquals(mapOf("u1" to "Mara", "u2" to "Dan"), CorrectionApi.parseNames("""[{"id":"u1","display_name":"Mara"},{"id":"u2","display_name":"Dan"}]"""))
    }

    @Test fun reasonIsRequiredWithinTheUxLimits() {
        assertNotNull(CorrectionApi.reasonProblem(""))
        assertNotNull(CorrectionApi.reasonProblem("too short"))      // 9 characters
        assertNull(CorrectionApi.reasonProblem("ten chars!"))        // 10
        assertNull(CorrectionApi.reasonProblem("x".repeat(200)))
        assertNotNull(CorrectionApi.reasonProblem("x".repeat(201)))
        assertNotNull(CorrectionApi.reasonProblem("   short    "))   // trimmed first
    }

    @Test fun bodyIsExactlyTheContractAndOnlyVoids() {
        val o = Json.parseToJsonElement(CorrectionApi.voidBody("b1", "  Wrong score in the feed ")).jsonObject
        assertEquals(setOf("p_bet_id", "p_action", "p_reason"), o.keys)
        assertEquals("void_bet", o["p_action"]!!.jsonPrimitive.content)
        assertEquals("Wrong score in the feed", o["p_reason"]!!.jsonPrimitive.content)
        assertEquals(setOf("p_tournament_id"), Json.parseToJsonElement(CorrectionApi.visibleBetsBody("t")).jsonObject.keys)
    }

    @Test fun resultIsReadAsTheServerSendsIt() {
        val r = CorrectionApi.parseResult("""{"bet_id":"b1","correction_id":12,"balance_change":-100.00,"new_status":"void","already_corrected":false}""")!!
        assertEquals("void", r.newStatus); assertEquals(-100.0, r.balanceChange!!, 1e-9); assertFalse(r.already)
        assertTrue(CorrectionApi.parseResult("""{"bet_id":"b1","correction_id":12,"balance_change":0,"already_corrected":true}""")!!.already)
    }

    @Test fun effectTextStatesTheMoneyAndThatItCannotBeUndone() {
        val b = CorrectionApi.parseCorrectable(visible)[0]
        val t = CorrectionApi.effectText("Mara", b)
        assertTrue(t.startsWith("The stake of €50.00 is returned and the payout of €150.00 is taken back."))
        assertTrue(t.contains("Mara's balance goes down by €100."))
        assertTrue(t.endsWith("It cannot be undone."))
        assertTrue(CorrectionApi.effectText("Dan", CorrectionApi.parseCorrectable(visible)[1]).contains("Dan's balance goes up by €20."))
    }

    @Test fun errorsArePlainAndCreatorOnlyIsClear() {
        assertEquals("Only the creator of this tournament can void a bet.", CorrectionApi.errorText(err("NOT_CREATOR")))
        assertTrue(CorrectionApi.errorText(err("NOT_CORRECTABLE")).startsWith("This bet cannot be voided."))
        val real = BetParsers.error(403, """{"code":"42501","details":"{}","hint":null,"message":"NOT_CREATOR"}""")!!
        assertEquals("NOT_CREATOR", real.code)
        listOf("NOT_CREATOR", "NOT_CORRECTABLE", "TOURNAMENT_CLOSED", "NOT_FOUND", "INVALID_REQUEST", "TERMS_REQUIRED", "NOT_SIGNED_IN", "MYSTERY").forEach {
            val t = CorrectionApi.errorText(err(it))
            assertFalse(it, t.contains("{") || Regex("[A-Z]{3,}_[A-Z]+").containsMatchIn(t))
        }
    }
}

class TournamentCopyTest {
    private val banned = listOf(
        "sure thing", "banker", "can't lose", "guaranteed", "easy money", "hot tip", "tip of the day", "bet now", "don't miss", "last chance",
        "hurry", "boost", "bonus", "free bet", "jackpot", "win big", "cash out", "winnings", "deposit", "withdraw", "lucky", "chase", "value", "edge",
    )
    private val bannedWords = listOf("cash")

    private fun all(): List<String> {
        val f = form()
        val inv = InviteApi.parseInvite("""{"invite":{"id":"i","code":"K7QW3MPA","link":"betanalyst://join/K7QW3MPA"}}""")!!
        val codes = listOf("AGE_NOT_CONFIRMED", "TERMS_VERSION_MISMATCH", "INVALID_REQUEST", "TOO_MANY_TOURNAMENTS", "INVITE_NOT_FOUND", "TOURNAMENT_ENDED", "INVITE_USED_UP",
            "TOURNAMENT_FULL", "RATE_LIMITED", "NOT_CREATOR", "NOT_CORRECTABLE", "TOURNAMENT_CLOSED", "TERMS_REQUIRED", "NOT_SIGNED_IN", "NOT_FOUND", "TOO_MANY_INVITES", "X")
        return buildList {
            add(TermsText.HEADING); add(TermsText.STATEMENT); add(TermsText.AGE); add(TermsText.TERMS); add(TermsText.UNDER_18); add(TermsText.OUTDATED); addAll(TermsText.POINTS)
            add(TermsText.MENU_TITLE); add(TermsText.MENU_HINT); add(TermsText.DISCLAIMER_HEADING); add(TermsText.DISCLAIMER_LEAD); addAll(TermsText.DISCLAIMER_POINTS); add(TermsText.SHORT_POINTS_HEADING); add(TermsText.SIGN_IN_TO_ACCEPT); add(TermsText.CHECK_FAILED)
            add(TermsLogic.statusLine("2026-11-17T10:00:00+00:00", true)); add(TermsLogic.statusLine(null, false))
            add(CreateTournamentText.RULES_NOTE); add(CreateTournamentText.NO_RULE); add(CreateTournamentText.MIN_SHARE); add(CreateTournamentText.PRIZE_HELP); add(CreateTournamentText.VIRTUAL)
            add(InviteText.HELP); add(InviteText.NO_CODE_CREATOR); add(InviteText.NO_CODE_MEMBER); add(InviteText.VOID_TITLE); add(InviteText.REASON_LABEL)
            add(InviteText.REASON_HELP); add(InviteText.NONE_TO_CORRECT); add(InviteText.CREATOR_MARK)
            add(JoinText.INTRO); add(JoinText.startLine("1,000")); add(JoinText.alreadyIn("Winter Cup"))
            addAll(TournamentSentences.fromForm(f.copy(prizes = listOf("Golden Boot")), mapOf(3 to "A", 7 to "B"), UTC))
            add(InviteApi.shareText("Winter Cup", inv))
            codes.forEach { c ->
                add(TermsLogic.errorText(err(c))); add(TournamentForms.createErrorText(err(c, """{"field":"dates"}"""))); add(InviteApi.errorText(err(c))); add(CorrectionApi.errorText(err(c)))
            }
            TournamentForms.validate(form { copy(name = "", competitionIds = emptySet(), startingBalance = "0", markets = emptySet(), oddsCap = "1", prizes = List(11) { "x" }) }, TODAY).forEach { add(it.message) }
        }
    }

    @Test fun noPromotionalWordsAnywhere() {
        all().forEach { t ->
            // COPY C1 itself says "anything of value"; that approved phrase is the one use of the word.
            val s = t.lowercase().replace("anything of value", "").replace("have no value", "").replace("real-world value", "")
            banned.forEach { w -> assertFalse("'$w' in: $t", s.contains(w)) }
            bannedWords.forEach { w -> assertFalse("'$w' in: $t", Regex("\\b$w\\b").containsMatchIn(s)) }
        }
    }

    @Test fun virtualMoneyIsStatedOnTheTermsScreen() {
        assertTrue(TermsText.STATEMENT.contains("virtual"))
        assertTrue(CreateTournamentText.VIRTUAL.startsWith("Virtual money only."))
    }
}
