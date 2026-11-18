"""Club badges and national flags: read-only audit and a refresh that fills teams.image_url without spending Odds credits.
The app (BadgeUrls.kt) loads only https images from crests.football-data.org with a png/svg/jpg/jpeg/webp path, URL <= 300 chars.
The job accepts more hosts (upload.wikimedia.org, media.api-sports.io, see jobs.safe_crest); a URL on those hosts is stored but the app shows
initials until the app's BadgeUrls.ALLOWED_HOSTS lists the host. When Mobile ships that, add the host to APP_HOSTS below (one line) and
refresh_apif(overwrite=True) can move every team to the API-Football image.
Provider calls here go to football-data.org only (free plan, paced). The audit also does one HEAD or GET per crest host."""
import collections
import datetime as dt
import json
import os
import sys
import urllib.parse
import urllib.request

from . import seed, util

sys.path.insert(0, os.path.join(seed.ROOT, "tools", "ml", "src"))
from normalize import normalize  # noqa: E402

APP_HOSTS = ("crests.football-data.org",)
APP_EXT = ("png", "svg", "jpg", "jpeg", "webp")
APP_MAX_LEN = 300
PROBE_HOSTS = ("crests.football-data.org", "upload.wikimedia.org", "media.api-sports.io")     # the only hosts the audit may contact
EXTRA_NATIONAL_CODES = ("WC", "EC")      # football-data.org national-team competitions on the free plan (may answer 403)
UA = "BetAnalystCrestAudit/1.0"


def ext_of(url):
    try:
        last = urllib.parse.urlsplit(url).path.rsplit("/", 1)[-1]
    except ValueError:
        return ""
    return last.rsplit(".", 1)[-1].lower() if "." in last else ""


def host_of(url):
    try:
        return (urllib.parse.urlsplit(url).hostname or "").lower()
    except ValueError:
        return ""


def app_verdict(url):
    """Why the app would show initials for this stored URL, or 'ok' (mirrors BadgeUrls.accept)."""
    if not url or not str(url).strip():
        return "null"
    u = str(url).strip()
    if len(u) > APP_MAX_LEN:
        return "too_long"
    try:
        p = urllib.parse.urlsplit(u)
        port = p.port
    except ValueError:
        return "malformed"
    if p.scheme != "https":
        return "not_https"
    if (p.hostname or "").lower() not in APP_HOSTS or port not in (None, 443) or p.username or p.password:
        return "host_rejected"
    return "ok" if ext_of(u) in APP_EXT else "ext_rejected"


# ------------------------------------------------------------------------------------------------ payload parsers
def parse_fd_teams(body):
    """/competitions/{code}/teams -> [{fd_id, name, crest, area}]"""
    return [{"fd_id": t.get("id"), "name": t.get("name") or t.get("shortName"), "crest": t.get("crest"),
             "area": (t.get("area") or {}).get("name")} for t in json.loads(body).get("teams", []) if t.get("id")]


def parse_fd_areas(body):
    """/areas -> [{id, name, code, flag}]"""
    return [{"id": a.get("id"), "name": a.get("name"), "code": a.get("countryCode"), "flag": a.get("flag")}
            for a in json.loads(body).get("areas", []) if a.get("name")]


# ------------------------------------------------------------------------------------------------ HTTP probe (crest hosts only)
def probe(url, timeout=20):
    """One HEAD (GET with at most 2 MB read if HEAD is refused) to an allow-listed crest host. -> dict for the log."""
    h = host_of(url)
    if h not in PROBE_HOSTS:
        return {"skipped": "host %s is not a crest host" % (h or "none")}
    out = {}
    for method in ("HEAD", "GET"):
        req = urllib.request.Request(url, headers={"User-Agent": UA, "Accept": "image/*"}, method=method)
        try:
            with urllib.request.urlopen(req, timeout=timeout) as r:
                hdr = {k.lower(): v for k, v in r.headers.items()}
                size = hdr.get("content-length")
                if method == "GET":
                    size = size or str(len(r.read(2_000_001)))
                final = host_of(r.geturl())
                return {"method": method, "status": r.status, "content_type": hdr.get("content-type"), "size": size,
                        "final_host": final if final != h else None}
        except urllib.error.HTTPError as e:
            out = {"method": method, "status": e.code, "content_type": e.headers.get("content-type"), "size": e.headers.get("content-length")}
            if method == "HEAD" and e.code in (403, 405, 400, 501):
                continue
            return out
        except Exception as e:
            return {"method": method, "status": 0, "error": type(e).__name__}
    return out


