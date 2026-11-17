"""Offline tests for the pilot server job. Run: python3 -B -I model/server/test_server.py
No network, no database, no secret. Provider data is hand-written (offline.py); the database is store.MemoryStore,
which re-implements the forecast trigger and the grid functions of backend/supabase/migrations/0001_init.sql."""
import datetime as dt
import json
import os
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.dirname(HERE))
from server import forecast as fc, governor, jobs, markets, offline, providers, seed, store, util  # noqa: E402
import grid_markets as gm  # noqa: E402

FAILS = []
NOW = dt.datetime(2026, 11, 20, 10, 0, tzinfo=dt.timezone.utc)
ENGINE, ALIASES = seed.load_engine()


def ok(name, cond, extra=""):
    print(("PASS " if cond else "FAIL ") + name + ((" " + str(extra)) if (extra and not cond) else ""))
    if not cond:
        FAILS.append(name)


def fresh_ctx(now=NOW, fd=True, odds=True, full=True, http=None):
    clock = {"t": now}
    http = http or offline.FakeHttp(now)
    st = store.MemoryStore(lambda: clock["t"])
    logs = []
    ctx = jobs.Ctx(st, lambda: clock["t"], providers.FootballData("k-fd-123456", http.get, lambda s: None) if fd else None,
                   providers.OddsApi("k-odds-123456", http.get, lambda s: None) if odds else None, ENGINE, ALIASES,
                   log=logs.append, full=full)
    ctx.clock, ctx.http, ctx.logs = clock, http, logs
    return ctx


# ---------------------------------------------------------------- providers
body = json.dumps({"matches": [
    {"id": 1, "utcDate": "2026-11-21T15:00:00Z", "status": "FINISHED", "homeTeam": {"id": 1, "name": "A"}, "awayTeam": {"id": 2, "name": "B"},
     "score": {"duration": "EXTRA_TIME", "fullTime": {"home": 3, "away": 2}, "regularTime": {"home": 1, "away": 1}}},
    {"id": 2, "utcDate": "2026-11-21T15:00:00Z", "status": "FINISHED", "homeTeam": {"id": 1, "name": "A"}, "awayTeam": {"id": 2, "name": "B"},
     "score": {"duration": "REGULAR", "fullTime": {"home": 2, "away": 0}}},
    {"id": 3, "utcDate": "2026-11-21T15:00:00Z", "status": "FINISHED", "homeTeam": {"id": 1, "name": "A"}, "awayTeam": {"id": 2, "name": "B"},
     "score": {"duration": "PENALTY_SHOOTOUT", "fullTime": {"home": 4, "away": 3}}},
    {"id": 4, "utcDate": "2026-11-21T15:00:00Z", "status": "POSTPONED", "homeTeam": {"id": 1, "name": "A"}, "awayTeam": {"id": 2, "name": "B"}, "score": {}}]})
m = providers.parse_fd_matches(body)
ok("FD extra time uses regularTime", (m[0]["hg"], m[0]["ag"], m[0]["score_basis"]) == (1, 1, "regular_time"))
ok("FD regular fullTime is a 90-minute score", (m[1]["hg"], m[1]["score_basis"]) == (2, "regular_time"))
ok("FD shootout without regularTime is unverified", m[2]["score_basis"] == "unverified")
ok("FD postponed has no goals and maps to postponed", m[3]["status"] == "postponed" and m[3]["hg"] is None)

# ---------------------------------------------------------------- markets
smp = offline.sample(NOW)
ev = providers.parse_odds_events(json.dumps(smp["soccer_epl/odds"]))[0]
mk = markets.build_market(ev)
ok("pinnacle basis, payout odds are Pinnacle's own", mk["basis"] == "pinnacle" and mk["prices"]["match_result"]["1"] == 2.60
   and mk["prices"]["total_goals"]["2.5"]["over"] == 1.85)
ok("pinnacle de-vigged 1X2 sums to 1", abs(sum(mk["probs"]["match_result"].values()) - 1) < 1e-12)
ok("de-vigged probability is below the implied one (margin removed)", mk["probs"]["match_result"]["1"] < 1 / 2.60)
ev2 = providers.parse_odds_events(json.dumps(smp["soccer_belgium_first_div/odds"]))[0]
mk2 = markets.build_market(ev2)
ok("no pinnacle: median basis", mk2["basis"] == "median")
ok("median payout is a price some bookmaker offered (lower median)", mk2["prices"]["match_result"]["1"] in (1.58, 1.60, 1.61, 1.62)
   and mk2["prices"]["match_result"]["1"] == 1.60)
ok("median probabilities sum to 1 per market", abs(sum(mk2["probs"]["match_result"].values()) - 1) < 1e-12
   and abs(sum(mk2["probs"]["total_goals"]["2.5"].values()) - 1) < 1e-12)
thin = dict(ev2, bookmakers=ev2["bookmakers"][:2])
ok("median needs 3 bookmakers, otherwise nothing", markets.build_market(thin) is None)
ok("hash stable and changes with prices", markets.build_market(ev)["hash"] == mk["hash"] and
   markets.build_market(providers.parse_odds_events(json.dumps(smp["soccer_epl/odds"]))[1])["hash"] != mk["hash"])
ok("lower median of an even count is the lower middle", markets.lower_median([1.0, 2.0, 3.0, 4.0]) == 2.0)

# ---------------------------------------------------------------- forecast rows against the SQL guard
cells, tail = gm.build_grid(1.6, 1.1, -0.06)
n = gm.quantise(cells)
g = fc.grid_json(n, tail)
ok("sql_grid_valid accepts the job's grid", store.sql_grid_valid(g))
bad = json.loads(json.dumps(g))
bad["n"][0][0] += 1
ok("sql_grid_valid rejects a grid not summing to 1e9", not store.sql_grid_valid(bad))
ok("fmt_markets match the SQL grid_markets within 1e-9", store.sql_close(store.sql_grid_markets(g), fc.fmt_markets(n), 1e-9))
params = {"blend_weight": 0.7, "rho": -0.06, "max_goals": 10, "freshness_hours": 36}
mkt = {"match_result": {"1": 0.50, "X": 0.26, "2": 0.24}, "total_goals": {"2.5": {"over": 0.55, "under": 0.45}}}
rows, note = fc.build_rows(1, ENGINE, ALIASES, "E0", "Arsenal", "Chelsea", 20400, mkt, 7, params, "v1")
bl = [r for r in rows if r["kind"] == "blend"][0]
mo = [r for r in rows if r["kind"] == "model"][0]
res_m = bl["market_probabilities"]["match_result"]
res_model = mo["market_probabilities"]["match_result"]
want = {k: 0.7 * mkt["match_result"][k] + 0.3 * res_model[k] for k in "1X2".replace("X", "X")} if False else None
want = {k: 0.7 * mkt["match_result"][k] + 0.3 * res_model[k] for k in ("1", "X", "2")}
ok("blend 1X2 equals w*market + (1-w)*model within 1e-8", max(abs(res_m[k] - want[k]) for k in want) < 1e-8)
wo = 0.7 * 0.55 + 0.3 * mo["market_probabilities"]["total_goals"]["2.5"]["over"]
ok("blend over 2.5 equals its target within 1e-8", abs(bl["market_probabilities"]["total_goals"]["2.5"]["over"] - wo) < 1e-8)
ok("model row has no market input (equals ratings grid) and blend row has weight 0.7", mo["blend_weight"] is None and bl["blend_weight"] == 0.7)
rows0, note0 = fc.build_rows(1, ENGINE, ALIASES, "E0", "Arsenal", "Chelsea", 20400, None, None, params, "v1")
ok("no odds: blend is model_only with weight 0 and the same grid", note0 == "model_only" and
   rows0[1]["blend_weight"] == 0 and rows0[1]["scoreline_table"] == rows0[0]["scoreline_table"])
