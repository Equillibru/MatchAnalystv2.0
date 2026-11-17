"""Offline tests for team identity (national teams versus clubs). Run: python3 -B -I model/server/test_identity.py
Reproduces the 17 Nov bug: a Nations League fixture 'Bosnia & Herzegovina v Romania' was stored as 'v AS Roma'."""
import datetime as dt
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.dirname(HERE))
from server import jobs, offline, providers, seed, store, util  # noqa: E402

FAILS = []
NOW = dt.datetime(2026, 11, 17, 12, 0, tzinfo=dt.timezone.utc)
ENGINE, ALIASES = seed.load_engine()


def ok(name, cond, extra=""):
    print(("PASS " if cond else "FAIL ") + name + ((" " + str(extra)) if (extra and not cond) else ""))
    if not cond:
        FAILS.append(name)


def t(h):
    return util.iso(NOW + dt.timedelta(hours=h))


class IdentityHttp(offline.FakeHttp):
    """Serie A has AS Roma (football-data.org); the Nations League (Odds API only) has Bosnia v Romania."""

    def __init__(self, now):
        super().__init__(now)
        sa = {"matches": [{"id": 7001, "utcDate": t(50), "status": "TIMED", "stage": "REGULAR_SEASON", "season": {"startDate": "2026-08-01"},
                           "homeTeam": {"id": 100, "name": "AS Roma", "crest": None}, "awayTeam": {"id": 109, "name": "Juventus FC", "crest": None},
                           "score": {"fullTime": {"home": None, "away": None}}}]}
        nl = [{"id": "n1", "commence_time": t(30), "home_team": "Bosnia & Herzegovina", "away_team": "Romania"},
              {"id": "n2", "commence_time": t(30), "home_team": "Georgia", "away_team": "Malta"}]
        nl_odds = [dict(nl[0], bookmakers=[offline._book("pinnacle", "Bosnia & Herzegovina", "Romania", 2.9, 3.2, 2.5, {2.5: (2.0, 1.85)})]),
                   dict(nl[1], bookmakers=[offline._book("pinnacle", "Georgia", "Malta", 1.5, 4.0, 6.5, {2.5: (1.9, 1.95)})])]
        self.data = dict(self.data)
        self.data.update({"competitions/SA/matches": sa, "soccer_uefa_nations_league/events": nl, "soccer_uefa_nations_league/odds": nl_odds})


def run(http_cls=IdentityHttp, ingest_twice=True):
    clock = {"t": NOW}
    http = http_cls(NOW)
    st = store.MemoryStore(lambda: clock["t"])
    logs = []
    ctx = jobs.Ctx(st, lambda: clock["t"], providers.FootballData("k-fd-123456", http.get, lambda s: None),
                   providers.OddsApi("k-odds-123456", http.get, lambda s: None), ENGINE, ALIASES, log=logs.append, full=True)
    jobs.run_ingest(ctx)
    if ingest_twice:
        jobs.run_ingest(ctx)
    ctx.logs, ctx.http = logs, http
    return ctx


def teams_of(ctx, fx):
    byid = {x["id"]: x for x in ctx.store.t["teams"]}
    return byid[fx["home_team_id"]], byid[fx["away_team_id"]]


# ---------------------------------------------------------------- the bug, reproduced
ctx = run()
st = ctx.store
nl = next(c for c in st.t["competitions"] if c["name"] == "UEFA Nations League")
nl_fx = [f for f in st.t["fixtures"] if f["competition_id"] == nl["id"]]
bos = next(f for f in nl_fx if f["odds_api_id"] == "n1")
h, a = teams_of(ctx, bos)
ok("Nations League fixture n1 is Bosnia & Herzegovina v Romania, not v AS Roma", (h["name"], a["name"]) == ("Bosnia & Herzegovina", "Romania"), (h["name"], a["name"]))
ok("both teams of a Nations League fixture are national teams", all(x["is_national"] for x in teams_of(ctx, bos)))
roma = next(x for x in st.t["teams"] if x.get("football_data_id") == 100)
ok("the Serie A club AS Roma is untouched: a club, no Odds API name", roma["is_national"] is False and roma.get("odds_api_name") in (None, "AS Roma"), roma)
ok("a national team and a club with similar names are two team rows", len([x for x in st.t["teams"] if x["name"] in ("Romania", "AS Roma")]) == 2)


