"""Entry point: python3 -I model/server/run.py {ingest|forecast|all} [--dry-run] [--full]

Live mode reads SUPABASE_URL and SUPABASE_SERVICE_ROLE_KEY (required) and FOOTBALL_DATA_KEY, ODDS_API_KEY (optional:
a missing provider key skips that provider) from the environment. --dry-run reads no secret, calls no provider and no
database: it runs both jobs against hand-written sample responses and an in-memory store, then prints a summary.
"""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from server import jobs, offline, providers, seed, store, util  # noqa: E402


def main(argv):
    args = [a for a in argv if not a.startswith("--")]
    flags = {a for a in argv if a.startswith("--")}
    what = args[0] if args else "all"
    if what not in ("ingest", "forecast", "all") or flags - {"--dry-run", "--full"}:
        print("usage: run.py {ingest|forecast|all} [--dry-run] [--full]")
        return 2
    engine, aliases = seed.load_engine()
    now = util.now_utc
    full = "--full" in flags or now().hour == 5
    if "--dry-run" in flags:
        http = offline.FakeHttp(now())
        st = store.MemoryStore(now)
        ctx = jobs.Ctx(st, now, providers.FootballData("dryrunkey", http.get, lambda s: None),
                       providers.OddsApi("dryrunkey", http.get, lambda s: None), engine, aliases, full=True)
        print("DRY RUN: sample provider data, in-memory database; no secret read, no network")
    else:
        url, key = os.environ.get("SUPABASE_URL", ""), os.environ.get("SUPABASE_SERVICE_ROLE_KEY", "")
        if not url or not key:
            print("SUPABASE_URL and SUPABASE_SERVICE_ROLE_KEY must be set (names only are printed, never values)")
            return 2
        fdk, oak = os.environ.get("FOOTBALL_DATA_KEY", ""), os.environ.get("ODDS_API_KEY", "")
        for v in (url, key, fdk, oak):
            util.SECRETS.add(v)
        st = store.SupabaseStore(url, key)
        ctx = jobs.Ctx(st, now, providers.FootballData(fdk) if fdk else None, providers.OddsApi(oak) if oak else None,
                       engine, aliases, full=full)
    ok = True
    if what in ("ingest", "all"):
        ok = jobs.run_ingest(ctx) and ok
    if what in ("forecast", "all"):
        ok = jobs.run_forecast(ctx) and ok
    if "--dry-run" in flags:
        t = st.t
        print("DRY RUN summary: " + ", ".join("%s=%d" % (k, len(v)) for k, v in sorted(t.items())))
        print("provider calls: %d (all to the in-process sample)" % len(http.calls))
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
