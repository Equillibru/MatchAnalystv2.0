"""Offline tests for the API-Football source. Run: python3 -B -I model/server/test_apifootball.py
No network, no database, no secret. Responses are hand-written in the documented shapes (offline.py); see API_FOOTBALL_PLAN.md for what is confirmed."""
import datetime as dt
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.dirname(HERE))
from server import apifjobs, apifootball as af, crests, forecast as fc, jobs, markets, offline, providers, seed, store, util  # noqa: E402

FAILS = []
NOW = dt.datetime(2026, 11, 20, 10, 0, tzinfo=dt.timezone.utc)
ENGINE, ALIASES = seed.load_engine()
KEY = "SECRETKEY-af-123456"


def ok(name, cond, extra=""):
    print(("PASS " if cond else "FAIL ") + name + ((" " + str(extra)) if (extra and not cond) else ""))
    if not cond:
        FAILS.append(name)


def ctx_with(http=None, primary="legacy", full=True, guard=af.GUARD_USED, key=KEY):
    clock = {"t": NOW}
    http = http or offline.FakeHttp(NOW)
    st = store.MemoryStore(lambda: clock["t"])
    logs = []
    util.SECRETS.add(key)
    ctx = jobs.Ctx(st, lambda: clock["t"], providers.FootballData("k-fd-123456", http.get, lambda s: None),
                   providers.OddsApi("k-odds-123456", http.get, lambda s: None), ENGINE, ALIASES, log=logs.append, full=full,
                   apif=af.Client(key, http.get, lambda s: None, guard=guard, pace=0), primary=primary)
    ctx.http, ctx.logs, ctx.clock = http, logs, clock
    return ctx


def tx(responses):
    """transport returning scripted (status, headers, body) in order; records calls."""
    calls = []

    def get(url, headers=None):
        calls.append((url, headers))
        r = responses[min(len(calls) - 1, len(responses) - 1)]
        return r if isinstance(r, tuple) else (200, {}, json.dumps(r))
    get.calls = calls
    return get


# ---------------------------------------------------------------- envelope, errors, rate-limit headers
env = lambda resp=(), errors=(), paging=None: {"get": "x", "errors": list(errors) if not isinstance(errors, dict) else errors, "results": len(resp),
                                                "paging": paging or {"current": 1, "total": 1}, "response": list(resp)}
ok("classify: plan / token / rate / daily quota", [af.classify_errors(e)[0] for e in (
    {"plan": "Free plans do not have access to this season"}, {"token": "Error/Missing application key"},
    {"rateLimit": "Too many requests. Your rate limit is 300 requests per minute."},
    {"requests": "You have reached the request limit for the day"}, [])] == ["plan", "token", "rate", "quota", None])
g = tx([(200, {"x-ratelimit-requests-limit": "7500", "x-ratelimit-requests-remaining": "7123"}, json.dumps(env([{"a": 1}])))])
c = af.Client(KEY, g, lambda s: None, pace=0)
doc = c.request("fixtures", {"league": 39}, "af-fixtures")
ok("envelope: response returned, header counters read, key only in the header never in the URL",
   doc["response"] == [{"a": 1}] and c.limit == 7500 and c.remaining == 7123 and c.used_today == 377
   and KEY not in g.calls[0][0] and g.calls[0][1]["x-apisports-key"] == KEY and g.calls[0][0].startswith(af.BASE + "fixtures?league=39"))
for kind, errs in (("token", {"token": "Error/Missing application key. Go to https://www.api-football.com/documentation-v3 to learn how to get your API application key. %s" % KEY}),
                   ("plan", {"plan": "Free plans do not have access to this season, try from 2021 to 2023."})):
    c2 = af.Client(KEY, tx([env(errors=errs)]), lambda s: None, pace=0)
    try:
        c2.request("fixtures")
        ok("error %s raises" % kind, False)
    except af.ApiFootballError as e:
        ok("error %s raises ApiFootballError(kind) with the key scrubbed from the text" % kind, e.kind == kind and KEY not in str(e), str(e))
slept = []
g = tx([(429, {}, "{}"), env([1])])
c3 = af.Client(KEY, g, slept.append, pace=0)
ok("429 waits 20 s once and retries (both counted)", c3.request("odds")["response"] == [1] and slept == [20] and c3.requests == 2)
c4 = af.Client(KEY, tx([(0, {}, "network error: URLError")]), lambda s: None, pace=0)
try:
    c4.request("x")
except af.ApiFootballError as e:
    ok("network error is an ApiFootballError without a URL", e.kind == "network" and "http" not in str(e))
c5 = af.Client(KEY, tx([(200, {}, "<html>")]), lambda s: None, pace=0)
try:
    c5.request("x")
except af.ApiFootballError as e:
    ok("non-JSON body is a parse error", e.kind == "parse")
pg = tx([env([{"fixture": {"id": 1}}], paging={"current": 1, "total": 3}), env([{"fixture": {"id": 2}}], paging={"current": 2, "total": 3}),
         env([{"fixture": {"id": 3}}], paging={"current": 3, "total": 3})])
cp = af.Client(KEY, pg, lambda s: None, pace=0)
ok("pages follows paging.total", [i["fixture"]["id"] for i in cp.pages("odds", {"league": 1}, "af-odds")] == [1, 2, 3] and "page=3" in pg.calls[2][0])

