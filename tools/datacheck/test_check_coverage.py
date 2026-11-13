#!/usr/bin/env python3
"""Offline tests for check_coverage.py. No network, no key.

EVERY RESPONSE BELOW IS A HAND-WRITTEN SAMPLE, not a recording from the live API. The shapes follow the
v1.3 client (Dtos.kt) and the field names described in the script's header; ids, names, URLs and odds
are invented. These tests prove the parsing, budgeting and report code; they prove nothing about what
API-Football really returns.

Run:  python3 -B tools/datacheck/test_check_coverage.py
"""
import datetime as dt
import json
import os
import sys
import unittest
import urllib.parse

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import check_coverage as cc  # noqa: E402

FAKE_KEY = "SAMPLE-KEY-NOT-REAL-123"
TODAY = dt.date(2026, 11, 13)
NOW_TS = dt.datetime(2026, 11, 13, 12, 0, tzinfo=dt.timezone.utc).timestamp()


def ts(days):
    return int(NOW_TS + days * 86400)


def envelope(response, errors=None):
    return json.dumps({"get": "sample", "parameters": {}, "errors": errors if errors is not None else [],
                       "results": len(response) if isinstance(response, list) else 1,
                       "paging": {"current": 1, "total": 1}, "response": response})


# ----- SAMPLE responses (hand-written) -------------------------------------------------------------

def sample_league(lid, name, country, year=2026, current=True, coverage=True):
    cov = {"fixtures": {"events": True, "lineups": coverage, "statistics_fixtures": coverage, "statistics_players": False},
           "standings": True, "players": True, "top_scorers": True, "injuries": coverage, "predictions": True, "odds": coverage}
    return {"league": {"id": lid, "name": name, "type": "League", "logo": "https://media.example.invalid/football/leagues/%d.png" % lid},
            "country": {"name": country, "code": None, "flag": None},
            "seasons": [{"year": year - 1, "start": "x", "end": "y", "current": False, "coverage": cov},
                        {"year": year, "start": "x", "end": "y", "current": current, "coverage": cov}]}


def sample_fixture(fid, days, status, home=(1, "Home FC"), away=(2, "Away FC"), logos=True, logo_dir="teams"):
    def team(t):
        d = {"id": t[0], "name": t[1], "winner": None}
        if logos:
            d["logo"] = "https://media.example.invalid/football/%s/%d.png" % (logo_dir, t[0])
        return d
    return {"fixture": {"id": fid, "date": "sample", "timestamp": ts(days), "status": {"short": status, "long": "sample", "elapsed": None}},
            "league": {"id": 39, "name": "Sample", "country": "England", "logo": "x", "flag": "https://media.example.invalid/flags/gb.svg", "season": 2026, "round": "R"},
            "teams": {"home": team(home), "away": team(away)},
            "goals": {"home": None, "away": None}, "score": {}}


SAMPLE_ODDS = [{"fixture": {"id": 1001}, "update": "sample", "bookmakers": [
    {"id": 8, "name": "Sample Book A", "bets": [
        {"id": 1, "name": "Match Winner", "values": [{"value": "Home", "odd": "2.10"}, {"value": "Draw", "odd": "3.30"}, {"value": "Away", "odd": "3.60"}]},
        {"id": 5, "name": "Goals Over/Under", "values": [{"value": "Over 2.5", "odd": "1.90"}, {"value": "Under 2.5", "odd": "1.90"}]},
        {"id": 8, "name": "Both Teams Score", "values": [{"value": "Yes", "odd": "1.80"}, {"value": "No", "odd": "1.95"}]}]},
    {"id": 11, "name": "Sample Book B", "bets": [
        {"id": 12, "name": "Double Chance", "values": [{"value": "Home/Draw", "odd": "1.30"}, {"value": "Home/Away", "odd": "1.35"}, {"value": "Draw/Away", "odd": "1.70"}]},
        {"id": 45, "name": "Corners Over Under", "values": [{"value": "Over 9.5", "odd": "1.85"}, {"value": "Under 9.5", "odd": "1.95"}]},
        {"id": 99, "name": "Empty Bet", "values": []}]}]}]