# ---------------------------------------------------------------- identity rules
from server import identity  # noqa: E402
ok("'Romania' and 'AS Roma' are not the same name; 'Roma' and 'AS Roma' are", not identity.same_name("Romania", "AS Roma") and identity.same_name("Roma", "AS Roma"))
ok("whole-token variants still match (Manchester City FC / Manchester City)", identity.same_name("Manchester City FC", "Manchester City"))
tm = jobs.Teams(store.MemoryStore(lambda: NOW))
c1 = tm.get_or_create("AS Roma", fd_id=100, national=False)
c2 = tm.get_or_create("AS Roma", fd_id=101, national=False)
ok("a second football_data_id with the same name is a new team, never an existing row re-pointed", c1["id"] != c2["id"] and c1["football_data_id"] == 100)
n1_ = tm.get_or_create("Romania", odds_name="Romania", national=True)
ok("a national team never matches a club row, and gets its own odds_api_name", n1_["id"] not in (c1["id"], c2["id"]) and n1_["is_national"] and n1_["odds_api_name"] == "Romania")
n2_ = tm.get_or_create("Romania", odds_name="Romania", national=True)
ok("asking again returns the same national row", n2_["id"] == n1_["id"])
club_odds = tm.get_or_create("Roma", odds_name="Romania", national=False)
ok("an odds_api_name already held by another row is not given to a second row", club_odds.get("odds_api_name") != "Romania")
other = tm.get_or_create("Georgia Tbilisi", national=False)
geo = tm.get_or_create("Georgia", odds_name="Georgia", national=True)
ok("club 'Georgia Tbilisi' and national team 'Georgia' stay two rows", other["id"] != geo["id"])

# forecast job refuses a fixture whose team kind does not match the competition
ctx = run()
st = ctx.store
nl = next(c for c in st.t["competitions"] if c["name"] == "UEFA Nations League")
bos = next(f for f in st.t["fixtures"] if f["competition_id"] == nl["id"] and f["odds_api_id"] == "n1")
roma = next(x for x in st.t["teams"] if x.get("football_data_id") == 100)
jobs.run_forecast(ctx)
n_good = len([f for f in st.t["forecasts"] if f["fixture_id"] == bos["id"]])
ok("normal Nations League fixture has forecasts (model, blend, market)", n_good >= 2, n_good)

# corrupt the database the way the bug did, keep the old forecasts and snapshots
rom = next(x for x in st.t["teams"] if x["name"] == "Romania")
st.t["teams"] = [x for x in st.t["teams"] if x["id"] != rom["id"]]
bos["away_team_id"] = roma["id"]
roma["odds_api_name"] = "Romania"
old_fc_ids = {f["id"] for f in st.t["forecasts"] if f["fixture_id"] == bos["id"]}
old_sn_ids = {x["id"] for x in st.t["odds_snapshots"] if x["fixture_id"] == bos["id"]}

before_calls = len(st.calls)
ctx_a = jobs.Ctx(st, ctx.now, ctx.fd, ctx.odds, ENGINE, ALIASES, log=ctx.logs.append, full=True)
ctx.logs.clear()
ok("audit reports problems", jobs.run_audit(ctx_a) is False)
text = "\n".join(ctx.logs)
ok("audit flags the kind mismatch on the Nations League fixture", "KIND_MISMATCH(away AS Roma is club in a national competition)" in text and "WRONG_POINTER" in text)
ok("audit flags AS Roma's odds_api_name 'Romania' as unrelated", "ODDS_NAME_UNRELATED" in text and "'Romania'" in text)
ok("audit lists every fixture with name, football_data_id, odds name, kind and competition", text.count("fixture ") >= len(st.t["fixtures"]) and "NATIONAL" in text and "club" in text and "(national)" in text)
ok("audit is read-only: only select calls were made", all(c[0] == "select" for c in st.calls[before_calls:]))
ok("audit output contains no secret", "k-fd-123456" not in text and "k-odds-123456" not in text)

