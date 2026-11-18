"""API-Football jobs: fixtures, teams and logos, results, bookmaker quotes (market rows), and the read-only apif-audit.
Design and reasons: docs/v2/model/API_FOOTBALL_PLAN.md. Identity rules (never merge two different clubs):

  * a team row is bound to API-Football by teams.api_football_id; a fixture by fixtures.api_football_id; a competition by its league id
    (competitions.api_football_league_id when that column exists, else the confirmed constants in apifootball.LEAGUE_IDS, else the old
    competitions.api_football_id column);
  * a database fixture is attached to an API-Football fixture only when both sides agree (the row already carries that API-Football team id, or the
    names are EXACTLY equal after normalisation or in the same alias group of oddsnames.py: no fuzzy step, so 'Roma' can never be 'Romania'), the row
    has the competition's kind (club or national), the competition is the same, and the kickoffs are within 2 hours. Exactly one candidate is
    attached; zero or several are logged as MANUAL and left alone;
  * a team is created only for competitions without a football-data.org code (football-data.org supplies the teams of the others); a fixture is
    created only when both teams resolve.
"""
import collections
import datetime as dt
import traceback

from . import apifootball as af
from . import crests, identity, jobs, markets, oddsnames, seed, util

HOUR = dt.timedelta(hours=1)
DAY = dt.timedelta(days=1)
MATCH_WINDOW = 2 * HOUR          # kickoff tolerance when attaching an existing fixture
PAIR_WINDOW = 36 * HOUR          # the same two teams this close but outside MATCH_WINDOW: logged, never created twice
FIX_BACK_D, FIX_AHEAD_D = 3, 14   # fixtures window of the ingest (same as football-data.org)
ODDS_HORIZON_H = 72              # quotes are read for fixtures kicking off within this many hours
RESULT_AFTER = dt.timedelta(minutes=110)   # a match is asked for a result this long after kickoff
RESULT_LOOKBACK_D = 4
MANUAL_LOG_CAP = 200


# ---------------------------------------------------------------------------------------------------------- helpers
def strict_same(a, b):
    """Exactly equal after normalisation, or in the same alias group. Never fuzzy (identity.same_name(fuzzy=False) + oddsnames aliases)."""
    return identity.same_name(a, b, fuzzy=False) or oddsnames.alias_match(a, b)


def league_of(comp):
    for k in ("api_football_league_id",):
        if isinstance(comp.get(k), int):
            return comp[k]
    if comp.get("name") in af.LEAGUE_IDS:
        return af.LEAGUE_IDS[comp["name"]]
    v = comp.get("api_football_id")
    return v if isinstance(v, int) else None


def used_today(store, now):
    """Requests already logged today (UTC day) for API-Football."""
    start = util.iso(now.replace(hour=0, minute=0, second=0, microsecond=0))
    rows = store.select("api_spend_log", {"provider": "eq.api_football", "created_at": "gte." + start, "select": "requests", "limit": "5000"})
    return sum(r.get("requests") or 1 for r in rows)


def make_client(key, store, now, get=util.real_get, sleep=util.sleep, **kw):
    util.SECRETS.add(key)
    return af.Client(key, get, sleep, used_before=used_today(store, now), **kw)


def flush_spend(ctx):
    """One api_spend_log row per kind of request since the last flush (provider 'api_football', requests = count, credits_remaining =
    the provider's daily remaining). Never holds the key."""
    c = ctx.apif
    if c is None:
        return
    done = getattr(c, "_flushed", {})
    for purpose, n in sorted(c.by_purpose.items()):
        d = n - done.get(purpose, 0)
        if d > 0:
            rem = c.remaining if c.remaining is not None and c.remaining >= 0 else None
            ctx.store.insert("api_spend_log", {"provider": "api_football", "purpose": purpose, "requests": d, "credits_remaining": rem})
    c._flushed = dict(c.by_purpose)


def manual(ctx, line):
    ctx.count("af_manual")
    if len(ctx.manual) < 500:
        ctx.manual.append(line)
    if ctx.stats.get("af_manual", 0) <= MANUAL_LOG_CAP:
        ctx.log("MANUAL: " + line)


def fx_label(m):
    return "%s v %s @ %s [af %s]" % (m["home"]["name"], m["away"]["name"], util.iso(m["kickoff"]), m["af_id"])