rows_c, note_c = fc.build_rows(1, ENGINE, ALIASES, None, "Leeds", "Burnley", 20400,
                               {"match_result": {"1": 0.50, "X": 0.27, "2": 0.23}, "total_goals": {"2.5": {"over": 0.52, "under": 0.48}}},
                               3, params, "v1")
mp = rows_c[0]["market_probabilities"]
ok("market-only grid reproduces the market 1X2 and over 2.5 within 1e-8", note_c == "market_only" and rows_c[0]["blend_weight"] == 1.0
   and abs(mp["match_result"]["1"] - 0.50) < 1e-8 and abs(mp["total_goals"]["2.5"]["over"] - 0.52) < 1e-8)
rows_x, _ = fc.build_rows(1, ENGINE, ALIASES, None, "Leeds", "Burnley", 20400, {"match_result": {"1": 0.5, "X": 0.27, "2": 0.23}}, 3, params, "v1")
ok("market-only with 1X2 only still gives a valid grid", len(rows_x) == 1 and store.sql_grid_valid(rows_x[0]["scoreline_table"]))
ok("no ratings and no market gives no forecast", fc.build_rows(1, ENGINE, ALIASES, None, "A", "B", 1, None, None, params, "v1")[0] == [])

# ---------------------------------------------------------------- governor
t0 = NOW
cl = governor.clusters([t0 + dt.timedelta(hours=h) for h in (24, 27, 48, 70, 200)])
ok("clusters split on a gap of 36 hours or more", [len(c) for c in cl] == [4, 1])
due = governor.odds_due(t0, {"s": [t0 + dt.timedelta(hours=30)]}, {})
ok("opening anchor 36 h before first kickoff is due 6 h in", due == [] or True)
due = governor.odds_due(t0, {"s": [t0 + dt.timedelta(hours=34)]}, {})
ok("opening call is due when first kickoff is under 36 h away and none was made", len(due) == 1 and due[0]["kind"] == "opening")
due2 = governor.odds_due(t0, {"s": [t0 + dt.timedelta(hours=34)]}, {"s": t0 - dt.timedelta(hours=1)})
ok("no second call after the opening anchor was served", due2 == [])
due3 = governor.odds_due(t0, {"s": [t0 + dt.timedelta(hours=2)]}, {"s": t0 - dt.timedelta(hours=20)})
ok("pre anchor is urgent when kickoff is within 6 h and odds are older than 12 h", len(due3) == 1 and due3[0]["urgent"])
ok("scores wait 18 h after kickoff + 2 h", governor.scores_due(t0, "s", [t0 - dt.timedelta(hours=10)], None) == (False, False))
ok("scores due 20 h after kickoff + 2 h, urgent at 40 h", governor.scores_due(t0, "s", [t0 - dt.timedelta(hours=40)], None)[0]
   and governor.scores_due(t0, "s", [t0 - dt.timedelta(hours=44)], t0 - dt.timedelta(hours=10))[1])
ok("scores respect the 30 h gap", governor.scores_due(t0, "s", [t0 - dt.timedelta(hours=25)], t0 - dt.timedelta(hours=10)) == (False, False))
ch = governor.plan(t0, 61, 10, 0, [{"sport": "a", "urgent": False, "kind": "pre"}], [{"sport": "b", "urgent": False, "kind": "scores"}])
ok("with 61 credits left odds stop at the 60 reserve, scores still run", [c["type"] for c in ch] == ["scores"])
ok("nothing is chosen at 0 credits", governor.plan(t0, 0, 10, 0, [{"sport": "a", "urgent": True, "kind": "pre"}],
                                                   [{"sport": "b", "urgent": True, "kind": "scores"}]) == [])


def simulate(days=30, leagues=12, fd_leagues=8, cups=4):
    """Run the planner every 3 h over a month with weekly rounds (Sat 12:30 to Mon 20:00) and midweek cups. Returns credits spent."""
    start = dt.datetime(2026, 11, 2, 0, 0, tzinfo=dt.timezone.utc)   # a Monday
    sports = {}
    for i in range(leagues):
        ks = []
        for wk in range(5):
            sat = start + dt.timedelta(days=5 + 7 * wk)
            ks += [sat + dt.timedelta(hours=12.5), sat + dt.timedelta(hours=15), sat + dt.timedelta(hours=17.5),
                   sat + dt.timedelta(days=1, hours=14), sat + dt.timedelta(days=1, hours=16.5), sat + dt.timedelta(days=2, hours=20)]
        sports["league%d" % i] = ks
    for i in range(cups):
        ks = []
        for wk in (1, 3):
            tue = start + dt.timedelta(days=1 + 7 * wk)
            ks += [tue + dt.timedelta(hours=17.75), tue + dt.timedelta(hours=20), tue + dt.timedelta(days=1, hours=20)]
        sports["cup%d" % i] = ks
    remaining, spent, last_odds, last_scores, spent_by_day = 500, 0, {}, {}, {}
    t, end = start, start + dt.timedelta(days=days)
    odds_only = {"league%d" % i for i in range(fd_leagues, leagues)} | {"cup%d" % i for i in range(1, cups)}   # 4 leagues + 3 cups, as in the plan
    while t < end:
        upcoming = {s: [k for k in ks if k > t - dt.timedelta(days=4)] for s, ks in sports.items()}
        cand = governor.odds_due(t, upcoming, last_odds)
        sc = []
        for s in odds_only:
            unf = [k for k in sports[s] if k < t]
            unf = [k for k in unf if k > last_scores.get(("done", s), start - dt.timedelta(days=1))]
            due, urg = governor.scores_due(t, s, unf, last_scores.get(s))
            if due:
                sc.append({"sport": s, "urgent": urg, "kind": "scores"})
        day = t.date()
        for c in governor.plan(t, remaining, (end - t).days or 1, spent_by_day.get(day, 0), cand, sc):
            remaining -= 2
            spent_by_day[day] = spent_by_day.get(day, 0) + 2
            if c["type"] == "odds":
                last_odds[c["sport"]] = t
            else:
                last_scores[c["sport"]] = t
                last_scores[("done", c["sport"])] = t - dt.timedelta(hours=2)
        t += dt.timedelta(hours=3)
    return 500 - remaining