# ---------------------------------------------------------------- budget guard
g = tx([env([])])
cg = af.Client(KEY, g, lambda s: None, used_before=6498, guard=6500, pace=0)
cg.request("a"), cg.request("b")
try:
    cg.request("c")
    ok("guard stops at 6500 used (2 logged before + this run)", False)
except af.BudgetGuard:
    ok("guard stops at 6500 used (2 logged before + this run), no request sent after", len(g.calls) == 2)
g = tx([(200, {"x-ratelimit-requests-limit": "7500", "x-ratelimit-requests-remaining": "900"}, json.dumps(env([])))])
ch = af.Client(KEY, g, lambda s: None, pace=0)
ch.request("a")
try:
    ch.request("b")
    ok("guard follows the provider's own counter (7500 - 900 = 6600 used)", False)
except af.BudgetGuard:
    ok("guard follows the provider's own counter (7500 - 900 = 6600 used)", len(g.calls) == 1)
cq = af.Client(KEY, tx([env(errors={"requests": "You have reached the request limit for the day"})]), lambda s: None, pace=0)
try:
    cq.request("a")
except af.BudgetGuard:
    pass
try:
    cq.request("b")
    ok("daily quota error exhausts the client", False)
except af.BudgetGuard:
    ok("daily quota error exhausts the client", cq.exhausted and cq.requests == 1)
c6 = ctx_with(guard=3)
c6.store.insert("competitions", [{"name": "Premier League", "country": "England", "football_data_code": "PL", "is_active": True, "id": 1}])
res = apifjobs.ingest_fixtures(c6, c6.store.select("competitions", {}), jobs.Teams(c6.store))
ok("a tripped guard makes ingest report the competition as not read (football-data.org fallback)", res == set() and c6.stats.get("af_errors") == 1, (res, c6.stats))
ok("used_today reads api_spend_log rows of today only", (lambda st: (st.insert("api_spend_log", [{"provider": "api_football", "purpose": "af-odds", "requests": 40},
   {"provider": "api_football", "purpose": "af-odds", "requests": 2, "created_at": "2026-11-19T10:00:00Z"}, {"provider": "the_odds_api", "purpose": "x", "requests": 9}]),
   apifjobs.used_today(st, NOW))[1])(store.MemoryStore(lambda: NOW)) == 40)

# ---------------------------------------------------------------- fixtures parsing
S = offline.af_sample(NOW)
fx = af.parse_fixtures(S["fixtures"][39] + S["fixtures"][144])
by = {m["af_id"]: m for m in fx}
ok("FT: 90-minute score from score.fulltime, regular_time", (by[9001]["status"], by[9001]["hg"], by[9001]["ag"], by[9001]["score_basis"]) == ("finished", 2, 1, "regular_time"))
ok("AET: fulltime (3-1) not goals (4-2)", (by[9102]["hg"], by[9102]["ag"], by[9102]["score_basis"]) == (3, 1, "regular_time"))
ok("NS: scheduled, no score, logo and ids carried", by[9002]["status"] == "scheduled" and by[9002]["hg"] is None and by[9002]["home"]["logo"].startswith("https://media.api-sports.io/")
   and by[9002]["home"]["af_id"] == 40 and by[9002]["kickoff"] == NOW + dt.timedelta(hours=30))
mk_fx = lambda short, ft, goals: [dict(offline._af_fx(1, 39, 2026, NOW, short, (1, "A"), (2, "B"), ft, goals))]
ok("FT where goals disagree with fulltime: no score basis", af.parse_fixtures(mk_fx("FT", (1, 0), (2, 0)))[0]["score_basis"] is None)
ok("PEN uses fulltime", af.parse_fixtures(mk_fx("PEN", (1, 1), (1, 1)))[0]["score_basis"] == "regular_time")
ok("FT without fulltime numbers: no basis", af.parse_fixtures(mk_fx("FT", None, None))[0]["score_basis"] is None)
ok("AWD maps to awarded, PST postponed, ABD abandoned, TBD flagged, unknown status skipped",
   [af.parse_fixtures(mk_fx(s, None, None))[0]["status"] for s in ("AWD", "PST", "ABD")] == ["awarded", "postponed", "abandoned"]
   and af.parse_fixtures(mk_fx("TBD", None, None))[0]["tbd"] and af.parse_fixtures(mk_fx("ZZZ", None, None)) == [])
ok("a fixture without team ids is skipped", af.parse_fixtures([{"fixture": {"id": 5, "timestamp": 1}, "teams": {"home": {}, "away": {}}}]) == [])
ok("season from /leagues current flag", af.parse_current_season([{"seasons": [{"year": 2025, "current": False}, {"year": 2026, "current": True}]}]) == 2026
   and af.parse_current_season([]) is None)