# ------------------------------------------------------------------------------------------------ audit (read-only)
def _teams(store):
    return store.select("teams", {"select": "id,name,football_data_id,is_national,image_url,country", "order": "id.asc", "limit": "5000"})


def audit(ctx, probe_fn=probe):
    """Read-only: selects only. Returns True when every team has an image the app would load."""
    log = ctx.log
    teams = _teams(ctx.store)
    log("crest-audit: read-only; no database write, no Odds API call")
    log("teams: %d" % len(teams))
    for label, sel in (("club", lambda t: not t.get("is_national")), ("national", lambda t: bool(t.get("is_national")))):
        grp = [t for t in teams if sel(t)]
        nul = [t for t in grp if not (t.get("image_url") or "").strip()]
        withfd = [t for t in grp if t.get("football_data_id") is not None]
        log("%s teams: %d, crest NULL %d, crest set %d; with football_data_id %d (crest set %d), without %d (crest set %d)" % (
            label, len(grp), len(nul), len(grp) - len(nul), len(withfd), sum(1 for t in withfd if t.get("image_url")),
            len(grp) - len(withfd), sum(1 for t in grp if t.get("football_data_id") is None and t.get("image_url"))))
        verdicts = collections.Counter(app_verdict(t.get("image_url")) for t in grp)
        log("%s: what the app would do with the stored value: %s" % (label, dict(verdicts)))
    stored = [t for t in teams if (t.get("image_url") or "").strip()]
    hosts = collections.Counter((host_of(t["image_url"]) or "?") for t in stored)
    exts = collections.Counter((ext_of(t["image_url"]) or "(none)") for t in stored)
    hx = collections.Counter("%s .%s" % (host_of(t["image_url"]) or "?", ext_of(t["image_url"]) or "(none)") for t in stored)
    log("stored crest hosts: %s" % dict(hosts))
    log("stored crest extensions: %s" % dict(exts))
    log("host + extension: %s" % dict(hx))
    log("URLs with a query string: %d; with a fragment: %d; longer than %d: %d; not https: %d" % (
        sum(1 for t in stored if "?" in t["image_url"]), sum(1 for t in stored if "#" in t["image_url"]),
        APP_MAX_LEN, sum(1 for t in stored if len(t["image_url"]) > APP_MAX_LEN), sum(1 for t in stored if not t["image_url"].startswith("https://"))))
    for label, nat in (("club", False), ("national", True)):
        grp = [t for t in teams if bool(t.get("is_national")) == nat]
        with_ = [t for t in grp if (t.get("image_url") or "").strip()][:15]
        without = [t for t in grp if not (t.get("image_url") or "").strip()][:15]
        log("sample %s teams WITH a crest (%d shown):" % (label, len(with_)))
        for t in with_:
            log("  id=%s fd=%s %s -> %s [%s]" % (t["id"], t.get("football_data_id"), t["name"], t["image_url"], app_verdict(t["image_url"])))
        log("sample %s teams WITHOUT a crest (%d shown):" % (label, len(without)))
        for t in without:
            log("  id=%s fd=%s %s" % (t["id"], t.get("football_data_id"), t["name"]))
    log("one request per distinct stored host (crest hosts only, from the runner):")
    for h in sorted(hosts):
        sample = next(t["image_url"] for t in stored if host_of(t["image_url"]) == h)
        log("  host %s (%d teams) sample %s -> %s" % (h, hosts[h], sample, probe_fn(sample)))
    # what football-data.org supplies (free plan calls, paced)
    if ctx.fd is None:
        log("football-data.org: no key, payload check skipped")
    else:
        _payload_check(ctx, teams, probe_fn)
    bad = [t for t in teams if app_verdict(t.get("image_url")) != "ok"]
    log("RESULT: %d of %d teams would show initials in the app (%d have no crest, %d have a crest the app rejects)" % (
        len(bad), len(teams), sum(1 for t in bad if app_verdict(t.get("image_url")) == "null"),
        sum(1 for t in bad if app_verdict(t.get("image_url")) != "null")))
    return not bad


