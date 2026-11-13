"""Load the downloaded raw files into one time-ordered list of match records."""
import csv
import datetime as dt
import os
import re
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from normalize import normalize, token_similarity  # noqa: E402
from aliases_curated import CURATED  # noqa: E402

DATA = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "data")

# football-data.co.uk / xgabora division -> pool/competition code used by the engine
DIV2POOL = {"E0": "E0", "SP1": "SP1", "I1": "I1", "D1": "D1", "F1": "F1", "P1": "P1", "B1": "B1",
            "ROM": "RO1", "T1": "T1", "N1": "N1", "G1": "G1",
            # extra pools: only so that European-cup opponents have ratings
            "SC0": "SC0", "AUT": "AUT", "SUI": "SUI", "DEN": "DEN", "POL": "POL", "NOR": "NOR", "SWE": "SWE"}
APP_POOLS = ["E0", "SP1", "I1", "D1", "F1", "P1", "B1", "RO1", "T1", "N1", "G1"]
# openfootball country code -> pool
CC2POOL = {"ENG": "E0", "ESP": "SP1", "ITA": "I1", "GER": "D1", "FRA": "F1", "POR": "P1", "BEL": "B1",
           "ROU": "RO1", "TUR": "T1", "NED": "N1", "GRE": "G1", "SCO": "SC0", "AUT": "AUT", "SUI": "SUI",
           "DEN": "DEN", "POL": "POL", "NOR": "NOR", "SWE": "SWE"}
# names that the source spells two ways for the same club
DATA_MERGE = {("POL", "Gornik Z."): "Gornik Zabrze", ("NOR", "Ham-Kam"): "HamKam"}

EPOCH = dt.date(1970, 1, 1)


def eday(s):
    return (dt.date.fromisoformat(s[:10]) - EPOCH).days


def fnum(x):
    try:
        v = float(x)
    except (TypeError, ValueError):
        return None
    if v != v or v <= 1.0:
        return None
    return v


def team_key(pool, name):
    return pool + "|" + normalize(name)


def load_club():
    out = []
    with open(os.path.join(DATA, "Matches.csv"), newline="", encoding="utf-8") as f:
        for r in csv.DictReader(f):
            div = r["Division"]
            if div not in DIV2POOL:
                continue
            if r["FTHome"] == "" or r["FTAway"] == "":
                continue
            pool = DIV2POOL[div]
            hn = DATA_MERGE.get((pool, r["HomeTeam"]), r["HomeTeam"])
            an = DATA_MERGE.get((pool, r["AwayTeam"]), r["AwayTeam"])
            o1 = [fnum(r["OddHome"]), fnum(r["OddDraw"]), fnum(r["OddAway"])]
            m1 = [fnum(r["MaxHome"]), fnum(r["MaxDraw"]), fnum(r["MaxAway"])]
            ou = [fnum(r["Over25"]), fnum(r["Under25"])]
            mou = [fnum(r["MaxOver25"]), fnum(r["MaxUnder25"])]
            out.append({
                "date": r["MatchDate"], "day": eday(r["MatchDate"]), "comp": pool, "neutral": False,
                "hname": hn, "aname": an, "hkey": team_key(pool, hn), "akey": team_key(pool, an),
                "hg": int(float(r["FTHome"])), "ag": int(float(r["FTAway"])),
                "o1x2": o1 if None not in o1 else None, "m1x2": m1 if None not in m1 else None,
                "oOU": ou if None not in ou else None, "mOU": mou if None not in mou else None,
                "eloH": float(r["HomeElo"]) if r["HomeElo"] else None,
                "eloA": float(r["AwayElo"]) if r["AwayElo"] else None,
            })
    return out


INT_START = "1990-01-01"


def int_comp(tournament):
    t = tournament.lower()
    if t == "friendly":
        return "INT_FR"
    if "qualification" in t:
        return "INT_Q"
    if "nations league" in t:
        return "INT_NL"
    return "INT_T"


def load_int():
    out = []
    with open(os.path.join(DATA, "results.csv"), newline="", encoding="utf-8") as f:
        for r in csv.DictReader(f):
            if r["date"] < INT_START or r["home_score"] in ("", "NA") or r["away_score"] in ("", "NA"):
                continue
            out.append({
                "date": r["date"], "day": eday(r["date"]), "comp": int_comp(r["tournament"]),
                "tournament": r["tournament"], "neutral": r["neutral"].upper() == "TRUE",
                "hname": r["home_team"], "aname": r["away_team"],
                "hkey": "INT|" + normalize(r["home_team"]), "akey": "INT|" + normalize(r["away_team"]),
                "hg": int(float(r["home_score"])), "ag": int(float(r["away_score"])),
                "o1x2": None, "m1x2": None, "oOU": None, "mOU": None,
            })
    return out


MONTHS = {m: i + 1 for i, m in enumerate(["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"])}
LINE_RE = re.compile(r"^\s*(?:\d{1,2}[:.]\d\d\s+)?(.+?)\s+\(([A-Z]{3})\)\s+v\s+(.+?)\s+\(([A-Z]{3})\)\s+(.*)$")
DATE_RE = re.compile(r"^\s*(?:\[)?(?:Mon|Tue|Wed|Thu|Fri|Sat|Sun)\w*\s+([A-Z][a-z]{2})\s+(\d{1,2})(?:\s+(\d{4}))?")
SCORE_RE = re.compile(r"(\d+)-(\d+)")


