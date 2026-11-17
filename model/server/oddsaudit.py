"""odds-audit: read-only report on why bookmaker quotes may be missing. Selects only: no insert, update, delete or rpc, no provider
call (so no Odds API credits and no football-data.org request). Prints counts only, never keys or user data."""
import collections
import datetime as dt
import glob
import os
import re
import statistics

from . import governor, providers, seed, util

HOUR = dt.timedelta(hours=1)
DAY = dt.timedelta(days=1)
GOVERNOR_PLAN_MONTH = 440      # the planned monthly Odds API credits quoted by the owner (421-440)
SAMPLES = 10
MIGRATIONS = os.path.join(seed.ROOT, "backend", "supabase", "migrations")
TABLES_OF_INTEREST = ("odds_snapshots", "forecasts", "current_forecasts", "fixtures", "api_spend_log", "job_runs")


def _chunks(xs, n):
    for i in range(0, len(xs), n):
        yield xs[i:i + n]


def _stats(hours):
    if not hours:
        return "n/a"
    return "min %.1f / median %.1f / max %.1f" % (min(hours), statistics.median(hours), max(hours))


def has_markets(prices):
    """Which quote kinds a prices object holds. A key counts only when it holds a non-empty object."""
    p = prices if isinstance(prices, dict) else {}
    tg = p.get("total_goals")
    return {"1x2": bool(p.get("match_result")), "ou": bool(tg), "btts": bool(p.get("btts")), "dc": bool(p.get("double_chance"))}


def fetch_in(ctx, table, ids, params, size, warn):
    out = []
    for ch in _chunks(ids, size):
        rows = ctx.store.select(table, dict(params, fixture_id="in.(%s)" % ",".join(str(i) for i in ch)))
        if len(rows) >= 1000:
            warn.append("%s: a batch returned 1000 rows (server cap), counts may be low" % table)
        out.extend(rows)
    return out


