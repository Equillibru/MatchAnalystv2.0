"""Export the shippable seed, alias table, golden vectors for the Kotlin port, and sanity predictions."""
import copy
import json
import math
import os
import pickle
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from aliases_curated import CURATED  # noqa: E402
from data import eday, load_all  # noqa: E402
from engine import Engine, pool_of, devig  # noqa: E402
from normalize import normalize, STOP, SPECIAL, token_similarity  # noqa: E402
from resolve import resolve  # noqa: E402
from tune import ROOT  # noqa: E402

EXPORT = os.path.join(ROOT, "export")
KOT = os.path.join(ROOT, "kotlin")


def r8(x):
    return float("%.10g" % x)


def round_state(st):
    st = copy.deepcopy(st)
    for p in st["pools"].values():
        for k, v in p.items():
            if isinstance(v, float):
                p[k] = r8(v)
    for c in st["comps"].values():
        c["mu"] = r8(c["mu"])
        c["h"] = r8(c["h"])
        c["kMult"] = r8(c["kMult"])
        c["cal"] = [r8(v) for v in c["cal"]]
    for f in st["calib"].values():
        for k in f:
            f[k] = [r8(v) for v in f[k]]
    for k, v in st["hyper"].items():
        if isinstance(v, float):
            st["hyper"][k] = r8(v)
    st["teams"] = [[t[0], t[1], r8(t[2]), r8(t[3]), int(t[4]), int(t[5])] for t in st["teams"]]
    return st


def prune(st):
    club_cut = eday("2019-07-01")
    int_cut = eday("2014-01-01")
    keep = []
    for t in st["teams"]:
        cut = int_cut if pool_of(t[0]) == "INT" else club_cut
        if t[5] >= cut:
            keep.append(t)
    st["teams"] = keep
    return st


def build_aliases(engine, pairs):
    al = {}

    def add(alias_raw, key):
        if key not in engine.teams:
            return
        n = normalize(alias_raw)
        if not n:
            return
        if key == pool_of(key) + "|" + n:
            return  # direct hit, no alias needed
        lst = al.setdefault(n, [])
        if key not in lst:
            lst.append(key)

    for pool, d in CURATED.items():
        for canon, variants in d.items():
            key = pool + "|" + normalize(canon)
            for v in variants:
                add(v, key)
    for (raw, key), how in pairs.items():
        if not key.startswith("UNK|"):
            add(raw, key)
    # display names
    for t in engine.teams.values():
        add(t.name, t.key)
    # generic suffix variants ("Leicester City" -> leicester) for club teams
    for t in list(engine.teams.values()):
        p = pool_of(t.key)
        if p in ("INT", "UNK"):
            continue
        base = t.key[len(p) + 1:]
        for suf in (" city", " town", " united", " utd", " athletic", " fk", " cf"):
            cand = base + suf
            if (p + "|" + normalize(cand)) in engine.teams:
                continue
            add(cand, t.key)
    return dict(sorted(al.items()))


def pred_dict(e, aliases, home, away, comp, day, neutral, odds1x2=None, oddsOU=None):
    hk = resolve(e, aliases, home, comp)
    ak = resolve(e, aliases, away, comp)
    p = e.predict(comp, hk, ak, day, neutral, odds1x2, oddsOU)
    pn = e.calibrate(comp, p["raw"], None, None)
    return {"homeKey": hk, "awayKey": ak, "lamH": p["lamH"], "lamA": p["lamA"], "raw": p["raw"], "cal": p["cal"],
            "modelOnly": pn}