# a bet on one fixture must stop its snapshots and forecasts from being deleted
geo_fx = next(f for f in st.t["fixtures"] if f.get("odds_api_id") == "n2")
st.t.setdefault("bet_legs", []).append({"fixture_id": geo_fx["id"]})
# repair
rec_ok = jobs.run_repair(ctx_a)
ok("repair runs ok", rec_ok is True, ctx.logs[-3:])
byid = {x["id"]: x for x in st.t["teams"]}
h, a = byid[bos["home_team_id"]], byid[bos["away_team_id"]]
ok("repair re-points the fixture to the national team Romania", (h["name"], a["name"]) == ("Bosnia & Herzegovina", "Romania") and a["is_national"], (h["name"], a["name"]))
ok("repair clears the wrong odds_api_name from the club and leaves its football_data_id", roma["odds_api_name"] is None and roma["football_data_id"] == 100)
new_fc = {f["id"] for f in st.t["forecasts"] if f["fixture_id"] == bos["id"]}
ok("repair deleted the old forecasts and snapshots of the affected fixture and regenerated forecasts", new_fc and not (new_fc & old_fc_ids)
   and not ({x["id"] for x in st.t["odds_snapshots"] if x["fixture_id"] == bos["id"]} & old_sn_ids))
ok("regenerated forecasts have no bookmaker input until odds are fetched again (model_only)", all(
    f.get("basis") in (None, "model_only") for f in st.t["forecasts"] if f["fixture_id"] == bos["id"] and f["kind"] != "market"))
jr = [r for r in st.t["job_runs"] if r["job"] == "repair"]
ok("a job_runs record of the repair exists with the actions", len(jr) == 1 and jr[0]["ok"] and jr[0]["detail"]["repointed"] and jr[0]["detail"]["deleted_forecasts"] >= 2)
ok("audit after the repair has no problems (the national/club look-alike is only a note)", jobs.run_audit(ctx_a) is True)
st.t["job_runs"] = [r for r in st.t["job_runs"] if r["job"] != "repair"]
n_t, n_f = len(st.t["teams"]), len(st.t["forecasts"])
jobs.run_repair(ctx_a)
rec2 = [r for r in st.t["job_runs"] if r["job"] == "repair"][0]["detail"]
ok("a second repair changes nothing", not rec2["repointed"] and not rec2["odds_name_cleared"] and rec2["deleted_forecasts"] == 0 and not rec2["flags_set"] and len(st.t["teams"]) == n_t, rec2)

# repair with a fresh odds call: the regenerated forecast uses the market again
ctx_b = run()
stb = ctx_b.store
jobs.run_forecast(ctx_b)
nlb = next(c for c in stb.t["competitions"] if c["name"] == "UEFA Nations League")
fb = next(f for f in stb.t["fixtures"] if f["competition_id"] == nlb["id"] and f["odds_api_id"] == "n1")
romb = next(x for x in stb.t["teams"] if x["name"] == "Romania")
romab = next(x for x in stb.t["teams"] if x.get("football_data_id") == 100)
stb.t["teams"] = [x for x in stb.t["teams"] if x["id"] != romb["id"]]
fb["away_team_id"] = romab["id"]
romab["odds_api_name"] = "Romania"
jobs.run_repair(ctx_b, refetch_odds=True)
blend = [f for f in stb.t["forecasts"] if f["fixture_id"] == fb["id"] and f["kind"] == "blend"]
ok("repair with --refetch-odds re-reads the odds once and the regenerated blend uses the market again", blend and blend[-1]["basis"] == "blend"
   and any(r["purpose"] == "odds:soccer_uefa_nations_league" for r in stb.t["api_spend_log"][-3:]), blend[-1:] and blend[-1]["basis"])


