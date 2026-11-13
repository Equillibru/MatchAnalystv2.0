#!/usr/bin/env python3
"""Bet Analyst v2, phase 0: API-Football v3 data coverage check for the 22 PRD competitions.

Run (GitHub Actions, see .github/workflows/data-check.yml):
    API_FOOTBALL_KEY=... python3 tools/datacheck/check_coverage.py --limit 600 --out-dir datacheck-out

What it does, per competition:
  1. resolve the league id and current season            GET leagues?id=           (fallback: leagues?search=)
  2. list fixtures from 21 days back to 14 days ahead     GET fixtures?league=&season=&from=&to=
     (fallback when no finished match is in the window)   GET fixtures?league=&season=&last=3
     Team image fields (PRD M6) are read from this same response: no extra request.
  3. pre-match odds for the next 2 fixtures               GET odds?fixture=
  4. match statistics for the last 3 finished fixtures    GET fixtures/statistics?fixture=
  5. injuries: next fixture and last finished fixture     GET injuries?fixture=
  6. lineups for the last 2 finished fixtures             GET fixtures/lineups?fixture=
  7. international competitions only: one team record     GET teams?id=   (national flag, logo)
Once per run: GET status (plan and daily quota) and GET odds/bets (list of pre-match bet types).

Budget: 11 requests per competition (13 with both fallbacks) + 4 team records + 2 = 248 for a normal
full run and 292 at most; a hard cap
(--limit, default 600) stops the run before the cap is passed. With a small cap (free key: --limit 100)
every competition still gets steps 1-2 first (about 46 requests) and the deeper steps 3-7 are done for
as many competitions as the remaining budget allows; the rest are reported as "not reached".

The key is read only from the environment variable API_FOOTBALL_KEY. It is sent only to
v3.football.api-sports.io in the x-apisports-key header and is never printed or written to a file.

WHAT IS CONFIRMED AND WHAT IS NOT (checked 13 Nov 2026 without a key; see docs/v2/model/HANDOFF.md):
  CONFIRMED on api-football.com's official beginner's guide: base URL, x-apisports-key header, the
    x-ratelimit-requests-remaining header, the envelope, leagues filters (id/search/current/season/country/type),
    seasons[].coverage flags, fixtures filters (league+season, from/to, team+last/next, ids), teams carrying
    logos in fixtures, odds being paginated and kept 7 days, injuries filters (fixture, league+season, team).
  CONFIRMED only by the v1.3 client (ApiFootballClient.kt / Dtos.kt), i.e. used on a real key before:
    odds?fixture=, fixtures/statistics?fixture=, injuries?fixture=, fixtures/lineups?fixture=, bet names
    "Match Winner", "Double Chance", "Goals Over/Under", "Both Teams Score", statistic types "Corner Kicks",
    "Yellow Cards", "Red Cards", "Fouls", "Goalkeeper Saves", "Shots on Goal".
  UNVERIFIED (official reference page could not be fetched; taken from memory or third-party client code):
    marked "UNVERIFIED" at the place of use below. The script treats every field as optional and reports
    what it actually received, so a wrong assumption shows up as "no"/"unknown" in the report, not as a crash.
"""
import argparse
import datetime as dt
import json
import os
import sys
import time
import unicodedata
import urllib.error
import urllib.parse
import urllib.request

BASE_URL = "https://v3.football.api-sports.io/"
KEY_ENV = "API_FOOTBALL_KEY"
DEFAULT_LIMIT = 600
DAYS_BACK = 21
DAYS_AHEAD = 14
ODDS_FIXTURES = 2
STATS_FIXTURES = 3
LINEUP_FIXTURES = 2

