"""Hyper-parameter tuning of the ratings layer on pre-2018/19 data only (no look at calibration/test seasons).

Objective: mean(1X2 log loss) + mean(O/U2.5 log loss) of the *raw* ratings model.
Club: seasons 2005/06-2017/18 (warm-up from 2000).  International: 2000-2018 (warm-up from 1990).
Writes export/tuned_params.json.
"""
import json
import math
import os
import pickle
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from data import eday, load_all  # noqa: E402
from engine import Engine, pool_of  # noqa: E402
from model_setup import CLUB_POOLS, INT_COMPS, initial_state, run  # noqa: E402

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CACHE = os.path.join(ROOT, "data", "_cache_matches.pkl")


def get_matches():
    if os.path.exists(CACHE):
        with open(CACHE, "rb") as f:
            return pickle.load(f)
    allm = load_all()[0]
    with open(CACHE, "wb") as f:
        pickle.dump(allm, f)
    return allm


def loss(recs):
    ll = 0.0
    lo = 0.0
    n = 0
    for r in recs:
        ll -= math.log(max(r["raw"][r["y"]], 1e-12))
        po = r["raw"][3]
        y = 1 if r["m"]["hg"] + r["m"]["ag"] >= 3 else 0
        lo -= math.log(max(po if y else 1 - po, 1e-12))
        n += 1
    return ll / n, lo / n


def estimate_priors(engine_state, matches, end_day, comps_pool=True):
    """Average rating (relative to pool mean) of teams after their 19th match since (re-)entering a pool."""
    e = Engine(engine_state)
    entry = {}  # key -> count since entry
    acc = {}  # pool -> [sa, sd, cnt]
    for m in matches:
        if m["day"] >= end_day:
            break
        for side in ("h", "a"):
            k = m[side + "key"]
            st = e.effective(k, m["day"])[3]
            if st in (1, 2):
                entry[k] = 0
        e.update(m["comp"], m["hkey"], m["akey"], m["day"], m["neutral"], m["hg"], m["ag"], m["hname"], m["aname"],
                 None, None, False)
        for side in ("h", "a"):
            k = m[side + "key"]
            if k in entry:
                entry[k] += 1
                if entry[k] == 19:
                    p = pool_of(k)
                    ma, md = e.pool_mean(p)
                    t = e.teams[k]
                    a = acc.setdefault(p, [0.0, 0.0, 0])
                    a[0] += t.a - ma
                    a[1] += t.d - md
                    a[2] += 1
                    del entry[k]
    ga = sum(v[0] for v in acc.values()) / max(1, sum(v[2] for v in acc.values()))
    gd = sum(v[1] for v in acc.values()) / max(1, sum(v[2] for v in acc.values()))
    out = {}
    for p, v in acc.items():
        out[p] = ((v[0] + 5 * ga) / (v[2] + 5), (v[1] + 5 * gd) / (v[2] + 5), v[2])
    return out, (ga, gd)


def apply_priors(state, pri, glob, pools):
    for p in pools:
        if p in pri:
            state["pools"][p]["priorAtt"] = pri[p][0]
            state["pools"][p]["priorDef"] = pri[p][1]
        else:
            state["pools"][p]["priorAtt"] = glob[0]
            state["pools"][p]["priorDef"] = glob[1]


def club_objective(hyper, cpool, priors, club, rec_from, end):
    st = initial_state(hyper=hyper, club_pool=cpool)
    if priors:
        apply_priors(st, priors[0], priors[1], CLUB_POOLS)
    e = Engine(st)
    recs = run(e, club, record_from=rec_from, end_day=end)
    a, b = loss(recs)
    return a + b, a, b


def int_objective(hyper, ipool, kmults, intl, rec_from, end):
    st = initial_state(hyper=hyper, int_pool=ipool)
    for c, v in kmults.items():
        st["comps"][c]["kMult"] = v
    e = Engine(st)
    recs = run(e, intl, record_from=rec_from, end_day=end)
    a, b = loss(recs)
    return a + b, a, b


def coord_descent(names_grid, params, f, passes=2, log=print):
    best = f(params)
    log("start", best, params)
    for _ in range(passes):
        improved = False
        for name, mults in names_grid:
            cur = params[name]
            for mlt in mults:
                trial = dict(params)
                trial[name] = cur * mlt if not isinstance(mlt, tuple) else mlt[1]
                v = f(trial)
                if v[0] < best[0] - 1e-6:
                    best = v
                    params = trial
                    improved = True
            log(name, params[name], best)
        if not improved:
            break
    return params, best