# ---------------------------------------------------------------------------------------------------------- identity
class Mapper:
    """Maps API-Football fixtures of one competition onto database fixtures and teams. commit=False (the audit) never writes."""

    def __init__(self, ctx, comp, teams, fixtures, commit=True):
        self.ctx, self.comp, self.teams, self.commit = ctx, comp, teams, commit
        self.nat = seed.comp_is_national(comp)
        self.may_create_teams = not comp.get("football_data_code")
        self.fx = [f for f in fixtures if f["competition_id"] == comp["id"]]
        self.by_apid = {f["api_football_id"]: f for f in self.fx if f.get("api_football_id") is not None}
        self.logos = {}                       # api team id -> logo url (every team seen, matched or not)

    # -- teams -------------------------------------------------------------------------------------
    def row(self, team_id):
        return next((r for r in self.teams.rows if r["id"] == team_id), None)

    def row_by_apid(self, afid):
        rows = [r for r in self.teams.rows if r.get("api_football_id") == afid]
        return rows[0] if len(rows) == 1 else None

    def name_ok(self, row, t):
        """The team row can be this API-Football team: kind of the competition and the same name (exact or alias)."""
        if bool(row.get("is_national")) != self.nat:
            return False
        if row.get("api_football_id") is not None:
            return row["api_football_id"] == t["af_id"]
        return strict_same(row["name"], t["name"]) or bool(row.get("odds_api_name") and strict_same(row["odds_api_name"], t["name"]))

    def side_ok(self, f, side, t):
        r = self.row(f[side + "_team_id"])
        return r is not None and self.name_ok(r, t)

    def bind(self, row, t):
        """Write teams.api_football_id once, and a logo when the row has none the app can show."""
        if row is None:
            return
        patch = {}
        if row.get("api_football_id") is None and not any(r.get("api_football_id") == t["af_id"] for r in self.teams.rows):
            patch["api_football_id"] = t["af_id"]
        good = jobs.safe_crest(t.get("logo"), self.ctx.log)
        cur = row.get("image_url")
        if good and (not cur or jobs.safe_crest(cur) is None or (crests.app_verdict(cur) != "ok" and crests.app_verdict(good) == "ok")):
            patch["image_url"] = good
        if patch and self.commit:
            self.ctx.store.update("teams", {"id": "eq.%s" % row["id"]}, patch)
            row.update(patch)
            if "api_football_id" in patch:
                self.ctx.count("af_teams_bound")
            if "image_url" in patch:
                self.ctx.count("af_logos_set")
        elif patch:
            self.ctx.count("af_would_bind" if "api_football_id" in patch else "af_would_logo")

    def resolve_team(self, t):
        """A team row for an API-Football team when a fixture has to be created. -> (row | None, why)."""
        r = self.row_by_apid(t["af_id"])
        if r is not None:
            if bool(r.get("is_national")) != self.nat:
                manual(self.ctx, "team '%s' (af %s) is bound to row %s of the other kind (club/national): not used" % (t["name"], t["af_id"], r["id"]))
                return None, "kind"
            return r, "id"
        same = [r for r in self.teams.rows if bool(r.get("is_national")) == self.nat and (
            strict_same(r["name"], t["name"]) or (r.get("odds_api_name") and strict_same(r["odds_api_name"], t["name"])))]
        free = [r for r in same if r.get("api_football_id") is None]
        if len(free) == 1 and len(same) == 1:
            return free[0], "name"
        if same:
            manual(self.ctx, "team '%s' (af %s): %d same-name rows %s, not decided" % (
                t["name"], t["af_id"], len(same), [(r["id"], r["name"], r.get("api_football_id")) for r in same][:4]))
            return None, "ambiguous"
        if not self.may_create_teams or not self.commit:
            return None, "none"
        row = {"name": t["name"], "api_football_id": t["af_id"], "is_national": self.nat}
        good = jobs.safe_crest(t.get("logo"), self.ctx.log)
        if good:
            row["image_url"] = good
        new = self.ctx.store.insert("teams", row)[0]
        new.setdefault("is_national", self.nat)
        self.teams.rows.append(new)
        self.ctx.count("af_teams_created")
        return new, "created"

    # -- fixtures ----------------------------------------------------------------------------------
    def match(self, m):
        """-> (how, fixture | None, extra). how: 'id', 'pair', 'none', 'ambiguous'."""
        cur = self.by_apid.get(m["af_id"])
        if cur is not None:
            return "id", cur, None
        cands = [f for f in self.fx if f.get("api_football_id") is None and abs(util.parse_iso(f["kickoff_at"]) - m["kickoff"]) <= MATCH_WINDOW
                 and self.side_ok(f, "home", m["home"]) and self.side_ok(f, "away", m["away"])]
        if len(cands) == 1:
            return "pair", cands[0], None
        if len(cands) > 1:
            return "ambiguous", None, cands
        return "none", None, None

    def suggestions(self, m):
        """Same competition, kickoff within 2 h, exactly one side equal: the other side is probably an alias missing from oddsnames.py."""
        out = []
        for f in self.fx:
            if f.get("api_football_id") is not None or abs(util.parse_iso(f["kickoff_at"]) - m["kickoff"]) > MATCH_WINDOW:
                continue
            h, a = self.side_ok(f, "home", m["home"]), self.side_ok(f, "away", m["away"])
            if h != a:
                out.append("SUGGEST alias (check by eye): AF '%s' ~ DB '%s'" % (
                    (m["away"]["name"], f["_away"]) if h else (m["home"]["name"], f["_home"])))
        return out

    def create(self, m):
        """New fixture when both teams resolve and no look-alike fixture exists. -> fixture row | None."""
        if m["tbd"]:
            return None
        h, hw = self.resolve_team(m["home"])
        a, aw = self.resolve_team(m["away"]) if h is not None else (None, "skipped")
        if h is None or a is None or h["id"] == a["id"]:
            return None
        near = [f for f in self.fx if f["home_team_id"] == h["id"] and f["away_team_id"] == a["id"]
                and abs(util.parse_iso(f["kickoff_at"]) - m["kickoff"]) <= PAIR_WINDOW]
        if near:
            manual(self.ctx, "%s: a fixture of the same two teams exists (id %s, kickoff %s, af id %s): not created, not attached" % (
                fx_label(m), near[0]["id"], near[0]["kickoff_at"], near[0].get("api_football_id")))
            return None
        if not self.commit:
            return {"would_create": True}
        row = {"api_football_id": m["af_id"], "competition_id": self.comp["id"], "home_team_id": h["id"], "away_team_id": a["id"],
               "kickoff_at": util.iso(m["kickoff"]), "status": m["status"] if m["status"] != "finished" else "scheduled",
               "stage": m["stage"], "season": m["season"]}
        f = self.ctx.store.insert("fixtures", {k: v for k, v in row.items() if v is not None})[0]
        f["_home"], f["_away"], f["_hnat"], f["_anat"] = h["name"], a["name"], self.nat, self.nat
        self.fx.append(f)
        self.by_apid[m["af_id"]] = f
        self.ctx.count("af_fixtures_new")
        self.bind(h, m["home"])
        self.bind(a, m["away"])
        return f