# ---------------------------------------------------------------- odds extraction
od = {o["af_id"]: o for o in af.parse_odds(S["odds"][39])}
pin = od[9002]["books"]["pinnacle"]
ok("1X2 Home/Draw/Away", pin["h2h"] == (2.6, 3.7, 2.6))
ok("double chance values map Home/Draw=1X, Home/Away=12, Draw/Away=X2", pin["dc"] == {"1X": 1.5, "12": 1.3, "X2": 1.5})
ok("BTTS yes/no", pin["btts"] == (1.8, 2.0))
ok("over/under keeps the lines 1.5 and 2.5 only (2.25 and first-half bets ignored)", sorted(pin["totals"]) == [1.5, 2.5] and pin["totals"][2.5] == (1.85, 2.02))
bk = af.book_markets({"name": "X", "bets": [
    {"name": "Goals Over/Under", "values": [{"value": "Over %s" % l, "odd": "1.9"} for l in (0.5, 1.5, 2.5, 3.5, 4.5, 5.5, 6.5, 0.75)] +
     [{"value": "Under %s" % l, "odd": "1.9"} for l in (0.5, 1.5, 2.5, 3.5, 4.5, 5.5, 6.5, 0.75)]},
    {"name": "Double Chance", "values": [{"value": "Home/Draw", "odd": "1.2"}, {"value": "Home/Away", "odd": "1.2"}]},
    {"name": "Match Winner", "values": [{"value": "Home", "odd": "1.0"}, {"value": "Draw", "odd": "3"}, {"value": "Away", "odd": "x"}]},
    {"name": "Both Teams Score - First Half", "values": [{"value": "Yes", "odd": "2"}, {"value": "No", "odd": "2"}]}]})
ok("lines 0.5 to 4.5 only; incomplete double chance, 1X2 with a price <= 1 or not a number, and first-half BTTS are dropped",
   sorted(bk["totals"]) == [0.5, 1.5, 2.5, 3.5, 4.5] and bk["dc"] is None and bk["h2h"] is None and bk["btts"] is None)
mk = markets.build_market_books(od[9002]["books"])
ok("pinnacle basis: payout odds are Pinnacle's own for every market", mk["basis"] == "pinnacle" and mk["prices"]["match_result"] == {"1": 2.6, "X": 3.7, "2": 2.6}
   and mk["prices"]["double_chance"] == {"1X": 1.5, "12": 1.3, "X2": 1.5} and mk["prices"]["btts"] == {"yes": 1.8, "no": 2.0}
   and mk["prices"]["total_goals"]["2.5"] == {"over": 1.85, "under": 2.02})
ok("probabilities: 1X2 sums to 1, double chance to 2 (overlapping outcomes), each below 1, btts/over-under to 1",
   abs(sum(mk["probs"]["match_result"].values()) - 1) < 1e-12 and abs(sum(mk["probs"]["double_chance"].values()) - 2) < 1e-12
   and all(0 < v < 1 for v in mk["probs"]["double_chance"].values()) and abs(sum(mk["probs"]["btts"].values()) - 1) < 1e-12
   and abs(sum(mk["probs"]["total_goals"]["2.5"].values()) - 1) < 1e-12)
ok("de-vigged probability below the implied one", mk["probs"]["match_result"]["1"] < 1 / 2.6)
mb = markets.build_market_books({o_: v for o_, v in af.parse_odds(S["odds"][144])[0]["books"].items()})
ok("no Pinnacle, 4 bookmakers: median basis, lower-median payout is a price someone offered", mb["basis"] == "median" and mb["prices"]["match_result"]["1"] == 1.60
   and mb["prices"]["btts"]["yes"] == 1.7 and set(mb["prices"]) == {"match_result", "double_chance", "btts", "total_goals"}, mb["prices"])
thin = {k: v for k, v in list(af.parse_odds(S["odds"][144])[0]["books"].items())[:2]}
ok("two bookmakers and no Pinnacle: no market row", markets.build_market_books(thin) is None)
books = af.parse_odds(S["odds"][144])[0]["books"]
npin = {"pinnacle": dict(books["bet365"], dc=None, btts=None)}     # a Pinnacle entry without double chance and BTTS
npin.update({k: v for k, v in books.items() if k != "bet365"})
mn = markets.build_market_books(dict(npin, bet365=books["bet365"]))
ok("per-market rule: Pinnacle lacks double chance, the other bookmakers (>= 3) supply it", mn["basis"] == "pinnacle" and "double_chance" in mn["prices"] and "btts" in mn["prices"])
ok("market hash is stable and moves with a price", markets.build_market_books(od[9002]["books"])["hash"] == mk["hash"]
   and markets.build_market_books({"pinnacle": dict(pin, h2h=(2.7, 3.7, 2.6))})["hash"] != mk["hash"])
ok("the legacy Odds API build_market is untouched (same prices and hash)", markets.build_market(providers.parse_odds_events(json.dumps(offline.sample(NOW)["soccer_epl/odds"]))[0])["prices"]["match_result"]["1"] == 2.6)

# ---------------------------------------------------------------- identity
def world(national=False, fd_code="PL", name="Premier League", extra_teams=(), extra_fx=()):
    c = ctx_with()
    comp = c.store.insert("competitions", {"name": name, "country": "x", "football_data_code": fd_code, "is_active": True, "is_international": national})[0]
    tid = {}
    for nm, nat in extra_teams:
        tid[nm] = c.store.insert("teams", {"name": nm, "is_national": nat})[0]["id"]
    for h, a, hrs in extra_fx:
        c.store.insert("fixtures", {"competition_id": comp["id"], "home_team_id": tid[h], "away_team_id": tid[a], "kickoff_at": util.iso(NOW + dt.timedelta(hours=hrs))})
    return c, comp, tid


