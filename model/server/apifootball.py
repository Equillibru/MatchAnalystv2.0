"""API-Football v3 client (api-sports.io), pure parsers and the daily budget guard. Transport is injected so tests never touch the network.

Base https://v3.football.api-sports.io/, header x-apisports-key. The key is held only in the client object and sent only in that header;
it is never part of a URL, a log line or an exception text (every message is scrubbed again before it leaves this module).

Confirmed by the 18 Nov live coverage check (237 requests, see docs/v2/model/API_FOOTBALL_PLAN.md section 1): the league ids below, fixtures with
teams.home/away.logo for clubs and national teams, pre-match odds with Match Winner, Double Chance, Goals Over/Under and Both Teams Score from up to
10 bookmakers for the competitions in ODDS_COMPETITIONS. Everything else (field names of /odds, the paging object, rate-limit headers other than
x-ratelimit-requests-*, status codes) is read from the API documentation and marked ASSUMED where it is used.
"""
import datetime as dt
import json
import math
import re
import urllib.parse

from . import providers, util

BASE = "https://v3.football.api-sports.io/"
DAILY_LIMIT = 7500            # Pro plan, requests per day (owner's plan)
GUARD_USED = 6500             # the job stops asking for more when this many requests were used today (UTC day)
PACE_S = 0.2                  # pause between requests (Pro allows 300 a minute; this stays far below)
MAX_PAGES = 10

# Competition name (seed.COMPETITIONS) -> API-Football league id. CONFIRMED for all 22 by the 18 Nov live check.
LEAGUE_IDS = {
    "Premier League": 39, "Ligue 1": 61, "Bundesliga": 78, "Serie A": 135, "LaLiga": 140, "Primeira Liga": 94,
    "Belgian Pro League": 144, "Eredivisie": 88, "Romanian SuperLiga": 283, "Turkish Super Lig": 203,
    "Greek Super League": 197, "Danish Superliga": 119, "Allsvenskan": 113, "Eliteserien": 103, "Championship": 40,
    "UEFA Champions League": 2, "UEFA Europa League": 3, "UEFA Conference League": 848, "UEFA Nations League": 5,
    "World Cup Qualifiers (Europe)": 32, "Africa Cup of Nations": 6, "Africa Cup of Nations Qualifiers": 36,
}
# CONFIRMED 18 Nov: pre-match odds with 1X2, double chance, over/under and BTTS exist for these. Everything else (Primeira Liga, Europa League,
# Conference League: no odds at all; Nations League, World Cup qualifiers, AFCON: not listed, so not relied on) keeps The Odds API.
ODDS_COMPETITIONS = frozenset([
    "Premier League", "Ligue 1", "Bundesliga", "Serie A", "LaLiga", "Belgian Pro League", "Eredivisie", "Romanian SuperLiga",
    "Turkish Super Lig", "Greek Super League", "Danish Superliga", "Allsvenskan", "Eliteserien", "Championship", "UEFA Champions League"])
GOAL_LINES = (0.5, 1.5, 2.5, 3.5, 4.5)       # the database (0004) accepts only these total_goals lines
# ASSUMED host of team images (documentation: https://media.api-sports.io/football/teams/{id}.png); the apif-audit prints the real one.
LOGO_HOSTS = ("media.api-sports.io",)

# fixture.status.short -> our fixture_status ('awarded' is not stored: the score is not a played 90 minutes). ASSUMED from the documentation.
STATUS = {"TBD": "scheduled", "NS": "scheduled", "1H": "live", "HT": "live", "2H": "live", "ET": "live", "BT": "live", "P": "live",
          "SUSP": "live", "INT": "live", "LIVE": "live", "FT": "finished", "AET": "finished", "PEN": "finished",
          "PST": "postponed", "CANC": "cancelled", "ABD": "abandoned", "AWD": "awarded", "WO": "awarded"}


class ApiFootballError(providers.ProviderError):
    """kind: plan, token, rate, quota, http, network, parse, other."""

    def __init__(self, kind, msg, status=None):
        super().__init__(msg, status)
        self.kind = kind


class BudgetGuard(ApiFootballError):
    """The daily request guard (or the provider's own daily quota) says: no more requests today."""

    def __init__(self, msg):
        super().__init__("quota", msg)