# ---------------------------------------------------------------- a copy of the live facts (17 Nov audit, run 44097578575)
def live_copy():
    ctx = run(ingest_twice=False)
    st = ctx.store
    for k in ("fixtures", "forecasts", "odds_snapshots", "teams", "bet_legs"):
        st.t[k] = []
    cid = {c["name"]: c["id"] for c in st.t["competitions"]}
    team_rows = [
        (62, "AS Roma", 100, "Romania", False), (63, "Romania", None, "Romania", True), (64, "Bosnia & Herzegovina", None, "Bosnia & Herzegovina", True),
        (29, "Lille OSC", 524, "Lillestrom", False), (30, "Brest", 512, "Brest", False), (31, "Juventus FC", 109, "Juventus", False),
        (40, "Galatasaray", 610, None, True), (41, "Trabzonspor", 998, None, True), (42, "Molde", None, "Molde", True), (43, "Bodo/Glimt", None, "Bodo/Glimt", True),
        (44, "Club Brugge", 851, None, True), (45, "Fenerbahce", 611, None, False), (46, "Rosenborg", None, "Rosenborg", False), (47, "Anderlecht", 852, None, False),
        (48, "Real Madrid CF", 86, None, False), (49, "Arsenal FC", 57, None, False), (50, "Lillestrom", None, None, False)]
    st.t["teams"] = [{"id": i, "name": n, "football_data_id": fd, "odds_api_name": on, "is_national": nat, "crest_url": None} for i, n, fd, on, nat in team_rows]
    st.t["teams"] = [x for x in st.t["teams"] if x["id"] != 50]          # the real Lillestrom does not exist yet
    fixtures = [
        (1, "UEFA Nations League", 64, 62, "n1", None), (2, "Serie A", 62, 31, None, 7001), (3, "Ligue 1", 29, 30, None, 7002),
        (4, "Eliteserien", 29, 46, "e0", None),                                                     # Lillestrom v Rosenborg stored as Lille
        (5, "Turkish Super Lig", 40, 45, "t1", None), (6, "Turkish Super Lig", 41, 45, "t2", None),
        (7, "Eliteserien", 42, 46, "e1", None), (8, "Eliteserien", 46, 43, "e2", None), (9, "Belgian Pro League", 44, 47, "b1", None),
        (10, "UEFA Champions League", 48, 49, "c1", None), (11, "UEFA Europa League", 40, 45, "u1", None), (12, "UEFA Europa League", 41, 42, "u2", None),
        (13, "UEFA Conference League", 43, 44, "u3", None), (14, "UEFA Champions League", 29, 48, "c2", None), (15, "UEFA Europa League", 40, 41, "u4", None)]
    st.t["fixtures"] = [{"id": i, "competition_id": cid[c], "home_team_id": h, "away_team_id": a, "kickoff_at": t(24 + i), "status": "scheduled",
                         "odds_api_id": oa, "football_data_id": fd} for i, c, h, a, oa, fd in fixtures]
    for f in st.t["fixtures"]:
        st.t["forecasts"].append({"id": 1000 + f["id"], "fixture_id": f["id"], "kind": "model"})
        st.t["odds_snapshots"].append({"id": 2000 + f["id"], "fixture_id": f["id"], "bookmaker": "market"})
    ctx.store = st
    ctx.odds = None
    return ctx


def snap(st):
    return json.loads(json.dumps({k: st.t[k] for k in ("teams", "fixtures", "forecasts", "odds_snapshots")}, sort_keys=True, default=str))


cl = live_copy()
cl.logs.clear()
before = snap(cl.store)
jr0 = len(cl.store.t["job_runs"])
calls0 = len(cl.store.calls)
found = identity.audit(cl)
text = "\n".join(cl.logs)
ok("live copy audit: no false KIND_MISMATCH for clubs in Champions/Europa/Conference League", "fixture 10 " in text and "fixture 14 " in text
   and not any(("fixture %d (" % i) in "\n".join(found) for i in (10, 14)))
ok("live copy audit: finds AS Roma 'Romania' and Lille 'Lillestrom'", "ODDS_NAME_UNRELATED: AS Roma" in text and "ODDS_NAME_UNRELATED: Lille OSC" in text)
mism = [x for x in found if "KIND_MISMATCH" in x and ", club_cup," not in x]
ok("live copy audit: exactly 6 kind mismatches outside UEFA club cups (1 Nations League club + 5 national in club leagues)", len(mism) == 6, len(mism))
ok("live copy audit: the 5 national-in-club cases are named with team id and verdict WRONG_FLAG", sum("WRONG_FLAG" in x for x in mism) == 5
   and all(("team id %d" % i) in "\n".join(mism) for i in (40, 41, 42, 43, 44)))