def report_fixtures(ctx, log):
    now = ctx.now()
    until = now + 7 * DAY
    comps = {c["id"]: c for c in ctx.store.select("competitions", {"select": "id,name,odds_api_sport_key,football_data_code,is_active"})}
    tinfo = {t["id"]: t["name"] for t in ctx.store.select("teams", {"select": "id,name"})}
    rows = ctx.store.select("fixtures", {"kickoff_at": "gte." + util.iso(now), "select": "id,competition_id,home_team_id,away_team_id,kickoff_at,status,odds_api_id,football_data_id", "order": "kickoff_at.asc"})
    rows = [r for r in rows if util.parse_iso(r["kickoff_at"]) <= until and r["status"] == "scheduled"]
    log("window: scheduled fixtures kicking off between %s and %s UTC: %d" % (util.iso(now), util.iso(until), len(rows)))
    if len(rows) >= 1000:
        log("WARNING: 1000 fixture rows returned, the server cap; the report may be incomplete")
    ids = [r["id"] for r in rows]
    warn = []
    snaps = fetch_in(ctx, "odds_snapshots", ids, {"select": "id,fixture_id,source,bookmaker,prices,fetched_at,last_seen_at,basis", "order": "last_seen_at.desc"}, 40, warn)
    fcs = fetch_in(ctx, "current_forecasts", ids, {"select": "fixture_id,kind,basis,odds_snapshot_id"}, 100, warn)
    pv = ctx.store.select("model_params", {"order": "created_at.desc", "limit": "1", "select": "version,params"})
    fresh_h = float(((pv[0]["params"] if pv else {}) or {}).get("freshness_hours", 36))
    by_fx = collections.defaultdict(list)
    for s in snaps:
        by_fx[s["fixture_id"]].append(s)
    kinds_by_fx = collections.defaultdict(dict)
    for f in fcs:
        kinds_by_fx[f["fixture_id"]][f["kind"]] = f
    log("freshness limit used by the model and by betting: %.0f h (model_params %s); the app shows the newest market row whatever its age" % (fresh_h, pv[0]["version"] if pv else "none"))
    per = collections.defaultdict(list)
    for r in rows:
        per[r["competition_id"]].append(r)
    tot = collections.Counter()
    nodds = []
    for cid, fxs in sorted(per.items(), key=lambda kv: (comps.get(kv[0]) or {}).get("name") or ""):
        c = comps.get(cid) or {}
        cnt = collections.Counter()
        age_seen, age_fetched = [], []
        for f in fxs:
            ss = by_fx.get(f["id"], [])
            cnt["fixtures"] += 1
            cnt["with_odds_api_id"] += 1 if f.get("odds_api_id") else 0
            cnt["with_fd_id"] += 1 if f.get("football_data_id") else 0
            if ss:
                cnt["any_snapshot"] += 1
                kinds = collections.Counter()
                for s in ss:
                    for k, v in has_markets(s.get("prices")).items():
                        if v:
                            kinds[k] += 1
                for k in ("1x2", "ou", "btts", "dc"):
                    cnt[k] += 1 if kinds[k] else 0
                newest = max(ss, key=lambda s: s["last_seen_at"])
                a = (now - util.parse_iso(newest["last_seen_at"])) / HOUR
                age_seen.append(a)
                age_fetched.append((now - util.parse_iso(max(ss, key=lambda s: s["fetched_at"])["fetched_at"])) / HOUR)
                cnt["fresh"] += 1 if a <= fresh_h else 0
                cnt["stale"] += 1 if a > fresh_h else 0
                cnt["market_row"] += 1 if any(s["bookmaker"] == "market" for s in ss) else 0
                cnt["other_bookmaker_rows"] += 1 if any(s["bookmaker"] != "market" for s in ss) else 0
            else:
                nodds.append((c.get("name"), f))
            fk = kinds_by_fx.get(f["id"], {})
            for k in ("model", "market", "blend"):
                cnt["fc_" + k] += 1 if k in fk else 0
            bl = fk.get("blend")
            if bl:
                cnt["blend_basis_" + str(bl.get("basis"))] += 1
        log("")
        log("== %s (sport key %s, football-data code %s)" % (c.get("name"), c.get("odds_api_sport_key") or "-", c.get("football_data_code") or "-"))
        log("   fixtures %d | with an Odds API event id %d | with a football-data id %d" % (cnt["fixtures"], cnt["with_odds_api_id"], cnt["with_fd_id"]))
        log("   with >=1 odds_snapshots row %d | 1X2 %d | over/under %d | BTTS %d | double chance %d" % (cnt["any_snapshot"], cnt["1x2"], cnt["ou"], cnt["btts"], cnt["dc"]))
        log("   newest snapshot age in hours, by last_seen_at: %s | by fetched_at: %s" % (_stats(age_seen), _stats(age_fetched)))
        log("   newest snapshot within %.0f h: %d, older: %d | market row: %d, other-bookmaker rows: %d" % (fresh_h, cnt["fresh"], cnt["stale"], cnt["market_row"], cnt["other_bookmaker_rows"]))
        log("   forecasts in force: model %d | market %d | blend %d | blend basis: %s" % (cnt["fc_model"], cnt["fc_market"], cnt["fc_blend"], {k[12:]: v for k, v in cnt.items() if k.startswith("blend_basis_")}))
        tot.update(cnt)
    log("")
    log("TOTAL fixtures %d | any snapshot %d | 1X2 %d | O/U %d | BTTS %d | DC %d | no odds at all %d" % (
        tot["fixtures"], tot["any_snapshot"], tot["1x2"], tot["ou"], tot["btts"], tot["dc"], len(nodds)))
    log("TOTAL forecasts: model %d | market %d | blend %d" % (tot["fc_model"], tot["fc_market"], tot["fc_blend"]))
    log("")
    log("%d sample fixtures WITHOUT any odds (soonest first; id | competition | teams | kickoff UTC | odds_api_id set?)" % min(SAMPLES, len(nodds)))
    for name, f in sorted(nodds, key=lambda x: x[1]["kickoff_at"])[:SAMPLES]:
        log("   %s | %s | %s v %s | %s | %s" % (f["id"], name, tinfo.get(f["home_team_id"]), tinfo.get(f["away_team_id"]), f["kickoff_at"], "yes" if f.get("odds_api_id") else "NO"))
    for w in sorted(set(warn)):
        log("WARNING " + w)
    return comps


