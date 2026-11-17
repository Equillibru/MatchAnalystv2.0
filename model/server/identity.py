"""Team identity rules, audit and repair. A team row is identified by football_data_id; names are only a fallback and
only between teams of the same kind (national or club). See docs/v2/model/TEAM_IDENTITY.md."""
import os
import sys

from . import seed, util

sys.path.insert(0, os.path.join(seed.ROOT, "tools", "ml", "src"))
from normalize import normalize, token_similarity  # noqa: E402

FUZZY = 0.85


def prefix_clash(na, nb):
    """True when the names differ by tokens where one is a proper prefix of the other ('roma' / 'romania').
    token_similarity treats those as equal (1.0), which is what merged AS Roma with Romania."""
    ta, tb = set(na.split()), set(nb.split())
    return any(x != y and (x.startswith(y) or y.startswith(x)) for x in ta - tb for y in tb - ta)


def same_name(a, b, fuzzy=True):
    """Safe name equality: identical normalised names, or (fuzzy) high similarity without a prefix clash."""
    na, nb = normalize(a or ""), normalize(b or "")
    if not na or not nb:
        return False
    if na == nb:
        return True
    return fuzzy and token_similarity(na, nb) >= FUZZY and not prefix_clash(na, nb)


def near_names(a, b):
    """For the audit: names that a naive matcher would treat as the same (similarity >= 0.85), safe or not."""
    na, nb = normalize(a or ""), normalize(b or "")
    return bool(na) and bool(nb) and (na == nb or token_similarity(na, nb) >= FUZZY)


def kind(is_national):
    return "national" if is_national else "club"


# ------------------------------------------------------------------------------------------------ shared analysis
import datetime as dt  # noqa: E402


class World:
    """Everything the audit and the repair plan need, read once (select only)."""

    def __init__(self, store, now, since_days=120):
        self.comps = {c["id"]: c for c in store.select("competitions", {})}
        self.teams = {t["id"]: t for t in store.select("teams", {"select": "*"})}
        self.all_fixtures = store.select("fixtures", {"select": "*", "order": "kickoff_at.asc"})
        cut = util.iso(now - dt.timedelta(days=since_days))
        self.recent = [f for f in self.all_fixtures if f["kickoff_at"] >= cut]
        self.appear = {}                       # team id -> list of (fixture, competition)
        for f in self.all_fixtures:
            c = self.comps.get(f["competition_id"])
            for col in ("home_team_id", "away_team_id"):
                self.appear.setdefault(f[col], []).append((f, c))

    def comp_kind(self, c):
        return seed.comp_kind(c or {})

    def expects_national(self, c):
        return self.comp_kind(c) == "national"

    def plays_in(self, team_id):
        out = {}
        for f, c in self.appear.get(team_id, []):
            k = (c or {}).get("name")
            out[k] = out.get(k, 0) + 1
        return out

    def desc(self, t):
        if t is None:
            return "MISSING"
        return "%s [team id %s, fd %s, odds '%s', %s]" % (t["name"], t["id"], t.get("football_data_id"), t.get("odds_api_name"),
                                                           "NATIONAL" if t.get("is_national") else "club")

    def verdict(self, t, c):
        """For a team whose flag disagrees with the competition: is the FLAG wrong or the fixture's TEAM pointer wrong?"""
        want = self.expects_national(c)
        kinds = {self.expects_national(cc) for _, cc in self.appear.get(t["id"], [])}
        if kinds == {want}:
            return "WRONG_FLAG: plays only in %s competitions (%s); is_national should be %s" % (
                "national-team" if want else "club", ", ".join(sorted(self.plays_in(t["id"]))), want)
        return "WRONG_POINTER: also plays in %s competitions (%s); this fixture points at the wrong team" % (
            "club" if t.get("is_national") is False or not t.get("is_national") else "national-team",
            ", ".join("%s x%d" % kv for kv in sorted(self.plays_in(t["id"]).items())))