# The 22 PRD competitions. "id" is the EXPECTED API-Football league id; the script confirms it against the
# name and country that /leagues returns and falls back to a search when they do not match.
#   src "v1.3"   = id used by the v1.3 app (Competitions.kt; NOTES_DATA says "well-known ids, not re-checked online")
#   src "memory" = UNVERIFIED id from memory; not in the v1.3 app
# "names": the returned league name must contain one of these (accents and case ignored).
COMPETITIONS = [
    {"key": "ENG1", "label": "England - Premier League", "id": 39, "src": "v1.3", "country": "England", "names": ["premier league"], "search": "premier league", "intl": False},
    {"key": "FRA1", "label": "France - Ligue 1", "id": 61, "src": "v1.3", "country": "France", "names": ["ligue 1"], "search": "ligue 1", "intl": False},
    {"key": "GER1", "label": "Germany - Bundesliga", "id": 78, "src": "v1.3", "country": "Germany", "names": ["bundesliga"], "search": "bundesliga", "intl": False},
    {"key": "ITA1", "label": "Italy - Serie A", "id": 135, "src": "v1.3", "country": "Italy", "names": ["serie a"], "search": "serie a", "intl": False},
    {"key": "ESP1", "label": "Spain - La Liga", "id": 140, "src": "v1.3", "country": "Spain", "names": ["la liga", "laliga", "primera division"], "search": "la liga", "intl": False},
    {"key": "POR1", "label": "Portugal - Primeira Liga", "id": 94, "src": "v1.3", "country": "Portugal", "names": ["primeira liga", "liga portugal"], "search": "primeira liga", "intl": False},
    {"key": "BEL1", "label": "Belgium - Pro League", "id": 144, "src": "v1.3", "country": "Belgium", "names": ["pro league", "first division a"], "search": "pro league", "intl": False},
    {"key": "NED1", "label": "Netherlands - Eredivisie", "id": 88, "src": "v1.3", "country": "Netherlands", "names": ["eredivisie"], "search": "eredivisie", "intl": False},
    {"key": "ROU1", "label": "Romania - SuperLiga", "id": 283, "src": "v1.3", "country": "Romania", "names": ["liga i", "liga 1", "superliga"], "search": "liga i", "intl": False},
    {"key": "TUR1", "label": "Turkey - Super Lig", "id": 203, "src": "v1.3", "country": "Turkey", "names": ["super lig"], "search": "super lig", "intl": False},
    {"key": "GRE1", "label": "Greece - Super League", "id": 197, "src": "v1.3", "country": "Greece", "names": ["super league"], "search": "super league", "intl": False},
    {"key": "DEN1", "label": "Denmark - Superliga", "id": 119, "src": "memory", "country": "Denmark", "names": ["superliga", "superligaen"], "search": "superliga", "intl": False},
    {"key": "SWE1", "label": "Sweden - Allsvenskan", "id": 113, "src": "memory", "country": "Sweden", "names": ["allsvenskan"], "search": "allsvenskan", "intl": False},
    {"key": "NOR1", "label": "Norway - Eliteserien", "id": 103, "src": "memory", "country": "Norway", "names": ["eliteserien"], "search": "eliteserien", "intl": False},
    {"key": "ENG2", "label": "England - Championship", "id": 40, "src": "memory", "country": "England", "names": ["championship"], "search": "championship", "intl": False},
    {"key": "UCL", "label": "UEFA Champions League", "id": 2, "src": "v1.3", "country": "World", "names": ["uefa champions league"], "search": "champions league", "intl": False},
    {"key": "UEL", "label": "UEFA Europa League", "id": 3, "src": "v1.3", "country": "World", "names": ["uefa europa league"], "search": "europa league", "intl": False},
    {"key": "UECL", "label": "UEFA Conference League", "id": 848, "src": "v1.3", "country": "World", "names": ["conference league"], "search": "conference league", "intl": False},
    {"key": "UNL", "label": "UEFA Nations League", "id": 5, "src": "v1.3", "country": "World", "names": ["uefa nations league"], "search": "nations league", "intl": True},
    # The PRD says "World Cup qualifiers" without naming a confederation; Europe is checked (open question).
    {"key": "WCQ", "label": "World Cup qualifiers (Europe)", "id": 32, "src": "memory", "country": "World", "names": ["world cup - qualification europe"], "search": "world cup - qualification", "intl": True},
    {"key": "AFCON", "label": "Africa Cup of Nations", "id": 6, "src": "memory", "country": "World", "names": ["africa cup of nations"], "exclude": ["qualification"], "search": "africa cup of nations", "intl": True},
    {"key": "AFCONQ", "label": "Africa Cup of Nations qualifiers", "id": 36, "src": "memory", "country": "World", "names": ["africa cup of nations - qualification", "africa cup of nations qualification"], "search": "africa cup of nations", "intl": True},
]

FINISHED = {"FT", "AET", "PEN"}
NOT_STARTED = {"NS", "TBD"}


class BudgetExceeded(Exception):
    """Raised before a request that would pass the request cap."""


class ApiError(Exception):
    def __init__(self, kind, message):
        super().__init__(message)
        self.kind = kind      # "plan", "token", "rate", "http", "network", "parse", "other"
        self.message = message


def norm(s):
    """lowercase, accents stripped, whitespace collapsed."""
    if s is None:
        return ""
    s = unicodedata.normalize("NFD", str(s).lower().replace("ı", "i"))
    s = "".join(ch for ch in s if unicodedata.category(ch) != "Mn")
    return " ".join(s.split())


def norm_key(s):
    """letters and digits only, lowercase (same rule as ApiFootballClient.normBetName)."""
    return "".join(ch for ch in norm(s) if ch.isalnum())


# --------------------------------------------------------------------------- HTTP client

def urllib_transport(url, headers, timeout=30):
    """Returns (status, headers dict lower-cased, body text). Raises ApiError("network") on failure."""
    req = urllib.request.Request(url, headers=headers, method="GET")
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            return r.status, {k.lower(): v for k, v in r.headers.items()}, r.read().decode("utf-8", "replace")
    except urllib.error.HTTPError as e:
        body = ""
        try:
            body = e.read().decode("utf-8", "replace")
        except Exception:
            pass
        return e.code, {k.lower(): v for k, v in (e.headers or {}).items()}, body
    except Exception as e:  # DNS, TLS, timeout
        raise ApiError("network", type(e).__name__)