ok("live copy audit: prints competition, both teams with ids for each finding", all(("home:" in x and "away:" in x and "team id" in x) for x in mism))
ok("live copy audit is read-only", all(c[0] == "select" for c in cl.store.calls[calls0:]) and snap(cl.store) == before)

# plan only: prints every row, writes nothing, not even a job_runs row
cl.logs.clear()
calls0 = len(cl.store.calls)
ok("plan-only run succeeds", jobs.run_repair(cl, plan_only=True) is True)
ptext = "\n".join(cl.logs)
ok("plan-only writes nothing (select calls only, no job_runs row, tables identical)", all(c[0] == "select" for c in cl.store.calls[calls0:])
   and snap(cl.store) == before and len(cl.store.t["job_runs"]) == jr0)
for needle, label in (("PLAN 1 ", "numbered plan lines"), ("clear_odds    team 62 'AS Roma': odds_api_name 'Romania'", "AS Roma Romania cleared"),
                      ("clear_odds    team 29 'Lille OSC': odds_api_name 'Lillestrom'", "Lille Lillestrom cleared"),
                      ("PLAN SUMMARY:", "summary"), ("PLAN ONLY: nothing was written", "plan-only banner")):
    ok("plan output has " + label, needle in ptext)
plan = identity.plan_repair(cl, jobs.Teams(cl.store), {})
acts = sorted((a["action"], a.get("team") or a.get("fixture")) for a in plan if a["action"] != "unresolved")
ok("Lille's odds-created Champions League fixture is reported unresolved, not changed", [(a["team"], a["fixture"]) for a in plan if a["action"] == "unresolved"] == [(29, 14)])
expected = sorted([("clear_odds_name", 62), ("clear_odds_name", 29), ("repoint_fixture", 1), ("repoint_fixture", 4),
                   ("set_flag", 40), ("set_flag", 41), ("set_flag", 42), ("set_flag", 43), ("set_flag", 44),
                   ("delete_derived", 1), ("delete_derived", 4)])
ok("the plan is exactly: 2 names cleared, 2 fixtures re-pointed, 5 flags set, 2 fixtures' derived rows deleted", acts == expected, acts)
rp = {a["fixture"]: a for a in plan if a["action"] == "repoint_fixture"}
ok("fixture 1 goes to national Romania (63), fixture 4 to a new club Lillestrom", rp[1]["to"] == 63 and rp[4]["to"] is None and rp[4]["to_name"] == "Lillestrom" and rp[4]["to_kind"] == "club")

# apply
rec = identity.repair(cl, jobs.Teams)
after = snap(cl.store)
bt = {x["id"]: x for x in before["teams"]}
at = {x["id"]: x for x in after["teams"]}
chg_t = sorted(i for i in at if i in bt and at[i] != bt[i])
new_t = sorted(set(at) - set(bt))
ok("apply changes only teams 29, 62, 40, 41, 42, 43, 44 and adds one team", chg_t == [29, 40, 41, 42, 43, 44, 62] and len(new_t) == 1, (chg_t, new_t))
ok("AS Roma stays a club with fd 100 and no odds name; Lille keeps fd 524", at[62]["odds_api_name"] is None and at[62]["football_data_id"] == 100 and at[62]["is_national"] is False
   and at[29]["odds_api_name"] is None and at[29]["football_data_id"] == 524)
