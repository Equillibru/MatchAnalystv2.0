"""Ingest and forecast jobs (SERVER_JOB_DESIGN section 1). All I/O goes through ctx.store, ctx.fd and ctx.odds."""
import urllib.parse
import datetime as dt
import os
import sys
import traceback

from . import forecast as fc
from . import crests, governor, identity, markets, oddsnames, providers, seed, util

sys.path.insert(0, os.path.join(seed.ROOT, "tools", "ml", "src"))
from normalize import normalize, token_similarity  # noqa: E402

HOUR = dt.timedelta(hours=1)
DAY = dt.timedelta(days=1)
FRESH_MATCH_SIM = 0.6


class Ctx:
    def __init__(self, store, now, fd=None, odds=None, engine=None, aliases=None, log=util.log, full=False, apif=None, primary="legacy"):
        self.store, self.now, self.fd, self.odds = store, now, fd, odds
        self.engine, self.aliases, self.log, self.full = engine, aliases, log, full
        self.apif = apif                 # apifootball.Client or None (no key)
        self.primary = primary           # "legacy" (default) or "api_football": which source leads (PRIMARY_SOURCE)
        self.attach_only = set()         # competition ids whose fixtures API-Football owns: Odds API events attach to them, never create
        self.manual = []                 # MANUAL lines: identity cases the job did not decide (ambiguous or conflicting)
        self.stats = {}
        self.miss = {}           # Odds API sport key -> [(home, away, kickoff)] of events no fixture matched (football-data.org leagues)

    def count(self, k, n=1):
        self.stats[k] = self.stats.get(k, 0) + n


# --------------------------------------------------------------------------------------------- teams / fixtures
CREST_HOSTS = ("crests.football-data.org", "upload.wikimedia.org", "media.api-sports.io")   # exact hosts; football-data.org serves its own crests and some from Wikimedia (QA M-3); API-Football serves team images from media.api-sports.io (ASSUMED host, the apif-audit prints the real one)


def safe_crest(url, log=None):
    """A crest URL is stored only when it is https, has an allowed host (exact match, no userinfo, default port), is short, and has no
    whitespace or control characters. Anything else is rejected and logged (the host only, never the whole URL). -> url or None."""
    if not url:
        return None
    reason = None
    try:
        u = urllib.parse.urlsplit(url) if isinstance(url, str) else None
        if u is None or len(url) > 300 or any(ord(ch) <= 32 or ord(ch) == 127 for ch in url):
            reason = "malformed"
        elif u.scheme != "https":
            reason = "scheme %s" % (u.scheme or "none")
        elif u.username is not None or u.password is not None or u.port not in (None, 443):
            reason = "userinfo or port"
        elif (u.hostname or "") not in CREST_HOSTS:
            reason = "host %s not allowed" % (u.hostname or "none")
        elif len(u.path) < 2:
            reason = "no path"
    except ValueError:
        reason = "malformed"
    if reason:
        if log:
            log("crest rejected (%s)" % reason)
        return None
    return url


class Teams:
    """Team rows. Identity rules (docs/v2/model/TEAM_IDENTITY.md): football_data_id is the key; a name match is only a
    fallback, only between teams of the same kind (national or club), never onto a row that already has another
    football_data_id or another odds_api_name, and never by prefix similarity ('Romania' is not 'Roma')."""

    def __init__(self, store, log=lambda x: None):
        self.store, self.log = store, log
        self.rows = store.select("teams", {"select": "id,name,football_data_id,api_football_id,odds_api_name,image_url,is_national"})
        self.unsafe = 0

    def find(self, name, fd_id=None, odds_name=None, national=False):
        if fd_id is not None:
            for r in self.rows:
                if r.get("football_data_id") == fd_id:
                    return r
        label = odds_name or name
        pool = [r for r in self.rows if bool(r.get("is_national")) == bool(national)
                and (fd_id is None or r.get("football_data_id") in (None, fd_id))
                and (not odds_name or r.get("odds_api_name") in (None, odds_name))]
        if odds_name:
            for r in pool:
                if r.get("odds_api_name") == odds_name:
                    return r
        for r in pool:
            if identity.same_name(r["name"], label, fuzzy=False):
                return r
        best, bs, second = None, 0.0, 0.0
        for r in pool:
            if not identity.same_name(r["name"], label):
                continue
            s_ = token_similarity(normalize(r["name"]), normalize(label))
            if s_ > bs:
                best, second, bs = r, bs, s_
            elif s_ > second:
                second = s_
        if best is not None and bs > second:
            return best
        for r in self.rows:        # a different-kind or other-id look-alike is reported, never used
            if bool(r.get("is_national")) != bool(national) and identity.near_names(r["name"], label):
                self.unsafe += 1
                self.log("team '%s' (%s) not matched to look-alike '%s' (%s)" % (label, identity.kind(national), r["name"], identity.kind(r.get("is_national"))))
                break
        return None

    def get_or_create(self, name, fd_id=None, crest=None, odds_name=None, national=False, country=None):
        r = self.find(name, fd_id, odds_name, national)
        if r is None:
            row = {"name": name, "football_data_id": fd_id, "odds_api_name": odds_name, "image_url": safe_crest(crest, self.log),
                   "is_national": bool(national), "country": country}
            if odds_name and any(x.get("odds_api_name") == odds_name for x in self.rows):
                row["odds_api_name"] = None          # never share an Odds API name between two rows
            r = self.store.insert("teams", {k: v for k, v in row.items() if v is not None})[0]
            r.setdefault("is_national", bool(national))
            self.rows.append(r)
            return r
        patch = {}
        if fd_id is not None and r.get("football_data_id") is None:
            patch["football_data_id"] = fd_id
        if odds_name and r.get("odds_api_name") is None and not any(x.get("odds_api_name") == odds_name for x in self.rows):
            patch["odds_api_name"] = odds_name
        good = safe_crest(crest, self.log)
        if good and (not r.get("image_url") or safe_crest(r.get("image_url")) is None):
            patch["image_url"] = good
        if patch:
            self.store.update("teams", {"id": "eq.%s" % r["id"]}, patch)
            r.update(patch)
        return r


    def fill_crest(self, fd_id, crest):
        """Existing team, crest from a football-data.org payload: fill an empty or unsafe image_url. No insert, no name matching.
        (Before this, a crest was read only when a fixture was created, so a team that already had fixtures never got one.)"""
        good = safe_crest(crest, self.log)
        if not good or fd_id is None:
            return False
        r = next((x for x in self.rows if x.get("football_data_id") == fd_id), None)
        if r is None or (r.get("image_url") and safe_crest(r.get("image_url")) is not None):
            return False
        self.store.update("teams", {"id": "eq.%s" % r["id"]}, {"image_url": good})
        r["image_url"] = good
        return True