def classify_errors(errors):
    """The envelope's `errors` member is [] when fine, else an object or list. -> (kind or None, text)."""
    if not errors:
        return None, ""
    if isinstance(errors, dict):
        keys = [str(k).lower() for k in errors]
        text = "; ".join("%s: %s" % (k, v) for k, v in errors.items())
    elif isinstance(errors, list):
        keys, text = [], "; ".join(str(e) for e in errors)
    else:
        keys, text = [], str(errors)
    low = text.lower()
    if "requests" in keys or "request limit for the day" in low or "daily" in low and "limit" in low:
        return "quota", text
    if "ratelimit" in keys or "rate limit" in low or "too many requests" in low:
        return "rate", text
    if "plan" in keys or "free plan" in low or ("plan" in low and "access" in low):
        return "plan", text
    if "token" in keys or "application key" in low or "api key" in low:
        return "token", text
    return "other", text


def _int_header(hdr, name):
    v = hdr.get(name)
    if v is not None and str(v).strip().lstrip("-").isdigit():
        return int(str(v).strip())
    return None


class Client:
    """Counts every request, keeps the provider's daily counters (x-ratelimit-requests-limit / -remaining) and refuses to pass the guard."""

    def __init__(self, key, get=util.real_get, sleep=util.sleep, used_before=0, guard=GUARD_USED, daily_limit=DAILY_LIMIT, pace=PACE_S):
        self._key = key or ""
        self.get, self.sleep = get, sleep
        self.used_before = used_before       # requests already used today according to api_spend_log
        self.guard, self.daily_limit, self.pace = guard, daily_limit, pace
        self.requests = 0                    # sent by this client (retries included)
        self.by_purpose = {}
        self.limit = None                    # x-ratelimit-requests-limit (daily)
        self.remaining = None                # x-ratelimit-requests-remaining (daily)
        self.exhausted = False
        self.seasons = {}

    def scrub(self, text):
        t = str(text)
        if self._key:
            t = t.replace(self._key, "***")
        return util.SECRETS.redact(t)

    @property
    def used_today(self):
        est = self.used_before + self.requests
        if self.limit is not None and self.remaining is not None:
            est = max(est, self.limit - self.remaining)
        return est

    def _send(self, path, params, purpose):
        if self.exhausted or self.used_today >= self.guard:
            raise BudgetGuard("API-Football daily guard reached (%d requests used today, guard %d)" % (self.used_today, self.guard))
        url = BASE + path + ("?" + urllib.parse.urlencode(params) if params else "")
        self.requests += 1
        self.by_purpose[purpose] = self.by_purpose.get(purpose, 0) + 1
        status, hdr, body = self.get(url, {"x-apisports-key": self._key, "Accept": "application/json"})
        lim, rem = _int_header(hdr, "x-ratelimit-requests-limit"), _int_header(hdr, "x-ratelimit-requests-remaining")
        if lim is not None:
            self.limit = lim
        if rem is not None:
            self.remaining = rem
        if self.pace:
            self.sleep(self.pace)
        return status, body

    def request(self, path, params=None, purpose="other"):
        """-> the decoded envelope {response, paging, results, ...}. Raises ApiFootballError or BudgetGuard."""
        params = dict(params or {})
        tries = 0
        while True:
            tries += 1
            status, body = self._send(path, params, purpose)
            if status == 0:
                raise ApiFootballError("network", "API-Football %s: %s" % (path, self.scrub(body)))
            doc = None
            try:
                doc = json.loads(body)
            except ValueError:
                pass
            kind, msg = classify_errors(doc.get("errors") if isinstance(doc, dict) else None)
            if status == 429 and not kind:
                kind, msg = "rate", "HTTP 429"
            if kind == "quota":
                self.exhausted = True
                raise BudgetGuard("API-Football daily quota used up: %s" % self.scrub(msg)[:160])
            if kind == "rate" and tries < 2:
                self.sleep(20)               # per-minute limit: wait once and retry (the retry is counted)
                continue
            if status >= 500 and tries < 2:
                self.sleep(3)
                continue
            if kind:
                raise ApiFootballError(kind, "API-Football %s: %s" % (path, self.scrub(msg)[:200]), status)
            if status >= 400:
                raise ApiFootballError("http", "API-Football %s: HTTP %s" % (path, status), status)
            if not isinstance(doc, dict) or "response" not in doc:
                raise ApiFootballError("parse", "API-Football %s: no `response` member (HTTP %s)" % (path, status), status)
            return doc

    def pages(self, path, params=None, purpose="other", max_pages=MAX_PAGES):
        """Follows paging.current / paging.total (ASSUMED shape from the documentation: /odds is paginated). -> concatenated response list."""
        out, page = [], 1
        while True:
            doc = self.request(path, dict(params or {}, page=page), purpose)
            out.extend(doc.get("response") or [])
            paging = doc.get("paging") or {}
            total = paging.get("total")
            if not isinstance(total, int) or page >= total or page >= max_pages:
                return out
            page += 1

    def season(self, league_id):
        """Current season year of a league: /leagues?id=&current=true, cached for this client. None when the provider names none."""
        if league_id not in self.seasons:
            doc = self.request("leagues", {"id": league_id, "current": "true"}, "af-leagues")
            self.seasons[league_id] = parse_current_season(doc.get("response"))
        return self.seasons[league_id]

    def fixtures(self, league_id, season, date_from, date_to):
        return parse_fixtures(self.request("fixtures", {"league": league_id, "season": season, "from": date_from, "to": date_to},
                                           "af-fixtures")["response"])

    def fixtures_by_ids(self, ids):
        """At most 20 ids per request (documented limit of the `ids` filter)."""
        ids = list(ids)[:20]
        return parse_fixtures(self.request("fixtures", {"ids": "-".join(str(i) for i in ids)}, "af-results")["response"])

    def odds(self, league_id, season, date):
        """Pre-match odds of one league on one date (paged). -> list of parse_odds items."""
        return parse_odds(self.pages("odds", {"league": league_id, "season": season, "date": date}, "af-odds"))