def run_map(c, comp, items, commit=True):
    teams = jobs.Teams(c.store)
    fixtures = jobs.load_fixtures(c, NOW - dt.timedelta(days=5))
    return apifjobs.process_fixtures(c, comp, af.parse_fixtures(items), teams, fixtures, commit)


one = lambda fid, h, a, hrs, league=39: offline._af_fx(fid, league, 2026, NOW + dt.timedelta(hours=hrs), "NS", h, a)
c, comp, tid = world(extra_teams=[("AS Roma", False), ("SS Lazio", False)], extra_fx=[("AS Roma", "SS Lazio", 30)])
r = run_map(c, comp, [one(1, (100, "Roma"), (101, "Lazio"), 30)])
fxr = c.store.t["fixtures"][0]
ok("exact normalised names + kickoff: attached, fixture and both teams bound", r["matched_pair"] == 1 and fxr["api_football_id"] == 1
   and {t["name"]: t.get("api_football_id") for t in c.store.t["teams"]} == {"AS Roma": 100, "SS Lazio": 101}, c.store.t["teams"])
r2 = run_map(c, comp, [one(1, (100, "Roma"), (101, "Lazio"), 31)])
ok("a bound fixture is found by api id (even with a new kickoff), nothing new is created", r2["matched_id"] == 1 and len(c.store.t["fixtures"]) == 1)
# negative cases
c, comp, tid = world(name="Serie A", fd_code="SA", extra_teams=[("AS Roma", False), ("SS Lazio", False), ("Romania", True)], extra_fx=[("AS Roma", "SS Lazio", 30)])
r = run_map(c, comp, [one(2, (777, "Romania"), (101, "Lazio"), 30)])
ok("Romania (national) never becomes AS Roma: unmatched, nothing attached or created", r["unmatched"] == 1 and c.store.t["fixtures"][0].get("api_football_id") is None
   and len(c.store.t["teams"]) == 3 and all(t.get("api_football_id") is None for t in c.store.t["teams"]))
cn, compn, tidn = world(name="UEFA Nations League", fd_code=None, national=True, extra_teams=[("AS Roma", False), ("Romania", True), ("Bosnia & Herzegovina", True)])
r = run_map(cn, compn, [one(3, (777, "Romania"), (888, "Bosnia & Herzegovina"), 40, 5)])
fx_ = cn.store.t["fixtures"]
ok("national competition: AF 'Romania' resolves to the national row, creates the fixture; the club row is untouched",
   r["created"] == 1 and len(fx_) == 1 and fx_[0]["home_team_id"] == tidn["Romania"] and fx_[0]["away_team_id"] == tidn["Bosnia & Herzegovina"]
   and next(t for t in cn.store.t["teams"] if t["name"] == "AS Roma").get("api_football_id") is None)
cn2, compn2, _ = world(name="UEFA Nations League", fd_code=None, national=True, extra_teams=[("AS Roma", False)])
r = run_map(cn2, compn2, [one(4, (100, "Roma"), (888, "Bosnia & Herzegovina"), 40, 5)])
ok("AF 'Roma' in a national competition is not the club row (kind guard); a new national team 'Roma' is created instead",
   next(t for t in cn2.store.t["teams"] if t["name"] == "AS Roma").get("api_football_id") is None
   and any(t["name"] == "Roma" and t["is_national"] for t in cn2.store.t["teams"]))
cp_, compp, _ = world(name="Serie A", fd_code="SA", extra_teams=[("AS Roma", False), ("SS Lazio", False)], extra_fx=[("AS Roma", "SS Lazio", 30)])
r = run_map(cp_, compp, [one(5, (100, "Romania"), (101, "Lazio"), 30)])
ok("a prefix look-alike (Romania v Roma) is not matched in a club competition", r["unmatched"] == 1 and cp_.store.t["fixtures"][0].get("api_football_id") is None)
# ambiguity and windows
ca, compa, _ = world(extra_teams=[("AS Roma", False), ("SS Lazio", False)], extra_fx=[("AS Roma", "SS Lazio", 30), ("AS Roma", "SS Lazio", 31)])
r = run_map(ca, compa, [one(6, (100, "Roma"), (101, "Lazio"), 30)])
ok("two database fixtures fit: attached to none, MANUAL line", r["ambiguous"] == 1 and all(f.get("api_football_id") is None for f in ca.store.t["fixtures"])
   and any("attached to none" in m for m in ca.manual))
cw, compw, _ = world(extra_teams=[("AS Roma", False), ("SS Lazio", False)], extra_fx=[("AS Roma", "SS Lazio", 30)])
r = run_map(cw, compw, [one(7, (100, "Roma"), (101, "Lazio"), 36)])
ok("kickoff 6 h apart: not attached, not created twice, MANUAL", r["unmatched"] == 1 and len(cw.store.t["fixtures"]) == 1
   and cw.store.t["fixtures"][0].get("api_football_id") is None and any("not created" in m for m in cw.manual), cw.manual)