ok("the five clubs are now clubs", all(at[i]["is_national"] is False for i in (40, 41, 42, 43, 44)))
ok("the new team is the club Lillestrom with its Odds API name", at[new_t[0]]["name"] == "Lillestrom" and at[new_t[0]]["odds_api_name"] == "Lillestrom" and at[new_t[0]]["is_national"] is False)
bf = {x["id"]: x for x in before["fixtures"]}
af = {x["id"]: x for x in after["fixtures"]}
ok("apply changes only fixtures 1 and 4", sorted(i for i in af if af[i] != bf[i]) == [1, 4])
ok("fixture 1 is Bosnia & Herzegovina v Romania; fixture 4 is Lillestrom v Rosenborg", (af[1]["home_team_id"], af[1]["away_team_id"]) == (64, 63) and af[4]["home_team_id"] == new_t[0] and af[4]["away_team_id"] == 46)
ok("only fixtures 1 and 4 lose forecasts and snapshots", sorted({f["fixture_id"] for f in before["forecasts"]} - {f["fixture_id"] for f in after["forecasts"]}) == [1, 4]
   and sorted({f["fixture_id"] for f in before["odds_snapshots"]} - {f["fixture_id"] for f in after["odds_snapshots"]}) == [1, 4])
cl.logs.clear()
ok("audit after the apply has no kind mismatches and no unrelated odds names", not [x for x in identity.audit(cl) if "KIND_MISMATCH" in x or "ODDS_NAME_UNRELATED" in x])
plan2 = identity.plan_repair(cl, jobs.Teams(cl.store), {})
ok("second plan is empty (idempotent)", plan2 == [], plan2)

# variant: the Romania national row does not exist yet
cl2 = live_copy()
cl2.store.t["teams"] = [x for x in cl2.store.t["teams"] if x["id"] != 63]
p2 = identity.plan_repair(cl2, jobs.Teams(cl2.store), {})
r1_ = next(a for a in p2 if a["action"] == "repoint_fixture" and a["fixture"] == 1)
ok("without a Romania row the plan creates it as a national team", r1_["to"] is None and r1_["to_kind"] == "national" and r1_["to_name"] == "Romania")

# a team with a real double life (plays in a league and a national competition) is re-pointed, not re-flagged
cl3 = live_copy()
for f in cl3.store.t["fixtures"]:
    if f["id"] == 5:
        f["odds_api_id"] = "t1"
cl3.store.t["fixtures"].append({"id": 99, "competition_id": next(c["id"] for c in cl3.store.t["competitions"] if c["name"] == "UEFA Nations League"),
                                "home_team_id": 40, "away_team_id": 64, "kickoff_at": t(5), "status": "scheduled", "odds_api_id": "n9", "football_data_id": None})
p3 = identity.plan_repair(cl3, jobs.Teams(cl3.store), {"t1": ("Turkey", "Fenerbahce")})
ok("a team in both club and national competitions is never re-flagged; its fixtures are re-pointed",
   not [a for a in p3 if a["action"] == "set_flag" and a["team"] == 40]
   and {a["fixture"] for a in p3 if a["action"] == "repoint_fixture" and a["from"] == 40} == {5}, [a for a in p3 if a["action"] in ("set_flag", "repoint_fixture")])


# ---------------------------------------------------------------- regression: Lille / Lillestrom after the first repair (live, 17 Nov)
class EventsOnly:
    """Odds API stand-in: only the free /events call, listing the upcoming Eliteserien event."""
    last_cost, remaining = 0, 400

    def events(self, sport):
        return [{"id": "6c5dd9f62aa1de9bd0da603891428bce", "home": "Sarpsborg FK", "away": "Lillestrom"}] if sport == "soccer_norway_eliteserien" else []


def lille_state():
    c = live_copy()
    identity.repair(c, jobs.Teams)                               # the first repair, which cleared the names
    st = c.store
    club = next(x for x in st.t["teams"] if x["name"] == "Lillestrom")
    st.t["teams"].append({"id": 255, "name": "Sarpsborg FK", "football_data_id": None, "odds_api_name": "Sarpsborg FK", "is_national": False})
    el = next(x["id"] for x in st.t["competitions"] if x["name"] == "Eliteserien")
    st.t["fixtures"].append({"id": 224, "competition_id": el, "home_team_id": 255, "away_team_id": 29, "kickoff_at": t(130), "status": "scheduled",
                             "odds_api_id": "6c5dd9f62aa1de9bd0da603891428bce", "football_data_id": None})
    st.t["odds_snapshots"].append({"id": 3224, "fixture_id": 224, "bookmaker": "market"})
    st.t["forecasts"].append({"id": 4224, "fixture_id": 224, "kind": "blend", "odds_snapshot_id": 3224})
    c.store.calls.clear()
    c.logs.clear()
    return c, club