def settle(ctx, fixture_id):
    try:
        ctx.store.rpc("settle_fixture", {"p_fixture_id": fixture_id})
        ctx.count("settled_calls")
    except Exception as e:
        ctx.log("settle_fixture %s failed: %s" % (fixture_id, e))
        ctx.count("settle_errors")


def run_settle(ctx):
    """After results are written: settle every pending bet whose legs can be decided (settle_bets) and close every tournament
    that has ended (close_due_tournaments). Both are idempotent service-role RPCs with no arguments. One failing does not stop the
    other. Logged in job_runs as job 'settle'. -> True when both calls worked."""
    run = ctx.store.insert("job_runs", {"job": "settle", "started_at": util.iso(ctx.now())})[0]
    detail, ok = {}, True
    for fn, key in (("settle_bets", "settle_bets"), ("close_due_tournaments", "tournaments_closed")):
        try:
            detail[key] = ctx.store.rpc(fn, {})
            ctx.log("%s: %s" % (fn, detail[key]))
        except Exception as e:
            ok = False
            detail[key + "_error"] = util.SECRETS.redact("%s: %s" % (type(e).__name__, e))
            ctx.log("%s failed: %s" % (fn, detail[key + "_error"]))
    ctx.store.update("job_runs", {"id": "eq.%s" % run["id"]}, {"finished_at": util.iso(ctx.now()), "ok": ok, "detail": detail})
    return ok


def score_state(m):
    """'final' (a 90-minute score we can classify), 'unclassified' (finished but not provably 90 minutes, or awarded), 'open'."""
    if m["status"] == "awarded":
        return "unclassified"
    if m["status"] == "finished":
        return "final" if (m["hg"] is not None and m["ag"] is not None and m["score_basis"] == "regular_time") else "unclassified"
    return "open"


def upsert_fd(ctx, comp, matches, teams):
    """Upsert football-data.org matches. A finished match is written as finished only with a score classified as the
    90-minute score (regularTime, or fullTime of a REGULAR-duration match); anything else is left untouched and counted."""
    fixtures = [f for f in ctx.store.select(
        "fixtures", {"competition_id": "eq.%s" % comp["id"],
                     "select": "id,football_data_id,kickoff_at,status,home_goals,away_goals,home_team_id,away_team_id"})]
    orphans = [f for f in fixtures if f.get("football_data_id") is None]          # fixtures made by another source (API-Football, Odds API)
    fixtures = {f["football_data_id"]: f for f in fixtures if f.get("football_data_id")}
    new_rows = []
    now = util.iso(ctx.now())
    for m in matches:
        for side in ("home", "away"):
            if teams.fill_crest(m[side]["fd_id"], m[side]["crest"]):
                ctx.count("crests_filled")
        cur = fixtures.get(m["fd_id"])
        state = score_state(m)
        if state == "unclassified":
            ctx.count("scores_unclassified")
            ctx.log("%s match %s: finished but no 90-minute score can be classified, not written" % (comp["name"], m["fd_id"]))
            continue
        row = {"kickoff_at": util.iso(m["kickoff"]), "status": m["status"], "stage": m["stage"], "season": m["season"]}
        if state == "final":
            row.update({"home_goals": m["hg"], "away_goals": m["ag"], "result_source": "football_data",
                        "score_basis": "regular_time", "finished_at": now, "result_fetched_at": now})
        h = a = None
        if cur is None:
            h = teams.get_or_create(m["home"]["name"], m["home"]["fd_id"], m["home"]["crest"], national=seed.comp_is_national(comp))
            a = teams.get_or_create(m["away"]["name"], m["away"]["fd_id"], m["away"]["crest"], national=seed.comp_is_national(comp))
            if h["id"] == a["id"]:
                continue
            # a fixture another source already made for the same two teams within 2 h gets this football-data.org id instead of a twin row
            twin = next((f for f in orphans if f["home_team_id"] == h["id"] and f["away_team_id"] == a["id"]
                         and abs(util.parse_iso(f["kickoff_at"]) - m["kickoff"]) <= 2 * HOUR), None)
            if twin is not None:
                ctx.store.update("fixtures", {"id": "eq.%s" % twin["id"]}, {"football_data_id": m["fd_id"]})
                twin["football_data_id"] = m["fd_id"]
                orphans.remove(twin)
                fixtures[m["fd_id"]] = cur = twin
                ctx.count("fixtures_attached_fd")
        if cur is None:
            full = {"home_goals": None, "away_goals": None, "result_source": None, "score_basis": None,
                    "finished_at": None, "result_fetched_at": None}
            full.update(row)
            new_rows.append(dict(full, football_data_id=m["fd_id"], competition_id=comp["id"], home_team_id=h["id"], away_team_id=a["id"]))
        else:
            changed = {k: v for k, v in row.items() if k in ("kickoff_at", "status", "stage", "season") and cur.get(k) != v}
            newly = state == "final" and cur.get("status") != "finished"
            if newly:
                changed.update({k: v for k, v in row.items() if k not in changed})
            if changed:
                ctx.store.update("fixtures", {"id": "eq.%s" % cur["id"]}, changed)
                ctx.count("fixtures_updated")
            if newly:
                ctx.count("results_written")
                settle(ctx, cur["id"])
    if new_rows:
        # a fixture that did not exist before cannot carry a bet, so a new finished fixture needs no settlement call
        for i in range(0, len(new_rows), 100):
            ctx.store.insert("fixtures", new_rows[i:i + 100])
        ctx.count("fixtures_new", len(new_rows))
        ctx.count("results_written", sum(1 for r in new_rows if r["status"] == "finished"))