def update_fixture(ctx, comp, cur, m, commit=True):
    """Bring a matched fixture up to date from one API-Football fixture: id, status, kickoff, stage, season, and the final result
    (only a classified 90-minute score; a finished fixture is never changed). -> 'result' | 'updated' | 'same' | 'unclassified'."""
    now = util.iso(ctx.now())
    changed = {}
    if cur.get("api_football_id") != m["af_id"]:
        changed["api_football_id"] = m["af_id"]
    for k in ("stage", "season"):
        if cur.get(k) is None and m.get(k) is not None:
            changed[k] = m[k]
    outcome = "same"
    if cur.get("status") != "finished":
        kick = util.iso(m["kickoff"])
        if not m["tbd"] and cur.get("kickoff_at") and util.parse_iso(cur["kickoff_at"]) != m["kickoff"]:
            if ctx.primary == "api_football" or cur.get("football_data_id") is None:
                changed["kickoff_at"] = kick
            else:
                ctx.count("af_kickoff_differs")          # football-data.org still leads this fixture; reported by the audit
        if m["status"] == "finished" or m["status"] == "awarded":
            if m["score_basis"] == "regular_time" and m["hg"] is not None:
                changed.update({"status": "finished", "home_goals": m["hg"], "away_goals": m["ag"], "result_source": "api_football",
                                "score_basis": "regular_time", "finished_at": now, "result_fetched_at": now})
                outcome = "result"
            else:
                ctx.count("scores_unclassified")
                ctx.log("%s: finished but no 90-minute score can be classified (%s), not written" % (comp["name"], m["short"]))
                outcome = "unclassified"
        elif m["status"] != cur.get("status") and not (m["status"] == "scheduled" and cur.get("status") == "live"):
            changed["status"] = m["status"]
    if not changed:
        return outcome
    if commit:
        ctx.store.update("fixtures", {"id": "eq.%s" % cur["id"]}, changed)
        cur.update(changed)
        ctx.count("af_fixtures_updated")
        if outcome == "result":
            ctx.count("results_written")
            jobs.settle(ctx, cur["id"])
    return outcome if outcome != "same" else "updated"


# ---------------------------------------------------------------------------------------------------------- ingest
def fixtures_window(now):
    return (now - FIX_BACK_D * DAY).strftime("%Y-%m-%d"), (now + FIX_AHEAD_D * DAY).strftime("%Y-%m-%d")