cd, compd, _ = world(extra_teams=[("AS Roma", False), ("SS Lazio", False)], extra_fx=[("AS Roma", "SS Lazio", 30)])
cd.store.update("teams", {"name": "eq.AS Roma"}, {"api_football_id": 555})
r = run_map(cd, compd, [one(8, (100, "Roma"), (101, "Lazio"), 30)])
ok("a team already bound to another API-Football id is never re-bound", r["matched_pair"] == 0 and cd.store.t["fixtures"][0].get("api_football_id") is None)
cf, compf, _ = world(extra_teams=[("Arsenal FC", False)])
r = run_map(cf, compf, [one(9, (42, "Arsenal"), (49, "Chelsea"), 30)])
ok("a football-data.org competition creates neither teams nor fixtures from API-Football", r["unmatched"] == 1 and len(cf.store.t["teams"]) == 1 and not cf.store.t.get("fixtures"))
cb, compb, _ = world(name="Belgian Pro League", fd_code=None)
r = run_map(cb, compb, [one(10, (569, "Club Brugge KV"), (554, "RSC Anderlecht"), 26, 144)])
ok("a competition without football-data.org code creates teams (api id, logo) and the fixture", r["created"] == 1 and len(cb.store.t["teams"]) == 2
   and all(t["api_football_id"] and t["image_url"].startswith("https://media.api-sports.io/") for t in cb.store.t["teams"]) and cb.store.t["fixtures"][0]["api_football_id"] == 10)
cc, compc, _ = world(extra_teams=[("AS Roma", False), ("SS Lazio", False)], extra_fx=[("AS Roma", "SS Lazio", 30)])
r = run_map(cc, compc, [one(11, (100, "Roma"), (101, "Lazio"), 30)], commit=False)
ok("commit=False writes nothing", r["matched_pair"] == 1 and cc.store.t["fixtures"][0].get("api_football_id") is None
   and not any(op in ("update", "insert") for op, t in cc.store.calls if t in ("teams", "fixtures") and (op, t) not in [("insert", "teams"), ("insert", "fixtures"), ("insert", "competitions")]))
ctw, compt, _ = world(extra_teams=[("Union", False), ("Real Betis Balompié", False), ("Betis", False)], extra_fx=[("Union", "Real Betis Balompié", 30)])
r = run_map(ctw, compt, [one(12, (1, "Union"), (2, "Real Betis"), 30)])
ok("alias groups (oddsnames) attach 'Real Betis' to 'Real Betis Balompié'", r["matched_pair"] == 1, ctw.manual)

# ---------------------------------------------------------------- safe_crest and the app allow-list
good = "https://media.api-sports.io/football/teams/33.png"
ok("safe_crest accepts the API-Football image host", jobs.safe_crest(good) == good)
ok("safe_crest still rejects http, other hosts, look-alike hosts, userinfo, long and whitespace URLs",
   all(jobs.safe_crest(u) is None for u in ("http://media.api-sports.io/a.png", "https://evil.example/a.png", "https://media.api-sports.io.evil.example/a.png",
                                           "https://user@media.api-sports.io/a.png", "https://media.api-sports.io/" + "a" * 300, "https://media.api-sports.io/a b.png")))
ok("the app (APP_HOSTS today) does not load that host yet: host_rejected", crests.app_verdict(good) == "host_rejected")
ct = ctx_with()
ct.store.insert("teams", [{"name": "T1", "api_football_id": 42, "image_url": "https://crests.football-data.org/57.png", "is_national": False},
                          {"name": "T2", "api_football_id": 49, "image_url": None, "is_national": False}])
ct.store.insert("competitions", {"name": "Premier League", "country": "England", "is_active": True, "football_data_code": "PL"})
crests.refresh_apif(ct, overwrite=True)
tt = {t["name"]: t for t in ct.store.t["teams"]}
ok("apif crest refresh: an empty image gets the API-Football logo, a working football-data.org crest is not swapped for one the app cannot load (even with overwrite)",
   tt["T1"]["image_url"] == "https://crests.football-data.org/57.png" and tt["T2"]["image_url"] == "https://media.api-sports.io/football/teams/49.png")
crests.APP_HOSTS = ("crests.football-data.org", "media.api-sports.io")
crests.refresh_apif(ct, overwrite=False)
ok("host in the app list but no overwrite: the working crest stays", tt["T1"]["image_url"] == "https://crests.football-data.org/57.png")
crests.refresh_apif(ct, overwrite=True)
ok("once the app lists the host, overwrite moves the team to the API-Football image", tt["T1"]["image_url"] == "https://media.api-sports.io/football/teams/42.png")
crests.APP_HOSTS = ("crests.football-data.org",)

# ---------------------------------------------------------------- jobs end to end (sample data)
def seeded(primary="api_football", full=True, http=None):
    c = ctx_with(http=http, primary="legacy", full=True)
    jobs.run_ingest(c)
    c.primary, c.full = primary, full
    c.logs.clear()
    c.stats.clear()
    return c


c = seeded()
jobs.run_ingest(c)
fxs = c.store.t["fixtures"]
bound = [f for f in fxs if f.get("api_football_id")]
ok("primary run: fixtures of the sample are bound to API-Football ids", {f["api_football_id"] for f in bound} >= {9001, 9002, 9003, 9101, 9102}, [f.get("api_football_id") for f in fxs])
snaps = [s for s in c.store.t["odds_snapshots"] if s["fixture_id"] in {f["id"] for f in bound if f["api_football_id"] in (9002, 9003, 9101)}]
latest = {}
for s in snaps:
    latest[s["fixture_id"]] = s