def event_fixture(ctx, comp, ev, teams, fixtures, pool):
    """Find or create the fixture for an Odds API event. FD competitions only attach (never create)."""
    if ev["id"] in fixtures:
        return fixtures[ev["id"]]
    cands = [f for f in pool if f.get("odds_api_id") is None and f["competition_id"] == comp["id"]
             and abs(util.parse_iso(f["kickoff_at"]) - ev["kickoff"]) <= 2 * HOUR]
    best, bs = None, 0.0
    for f in cands:
        if not (oddsnames.same(ev["home"], f["_home"]) and oddsnames.same(ev["away"], f["_away"])):
            continue
        s = 1.0 if (oddsnames.alias_match(ev["home"], f["_home"]) or oddsnames.alias_match(ev["away"], f["_away"])) else min(
            token_similarity(normalize(ev["home"]), normalize(f["_home"])), token_similarity(normalize(ev["away"]), normalize(f["_away"])))
        if s > bs:
            best, bs = f, s
    if best is not None:
        ctx.store.update("fixtures", {"id": "eq.%s" % best["id"]}, {"odds_api_id": ev["id"]})
        best["odds_api_id"] = ev["id"]
        for tid, nm in ((best["home_team_id"], ev["home"]), (best["away_team_id"], ev["away"])):
            row = next((r for r in teams.rows if r["id"] == tid), None)
            if row is not None and not row.get("odds_api_name") and not any(r.get("odds_api_name") == nm for r in teams.rows):
                ctx.store.update("teams", {"id": "eq.%s" % tid}, {"odds_api_name": nm})
                row["odds_api_name"] = nm
        fixtures[ev["id"]] = best
        ctx.count("events_attached")
        return best
    if comp.get("football_data_code") or comp["id"] in ctx.attach_only:
        ctx.count("events_unmatched")
        ctx.miss.setdefault(comp.get("odds_api_sport_key"), []).append((ev["home"], ev["away"], util.iso(ev["kickoff"])))
        return None
    h = teams.get_or_create(ev["home"], odds_name=ev["home"], national=seed.comp_is_national(comp))
    a = teams.get_or_create(ev["away"], odds_name=ev["away"], national=seed.comp_is_national(comp))
    if h["id"] == a["id"] or bool(h.get("is_national")) != seed.comp_is_national(comp) or bool(a.get("is_national")) != seed.comp_is_national(comp):
        ctx.count("events_unsafe_teams")
        return None
    f = ctx.store.insert("fixtures", {"odds_api_id": ev["id"], "competition_id": comp["id"], "home_team_id": h["id"],
                                      "away_team_id": a["id"], "kickoff_at": util.iso(ev["kickoff"])})[0]
    f["_home"], f["_away"] = h["name"], a["name"]
    fixtures[ev["id"]] = f
    pool.append(f)
    ctx.count("fixtures_new")
    return f


def load_fixtures(ctx, since, until=None):
    """Fixtures with team names attached, keyed by odds_api_id when set (plus a list for the rest)."""
    tinfo = {t["id"]: t for t in ctx.store.select("teams", {"select": "id,name,is_national"})}
    teams = {i: t["name"] for i, t in tinfo.items()}
    params = {"kickoff_at": "gte." + util.iso(since), "select": "*"}
    rows = ctx.store.select("fixtures", params)
    if until is not None:
        rows = [r for r in rows if util.parse_iso(r["kickoff_at"]) <= until]
    for r in rows:
        r["_home"], r["_away"] = teams.get(r["home_team_id"]), teams.get(r["away_team_id"])
        r["_hnat"] = bool((tinfo.get(r["home_team_id"]) or {}).get("is_national"))
        r["_anat"] = bool((tinfo.get(r["away_team_id"]) or {}).get("is_national"))
    return rows