def process_fixtures(ctx, comp, items, teams, fixtures, commit=True):
    """Map and write one competition's API-Football fixtures. -> dict of counters for the audit and the log."""
    mp = Mapper(ctx, comp, teams, fixtures, commit)
    seen = set()
    res = collections.Counter()
    for m in items:
        mp.logos[m["home"]["af_id"]] = m["home"].get("logo")
        mp.logos[m["away"]["af_id"]] = m["away"].get("logo")
        how, f, extra = mp.match(m)
        if how == "ambiguous":
            res["ambiguous"] += 1
            manual(ctx, "%s: %d database fixtures fit (ids %s): attached to none" % (fx_label(m), len(extra), [x["id"] for x in extra]))
            continue
        if how == "none":
            f2 = mp.create(m)
            if f2 is None:
                res["unmatched"] += 1
                sug = mp.suggestions(m)[:2]
                for s in sug:
                    manual(ctx, "%s: %s" % (fx_label(m), s))
                if not sug:
                    manual(ctx, "%s [%s]: no database fixture and no same-time candidate (teams not in the database, or not resolvable by id or exact name)" % (
                        fx_label(m), comp["name"]))
                continue
            res["created" if commit else "would_create"] += 1
            if commit:
                update_fixture(ctx, comp, f2, m, commit)         # results of a fixture first seen already finished
                seen.add(f2["id"])
            continue
        res["matched_id" if how == "id" else "matched_pair"] += 1
        seen.add(f["id"])
        if how == "pair" and commit:
            mp.bind(mp.row(f["home_team_id"]), m["home"])
            mp.bind(mp.row(f["away_team_id"]), m["away"])
        elif how == "id" and commit:
            mp.bind(mp.row(f["home_team_id"]), m["home"])
            mp.bind(mp.row(f["away_team_id"]), m["away"])
        elif how == "pair":
            mp.bind(mp.row(f["home_team_id"]), m["home"])      # counts only (commit False)
            mp.bind(mp.row(f["away_team_id"]), m["away"])
        out = update_fixture(ctx, comp, f, m, commit)
        if out == "result":
            res["results"] += 1
    res["_seen"] = seen
    res["_mapper"] = mp
    return res


def ingest_fixtures(ctx, comps, teams):
    """One /leagues (season, cached) and one /fixtures call per competition. -> set of competition ids whose fixtures were read."""
    ok = set()
    now = ctx.now()
    d_from, d_to = fixtures_window(now)
    fixtures = jobs.load_fixtures(ctx, now - (FIX_BACK_D + 1) * DAY)
    for c in comps:
        lid = league_of(c)
        if lid is None:
            continue
        try:
            season = ctx.apif.season(lid)
            if season is None:
                if c.get("football_data_code"):
                    raise af.ApiFootballError("other", "no current season for league %s" % lid)
                ok.add(c["id"])
                continue
            items = ctx.apif.fixtures(lid, season, d_from, d_to)
            ctx.count("af_calls")
            res = process_fixtures(ctx, c, items, teams, fixtures, True)
            ok.add(c["id"])
            ctx.log("api-football %s (league %s, season %s): %d fixtures, matched %d (by id %d), created %d, unmatched %d, ambiguous %d" % (
                c["name"], lid, season, len(items), res["matched_id"] + res["matched_pair"], res["matched_id"], res["created"],
                res["unmatched"], res["ambiguous"]))
        except af.BudgetGuard as e:
            ctx.log(str(e))
            ctx.count("af_errors")
            break
        except Exception as e:
            ctx.log("api-football fixtures %s failed: %s" % (c["name"], ctx.apif.scrub(e)))
            ctx.count("af_errors")
    return ok


def ingest_results(ctx, comps):
    """Result updates: /fixtures?ids=a-b-c (20 per request) for fixtures with an API-Football id that are scheduled or live and kicked off at least
    110 minutes ago (looking back 4 days). -> (comp ids whose due fixtures all got an answer, comp ids that did not)."""
    now = ctx.now()
    cmap = {c["id"]: c for c in comps}
    due = [f for f in jobs.load_fixtures(ctx, now - RESULT_LOOKBACK_D * DAY, now - RESULT_AFTER)
           if f.get("api_football_id") is not None and f["status"] in ("scheduled", "live") and f["competition_id"] in cmap]
    due.sort(key=lambda f: f["kickoff_at"])
    by_id = {f["api_football_id"]: f for f in due}
    bad = set()
    for i in range(0, len(due), 20):
        batch = due[i:i + 20]
        try:
            items = ctx.apif.fixtures_by_ids([f["api_football_id"] for f in batch])
            ctx.count("af_calls")
        except Exception as e:
            ctx.log("api-football results failed: %s" % ctx.apif.scrub(e))
            ctx.count("af_errors")
            bad |= {f["competition_id"] for f in batch}
            if isinstance(e, af.BudgetGuard):
                bad |= {f["competition_id"] for f in due[i:]}
                break
            continue
        got = set()
        for m in items:
            f = by_id.get(m["af_id"])
            if f is None:
                continue
            got.add(f["id"])
            update_fixture(ctx, cmap[f["competition_id"]], f, m, True)
        bad |= {f["competition_id"] for f in batch if f["id"] not in got}
    good = {f["competition_id"] for f in due} - bad
    return good, bad