lc, lill = lille_state()
a_ = identity.audit(lc)
ok("state before: audit shows exactly the two live findings, MULTI_LEAGUE for Lille and POSSIBLE_DUPLICATE Lille ~ Lillestrom", len(a_) == 2
   and any("MULTI_LEAGUE" in x and "Lille OSC" in x for x in a_) and any("POSSIBLE_DUPLICATE" in x and "Lillestrom" in x for x in a_), a_)
ok("state before: the plan without events says nothing changes except an UNRESOLVED line with the manual action",
   [a["action"] for a in identity.plan_repair(lc, jobs.Teams(lc.store), {})] == ["unresolved"]
   and "ODDS_API_KEY" in identity.plan_repair(lc, jobs.Teams(lc.store), {})[0]["why"] and "fixture 224" in identity.plan_repair(lc, jobs.Teams(lc.store), {})[0]["why"])
lc.odds = EventsOnly()
lc.logs.clear()
snap_before = len(lc.store.t["teams"])
pl = identity.plan_repair(lc, jobs.Teams(lc.store), {"6c5dd9f62aa1de9bd0da603891428bce": ("Sarpsborg FK", "Lillestrom")})
ok("with the event list the plan re-points fixture 224 away team Lille -> existing Lillestrom row, deletes its derived rows, nothing else",
   [(a["action"], a.get("fixture")) for a in pl] == [("repoint_fixture", 224), ("delete_derived", 224)] and pl[0]["to"] == lill["id"] and not pl[0]["new_team"], pl)
rec = identity.repair(lc, jobs.Teams)
fx224 = next(f for f in lc.store.t["fixtures"] if f["id"] == 224)
ok("repair uses the event list (free call), points fixture 224 at the Lillestrom row with odds_api_name 'Lillestrom', creates no team",
   fx224["away_team_id"] == lill["id"] and lill["odds_api_name"] == "Lillestrom" and len(lc.store.t["teams"]) == snap_before and fx224["home_team_id"] == 255)
ok("forecasts were deleted before snapshots (the guard of the live database would refuse the reverse)",
   rec["deleted_forecasts"] == 1 and rec["deleted_snapshots"] == 1 and [c[1] for c in lc.store.calls if c[0] == "delete"] == ["forecasts", "odds_snapshots"], lc.store.calls)
lc.logs.clear()
a2 = identity.audit(lc)
ok("audit on the repaired copy is clean: no findings", a2 == [], a2)
ok("no orphan team: every team is used by a fixture", all(any(x in (f["home_team_id"], f["away_team_id"]) for f in lc.store.t["fixtures"]) for x in [r["id"] for r in lc.store.t["teams"]]))
ok("a further plan is empty", identity.plan_repair(lc, jobs.Teams(lc.store), {"6c5dd9f62aa1de9bd0da603891428bce": ("Sarpsborg FK", "Lillestrom")}) == [])
# the guard in the stand-in store really refuses the wrong order
lc2, _ = lille_state()
try:
    lc2.store.delete("odds_snapshots", {"fixture_id": "eq.224"})
    guard = False
except store.StoreError:
    guard = True
ok("the in-memory store refuses to delete a snapshot that a forecast still references", guard)


# ---------------------------------------------------------------- L-5: a fixture with bets is never re-pointed or detached
cb = live_copy()
cb.store.t["bet_legs"] = [{"id": 1, "bet_id": "b1", "fixture_id": 1}, {"id": 2, "bet_id": "b1", "fixture_id": 7}]
before_b = snap(cb.store)
pb = identity.plan_repair(cb, jobs.Teams(cb.store), {})
acts_b = sorted((a["action"], a.get("team") or a.get("fixture")) for a in pb if a["action"] != "unresolved")
ok("with a bet on fixture 1 the plan lists it as MANUAL and does not re-point it or delete its derived rows",
   ("manual_has_bets", 1) in acts_b and ("repoint_fixture", 1) not in acts_b and ("delete_derived", 1) not in acts_b, acts_b)