class Client:
    """Counts every request sent (including retries) and refuses to pass the cap."""

    def __init__(self, key, limit, transport=urllib_transport, pause=0.25, sleep=time.sleep):
        self._key = key
        self.limit = limit
        self.used = 0
        self.by_path = {}
        self.server_remaining = None   # x-ratelimit-requests-remaining (daily), when seen
        self.server_limit = None       # x-ratelimit-requests-limit (daily), when seen
        self._transport = transport
        self._pause = pause
        self._sleep = sleep

    def scrub(self, text):
        t = str(text)
        return t.replace(self._key, "***") if self._key else t

    def _send(self, path, params):
        if self.used >= self.limit:
            raise BudgetExceeded()
        if self.server_remaining is not None and self.server_remaining <= 0:
            raise BudgetExceeded()
        url = BASE_URL + path + ("?" + urllib.parse.urlencode(params) if params else "")
        self.used += 1
        self.by_path[path] = self.by_path.get(path, 0) + 1
        status, headers, body = self._transport(url, {"x-apisports-key": self._key, "Accept": "application/json"})
        for name, attr in (("x-ratelimit-requests-remaining", "server_remaining"), ("x-ratelimit-requests-limit", "server_limit")):
            v = headers.get(name)
            if v is not None and str(v).strip().lstrip("-").isdigit():
                setattr(self, attr, int(str(v).strip()))
        if self._pause:
            self._sleep(self._pause)
        return status, body

    def get(self, path, params=None):
        """Returns the `response` member. Raises ApiError or BudgetExceeded."""
        params = params or {}
        status, body = self._send(path, params)
        if status == 429:
            # per-minute limit: wait once and retry (the retry is counted)
            self._sleep(20)
            status, body = self._send(path, params)
        if status == 429:
            raise ApiError("rate", "HTTP 429")
        if status >= 400 and not body.strip().startswith("{"):
            raise ApiError("http", "HTTP %d" % status)
        try:
            doc = json.loads(body)
        except ValueError:
            raise ApiError("parse", "response is not JSON (HTTP %d)" % status)
        kind, msg = classify_errors(doc.get("errors") if isinstance(doc, dict) else None)
        if kind:
            raise ApiError(kind, self.scrub(msg))
        if not isinstance(doc, dict) or "response" not in doc:
            raise ApiError("parse", "no `response` member (HTTP %d)" % status)
        return doc["response"]


def classify_errors(errors):
    """`errors` is [] when fine, else an object (or list) of messages. -> (kind or None, text)."""
    if not errors:
        return None, ""
    if isinstance(errors, dict):
        keys = [str(k).lower() for k in errors.keys()]
        text = "; ".join("%s: %s" % (k, v) for k, v in errors.items())
    elif isinstance(errors, list):
        keys = []
        text = "; ".join(str(e) for e in errors)
    else:
        keys = []
        text = str(errors)
    low = text.lower()
    if "plan" in keys or "free plan" in low or ("plan" in low and "access" in low):
        return "plan", text
    if "token" in keys or "application key" in low:
        return "token", text
    if "ratelimit" in keys or "rate limit" in low or "requests" in keys:
        return "rate", text
    return "other", text


# --------------------------------------------------------------------------- pure parsing

def league_matches(item, comp):
    """Does a /leagues item look like the competition we expect (name keyword + country)?"""
    league = (item or {}).get("league") or {}
    country = (item or {}).get("country") or {}
    name = norm(league.get("name"))
    if not any(norm(n) in name for n in comp["names"]):
        return False
    if any(norm(x) in name for x in comp.get("exclude", [])):
        return False
    return norm(country.get("name")) == norm(comp["country"])


def pick_season(item):
    """-> (year or None, is_current_flag, coverage dict). Prefers seasons[].current == true, else the latest year."""
    seasons = [s for s in ((item or {}).get("seasons") or []) if isinstance(s, dict) and s.get("year") is not None]
    if not seasons:
        return None, False, {}
    cur = [s for s in seasons if s.get("current") is True]
    s = max(cur or seasons, key=lambda x: x["year"])
    return s["year"], bool(cur), flatten_coverage(s.get("coverage"))


def flatten_coverage(cov):
    """seasons[].coverage -> flat dict of booleans (fixtures.* is nested in the API)."""
    out = {}
    if not isinstance(cov, dict):
        return out
    fx = cov.get("fixtures")
    if isinstance(fx, dict):
        for k in ("events", "lineups", "statistics_fixtures", "statistics_players"):
            if k in fx:
                out[k] = bool(fx[k])
    for k in ("standings", "players", "injuries", "predictions", "odds"):
        if k in cov:
            out[k] = bool(cov[k])
    return out