def _payload_check(ctx, teams, probe_fn):
    log = ctx.log
    comps = ctx.store.select("competitions", {"select": "id,name,football_data_code,is_active"})
    code = next((c["football_data_code"] for c in comps if c.get("football_data_code")), "PL")
    for what, call in (("/competitions/%s/teams (clubs)" % code, lambda: ctx.fd.teams(code)),
                       ("/competitions/WC/teams (national teams)", lambda: ctx.fd.teams("WC")),
                       ("/areas (country flags)", lambda: ctx.fd.areas())):
        try:
            rows = call()
        except Exception as e:
            log("football-data.org %s: %s" % (what, e))
            continue
        key = "flag" if "areas" in what else "crest"
        have = [r for r in rows if r.get(key)]
        log("football-data.org %s: %d entries, '%s' present on %d, missing on %d" % (what, len(rows), key, len(have), len(rows) - len(have)))
        log("  hosts %s; extensions %s; app verdicts %s" % (
            dict(collections.Counter(host_of(r[key]) for r in have)), dict(collections.Counter(ext_of(r[key]) or "(none)" for r in have)),
            dict(collections.Counter(app_verdict(r[key]) for r in have))))
        for r in have[:5]:
            log("  e.g. %s -> %s" % (r.get("name"), r[key]))
        if "areas" in what:
            nat = [t for t in teams if t.get("is_national")]
            byname = {normalize(r["name"]): r for r in rows}
            hit = [t for t in nat if normalize(t["name"]) in byname and byname[normalize(t["name"])].get("flag")]
            log("  national teams in the database matched to an area flag by exact name: %d of %d; unmatched: %s" % (
                len(hit), len(nat), sorted(t["name"] for t in nat if t not in hit)[:40]))
        if "WC" in what:
            log("  the job stores 'crest' from /competitions/{code}/matches only for competitions with a football_data_code; "
                "national competitions on the Odds API only (Nations League, qualifiers) have no football-data.org payload at all")


# ------------------------------------------------------------------------------------------------ refresh (writes teams.image_url only)
def refresh(ctx, plan_only=False):
    """Fill missing or app-rejected image_url from football-data.org (/competitions/{code}/teams for every competition with a code,
    plus WC and EC for national teams, then /areas flags for national teams still without one). Writes only teams.image_url,
    never overwrites an app-loadable URL, never calls the Odds API. -> counts dict."""
    from . import jobs
    log = ctx.log
    store = ctx.store
    teams = _teams(store)
    need = {t["id"]: t for t in teams if app_verdict(t.get("image_url")) != "ok"}
    log("crest refresh: %d teams, %d need an image (null or not loadable by the app)%s" % (len(teams), len(need), " [plan only]" if plan_only else ""))
    counts = collections.Counter()
    if not need or ctx.fd is None:
        if ctx.fd is None:
            log("football-data.org: no key, nothing to fetch")
        return dict(counts, need=len(need))
    by_fd = {t["football_data_id"]: t for t in need.values() if t.get("football_data_id") is not None}
    nat_by_name = {}
    for t in need.values():
        if t.get("is_national"):
            nat_by_name.setdefault(normalize(t["name"]), []).append(t)

    def apply(t, url, source):
        good = jobs.safe_crest(url)
        if not good or t["id"] not in need:
            return False
        if app_verdict(good) != "ok" and (t.get("image_url") or "").strip():
            return False                      # never swap one stored URL for another the app cannot load
        if not plan_only:
            store.update("teams", {"id": "eq.%s" % t["id"]}, {"image_url": good})
        log("  %s team %s (%s): %s%s" % ("would set" if plan_only else "set", t["id"], t["name"], source, "" if app_verdict(good) == "ok" else " [app will not load this host/type]"))
        counts["filled_" + source] += 1
        counts["filled_app_loadable" if app_verdict(good) == "ok" else "filled_app_rejected"] += 1
        need.pop(t["id"], None)
        return True

    codes = [c["football_data_code"] for c in store.select("competitions", {"select": "football_data_code,is_active"})
             if c.get("football_data_code")]
    for code in list(dict.fromkeys(codes + list(EXTRA_NATIONAL_CODES))):
        if not need:
            break
        try:
            rows = ctx.fd.teams(code)
            counts["fd_calls"] += 1
        except Exception as e:
            log("football-data.org teams %s: %s" % (code, e))
            counts["fd_errors"] += 1
            continue
        for r in rows:
            t = by_fd.get(r["fd_id"])
            if t is None and code in EXTRA_NATIONAL_CODES:
                cands = nat_by_name.get(normalize(r["name"] or ""), [])
                t = cands[0] if len(cands) == 1 else None
            if t is not None and r.get("crest"):
                apply(t, r["crest"], "fd_teams")
    nat_need = [t for t in need.values() if t.get("is_national")]
    if nat_need:
        try:
            areas = ctx.fd.areas()
            counts["fd_calls"] += 1
            byname = {normalize(a["name"]): a for a in areas if a.get("flag")}
            for t in nat_need:
                a = byname.get(normalize(t["name"]))
                if a is not None:
                    apply(t, a["flag"], "fd_areas")
        except Exception as e:
            log("football-data.org areas: %s" % e)
            counts["fd_errors"] += 1
    left = list(need.values())
    log("crest refresh: filled %s; still without a loadable image: %d (clubs %d, national %d)" % (
        {k: v for k, v in counts.items() if k.startswith("filled")}, len(left), sum(1 for t in left if not t.get("is_national")),
        sum(1 for t in left if t.get("is_national"))))
    for t in left[:40]:
        log("  no source: id=%s fd=%s %s (%s)" % (t["id"], t.get("football_data_id"), t["name"], "national" if t.get("is_national") else "club"))
    return dict(counts, left=len(left))