# --------------------------------------------------------------------------------------------- ingest
def month_state(ctx):
    now = ctx.now()
    start = now.replace(day=1, hour=0, minute=0, second=0, microsecond=0)
    rows = ctx.store.select("api_spend_log", {"provider": "eq.the_odds_api", "created_at": "gte." + util.iso(start),
                                              "select": "purpose,credits,credits_remaining,created_at", "order": "created_at.desc"})
    used = sum(r.get("credits") or 0 for r in rows)
    rem = next((r["credits_remaining"] for r in rows if r.get("credits_remaining") is not None), None)
    remaining = rem if rem is not None else providers.MONTHLY_CREDITS - used
    today = util.iso(now.replace(hour=0, minute=0, second=0, microsecond=0))
    spent_today = sum(r.get("credits") or 0 for r in rows if r["created_at"] >= today)
    last = {}
    for r in rows:
        k, _, sport = r["purpose"].partition(":")
        if (k, sport) not in last:
            last[(k, sport)] = util.parse_iso(r["created_at"])
    nxt = (start + dt.timedelta(days=32)).replace(day=1)
    return remaining, spent_today, last, max(1, (nxt - now).days)


def log_spend(ctx, provider, purpose, credits=None, remaining=None):
    ctx.store.insert("api_spend_log", {"provider": provider, "purpose": purpose, "requests": 1,
                                       "credits": credits, "credits_remaining": remaining})


def ingest_fd(ctx, comps, teams):
    if ctx.fd is None:
        ctx.log("football-data.org: no key, skipped")
        return
    now = ctx.now()
    unfinished = {f["competition_id"] for f in load_fixtures(ctx, now - 3 * DAY, now)
                  if f["status"] in ("scheduled", "live") and f.get("football_data_id")}
    for c in comps:
        code = c.get("football_data_code")
        if not code or not (ctx.full or c["id"] in unfinished):
            continue
        try:
            ms = ctx.fd.matches(code, (now - 3 * DAY).strftime("%Y-%m-%d"), (now + 14 * DAY).strftime("%Y-%m-%d"))
            log_spend(ctx, "football_data", "fd:" + code)
            upsert_fd(ctx, c, ms, teams)
            ctx.count("fd_calls")
        except Exception as e:
            ctx.log("football-data %s failed: %s" % (code, e))
            ctx.count("fd_errors")


def write_market(ctx, fx, ev):
    return write_market_built(ctx, fx, markets.build_market(ev))


def write_market_built(ctx, fx, mk):
    """Store a built market (markets.build_market or build_market_books): one odds row, bookmaker 'market', moved on only when prices change."""
    if mk is None:
        return None
    now = util.iso(ctx.now())
    cur = ctx.store.select("odds_snapshots", {"fixture_id": "eq.%s" % fx["id"], "bookmaker": "eq.market",
                                               "order": "last_seen_at.desc", "limit": "1"})
    if cur and cur[0]["prices_hash"] == mk["hash"]:
        ctx.store.update("odds_snapshots", {"id": "eq.%s" % cur[0]["id"]}, {"last_seen_at": now})
        return cur[0]["id"]
    snap = ctx.store.insert("odds_snapshots", {"fixture_id": fx["id"], "source": "derived", "bookmaker": "market",
                                                "prices": mk["prices"], "prices_hash": mk["hash"], "basis": mk["basis"],
                                                "fetched_at": now, "last_seen_at": now})[0]
    ctx.count("snapshots_new")
    rounded = markets.round_probs(mk["probs"])
    if not ("match_result" in rounded or "total_goals" in rounded):
        return snap["id"]          # the database stores a market forecast only with a 1X2 or a goal line
    try:
        ctx.store.insert("forecasts", {"fixture_id": fx["id"], "kind": "market", "model_version": "market-1",
                                       "market_probabilities": rounded, "basis": None, "odds_snapshot_id": snap["id"]},
                         on_conflict="fixture_id,kind,odds_snapshot_id,model_version,params_version", ignore_duplicates=True)
    except Exception as e:
        ctx.log("market forecast for fixture %s not stored: %s" % (fx["id"], e))
    return snap["id"]


def log_unmatched(ctx, sport_comp, fixtures, listed, now, cap=15):
    """Per sport: events no fixture matched, and scheduled fixtures (next 7 days) with no event id, so a name mismatch can be read from the log."""
    for sport, n in sorted(listed.items()):
        c = sport_comp[sport]
        fx = [f for f in fixtures if f["competition_id"] == c["id"] and f["status"] == "scheduled" and not f.get("odds_api_id")
              and now <= util.parse_iso(f["kickoff_at"]) <= now + 7 * DAY]
        miss = ctx.miss.get(sport, [])
        ctx.log("events %s: %d listed, %d unmatched; %d fixtures in the next 7 days without an event id" % (sport, n, len(miss), len(fx)))
        for h, a, k in miss[:cap]:
            ctx.log("   unmatched event: %s v %s @ %s" % (h, a, k))
        for f in sorted(fx, key=lambda r: r["kickoff_at"])[:cap]:
            ctx.log("   fixture without event: %s v %s @ %s" % (f["_home"], f["_away"], f["kickoff_at"]))


FILL_HORIZON_H = 72
FILL_MIN_GAP_H = 20      # one fill call per sport per day at most: events whose bookmakers are too few for a market row must not be re-bought