def split_fixtures(items, now_ts):
    """-> (upcoming sorted soonest first, finished sorted latest first). Items are /fixtures response entries."""
    up, fin = [], []
    for it in items or []:
        fx = (it or {}).get("fixture") or {}
        st = ((fx.get("status") or {}).get("short") or "").upper()
        ts = fx.get("timestamp")
        if fx.get("id") is None or not isinstance(ts, (int, float)):
            continue
        if st in FINISHED:
            fin.append(it)
        elif st in NOT_STARTED and ts > now_ts:
            up.append(it)
    up.sort(key=lambda i: i["fixture"]["timestamp"])
    fin.sort(key=lambda i: -i["fixture"]["timestamp"])
    return up, fin


def classify_image_url(url):
    """Rough class from the URL path only. The script cannot see the picture itself.
    UNVERIFIED: that API-Football serves team images under .../football/teams/<id>.png and country flags
    under .../flags/<code>.svg (from memory and third-party code)."""
    if not isinstance(url, str) or not url.lower().startswith("http"):
        return "none"
    low = url.lower()
    if "/flags/" in low:
        return "flag-path"
    if "/teams/" in low:
        return "team-image-path"
    return "other"


def team_images(items):
    """PRD M6. Reads teams.home.logo / teams.away.logo from /fixtures entries (no extra request).
    -> dict(fixtures, both, field, classes, sample)."""
    total = both = 0
    classes = {}
    sample = None
    for it in items or []:
        teams = (it or {}).get("teams") or {}
        h = (teams.get("home") or {}).get("logo")
        a = (teams.get("away") or {}).get("logo")
        total += 1
        ch, ca = classify_image_url(h), classify_image_url(a)
        if ch != "none" and ca != "none":
            both += 1
            if sample is None:
                sample = h
        for c in (ch, ca):
            classes[c] = classes.get(c, 0) + 1
    return {"fixtures": total, "both": both, "field": "fixtures: teams.home.logo / teams.away.logo",
            "classes": classes, "sample": sample}


def parse_team_record(resp):
    """/teams?id= -> dict(national, logo_class, country). UNVERIFIED shape: response[0].team.{national,logo,country}."""
    if not isinstance(resp, list) or not resp:
        return None
    team = (resp[0] or {}).get("team") or {}
    return {"national": team.get("national"), "logo_class": classify_image_url(team.get("logo")),
            "country": team.get("country"), "field": "teams: team.logo, team.national"}


def parse_odds(resp):
    """/odds?fixture= -> dict(bookmakers, markets{match_winner,double_chance,over_under,btts}, other{...}, bet_names)."""
    out = {"bookmakers": 0, "markets": {"match_winner": False, "double_chance": False, "over_under": False, "btts": False},
           "other": {"corners": False, "cards": False, "saves": False, "offsides": False}, "bet_names": []}
    names = set()
    for item in resp or []:
        for book in (item or {}).get("bookmakers") or []:
            bets = (book or {}).get("bets") or []
            if bets:
                out["bookmakers"] += 1
            for bet in bets:
                if not (bet or {}).get("values"):
                    continue
                raw = bet.get("name") or ""
                names.add(raw)
                k = norm_key(raw)
                m = out["markets"]
                if k == "matchwinner":
                    m["match_winner"] = True
                elif k == "doublechance":
                    m["double_chance"] = True
                elif k == "goalsoverunder":
                    m["over_under"] = True
                elif k in ("bothteamsscore", "bothteamstoscore"):
                    m["btts"] = True
                o = out["other"]
                if "corner" in k:
                    o["corners"] = True
                if "card" in k:
                    o["cards"] = True
                if "save" in k:
                    o["saves"] = True
                if "offside" in k:
                    o["offsides"] = True
    out["bet_names"] = sorted(names)
    return out


STAT_KEYS = {
    "saves": lambda k: k == "goalkeepersaves",
    "offsides": lambda k: k == "offsides",
    "corners": lambda k: k == "cornerkicks",
    "yellow": lambda k: k == "yellowcards",
    "red": lambda k: k == "redcards",
    "fouls": lambda k: k == "fouls",
    "throw_ins": lambda k: "throw" in k,
    "free_kicks": lambda k: "freekick" in k,
}


def parse_statistics(resp):
    """/fixtures/statistics?fixture= -> dict(teams, types[list], present{key: 'value'|'null'|'absent'}).
    'value' = the type is listed for both teams with a non-null value for at least one of them
    (a red-card count of null is how the API reports zero in known samples: UNVERIFIED)."""
    types = set()
    listed = {k: 0 for k in STAT_KEYS}
    valued = {k: 0 for k in STAT_KEYS}
    teams = 0
    for side in resp or []:
        stats = (side or {}).get("statistics") or []
        if not stats:
            continue
        teams += 1
        seen = set()
        for st in stats:
            t = (st or {}).get("type")
            if not t:
                continue
            types.add(t)
            k = norm_key(t)
            for name, test in STAT_KEYS.items():
                if test(k) and name not in seen:
                    seen.add(name)
                    listed[name] += 1
                    if st.get("value") is not None:
                        valued[name] += 1
    present = {}
    for name in STAT_KEYS:
        if teams >= 2 and listed[name] >= 2 and valued[name] >= 1:
            present[name] = "value"
        elif listed[name] >= 1:
            present[name] = "null"
        else:
            present[name] = "absent"
    return {"teams": teams, "types": sorted(types), "present": present}