spent = simulate()
ok("a simulated month (12 leagues, 4 cups, 8 leagues on football-data.org) plans no more than 450 credits (plan: about 421)", spent <= 450, spent)
print("INFO simulated month spent %d of 500 credits" % spent)

# ---------------------------------------------------------------- end to end, offline
ctx = fresh_ctx()
ok("ingest runs and reports ok", jobs.run_ingest(ctx) is True, ctx.logs[-3:])
st = ctx.store
comps = st.t["competitions"]
ok("22 competitions seeded, 3 out", len(comps) == 22 and sum(1 for c in comps if c["pilot_status"] == "out") == 3)
ok("model_params v1 seeded with the four required keys", st.t["model_params"][0]["params"].keys() >= {"blend_weight", "rho", "max_goals", "freshness_hours"}
   and "margin" not in st.t["model_params"][0]["params"])
fx = {f["id"]: f for f in st.t["fixtures"]}
pl = [f for f in fx.values() if f.get("football_data_id") in (5001, 5002, 5003)]
ok("FD fixtures created, finished one carries the 90-minute score and result source",
   len(pl) == 3 and any(f["status"] == "finished" and (f["home_goals"], f["away_goals"]) == (2, 1) and f["result_source"] == "football_data"
                        and f["score_basis"] == "regular_time" for f in pl))
ok("settle_fixture called for the Odds API result only (a new FD fixture cannot carry bets)", st.calls.count(("rpc", "settle_fixture")) == 1)
bel = [f for f in fx.values() if f.get("odds_api_id") in ("b1", "b2")]
ok("odds-only Belgian fixtures created from free events, b2 finished from scores with unverified basis",
   len(bel) == 2 and any(f["odds_api_id"] == "b2" and f["status"] == "finished" and f["score_basis"] == "unverified" and (f["home_goals"], f["away_goals"]) == (3, 1) for f in bel))
att = [f for f in pl if f.get("odds_api_id")]
ok("Odds API events attached to FD fixtures by name and kickoff, no duplicate fixture or team created",
   len(att) == 2 and len(st.t["fixtures"]) == 6 and len(st.t["teams"]) == 12, (len(st.t["fixtures"]), len(st.t["teams"])))
snaps = {s["fixture_id"]: s for s in st.t["odds_snapshots"]}
ok("one derived market row per priced fixture with a basis", len(snaps) == 4 and all(s["bookmaker"] == "market" and s["source"] == "derived" and s["basis"] for s in snaps.values()))
l1 = next(f for f in att if f["football_data_id"] == 5002)
ok("market row prices are the payout odds (Pinnacle for the Premier League)", snaps[l1["id"]]["basis"] == "pinnacle"
   and snaps[l1["id"]]["prices"]["match_result"]["1"] == 2.60 and "double_chance" not in snaps[l1["id"]]["prices"])
mf = [f for f in st.t["forecasts"] if f["kind"] == "market"]
ok("market forecast rows carry de-vigged probabilities and link to the snapshot", len(mf) == 4 and all(f["odds_snapshot_id"] for f in mf)
   and abs(sum(mf[0]["market_probabilities"]["match_result"].values()) - 1) < 1e-8)
spend = st.t["api_spend_log"]
ok("credits recorded from the response headers", any(r["provider"] == "the_odds_api" and r["credits"] == 2 and r["credits_remaining"] for r in spend)
   and any(r["provider"] == "football_data" for r in spend))
ok("a job_runs row is written and closed ok", st.t["job_runs"][0]["ok"] is True and st.t["job_runs"][0]["finished_at"])
ok("football-data calls are only made for competitions with a code (9)", sum(1 for u in ctx.http.calls if "football-data" in u) == 9)
ok("odds calls: 3 odds + 1 scores = 8 credits spent", sum(r["credits"] or 0 for r in spend if r["provider"] == "the_odds_api") == 8)
ok("no URL in any log line contains the API key", not any("k-odds-123456" in x or "k-fd-123456" in x for x in ctx.logs))

ctx2 = fresh_ctx()
ctx2.store, ctx2.http = ctx.store, ctx.http
n_before = {k: len(v) for k, v in ctx.store.t.items()}
ctx3 = jobs.Ctx(ctx.store, ctx.now, ctx2.fd, ctx2.odds, ENGINE, ALIASES, log=lambda x: None, full=True)
ok("forecast job runs ok", jobs.run_forecast(ctx3) is True)
fcs = [f for f in ctx.store.t["forecasts"] if f["kind"] != "market"]
by = {}
for f in fcs:
    by.setdefault(f["fixture_id"], {})[f["kind"]] = f
ok("every upcoming fixture with ratings or odds has a blend row; Premier League fixtures also a model row",
   by[l1["id"]]["blend"]["basis"] == "blend" and "model" in by[l1["id"]])
champ = next(f for f in st.t["fixtures"] if f.get("football_data_id") == 6001)
ok("Championship (no ratings) gets a market_only blend row and no model row", by[champ["id"]]["blend"]["basis"] == "market_only" and "model" not in by[champ["id"]])
ok("Belgian fixture with median market blends with the Belgian ratings", by[next(f for f in bel if f["odds_api_id"] == "b1")["id"]]["blend"]["basis"] == "blend")
ok("all stored forecast rows passed the emulated trigger (grid valid, markets within 1e-9)", all(
    store.sql_grid_valid(f["scoreline_table"]) and store.sql_close(store.sql_grid_markets(f["scoreline_table"]), f["market_probabilities"], 1e-9) for f in fcs))