ok("market rows carry double_chance, btts and goal lines; bookmaker 'market', source 'derived'", any("double_chance" in s["prices"] and "btts" in s["prices"]
   and "total_goals" in s["prices"] for s in snaps) and all(s["source"] == "derived" and s["bookmaker"] == "market" for s in snaps))
mf = [f for f in c.store.t["forecasts"] if f["kind"] == "market" and "double_chance" in f["market_probabilities"]]
ok("market forecast rows hold the double chance and btts probabilities", mf and all("btts" in f["market_probabilities"] for f in mf))
ok("covered competitions bought no Odds API odds in the primary run", not any("/odds?" in u and "the-odds-api" in u for u in c.http.calls[c.http.calls.index(next(u for u in c.http.calls if "api-sports" in u)):]))
spend = [r for r in c.store.t["api_spend_log"] if r["provider"] == "api_football"]
ok("api_spend_log rows with provider api_football, counts and remaining, no key", spend and sum(r["requests"] for r in spend) == c.apif.requests
   and all(KEY not in json.dumps(r) for r in spend) and all(r["purpose"].startswith("af-") for r in spend), spend)
ok("no log line holds the key", not any(KEY in l for l in c.logs))
# results
c = seeded()
g_ = c.store.t["fixtures"]
gk = next(f for f in g_ if f["home_team_id"] == next(t["id"] for t in c.store.t["teams"] if t["name"].startswith("Genk")))
c.store.update("fixtures", {"id": "eq.%s" % gk["id"]}, {"status": "scheduled", "home_goals": None, "away_goals": None, "result_source": None, "score_basis": None, "finished_at": None})
jobs.run_ingest(c)       # binds ids
c.store.update("fixtures", {"id": "eq.%s" % gk["id"]}, {"status": "scheduled", "home_goals": None, "away_goals": None, "result_source": None, "score_basis": None, "finished_at": None})
c.stats.clear()
jobs.run_results(c)
gk = next(f for f in c.store.t["fixtures"] if f["id"] == gk["id"])
ok("results run by id: AET match written with the 90-minute score 3-1, source api_football, settled", gk["status"] == "finished" and (gk["home_goals"], gk["away_goals"]) == (3, 1)
   and gk["score_basis"] == "regular_time" and gk["result_source"] == "api_football" and c.stats.get("settled_calls", 0) >= 1, (gk, c.stats))
ok("results run asked with fixtures?ids=", any("fixtures?ids=" in u for u in c.http.calls))
# fallback: API-Football down -> football-data.org still runs
class Down(offline.FakeHttp):
    def get(self, url, headers=None):
        if "api-sports.io" in url:
            self.calls.append(url)
            return 500, {}, "{}"
        return super().get(url, headers)
dn = Down(NOW)
c = ctx_with(http=dn, primary="api_football")
jobs.run_ingest(c)
ok("API-Football failing: football-data.org and The Odds API fill in (fixtures exist, attach-only is not set)", len(c.store.t["fixtures"]) >= 5 and c.stats.get("af_errors", 0) > 0
   and c.stats.get("fd_calls", 0) > 0 and not c.attach_only, c.stats)
ok("PRIMARY_SOURCE=api_football without a client falls back to the legacy path", (lambda cc: (setattr(cc, "apif", None), jobs.run_ingest(cc), cc.stats.get("fd_calls", 0) > 0)[2])(ctx_with(primary="api_football")))
c = ctx_with(primary="legacy")
jobs.run_ingest(c)
ok("default (legacy) makes no API-Football request at all", not any("api-sports" in u for u in c.http.calls) and c.apif.requests == 0)
# apif-ingest parts
c = ctx_with()
jobs.run_ingest(c)
c.stats.clear()
c.http.calls.clear()
apifjobs.run_apif_ingest(c, ("fixtures",))
ok("apif-ingest fixtures only: no /odds request, no market row from API-Football", not any("/odds" in u for u in c.http.calls) and c.stats.get("af_odds_calls", 0) == 0)
# audit is read-only
c = ctx_with()
jobs.run_ingest(c)
before = len(c.store.calls)
rows_before = {k: len(v) for k, v in c.store.t.items()}
ok_audit = apifjobs.audit(c, probe_fn=lambda u: {"skipped": "test"})
ops = {op for op, t in c.store.calls[before:]}
ok("apif-audit is read-only: selects only, no row added anywhere (not even api_spend_log)", ok_audit and ops <= {"select"} and {k: len(v) for k, v in c.store.t.items()} == rows_before, ops)
txt = "\n".join(c.logs)
ok("apif-audit reports matched/unmatched, logo hosts, quote coverage by market, requests", "matched" in txt and "logo hosts seen: {'media.api-sports.io'" in txt
   and "double_chance" in txt and "requests used by this run" in txt and "RESULT:" in txt, txt[-600:])
ok("no key in the audit log", KEY not in txt)
# the key never reaches a log even when the provider echoes it
class Echo(offline.FakeHttp):
    def get(self, url, headers=None):
        if "api-sports.io" in url:
            return 200, {}, json.dumps({"errors": {"token": "bad key " + headers["x-apisports-key"]}, "response": []})
        return super().get(url, headers)