def parse_lineups(resp):
    """/fixtures/lineups?fixture= -> True when both teams have 11 starters."""
    ok = 0
    for side in resp or []:
        if len((side or {}).get("startXI") or []) >= 11:
            ok += 1
    return ok >= 2


def scan_bet_types(resp):
    """/odds/bets -> names of pre-match bet types that look like the count markets we care about."""
    words = {"saves": "save", "offsides": "offside", "corners": "corner", "cards": "card",
             "throw_ins": "throw", "free_kicks": "freekick"}
    found = {k: [] for k in words}
    total = 0
    for b in resp or []:
        name = (b or {}).get("name")
        if not name:
            continue
        total += 1
        k = norm_key(name)
        for key, w in words.items():
            if w in k:
                found[key].append(name)
    return {"total": total, "matches": found}


# --------------------------------------------------------------------------- the check

def new_result(comp):
    return {"key": comp["key"], "competition": comp["label"], "international": comp["intl"],
            "expected_id": comp["id"], "expected_id_source": comp["src"],
            "league_id": None, "league_name": None, "country": None, "id_resolution": "not reached",
            "season": None, "season_is_current": None, "coverage_flags": {},
            "upcoming_fixtures": None, "finished_in_window": None, "window": None,
            "team_images": None, "team_record": None,
            "odds": None, "statistics": None, "injuries": None, "lineups": None,
            "deep_checked": "not reached", "notes": [], "errors": []}


def resolve_league(client, comp, res):
    item = None
    try:
        resp = client.get("leagues", {"id": comp["id"]})
        cand = resp[0] if isinstance(resp, list) and resp else None
        if cand and league_matches(cand, comp):
            item = cand
            res["id_resolution"] = "expected id confirmed by name and country"
        elif cand:
            got = ((cand.get("league") or {}).get("name"), (cand.get("country") or {}).get("name"))
            res["notes"].append("expected id %s is '%s' (%s): searching by name" % (comp["id"], got[0], got[1]))
    except ApiError as e:
        res["errors"].append("leagues?id: %s (%s)" % (e.kind, e.message))
        if e.kind in ("token", "rate"):
            raise
    if item is None:
        # `search` needs at least 3 characters (confirmed). Combining it with other filters is UNVERIFIED, so
        # the country and name are filtered here.
        try:
            resp = client.get("leagues", {"search": comp["search"]})
            cands = [c for c in (resp or []) if league_matches(c, comp)]
            # an exact name match first ("Bundesliga" before "2. Bundesliga")
            cands.sort(key=lambda c: 0 if norm((c.get("league") or {}).get("name")) in [norm(n) for n in comp["names"]] else 1)
            if cands:
                item = cands[0]
                res["id_resolution"] = "found by search (expected id did not match)"
                if len(cands) > 1:
                    res["notes"].append("search matched %d leagues: ids %s" % (
                        len(cands), ", ".join(str((c.get("league") or {}).get("id")) for c in cands)))
            else:
                res["id_resolution"] = "not found"
        except ApiError as e:
            res["errors"].append("leagues?search: %s (%s)" % (e.kind, e.message))
            res["id_resolution"] = "error"
            if e.kind in ("token", "rate"):
                raise
    if item is None:
        return False
    league = item.get("league") or {}
    res["league_id"] = league.get("id")
    res["league_name"] = league.get("name")
    res["country"] = (item.get("country") or {}).get("name")
    year, is_cur, cov = pick_season(item)
    res["season"], res["season_is_current"], res["coverage_flags"] = year, is_cur, cov
    if year is not None and not is_cur:
        res["notes"].append("no season flagged current; latest season %s used" % year)
    return res["league_id"] is not None and year is not None


def list_fixtures(client, res, today, now_ts):
    """Step 2. Returns (upcoming, finished)."""
    frm = (today - dt.timedelta(days=DAYS_BACK)).isoformat()
    to = (today + dt.timedelta(days=DAYS_AHEAD)).isoformat()
    res["window"] = "%s to %s" % (frm, to)
    base = {"league": res["league_id"], "season": res["season"]}
    items = []
    try:
        items = client.get("fixtures", dict(base, **{"from": frm, "to": to})) or []
    except ApiError as e:
        res["errors"].append("fixtures: %s (%s)" % (e.kind, e.message))
        if e.kind in ("token", "rate"):
            raise
        return [], []
    up, fin = split_fixtures(items, now_ts)
    res["upcoming_fixtures"] = len(up)
    res["finished_in_window"] = len(fin)
    pool = items
    if not fin:
        # UNVERIFIED: `last` combined with league+season (v1.3 only used team+last).
        try:
            more = client.get("fixtures", dict(base, last=3)) or []
            _, fin = split_fixtures(more, now_ts)
            pool = items + more
            if fin:
                res["notes"].append("no finished match in the window; statistics checked on the season's last matches")
        except ApiError as e:
            res["errors"].append("fixtures?last: %s (%s)" % (e.kind, e.message))
            if e.kind in ("token", "rate"):
                raise
    res["team_images"] = team_images(pool)
    return up, fin