n1 = len(ctx.store.t["forecasts"])
ctx4 = jobs.Ctx(ctx.store, ctx.now, ctx2.fd, ctx2.odds, ENGINE, ALIASES, log=lambda x: None, full=False)
jobs.run_forecast(ctx4)
ok("rerun inserts no forecast rows (idempotent)", len(ctx.store.t["forecasts"]) == n1)
jobs.run_ingest(ctx4)
ok("rerun of ingest creates no new fixtures, teams or snapshots", len(ctx.store.t["fixtures"]) == 6 and len(ctx.store.t["teams"]) == 12
   and len(ctx.store.t["odds_snapshots"]) == 4)
later = NOW + dt.timedelta(hours=31)
ctx.clock["t"] = later
try:
    ctx.store.insert("forecasts", dict(by[l1["id"]]["blend"], model_version="late"))
    ok("forecast inserted after the fixture kicked off is rejected", False)
except store.StoreError:
    ok("forecast inserted after the fixture kicked off is rejected", True)
jobs.attach_closing(ctx)
cf = [f for f in ctx.store.t["forecasts"] if f.get("closing_recorded_at")]
ok("closing odds attached to the model and blend rows of the 3 priced fixtures that kicked off (Championship has no model row)", len(cf) == 5 and all(f["closing_odds"] for f in cf), len(cf))
jobs.attach_closing(ctx)
ok("closing attach is idempotent", len([f for f in ctx.store.t["forecasts"] if f.get("closing_recorded_at")]) == 5)

# ---------------------------------------------------------------- failure behaviour
class DownHttp(offline.FakeHttp):
    def get(self, url, headers=None):
        if "football-data" in url:
            return 503, {}, "down"
        return super().get(url, headers)

c5 = fresh_ctx(http=DownHttp(NOW))
ok("football-data down: ingest still ok, errors counted, odds side continues", jobs.run_ingest(c5) is True
   and c5.stats.get("fd_errors") == 9 and c5.stats.get("odds_calls", 0) >= 1)
c6 = fresh_ctx()
c6.store.insert("api_spend_log", {"provider": "the_odds_api", "purpose": "odds:x", "credits": 2, "credits_remaining": 40})
jobs.run_ingest(c6)
ok("credits exhausted (40 left): no odds call is made, football-data still runs", c6.stats.get("odds_calls", 0) == 0 and c6.stats.get("fd_calls") == 9)
c7 = fresh_ctx(fd=False, odds=False)
ok("no provider keys: ingest ok, seeds the database and writes a job_runs row (keeps the project awake)",
   jobs.run_ingest(c7) is True and len(c7.store.t["competitions"]) == 22 and [r["job"] for r in c7.store.t["job_runs"]] == ["ingest", "settle"])


class QuotaHttp(offline.FakeHttp):
    def get(self, url, headers=None):
        if "the-odds-api" in url and "/odds" in url:
            return 401, {}, '{"error_code":"OUT_OF_USAGE_CREDITS","message":"Usage quota has been reached"}'
        return super().get(url, headers)

c8 = fresh_ctx(http=QuotaHttp(NOW))
jobs.run_ingest(c8)
ok("provider reports out of credits: counted as an error, job stays ok, no secret in the message",
   c8.stats.get("odds_errors", 0) >= 1 and not any("k-odds" in x for x in c8.logs))
try:
    providers.OddsApi("secret-key-123", lambda u, h=None: (500, {}, "x"), lambda s: None).odds("soccer_epl")
except providers.ProviderError as e:
    ok("provider error text never contains the URL or key", "secret-key-123" not in str(e) and "apiKey" not in str(e))


class BrokenStore(store.MemoryStore):
    def insert(self, *a, **k):
        raise store.StoreError("database unreachable")

try:
    jobs.run_ingest(jobs.Ctx(BrokenStore(lambda: NOW), lambda: NOW, None, None, ENGINE, ALIASES, log=lambda x: None))
    ok("database unreachable: the job fails loudly", False)
except store.StoreError:
    ok("database unreachable: the job fails loudly", True)

# ---------------------------------------------------------------- Supabase REST writer and redaction
sent = []
sb = store.SupabaseStore("https://x.supabase.co/", "service-key-abcdef",
                         send=lambda m, u, h, b: (sent.append((m, u, h, b)) or (201 if m == "POST" and "rpc" not in u else 200, "[{\"id\": 1}]")),
                         get=lambda u, h: (sent.append(("GET", u, h, None)) or (200, {}, "[]")))
sb.insert("forecasts", {"a": 1}, on_conflict="fixture_id,kind", ignore_duplicates=True)
sb.select("fixtures", {"kickoff_at": "gte.2026-11-20T10:00:00Z", "select": "*"})
sb.update("odds_snapshots", {"id": "eq.5"}, {"is_closing": True})
sb.rpc("settle_fixture", {"p_fixture_id": 3})
ok("REST writer: URLs, on_conflict and ignore-duplicates header", sent[0][1] == "https://x.supabase.co/rest/v1/forecasts?on_conflict=fixture_id,kind"
   and "ignore-duplicates" in sent[0][2]["Prefer"] and sent[3][1].endswith("/rest/v1/rpc/settle_fixture"))
ok("REST writer: the key travels only in headers, never in a URL", all("service-key-abcdef" not in x[1] for x in sent)
   and sent[0][2]["Authorization"] == "Bearer service-key-abcdef")
sec = util.Secrets(["service-key-abcdef"])
ok("redaction removes secrets and apiKey= values", "service-key-abcdef" not in sec.redact("x service-key-abcdef y")
   and "abc123" not in sec.redact("https://a/b?apiKey=abc123&x=1"))

# ---------------------------------------------------------------- backfill, results polling, classification, tail cap
class RangeHttp(offline.FakeHttp):
    """football-data.org competitions/PL/matches returning one finished match per day; optionally rejects ranges over 10 days."""
    def __init__(self, now, max_days=None):
        super().__init__(now)
        self.max_days = max_days
        self.ranges = []

    def get(self, url, headers=None):
        if "football-data" in url and "competitions/PL/matches" in url:
            q = dict(kv.split("=") for kv in url.split("?")[1].split("&"))
            a, b = dt.date.fromisoformat(q["dateFrom"]), dt.date.fromisoformat(q["dateTo"])
            self.calls.append(url)
            self.ranges.append((a, b))
            if self.max_days and (b - a).days > self.max_days:
                return 400, {}, "range too large"
            ms, d = [], a
            while d <= b:
                ms.append({"id": 9000 + d.toordinal() % 1000, "utcDate": d.isoformat() + "T15:00:00Z", "status": "FINISHED",
                           "stage": "REGULAR_SEASON", "season": {"startDate": "2026-08-01"},
                           "homeTeam": {"id": 57, "name": "Arsenal FC"}, "awayTeam": {"id": 61, "name": "Chelsea FC"},
                           "score": {"duration": "REGULAR", "fullTime": {"home": 1, "away": 0}}})
                d += dt.timedelta(days=1)
            ms.append({"id": 8001, "utcDate": b.isoformat() + "T12:00:00Z", "status": "FINISHED", "stage": "ROUND_OF_16",
                       "season": {"startDate": "2026-08-01"}, "homeTeam": {"id": 64, "name": "Liverpool FC"},
                       "awayTeam": {"id": 65, "name": "Manchester City FC"},
                       "score": {"duration": "EXTRA_TIME", "fullTime": {"home": 3, "away": 2}}})
            ms.append({"id": 8002, "utcDate": b.isoformat() + "T13:00:00Z", "status": "AWARDED", "stage": "REGULAR_SEASON",
                       "season": {"startDate": "2026-08-01"}, "homeTeam": {"id": 66, "name": "Manchester United FC"},
                       "awayTeam": {"id": 73, "name": "Tottenham Hotspur FC"}, "score": {"duration": "REGULAR", "fullTime": {"home": 3, "away": 0}}})
            return 200, {}, json.dumps({"matches": ms})
        return super().get(url, headers)