c = ctx_with(http=Echo(NOW), primary="api_football")
c.logs.clear()
jobs.run_ingest(c)
ok("a provider that echoes the key leaves it out of every log line and stored row", c.stats.get("af_errors", 0) > 0 and not any(KEY in l for l in c.logs)
   and not any(KEY in json.dumps(r, default=str) for rows in c.store.t.values() for r in rows))

# ---------------------------------------------------------------- tail limit follows model_params.max_tail (database limit 0.02 since 0005)
lh, la, tail, capped = fc.cap_lambdas(5.0, 0.5, -0.06, 0.005)
lh2, la2, tail2, capped2 = fc.cap_lambdas(5.0, 0.5, -0.06, 0.02)
ok("cap_lambdas: default limit 0.005 caps a heavy favourite, 0.02 does not", capped and tail <= 0.005 and not capped2 and 0.005 < tail2 <= 0.02)
cells, t_ = __import__("grid_markets").build_grid(5.0, 0.5, -0.06)
n = __import__("grid_markets").quantise(cells)
g_ok = fc.grid_json(n, t_)
ok("the in-memory database accepts a grid with tail 0.0137 (limit 0.02) and rejects 0.03", store.sql_grid_valid(g_ok) and not store.sql_grid_valid(dict(g_ok, tail_mass=0.03)))
p_default = {"blend_weight": 0.7, "rho": -0.06, "max_goals": 10, "freshness_hours": 36}
p_v2 = dict(p_default, max_tail=0.02)
eng_comp = seed.RATINGS_CODE["Premier League"]
src = open(os.path.join(HERE, "forecast.py")).read()
ok("build_rows reads params.max_tail with 0.005 as the default", 'params.get("max_tail", 0.005)' in src)
cv = ctx_with()
cv.store.insert("model_params", {"version": "v1", "params": p_default})
jobs.run_ingest(cv)
cv.store.t["model_params"].append({"version": "v2", "params": p_v2, "created_at": "2099-01-01T00:00:00Z"})
cv.store.t["model_params"][0]["created_at"] = "2026-01-01T00:00:00Z"
cv.stats.clear()
okf = jobs.run_forecast(cv)
ok("run_forecast works with the v2 params row (max_tail 0.02) and stores forecasts", okf and cv.stats.get("forecasts_new", 0) > 0 and cv.stats.get("forecast_errors", 0) == 0, cv.stats)
ok("forecasts are stored with params_version v2", any(f.get("params_version") == "v2" for f in cv.store.t["forecasts"] if f["kind"] in ("model", "blend")))


# ---------------------------------------------------------------- alias groups from the 18 Nov apif-audit (round 2)
from server import oddsnames  # noqa: E402
PAIRS = """Ipswich=Ipswich Town FC;Leeds=Leeds United FC;Coventry=Coventry City FC;Newcastle=Newcastle United FC;Brighton=Brighton & Hove Albion FC;Estac Troyes=ES Troyes AC;Racing Santander=Real Racing Club de Santander;St. Truiden=Sint Truiden;Antwerp=Royal Antwerp;Union St. Gilloise=Union Saint-Gilloise;OH Leuven=Leuven;Lommel United=Lommel SK;Rizespor=Çaykur Rizespor;Erzurumspor FK=Erzurum BB;Konyaspor=Torku Konyaspor;Atromitos=Atromitos Athens;OFI=OFI Crete;Aris Thessalonikis=Aris Thessaloniki;Aarhus=AGF Aarhus;Odense=OB Odense BK;AIK Stockholm=AIK;Sirius=IK Sirius;Halmstad=Halmstads BK;Ham-Kam=HamKam;Start=IK Start;KFUM Oslo=KFUM;Derby=Derby County FC;Charlton=Charlton Athletic FC;Sheffield Utd=Sheffield United FC;Bolton=Bolton Wanderers FC;Birmingham=Birmingham City FC;Swansea=Swansea City AFC;Lincoln=Lincoln City FC;Blackburn=Blackburn Rovers FC;Norwich=Norwich City FC;West Ham=West Ham United FC;Sabah FA=Sabah FK""".split(";")
pp = [p.split("=") for p in PAIRS]
ok("all 37 audit pairs are exact alias matches in both directions", len(pp) == 37 and all(strict_ok for strict_ok in [apifjobs.strict_same(a, b) and apifjobs.strict_same(b, a) for a, b in pp]))
ok("each alias name belongs to exactly one group (no name in two groups)", (lambda c: all(len(v) == 1 for v in c.values()))(
    (lambda d: ([d.setdefault(__import__("normalize").normalize(n), set()).add(i) for i, g in enumerate(oddsnames.GROUPS) for n in g], d)[1])({})))
neg = [("Leeds", "Leeds United Women"), ("Birmingham", "Birmingham Legion"), ("Derby", "Derby County Women"), ("Newcastle", "Newcastle Jets"),
       ("Norwich", "Norwich"), ("Sheffield Utd", "Sheffield Wednesday FC"), ("Brighton", "Brighton Hove"), ("Union St. Gilloise", "Union Berlin"),
       ("Start", "IK Sirius"), ("Sirius", "IK Start"), ("Roma", "Romania"), ("OFI", "OFI Chania"), ("Antwerp", "Royal Antwerp FC Women"),
       ("Aarhus", "Aarhus Fremad"), ("Swansea", "Swansea Utd"), ("Lincoln", "Lincoln Red Imps"), ("Odense", "Odense Q")]