def deep_check(client, comp, res, up, fin):
    """Steps 3-7. Sets res['deep_checked'] to 'yes' or 'partial' (when the budget ran out mid-way)."""
    res["deep_checked"] = "partial"

    def call(label, path, params):
        try:
            return client.get(path, params)
        except ApiError as e:
            res["errors"].append("%s: %s (%s)" % (label, e.kind, e.message))
            if e.kind in ("token", "rate"):
                raise
            return None

    # 3. odds
    odds = {"fixtures_checked": 0, "fixtures_with_odds": 0, "max_bookmakers": 0,
            "markets": {"match_winner": False, "double_chance": False, "over_under": False, "btts": False},
            "other": {"corners": False, "cards": False, "saves": False, "offsides": False}}
    for it in up[:ODDS_FIXTURES]:
        resp = call("odds", "odds", {"fixture": it["fixture"]["id"]})
        if resp is None:
            continue
        odds["fixtures_checked"] += 1
        p = parse_odds(resp)
        if p["bookmakers"] > 0:
            odds["fixtures_with_odds"] += 1
        odds["max_bookmakers"] = max(odds["max_bookmakers"], p["bookmakers"])
        for grp in ("markets", "other"):
            for k, v in p[grp].items():
                odds[grp][k] = odds[grp][k] or v
    res["odds"] = odds

    # 4. statistics
    stats = {"fixtures_checked": 0, "fixtures_with_statistics": 0, "counts": {k: 0 for k in STAT_KEYS}, "types": []}
    types = set()
    for it in fin[:STATS_FIXTURES]:
        resp = call("statistics", "fixtures/statistics", {"fixture": it["fixture"]["id"]})
        if resp is None:
            continue
        stats["fixtures_checked"] += 1
        p = parse_statistics(resp)
        if p["teams"] >= 2:
            stats["fixtures_with_statistics"] += 1
        types.update(p["types"])
        for k, v in p["present"].items():
            if v == "value":
                stats["counts"][k] += 1
    stats["types"] = sorted(types)
    res["statistics"] = stats

    # 5. injuries
    inj = {"upcoming_checked": 0, "upcoming_with_entries": 0, "finished_checked": 0, "finished_with_entries": 0}
    for group, lst in (("upcoming", up[:1]), ("finished", fin[:1])):
        for it in lst:
            resp = call("injuries", "injuries", {"fixture": it["fixture"]["id"]})
            if resp is None:
                continue
            inj[group + "_checked"] += 1
            if resp:
                inj[group + "_with_entries"] += 1
    res["injuries"] = inj

    # 6. lineups
    lu = {"fixtures_checked": 0, "fixtures_with_lineups": 0}
    for it in fin[:LINEUP_FIXTURES]:
        resp = call("lineups", "fixtures/lineups", {"fixture": it["fixture"]["id"]})
        if resp is None:
            continue
        lu["fixtures_checked"] += 1
        if parse_lineups(resp):
            lu["fixtures_with_lineups"] += 1
    res["lineups"] = lu

    # 7. internationals: is the team a national team, and what kind of image URL does the team record carry
    if comp["intl"]:
        sample = (up or fin or [None])[0]
        tid = (((sample or {}).get("teams") or {}).get("home") or {}).get("id")
        if tid is not None:
            resp = call("teams", "teams", {"id": tid})
            if resp is not None:
                res["team_record"] = parse_team_record(resp)
    res["deep_checked"] = "yes"


def run(client, today, now_ts, only=None):
    comps = [c for c in COMPETITIONS if not only or c["key"] in only]
    results = [new_result(c) for c in comps]
    meta = {"plan": None, "plan_active": None, "day_requests_before": None, "day_limit": None,
            "bet_types": None, "stopped": None, "errors": []}
    try:
        # UNVERIFIED: /status returns response{account, subscription{plan,active}, requests{current,limit_day}}.
        # Only the plan and the counters are kept; account details are discarded.
        try:
            st = client.get("status")
            if isinstance(st, dict):
                sub = st.get("subscription") or {}
                rq = st.get("requests") or {}
                meta["plan"], meta["plan_active"] = sub.get("plan"), sub.get("active")
                meta["day_requests_before"], meta["day_limit"] = rq.get("current"), rq.get("limit_day")
        except ApiError as e:
            meta["errors"].append("status: %s (%s)" % (e.kind, e.message))
            if e.kind == "token":
                raise
        try:
            meta["bet_types"] = scan_bet_types(client.get("odds/bets"))
        except ApiError as e:
            meta["errors"].append("odds/bets: %s (%s)" % (e.kind, e.message))
            if e.kind == "token":
                raise
        # Phase A: every competition gets its id, season, fixtures and team images first.
        fixtures = {}
        for comp, res in zip(comps, results):
            if resolve_league(client, comp, res):
                fixtures[comp["key"]] = list_fixtures(client, res, today, now_ts)
        # Phase B: deeper probes while the budget lasts.
        for comp, res in zip(comps, results):
            if comp["key"] in fixtures:
                up, fin = fixtures[comp["key"]]
                deep_check(client, comp, res, up, fin)
    except BudgetExceeded:
        meta["stopped"] = "request cap reached (%d used of %d)" % (client.used, client.limit)
    except ApiError as e:
        meta["stopped"] = "stopped on %s error: %s" % (e.kind, e.message)
    return {"meta": meta, "results": results}