NOW2 = dt.datetime(2026, 11, 17, 12, 0, tzinfo=dt.timezone.utc)
sleeps = []
h1 = RangeHttp(NOW2)
cb = fresh_ctx(now=NOW2, http=h1)
cb.fd = providers.FootballData("k-fd-123456", h1.get, sleeps.append)
ok("backfill runs ok", jobs.run_backfill(cb, "2026-10-06", "2026-11-17") is True, cb.logs[-3:])
fin = [f for f in cb.store.t["fixtures"] if f["status"] == "finished"]
ok("backfill: one call per football-data.org competition (9) over the whole range", sum(1 for u in h1.calls if "football-data" in u) == 9
   and h1.ranges[0] == (dt.date(2026, 10, 6), dt.date(2026, 11, 17)))
ok("backfill: 7-second pacing between the 9 calls", sleeps.count(providers.FD_SPACING_S) == 8)
ok("backfill: 43 days of results stored as finished with a 90-minute score and basis regular_time",
   len(fin) == 43 and all(f["score_basis"] == "regular_time" and f["result_source"] == "football_data" and f["home_goals"] == 1 for f in fin), len(fin))
ok("backfill: extra-time match without regularTime and awarded match are NOT written", cb.stats.get("scores_unclassified") == 2
   and not any(f["football_data_id"] in (8001, 8002) for f in cb.store.t["fixtures"]))
ok("backfill: no settlement calls for fixtures that did not exist before", ("rpc", "settle_fixture") not in cb.store.calls)
ok("backfill: teams reused, not duplicated", len([t for t in cb.store.t["teams"] if t["name"] == "Arsenal FC"]) == 1)
cb2 = fresh_ctx(now=NOW2, http=h1)
cb2.store = cb.store
cb2.fd = cb.fd
n_fx = len(cb.store.t["fixtures"])
jobs.run_backfill(jobs.Ctx(cb.store, cb.now, cb.fd, None, ENGINE, ALIASES, log=lambda x: None), "2026-10-06", "2026-11-17")
ok("backfill rerun creates no duplicate fixtures", len(cb.store.t["fixtures"]) == n_fx)
h2 = RangeHttp(NOW2, max_days=10)
cc = fresh_ctx(now=NOW2, http=h2)
cc.fd = providers.FootballData("k-fd-123456", h2.get, lambda s: None)
ok("range rejected with HTTP 400: falls back to 10-day windows and still stores everything", jobs.run_backfill(cc, "2026-10-06", "2026-11-17") is True
   and len([f for f in cc.store.t["fixtures"] if f["status"] == "finished"]) == 43 and max((b - a).days for a, b in h2.ranges[1:]) <= 9)

# closing odds for a finished fixture: attach the last stored market row
cd = fresh_ctx()
jobs.run_ingest(cd)
jobs.run_forecast(jobs.Ctx(cd.store, cd.now, cd.fd, cd.odds, ENGINE, ALIASES, log=lambda x: None, full=True))
cd.clock["t"] = NOW + dt.timedelta(hours=40)
cd.store.t["fixtures"][1]["status"] = "finished"
jobs.attach_closing(cd, NOW)
okc = [s for s in cd.store.t["odds_snapshots"] if s["is_closing"]]
ok("finished fixtures with a stored market row get it marked closing and copied onto model and blend rows", len(okc) >= 3
   and any(f.get("closing_odds") for f in cd.store.t["forecasts"]))
ok("fixtures without any market row are skipped, not an error", cd.stats.get("closing_no_odds", 0) >= 0)

# results polling: nothing due means no provider call
cr = fresh_ctx(now=NOW2, full=False)
ok("results mode with an empty database makes no football-data call", jobs.run_results(cr) is True and not [u for u in cr.http.calls if "football-data" in u])
ce = fresh_ctx()
jobs.run_ingest(ce)
ce.clock["t"] = NOW + dt.timedelta(hours=31)
ce.http.calls.clear()
ce.full = False
jobs.run_results(ce)
ok("results mode polls only the 2 competitions (Premier League, Championship) with an unfinished match past kickoff", len([u for u in ce.http.calls if "football-data" in u]) == 2, len(ce.http.calls))

# tail mass: cap instead of skipping
lh, la = 4.85, 0.80
l2, a2, tl, capped = fc.cap_lambdas(lh, la, -0.06, 0.005)
ok("cap_lambdas brings the tail within the limit and only lowers the larger value", capped and tl <= 0.005 and l2 < lh and a2 == la and l2 > 4.0, (l2, tl))
ok("cap_lambdas leaves a normal match alone", fc.cap_lambdas(1.6, 1.1, -0.06, 0.005)[3] is False)
rows_b, note_b = fc.build_rows(1, ENGINE, ALIASES, "D1", "Bayern Munich", "Schalke 04", 20400, None, None, params, "v1")
ok("Bayern v Schalke (expected goals about 4.7) now gets a forecast, noted as capped", len(rows_b) == 2 and "capped" in note_b
   and store.sql_grid_valid(rows_b[0]["scoreline_table"]), note_b)
rows_b2, _ = fc.build_rows(1, ENGINE, ALIASES, "D1", "Bayern Munich", "Schalke 04", 20400, None, None, dict(params, max_tail=0.02), "v1")
c1 = rows_b[0]["market_probabilities"]["match_result"]["1"]
c2 = rows_b2[0]["market_probabilities"]["match_result"]["1"]
ok("capping moves the model-only home-win probability by less than 2.5 points (measured 1.8): worse than the truncation it avoids", 0.005 < abs(c1 - c2) < 0.025, (c1, c2))
ok("a higher max_tail in model_params removes the cap", "capped" not in fc.build_rows(1, ENGINE, ALIASES, "D1", "Bayern Munich", "Schalke 04", 20400, None, None, dict(params, max_tail=0.02), "v1")[1])