def sample_statistics(with_offsides=True, saves_value=3):
    def side(tid):
        st = [{"type": "Shots on Goal", "value": 5}, {"type": "Fouls", "value": 11}, {"type": "Corner Kicks", "value": 6},
              {"type": "Ball Possession", "value": "56%"}, {"type": "Yellow Cards", "value": 2}, {"type": "Red Cards", "value": None},
              {"type": "Goalkeeper Saves", "value": saves_value}]
        if with_offsides:
            st.append({"type": "Offsides", "value": 1})
        return {"team": {"id": tid, "name": "T%d" % tid, "logo": "x"}, "statistics": st}
    return [side(1), side(2)]


SAMPLE_LINEUPS = [{"team": {"id": t}, "formation": "4-3-3", "startXI": [{"player": {"id": i, "name": "P"}} for i in range(11)],
                   "substitutes": []} for t in (1, 2)]
SAMPLE_INJURIES = [{"player": {"id": 9, "name": "Sample Player", "type": "Missing Fixture", "reason": "Knee Injury"}, "team": {"id": 1}}]
SAMPLE_STATUS = {"account": {"firstname": "SECRET-FIRST", "lastname": "SECRET-LAST", "email": "secret@example.invalid"},
                 "subscription": {"plan": "Pro", "end": "x", "active": True}, "requests": {"current": 12, "limit_day": 7500}}
SAMPLE_BETS = [{"id": 1, "name": "Match Winner"}, {"id": 45, "name": "Corners Over Under"}, {"id": 80, "name": "Cards Over/Under"},
               {"id": 500, "name": "Sample Goalkeeper Saves Over/Under"}]


class FakeApi:
    """Stands in for the HTTP transport. Serves the samples above; records every URL and header set."""

    def __init__(self, missing_ids=(), plan_block=False, no_stats_keys=(), intl_logo_dir="teams"):
        self.calls = []
        self.headers_seen = []
        self.missing_ids = set(missing_ids)     # league ids that return a different league
        self.plan_block = plan_block
        self.intl_logo_dir = intl_logo_dir
        self.remaining = 7400

    def __call__(self, url, headers, timeout=30):
        self.calls.append(url)
        self.headers_seen.append(dict(headers))
        self.remaining -= 1
        u = urllib.parse.urlparse(url)
        path = u.path.lstrip("/")
        q = {k: v[0] for k, v in urllib.parse.parse_qs(u.query).items()}
        hdr = {"x-ratelimit-requests-remaining": str(self.remaining), "x-ratelimit-requests-limit": "7500"}
        return 200, hdr, self.body(path, q)

    def body(self, path, q):
        by_id = {c["id"]: c for c in cc.COMPETITIONS}
        if path == "status":
            return envelope(SAMPLE_STATUS)
        if path == "odds/bets":
            return envelope(SAMPLE_BETS)
        if path == "leagues":
            if "id" in q:
                lid = int(q["id"])
                if lid in self.missing_ids:
                    return envelope([sample_league(lid, "Some Other Cup", "Nowhere")])
                c = by_id[lid]
                return envelope([sample_league(lid, c["names"][0].title(), c["country"])])
            hits = [c for c in cc.COMPETITIONS if c["search"] == q.get("search")]
            return envelope([sample_league(c["id"] + 9000, c["names"][0].title(), c["country"]) for c in hits])
        if path == "fixtures":
            if self.plan_block:
                return envelope([], {"plan": "Free plans do not have access to this season, try from 2022 to 2024."})
            lid = int(q["league"]) % 9000
            comp = by_id.get(lid)
            intl = bool(comp and comp["intl"])
            d = self.intl_logo_dir if intl else "teams"
            if "last" in q:
                return envelope([sample_fixture(lid * 100 + 50 + i, -40 - i, "FT", logo_dir=d) for i in range(3)])
            if lid == 113:   # sample: season over, nothing in the window
                return envelope([])
            return envelope([sample_fixture(lid * 100 + i, -3 - i, "FT", logo_dir=d) for i in range(4)] +
                            [sample_fixture(lid * 100 + 10 + i, 2 + i, "NS", logo_dir=d) for i in range(5)] +
                            [sample_fixture(lid * 100 + 20, -1, "PST", logo_dir=d)])
        if path == "odds":
            return envelope(SAMPLE_ODDS)
        if path == "fixtures/statistics":
            return envelope(sample_statistics())
        if path == "fixtures/lineups":
            return envelope(SAMPLE_LINEUPS)
        if path == "injuries":
            return envelope(SAMPLE_INJURIES)
        if path == "teams":
            return envelope([{"team": {"id": int(q["id"]), "name": "Sampleland", "code": "SAM", "country": "Sampleland",
                                       "founded": 1900, "national": True,
                                       "logo": "https://media.example.invalid/football/teams/%s.png" % q["id"]}, "venue": {}}])
        raise AssertionError("unexpected path " + path)