# ------------------------------------------------------------------------------------------------ audit
def audit(ctx, since_days=120):
    """Read-only. Logs every fixture of the last `since_days` and then every real finding with full detail. -> findings."""
    w = World(ctx.store, ctx.now(), since_days)
    findings, notes = [], []
    shared = {}
    for t in w.teams.values():
        if t.get("odds_api_name"):
            shared.setdefault(t["odds_api_name"], []).append(t["id"])
    for name, ids in sorted(shared.items()):
        if len(ids) > 1:
            findings.append("ODDS_NAME_SHARED: odds_api_name '%s' is held by teams %s" % (name, [w.desc(w.teams[i]) for i in ids]))
    for t in w.teams.values():
        if t.get("odds_api_name") and not same_name(t["name"], t["odds_api_name"]):
            findings.append("ODDS_NAME_UNRELATED: %s has odds_api_name '%s'; plays in: %s" % (
                w.desc(t), t["odds_api_name"], dict(sorted(w.plays_in(t["id"]).items()))))
    tl = sorted(w.teams.values(), key=lambda x: x["id"])
    for i, a in enumerate(tl):
        for b in tl[i + 1:]:
            if near_names(a["name"], b["name"]):
                la = {k for k in w.plays_in(a["id"]) if w.comp_kind(next((c for c in w.comps.values() if c["name"] == k), {})) == "league"}
                lb = {k for k in w.plays_in(b["id"]) if w.comp_kind(next((c for c in w.comps.values() if c["name"] == k), {})) == "league"}
                if bool(a.get("is_national")) != bool(b.get("is_national")):
                    notes.append("NEAR_NAMES (national v club, kept apart on purpose): %s  ~  %s" % (w.desc(a), w.desc(b)))
                elif la and lb and not (la & lb):
                    notes.append("NEAR_NAMES (clubs in different leagues %s v %s, kept apart): %s  ~  %s" % (sorted(la), sorted(lb), w.desc(a), w.desc(b)))
                else:
                    findings.append("POSSIBLE_DUPLICATE: %s  ~  %s" % (w.desc(a), w.desc(b)))
    for t in sorted(w.teams.values(), key=lambda x: x["id"]):
        if not w.appear.get(t["id"]):
            findings.append("ORPHAN_TEAM: %s has no fixture at all" % w.desc(t))
    leagues = {}
    for tid in w.teams:
        names = {c["name"] for _, c in w.appear.get(tid, []) if c and w.comp_kind(c) == "league"}
        if len(names) > 1:
            leagues[tid] = sorted(names)
            findings.append("MULTI_LEAGUE: %s plays in %d domestic leagues: %s" % (w.desc(w.teams[tid]), len(names), leagues[tid]))
    for f in w.recent:
        c = w.comps.get(f["competition_id"], {})
        h, a = w.teams.get(f["home_team_id"]), w.teams.get(f["away_team_id"])
        head = "fixture %s | %s | %s | %s (%s) | home %s | away %s | fd %s odds '%s'" % (
            f["id"], f["status"], f["kickoff_at"], c.get("name"), w.comp_kind(c), w.desc(h), w.desc(a),
            f.get("football_data_id"), f.get("odds_api_id"))
        flags = []
        for side, t in (("home", h), ("away", a)):
            if t is None:
                flags.append("MISSING_TEAM(%s)" % side)
            elif bool(t.get("is_national")) != w.expects_national(c):
                flags.append("KIND_MISMATCH(%s %s is %s in a %s competition) -> %s" % (
                    side, t["name"], "national" if t.get("is_national") else "club", w.comp_kind(c), w.verdict(t, c)))
            if t is not None and t["id"] in leagues:
                flags.append("MULTI_LEAGUE(%s %s)" % (side, t["name"]))
        if h and a and h["id"] == a["id"]:
            flags.append("SAME_TEAM")
        ctx.log(head + (" | FLAGS: " + " ; ".join(flags) if flags else ""))
        for fl in flags:
            if not fl.startswith("MULTI_LEAGUE"):
                findings.append("fixture %s (%s, %s, %s): %s\n    home: %s\n    away: %s" % (
                    f["id"], c.get("name"), w.comp_kind(c), f["kickoff_at"], fl, w.desc(h), w.desc(a)))
    ctx.log("AUDIT: %d fixtures in the window, %d teams, %d findings, %d notes" % (len(w.recent), len(w.teams), len(findings), len(notes)))
    for x in findings:
        ctx.log("FINDING " + x)
    for x in notes:
        ctx.log("NOTE " + x)
    return findings