def report_spend(ctx, log, comps):
    now = ctx.now()
    start = now.replace(day=1, hour=0, minute=0, second=0, microsecond=0)
    log("")
    log("== api_spend_log, month from %s UTC" % util.iso(start))
    sport_of = {}
    for prov in ("the_odds_api", "football_data", "anthropic", "api_football"):
        rows = ctx.store.select("api_spend_log", {"provider": "eq." + prov, "created_at": "gte." + util.iso(start),
                                                  "select": "purpose,credits,credits_remaining,requests,created_at", "order": "created_at.desc", "limit": "1000"})
        capped = " (1000 rows, server cap: more exist)" if len(rows) >= 1000 else ""
        agg = collections.defaultdict(lambda: [0, 0, None])
        for r in rows:
            kind, _, sport = r["purpose"].partition(":")
            a = agg[(kind, sport)]
            a[0] += r.get("requests") or 1
            a[1] += r.get("credits") or 0
            if a[2] is None:
                a[2] = r["created_at"]
        log("%s: %d calls, %d credits%s" % (prov, sum(a[0] for a in agg.values()), sum(a[1] for a in agg.values()), capped))
        for (kind, sport), (n, cr, last) in sorted(agg.items()):
            age = (now - util.parse_iso(last)) / HOUR
            log("   %-10s %-42s calls %3d credits %4d last %s (%.1f h ago)" % (kind, sport, n, cr, last, age))
        if prov == "the_odds_api":
            used = sum(a[1] for a in agg.values())
            rem = next((r["credits_remaining"] for r in rows if r.get("credits_remaining") is not None), None)
            nxt = (start + dt.timedelta(days=32)).replace(day=1)
            days_total = (nxt - start).days
            days_left = max(1, (nxt - now).days)
            elapsed = (now - start) / DAY
            remaining = rem if rem is not None else providers.MONTHLY_CREDITS - used
            today = util.iso(now.replace(hour=0, minute=0, second=0, microsecond=0))
            spent_today = sum(r.get("credits") or 0 for r in rows if r["created_at"] >= today)
            log("   credits used this month (sum of credits column): %d | provider-reported remaining: %s | governor remaining: %d" % (used, rem, remaining))
            log("   governor plan %d a month: pro-rata at day %.1f of %d = %.0f credits; actual %d" % (GOVERNOR_PLAN_MONTH, elapsed, days_total, GOVERNOR_PLAN_MONTH * elapsed / days_total, used))
            log("   allowance today = (remaining - reserve %d) / days left %d = %.1f; x1.5 cap = %.1f; spent today %d; one odds call costs %d" % (
                governor.RESERVE, days_left, max(0.0, (remaining - governor.RESERVE) / days_left), max(0.0, (remaining - governor.RESERVE) / days_left) * 1.5, spent_today, governor.COST_ODDS))
            if remaining - governor.COST_ODDS < governor.RESERVE:
                log("   FINDING: remaining is under the reserve of %d: the governor makes NO odds calls (scores only)" % governor.RESERVE)
    log("   active sport keys with no odds call this month: %s" % (sorted(
        c["odds_api_sport_key"] for c in comps.values() if c.get("odds_api_sport_key") and c.get("is_active")
        and not any(r for r in ctx.store.select("api_spend_log", {"provider": "eq.the_odds_api", "purpose": "eq.odds:" + c["odds_api_sport_key"],
                                                                 "created_at": "gte." + util.iso(start), "limit": "1", "select": "id"}))) or "none"))