ok("fixture 4 (no bets) is still re-pointed and cleaned", ("repoint_fixture", 4) in acts_b and ("delete_derived", 4) in acts_b)
ok("the plan text says MANUAL with the intended change", any("MANUAL" in x and "fixture 1 " in x and "AS Roma" in x and "Romania" in x for x in identity.format_plan(pb)))
identity.repair(cb, jobs.Teams)
after_b = snap(cb.store)
fb1 = {x["id"]: x for x in after_b["fixtures"]}
fb0 = {x["id"]: x for x in before_b["fixtures"]}
ok("apply leaves fixture 1 (bet) exactly as it was, with its forecasts and snapshots; fixture 4 changed", fb1[1] == fb0[1] and fb1[4] != fb0[4]
   and any(f["fixture_id"] == 1 for f in after_b["forecasts"]) and any(f["fixture_id"] == 1 for f in after_b["odds_snapshots"]))
ok("a flag change on a team with a bet on an unrelated-kind fixture is unaffected (team-level), fixture 7 unchanged", fb1[7] == fb0[7])
# detach: an attached Odds API event with other names, on a fixture with a bet
cd = live_copy()
cd.store.t["fixtures"].append({"id": 70, "competition_id": next(c["id"] for c in cd.store.t["competitions"] if c["name"] == "Serie A"), "home_team_id": 62, "away_team_id": 31,
                               "kickoff_at": t(60), "status": "scheduled", "odds_api_id": "x70", "football_data_id": 7070})
evn = {"x70": ("Lazio", "Torino")}
pd0 = identity.plan_repair(cd, jobs.Teams(cd.store), evn)
ok("without bets a mismatching attached event is detached", ("detach_event", 70) in [(a["action"], a.get("fixture")) for a in pd0])
cd.store.t["bet_legs"] = [{"id": 9, "bet_id": "b2", "fixture_id": 70}]
pd1 = identity.plan_repair(cd, jobs.Teams(cd.store), evn)
ok("with a bet it is MANUAL, not detached", ("manual_has_bets", 70) in [(a["action"], a.get("fixture")) for a in pd1] and ("detach_event", 70) not in [(a["action"], a.get("fixture")) for a in pd1])

# CLI guards
env = {k: v for k, v in os.environ.items() if k not in ("SUPABASE_URL", "SUPABASE_SERVICE_ROLE_KEY", "ODDS_API_KEY", "FOOTBALL_DATA_KEY")}
import subprocess  # noqa: E402
run_py = os.path.join(HERE, "run.py")
r1 = subprocess.run([sys.executable, "-B", "-I", run_py, "repair", "--dry-run"], capture_output=True, text=True, env=env)
ok("repair without --confirm=repair refuses (exit 2)", r1.returncode == 2 and "--confirm=repair" in r1.stdout)
r2 = subprocess.run([sys.executable, "-B", "-I", run_py, "repair", "--dry-run", "--confirm=repair"], capture_output=True, text=True, env=env)
r2b = subprocess.run([sys.executable, "-B", "-I", run_py, "repair", "--dry-run", "--plan-only"], capture_output=True, text=True, env=env)
ok("repair --plan-only needs no confirm and prints the plan", r2b.returncode == 0 and "PLAN SUMMARY" in r2b.stdout, r2b.stdout[-300:] + r2b.stderr[-300:])
ok("repair with --confirm=repair runs on sample data", r2.returncode == 0, r2.stdout[-300:] + r2.stderr[-300:])
r3 = subprocess.run([sys.executable, "-B", "-I", run_py, "audit", "--dry-run"], capture_output=True, text=True, env=env)
ok("audit --dry-run exits 0 on the sample data and lists fixtures", r3.returncode == 0 and "AUDIT:" in r3.stdout and "fixture " in r3.stdout, r3.stdout[-300:])

print("TESTS: %d failed" % len(FAILS))
sys.exit(1 if FAILS else 0)