# ------------------------------------------------------------------------------------------------ repair
def _has_bets(s, fixture_id):
    return bool(s.select("bet_legs", {"fixture_id": "eq.%s" % fixture_id, "limit": "1", "select": "fixture_id"}))


def plan_repair(ctx, teams, ev_names):
    """Pure planning, select only. Returns a list of action dicts, in the order they would be applied. Rules:
    A. a team with a football_data_id whose odds_api_name is unrelated to its name: clear the name, and re-point its
       odds-created fixtures (no football_data_id) to the team that name belongs to;
    B. a fixture whose team flag disagrees with the competition kind: if the team plays only in competitions of the
       fixture's kind its FLAG is wrong (set is_national); otherwise the fixture's TEAM is wrong (re-point);
    C. an odds_api_name held by two teams: keep it on the one it matches;
    D. a football-data fixture whose attached Odds API event has other team names: detach the event;
    then delete the snapshots and forecasts of every re-pointed or detached fixture (not when it has bets)."""
    s = ctx.store
    w = World(s, ctx.now(), 100000)
    plan, touched, cleared, flagged, repointed = [], {}, set(), set(), set()

    def fx_label(f):
        c = w.comps.get(f["competition_id"], {})
        return "fixture %s (%s, %s, %s)" % (f["id"], c.get("name"), w.comp_kind(c), f["kickoff_at"])

    teams.rows = [dict(r) for r in teams.rows]          # planning must not touch the live rows

    def target(name, national):
        for r in teams.rows:                           # a name that the plan clears no longer identifies its old holder
            if r["id"] in cleared:
                r["odds_api_name"] = None
        t = teams.find(name, odds_name=name, national=national)
        return ({"id": t["id"], "name": t["name"]} if t else None), name, national

    # A
    for t in sorted(w.teams.values(), key=lambda x: x["id"]):
        n = t.get("odds_api_name")
        if n and t.get("football_data_id") is not None and not same_name(t["name"], n):
            plan.append({"action": "clear_odds_name", "team": t["id"], "team_name": t["name"], "odds_api_name": n,
                         "why": "unrelated to the team's name"})
            cleared.add(t["id"])
            home_leagues = {c["id"] for f, c in w.appear.get(t["id"], []) if c and w.comp_kind(c) == "league" and f.get("football_data_id") is not None}
            for f, c in w.appear.get(t["id"], []):
                if f.get("football_data_id") is None:
                    col = "home_team_id" if f["home_team_id"] == t["id"] else "away_team_id"
                    evn = ev_names.get(f.get("odds_api_id"))
                    if evn:                        # the event names decide
                        if same_name(t["name"], evn[0 if col == "home_team_id" else 1]):
                            continue
                    elif w.comp_kind(c) == "league":
                        if c["id"] in home_leagues:
                            continue
                    elif bool(t.get("is_national")) != w.expects_national(c):
                        pass                       # a club in a national-team competition (or the reverse) is certainly wrong
                    else:                          # a cup: cannot tell without the event
                        plan.append({"action": "unresolved", "fixture": f["id"], "label": fx_label(f), "side": col[:4], "team": t["id"],
                                     "team_name": t["name"], "why": "odds-created fixture in a cup; re-run with Odds API events to decide"})
                        continue
                    to, tname, nat = target(n, w.expects_national(c))
                    plan.append({"action": "repoint_fixture", "fixture": f["id"], "label": fx_label(f), "side": col[:4], "from": t["id"],
                                 "from_name": t["name"], "to": to["id"] if to else None, "to_name": tname,
                                 "to_kind": "national" if nat else "club", "new_team": to is None, "why": "rule A"})
                    repointed.add((f["id"], col))
                    touched[f["id"]] = f
    # B
    for f in w.all_fixtures:
        c = w.comps.get(f["competition_id"])
        if not c:
            continue
        for col, idx in (("home_team_id", 0), ("away_team_id", 1)):
            t = w.teams.get(f[col])
            if t is None or (f["id"], col) in repointed or bool(t.get("is_national")) == w.expects_national(c):
                continue
            want = w.expects_national(c)
            kinds = {w.expects_national(cc) for _, cc in w.appear.get(t["id"], [])}
            if kinds == {want}:
                if t["id"] not in flagged:
                    plan.append({"action": "set_flag", "team": t["id"], "team_name": t["name"], "is_national_from": bool(t.get("is_national")),
                                 "is_national_to": want, "plays_in": sorted(w.plays_in(t["id"])), "why": "rule B: plays only in %s competitions" % ("national" if want else "club")})
                    flagged.add(t["id"])
                continue
            ev = ev_names.get(f.get("odds_api_id"))
            true_name = (ev[idx] if ev else None) or t.get("odds_api_name")
            if not true_name:
                plan.append({"action": "unresolved", "fixture": f["id"], "label": fx_label(f), "side": col[:4], "team": t["id"], "team_name": t["name"],
                             "why": "wrong team but no event or odds name to find the right one"})
                continue
            to, tname, nat = target(true_name, want)
            plan.append({"action": "repoint_fixture", "fixture": f["id"], "label": fx_label(f), "side": col[:4], "from": t["id"], "from_name": t["name"],
                         "to": to["id"] if to else None, "to_name": tname, "to_kind": "national" if nat else "club", "new_team": to is None,
                         "why": "rule B: team also plays in %s competitions" % ("club" if want else "national-team")})
            repointed.add((f["id"], col))
            touched[f["id"]] = f
            if t["id"] not in cleared and t.get("odds_api_name") and not same_name(t["name"], t["odds_api_name"]):
                plan.append({"action": "clear_odds_name", "team": t["id"], "team_name": t["name"], "odds_api_name": t["odds_api_name"], "why": "unrelated"})
                cleared.add(t["id"])
    # E. an odds-created fixture in a domestic league whose team has football-data fixtures only in other leagues
    def fd_leagues(tid):
        return {c["id"] for f, c in w.appear.get(tid, []) if c and w.comp_kind(c) == "league" and f.get("football_data_id") is not None}
    for f in w.all_fixtures:
        c = w.comps.get(f["competition_id"])
        if not c or w.comp_kind(c) != "league" or f.get("football_data_id") is not None:
            continue
        ev = ev_names.get(f.get("odds_api_id"))
        for col, idx in (("home_team_id", 0), ("away_team_id", 1)):
            t = w.teams.get(f[col])
            if t is None or (f["id"], col) in repointed or t.get("football_data_id") is None:
                continue
            fl = fd_leagues(t["id"])
            if not fl or c["id"] in fl:
                continue
            if ev and same_name(t["name"], ev[idx]):
                continue
            side = col[:4]
            if not ev:
                plan.append({"action": "unresolved", "fixture": f["id"], "label": fx_label(f), "side": side, "team": t["id"], "team_name": t["name"],
                             "why": "%s team '%s' (fd %s) plays in other leagues only, but the Odds API event %s was not in the events list. Manual action: "
                                    "run repair --plan-only with ODDS_API_KEY set (the /events call is free) while the match is still upcoming; or set fixtures.%s_team_id "
                                    "of fixture %s to the team named on that event (create it as a club with odds_api_name = the event name if it does not exist)"
                                    % (side, t["name"], t["football_data_id"], f.get("odds_api_id"), side, f["id"])})
                continue
            to, tname, nat = target(ev[idx], False)
            plan.append({"action": "repoint_fixture", "fixture": f["id"], "label": fx_label(f), "side": side, "from": t["id"], "from_name": t["name"],
                         "to": to["id"] if to else None, "to_name": tname, "to_kind": "club", "new_team": to is None,
                         "why": "rule E: '%s' plays in other leagues only; the Odds API event says '%s'" % (t["name"], ev[idx])})
            repointed.add((f["id"], col))
            touched[f["id"]] = f
    # C
    held = {}
    for t in w.teams.values():
        if t.get("odds_api_name") and t["id"] not in cleared:
            held.setdefault(t["odds_api_name"], []).append(t)
    for name, ts in held.items():
        if len(ts) > 1:
            good = [t for t in ts if same_name(t["name"], name)] or ts[:1]
            for t in ts:
                if t is not good[0]:
                    plan.append({"action": "clear_odds_name", "team": t["id"], "team_name": t["name"], "odds_api_name": name, "why": "shared with another team"})
                    cleared.add(t["id"])
    # D
    for f in w.all_fixtures:
        c = w.comps.get(f["competition_id"])
        ev = ev_names.get(f.get("odds_api_id"))
        if c and c.get("football_data_code") and ev and f.get("football_data_id") is not None:
            h, a = w.teams.get(f["home_team_id"]), w.teams.get(f["away_team_id"])
            if h and a and not (same_name(h["name"], ev[0]) and same_name(a["name"], ev[1])):
                plan.append({"action": "detach_event", "fixture": f["id"], "label": fx_label(f), "event": f["odds_api_id"], "event_names": list(ev)})
                touched[f["id"]] = f
    # a fixture with bets is never changed: the bet legs point at it (QA L-5). Re-point and detach become manual lines.
    with_bets = {fid for fid in {a["fixture"] for a in plan if a["action"] in ("repoint_fixture", "detach_event")} if _has_bets(s, fid)}
    for i, a in enumerate(plan):
        if a["action"] in ("repoint_fixture", "detach_event") and a["fixture"] in with_bets:
            plan[i] = {"action": "manual_has_bets", "fixture": a["fixture"], "label": a["label"], "intended": dict(a)}
    for fid in with_bets:
        touched.pop(fid, None)
    # deletions for touched fixtures
    for fid, f in sorted(touched.items()):
        nf = len(s.select("forecasts", {"fixture_id": "eq.%s" % fid, "select": "id"}))
        ns = len(s.select("odds_snapshots", {"fixture_id": "eq.%s" % fid, "select": "id"}))
        plan.append({"action": "delete_derived", "fixture": fid, "label": fx_label(f), "forecasts": nf, "snapshots": ns})
    return plan