def ingest_odds(ctx, comps):
    """Bookmaker quotes -> market rows for scheduled fixtures that have an API-Football id and kick off within 72 h: one /odds request per
    competition and date that has such a fixture (plus further pages). -> set of competition ids whose quotes were read."""
    ok = set()
    now = ctx.now()
    until = now + ODDS_HORIZON_H * HOUR
    fixtures = [f for f in jobs.load_fixtures(ctx, now, until) if f["status"] == "scheduled" and f.get("api_football_id") is not None]
    for c in comps:
        lid = league_of(c)
        if lid is None or c.get("name") not in af.ODDS_COMPETITIONS:
            continue
        mine = {f["api_football_id"]: f for f in fixtures if f["competition_id"] == c["id"]}
        if not mine:
            ok.add(c["id"])
            continue
        dates = sorted({util.parse_iso(f["kickoff_at"]).date().isoformat() for f in mine.values()})
        try:
            season = ctx.apif.season(lid)
            for d in dates:
                for it in ctx.apif.odds(lid, season, d):
                    f = mine.get(it["af_id"])
                    if f is None:
                        ctx.count("af_odds_unmapped")
                        continue
                    mk = markets.build_market_books(it["books"])
                    if mk is None:
                        ctx.count("af_odds_thin")
                        continue
                    jobs.write_market_built(ctx, f, mk)
                    ctx.count("af_odds_fixtures")
                ctx.count("af_odds_calls")
            ok.add(c["id"])
        except af.BudgetGuard as e:
            ctx.log(str(e))
            ctx.count("af_errors")
            break
        except Exception as e:
            ctx.log("api-football odds %s failed: %s" % (c["name"], ctx.apif.scrub(e)))
            ctx.count("af_errors")
    return ok


def primary_ingest(ctx, comps, teams):
    """Scheduled ingest when PRIMARY_SOURCE=api_football. -> (fixtures_ok, odds_ok) competition-id sets; the caller falls back to
    football-data.org and The Odds API for the rest. Full runs read fixtures (which also carry the last 3 days of results) for every
    competition and the quotes; other runs ask only for due results."""
    covered = [c for c in comps if league_of(c)]
    odds_ok = set()
    try:
        if ctx.full:
            fx_ok = ingest_fixtures(ctx, covered, teams)
            odds_ok = ingest_odds(ctx, [c for c in covered if c["id"] in fx_ok]) if fx_ok else set()
        else:
            fx_ok, _ = ingest_results(ctx, covered)
            odds_ok = {c["id"] for c in covered if c["name"] in af.ODDS_COMPETITIONS}     # quotes are not asked on these runs: no Odds API spend either
    finally:
        flush_spend(ctx)
    return fx_ok, odds_ok


def primary_results(ctx, comps):
    """Results-only run when PRIMARY_SOURCE=api_football. -> competition ids that football-data.org must still check (AF failed or silent)."""
    covered = [c for c in comps if league_of(c)]
    try:
        good, bad = ingest_results(ctx, covered)
    finally:
        flush_spend(ctx)
    return bad


# ---------------------------------------------------------------------------------------------------------- manual write job
PARTS = ("fixtures", "odds", "results")