def make_client(api, limit=600):
    return cc.Client(FAKE_KEY, limit, transport=api, pause=0, sleep=lambda s: None)


class ParsingTests(unittest.TestCase):
    def test_there_are_22_competitions_with_unique_keys(self):
        self.assertEqual(len(cc.COMPETITIONS), 22)
        self.assertEqual(len({c["key"] for c in cc.COMPETITIONS}), 22)
        self.assertEqual(len({c["id"] for c in cc.COMPETITIONS}), 22)

    def test_classify_errors(self):
        self.assertEqual(cc.classify_errors([])[0], None)
        self.assertEqual(cc.classify_errors({})[0], None)
        self.assertEqual(cc.classify_errors({"plan": "Free plans do not have access to this season"})[0], "plan")
        self.assertEqual(cc.classify_errors({"token": "Error/Missing application key."})[0], "token")
        self.assertEqual(cc.classify_errors({"rateLimit": "Too many requests."})[0], "rate")
        self.assertEqual(cc.classify_errors({"league": "The League field must contain an integer."})[0], "other")

    def test_league_match_and_season(self):
        afcon = next(c for c in cc.COMPETITIONS if c["key"] == "AFCON")
        afconq = next(c for c in cc.COMPETITIONS if c["key"] == "AFCONQ")
        q = sample_league(36, "Africa Cup of Nations - Qualification", "World")
        f = sample_league(6, "Africa Cup of Nations", "World")
        self.assertTrue(cc.league_matches(f, afcon))
        self.assertFalse(cc.league_matches(q, afcon))
        self.assertTrue(cc.league_matches(q, afconq))
        self.assertFalse(cc.league_matches(f, afconq))
        tur = next(c for c in cc.COMPETITIONS if c["key"] == "TUR1")
        self.assertTrue(cc.league_matches(sample_league(203, "Süper Lig", "Turkey"), tur))
        self.assertFalse(cc.league_matches(sample_league(203, "Süper Lig", "Cyprus"), tur))
        year, cur, cov = cc.pick_season(sample_league(39, "Premier League", "England", year=2026))
        self.assertEqual((year, cur), (2026, True))
        self.assertEqual(cov["statistics_fixtures"], True)
        self.assertEqual(cov["odds"], True)
        year, cur, _ = cc.pick_season(sample_league(32, "x", "World", year=2024, current=False))
        self.assertEqual((year, cur), (2024, False))
        self.assertEqual(cc.pick_season({"seasons": []})[0], None)

    def test_split_fixtures(self):
        items = [sample_fixture(1, -2, "FT"), sample_fixture(2, -5, "AET"), sample_fixture(3, 3, "NS"), sample_fixture(4, 1, "TBD"),
                 sample_fixture(5, -1, "PST"), sample_fixture(6, -0.01, "NS"), {"fixture": {"id": None}}]
        up, fin = cc.split_fixtures(items, NOW_TS)
        self.assertEqual([i["fixture"]["id"] for i in up], [4, 3])
        self.assertEqual([i["fixture"]["id"] for i in fin], [1, 2])

    def test_odds(self):
        p = cc.parse_odds(SAMPLE_ODDS)
        self.assertEqual(p["bookmakers"], 2)
        self.assertEqual(p["markets"], {"match_winner": True, "double_chance": True, "over_under": True, "btts": True})
        self.assertTrue(p["other"]["corners"])
        self.assertFalse(p["other"]["saves"])
        self.assertNotIn("Empty Bet", p["bet_names"])
        empty = cc.parse_odds([])
        self.assertEqual(empty["bookmakers"], 0)
        self.assertFalse(any(empty["markets"].values()))
        only1x2 = cc.parse_odds([{"bookmakers": [{"bets": [SAMPLE_ODDS[0]["bookmakers"][0]["bets"][0]]}]}])
        self.assertEqual(only1x2["markets"], {"match_winner": True, "double_chance": False, "over_under": False, "btts": False})

    def test_statistics(self):
        p = cc.parse_statistics(sample_statistics())
        self.assertEqual(p["teams"], 2)
        for k in ("saves", "offsides", "corners", "yellow", "fouls"):
            self.assertEqual(p["present"][k], "value", k)
        self.assertEqual(p["present"]["red"], "null")          # listed, both null
        self.assertEqual(p["present"]["throw_ins"], "absent")
        self.assertEqual(p["present"]["free_kicks"], "absent")
        p = cc.parse_statistics(sample_statistics(with_offsides=False, saves_value=None))
        self.assertEqual(p["present"]["offsides"], "absent")
        self.assertEqual(p["present"]["saves"], "null")
        extra = sample_statistics()
        for side in extra:
            side["statistics"] += [{"type": "Throwins", "value": 20}, {"type": "Free Kicks", "value": 12}]
        p = cc.parse_statistics(extra)
        self.assertEqual(p["present"]["throw_ins"], "value")
        self.assertEqual(p["present"]["free_kicks"], "value")
        self.assertEqual(cc.parse_statistics([])["teams"], 0)

    def test_lineups_and_bet_types(self):
        self.assertTrue(cc.parse_lineups(SAMPLE_LINEUPS))
        self.assertFalse(cc.parse_lineups(SAMPLE_LINEUPS[:1]))
        self.assertFalse(cc.parse_lineups([]))
        b = cc.scan_bet_types(SAMPLE_BETS)
        self.assertEqual(b["total"], 4)
        self.assertEqual(b["matches"]["saves"], ["Sample Goalkeeper Saves Over/Under"])
        self.assertEqual(b["matches"]["offsides"], [])
        self.assertEqual(len(b["matches"]["cards"]), 1)

    def test_team_images_m6(self):
        """SAMPLE-based test for PRD M6: image URL for both teams, read from the fixtures response."""
        both = cc.team_images([sample_fixture(1, 1, "NS"), sample_fixture(2, 2, "NS")])
        self.assertEqual((both["fixtures"], both["both"]), (2, 2))
        self.assertEqual(both["classes"], {"team-image-path": 4})
        self.assertIn("teams.home.logo", both["field"])
        self.assertTrue(both["sample"].startswith("https://"))
        none = cc.team_images([sample_fixture(1, 1, "NS", logos=False)])
        self.assertEqual((none["fixtures"], none["both"]), (1, 0))
        self.assertEqual(none["classes"], {"none": 2})
        half = sample_fixture(3, 1, "NS")
        half["teams"]["away"]["logo"] = None
        self.assertEqual(cc.team_images([half])["both"], 0)
        flags = cc.team_images([sample_fixture(1, 1, "NS", logo_dir="flags")])
        self.assertEqual(flags["classes"], {"flag-path": 2})
        self.assertEqual(cc.classify_image_url("https://x.invalid/img/abc.png"), "other")
        self.assertEqual(cc.classify_image_url(""), "none")
        rec = cc.parse_team_record([{"team": {"id": 1, "national": True, "country": "X", "logo": "https://x.invalid/football/teams/1.png"}}])
        self.assertEqual((rec["national"], rec["logo_class"]), (True, "team-image-path"))
        self.assertIsNone(cc.parse_team_record([]))