def golden(ship_state, aliases):
    """Self-contained mini model + cases for the Kotlin unit test."""
    keep_pools = {"E0", "P1", "INT", "UNK"}
    st = copy.deepcopy(ship_state)
    st["teams"] = [t for t in st["teams"] if pool_of(t[0]) in keep_pools]
    e0 = Engine(st)
    mini_alias = {k: [x for x in v if pool_of(x) in keep_pools] for k, v in aliases.items()}
    mini_alias = {k: v for k, v in mini_alias.items() if v}
    seed = copy.deepcopy(st)
    e = Engine(seed)
    day = eday("2026-11-14")
    cases = [
        ("Man United", "Liverpool", "E0", day, False, [2.6, 3.6, 2.7], [1.7, 2.2]),
        ("Manchester City FC", "Arsenal FC", "EPL", day, False, None, None),
        ("Nottingham Forest", "Wolverhampton Wanderers", "Premier League", -1, False, [2.1, 3.3, 3.6], None),
        ("Sporting CP", "FC Porto", "PPL", day, False, [2.4, 3.3, 3.0], [1.9, 1.9]),
        ("Benfica", "Arsenal", "UCL", day, False, [3.4, 3.5, 2.15], None),
        ("Dinamo Zagreb", "Chelsea", "UCL", day, False, None, None),
        ("Slovakia", "Faroe Islands", "INT_NL", day, False, [1.36, 4.8, 9.5], None),
        ("Armenia", "Cyprus", "UNL", day, False, None, None),
        ("Türkiye", "Belgium", "UEFA Nations League", day, False, None, None),
        ("Czechia", "Republic of Ireland", "FRIENDLY", day, True, None, None),
        ("Brand New FC", "Leeds United", "E0", day, False, None, None),
        ("Bosnia-Herzegovina", "North Macedonia", "WCQ", day, False, [1.9, 3.3, 4.4], [2.1, 1.75]),
    ]
    pre = []
    for c in cases:
        d = pred_dict(e, mini_alias, c[0], c[1], c[2], c[3], c[4], c[5], c[6])
        d["input"] = {"home": c[0], "away": c[1], "comp": c[2], "day": c[3], "neutral": c[4], "odds1x2": c[5],
                      "oddsOU": c[6]}
        pre.append(d)
    updates = [
        ("Man United", "Liverpool", "E0", day, False, 2, 1, [2.6, 3.6, 2.7], [1.7, 2.2]),
        ("Brand New FC", "Leeds United", "E0", day + 1, False, 0, 3, None, None),
        ("Benfica", "Arsenal", "UCL", day + 3, False, 1, 1, [3.4, 3.5, 2.15], None),
        ("Dinamo Zagreb", "Chelsea", "UCL", day + 3, False, 2, 2, None, None),
        ("Slovakia", "Faroe Islands", "INT_NL", day, False, 7, 0, [1.36, 4.8, 9.5], None),
        ("Czechia", "Republic of Ireland", "FRIENDLY", day + 2, True, 0, 1, None, [1.95, 1.85]),
        ("Sporting CP", "FC Porto", "PPL", day + 400, False, 3, 2, [2.4, 3.3, 3.0], [1.9, 1.9]),
        ("Man City", "Brand New FC", "E0", day + 5, False, 1, 0, None, None),
    ]
    probes = [("Man United", "Brand New FC", "E0", day + 10, False, [1.5, 4.2, 6.5], [1.8, 2.0]),
              ("Slovakia", "Czech Republic", "INT_Q", day + 10, False, None, None),
              ("Chelsea", "Benfica", "UCL", day + 10, False, None, None)]
    steps = []
    for u in updates:
        hk = resolve(e, mini_alias, u[0], u[2])
        ak = resolve(e, mini_alias, u[1], u[2])
        e.update(u[2], hk, ak, u[3], u[4], u[5], u[6], u[0] if hk not in e.teams else "",
                 u[1] if ak not in e.teams else "", u[7], u[8], True)
        pr = []
        for p in probes:
            pr.append(pred_dict(e, mini_alias, p[0], p[1], p[2], p[3], p[4], p[5], p[6]))
        th = e.teams[hk]
        ta = e.teams[ak]
        cp = e.comp(u[2])
        steps.append({"input": {"home": u[0], "away": u[1], "comp": u[2], "day": u[3], "neutral": u[4],
                                "homeGoals": u[5], "awayGoals": u[6], "odds1x2": u[7], "oddsOU": u[8]},
                      "homeKey": hk, "awayKey": ak,
                      "homeTeam": [th.a, th.d, th.n, th.last], "awayTeam": [ta.a, ta.d, ta.n, ta.last],
                      "compMuH": [cp["mu"], cp["h"]], "compCal": list(cp["cal"]),
                      "calib": copy.deepcopy(e.calib),
                      "poolC": {p: e.pools[p]["c"] for p in ["E0", "P1", "UNK", "INT"]},
                      "probes": pr})
    norm_cases = ["Manchester United FC", "1. FC Köln", "Borussia Mönchengladbach", "Nott'm Forest",
                  "İstanbul Başakşehir", "Bodø/Glimt", "Brighton & Hove Albion", "Paris Saint-Germain",
                  "Türkiye", "FC", "Club Atlético de Madrid", "Śląsk Wrocław", "AS Saint-Étienne", "Malmö FF",
                  "Côte d'Ivoire", "Bosnia-Herzegovina", "1. FSV Mainz 05"]
    sim_cases = [("man united", "manchester united"), ("man city", "manchester united"), ("leicester", "leicester city"),
                 ("olympique marseille", "marseille"), ("", "x"), ("psv eindhoven", "psv")]
    return {
        "description": "Golden vectors generated by src/export.py (Python reference). Tolerance 1e-6.",
        "seed": seed, "aliases": mini_alias,
        "normalize": [[s, normalize(s)] for s in norm_cases],
        "similarity": [[a, b, token_similarity(a, b)] for a, b in sim_cases],
        "devig": [[[2.6, 3.6, 2.7], devig([2.6, 3.6, 2.7])], [[1.9, 1.9], devig([1.9, 1.9])]],
        "predictions": pre, "updates": steps,
        "finalState": {"teamCount": len(e.teams)},
    }


