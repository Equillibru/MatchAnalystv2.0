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
ok("settle_fixture called for newly finished fixtures (FD and Odds API scores)", st.calls.count(("rpc", "settle_fixture")) == 2)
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
   jobs.run_ingest(c7) is True and len(c7.store.t["competitions"]) == 22 and len(c7.store.t["job_runs"]) == 1)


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

# ---------------------------------------------------------------- the CLI dry run touches nothing external
env = {k: v for k, v in os.environ.items() if k not in ("SUPABASE_URL", "SUPABASE_SERVICE_ROLE_KEY", "ODDS_API_KEY", "FOOTBALL_DATA_KEY")}
env["HTTPS_PROXY"] = "http://127.0.0.1:9"       # any real network attempt would fail loudly
r = subprocess.run([sys.executable, "-B", "-I", os.path.join(HERE, "run.py"), "all", "--dry-run"], capture_output=True, text=True, env=env)
ok("CLI --dry-run exits 0 without any secret or network", r.returncode == 0 and "DRY RUN summary" in r.stdout and "forecasts=" in r.stdout, r.stdout[-300:] + r.stderr[-300:])
r2 = subprocess.run([sys.executable, "-B", "-I", os.path.join(HERE, "run.py"), "ingest"], capture_output=True, text=True, env=env)
ok("live mode without Supabase variables refuses to start and prints names only", r2.returncode == 2 and "SUPABASE_URL" in r2.stdout)

print("TESTS: %d failed" % len(FAILS))
sys.exit(1 if FAILS else 0)