def format_plan(plan):
    out = []
    for i, a in enumerate(plan, 1):
        k = a["action"]
        if k == "set_flag":
            out.append("PLAN %d set_flag      team %s '%s': is_national %s -> %s (%s)  [%s]" % (i, a["team"], a["team_name"], a["is_national_from"], a["is_national_to"], "; ".join(a["plays_in"]), a["why"]))
        elif k == "clear_odds_name":
            out.append("PLAN %d clear_odds    team %s '%s': odds_api_name '%s' -> NULL  [%s]" % (i, a["team"], a["team_name"], a["odds_api_name"], a["why"]))
        elif k == "repoint_fixture":
            out.append("PLAN %d repoint       %s %s team: %s '%s' -> %s '%s' [%s]%s  [%s]" % (
                i, a["label"], a["side"], a["from"], a["from_name"], a["to"] if a["to"] else "NEW", a["to_name"], a["to_kind"],
                " (team row will be created)" if a["new_team"] else "", a["why"]))
        elif k == "detach_event":
            out.append("PLAN %d detach_event  %s: Odds API event %s (%s) -> NULL" % (i, a["label"], a["event"], " v ".join(a["event_names"])))
        elif k == "delete_derived":
            out.append("PLAN %d delete_derived %s: %d forecasts, %d odds snapshots, then forecasts are regenerated" % (i, a["label"], a["forecasts"], a["snapshots"]))
        elif k == "manual_has_bets":
            x = a["intended"]
            what = ("%s team %s '%s' -> %s '%s'" % (x["side"], x["from"], x["from_name"], x["to"] if x["to"] else "NEW", x["to_name"])
                    if x["action"] == "repoint_fixture" else "Odds API event %s -> NULL" % x["event"])
            out.append("PLAN %d MANUAL        %s has bets, so it is NOT changed. Intended change: %s. Decide by hand (the bets stay on this fixture)" % (i, a["label"], what))
        elif k == "skip_has_bets":
            out.append("PLAN %d SKIP          %s has bet legs: forecasts and snapshots are kept" % (i, a["label"]))
        elif k == "unresolved":
            out.append("PLAN %d UNRESOLVED    %s %s team %s '%s': %s (nothing is changed)" % (i, a["label"], a["side"], a["team"], a["team_name"], a["why"]))
    return out


