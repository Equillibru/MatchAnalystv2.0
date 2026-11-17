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
ok("audit flags the kind mismatch on the Nations League fixture", "KIND_MISMATCH(away is club in a international competition)" in text)
ok("audit flags AS Roma's odds_api_name 'Romania' as unrelated", "ODDS_NAME_UNRELATED" in text and "'Romania'" in text)
ok("audit lists every fixture with name, football_data_id, odds name, kind and competition", text.count("fixture ") >= len(st.t["fixtures"]) and "NATIONAL" in text and "club" in text and "(international)" in text)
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
ok("a second repair changes nothing", not rec2["repointed"] and not rec2["odds_name_cleared"] and rec2["deleted_forecasts"] == 0 and len(st.t["teams"]) == n_t, rec2)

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

# CLI guards
env = {k: v for k, v in os.environ.items() if k not in ("SUPABASE_URL", "SUPABASE_SERVICE_ROLE_KEY", "ODDS_API_KEY", "FOOTBALL_DATA_KEY")}
import subprocess  # noqa: E402
run_py = os.path.join(HERE, "run.py")
r1 = subprocess.run([sys.executable, "-B", "-I", run_py, "repair", "--dry-run"], capture_output=True, text=True, env=env)
ok("repair without --confirm=repair refuses (exit 2)", r1.returncode == 2 and "--confirm=repair" in r1.stdout)
r2 = subprocess.run([sys.executable, "-B", "-I", run_py, "repair", "--dry-run", "--confirm=repair"], capture_output=True, text=True, env=env)
ok("repair with --confirm=repair runs on sample data", r2.returncode == 0, r2.stdout[-300:] + r2.stderr[-300:])
r3 = subprocess.run([sys.executable, "-B", "-I", run_py, "audit", "--dry-run"], capture_output=True, text=True, env=env)
ok("audit --dry-run exits 0 on the sample data and lists fixtures", r3.returncode == 0 and "AUDIT:" in r3.stdout and "fixture " in r3.stdout, r3.stdout[-300:])

print("TESTS: %d failed" % len(FAILS))
sys.exit(1 if FAILS else 0)
