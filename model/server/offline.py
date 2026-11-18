"""Hand-written sample provider responses (shapes follow the providers' documented JSON) and fake transports.
These are NOT recordings from live calls: no provider key was available. They exist so the job can run offline."""
import datetime as dt
import json
import urllib.parse

from . import util

PIN = "pinnacle"


def _book(key, home, away, h, d, a, totals):
    mk = [{"key": "h2h", "outcomes": [{"name": home, "price": h}, {"name": "Draw", "price": d}, {"name": away, "price": a}]}]
    if totals:
        outs = []
        for pt, (o, u) in totals.items():
            outs += [{"name": "Over", "price": o, "point": pt}, {"name": "Under", "price": u, "point": pt}]
        mk.append({"key": "totals", "outcomes": outs})
    return {"key": key, "title": key, "markets": mk}


def sample(now):
    """-> dict of url-substring -> JSON text, relative to `now` (aware UTC)."""
    t = lambda h: util.iso(now + __import__("datetime").timedelta(hours=h))
    fd_pl = {"matches": [
        {"id": 5001, "utcDate": t(-30), "status": "FINISHED", "stage": "REGULAR_SEASON", "season": {"startDate": "2026-08-01"},
         "homeTeam": {"id": 57, "name": "Arsenal FC", "crest": "https://crests.football-data.org/57.png"},
         "awayTeam": {"id": 61, "name": "Chelsea FC", "crest": "https://crests.football-data.org/61.png"},
         "score": {"duration": "REGULAR", "fullTime": {"home": 2, "away": 1}}},
        {"id": 5002, "utcDate": t(30), "status": "TIMED", "stage": "REGULAR_SEASON", "season": {"startDate": "2026-08-01"},
         "homeTeam": {"id": 64, "name": "Liverpool FC", "crest": "https://crests.football-data.org/64.png"},
         "awayTeam": {"id": 65, "name": "Manchester City FC", "crest": "https://crests.football-data.org/65.png"},
         "score": {"fullTime": {"home": None, "away": None}}},
        {"id": 5003, "utcDate": t(54), "status": "TIMED", "stage": "REGULAR_SEASON", "season": {"startDate": "2026-08-01"},
         "homeTeam": {"id": 66, "name": "Manchester United FC", "crest": None},
         "awayTeam": {"id": 73, "name": "Tottenham Hotspur FC", "crest": None},
         "score": {"fullTime": {"home": None, "away": None}}}]}
    fd_elc = {"matches": [
        {"id": 6001, "utcDate": t(28), "status": "TIMED", "stage": "REGULAR_SEASON", "season": {"startDate": "2026-08-01"},
         "homeTeam": {"id": 340, "name": "Leeds United FC"}, "awayTeam": {"id": 341, "name": "Burnley FC"},
         "score": {"fullTime": {"home": None, "away": None}}}]}
    epl_odds = [
        {"id": "e1", "commence_time": t(30), "home_team": "Liverpool", "away_team": "Manchester City", "bookmakers": [
            _book(PIN, "Liverpool", "Manchester City", 2.60, 3.70, 2.60, {2.5: (1.85, 2.02)}),
            _book("bet365", "Liverpool", "Manchester City", 2.50, 3.60, 2.55, {2.5: (1.80, 2.00)})]},
        {"id": "e2", "commence_time": t(54), "home_team": "Manchester United", "away_team": "Tottenham Hotspur", "bookmakers": [
            _book(PIN, "Manchester United", "Tottenham Hotspur", 2.30, 3.60, 3.10, {2.5: (1.75, 2.12)})]}]
    bel_events = [{"id": "b1", "commence_time": t(26), "home_team": "Club Brugge", "away_team": "Anderlecht"},
                  {"id": "b2", "commence_time": t(-32), "home_team": "Genk", "away_team": "Standard Liege"}]
    bel_odds = [{"id": "b1", "commence_time": t(26), "home_team": "Club Brugge", "away_team": "Anderlecht", "bookmakers": [
        _book("bet365", "Club Brugge", "Anderlecht", 1.60, 4.20, 5.00, {2.5: (1.70, 2.15)}),
        _book("unibet", "Club Brugge", "Anderlecht", 1.62, 4.10, 5.20, {2.5: (1.72, 2.10)}),
        _book("williamhill", "Club Brugge", "Anderlecht", 1.58, 4.30, 4.90, {2.5: (1.68, 2.20)}),
        _book("marathonbet", "Club Brugge", "Anderlecht", 1.61, 4.20, 5.10, {2.5: (1.71, 2.14)})]}]
    elc_odds = [{"id": "c1", "commence_time": t(28), "home_team": "Leeds United", "away_team": "Burnley", "bookmakers": [
        _book(PIN, "Leeds United", "Burnley", 1.95, 3.50, 4.10, {2.5: (1.95, 1.90)})]}]
    bel_scores = [{"id": "b2", "completed": True, "home_team": "Genk", "away_team": "Standard Liege",
                   "scores": [{"name": "Genk", "score": "3"}, {"name": "Standard Liege", "score": "1"}]},
                  {"id": "b1", "completed": False, "home_team": "Club Brugge", "away_team": "Anderlecht", "scores": None}]
    fd_pl_teams = {"teams": [{"id": 57, "name": "Arsenal FC", "crest": "https://crests.football-data.org/57.png"},
                             {"id": 66, "name": "Manchester United FC", "crest": "https://crests.football-data.org/66.png"},
                             {"id": 73, "name": "Tottenham Hotspur FC", "crest": "https://upload.wikimedia.org/wikipedia/en/b/b4/Spurs.svg"}]}
    fd_areas = {"areas": [{"id": 2077, "name": "Romania", "countryCode": "ROU", "flag": "https://crests.football-data.org/782.svg"},
                          {"id": 2088, "name": "Bosnia-Herzegovina", "countryCode": "BIH", "flag": None},
                          {"id": 2072, "name": "England", "countryCode": "ENG", "flag": "https://crests.football-data.org/770.svg"}]}
    return {"competitions/PL/teams": fd_pl_teams, "areas": fd_areas, "competitions/PL/matches": fd_pl, "competitions/ELC/matches": fd_elc,
            "soccer_epl/odds": epl_odds, "soccer_belgium_first_div/events": bel_events,
            "soccer_belgium_first_div/odds": bel_odds, "soccer_efl_champ/odds": elc_odds,
            "soccer_belgium_first_div/scores": bel_scores}