def fill_candidates(ctx, comps, fixtures, now, last_odds, already):
    """Odds calls for a sport with a scheduled fixture that has an Odds API event id, kicks off within 72 h and has no market row.
    -> candidates for governor.plan, nearest kickoff first (plan orders by nearest_ts)."""
    sport_of = {c["id"]: c["odds_api_sport_key"] for c in comps if c.get("odds_api_sport_key")}
    near = [f for f in fixtures if f["status"] == "scheduled" and f.get("odds_api_id") and f["competition_id"] in sport_of
            and now <= util.parse_iso(f["kickoff_at"]) <= now + FILL_HORIZON_H * HOUR]
    if not near:
        return []
    have = set()
    ids = [f["id"] for f in near]
    for i in range(0, len(ids), 50):
        for r in ctx.store.select("odds_snapshots", {"bookmaker": "eq.market", "select": "fixture_id",
                                                      "fixture_id": "in.(%s)" % ",".join(str(x) for x in ids[i:i + 50])}):
            have.add(r["fixture_id"])
    first = {}
    for f in near:
        if f["id"] in have:
            continue
        sp = sport_of[f["competition_id"]]
        k = util.parse_iso(f["kickoff_at"])
        if sp not in first or k < first[sp]:
            first[sp] = k
    out = []
    for sp, k in first.items():
        lc = last_odds.get(sp)
        if sp in already or (lc is not None and (now - lc) < FILL_MIN_GAP_H * HOUR):
            continue
        out.append({"sport": sp, "kind": "fill", "anchor": None, "urgent": False, "nearest_ts": k.timestamp()})
    return out


def ingest_odds(ctx, comps, teams):
    if ctx.odds is None:
        ctx.log("The Odds API: no key, skipped")
        return
    now = ctx.now()
    sport_comp = {c["odds_api_sport_key"]: c for c in comps if c.get("odds_api_sport_key")}
    fixtures = load_fixtures(ctx, now - 4 * DAY)
    by_odds = {f["odds_api_id"]: f for f in fixtures if f.get("odds_api_id")}
    # Free (no credits: PILOT_DATA_PLAN section 0, providers.OddsApi.events logs no spend): on a full run list the events of every sport key that
    # can matter. Odds-only competitions: always (the events create their fixtures). football-data.org competitions: when a scheduled fixture
    # kicks off within 7 days; events are then attached to those fixtures by name (with aliases) and kickoff, which is what gives a fixture its
    # odds_api_id. Before this, attach happened only inside a paid odds call, and a call was only ever planned for a sport that already
    # had a cluster within 48 h (and the old loop skipped every football-data.org sport).
    if ctx.full:
        soon = {f["competition_id"] for f in fixtures if f["status"] == "scheduled" and now <= util.parse_iso(f["kickoff_at"]) <= now + 7 * DAY}
        ctx.miss = {}
        listed = {}
        for sport, c in sport_comp.items():
            if c.get("football_data_code") and c["id"] not in soon:
                continue
            try:
                evs = ctx.odds.events(sport)
                listed[sport] = len(evs)
                for ev in evs:
                    event_fixture(ctx, c, ev, teams, by_odds, fixtures)
                ctx.count("events_listed", len(evs))
            except Exception as e:
                ctx.log("events %s failed: %s" % (sport, e))
                ctx.count("events_errors")
        log_unmatched(ctx, sport_comp, fixtures, listed, now)
        fixtures = load_fixtures(ctx, now - 4 * DAY)
        by_odds = {f["odds_api_id"]: f for f in fixtures if f.get("odds_api_id")}
    remaining, spent_today, last, days_left = month_state(ctx)
    upcoming = {}
    for f in fixtures:
        c = next((x for x in comps if x["id"] == f["competition_id"]), None)
        if c and c.get("odds_api_sport_key") and f["status"] in ("scheduled", "live", "finished"):
            upcoming.setdefault(c["odds_api_sport_key"], []).append(util.parse_iso(f["kickoff_at"]))
    last_odds = {s: t for (k, s), t in last.items() if k == "odds"}
    cand_odds = governor.odds_due(now, upcoming, last_odds)
    cand_odds += fill_candidates(ctx, comps, fixtures, now, last_odds, {c["sport"] for c in cand_odds})
    cand_scores = []
    for sport, c in sport_comp.items():
        if c.get("football_data_code"):
            continue
        unf = [util.parse_iso(f["kickoff_at"]) for f in fixtures if f["competition_id"] == c["id"]
               and f["status"] in ("scheduled", "live") and util.parse_iso(f["kickoff_at"]) < now]
        due, urgent = governor.scores_due(now, sport, unf, last.get(("scores", sport)))
        if due:
            cand_scores.append({"sport": sport, "urgent": urgent, "kind": "scores"})
    chosen = governor.plan(now, remaining, days_left, spent_today, cand_odds, cand_scores)
    ctx.log("odds plan: %d calls chosen of %d odds + %d scores candidates; credits left %s" % (
        len(chosen), len(cand_odds), len(cand_scores), remaining))
    for call in chosen:
        sport, c = call["sport"], sport_comp[call["sport"]]
        try:
            if call["type"] == "odds":
                evs = ctx.odds.odds(sport)
                log_spend(ctx, "the_odds_api", "odds:" + sport, ctx.odds.last_cost, ctx.odds.remaining)
                for ev in evs:
                    fx = event_fixture(ctx, c, ev, teams, by_odds, fixtures)
                    if fx is not None and fx["status"] == "scheduled":
                        write_market(ctx, fx, ev)
                ctx.count("odds_calls")
            else:
                sc = ctx.odds.scores(sport)
                log_spend(ctx, "the_odds_api", "scores:" + sport, ctx.odds.last_cost, ctx.odds.remaining)
                for oid, r in sc.items():
                    fx = by_odds.get(oid)
                    if fx and r["completed"] and r["hg"] is not None and fx["status"] != "finished":
                        ctx.store.update("fixtures", {"id": "eq.%s" % fx["id"]}, {
                            "status": "finished", "home_goals": r["hg"], "away_goals": r["ag"],
                            "result_source": "the_odds_api", "score_basis": "unverified",
                            "finished_at": util.iso(now), "result_fetched_at": util.iso(now)})
                        fx["status"] = "finished"
                        settle(ctx, fx["id"])
                ctx.count("scores_calls")
        except Exception as e:
            ctx.log("%s %s failed: %s" % (call["type"], sport, e))
            ctx.count("odds_errors")
            if "out of usage credits" in str(e):
                break