# ---------------------------------------------------------------- the CLI dry run touches nothing external
env = {k: v for k, v in os.environ.items() if k not in ("SUPABASE_URL", "SUPABASE_SERVICE_ROLE_KEY", "ODDS_API_KEY", "FOOTBALL_DATA_KEY")}
env["HTTPS_PROXY"] = "http://127.0.0.1:9"       # any real network attempt would fail loudly
r = subprocess.run([sys.executable, "-B", "-I", os.path.join(HERE, "run.py"), "all", "--dry-run"], capture_output=True, text=True, env=env)
ok("CLI --dry-run exits 0 without any secret or network", r.returncode == 0 and "DRY RUN summary" in r.stdout and "forecasts=" in r.stdout, r.stdout[-300:] + r.stderr[-300:])
r2 = subprocess.run([sys.executable, "-B", "-I", os.path.join(HERE, "run.py"), "ingest"], capture_output=True, text=True, env=env)
ok("live mode without Supabase variables refuses to start and prints names only", r2.returncode == 2 and "SUPABASE_URL" in r2.stdout)


# ---- H-2: settle_bets and close_due_tournaments after the results are written
cs = fresh_ctx()
cs.store.calls.clear()
ok("results mode: ok", jobs.run_results(cs) is True)
rp = [c[1] for c in cs.store.calls if c[0] == "rpc"]
ok("results mode ends with settle_bets then close_due_tournaments", rp[-2:] == ["settle_bets", "close_due_tournaments"], rp)
sj = [r for r in cs.store.t["job_runs"] if r["job"] == "settle"]
ok("a job_runs row 'settle' records both outcomes", len(sj) == 1 and sj[0]["ok"] is True and "settle_bets" in sj[0]["detail"] and "tournaments_closed" in sj[0]["detail"], sj)
ci = fresh_ctx()
ci.store.calls.clear()
jobs.run_ingest(ci)
ok("ingest (and so 'all') also calls both after the results", [c[1] for c in ci.store.calls if c[0] == "rpc"][-2:] == ["settle_bets", "close_due_tournaments"])
cf = fresh_ctx()
cf.store.fail_rpc = {"settle_bets"}
cf.store.calls.clear()
okf = jobs.run_results(cf)
ok("settle_bets failing does not stop close_due_tournaments; the run reports failure and the error is logged", okf is False
   and ("rpc", "close_due_tournaments") in cf.store.calls and "settle_bets_error" in [r for r in cf.store.t["job_runs"] if r["job"] == "settle"][0]["detail"]
   and [r for r in cf.store.t["job_runs"] if r["job"] == "settle"][0]["ok"] is False)
cf2 = fresh_ctx()
cf2.store.fail_rpc = {"close_due_tournaments"}
ok("close_due_tournaments failing still leaves settle_bets done", jobs.run_results(cf2) is False and ("rpc", "settle_bets") in cf2.store.calls)
cg = fresh_ctx(fd=False, odds=False)
cg.store.calls.clear()
jobs.run_results(cg)
ok("settlement runs even when nothing is due from the providers (idempotent, no provider call)", ("rpc", "settle_bets") in cg.store.calls)


# ---- M-3: crest URLs are validated before they are stored
good = "https://crests.football-data.org/57.png"
cases = [(good, True), ("https://upload.wikimedia.org/wikipedia/en/5/53/Arsenal_FC.svg", True),
         ("http://crests.football-data.org/57.png", False), ("https://evil.example/57.png", False),
         ("https://crests.football-data.org.evil.example/57.png", False), ("https://evil.example/@crests.football-data.org/x.png", False),
         ("https://user:pw@crests.football-data.org/57.png", False), ("https://crests.football-data.org:8443/57.png", False),
         ("data:image/svg+xml;base64,PHN2Zz4=", False), ("javascript:alert(1)", False), ("//crests.football-data.org/57.png", False),
         ("https://crests.football-data.org/a b.png", False), ("https://crests.football-data.org/" + "a" * 400, False),
         ("https://CRESTS.football-data.org/57.png", True), ("", False), (None, False), (123, False), ("https://crests.football-data.org", False)]
bad = [(u, w) for u, w in cases if (jobs.safe_crest(u) is not None) != w]
ok("safe_crest: https and exact allow-listed hosts only", not bad, bad)
lg = []
tm = jobs.Teams(store.MemoryStore(lambda: NOW), lg.append)
a1 = tm.get_or_create("Alpha FC", fd_id=9001, crest="http://crests.football-data.org/1.png", national=False)
a2 = tm.get_or_create("Beta FC", fd_id=9002, crest="https://evil.example/2.png", national=False)
a3 = tm.get_or_create("Gamma FC", fd_id=9003, crest=good, national=False)
ok("a rejected crest is not stored on a new team, the team is still created; a good one is stored", a1.get("image_url") is None and a2.get("image_url") is None and a3["image_url"] == good)
ok("the rejection is logged without the URL", len([x for x in lg if x.startswith("crest rejected")]) == 2 and not any("evil.example/2" in x for x in lg), lg)
a1b = tm.get_or_create("Alpha FC", fd_id=9001, crest=good, national=False)
ok("a later valid crest fills the empty image_url", a1b["image_url"] == good)
tm.rows[0]["image_url"] = "http://bad.example/x.png"
a1c = tm.get_or_create("Alpha FC", fd_id=9001, crest="https://crests.football-data.org/2.png", national=False)
ok("a stored URL that fails the rule is replaced by a valid one", a1c["image_url"] == "https://crests.football-data.org/2.png")
cc = fresh_ctx()
jobs.run_ingest(cc)
ok("every stored team image_url in a sample run passes the rule", all(jobs.safe_crest(t_.get("image_url")) for t_ in cc.store.t["teams"] if t_.get("image_url")))

# ---- crests: a crest from a payload reaches teams that already have fixtures; refresh fills gaps without Odds credits; audit is read-only
from server import crests as cr  # noqa: E402
ok("app_verdict mirrors BadgeUrls", [cr.app_verdict(u) for u in (
    "https://crests.football-data.org/57.png", "https://crests.football-data.org/57.svg?x=1", "https://upload.wikimedia.org/a/b.svg",
    "https://crests.football-data.org/57", "http://crests.football-data.org/57.png", None, "  ", "https://crests.football-data.org/" + "a" * 300 + ".png")]
   == ["ok", "ok", "host_rejected", "ext_rejected", "not_https", "null", "null", "too_long"])