class FakeHttp:
    """Routes a URL to a sample body; unknown FD competitions return no matches, unknown sports return []."""

    def __init__(self, now):
        self.data = sample(now)
        self.af = af_sample(now)
        self.calls = []
        self.remaining = 480
        self.af_remaining = 7000

    def get(self, url, headers=None):
        self.calls.append(url)
        assert "football-data.org" in url or "the-odds-api.com" in url or "api-sports.io" in url, "unexpected host in offline run: " + url.split("?")[0]
        if "api-sports.io" in url:
            assert headers and headers.get("x-apisports-key"), "API-Football request without a key header"
            self.af_remaining -= 1
            return 200, {"x-ratelimit-requests-limit": "7500", "x-ratelimit-requests-remaining": str(self.af_remaining)}, json.dumps(af_route(self.af, url))
        for k, v in self.data.items():
            if k in url:
                hdr = {}
                if "the-odds-api" in url and ("/odds" in url or "/scores" in url):
                    self.remaining -= 2
                    hdr = {"x-requests-last": "2", "x-requests-remaining": str(self.remaining)}
                return 200, hdr, json.dumps(v)
        return 200, {}, json.dumps({"matches": []} if "football-data" in url else [])


# ------------------------------------------------------------------------------------------------ API-Football sample (hand-written, documented shapes)
def _bet(name, values):
    return {"id": 0, "name": name, "values": [{"value": v, "odd": str(o)} for v, o in values]}


def _af_book(bid, name, h, d, a, dc, yes, no, ou):
    return {"id": bid, "name": name, "bets": [
        _bet("Match Winner", [("Home", h), ("Draw", d), ("Away", a)]),
        _bet("Double Chance", [("Home/Draw", dc[0]), ("Home/Away", dc[1]), ("Draw/Away", dc[2])]),
        _bet("Both Teams Score", [("Yes", yes), ("No", no)]),
        _bet("Goals Over/Under", [("Over 2.5", ou[0]), ("Under 2.5", ou[1]), ("Over 1.5", 1.3), ("Under 1.5", 3.4), ("Over 2.25", 1.7), ("Under 2.25", 2.1)]),
        _bet("Goals Over/Under First Half", [("Over 0.5", 1.5), ("Under 0.5", 2.5)])]}


