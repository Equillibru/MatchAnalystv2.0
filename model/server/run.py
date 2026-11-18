"""Entry point: python3 -I model/server/run.py {ingest|forecast|all|results|backfill} [--dry-run] [--full] [--from=DATE --to=DATE]

Live mode reads SUPABASE_URL and SUPABASE_SERVICE_ROLE_KEY (required) and FOOTBALL_DATA_KEY, ODDS_API_KEY, API_FOOTBALL_KEY (optional:
a missing provider key skips that provider) from the environment. PRIMARY_SOURCE=api_football|legacy (default legacy) chooses which source leads the
scheduled ingest and results runs. Extra modes: apif-audit (read-only), apif-ingest [--only=fixtures|odds|results] (writes), apif-crests [--plan-only]
[--overwrite] (writes teams.image_url only). --dry-run reads no secret, calls no provider and no
database: it runs both jobs against hand-written sample responses and an in-memory store, then prints a summary.
"""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from server import apifjobs, jobs, offline, providers, seed, store, util  # noqa: E402
from server import apifootball  # noqa: E402

# UTC hours of the scheduled full runs (fixtures for every competition; football-data.org and Odds API /events are free).
# Was (5,) from the 8-a-day schedule; the 4-a-day schedule runs at 11:10 and 14:10, so 05 never matched and no scheduled run was full.
FULL_HOURS = (5, 11, 14)


def main(argv):
    args = [a for a in argv if not a.startswith("--")]
    flags = {a for a in argv if a.startswith("--")}
    what = args[0] if args else "all"
    opts = {a.split("=", 1)[0]: a.split("=", 1)[1] for a in flags if "=" in a}
    flags = {a for a in flags if "=" not in a}
    if what not in ("ingest", "forecast", "all", "results", "backfill", "audit", "repair", "crest-audit", "crests", "odds-audit", "apif-audit", "apif-ingest", "apif-crests") or flags - {"--dry-run", "--full", "--refetch-odds", "--plan-only", "--overwrite"} or set(opts) - {"--from", "--to", "--confirm", "--only", "--primary"}:
        print("usage: run.py {ingest|forecast|all|results|backfill|audit|repair|crest-audit|crests|odds-audit|apif-audit|apif-ingest|apif-crests} [--dry-run] [--full] [--from=D --to=D] [--confirm=repair] [--plan-only] [--refetch-odds] [--only=fixtures|odds|results] [--overwrite] [--primary=api_football|legacy]")
        return 2
    if what == "repair" and opts.get("--confirm") != "repair" and "--plan-only" not in flags:
        print("repair changes data: add --confirm=repair (run the audit and --plan-only first)")
        return 2
    primary = (opts.get("--primary") or ("" if "--dry-run" in flags else os.environ.get("PRIMARY_SOURCE", "")) or "legacy").strip().lower()
    if primary not in ("legacy", "api_football"):
        print("PRIMARY_SOURCE must be legacy or api_football (got an unknown value): using legacy")
        primary = "legacy"
    only = opts.get("--only", "all")
    if only not in ("all",) + apifjobs.PARTS:
        print("--only must be one of all, fixtures, odds, results")
        return 2
    engine, aliases = seed.load_engine()
    now = util.now_utc
    full = "--full" in flags or now().hour in FULL_HOURS
    if "--dry-run" in flags:
        http = offline.FakeHttp(now())
        st = store.MemoryStore(now)
        ctx = jobs.Ctx(st, now, providers.FootballData("dryrunkey", http.get, lambda s: None),
                       providers.OddsApi("dryrunkey", http.get, lambda s: None), engine, aliases, full=True,
                       apif=apifootball.Client("dryrunkey", http.get, lambda s: None, pace=0), primary="legacy")
        print("DRY RUN: sample provider data, in-memory database; no secret read, no network")
    else:
        url, key = os.environ.get("SUPABASE_URL", ""), os.environ.get("SUPABASE_SERVICE_ROLE_KEY", "")
        if not url or not key:
            print("SUPABASE_URL and SUPABASE_SERVICE_ROLE_KEY must be set (names only are printed, never values)")
            return 2
        fdk, oak, afk = os.environ.get("FOOTBALL_DATA_KEY", ""), os.environ.get("ODDS_API_KEY", ""), os.environ.get("API_FOOTBALL_KEY", "")
        for v in (url, key, fdk, oak, afk):
            util.SECRETS.add(v)
        st = store.SupabaseStore(url, key)
        ctx = jobs.Ctx(st, now, providers.FootballData(fdk) if fdk else None, providers.OddsApi(oak) if oak else None,
                       engine, aliases, full=full, primary=primary,
                       apif=apifjobs.make_client(afk, st, now()) if afk else None)
    ok = True
    ctx.dry = "--dry-run" in flags
    if "--dry-run" in flags and what in ("audit", "repair", "crest-audit", "crests", "odds-audit", "apif-audit", "apif-ingest", "apif-crests"):
        jobs.run_ingest(ctx)              # something to look at: the sample data (legacy path first: it is what the database holds today)
    if "--dry-run" in flags and primary == "api_football" and what in ("ingest", "all", "results"):
        jobs.run_ingest(ctx)              # legacy run first so the sample database holds fixtures, then the API-Football path on top
        ctx.primary = "api_football"
    if what == "apif-audit":
        ok = apifjobs.audit(ctx, probe_fn=(lambda u: {"skipped": "dry run, no network"}) if ctx.dry else jobs.crests.probe) and ok
    if what == "apif-ingest":
        ok = apifjobs.run_apif_ingest(ctx, apifjobs.PARTS if only == "all" else (only,)) and ok
    if what == "apif-crests":
        ok = apifjobs.run_apif_crests(ctx, "--plan-only" in flags, "--overwrite" in flags) and ok
    if what == "audit":
        ok = jobs.run_audit(ctx) and ok
    if what == "odds-audit":
        ok = jobs.run_odds_audit(ctx) and ok
    if what == "crest-audit":
        ok = jobs.run_crest_audit(ctx) and ok
    if what == "crests":
        ok = jobs.run_crests(ctx, "--plan-only" in flags)
    if what == "repair":
        ok = jobs.run_repair(ctx, "--refetch-odds" in flags, "--plan-only" in flags)
    if what == "backfill":
        d_from = opts.get("--from") or "2026-10-06"
        d_to = opts.get("--to") or now().strftime("%Y-%m-%d")
        ok = jobs.run_backfill(ctx, d_from, d_to)
    if what == "results":
        ok = jobs.run_results(ctx)
    if what in ("ingest", "all"):
        ok = jobs.run_ingest(ctx) and ok
    if what in ("forecast", "all"):
        ok = jobs.run_forecast(ctx) and ok
    if "--dry-run" in flags:
        t = st.t
        print("DRY RUN summary: " + ", ".join("%s=%d" % (k, len(v)) for k, v in sorted(t.items())))
        print("provider calls: %d (all to the in-process sample); primary source: %s" % (len(http.calls), ctx.primary))
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