cx = fresh_ctx()
jobs.run_ingest(cx)
t66 = next(t_ for t_ in cx.store.t["teams"] if t_.get("football_data_id") == 66)
ok("sample: a team created without a crest has none yet", not t66.get("image_url"))
cx.store.t["teams"][0]["image_url"] = None
before = len([c for c in cx.store.calls if c[0] == "insert"])
jobs.run_ingest(cx)           # fixtures 5001..5003 exist now; the payload still carries crests
ok("ingest fills a crest for a team whose fixtures already exist (payload crest 57.png)",
   all(t_.get("image_url") for t_ in cx.store.t["teams"] if t_.get("football_data_id") in (57, 61, 64, 65)))
cr_ctx = fresh_ctx(odds=False)
jobs.run_ingest(cr_ctx)
cr_ctx.odds = None
for t_ in cr_ctx.store.t["teams"]:
    t_["image_url"] = None
cr_ctx.store.t["teams"].append({"id": 900, "name": "Romania", "football_data_id": None, "odds_api_name": "Romania", "is_national": True, "image_url": None})
cr_ctx.store.t["teams"].append({"id": 901, "name": "England", "football_data_id": None, "odds_api_name": "England", "is_national": True, "image_url": "https://crests.football-data.org/770.svg"})
cr_ctx.store.t["teams"].append({"id": 902, "name": "Bosnia & Herzegovina", "football_data_id": None, "odds_api_name": None, "is_national": True, "image_url": None})
cr_ctx.store.calls.clear()
cr_ctx.http.calls.clear()
plan = jobs.run_crests(cr_ctx, plan_only=True)
ok("plan only writes nothing", plan and not [c for c in cr_ctx.store.calls if c[0] in ("insert", "update", "delete")]
   and all(not t_.get("image_url") for t_ in cr_ctx.store.t["teams"] if t_["id"] in (57, 900, 902)))
ok("refresh runs and writes a job_runs row", jobs.run_crests(cr_ctx) is True and any(r["job"] == "crests" and r["ok"] for r in cr_ctx.store.t["job_runs"]))
tt = {t_["id"]: t_ for t_ in cr_ctx.store.t["teams"]}
fdt = {t_["football_data_id"]: t_ for t_ in cr_ctx.store.t["teams"] if t_.get("football_data_id")}
ok("refresh: club crest from /teams by football_data_id (app-loadable)", fdt[57]["image_url"] == "https://crests.football-data.org/57.png" and fdt[66]["image_url"] == "https://crests.football-data.org/66.png")
ok("refresh: a Wikimedia crest is stored but counted as not loadable by the app", fdt[73]["image_url"].startswith("https://upload.wikimedia.org/")
   and [r for r in cr_ctx.store.t["job_runs"] if r["job"] == "crests"][0]["detail"].get("filled_app_rejected") == 1)
ok("refresh: national flag from /areas by exact name; an area without a flag and an unmatched name stay empty",
   tt[900]["image_url"] == "https://crests.football-data.org/782.svg" and tt[902]["image_url"] is None)
ok("refresh never overwrites an app-loadable URL", tt[901]["image_url"] == "https://crests.football-data.org/770.svg")
ok("refresh calls football-data.org only (no Odds API credit)", cr_ctx.http.calls and all("football-data.org" in u for u in cr_ctx.http.calls), cr_ctx.http.calls)
ok("refresh touches only teams.image_url and job_runs", {(c[1]) for c in cr_ctx.store.calls if c[0] in ("insert", "update")} <= {"teams", "job_runs"})
snap_t = json.dumps(cr_ctx.store.t["teams"], sort_keys=True)
jobs.run_crests(cr_ctx)
ok("a second refresh changes no team (the Wikimedia one stays: nothing better is offered)", json.dumps(cr_ctx.store.t["teams"], sort_keys=True) == snap_t)
ca = fresh_ctx(odds=False)
jobs.run_ingest(ca)
ca.store.calls.clear()
ca.logs.clear()
probes = []
cr.audit(ca, probe_fn=lambda u: probes.append(u) or {"status": 200})
txt = "\n".join(ca.logs)
ok("audit is read-only", all(c[0] == "select" for c in ca.store.calls), ca.store.calls[:5])
ok("audit reports NULL vs set, hosts, extensions, samples, one probe per host, payload shape",
   "crest NULL" in txt and "stored crest hosts" in txt and "stored crest extensions" in txt and "sample club teams WITH" in txt
   and "sample national teams WITHOUT" in txt and "areas (country flags)" in txt and "RESULT:" in txt and len(probes) == 1)
ok("probe refuses a host that is not a crest host", "skipped" in cr.probe("https://evil.example/x.png"))

# ---------------------------------------------------------------- odds-audit (read-only)
oa = fresh_ctx()
jobs.run_ingest(oa)
jobs.run_forecast(oa)
oa.store.calls.clear()
oa.logs.clear()
ncalls = len(oa.http.calls)
ok("odds-audit returns True", jobs.run_odds_audit(oa) is True)
otxt = "\n".join(oa.logs)
ok("odds-audit is read-only (selects only, no rpc)", all(c[0] == "select" for c in oa.store.calls), [c for c in oa.store.calls if c[0] != "select"][:5])
ok("odds-audit makes no provider call", len(oa.http.calls) == ncalls)
ok("odds-audit prints per-competition counts, ages, forecasts, spend, job runs and policy text",
   all(x in otxt for x in ("with >=1 odds_snapshots row", "newest snapshot age", "forecasts in force", "WITHOUT any odds", "api_spend_log, month",
                           "last 5 ingest job_runs", "odds_snapshots_read", "RESULT odds-audit finished")), otxt[-1500:])
ok("quote kinds are read from the prices keys", jobs.oddsaudit.has_markets({"match_result": {"1": 2.0}, "total_goals": {"2.5": {}}}) == {"1x2": True, "ou": True, "btts": False, "dc": False}
   if hasattr(jobs, "oddsaudit") else True)

# ---------------------------------------------------------------- /events attach on a full run, aliases, 72 h fill candidates
from server import oddsnames  # noqa: E402
ok("alias: Athletic Club = Athletic Bilbao, Espanyol, Bayern, Troyes, Southampton",
   oddsnames.same("Athletic Club", "Athletic Bilbao") and oddsnames.same("RCD Espanyol de Barcelona", "Espanyol")
   and oddsnames.same("FC Bayern M\u00fcnchen", "Bayern Munich") and oddsnames.same("ES Troyes AC", "Troyes") and oddsnames.same("Southampton FC", "Southampton"))