def run_apif_ingest(ctx, parts=PARTS):
    """Workflow mode apif-ingest: writes. parts: any of fixtures (ids, teams, logos, new fixtures, results of the last 3 days), odds (market
    rows), results (due results by id). Independent of PRIMARY_SOURCE: it is how the owner tries the writes before the flip."""
    if ctx.apif is None:
        ctx.log("API_FOOTBALL_KEY is not set: nothing to do")
        return False
    run = ctx.store.insert("job_runs", {"job": "apif-ingest", "started_at": util.iso(ctx.now())})[0]
    ok, err = True, None
    try:
        seed.seed(ctx.store, ctx.log)
        comps = ctx.store.select("competitions", {"is_active": "eq.true"})
        teams = jobs.Teams(ctx.store, ctx.log)
        covered = [c for c in comps if league_of(c)]
        if "fixtures" in parts:
            ingest_fixtures(ctx, covered, teams)
        if "results" in parts:
            ingest_results(ctx, covered)
        if "odds" in parts:
            ingest_odds(ctx, covered)
    except Exception as e:
        ok, err = False, util.SECRETS.redact("%s: %s" % (type(e).__name__, e))
        ctx.log(traceback.format_exc(limit=3))
    flush_spend(ctx)
    ctx.store.update("job_runs", {"id": "eq.%s" % run["id"]}, {
        "finished_at": util.iso(ctx.now()), "ok": ok,
        "detail": dict(ctx.stats, error=err, parts=list(parts), requests=ctx.apif.requests, remaining=ctx.apif.remaining, manual=ctx.manual[:40])})
    ctx.log("apif-ingest %s: %s; requests %d, provider remaining today %s" % ("ok" if ok else "FAILED", ctx.stats, ctx.apif.requests, ctx.apif.remaining))
    return jobs.run_settle(ctx) and ok if "results" in parts or "fixtures" in parts else ok


# ---------------------------------------------------------------------------------------------------------- audit (read-only)
def odds_coverage(items):
    """parse_odds items -> counters: fixtures with quotes per market, with >= 3 bookmakers, Pinnacle present, market row buildable."""
    c = collections.Counter()
    books = collections.Counter()
    lines = collections.Counter()
    for it in items:
        bs = it["books"]
        c["fixtures_with_odds"] += 1
        c["bookmakers_total"] += len(bs)
        for b in bs.values():
            books[b["name"]] += 1
        for key, label in (("h2h", "1x2"), ("dc", "double_chance"), ("btts", "btts")):
            n = sum(1 for b in bs.values() if b.get(key))
            if n:
                c[label + ">=1"] += 1
            if n >= 3:
                c[label + ">=3"] += 1
        for ln in {ln for b in bs.values() for ln in b["totals"]}:
            lines[ln] += 1
        if any(b["totals"] for b in bs.values()):
            c["over_under>=1"] += 1
        if "pinnacle" in bs and bs["pinnacle"].get("h2h"):
            c["pinnacle_1x2"] += 1
        mk = markets.build_market_books(bs)
        if mk:
            c["market_row_buildable"] += 1
            c["basis_" + mk["basis"]] += 1
            for m in ("match_result", "double_chance", "btts", "total_goals"):
                if m in mk["prices"]:
                    c["market_has_" + m] += 1
    return c, books, lines


