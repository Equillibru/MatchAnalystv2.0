"""football-data.org and The Odds API clients, plus pure parsers. Transport is injected so tests never touch the network."""
import json

from . import util

FD_BASE = "https://api.football-data.org/v4/"
ODDS_BASE = "https://api.the-odds-api.com/v4/"
FD_SPACING_S = 7          # 10 calls a minute on the free plan; 7 s gives margin
MONTHLY_CREDITS = 500     # v1.3 constant; the provider pages do not state it (PILOT_DATA_PLAN section 0)

STATUS = {"SCHEDULED": "scheduled", "TIMED": "scheduled", "IN_PLAY": "live", "PAUSED": "live",
          "FINISHED": "finished", "AWARDED": "awarded", "SUSPENDED": "live", "POSTPONED": "postponed",
          "CANCELLED": "cancelled"}


class ProviderError(Exception):
    def __init__(self, msg, status=None):
        super().__init__(msg)
        self.status = status


def fd_goals90(m):
    """-> (home, away, basis). regularTime wins when present (extra time); a REGULAR duration makes fullTime a 90-minute score."""
    sc = m.get("score") or {}
    rt, ft = sc.get("regularTime") or {}, sc.get("fullTime") or {}
    if rt.get("home") is not None and rt.get("away") is not None:
        return rt["home"], rt["away"], "regular_time"
    if ft.get("home") is not None and ft.get("away") is not None:
        return ft["home"], ft["away"], "regular_time" if sc.get("duration") == "REGULAR" else "unverified"
    return None, None, None


def parse_fd_matches(body):
    """football-data.org /competitions/{code}/matches body -> list of normalised dicts."""
    out = []
    for m in json.loads(body).get("matches", []):
        h, a = m.get("homeTeam") or {}, m.get("awayTeam") or {}
        if not (h.get("id") and a.get("id") and m.get("utcDate") and m.get("id")):
            continue
        hg, ag, basis = fd_goals90(m)
        status = STATUS.get(m.get("status"), "scheduled")
        out.append({"fd_id": m["id"], "kickoff": util.parse_iso(m["utcDate"]), "status": status, "stage": m.get("stage"),
                    "season": ((m.get("season") or {}).get("startDate") or "")[:4] or None,
                    "home": {"fd_id": h["id"], "name": h.get("name") or h.get("shortName"), "crest": h.get("crest")},
                    "away": {"fd_id": a["id"], "name": a.get("name") or a.get("shortName"), "crest": a.get("crest")},
                    "hg": hg if status == "finished" else None, "ag": ag if status == "finished" else None,
                    "score_basis": basis if status == "finished" else None})
    return out


def parse_odds_events(body):
    """Odds API list (events or odds) -> list of dicts (bookmakers kept raw)."""
    out = []
    for e in json.loads(body):
        if not (e.get("id") and e.get("commence_time") and e.get("home_team") and e.get("away_team")):
            continue
        out.append({"id": e["id"], "kickoff": util.parse_iso(e["commence_time"]), "home": e["home_team"],
                    "away": e["away_team"], "bookmakers": e.get("bookmakers") or []})
    return out


def parse_odds_scores(body):
    out = {}
    for e in json.loads(body):
        sc = {s.get("name"): s.get("score") for s in (e.get("scores") or [])}
        try:
            hg, ag = int(sc.get(e.get("home_team"))), int(sc.get(e.get("away_team")))
        except (TypeError, ValueError):
            hg = ag = None
        out[e["id"]] = {"completed": bool(e.get("completed")), "hg": hg, "ag": ag}
    return out


class FootballData:
    def __init__(self, key, get=util.real_get, sleep=util.sleep):
        self.key, self.get, self.sleep, self.last = key, get, sleep, None

    def matches(self, code, date_from, date_to):
        if self.last is not None:
            self.sleep(FD_SPACING_S)
        self.last = True
        url = "%scompetitions/%s/matches?dateFrom=%s&dateTo=%s" % (FD_BASE, code, date_from, date_to)
        status, hdr, body = self.get(url, {"X-Auth-Token": self.key})
        if status == 429:
            self.sleep(30)
            status, hdr, body = self.get(url, {"X-Auth-Token": self.key})
        if status != 200:
            raise ProviderError("football-data.org %s: HTTP %s" % (code, status), status)
        return parse_fd_matches(body)

    def _fd(self, path):
        if self.last is not None:
            self.sleep(FD_SPACING_S)
        self.last = True
        url = FD_BASE + path
        status, hdr, body = self.get(url, {"X-Auth-Token": self.key})
        if status == 429:
            self.sleep(30)
            status, hdr, body = self.get(url, {"X-Auth-Token": self.key})
        if status != 200:
            raise ProviderError("football-data.org %s: HTTP %s" % (path.split("?")[0], status), status)
        return body

    def teams(self, code):
        """/competitions/{code}/teams -> [{fd_id, name, crest, area}] (one call, no Odds credits)."""
        from . import crests
        return crests.parse_fd_teams(self._fd("competitions/%s/teams" % code))

    def areas(self):
        """/areas -> [{id, name, code, flag}] (one call; the flag is the country flag URL)."""
        from . import crests
        return crests.parse_fd_areas(self._fd("areas"))


class OddsApi:
    def __init__(self, key, get=util.real_get, sleep=util.sleep):
        self.key, self.get, self.sleep = key, get, sleep
        self.remaining = None
        self.last_cost = None

    def _call(self, path, params, costs):
        q = "&".join("%s=%s" % kv for kv in params + [("apiKey", self.key)])
        url = "%ssports/%s?%s" % (ODDS_BASE, path, q) if path else "%ssports?%s" % (ODDS_BASE, q)
        status, hdr, body = self.get(url, {})
        if status == 429:
            self.sleep(2.5)
            status, hdr, body = self.get(url, {})
        if costs:
            try:
                self.last_cost = int(float(hdr.get("x-requests-last", "nan")))
                self.remaining = int(float(hdr.get("x-requests-remaining", "nan")))
            except ValueError:
                self.last_cost = None
        if status == 401 and "OUT_OF_USAGE_CREDITS" in body:
            raise ProviderError("The Odds API: out of usage credits")
        if status != 200:
            raise ProviderError("The Odds API %s: HTTP %s" % (path.split("/")[0], status))
        return body

    def sports(self):
        return json.loads(self._call("", [("all", "true")], False))

    def events(self, sport):
        return parse_odds_events(self._call("%s/events" % sport, [("dateFormat", "iso")], False))

    def odds(self, sport):
        return parse_odds_events(self._call("%s/odds" % sport, [("regions", "eu"), ("markets", "h2h,totals"),
                                                                 ("oddsFormat", "decimal"), ("dateFormat", "iso")], True))

    def scores(self, sport):
        return parse_odds_scores(self._call("%s/scores" % sport, [("daysFrom", "3"), ("dateFormat", "iso")], True))