# --------------------------------------------------------------------------- report

def yn(v):
    return "yes" if v else "no"


def frac(a, b):
    return "%d/%d" % (a, b)


def row_for(r):
    if r["league_id"] is None:
        return [r["competition"], "%s (expected %s)" % (r["id_resolution"], r["expected_id"])] + ["-"] * 16 + [notes_text(r)]
    cov = r["coverage_flags"]
    cov_txt = ", ".join(k for k in ("odds", "statistics_fixtures", "lineups", "injuries") if cov.get(k)) or "none listed"
    league = "%s / %s%s" % (r["league_id"], r["season"], "" if r["season_is_current"] else " (not current)")
    up = "-" if r["upcoming_fixtures"] is None else str(r["upcoming_fixtures"])
    ti = r["team_images"]
    if not ti or ti["fixtures"] == 0:
        img = "no fixtures to read"
    else:
        cls = ", ".join("%s x%d" % (k, v) for k, v in sorted(ti["classes"].items()))
        img = "both teams in %s fixtures; %s; field %s" % (frac(ti["both"], ti["fixtures"]), cls, ti["field"])
        if r["international"]:
            tr = r["team_record"]
            img += "; " + ("national=%s, team.logo %s" % (tr["national"], tr["logo_class"]) if tr else "team record not checked")
    if r["deep_checked"] == "not reached":
        return [r["competition"], league, cov_txt, up] + ["not reached"] * 13 + [img, notes_text(r)]
    o, s, i, l = r["odds"], r["statistics"], r["injuries"], r["lineups"]
    if o is None or o["fixtures_checked"] == 0:
        odds_cells = ["no upcoming fixture" if not r["upcoming_fixtures"] else "not checked"] + ["-"] * 4
    else:
        m = o["markets"]
        odds_cells = ["%s fixtures, up to %d bookmakers" % (frac(o["fixtures_with_odds"], o["fixtures_checked"]), o["max_bookmakers"]),
                      yn(m["match_winner"]), yn(m["double_chance"]), yn(m["over_under"]), yn(m["btts"])]
    if s is None or s["fixtures_checked"] == 0:
        stat_cells = ["not checked"] + ["-"] * 5
    else:
        n, c = s["fixtures_checked"], s["counts"]
        extra = [k for k in ("throw_ins", "free_kicks") if c[k] > 0]
        stat_cells = [frac(s["fixtures_with_statistics"], n), frac(c["saves"], n), frac(c["offsides"], n), frac(c["corners"], n),
                      "yellow %s, red %s" % (frac(c["yellow"], n), frac(c["red"], n)),
                      ", ".join("%s %s" % (k, frac(c[k], n)) for k in extra) if extra else "none"]
    inj = "not checked" if i is None else "next %s, last %s" % (
        frac(i["upcoming_with_entries"], i["upcoming_checked"]), frac(i["finished_with_entries"], i["finished_checked"]))
    lin = "not checked" if l is None or l["fixtures_checked"] == 0 else frac(l["fixtures_with_lineups"], l["fixtures_checked"])
    return [r["competition"], league, cov_txt, up] + odds_cells + stat_cells + [inj, lin, img, notes_text(r)]


def notes_text(r):
    parts = []
    if r["league_id"] is not None and r["id_resolution"] != "expected id confirmed by name and country":
        parts.append(r["id_resolution"])
    if r["deep_checked"] == "partial":
        parts.append("deep check incomplete")
    parts += r["notes"]
    parts += ["ERROR " + e for e in r["errors"]]
    return "; ".join(parts).replace("|", "/") or "-"


HEADERS = ["Competition", "League id / season", "Coverage flags (from /leagues)", "Upcoming fixtures (14 days)",
           "Pre-match odds", "Match winner", "Double chance", "Over/under", "Both teams score",
           "Statistics (fixtures)", "Goalkeeper Saves", "Offsides", "Corner Kicks", "Cards", "Throw-in / free-kick statistic",
           "Injuries (fixtures with entries)", "Lineups (finished)", "Team images (M6)", "Notes"]