ok("negative: look-alikes of the aliased names are not matched (no fuzzy, no prefix)", not any(apifjobs.strict_same(a, b) for a, b in neg if apifjobs.strict_same(a, b) is not None and (a, b) != ("Norwich", "Norwich")),
   [(a, b) for a, b in neg if apifjobs.strict_same(a, b) and (a, b) != ("Norwich", "Norwich")])
ok("an alias never crosses two different aliased clubs", not apifjobs.strict_same("Derby", "Charlton Athletic FC") and not apifjobs.strict_same("Leeds", "Sheffield United FC")
   and not apifjobs.strict_same("Lincoln City FC", "Leeds") and not apifjobs.strict_same("Brighton", "West Ham United FC"))
# a full fixture: AF 'Sheffield Utd v Derby' attaches to 'Sheffield United FC v Derby County FC' and not to a swapped pair
cs, comps_, _ = world(name="Championship", fd_code="ELC", extra_teams=[("Sheffield United FC", False), ("Derby County FC", False), ("Sheffield Wednesday FC", False)],
                      extra_fx=[("Sheffield United FC", "Derby County FC", 30), ("Sheffield Wednesday FC", "Derby County FC", 30)])
r = run_map(cs, comps_, [one(21, (1, "Sheffield Utd"), (2, "Derby"), 30, 40)])
fxs_ = {f["id"]: f for f in cs.store.t["fixtures"]}
ok("Sheffield Utd v Derby attaches to Sheffield United FC v Derby County FC only (not Sheffield Wednesday)", r["matched_pair"] == 1
   and [f.get("api_football_id") for f in cs.store.t["fixtures"]] == [21, None])
# audit: DB-only fixtures print the AF fixtures at the same time; the end has a total
ca2 = ctx_with()
jobs.run_ingest(ca2)
ca2.store.insert("fixtures", {"competition_id": next(c_["id"] for c_ in ca2.store.t["competitions"] if c_["name"] == "Premier League"),
                              "home_team_id": ca2.store.t["teams"][0]["id"], "away_team_id": ca2.store.t["teams"][1]["id"],
                              "kickoff_at": util.iso(NOW + dt.timedelta(hours=30))})
ca2.logs.clear()
apifjobs.audit(ca2, probe_fn=lambda u: {})
tx_ = "\n".join(ca2.logs)
ok("audit: a DB-only fixture lists the nearest AF fixture at the same time", "DB only:" in tx_ and "nearest AF at the same time:" in tx_ and "Liverpool v Manchester City" in tx_, tx_[-1500:])
ok("audit ends with TOTAL and a RESULT line that carries matched/unmatched/DB only", "\nTOTAL matched" in "\n" + tx_ and "RESULT:" in tx_.splitlines()[-1] and "DB only" in tx_.splitlines()[-1])


# ---------------------------------------------------------------- alias groups, second audit round
PAIRS2 = [("Cardiff", "Cardiff City FC"), ("Preston", "Preston North End FC"), ("Cercle Brugge", "Cercle Brugge KSV"), ("KVC Westerlo", "Westerlo"),
          ("Gençlerbirliği S.K.", "Genclerbirligi SK"), ("Gaziantep FK", "Gazişehir Gaziantep"), ("Panetolikos", "Panetolikos Agrinio"),
          ("Volos NFC", "Volos FC"), ("PAOK", "PAOK Thessaloniki"), ("Kifisia", "AE Kifisia FC")]
ok("round 2: the 10 audit pairs are exact alias matches both ways", all(apifjobs.strict_same(a, b) and apifjobs.strict_same(b, a) for a, b in PAIRS2))
ok("Turkish letters normalise without a special case: Gençlerbirliği/Beşiktaş/İstanbul/ı", (lambda n: n("Gençlerbirliği") == "genclerbirligi" and n("Beşiktaş JK") == "besiktas"
   and n("İstanbul") == "istanbul" and n("Kırklarelispor") == "kirklarelispor")(__import__("normalize").normalize))
ok("round 2 negatives: Cardiff v Cardiff Met, Preston v Preston Lions, Volos v Volos NFC Women, PAOK v PAOK II, Westerlo v Westerlo Women, Gaziantep v Gaziantep BB, Kifisia v Kifisia Women, Cercle v Cercle Brugge Women",
   not any(apifjobs.strict_same(a, b) for a, b in [("Cardiff", "Cardiff Metropolitan"), ("Preston", "Preston Lions"), ("Volos NFC", "Volos NFC Women"), ("PAOK", "PAOK II"),
        ("KVC Westerlo", "Westerlo Women"), ("Gaziantep FK", "Gaziantep BB"), ("Kifisia", "Kifisia Women"), ("Cercle Brugge", "Cercle Brugge Women"),
        ("Cardiff", "Preston North End FC"), ("PAOK", "Panetolikos Agrinio"), ("Volos NFC", "Panetolikos Agrinio")]))
ok("each name still in one group only", (lambda d: ([d.setdefault(__import__("normalize").normalize(n), set()).add(i) for i, g in enumerate(oddsnames.GROUPS) for n in g], all(len(v) == 1 for v in d.values()))[1])({}))

print("TESTS: %d failed" % len(FAILS))
sys.exit(1 if FAILS else 0)