def main():
    with open(os.path.join(ROOT, "data", "_engine_ship.pkl"), "rb") as f:
        ship = pickle.load(f)
    ship = round_state(prune(ship))
    e = Engine(ship)
    allm, resolver, cstats, pairs, unres = load_all()
    aliases = build_aliases(e, pairs)

    with open(os.path.join(EXPORT, "model_weights.json"), "w") as f:
        json.dump(ship, f, separators=(",", ":"), ensure_ascii=False)
    alias_doc = {
        "version": ship["version"],
        "normalization": {
            "steps": [
                "1. replace characters via 'special' map (and delete apostrophes)",
                "2. lowercase (Locale.ROOT)",
                "3. Unicode NFD, then delete all non-spacing marks (category Mn)",
                "4. '&' -> ' and '",
                "5. every char not in [a-z0-9] -> ' '",
                "6. split on whitespace, drop tokens in 'stopTokens' and all-digit tokens",
                "7. join with ' '; if nothing is left, join the step-6 tokens without dropping",
            ],
            "special": SPECIAL, "stopTokens": sorted(STOP),
            "teamKey": "<poolCode>|<normalized name>; pools: E0 SP1 I1 D1 F1 P1 B1 RO1 T1 N1 G1 SC0 AUT SUI DEN POL NOR SWE UNK INT",
            "fuzzy": "token match = equal or prefix (both len>=3); score = matches/max(len); accept >=0.67 and unique best",
        },
        "aliases": aliases,
    }
    with open(os.path.join(EXPORT, "team_aliases.json"), "w") as f:
        json.dump(alias_doc, f, separators=(",", ":"), ensure_ascii=False)

    g = golden(ship, aliases)
    os.makedirs(KOT, exist_ok=True)
    with open(os.path.join(KOT, "GoldenVectors.json"), "w") as f:
        json.dump(g, f, separators=(",", ":"), ensure_ascii=False)

    # ---------------- sanity predictions for the PM's upcoming fixtures
    day = eday("2026-11-14")
    fixtures = [("Slovakia", "Faroe Islands", {"1": 1.36}), ("Armenia", "Cyprus", {"1X": 1.36}),
                ("England", "Croatia", {}), ("Turkey", "Belgium", {}), ("Albania", "Finland", {})]
    out = []
    for h, a, odds in fixtures:
        d = pred_dict(e, aliases, h, a, "INT_NL", day, False)
        c = d["cal"]
        probs = {"1": c[0], "X": c[1], "2": c[2], "1X": c[0] + c[1], "X2": c[1] + c[2], "12": c[0] + c[2],
                 "O2.5": c[3], "BTTS": c[4]}
        ev = {sel: probs[sel] * o - 1.0 for sel, o in odds.items()}
        th = e.teams.get(d["homeKey"])
        ta = e.teams.get(d["awayKey"])
        out.append({"fixture": f"{h} v {a}", "keys": [d["homeKey"], d["awayKey"]], "known": [th is not None, ta is not None],
                    "nMatches": [th.n if th else 0, ta.n if ta else 0],
                    "lambda": [round(d["lamH"], 3), round(d["lamA"], 3)],
                    "raw1x2": [round(x, 4) for x in d["raw"][:3]],
                    "cal": {k: round(v, 4) for k, v in probs.items()},
                    "fairOdds": {k: round(1 / v, 3) for k, v in probs.items() if v > 0},
                    "evAtGivenOdds": {k: round(v, 4) for k, v in ev.items()}})
    with open(os.path.join(EXPORT, "sanity_upcoming.json"), "w") as f:
        json.dump(out, f, indent=1)
    for o in out:
        print(json.dumps(o))
    print("weights bytes", os.path.getsize(os.path.join(EXPORT, "model_weights.json")),
          "aliases", len(aliases), os.path.getsize(os.path.join(EXPORT, "team_aliases.json")),
          "golden", os.path.getsize(os.path.join(KOT, "GoldenVectors.json")), "teams", len(ship["teams"]))


if __name__ == "__main__":
    main()