# ---------------------------------------------------------------------------------------------------------- parsers
def _int(v):
    return v if isinstance(v, int) and not isinstance(v, bool) and v >= 0 else None


def parse_current_season(response):
    """/leagues?id=&current=true -> season year or None. ASSUMED: response[0].seasons[] with year and current."""
    for item in response or []:
        ys = [s.get("year") for s in (item.get("seasons") or []) if isinstance(s, dict) and s.get("current") is True
              and isinstance(s.get("year"), int)]
        if ys:
            return max(ys)
    return None


def parse_fixtures(response):
    """/fixtures response list -> normalised dicts. Field names fixture.{id,timestamp,date,status.short}, league.{id,season,round},
    teams.{home,away}.{id,name,logo}, score.fulltime.{home,away} are the documented ones (teams.*.logo is CONFIRMED live).
    The 90-minute score is score.fulltime (documented as the score after 90 minutes; `goals` includes extra time and is not used).
    A finished match is classified 'regular_time' only when the status is FT, AET or PEN and fulltime holds both numbers, and for FT
    only when goals agrees with fulltime. Anything else carries no score basis (the job then writes no result)."""
    out = []
    for it in response or []:
        fx, lg, tm = (it.get("fixture") or {}), (it.get("league") or {}), (it.get("teams") or {})
        h, a = (tm.get("home") or {}), (tm.get("away") or {})
        fid = fx.get("id")
        if not (isinstance(fid, int) and isinstance(h.get("id"), int) and isinstance(a.get("id"), int) and h.get("name") and a.get("name")):
            continue
        ts = fx.get("timestamp")
        try:
            kick = (dt.datetime.fromtimestamp(ts, dt.timezone.utc) if isinstance(ts, int) and not isinstance(ts, bool)
                    else util.parse_iso(fx["date"]))
        except (KeyError, ValueError, TypeError, OverflowError, OSError):
            continue
        short = str((fx.get("status") or {}).get("short") or "").upper()
        status = STATUS.get(short)
        if status is None:
            continue
        ft = (it.get("score") or {}).get("fulltime") or {}
        gl = it.get("goals") or {}
        hg, ag = _int(ft.get("home")), _int(ft.get("away"))
        basis = None
        if status == "finished" and short in ("FT", "AET", "PEN") and hg is not None and ag is not None:
            if short != "FT" or ((gl.get("home") is None or gl.get("home") == hg) and (gl.get("away") is None or gl.get("away") == ag)):
                basis = "regular_time"
        out.append({"af_id": fid, "kickoff": kick, "status": status, "short": short, "tbd": short == "TBD",
                    "stage": lg.get("round"), "season": str(lg["season"]) if lg.get("season") is not None else None,
                    "league_id": lg.get("id"),
                    "home": {"af_id": h["id"], "name": h["name"], "logo": h.get("logo")},
                    "away": {"af_id": a["id"], "name": a["name"], "logo": a.get("logo")},
                    "hg": hg if basis else None, "ag": ag if basis else None, "score_basis": basis})
    return out