def audit(ctx, probe_fn=crests.probe, days=7):
    """apif-audit. Selects from the database and calls API-Football (and, when a key is present, the free Odds API /events list for the three
    competitions that keep The Odds API). It makes NO database write at all (not even api_spend_log). Prints per competition: fixtures of the
    next 7 days in API-Football v in the database, matched / unmatched both ways / ambiguous; logo hosts and extensions; quote coverage by market;
    and the requests used. -> True when every API-Football call worked."""
    log = ctx.log
    if ctx.apif is None:
        log("API_FOOTBALL_KEY is not set: nothing to audit")
        return False
    now = ctx.now()
    log("apif-audit: read-only (no insert, update, delete or rpc); window %s .. %s UTC; guard %d requests/day, used before this run %d" % (
        util.iso(now), util.iso(now + days * DAY), ctx.apif.guard, ctx.apif.used_before))
    comps = ctx.store.select("competitions", {})
    teams = jobs.Teams(ctx.store, log)
    fixtures = [f for f in jobs.load_fixtures(ctx, now - 2 * DAY) if util.parse_iso(f["kickoff_at"]) <= now + (days + 1) * DAY]
    tot = collections.Counter()
    hosts, exts, probes = collections.Counter(), collections.Counter(), {}
    all_books = collections.Counter()
    healthy = True
    d_from, d_to = now.strftime("%Y-%m-%d"), (now + days * DAY).strftime("%Y-%m-%d")
    for c in sorted(comps, key=lambda x: x["id"]):
        lid = league_of(c)
        tag = "%s%s" % (c["name"], "" if c.get("is_active", True) else " (inactive)")
        if lid is None:
            log("== %s: no API-Football league id" % tag)
            continue
        try:
            season = ctx.apif.season(lid)
            if season is None:
                log("== %s (league %s): the provider names no current season" % (tag, lid))
                continue
            items = ctx.apif.fixtures(lid, season, d_from, d_to)
        except Exception as e:
            healthy = False
            log("== %s (league %s): API-Football error: %s" % (tag, lid, ctx.apif.scrub(e)))
            if isinstance(e, af.BudgetGuard):
                break
            continue
        mine = [f for f in fixtures if f["competition_id"] == c["id"] and now <= util.parse_iso(f["kickoff_at"]) <= now + days * DAY]
        res = process_fixtures(ctx, c, items, teams, fixtures, commit=False)
        seen = res["_seen"]
        mp = res["_mapper"]
        db_unmatched = [f for f in mine if f["id"] not in seen]
        log("== %s (league %s, season %s%s)" % (tag, lid, season, ", football-data code %s" % c["football_data_code"] if c.get("football_data_code") else ", no football-data code"))
        log("   next %d days: API-Football %d fixtures, database %d. matched %d (by api id %d, by teams+kickoff %d), AF without a database fixture %d "
            "(%d of them could be created), ambiguous %d, database fixtures not in API-Football %d" % (
                days, len(items), len(mine), res["matched_id"] + res["matched_pair"], res["matched_id"], res["matched_pair"],
                res["unmatched"] + res["would_create"], res["would_create"], res["ambiguous"], len(db_unmatched)))
        for f in db_unmatched[:25]:
            near = sorted((m for m in items if abs(m["kickoff"] - util.parse_iso(f["kickoff_at"])) <= MATCH_WINDOW),
                          key=lambda m: (not (strict_same(f["_home"], m["home"]["name"]) or strict_same(f["_away"], m["away"]["name"])),
                                         abs(m["kickoff"] - util.parse_iso(f["kickoff_at"]))))
            log("   DB only: %s v %s @ %s [fixture %s] -> nearest AF at the same time: %s" % (
                f["_home"], f["_away"], f["kickoff_at"], f["id"],
                "; ".join("%s v %s @ %s [af %s%s]" % (m["home"]["name"], m["away"]["name"], util.iso(m["kickoff"]), m["af_id"],
                                                      ", bound to fixture %s" % mp.by_apid[m["af_id"]]["id"] if m["af_id"] in mp.by_apid else "")
                          for m in near[:3]) or "none within 2 h"))
        for k in ("matched_id", "matched_pair", "unmatched", "would_create", "ambiguous"):
            tot[k] += res[k]
        tot["af_fixtures"] += len(items)
        tot["db_fixtures"] += len(mine)
        tot["db_only"] += len(db_unmatched)
        # logos
        urls = [u for u in mp.logos.values() if u]
        with_logo = len(urls)
        for u in urls:
            hosts[af.logo_host(u)] += 1
            exts[crests.ext_of(u) or "(none)"] += 1
        log("   teams in the payload: %d, with a logo %d; logo verdicts: safe_crest %d, app would load %d" % (
            len(mp.logos), with_logo, sum(1 for u in urls if jobs.safe_crest(u)), sum(1 for u in urls if crests.app_verdict(u) == "ok")))
        if urls:
            probes.setdefault(af.logo_host(urls[0]), urls[0])
        # quotes
        dates = sorted({m["kickoff"].date().isoformat() for m in items if m["kickoff"] > now})
        odds_items = []
        try:
            for d in dates:
                odds_items += ctx.apif.odds(lid, season, d)
        except Exception as e:
            healthy = False
            log("   odds: API-Football error: %s" % ctx.apif.scrub(e))
            if isinstance(e, af.BudgetGuard):
                break
        cov, books, lines = odds_coverage(odds_items)
        all_books.update(books)
        upcoming = sum(1 for m in items if m["kickoff"] > now)
        log("   quotes (%d upcoming fixtures, %d dates asked): with quotes %d; %s; Pinnacle 1X2 on %d; market row buildable on %d (basis %s); "
            "goal lines %s%s" % (upcoming, len(dates), cov["fixtures_with_odds"],
                                 ", ".join("%s %d/%d" % (k, cov[k + ">=1"], cov[k + ">=3"]) for k in ("1x2", "double_chance", "btts", "over_under")),
                                 cov["pinnacle_1x2"], cov["market_row_buildable"],
                                 {"pinnacle": cov["basis_pinnacle"], "median": cov["basis_median"]}, dict(sorted(lines.items())),
                                 "  [competition is in ODDS_COMPETITIONS]" if c["name"] in af.ODDS_COMPETITIONS else "  [Odds API keeps this one]"))
        for k in ("fixtures_with_odds", "market_row_buildable", "market_has_match_result", "market_has_double_chance", "market_has_btts", "market_has_total_goals"):
            tot["odds_" + k] += cov[k]
        tot["af_upcoming"] += upcoming
        # the Odds API names against the same fixtures (competitions that keep The Odds API; /events is free)
        if ctx.odds is not None and c.get("odds_api_sport_key") and c["name"] not in af.ODDS_COMPETITIONS:
            audit_odds_names(ctx, c, items, now)
    log("== totals: AF fixtures %d, database fixtures %d, matched %d (by id %d), AF unmatched %d, creatable %d, ambiguous %d, DB only %d" % (
        tot["af_fixtures"], tot["db_fixtures"], tot["matched_id"] + tot["matched_pair"], tot["matched_id"], tot["unmatched"], tot["would_create"],
        tot["ambiguous"], tot["db_only"]))
    log("== quotes: fixtures with quotes %d of %d upcoming; market row buildable %d; with 1X2 %d, double chance %d, btts %d, goal lines %d" % (
        tot["odds_fixtures_with_odds"], tot["af_upcoming"], tot["odds_market_row_buildable"], tot["odds_market_has_match_result"],
        tot["odds_market_has_double_chance"], tot["odds_market_has_btts"], tot["odds_market_has_total_goals"]))
    log("== logo hosts seen: %s; extensions: %s" % (dict(hosts), dict(exts)))
    for h, u in sorted(probes.items()):
        log("   host %s sample %s -> %s" % (h, u, probe_fn(u)))
    log("== bookmakers seen (fixtures): %s" % dict(all_books.most_common(15)))
    log("== requests used by this run: %d %s; provider says %s of %s remaining today; guard %d" % (
        ctx.apif.requests, dict(sorted(ctx.apif.by_purpose.items())), ctx.apif.remaining, ctx.apif.limit, ctx.apif.guard))
    log("TOTAL matched %d (by api id %d, by teams+kickoff %d); AF fixtures without a database fixture %d (creatable %d); ambiguous %d; database fixtures not in API-Football %d" % (
        tot["matched_id"] + tot["matched_pair"], tot["matched_id"], tot["matched_pair"], tot["unmatched"] + tot["would_create"], tot["would_create"],
        tot["ambiguous"], tot["db_only"]))
    log("RESULT: %s; %d MANUAL lines; matched %d, unmatched AF %d, DB only %d, ambiguous %d" % (
        "every API-Football call worked" if healthy else "some API-Football calls failed", ctx.stats.get("af_manual", 0),
        tot["matched_id"] + tot["matched_pair"], tot["unmatched"] + tot["would_create"], tot["db_only"], tot["ambiguous"]))
    return healthy