def main():
    allm = get_matches()
    club = [m for m in allm if m["comp"] in CLUB_POOLS]
    intl = [m for m in allm if m["comp"] in INT_COMPS]
    rec_from = eday("2005-07-01")
    end = eday("2018-07-01")

    # --- club: joint param dict (hyper + club pool)
    hkeys = ["k", "boost", "boostN", "kMu", "kH", "rho", "goalCap"]
    pkeys = ["shrinkShort", "shrinkLong", "gapShort"]
    st0 = initial_state()
    params = {k: st0["hyper"][k] for k in hkeys}
    params.update({k: st0["pools"]["E0"][k] for k in pkeys})

    priors = [None]

    def f(p):
        hyper = {k: p[k] for k in hkeys}
        cpool = {k: p[k] for k in pkeys}
        return club_objective(hyper, cpool, priors[0], club, rec_from, end)

    # priors from default params first
    pri, glob = estimate_priors(initial_state(), club, end)
    priors[0] = (pri, glob)
    print("priors", glob, {k: (round(v[0], 3), round(v[1], 3), v[2]) for k, v in pri.items()})
    grid = [("k", [0.7, 1.4]), ("boost", [0.5, 2.0]), ("boostN", [0.5, 2.0]), ("rho", [0.5, 1.6]),
            ("shrinkShort", [(0, 0.8), (0, 1.0)]), ("shrinkLong", [(0, 0.25), (0, 0.75)]),
            ("kMu", [0.5, 3.0]), ("kH", [0.5, 3.0]), ("goalCap", [(0, 4.0), (0, 5.0), (0, 8.0)]),
            ("gapShort", [(0, 30), (0, 60)])]
    params, best = coord_descent(grid, params, f, passes=2)
    # refine k, re-estimate priors with tuned params
    hyper = {k: params[k] for k in hkeys}
    cpool = {k: params[k] for k in pkeys}
    pri, glob = estimate_priors(initial_state(hyper=hyper, club_pool=cpool), club, end)
    priors[0] = (pri, glob)
    grid2 = [("k", [0.85, 1.15]), ("shrinkShort", [0.95, 1.05]), ("shrinkLong", [0.8, 1.2])]
    params, best = coord_descent(grid2, params, f, passes=1)
    print("CLUB best", best, params)

    # --- international
    ihkeys = {"k": params["k"], "boost": params["boost"], "boostN": params["boostN"], "rho": params["rho"],
              "goalCap": params["goalCap"]}
    ip = {"shrinkLong": 0.7, "gapLong": 1000, "kFR": 0.6, "kQ": 1.0, "kNL": 1.0, "kT": 1.0, "kInt": 1.5,
          "priorAtt": -0.3, "priorDef": -0.3}

    def fi(p):
        kmult = {"INT_FR": p["kInt"] * p["kFR"], "INT_Q": p["kInt"] * p["kQ"], "INT_NL": p["kInt"] * p["kNL"],
                 "INT_T": p["kInt"] * p["kT"]}
        ipool = {"shrinkLong": p["shrinkLong"], "gapLong": p["gapLong"], "priorAtt": p["priorAtt"],
                 "priorDef": p["priorDef"]}
        return int_objective(ihkeys, ipool, kmult, intl, eday("2000-01-01"), end)

    igrid = [("kInt", [0.7, 1.4]), ("kFR", [0.6, 1.4]), ("kT", [0.7, 1.4]), ("kNL", [0.7, 1.4]),
             ("shrinkLong", [(0, 0.4), (0, 1.0)]), ("priorAtt", [(0, -0.6), (0, 0.0)]), ("priorDef", [(0, -0.6), (0, 0.0)])]
    ip, ibest = coord_descent(igrid, ip, fi, passes=2)
    print("INT best", ibest, ip)

    out = {"club": params, "clubPriors": {k: [v[0], v[1], v[2]] for k, v in pri.items()}, "clubPriorGlobal": list(glob),
           "int": ip, "clubObjective": best, "intObjective": ibest}
    os.makedirs(os.path.join(ROOT, "export"), exist_ok=True)
    with open(os.path.join(ROOT, "export", "tuned_params.json"), "w") as f2:
        json.dump(out, f2, indent=1)


if __name__ == "__main__":
    main()