def parse_score(rest):
    """openfootball result text -> 90-minute score (or None)."""
    if "a.e.t." in rest or "aet" in rest:
        m = re.search(r"a\.?e\.?t\.?\s*\((\d+)-(\d+)", rest)
        if m:
            return int(m.group(1)), int(m.group(2))
        return None
    m = SCORE_RE.search(rest)
    if not m:
        return None
    return int(m.group(1)), int(m.group(2))


def load_cups_raw():
    out = []
    d = os.path.join(DATA, "ocl")
    if not os.path.isdir(d):
        return out
    for fn in sorted(os.listdir(d)):
        m = re.match(r"(\d{4})-(\d{2})-(cl|el|conf)\.txt$", fn)
        if not m:
            continue
        y0 = int(m.group(1))
        comp = {"cl": "UCL", "el": "UEL", "conf": "UECL"}[m.group(3)]
        cur = None
        stage = ""
        with open(os.path.join(d, fn), encoding="utf-8") as f:
            for line in f:
                if line.startswith("▪") or line.startswith("»"):
                    stage = line.strip()
                    continue
                dm = DATE_RE.match(line)
                if dm and " v " not in line:
                    mon = MONTHS.get(dm.group(1))
                    if mon:
                        yr = int(dm.group(3)) if dm.group(3) else (y0 if mon >= 7 else y0 + 1)
                        cur = dt.date(yr, mon, int(dm.group(2)))
                    continue
                lm = LINE_RE.match(line)
                if not lm or cur is None:
                    continue
                sc = parse_score(lm.group(5))
                if sc is None:
                    continue
                out.append({"date": cur.isoformat(), "day": (cur - EPOCH).days, "comp": comp,
                            "neutral": stage.lower().endswith("final") and "semi" not in stage.lower()
                            and "quarter" not in stage.lower(),
                            "hname": lm.group(1).strip(), "hcc": lm.group(2),
                            "aname": lm.group(3).strip(), "acc": lm.group(4),
                            "hg": sc[0], "ag": sc[1], "o1x2": None, "m1x2": None, "oOU": None, "mOU": None})
    return out


class ClubResolver:
    """Resolve a free-text club name (+ optional country pool) to a pool key using curated aliases,
    exact normalised match, then token similarity among teams seen in that pool."""

    def __init__(self, club_matches):
        self.alias = {}  # norm alias -> key
        self.pool_teams = {}  # pool -> {norm: key}
        self.seen = {}  # key -> (first_day, last_day)
        for m in club_matches:
            for side in ("h", "a"):
                k = m[side + "key"]
                p = m["comp"]
                self.pool_teams.setdefault(p, {})[k.split("|", 1)[1]] = k
                fd, ld = self.seen.get(k, (m["day"], m["day"]))
                self.seen[k] = (min(fd, m["day"]), max(ld, m["day"]))
        for pool, d in CURATED.items():
            for canon, variants in d.items():
                key = team_key(pool, canon)
                for v in variants + [canon]:
                    self.alias[(pool, normalize(v))] = key

    def resolve(self, name, pool, day=None, min_sim=0.67):
        n = normalize(name)
        if (pool, n) in self.alias:
            return self.alias[(pool, n)], "alias"
        cands = self.pool_teams.get(pool, {})
        if n in cands:
            return cands[n], "exact"
        best = None
        bs = 0.0
        second = 0.0
        for cn, k in cands.items():
            if day is not None:
                fd, ld = self.seen[k]
                if day < fd - 400 or day > ld + 400:
                    continue
            s = token_similarity(n, cn)
            if s > bs:
                second = bs
                bs = s
                best = k
            elif s > second:
                second = s
        if best is not None and bs >= min_sim and bs > second:
            return best, "fuzzy"
        return None, "none"


def load_cups(resolver, log=None):
    out = []
    stats = {"alias": 0, "exact": 0, "fuzzy": 0, "unk_country": 0, "unresolved": 0}
    pairs = {}
    for m in load_cups_raw():
        for side in ("h", "a"):
            cc = m[side + "cc"]
            nm = m[side + "name"]
            pool = CC2POOL.get(cc)
            if pool is None:
                m[side + "key"] = "UNK|" + normalize(nm)
                stats["unk_country"] += 1
                continue
            k, how = resolver.resolve(nm, pool, m["day"])
            if k is None:
                m[side + "key"] = "UNK|" + normalize(nm)
                stats["unresolved"] += 1
                if log is not None:
                    log.append((cc, nm))
            else:
                m[side + "key"] = k
                stats[how] += 1
                pairs[(nm, k)] = how
        out.append(m)
    return out, stats, pairs


def load_all():
    club = load_club()
    resolver = ClubResolver(club)
    unresolved = []
    cups, cstats, pairs = load_cups(resolver, unresolved)
    intl = load_int()
    allm = club + cups + intl
    allm.sort(key=lambda m: (m["day"], m["comp"], m["hkey"]))
    return allm, resolver, cstats, pairs, unresolved


if __name__ == "__main__":
    allm, res, cst, pairs, unres = load_all()
    print(len(allm), cst)
    print(sorted(set(unres))[:80])
