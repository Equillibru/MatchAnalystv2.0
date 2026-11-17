"""Hand-written sample provider responses (shapes follow the providers' documented JSON) and fake transports.
These are NOT recordings from live calls: no provider key was available. They exist so the job can run offline."""
import json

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
        self.calls = []
        self.remaining = 480

    def get(self, url, headers=None):
        self.calls.append(url)
        assert "football-data.org" in url or "the-odds-api.com" in url, "unexpected host in offline run: " + url.split("?")[0]
        for k, v in self.data.items():
            if k in url:
                hdr = {}
                if "the-odds-api" in url and ("/odds" in url or "/scores" in url):
                    self.remaining -= 2
                    hdr = {"x-requests-last": "2", "x-requests-remaining": str(self.remaining)}
                return 200, hdr, json.dumps(v)
        return 200, {}, json.dumps({"matches": []} if "football-data" in url else [])