def audit_odds_names(ctx, comp, items, now):
    """Competitions without API-Football quotes (Primeira, Europa, Conference League): do the Odds API /events names meet the API-Football fixtures?
    This is what decides whether a fixture owned by API-Football still gets its Odds API event id (attach by name + 2 h)."""
    try:
        evs = ctx.odds.events(comp["odds_api_sport_key"])
    except Exception as e:
        ctx.log("   odds api events %s: %s" % (comp["odds_api_sport_key"], e))
        return
    up = [m for m in items if m["kickoff"] > now]
    hit = 0
    miss = []
    for ev in evs:
        ok = any(abs(ev["kickoff"] - m["kickoff"]) <= MATCH_WINDOW and oddsnames.same(ev["home"], m["home"]["name"])
                 and oddsnames.same(ev["away"], m["away"]["name"]) for m in up)
        hit += ok
        if not ok and any(abs(ev["kickoff"] - m["kickoff"]) <= MATCH_WINDOW for m in up):
            miss.append("%s v %s @ %s" % (ev["home"], ev["away"], util.iso(ev["kickoff"])))
    ctx.log("   Odds API events %s: %d listed, %d meet an API-Football fixture by name (oddsnames.same) + 2 h; with a same-time fixture but no name match: %d" % (
        comp["odds_api_sport_key"], len(evs), hit, len(miss)))
    for s in miss[:6]:
        ctx.log("   event without name match: " + s)


# ---------------------------------------------------------------------------------------------------------- crests
def run_apif_crests(ctx, plan_only=False, overwrite=False):
    """Workflow mode apif-crests: writes teams.image_url only. See crests.refresh_apif."""
    if ctx.apif is None:
        ctx.log("API_FOOTBALL_KEY is not set: nothing to do")
        return False
    if plan_only:
        crests.refresh_apif(ctx, plan_only=True, overwrite=overwrite)
        return True
    run = ctx.store.insert("job_runs", {"job": "apif-crests", "started_at": util.iso(ctx.now())})[0]
    ok, err, rec = True, None, {}
    try:
        rec = crests.refresh_apif(ctx, overwrite=overwrite)
    except Exception as e:
        ok, err = False, util.SECRETS.redact("%s: %s" % (type(e).__name__, e))
        ctx.log(traceback.format_exc(limit=3))
    flush_spend(ctx)
    ctx.store.update("job_runs", {"id": "eq.%s" % run["id"]}, {"finished_at": util.iso(ctx.now()), "ok": ok,
                                                                  "detail": dict(rec, error=err, requests=ctx.apif.requests)})
    return ok