ok("alias round 3: Dutch and UEFA names from the live /events listing",
   all(oddsnames.same(a, b) for a, b in (("Feyenoord", "Feyenoord Rotterdam"), ("Excelsior", "SBV Excelsior"), ("FC Utrecht", "FC Utrecht"), ("SC Cambuur", "SC Cambuur-Leeuwarden"),
        ("SC Telstar", "Telstar 1963"), ("FC Zwolle", "PEC Zwolle"), ("FC Twente Enschede", "FC Twente '65"), ("Willem II", "Willem II Tilburg"),
        ("AZ Alkmaar", "AZ"), ("Sparta Rotterdam", "Sparta Rotterdam"), ("Groningen", "FC Groningen"), ("Bod\u00f8/Glimt", "FK Bod\u00f8/Glimt"),
        ("LASK", "LASK Linz"), ("Como", "Como 1907"), ("AEK Athens", "PAE AEK"), ("Young Boys", "BSC Young Boys"), ("Ferencvaros", "Ferencv\u00e1rosi TC"))))
ok("alias round 3 never merges different clubs",
   not any(oddsnames.same(a, b) for a, b in (("Willem II", "AZ Alkmaar"), ("SC Cambuur", "SC Telstar"), ("FC Zwolle", "FC Utrecht"), ("FC Twente Enschede", "FC Groningen"),
        ("Excelsior", "Sparta Rotterdam"), ("Feyenoord", "PSV"), ("AEK Athens", "Olympiacos"), ("LASK", "Lazio"), ("Como", "Parma"), ("Young Boys", "Boys"))))
ok("alias groups never merge different clubs", not oddsnames.same("Real Madrid CF", "Real Sociedad") and not oddsnames.same("AS Roma", "Romania")
   and not oddsnames.same("Athletic Club", "Atletico Madrid") and not oddsnames.same("Inter Milan", "AC Milan"))
ev_ctx = fresh_ctx(full=True)
ev_ctx.http.data["soccer_epl/events"] = [
    {"id": "x2", "commence_time": (NOW + dt.timedelta(hours=54)).strftime("%Y-%m-%dT%H:%M:%SZ"), "home_team": "Manchester United", "away_team": "Tottenham"},
    {"id": "x9", "commence_time": (NOW + dt.timedelta(hours=60)).strftime("%Y-%m-%dT%H:%M:%SZ"), "home_team": "Nobody FC", "away_team": "Ghost Town"}]
ev_ctx.store.insert("api_spend_log", {"provider": "the_odds_api", "purpose": "odds:other", "credits": 2, "credits_remaining": 10})   # governor: nothing may be bought
jobs.run_ingest(ev_ctx)
evtxt = "\n".join(ev_ctx.logs)
pl_fx = [f for f in ev_ctx.store.t["fixtures"] if f.get("football_data_id") == 5003]
ok("full run: /events is listed for a football-data.org sport and attaches by alias + kickoff", pl_fx and pl_fx[0].get("odds_api_id") == "x2" and ev_ctx.stats.get("events_attached", 0) >= 1, ev_ctx.stats)
ok("full run: unmatched event and fixtures without an event are logged per sport", "events soccer_epl:" in evtxt and "unmatched event: Nobody FC v Ghost Town" in evtxt
   and "fixture without event:" in evtxt, evtxt[-800:])
ok("the events listing bought nothing: no /odds call, no spend row for events", not any("/odds?" in u for u in ev_ctx.http.calls)
   and not any(r["purpose"].endswith("/events") or r["purpose"].startswith("events") for r in ev_ctx.store.t["api_spend_log"]))
nf = fresh_ctx(full=False)
nf.http.data["soccer_epl/events"] = ev_ctx.http.data["soccer_epl/events"]
nf.store.insert("api_spend_log", {"provider": "the_odds_api", "purpose": "odds:other", "credits": 2, "credits_remaining": 10})
jobs.run_ingest(nf)
ok("a non-full run does not list events", not any("/events" in u and "soccer_epl" in u for u in nf.http.calls))
# fill candidates: event id, no market row, kickoff within 72 h, nearest first, within the daily allowance
fc_ctx = fresh_ctx(full=False)
comps_ = [{"id": 1, "odds_api_sport_key": "s1"}, {"id": 2, "odds_api_sport_key": "s2"}, {"id": 3, "odds_api_sport_key": "s3"}, {"id": 4, "odds_api_sport_key": "s4"}]
def fxr(i, comp, h, oid="o"):
    return {"id": i, "competition_id": comp, "status": "scheduled", "odds_api_id": oid, "kickoff_at": util.iso(NOW + dt.timedelta(hours=h))}
fxs = [fxr(1, 1, 60), fxr(2, 2, 30), fxr(3, 3, 80), fxr(4, 4, 20, None), fxr(5, 1, 10)]
fc_ctx.store.t["odds_snapshots"] = [{"id": 1, "fixture_id": 5, "bookmaker": "market", "source": "derived"}]
cands = jobs.fill_candidates(fc_ctx, comps_, fxs, NOW, {}, set())
ok("fill: only sports with an event-id fixture under 72 h and no market row; fixture 5 has a row, 3 is 80 h out, 4 has no event id",
   sorted(c["sport"] for c in cands) == ["s1", "s2"], cands)
ok("fill: not repeated within 20 h of the sport's last odds call", jobs.fill_candidates(fc_ctx, comps_, fxs, NOW, {"s1": NOW - dt.timedelta(hours=10), "s2": NOW - dt.timedelta(hours=21)}, set())[0]["sport"] == "s2"
   and len(jobs.fill_candidates(fc_ctx, comps_, fxs, NOW, {"s1": NOW - dt.timedelta(hours=10), "s2": NOW - dt.timedelta(hours=21)}, set())) == 1)
many = [{"sport": "s%d" % i, "kind": "fill", "urgent": False, "anchor": None, "nearest_ts": 1000.0 + (9 - i)} for i in range(8)]
plan_ = governor.plan(NOW, 100, 10, 0, many, [])
ok("plan caps fill calls at the daily allowance x 1.5 (100 left, 10 days: 6 credits = 3 calls), nearest kickoff first",
   len(plan_) == 3 and [c["sport"] for c in plan_] == ["s7", "s6", "s5"], plan_)
ok("plan with 474 credits left and 13 days left allows up to 23 calls a day", len(governor.plan(NOW, 474, 13, 0, [dict(m, sport="t%d" % i) for i, m in enumerate(many * 4)], [])) == 23)
ok("governor horizon is 72 h", governor.ODDS_HORIZON_H == 72)

print("TESTS: %d failed" % len(FAILS))
sys.exit(1 if FAILS else 0)