class RunTests(unittest.TestCase):
    def test_full_run_counts_requests_and_stays_under_600(self):
        api = FakeApi()
        client = make_client(api)
        doc = cc.run(client, TODAY, NOW_TS)
        self.assertEqual(client.used, len(api.calls))
        self.assertLess(client.used, 600)
        # 2 run-level + 22 x (league 1 + fixtures 1 + odds 2 + stats 3 + injuries 2 + lineups 2) + 4 team records
        # + 1 fallback fixtures call for the sample league with an empty window (which then has no odds/next-injury calls: -3)
        self.assertEqual(client.used, 2 + 22 * 11 + 4 + 1 - 3)
        self.assertIsNone(doc["meta"]["stopped"])
        self.assertEqual(len(doc["results"]), 22)
        eng = doc["results"][0]
        self.assertEqual((eng["league_id"], eng["season"], eng["season_is_current"]), (39, 2026, True))
        self.assertEqual(eng["upcoming_fixtures"], 5)
        self.assertEqual(eng["finished_in_window"], 4)
        self.assertEqual(eng["deep_checked"], "yes")
        self.assertEqual(eng["odds"]["fixtures_with_odds"], 2)
        self.assertTrue(all(eng["odds"]["markets"].values()))
        self.assertEqual(eng["statistics"]["counts"]["saves"], 3)
        self.assertEqual(eng["statistics"]["counts"]["offsides"], 3)
        self.assertEqual(eng["statistics"]["counts"]["throw_ins"], 0)
        self.assertEqual(eng["lineups"], {"fixtures_checked": 2, "fixtures_with_lineups": 2})
        self.assertEqual(eng["team_images"]["both"], eng["team_images"]["fixtures"])
        self.assertIsNone(eng["team_record"])
        swe = next(r for r in doc["results"] if r["key"] == "SWE1")
        self.assertEqual(swe["upcoming_fixtures"], 0)
        self.assertEqual(swe["statistics"]["fixtures_checked"], 3)      # from the `last` fallback
        self.assertEqual(swe["odds"]["fixtures_checked"], 0)
        unl = next(r for r in doc["results"] if r["key"] == "UNL")
        self.assertEqual(unl["team_record"]["national"], True)
        self.assertEqual(doc["meta"]["plan"], "Pro")
        # account details from /status must never reach the output
        self.assertNotIn("SECRET", json.dumps(doc))
        self.assertNotIn("secret@", json.dumps(doc))

    def test_key_is_sent_only_as_header_and_never_in_output(self):
        api = FakeApi()
        client = make_client(api)
        doc = cc.run(client, TODAY, NOW_TS, only={"ENG1"})
        md = cc.render_markdown(doc, client.used, client.limit, "sample time")
        self.assertTrue(all(h.get("x-apisports-key") == FAKE_KEY for h in api.headers_seen))
        self.assertTrue(all(FAKE_KEY not in u for u in api.calls))
        self.assertTrue(all(u.startswith(cc.BASE_URL) for u in api.calls))
        self.assertNotIn(FAKE_KEY, md)
        self.assertNotIn(FAKE_KEY, json.dumps(doc))
        self.assertEqual(client.scrub("bad " + FAKE_KEY), "bad ***")

    def test_limit_100_covers_every_competition_first(self):
        api = FakeApi()
        client = make_client(api, limit=100)
        doc = cc.run(client, TODAY, NOW_TS)
        self.assertEqual(client.used, 100)
        self.assertEqual(len(api.calls), 100)
        self.assertIn("request cap reached", doc["meta"]["stopped"])
        self.assertTrue(all(r["league_id"] is not None and r["upcoming_fixtures"] is not None for r in doc["results"]))
        states = [r["deep_checked"] for r in doc["results"]]
        self.assertGreaterEqual(states.count("yes"), 4)
        self.assertGreaterEqual(states.count("not reached"), 10)
        self.assertLessEqual(states.count("partial"), 1)
        md = cc.render_markdown(doc, client.used, client.limit, "sample time")
        self.assertIn("Run stopped early", md)
        self.assertIn("not reached", md)

    def test_tiny_limit_never_exceeded(self):
        for limit in (1, 2, 3, 7, 45):
            api = FakeApi()
            client = make_client(api, limit=limit)
            cc.run(client, TODAY, NOW_TS)
            self.assertLessEqual(len(api.calls), limit)

    def test_wrong_expected_id_falls_back_to_search(self):
        api = FakeApi(missing_ids={119})
        client = make_client(api)
        doc = cc.run(client, TODAY, NOW_TS, only={"DEN1"})
        den = doc["results"][0]
        self.assertEqual(den["league_id"], 9119)
        self.assertIn("found by search", den["id_resolution"])
        self.assertTrue(any("expected id 119" in n for n in den["notes"]))
        self.assertIn("found by search", cc.render_markdown(doc, client.used, 600, "t"))

    def test_plan_refusal_is_reported_not_fatal(self):
        api = FakeApi(plan_block=True)
        client = make_client(api)
        doc = cc.run(client, TODAY, NOW_TS, only={"ENG1", "ROU1"})
        self.assertIsNone(doc["meta"]["stopped"])
        for r in doc["results"]:
            self.assertTrue(any(e.startswith("fixtures: plan") for e in r["errors"]))
            self.assertIsNone(r["upcoming_fixtures"])
        md = cc.render_markdown(doc, client.used, 600, "t")
        self.assertIn("ERROR fixtures: plan", md)

    def test_bad_key_stops_the_run_at_once(self):
        def transport(url, headers, timeout=30):
            return 200, {}, envelope([], {"token": "Error/Missing application key."})
        client = cc.Client(FAKE_KEY, 600, transport=transport, pause=0, sleep=lambda s: None)
        doc = cc.run(client, TODAY, NOW_TS)
        self.assertEqual(client.used, 1)
        self.assertTrue(doc["meta"]["stopped"].startswith("stopped on token"))

    def test_429_is_retried_once_and_counted(self):
        state = {"n": 0}

        def transport(url, headers, timeout=30):
            state["n"] += 1
            if state["n"] == 1:
                return 429, {}, ""
            return 200, {}, envelope(SAMPLE_BETS)
        client = cc.Client(FAKE_KEY, 600, transport=transport, pause=0, sleep=lambda s: None)
        self.assertEqual(len(client.get("odds/bets")), 4)
        self.assertEqual(client.used, 2)

    def test_server_remaining_zero_stops(self):
        def transport(url, headers, timeout=30):
            return 200, {"x-ratelimit-requests-remaining": "0"}, envelope(SAMPLE_STATUS)
        client = cc.Client(FAKE_KEY, 600, transport=transport, pause=0, sleep=lambda s: None)
        doc = cc.run(client, TODAY, NOW_TS)
        self.assertEqual(client.used, 1)
        self.assertIn("request cap reached", doc["meta"]["stopped"])