def report_jobs(ctx, log):
    log("")
    log("== last 5 ingest job_runs (newest first)")
    keys = ("events_listed", "odds_calls", "scores_calls", "snapshots_new", "events_attached", "events_unmatched", "events_unsafe_teams", "odds_errors", "events_errors",
            "fd_calls", "fd_errors", "fixtures_new", "closing_no_odds", "closing_marked")
    for r in ctx.store.select("job_runs", {"job": "eq.ingest", "order": "started_at.desc", "limit": "5", "select": "id,started_at,finished_at,ok,detail"}):
        d = r.get("detail") or {}
        log("   #%s %s ok=%s | %s" % (r["id"], r["started_at"], r.get("ok"), ", ".join("%s=%s" % (k, d.get(k, 0)) for k in keys)))
        if d.get("error"):
            log("      error: %s" % str(d["error"])[:300])
        extra = {k: v for k, v in d.items() if k not in keys and k != "error"}
        if extra:
            log("      other counters: %s" % extra)
    log("   (job_runs does not keep log lines; the Actions log of each run has 'odds plan: N calls chosen of X odds + Y scores candidates')")


def migration_text(log):
    """What the migrations in this repo declare for client reads. This is the declared state, not a query of the live database."""
    log("")
    log("== client read access to quotes, as DECLARED by backend/supabase/migrations (text only; no data read)")
    stmts = []
    for path in sorted(glob.glob(os.path.join(MIGRATIONS, "*.sql"))):
        try:
            sql = open(path, encoding="utf-8").read()
        except OSError:
            continue
        sql = re.sub(r"--[^\n]*", "", sql)
        for st in sql.split(";"):
            s = " ".join(st.split())
            low = s.lower()
            if not any(t in low for t in TABLES_OF_INTEREST[:4]):
                continue
            if re.match(r"(create|alter|drop) policy", low) or re.match(r"grant select", low) or re.match(r"revoke", low) \
                    or re.match(r"alter table public\.(odds_snapshots|forecasts|fixtures) (enable|force|disable) row level", low) \
                    or re.match(r"create (or replace )?view public\.current_forecasts", low):
                stmts.append((os.path.basename(path), s))
    for name, s in stmts:
        if "revoke all on all" in s.lower() or "odds_snapshots" in s or "forecasts" in s or "fixtures" in s:
            log("   [%s] %s" % (name, s[:600]))
    log("   reading: authenticated has SELECT on odds_snapshots and RLS policy odds_snapshots_read is USING (true) = every signed-in user reads every row; "
        "anon has no grant (cannot read). The view current_forecasts is security_invoker, so it applies the forecasts policy (kind <> 'shadow'). "
        "Under these declarations RLS does not hide quotes from signed-in users.")
    log("   The live policies cannot be read through the REST API (pg_catalog is not exposed). To confirm the live database matches, run in the Supabase SQL editor:")
    log("   select tablename, policyname, roles, cmd, qual from pg_policies where tablename in ('odds_snapshots','forecasts','fixtures');")
    log("   select grantee, table_name, privilege_type from information_schema.role_table_grants where table_schema='public' and table_name in ('odds_snapshots','forecasts','current_forecasts','fixtures') and grantee in ('anon','authenticated');")


def audit(ctx):
    """Read-only. -> True."""
    log = ctx.log
    log("odds-audit: read-only; selects only, no database write, no provider call, no Odds API credit")
    log("now: %s" % util.iso(ctx.now()))
    comps = report_fixtures(ctx, log)
    report_spend(ctx, log, comps)
    report_jobs(ctx, log)
    migration_text(log)
    log("")
    log("RESULT odds-audit finished (nothing was written)")
    return True