def _af_fx(fid, league, season, ts, short, home, away, ft=None, goals=None):
    return {"fixture": {"id": fid, "timestamp": int(ts.timestamp()), "date": util.iso(ts), "status": {"short": short, "long": short}},
            "league": {"id": league, "season": season, "round": "Regular Season - 12"},
            "teams": {"home": {"id": home[0], "name": home[1], "logo": "https://media.api-sports.io/football/teams/%d.png" % home[0]},
                      "away": {"id": away[0], "name": away[1], "logo": "https://media.api-sports.io/football/teams/%d.png" % away[0]}},
            "goals": {"home": (goals or ft or (None, None))[0], "away": (goals or ft or (None, None))[1]},
            "score": {"fulltime": {"home": (ft or (None, None))[0], "away": (ft or (None, None))[1]}}}


def af_sample(now):
    t = lambda h: now + dt.timedelta(hours=h)
    pl = [_af_fx(9001, 39, 2026, t(-30), "FT", (42, "Arsenal"), (49, "Chelsea"), (2, 1)),
          _af_fx(9002, 39, 2026, t(30), "NS", (40, "Liverpool"), (50, "Manchester City")),
          _af_fx(9003, 39, 2026, t(54), "NS", (33, "Manchester United"), (47, "Tottenham"))]
    bel = [_af_fx(9101, 144, 2026, t(26), "NS", (569, "Club Brugge KV"), (554, "RSC Anderlecht")),
           _af_fx(9102, 144, 2026, t(-32), "AET", (742, "Genk"), (733, "Standard Liège"), (3, 1), (4, 2))]
    pl_odds = [{"fixture": {"id": 9002}, "bookmakers": [
        _af_book(4, "Pinnacle", 2.60, 3.70, 2.60, (1.5, 1.3, 1.5), 1.8, 2.0, (1.85, 2.02)),
        _af_book(8, "Bet365", 2.50, 3.60, 2.55, (1.45, 1.28, 1.5), 1.75, 2.05, (1.80, 2.00)),
        _af_book(6, "Bwin", 2.55, 3.65, 2.60, (1.5, 1.3, 1.5), 1.8, 2.0, (1.83, 2.0))]},
        {"fixture": {"id": 9003}, "bookmakers": [_af_book(4, "Pinnacle", 2.30, 3.60, 3.10, (1.4, 1.3, 1.7), 1.7, 2.1, (1.75, 2.12))]}]
    bel_odds = [{"fixture": {"id": 9101}, "bookmakers": [
        _af_book(8, "Bet365", 1.60, 4.20, 5.00, (1.15, 1.25, 2.3), 1.7, 2.1, (1.70, 2.15)),
        _af_book(16, "Unibet", 1.62, 4.10, 5.20, (1.16, 1.26, 2.2), 1.72, 2.05, (1.72, 2.10)),
        _af_book(7, "William Hill", 1.58, 4.30, 4.90, (1.14, 1.24, 2.35), 1.7, 2.1, (1.68, 2.20)),
        _af_book(2, "Marathonbet", 1.61, 4.20, 5.10, (1.15, 1.25, 2.3), 1.7, 2.1, (1.71, 2.14))]}]
    return {"fixtures": {39: pl, 144: bel}, "odds": {39: pl_odds, 144: bel_odds}}


def af_envelope(response, get="x", page=1, total=1):
    return {"get": get, "parameters": {}, "errors": [], "results": len(response), "paging": {"current": page, "total": total}, "response": response}


def af_route(data, url):
    """-> JSON-able envelope for an API-Football URL of the sample."""
    u = urllib.parse.urlsplit(url)
    q = {k: v[0] for k, v in urllib.parse.parse_qs(u.query).items()}
    path = u.path.strip("/")
    league = int(q["league"]) if "league" in q else int(q.get("id", 0))
    if path == "leagues":
        return af_envelope([{"league": {"id": league}, "seasons": [{"year": 2025, "current": False}, {"year": 2026, "current": True}]}], "leagues")
    if path == "fixtures" and "ids" in q:
        ids = {int(i) for i in q["ids"].split("-")}
        return af_envelope([f for fx in data["fixtures"].values() for f in fx if f["fixture"]["id"] in ids], "fixtures")
    if path == "fixtures":
        return af_envelope(list(data["fixtures"].get(league, [])), "fixtures")
    if path == "odds":
        day = q.get("date")
        items = [o for o in data["odds"].get(league, []) if any(
            f["fixture"]["id"] == o["fixture"]["id"] and util.iso(dt.datetime.fromtimestamp(f["fixture"]["timestamp"], dt.timezone.utc))[:10] == day
            for f in data["fixtures"].get(league, []))]
        return af_envelope(items, "odds")
    return af_envelope([], path)