def render_markdown(doc, client_used, limit, generated):
    meta = doc["meta"]
    lines = ["# API-Football coverage check", ""]
    lines.append("Generated %s. Requests sent by this run: **%d** (cap %d)." % (generated, client_used, limit))
    plan = "plan: %s%s" % (meta["plan"] or "unknown", "" if meta["plan_active"] in (None, True) else " (inactive)")
    if meta["day_limit"] is not None:
        plan += "; daily limit %s, used before this run %s" % (meta["day_limit"], meta["day_requests_before"])
    lines.append("Account " + plan + ".")
    if meta["stopped"]:
        lines.append("")
        lines.append("**Run stopped early: %s.** Rows marked \"not reached\" were not checked." % meta["stopped"])
    for e in meta["errors"]:
        lines.append("")
        lines.append("Run-level error: " + e)
    lines += ["", "| " + " | ".join(HEADERS) + " |", "|" + " --- |" * len(HEADERS)]
    for r in doc["results"]:
        lines.append("| " + " | ".join(str(c) for c in row_for(r)) + " |")
    lines += ["", "How to read it:",
              "- Fractions are \"fixtures where it was found / fixtures checked\" (odds: next 2 fixtures; statistics: last 3 finished; lineups: last 2 finished; injuries: next 1 and last 1).",
              "- A statistic counts as found when the type is listed for both teams and at least one value is not null.",
              "- Injuries \"0/1\" means the call worked and returned no entries for that fixture; it does not prove the competition has no injury feed. Compare with the coverage flags column.",
              "- Team images: the script reads the URL field only. \"team-image-path\" and \"flag-path\" describe the URL path; whether the picture is a crest or a flag must be checked by opening one sample URL (in the JSON file).",
              "- Upcoming fixtures counts the next 14 days only."]
    bt = meta["bet_types"]
    if bt:
        lines += ["", "Pre-match bet types listed by the provider (%d in total) whose name mentions a count market:" % bt["total"]]
        for k in ("saves", "offsides", "corners", "cards", "throw_ins", "free_kicks"):
            lines.append("- %s: %s" % (k, ", ".join(bt["matches"][k]) or "none"))
    total_up = sum(r["upcoming_fixtures"] or 0 for r in doc["results"])
    lines += ["", "Upcoming fixtures in the next 14 days across all rows: %d." % total_up, ""]
    return "\n".join(lines)


def main(argv=None):
    ap = argparse.ArgumentParser(description="API-Football v3 coverage check for the Bet Analyst v2 competitions.")
    ap.add_argument("--limit", type=int, default=DEFAULT_LIMIT,
                    help="hard cap on requests for this run (default 600; use 100 or less with a free key)")
    ap.add_argument("--out-dir", default="datacheck-out")
    ap.add_argument("--only", default="", help="comma-separated competition keys, e.g. ROU1,ENG1 (default: all 22)")
    ap.add_argument("--today", default="", help="YYYY-MM-DD, for tests (default: today, UTC)")
    args = ap.parse_args(argv)
    key = os.environ.get(KEY_ENV, "").strip()
    if not key:
        print("The environment variable %s is not set. Nothing was requested." % KEY_ENV, file=sys.stderr)
        return 2
    limit = max(1, min(args.limit, DEFAULT_LIMIT))
    only = {k.strip().upper() for k in args.only.split(",") if k.strip()}
    unknown = only - {c["key"] for c in COMPETITIONS}
    if unknown:
        print("Unknown competition keys: %s" % ", ".join(sorted(unknown)), file=sys.stderr)
        return 2
    now = dt.datetime.now(dt.timezone.utc)
    today = dt.date.fromisoformat(args.today) if args.today else now.date()
    client = Client(key, limit)
    doc = run(client, today, now.timestamp(), only or None)
    generated = now.strftime("%Y-%m-%d %H:%M UTC")
    doc["meta"].update({"generated": generated, "requests_used": client.used, "request_cap": limit,
                        "requests_by_endpoint": client.by_path, "server_daily_remaining": client.server_remaining,
                        "server_daily_limit": client.server_limit})
    os.makedirs(args.out_dir, exist_ok=True)
    md = render_markdown(doc, client.used, limit, generated)
    with open(os.path.join(args.out_dir, "coverage_report.md"), "w", encoding="utf-8") as f:
        f.write(md)
    with open(os.path.join(args.out_dir, "coverage_report.json"), "w", encoding="utf-8") as f:
        json.dump(doc, f, indent=1, ensure_ascii=False)
    print("Requests sent: %d (cap %d). Report: %s" % (client.used, limit, os.path.join(args.out_dir, "coverage_report.md")))
    if doc["meta"]["stopped"]:
        print("Stopped early: %s" % doc["meta"]["stopped"])
    return 1 if (doc["meta"]["stopped"] or "").startswith("stopped on token") else 0


if __name__ == "__main__":
    sys.exit(main())