def summarise(plan):
    c = {}
    for a in plan:
        c[a["action"]] = c.get(a["action"], 0) + 1
    return "PLAN SUMMARY: %s" % (", ".join("%s=%d" % kv for kv in sorted(c.items())) or "nothing to change")


def repair(ctx, teams_cls, plan_only=False):
    """Print the plan; unless plan_only, apply it. -> record dict (also stored in job_runs.detail by the caller)."""
    s = ctx.store
    ev_names = {}
    if ctx.odds is not None:
        comps = s.select("competitions", {})
        for sport in sorted({c["odds_api_sport_key"] for c in comps if c.get("odds_api_sport_key")}):
            try:
                for e in ctx.odds.events(sport):
                    ev_names[e["id"]] = (e["home"], e["away"])
            except Exception as e:
                ctx.log("repair: events %s unavailable: %s" % (sport, e))
    teams = teams_cls(s)
    plan = plan_repair(ctx, teams, ev_names)
    for line in format_plan(plan):
        ctx.log(line)
    ctx.log(summarise(plan))
    rec = {"plan": plan, "applied": not plan_only, "regenerated_for": [], "deleted_forecasts": 0, "deleted_snapshots": 0,
           "repointed": [a["fixture"] for a in plan if a["action"] == "repoint_fixture"],
           "odds_name_cleared": [a["team"] for a in plan if a["action"] == "clear_odds_name"],
           "flags_set": [a["team"] for a in plan if a["action"] == "set_flag"]}
    if plan_only:
        ctx.log("PLAN ONLY: nothing was written")
        return rec
    w_comps = {c["id"]: c for c in s.select("competitions", {})}
    for a in plan:                                   # phase 1: flags and cleared names
        if a["action"] == "set_flag":
            s.update("teams", {"id": "eq.%s" % a["team"]}, {"is_national": a["is_national_to"]})
        elif a["action"] == "clear_odds_name":
            s.update("teams", {"id": "eq.%s" % a["team"]}, {"odds_api_name": None})
    teams = teams_cls(s)                             # reload so new lookups see phase 1
    for a in plan:                                   # phase 2: re-point
        if a["action"] == "repoint_fixture":
            nat = a["to_kind"] == "national"
            t = teams.get_or_create(a["to_name"], odds_name=a["to_name"], national=nat)
            s.update("fixtures", {"id": "eq.%s" % a["fixture"]}, {a["side"] + "_team_id": t["id"]})
        elif a["action"] == "detach_event":
            s.update("fixtures", {"id": "eq.%s" % a["fixture"]}, {"odds_api_id": None})
    dd = [a for a in plan if a["action"] == "delete_derived"]
    for a in dd:                                     # phase 3a: forecasts first (deleting a snapshot sets forecasts.odds_snapshot_id to null,
        rec["deleted_forecasts"] += len(s.delete("forecasts", {"fixture_id": "eq.%s" % a["fixture"]}))   # which the immutability guard refuses)
    for a in dd:                                     # phase 3b: then snapshots
        rec["deleted_snapshots"] += len(s.delete("odds_snapshots", {"fixture_id": "eq.%s" % a["fixture"]}))
        rec["regenerated_for"].append(a["fixture"])
    ctx.log("repair applied: %d forecasts and %d snapshots deleted for %d fixtures" % (
        rec["deleted_forecasts"], rec["deleted_snapshots"], len(rec["regenerated_for"])))
    return rec
