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


# ------------------------------------------------------------------------------------------------ audit
def audit(ctx, since_days=120):
    """Read-only. Logs one line per fixture and a list of findings. -> list of finding strings."""
    s = ctx.store
    comps = {c["id"]: c for c in s.select("competitions", {})}
    teams = {t["id"]: t for t in s.select("teams", {"select": "*"})}
    now = ctx.now()
    fixtures = [f for f in s.select("fixtures", {"kickoff_at": "gte." + util.iso(now - __import__("datetime").timedelta(days=since_days)),
                                                  "order": "kickoff_at.asc", "select": "*"})]
    findings, notes = [], []

    def desc(t):
        return "%s [id %s, fd %s, odds '%s', %s]" % (t["name"], t["id"], t.get("football_data_id"), t.get("odds_api_name"),
                                                      "NATIONAL" if t.get("is_national") else "club")
    shared = {}
    for t in teams.values():
        if t.get("odds_api_name"):
            shared.setdefault(t["odds_api_name"], []).append(t["id"])
    for name, ids in sorted(shared.items()):
        if len(ids) > 1:
            findings.append("ODDS_NAME_SHARED: odds_api_name '%s' is held by teams %s" % (name, ids))
    for t in teams.values():
        if t.get("odds_api_name") and not same_name(t["name"], t["odds_api_name"]):
            findings.append("ODDS_NAME_UNRELATED: team %s has odds_api_name '%s'" % (desc(t), t["odds_api_name"]))
    tl = sorted(teams.values(), key=lambda x: x["id"])
    for i, a in enumerate(tl):
        for b in tl[i + 1:]:
            if near_names(a["name"], b["name"]):
                if bool(a.get("is_national")) != bool(b.get("is_national")):
                    notes.append("NEAR_NAMES (national v club, kept apart on purpose): %s  ~  %s" % (desc(a), desc(b)))
                else:
                    findings.append("POSSIBLE_DUPLICATE: %s  ~  %s" % (desc(a), desc(b)))
    for f in fixtures:
        c = comps.get(f["competition_id"], {})
        ck = "international" if c.get("is_international") else "club"
        h, a = teams.get(f["home_team_id"]), teams.get(f["away_team_id"])
        flags = []
        for side, t in (("home", h), ("away", a)):
            if t is None:
                flags.append("MISSING_TEAM(%s)" % side)
            elif bool(t.get("is_national")) != bool(c.get("is_international")):
                flags.append("KIND_MISMATCH(%s is %s in a %s competition)" % (side, kind(t.get("is_national")), ck))
        if h and a and h["id"] == a["id"]:
            flags.append("SAME_TEAM")
        ctx.log("fixture %s | %s | %s | %s (%s) | home %s | away %s | fd %s odds '%s'%s" % (
            f["id"], f["status"], f["kickoff_at"], c.get("name"), ck, desc(h) if h else None, desc(a) if a else None,
            f.get("football_data_id"), f.get("odds_api_id"), " | FLAGS: " + "; ".join(flags) if flags else ""))
        for fl in flags:
            findings.append("fixture %s (%s): %s" % (f["id"], c.get("name"), fl))
    ctx.log("AUDIT: %d fixtures, %d teams, %d findings, %d notes" % (len(fixtures), len(teams), len(findings), len(notes)))
    for x in findings:
        ctx.log("FINDING " + x)
    for x in notes:
        ctx.log("NOTE " + x)
    return findings


# ------------------------------------------------------------------------------------------------ repair
def _has_bets(s, fixture_id):
    return bool(s.select("bet_legs", {"fixture_id": "eq.%s" % fixture_id, "limit": "1", "select": "fixture_id"}))


