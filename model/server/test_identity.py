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

print("TESTS: %d failed" % len(FAILS))
sys.exit(1 if FAILS else 0)