# ------------------------------------------------------------------------------------------------ refresh from API-Football (writes teams.image_url only)
def refresh_apif(ctx, plan_only=False, overwrite=False):
    """Logos from the API-Football fixtures payload (teams.home/away.logo; one /fixtures request per league, window -14 d .. +21 d) for teams
    already bound to API-Football (teams.api_football_id; run apif-ingest fixtures first). Writes only teams.image_url, only a URL that passes
    jobs.safe_crest, and never swaps a URL the app can load for one it cannot: a team gets the API-Football logo when it has no image, an unsafe
    one, or one the app rejects while the new one is loadable; with overwrite=True also when the stored one is on another host and the new one is
    loadable by the app (APP_HOSTS), which is the switch after Mobile adds the host. -> counts dict."""
    from . import apifjobs, apifootball, jobs
    log, store = ctx.log, ctx.store
    teams = {t["api_football_id"]: t for t in store.select("teams", {"select": "id,name,api_football_id,image_url,is_national", "limit": "5000"})
             if t.get("api_football_id") is not None}
    counts = collections.Counter()
    now = ctx.now()
    d_from, d_to = (now - dt.timedelta(days=14)).strftime("%Y-%m-%d"), (now + dt.timedelta(days=21)).strftime("%Y-%m-%d")
    log("apif crest refresh: %d teams carry an api_football_id%s%s" % (len(teams), " [plan only]" if plan_only else "", " [overwrite]" if overwrite else ""))
    for c in store.select("competitions", {}):
        lid = apifjobs.league_of(c)
        if lid is None:
            continue
        try:
            season = ctx.apif.season(lid)
            items = ctx.apif.fixtures(lid, season, d_from, d_to) if season else []
            counts["af_calls"] += 1
        except Exception as e:
            log("api-football %s: %s" % (c["name"], ctx.apif.scrub(e)))
            counts["af_errors"] += 1
            if isinstance(e, apifootball.BudgetGuard):
                break
            continue
        for m in items:
            for side in ("home", "away"):
                t = teams.get(m[side]["af_id"])
                good = jobs.safe_crest(m[side].get("logo"), log)
                if t is None or not good or t.get("_done"):
                    continue
                cur = (t.get("image_url") or "").strip()
                loadable_new = app_verdict(good) == "ok"
                why = None
                if not cur or jobs.safe_crest(cur) is None:
                    why = "empty_or_unsafe"
                elif app_verdict(cur) != "ok" and loadable_new:
                    why = "app_rejected"
                elif overwrite and loadable_new and host_of(cur) != host_of(good):
                    why = "overwrite"
                if why is None:
                    counts["kept"] += 1
                    t["_done"] = True
                    continue
                if not plan_only:
                    store.update("teams", {"id": "eq.%s" % t["id"]}, {"image_url": good})
                    t["image_url"] = good
                t["_done"] = True
                counts["set_" + why] += 1
                counts["set_app_loadable" if loadable_new else "set_app_rejected"] += 1
                log("  %s team %s (%s): %s%s" % ("would set" if plan_only else "set", t["id"], t["name"], why, "" if loadable_new else " [app will not load this host yet]"))
    log("apif crest refresh: %s; logo hosts seen: %s" % (dict(counts), dict(collections.Counter(host_of(t["image_url"]) for t in teams.values() if t.get("image_url")))))
    return dict(counts)
