#!/usr/bin/env python3
"""Phase 0 checks that run from the repository alone (no downloads, no key). Read-only: writes nothing.

1. Golden replay: feeds app/src/test/resources/GoldenVectors.json (12 predictions, 8 updates) through the
   Python reference engine tools/ml/src/engine.py + resolve.py and compares to the stored values.
   (tools/ml/src/selfcheck.py does the same but looks for tools/ml/kotlin/ and tools/ml/export/, which are
   not in the repository, so it cannot run as shipped.)
2. Loads the shipped seed app/src/main/assets/ml/model_weights.json and predicts one match from it.
3. Same-match combinations: exact joint probability from a Dixon-Coles score matrix against
   (a) the plain product of leg probabilities and (b) the v1.3 pairwise approximation (engine/Correlation.kt,
   re-typed here from its KDoc formula and table).

Run:  python3 -B model/check_reference.py
"""
import json
import math
import os
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, os.path.join(ROOT, "tools", "ml", "src"))
from engine import Engine  # noqa: E402
from resolve import resolve  # noqa: E402
from normalize import normalize, token_similarity  # noqa: E402

TOL = 1e-12


def maxdiff(a, b):
    return max(abs(x - y) for x, y in zip(a, b))


def golden():
    g = json.load(open(os.path.join(ROOT, "app", "src", "test", "resources", "GoldenVectors.json"), encoding="utf-8"))
    e = Engine(json.loads(json.dumps(g["seed"])))
    worst = 0.0
    for p in g["predictions"]:
        i = p["input"]
        hk = resolve(e, g["aliases"], i["home"], i["comp"])
        ak = resolve(e, g["aliases"], i["away"], i["comp"])
        assert (hk, ak) == (p["homeKey"], p["awayKey"]), i
        r = e.predict(i["comp"], hk, ak, i["day"], i["neutral"], i["odds1x2"], i["oddsOU"])
        mo = e.calibrate(i["comp"], r["raw"], None, None)
        worst = max(worst, maxdiff(r["raw"], p["raw"]), maxdiff(r["cal"], p["cal"]), maxdiff(mo, p["modelOnly"]),
                    abs(r["lamH"] - p["lamH"]), abs(r["lamA"] - p["lamA"]))
    assert worst <= TOL, worst
    print("golden predictions: %d of %d match, largest difference %.3g" % (len(g["predictions"]), len(g["predictions"]), worst))
    worst = 0.0
    for u in g["updates"]:
        i = u["input"]
        hk = resolve(e, g["aliases"], i["home"], i["comp"])
        ak = resolve(e, g["aliases"], i["away"], i["comp"])
        assert (hk, ak) == (u["homeKey"], u["awayKey"]), i
        e.update(i["comp"], hk, ak, i["day"], i["neutral"], i["homeGoals"], i["awayGoals"],
                 i["home"] if hk not in e.teams else "", i["away"] if ak not in e.teams else "", i["odds1x2"], i["oddsOU"], True)
        th, ta, cp = e.teams[hk], e.teams[ak], e.comp(i["comp"])
        worst = max(worst, maxdiff([th.a, th.d, th.n, th.last], u["homeTeam"]), maxdiff([ta.a, ta.d, ta.n, ta.last], u["awayTeam"]),
                    maxdiff([cp["mu"], cp["h"]], u["compMuH"]), maxdiff(cp["cal"], u["compCal"]))
        for fam, mk in u["calib"].items():
            for name, w in mk.items():
                worst = max(worst, maxdiff(e.calib[fam][name], w))
        for pool, c in u["poolC"].items():
            worst = max(worst, abs(e.pools[pool]["c"] - c))
    assert worst <= TOL, worst
    assert len(e.teams) == g["finalState"]["teamCount"]
    print("golden updates: %d of %d match, largest difference %.3g; final team count %d" % (
        len(g["updates"]), len(g["updates"]), worst, len(e.teams)))
    for s, want in g["normalize"]:
        assert normalize(s) == want, s
    for a, b, want in g["similarity"]:
        assert abs(token_similarity(a, b) - want) <= TOL
    print("name normalisation %d of %d, similarity %d of %d match" % (
        len(g["normalize"]), len(g["normalize"]), len(g["similarity"]), len(g["similarity"])))


def seed():
    w = json.load(open(os.path.join(ROOT, "app", "src", "main", "assets", "ml", "model_weights.json"), encoding="utf-8"))
    al = json.load(open(os.path.join(ROOT, "app", "src", "main", "assets", "ml", "team_aliases.json"), encoding="utf-8"))["aliases"]
    e = Engine(w)
    assert json.dumps(Engine(json.loads(json.dumps(e.to_state()))).to_state()) == json.dumps(e.to_state())
    hk, ak = resolve(e, al, "Arsenal", "E0"), resolve(e, al, "Chelsea", "E0")
    r = e.predict("E0", hk, ak, -1, False, None, None)
    print("shipped seed %s (trained through %s): %d teams, %d competitions; state round-trip OK" % (
        w["version"], w.get("trainedThrough"), len(w["teams"]), len(w["comps"])))
    print("  example %s v %s: lambda %.3f / %.3f, raw 1X2 %s" % (hk, ak, r["lamH"], r["lamA"], ["%.4f" % x for x in r["raw"][:3]]))
    print("  competition codes in the seed:", " ".join(w["comps"].keys()))
    return e, r