class ReportTests(unittest.TestCase):
    def test_markdown_has_one_table_with_22_rows_and_equal_columns(self):
        for limit, kwargs in ((600, {}), (60, {}), (600, {"missing_ids": {c["id"] for c in cc.COMPETITIONS}})):
            api = FakeApi(**kwargs)
            if kwargs:
                api.body_orig = api.body
                api.body = lambda path, q, a=api: envelope([]) if path == "leagues" and "search" in q else a.body_orig(path, q)
            client = make_client(api, limit=limit)
            doc = cc.run(client, TODAY, NOW_TS)
            md = cc.render_markdown(doc, client.used, limit, "sample time")
            rows = [ln for ln in md.splitlines() if ln.startswith("|")]
            self.assertEqual(len(rows), 2 + 22)
            cols = {ln.count("|") for ln in rows}
            self.assertEqual(cols, {len(cc.HEADERS) + 1}, "limit %s" % limit)
            self.assertEqual(md.count("| Competition |"), 1)
            json.dumps(doc)
        self.assertIn("not found", md)

    def test_report_names_the_image_field_and_international_detail(self):
        api = FakeApi()
        client = make_client(api)
        doc = cc.run(client, TODAY, NOW_TS, only={"ENG1", "UNL"})
        md = cc.render_markdown(doc, client.used, 600, "t")
        self.assertIn("field fixtures: teams.home.logo / teams.away.logo", md)
        unl_row = next(ln for ln in md.splitlines() if ln.startswith("| UEFA Nations League"))
        self.assertIn("national=True, team.logo team-image-path", unl_row)
        eng_row = next(ln for ln in md.splitlines() if ln.startswith("| England - Premier League"))
        self.assertNotIn("national=", eng_row)
        self.assertIn("Sample Goalkeeper Saves Over/Under", md)

    def test_main_without_key_requests_nothing(self):
        old = os.environ.pop(cc.KEY_ENV, None)
        try:
            self.assertEqual(cc.main(["--limit", "5"]), 2)
        finally:
            if old is not None:
                os.environ[cc.KEY_ENV] = old


if __name__ == "__main__":
    unittest.main(verbosity=1)