def _odd(v):
    try:
        x = float(v)
    except (TypeError, ValueError):
        return None
    return x if math.isfinite(x) and x > 1 else None


def _key(s):
    return "".join(ch for ch in str(s).lower() if ch.isalnum())


_OU = re.compile(r"^(over|under)\s+(\d+(?:\.\d+)?)$", re.I)
_DC = {"homedraw": "1X", "1x": "1X", "homeaway": "12", "12": "12", "drawaway": "X2", "x2": "X2"}


def book_markets(book):
    """One /odds bookmaker entry -> {'name', 'h2h': (home, draw, away) | None, 'dc': {1X,12,X2} | None, 'btts': (yes, no) | None,
    'totals': {line: (over, under)}}. A market counts only when complete and every price is > 1. Bets are matched by their exact name
    (Match Winner, Double Chance, Goals Over/Under, Both Teams Score: CONFIRMED present on 18 Nov; value strings Home/Draw/Away,
    Home/Draw, Over 2.5, Yes/No are ASSUMED from the documentation). 'Goals Over/Under First Half', 'Both Teams Score - First Half' and
    every other bet name are ignored. Only the goal lines 0.5 to 4.5 are kept."""
    out = {"name": str(book.get("name") or "").strip(), "h2h": None, "dc": None, "btts": None, "totals": {}}
    for bet in book.get("bets") or []:
        k = _key(bet.get("name"))
        vals = [(str(v.get("value") or "").strip(), _odd(v.get("odd"))) for v in (bet.get("values") or []) if isinstance(v, dict)]
        if k == "matchwinner":
            by = {_key(n): o for n, o in vals}
            h, d, a = by.get("home"), by.get("draw"), by.get("away")
            if all(x is not None for x in (h, d, a)):
                out["h2h"] = (h, d, a)
        elif k == "doublechance":
            by = {_DC.get(_key(n)): o for n, o in vals if _DC.get(_key(n))}
            if len(by) == 3 and all(o is not None for o in by.values()):
                out["dc"] = by
        elif k in ("bothteamsscore", "bothteamstoscore"):
            by = {_key(n): o for n, o in vals}
            if by.get("yes") is not None and by.get("no") is not None:
                out["btts"] = (by["yes"], by["no"])
        elif k == "goalsoverunder":
            over, under = {}, {}
            for n, o in vals:
                m = _OU.match(n)
                if m and o is not None:
                    (over if m.group(1).lower() == "over" else under)[float(m.group(2))] = o
            for ln in GOAL_LINES:
                if ln in over and ln in under:
                    out["totals"].setdefault(ln, (over[ln], under[ln]))
    return out


def parse_odds(response):
    """/odds response list -> [{'af_id': fixture id, 'books': {bookmaker key (lower-case name): book_markets()}}]. A fixture that appears
    on several pages is merged (first bookmaker entry wins)."""
    by_fx = {}
    for it in response or []:
        fid = (it.get("fixture") or {}).get("id")
        if not isinstance(fid, int):
            continue
        books = by_fx.setdefault(fid, {})
        for b in it.get("bookmakers") or []:
            bm = book_markets(b)
            if bm["name"]:
                books.setdefault(bm["name"].lower(), bm)
    return [{"af_id": fid, "books": books} for fid, books in by_fx.items()]


def logo_host(url):
    try:
        return (urllib.parse.urlsplit(url).hostname or "").lower()
    except ValueError:
        return ""