def matrix(lh, la, rho, n=10):
    ph = [math.exp(-lh)]
    pa = [math.exp(-la)]
    for i in range(1, n + 1):
        ph.append(ph[-1] * lh / i)
        pa.append(pa[-1] * la / i)

    def tau(i, j):
        if i == 0 and j == 0:
            return 1 - lh * la * rho
        if i == 0 and j == 1:
            return 1 + lh * rho
        if i == 1 and j == 0:
            return 1 + la * rho
        if i == 1 and j == 1:
            return 1 - rho
        return 1.0
    m = [[max(0.0, ph[i] * pa[j] * tau(i, j)) for j in range(n + 1)] for i in range(n + 1)]
    s = sum(map(sum, m))
    return [[v / s for v in row] for row in m]


LEGS = {
    "1": (lambda i, j: i > j, "HOME_SIDE"), "X": (lambda i, j: i == j, "DRAW"), "2": (lambda i, j: i < j, "AWAY_SIDE"),
    "1X": (lambda i, j: i >= j, "HOME_SIDE"), "X2": (lambda i, j: i <= j, "AWAY_SIDE"), "12": (lambda i, j: i != j, "NO_DRAW"),
    "O2.5": (lambda i, j: i + j > 2.5, "GOALS_HIGH"), "U2.5": (lambda i, j: i + j < 2.5, "GOALS_LOW"),
    "O1.5": (lambda i, j: i + j > 1.5, "GOALS_HIGH"), "U3.5": (lambda i, j: i + j < 3.5, "GOALS_LOW"),
    "BTTS": (lambda i, j: i >= 1 and j >= 1, "BTTS_YES"), "NoBTTS": (lambda i, j: i == 0 or j == 0, "BTTS_NO"),
}
# Correlation.kt table, only the pairs among the four first-release markets
RHO = {("GOALS_HIGH", "BTTS_YES"): 0.35, ("GOALS_HIGH", "BTTS_NO"): -0.20, ("GOALS_LOW", "BTTS_YES"): -0.15,
       ("GOALS_LOW", "BTTS_NO"): 0.25, ("DRAW", "GOALS_LOW"): 0.15, ("NO_DRAW", "GOALS_HIGH"): 0.10}


def approx(ps, tags):
    j = 1.0
    for p in ps:
        j *= p
    for a in range(len(ps)):
        for b in range(a + 1, len(ps)):
            r = RHO.get((tags[a], tags[b]), RHO.get((tags[b], tags[a]), 0.0))
            pa, pb = ps[a], ps[b]
            v = pa * pb + r * math.sqrt(pa * (1 - pa) * pb * (1 - pb))
            v = min(max(v, max(0.0, pa + pb - 1)), min(pa, pb))
            j *= v / (pa * pb)
    return min(max(j, max(0.0, sum(ps) - (len(ps) - 1))), min(ps))


def joint_demo():
    lh, la, rho = 1.60, 1.10, -0.06
    m = matrix(lh, la, rho)
    n = len(m)
    print("same-match combinations on one score matrix (lambda %.2f / %.2f, rho %.2f):" % (lh, la, rho))
    print("  %-22s %8s %8s %8s" % ("legs", "exact", "product", "v1.3"))
    for combo in (["1", "O2.5"], ["1", "BTTS"], ["O2.5", "BTTS"], ["1", "O2.5", "BTTS"], ["1X", "U3.5", "BTTS"],
                  ["X", "U2.5"], ["X", "BTTS", "O2.5"], ["2", "NoBTTS", "U2.5"], ["12", "O1.5", "BTTS"], ["X", "NoBTTS", "O1.5"]):
        tests = [LEGS[c][0] for c in combo]
        ps = [sum(m[i][j] for i in range(n) for j in range(n) if t(i, j)) for t in tests]
        exact = sum(m[i][j] for i in range(n) for j in range(n) if all(t(i, j) for t in tests))
        prod = 1.0
        for p in ps:
            prod *= p
        print("  %-22s %8.4f %8.4f %8.4f" % (" + ".join(combo), exact, prod, approx(ps, [LEGS[c][1] for c in combo])))


def calibration_gap(e, r):
    """Are the learning layer's five outputs still the margins of one score matrix? Compare with the raw matrix."""
    cal = e.calibrate("E0", r["raw"], None, None)
    print("learning layer vs its own matrix (same match as above, no odds):")
    print("  raw matrix  H/D/A/O2.5/BTTS:", ["%.4f" % x for x in r["raw"]])
    print("  calibrated  H/D/A/O2.5/BTTS:", ["%.4f" % x for x in cal])
    print("  -> the five calibrated numbers are produced by three separate formulas; no score matrix is returned with them")


if __name__ == "__main__":
    golden()
    eng, pred = seed()
    calibration_gap(eng, pred)
    joint_demo()
    print("OK")