def attach_closing(ctx, since=None):
    """For fixtures that kicked off since `since` (default: the last 3 days): mark the last stored market snapshot as
    closing and copy it onto the model and blend forecast rows in force (once). A fixture with no market row is skipped."""
    now = ctx.now()
    since = since or (now - 3 * DAY)
    for f in ctx.store.select("fixtures", {"kickoff_at": "gte." + util.iso(since), "select": "id,kickoff_at,status"}):
        if util.parse_iso(f["kickoff_at"]) > now:
            continue
        snaps = ctx.store.select("odds_snapshots", {"fixture_id": "eq.%s" % f["id"], "bookmaker": "eq.market",
                                                     "order": "last_seen_at.desc", "limit": "1"})
        if not snaps:
            ctx.count("closing_no_odds")
            continue
        s = snaps[0]
        if not s.get("is_closing"):
            ctx.store.update("odds_snapshots", {"id": "eq.%s" % s["id"]}, {"is_closing": True})
            ctx.count("closing_marked")
        for kind in ("model", "blend"):
            rows = ctx.store.select("forecasts", {"fixture_id": "eq.%s" % f["id"], "kind": "eq." + kind,
                                                   "closing_recorded_at": "is.null", "order": "created_at.desc", "limit": "1",
                                                   "select": "id"})
            if rows:
                ctx.store.update("forecasts", {"id": "eq.%s" % rows[0]["id"]}, {
                    "closing_odds": s["prices"], "closing_odds_snapshot_id": s["id"], "closing_recorded_at": util.iso(now)})
                ctx.count("closing_attached")


def backfill_fd(ctx, comps, teams, date_from, date_to, chunk_days=None):
    """One football-data.org call per competition for the whole range; if the provider rejects the range (HTTP 400)
    the range is split into windows of 10 days. Calls are paced by the client (7 s)."""
    if ctx.fd is None:
        ctx.log("football-data.org: no key, backfill skipped")
        return
    d0, d1 = dt.date.fromisoformat(date_from), dt.date.fromisoformat(date_to)
    for c in comps:
        code = c.get("football_data_code")
        if not code:
            continue
        windows = [(d0, d1)]
        if chunk_days:
            windows = [(d0 + dt.timedelta(days=i), min(d1, d0 + dt.timedelta(days=i + chunk_days - 1)))
                       for i in range(0, (d1 - d0).days + 1, chunk_days)]
        i = 0
        while i < len(windows):
            a, b = windows[i]
            try:
                ms = ctx.fd.matches(code, a.isoformat(), b.isoformat())
            except providers.ProviderError as e:
                if getattr(e, "status", None) == 400 and not chunk_days:
                    ctx.log("football-data %s: range rejected (HTTP 400); retrying in 10-day windows" % code)
                    chunk_days = 10
                    windows = [(d0 + dt.timedelta(days=k), min(d1, d0 + dt.timedelta(days=k + 9)))
                               for k in range(0, (d1 - d0).days + 1, 10)]
                    i = 0
                    continue
                ctx.log("football-data %s %s..%s failed: %s" % (code, a, b, e))
                ctx.count("fd_errors")
                i += 1
                continue
            log_spend(ctx, "football_data", "fd-backfill:" + code)
            ctx.count("fd_calls")
            upsert_fd(ctx, c, ms, teams)
            i += 1


def run_backfill(ctx, date_from, date_to):
    run = ctx.store.insert("job_runs", {"job": "backfill", "started_at": util.iso(ctx.now())})[0]
    ok, err = True, None
    try:
        seed.seed(ctx.store, ctx.log)
        comps = ctx.store.select("competitions", {"is_active": "eq.true"})
        backfill_fd(ctx, comps, Teams(ctx.store, ctx.log), date_from, date_to)
        attach_closing(ctx, util.parse_iso(date_from + "T00:00:00Z"))
    except Exception as e:
        ok, err = False, util.SECRETS.redact("%s: %s" % (type(e).__name__, e))
        ctx.log(traceback.format_exc(limit=3))
    ctx.store.update("job_runs", {"id": "eq.%s" % run["id"]}, {
        "finished_at": util.iso(ctx.now()), "ok": ok, "detail": dict(ctx.stats, error=err, date_from=date_from, date_to=date_to)})
    ctx.log("backfill %s: %s" % ("ok" if ok else "FAILED", ctx.stats))
    return ok