def repair(ctx, teams_cls, refetch_odds=False, since_days=120):
    """Fix team rows and fixtures, delete and regenerate the affected fixtures' snapshots and forecasts.
    Never touches a fixture that has bets (reported instead). -> dict record, also stored in job_runs.detail."""
    import datetime as dt
    s, now = ctx.store, ctx.now()
    comps = {c["id"]: c for c in s.select("competitions", {})}
    teams = teams_cls(s)
    fixtures = s.select("fixtures", {"kickoff_at": "gte." + util.iso(now - dt.timedelta(days=since_days)), "select": "*"})
    rec = {"repointed": [], "odds_name_cleared": [], "detached_events": [], "skipped_no_name": [], "skipped_bets": [],
           "deleted_forecasts": 0, "deleted_snapshots": 0, "regenerated_for": []}
    # true names from the free events lists, when an Odds API key is available
    ev_names = {}
    if ctx.odds is not None:
        for sport in sorted({c["odds_api_sport_key"] for c in comps.values() if c.get("odds_api_sport_key")}):
            try:
                for e in ctx.odds.events(sport):
                    ev_names[e["id"]] = (e["home"], e["away"])
            except Exception as e:
                ctx.log("repair: events %s unavailable: %s" % (sport, e))
    byid = {t["id"]: t for t in teams.rows}
    full = {t["id"]: t for t in s.select("teams", {"select": "*"})}
    affected = set()

    def clear_odds_name(t, why):
        if t.get("odds_api_name"):
            rec["odds_name_cleared"].append({"team": t["id"], "name": t["name"], "odds_api_name": t["odds_api_name"], "why": why})
            s.update("teams", {"id": "eq.%s" % t["id"]}, {"odds_api_name": None})
            t["odds_api_name"] = None
            for r in teams.rows:
                if r["id"] == t["id"]:
                    r["odds_api_name"] = None

    # 1. fixtures whose team has the wrong kind: re-point to the right team, named by the event or the stored Odds API name
    for f in fixtures:
        c = comps.get(f["competition_id"])
        if not c:
            continue
        ev = ev_names.get(f.get("odds_api_id"))
        for col, idx in (("home_team_id", 0), ("away_team_id", 1)):
            t = full.get(f[col])
            if t is None or bool(t.get("is_national")) == bool(c.get("is_international")):
                continue
            true_name = (ev[idx] if ev else None) or t.get("odds_api_name")
            if not true_name:
                rec["skipped_no_name"].append({"fixture": f["id"], "team": t["id"]})
                continue
            new = teams.get_or_create(true_name, odds_name=true_name, national=bool(c.get("is_international")))
            if new["id"] != f[col]:
                s.update("fixtures", {"id": "eq.%s" % f["id"]}, {col: new["id"]})
                rec["repointed"].append({"fixture": f["id"], "side": col[:4], "from": t["id"], "to": new["id"], "name": true_name})
                f[col] = new["id"]
                affected.add(f["id"])
    full = {t["id"]: t for t in s.select("teams", {"select": "*"})}
    # 2. odds_api_name that does not belong to the team, or is shared: clear it; fixtures of that team are affected
    by_name = {}
    for t in full.values():
        if t.get("odds_api_name"):
            by_name.setdefault(t["odds_api_name"], []).append(t)
    for name, ts in by_name.items():
        good = [t for t in ts if same_name(t["name"], name)]
        for t in ts:
            if t not in good or len(good) > 1 and t is not good[0]:
                clear_odds_name(t, "unrelated" if t not in good else "shared")
                for f in fixtures:
                    if t["id"] in (f["home_team_id"], f["away_team_id"]):
                        affected.add(f["id"])
    # 3. fixtures of competitions with a football-data code whose attached Odds API event has other names: detach the event
    for f in fixtures:
        c = comps.get(f["competition_id"])
        ev = ev_names.get(f.get("odds_api_id"))
        if c and c.get("football_data_code") and ev:
            h, a = full.get(f["home_team_id"]), full.get(f["away_team_id"])
            if h and a and not (same_name(h["name"], ev[0]) and same_name(a["name"], ev[1])):
                s.update("fixtures", {"id": "eq.%s" % f["id"]}, {"odds_api_id": None})
                rec["detached_events"].append({"fixture": f["id"], "event": f["odds_api_id"], "event_names": list(ev)})
                f["odds_api_id"] = None
                affected.add(f["id"])
    # 4. delete the affected fixtures' snapshots and forecasts (not when bets reference them), then regenerate
    for fid in sorted(affected):
        if _has_bets(s, fid):
            rec["skipped_bets"].append(fid)
            continue
        rec["deleted_forecasts"] += len(s.delete("forecasts", {"fixture_id": "eq.%s" % fid}))
        rec["deleted_snapshots"] += len(s.delete("odds_snapshots", {"fixture_id": "eq.%s" % fid}))
        rec["regenerated_for"].append(fid)
    rec["affected_fixtures"] = sorted(affected)
    ctx.log("repair: %s" % {k: (len(v) if isinstance(v, list) else v) for k, v in rec.items()})
    return rec