def primary_active(ctx):
    """PRIMARY_SOURCE=api_football and a working client. Anything else is the legacy path (football-data.org + The Odds API), the default."""
    if ctx.primary != "api_football":
        return False
    if ctx.apif is None:
        ctx.log("PRIMARY_SOURCE=api_football but API_FOOTBALL_KEY is not set: using the legacy path")
        return False
    return True


def run_results(ctx):
    """Hourly: football-data.org results for competitions with an unfinished match past kickoff, then closing odds.
    Makes no call at all (and no odds or forecast work) when nothing is due."""
    run = ctx.store.insert("job_runs", {"job": "results", "started_at": util.iso(ctx.now())})[0]
    ok, err = True, None
    try:
        comps = ctx.store.select("competitions", {"is_active": "eq.true"})
        if primary_active(ctx):
            from . import apifjobs
            need_fd = apifjobs.primary_results(ctx, comps)
            ingest_fd(ctx, [c for c in comps if c["id"] in need_fd or not apifjobs.league_of(c)], Teams(ctx.store, ctx.log))
        else:
            ingest_fd(ctx, comps, Teams(ctx.store, ctx.log))
        attach_closing(ctx)
    except Exception as e:
        ok, err = False, util.SECRETS.redact("%s: %s" % (type(e).__name__, e))
        ctx.log(traceback.format_exc(limit=3))
    ctx.store.update("job_runs", {"id": "eq.%s" % run["id"]}, {
        "finished_at": util.iso(ctx.now()), "ok": ok, "detail": dict(ctx.stats, error=err)})
    ctx.log("results %s: %s" % ("ok" if ok else "FAILED", ctx.stats))
    return run_settle(ctx) and ok


def run_ingest(ctx):
    run = ctx.store.insert("job_runs", {"job": "ingest", "started_at": util.iso(ctx.now())})[0]
    ok, err = True, None
    try:
        seed.seed(ctx.store, ctx.log)
        comps = ctx.store.select("competitions", {"is_active": "eq.true"})
        teams = Teams(ctx.store, ctx.log)
        if primary_active(ctx):
            from . import apifjobs, apifootball
            fx_ok, odds_ok = apifjobs.primary_ingest(ctx, comps, teams)
            ctx.attach_only |= fx_ok
            ingest_fd(ctx, [c for c in comps if c["id"] not in fx_ok], teams)          # fallback: only where API-Football did not answer
            ingest_odds(ctx, [c for c in comps if not (c["id"] in odds_ok and c.get("name") in apifootball.ODDS_COMPETITIONS)], teams)
        else:
            ingest_fd(ctx, comps, teams)
            ingest_odds(ctx, comps, teams)
        attach_closing(ctx)
    except Exception as e:
        ok, err = False, util.SECRETS.redact("%s: %s" % (type(e).__name__, e))
        ctx.log(traceback.format_exc(limit=3))
    ctx.store.update("job_runs", {"id": "eq.%s" % run["id"]}, {
        "finished_at": util.iso(ctx.now()), "ok": ok, "detail": dict(ctx.stats, error=err)})
    ctx.log("ingest %s: %s" % ("ok" if ok else "FAILED", ctx.stats))
    return run_settle(ctx) and ok


# --------------------------------------------------------------------------------------------- forecast
def run_forecast(ctx):
    run = ctx.store.insert("job_runs", {"job": "forecast", "started_at": util.iso(ctx.now())})[0]
    ok, err = True, None
    try:
        seed.seed(ctx.store, ctx.log)
        pv = ctx.store.select("model_params", {"order": "created_at.desc", "limit": "1"})
        if not pv:
            raise RuntimeError("no model_params row")
        params, pversion = pv[0]["params"], pv[0]["version"]
        fresh_h = float(params.get("freshness_hours", 36))
        now = ctx.now()
        comps = {c["id"]: c for c in ctx.store.select("competitions", {"is_active": "eq.true"})}
        fixtures = [f for f in load_fixtures(ctx, now, now + 14 * DAY) if f["status"] == "scheduled" and f["competition_id"] in comps]
        for f in fixtures:
            comp = comps[f["competition_id"]]
            if bool(f.get("_hnat")) != seed.comp_is_national(comp) or bool(f.get("_anat")) != seed.comp_is_national(comp):
                ctx.log("fixture %s: team kind does not match competition kind (%s), no forecast" % (f["id"], comp["name"]))
                ctx.count("forecast_unsafe_teams")
                continue
            code = seed.RATINGS_CODE.get(comp["name"])
            snaps = ctx.store.select("odds_snapshots", {"fixture_id": "eq.%s" % f["id"], "bookmaker": "eq.market",
                                                         "order": "last_seen_at.desc", "limit": "1"})
            probs, sid = None, None
            if snaps and (now - util.parse_iso(snaps[0]["last_seen_at"])) <= fresh_h * HOUR:
                sid = snaps[0]["id"]
                mf = ctx.store.select("forecasts", {"fixture_id": "eq.%s" % f["id"], "kind": "eq.market",
                                                     "odds_snapshot_id": "eq.%s" % sid, "limit": "1"})
                probs = mf[0]["market_probabilities"] if mf else None
            try:
                rows, note = fc.build_rows(f["id"], ctx.engine, ctx.aliases, code, f["_home"], f["_away"],
                                           util.eday(util.parse_iso(f["kickoff_at"])), probs, sid, params, pversion)
            except Exception as e:
                ctx.log("fixture %s skipped: %s: %s" % (f["id"], type(e).__name__, e))
                ctx.count("forecast_errors")
                continue
            if "capped" in note:
                ctx.count("lambda_capped")
                ctx.log("fixture %s: expected goals capped to keep the grid tail within the database limit" % f["id"])
            if not rows:
                ctx.log("fixture %s no forecast: %s" % (f["id"], note))
                ctx.count("forecast_skipped")
                continue
            for r in rows:
                try:
                    got = ctx.store.insert("forecasts", r, on_conflict="fixture_id,kind,odds_snapshot_id,model_version,params_version",
                                           ignore_duplicates=True)
                    ctx.count("forecasts_new" if got else "forecasts_existing")
                except Exception as e:
                    ctx.log("forecast row rejected for fixture %s: %s" % (f["id"], e))
                    ctx.count("forecast_errors")
    except Exception as e:
        ok, err = False, util.SECRETS.redact("%s: %s" % (type(e).__name__, e))
        ctx.log(traceback.format_exc(limit=3))
    ctx.store.update("job_runs", {"id": "eq.%s" % run["id"]}, {
        "finished_at": util.iso(ctx.now()), "ok": ok, "detail": dict(ctx.stats, error=err)})
    ctx.log("forecast %s: %s" % ("ok" if ok else "FAILED", ctx.stats))
    return ok


# --------------------------------------------------------------------------------------------- audit and repair
def run_audit(ctx):
    """Read-only: no insert, update or delete. Returns True when there are no findings."""
    findings = identity.audit(ctx)
    return not findings


def run_odds_audit(ctx):
    """Read-only quote report (selects only; no provider call, no Odds credits). See oddsaudit.py."""
    from . import oddsaudit
    return oddsaudit.audit(ctx)


def run_crest_audit(ctx):
    """Read-only (selects, plus free football-data.org calls and one request per crest host). True when every team has a loadable image."""
    crests.audit(ctx, probe_fn=(lambda u: {"skipped": "dry run, no network"}) if getattr(ctx, "dry", False) else crests.probe)
    return True          # a finding is not a job failure; the RESULT line says what is wrong


def run_crests(ctx, plan_only=False):
    """Fill missing or app-rejected teams.image_url from football-data.org. No Odds API call, no other table changed."""
    if plan_only:
        crests.refresh(ctx, plan_only=True)
        return True
    run = ctx.store.insert("job_runs", {"job": "crests", "started_at": util.iso(ctx.now())})[0]
    ok, err, rec = True, None, {}
    try:
        rec = crests.refresh(ctx)
    except Exception as e:
        ok, err = False, util.SECRETS.redact("%s: %s" % (type(e).__name__, e))
        ctx.log(traceback.format_exc(limit=3))
    ctx.store.update("job_runs", {"id": "eq.%s" % run["id"]}, {"finished_at": util.iso(ctx.now()), "ok": ok, "detail": dict(rec, error=err)})
    return ok


def run_repair(ctx, refetch_odds=False, plan_only=False):
    if plan_only:      # writes nothing at all, not even a job_runs row
        identity.repair(ctx, lambda st: Teams(st, ctx.log), plan_only=True)
        return True
    run = ctx.store.insert("job_runs", {"job": "repair", "started_at": util.iso(ctx.now())})[0]
    ok, err, rec = True, None, {}
    try:
        rec = identity.repair(ctx, lambda st: Teams(st, ctx.log))
        if refetch_odds and ctx.odds is not None and rec["regenerated_for"]:
            comps = {c["id"]: c for c in ctx.store.select("competitions", {})}
            fx = {f["id"]: f for f in ctx.store.select("fixtures", {})}
            teams = Teams(ctx.store, ctx.log)
            sports = sorted({comps[fx[i]["competition_id"]]["odds_api_sport_key"] for i in rec["regenerated_for"]
                             if comps[fx[i]["competition_id"]].get("odds_api_sport_key")})
            for sport in sports:
                evs = ctx.odds.odds(sport)
                log_spend(ctx, "the_odds_api", "odds:" + sport, ctx.odds.last_cost, ctx.odds.remaining)
                c = next(c for c in comps.values() if c.get("odds_api_sport_key") == sport)
                pool = load_fixtures(ctx, ctx.now() - 4 * DAY)
                by_odds = {f["odds_api_id"]: f for f in pool if f.get("odds_api_id")}
                for ev in evs:
                    f = by_odds.get(ev["id"]) or event_fixture(ctx, c, ev, teams, by_odds, pool)
                    if f is not None and f["id"] in rec["regenerated_for"] and f["status"] == "scheduled":
                        write_market(ctx, f, ev)
        if rec["regenerated_for"]:
            run_forecast(ctx)
        else:
            run_forecast(ctx)      # flag fixes may unblock fixtures the kind guard had skipped
    except Exception as e:
        ok, err = False, util.SECRETS.redact("%s: %s" % (type(e).__name__, e))
        ctx.log(traceback.format_exc(limit=3))
    ctx.store.update("job_runs", {"id": "eq.%s" % run["id"]}, {
        "finished_at": util.iso(ctx.now()), "ok": ok, "detail": dict(rec, error=err, stats=ctx.stats)})
    ctx.log("repair %s" % ("ok" if ok else "FAILED"))
    return ok
