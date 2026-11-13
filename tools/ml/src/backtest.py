"""Walk-forward pipeline: ratings run online through all history; calibration fitted on a past window only;
held-out test = 2022/23 season onwards.  Also produces the shippable engine state (export/_engine_state.pkl).

Timeline (club):  2000-07 .. 2018-06  ratings warm-up / hyper-parameter tuning (tune.py)
                  2018-07 .. 2022-06  calibration-fit window (batch fit of the learning layer)
                  2021-07 .. 2022-06  validation season for the on-device SGD learning rate
                  2022-07 .. 2026-09  HELD-OUT TEST (ratings keep learning online, as on the phone)
"""
import copy
import csv
import json
import math
import os
import pickle
import sys

import numpy as np
from scipy.optimize import minimize

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from data import APP_POOLS, CC2POOL, DATA, eday  # noqa: E402
from engine import Engine, devig, pool_of  # noqa: E402
from model_setup import CLUB_POOLS, CUP_COMPS, INT_COMPS, initial_state, run  # noqa: E402
from tune import ROOT, get_matches, apply_priors  # noqa: E402

EXPORT = os.path.join(ROOT, "export")
CAL_FROM = eday("2018-07-01")
VAL_FROM = eday("2021-07-01")
TEST_FROM = eday("2022-07-01")
INT_CAL_FROM = eday("2014-07-01")
CUP_ELO_DAY = eday("2019-07-01")


# --------------------------------------------------------------------------- state from tuned params
def tuned_state():
    with open(os.path.join(EXPORT, "tuned_params.json")) as f:
        tp = json.load(f)
    c = tp["club"]
    hyper = {k: c[k] for k in ["k", "boost", "boostN", "kMu", "kH", "rho", "goalCap"]}
    cpool = {k: c[k] for k in ["shrinkShort", "shrinkLong", "gapShort"]}
    ip = tp["int"]
    st = initial_state(hyper=hyper, club_pool=cpool,
                       int_pool={"shrinkLong": ip["shrinkLong"], "gapLong": ip["gapLong"],
                                 "priorAtt": ip["priorAtt"], "priorDef": ip["priorDef"]})
    pri = {k: tuple(v) for k, v in tp["clubPriors"].items()}
    apply_priors(st, pri, tuple(tp["clubPriorGlobal"]), CLUB_POOLS)
    st["comps"]["INT_FR"]["kMult"] = ip["kInt"] * ip["kFR"]
    st["comps"]["INT_Q"]["kMult"] = ip["kInt"] * ip["kQ"]
    st["comps"]["INT_NL"]["kMult"] = ip["kInt"] * ip["kNL"]
    st["comps"]["INT_T"]["kMult"] = ip["kInt"] * ip["kT"]
    return st


# --------------------------------------------------------------------------- cross-league offsets from ClubElo
def make_elo_hook(matches):
    latest_elo = {}
    for m in matches:
        if m["day"] >= CUP_ELO_DAY:
            break
        if m.get("eloH") is not None:
            latest_elo[m["hkey"]] = m["eloH"]
        if m.get("eloA") is not None:
            latest_elo[m["akey"]] = m["eloA"]
    # UNK level: mean of top-3 ClubElo clubs of every country not modelled, at 2019-07-01
    by_cc = {}
    covered = {"ENG", "ESP", "ITA", "GER", "FRA", "POR", "BEL", "ROM", "TUR", "NED", "GRE", "SCO", "AUT", "SUI",
               "DEN", "POL", "NOR", "SWE"}
    with open(os.path.join(DATA, "EloRatings.csv"), newline="", encoding="utf-8") as f:
        for r in csv.DictReader(f):
            if r["date"] != "2019-07-01":
                continue
            if r["country"] in covered:
                continue
            by_cc.setdefault(r["country"], []).append(float(r["elo"]))
    tops = []
    for cc, v in by_cc.items():
        v.sort(reverse=True)
        tops.extend(v[:3])
    unk_elo = sum(tops) / len(tops) if tops else 1450.0
    info = {}

    def hook(e):
        xs = []
        ys = []
        pool_elo = {}
        for p in CLUB_POOLS:
            ma, md = e.pool_mean(p)
            cutoff = e.pools[p]["lastDay"] - e.hyper["activeDays"]
            el = []
            rows = []
            for t in e.pool_index.get(p, []):
                if t.n > 0 and t.last >= cutoff and t.key in latest_elo:
                    el.append(latest_elo[t.key])
                    rows.append((t.a - ma) + (t.d - md))
            if not el:
                continue
            me = sum(el) / len(el)
            pool_elo[p] = me
            for x, y in zip(el, rows):
                xs.append(x - me)
                ys.append(y)
        xs = np.array(xs)
        ys = np.array(ys)
        beta = float((xs * ys).sum() / (xs * xs).sum())
        ref = pool_elo["E0"]
        for p, me in pool_elo.items():
            e.pools[p]["c"] = beta * (me - ref)
        e.pools["UNK"]["c"] = beta * (unk_elo - ref)
        info.update({"beta_per_elo_point": beta, "poolMeanElo": pool_elo, "unkElo": unk_elo,
                     "c": {p: e.pools[p]["c"] for p in list(pool_elo) + ["UNK"]}})

    return hook, info


# --------------------------------------------------------------------------- calibration batch fit
def fam_records(recs, fam_comps):
    return [r for r in recs if r["m"]["comp"] in fam_comps]


def fit_calibration(engine, recs, family, comps, l2=1.0):
    """Batch maximum-likelihood fit of the learning layer (same functional form as Engine.calibrate)."""
    comps = list(comps)
    ci = {c: i for i, c in enumerate(comps)}
    C = len(comps)
    R = [r for r in recs if r["m"]["comp"] in ci]
    if not R:
        return
    idx = np.array([ci[r["m"]["comp"]] for r in R])
    P = np.array([r["raw"] for r in R])
    y = np.array([r["y"] for r in R])
    Y = np.eye(3)[y]
    yo = np.array([1.0 if r["m"]["hg"] + r["m"]["ag"] >= 3 else 0.0 for r in R])
    yb = np.array([1.0 if (r["m"]["hg"] >= 1 and r["m"]["ag"] >= 1) else 0.0 for r in R])
    lm = np.log(np.maximum(P[:, :3], 1e-6))

    def lg(p):
        q = np.clip(p, 1e-6, 1 - 1e-6)
        return np.log(q / (1 - q))

    xo = lg(P[:, 3])
    xb = lg(P[:, 4])
    has1 = np.array([r["m"]["o1x2"] is not None for r in R])
    hasO = np.array([r["m"]["oOU"] is not None for r in R])
    lk = np.zeros((len(R), 3))
    ko = np.zeros(len(R))
    for i, r in enumerate(R):
        if has1[i]:
            lk[i] = np.log(np.maximum(devig(r["m"]["o1x2"]), 1e-6))
        if hasO[i]:
            ko[i] = lg(np.array(devig(r["m"]["oOU"])[0]))

    def softmax_nll(Z, mask):
        Z = Z - Z.max(axis=1, keepdims=True)
        lse = np.log(np.exp(Z).sum(axis=1))
        nll = -(Z * Y).sum(axis=1) + lse
        return nll[mask].sum()

    def bin_nll(x, yy, mask):
        # -[y log s(x) + (1-y) log(1-s(x))] = log(1+e^x) - y x
        v = np.logaddexp(0, x) - yy * x
        return v[mask].sum()

    allmask = np.ones(len(R), bool)
    out = {}

    def solve(f, x0):
        res = minimize(f, x0, method="L-BFGS-B")
        return res.x

    # n1x2: [vM, bH, bD] + cb (C x 2)
    def f_n1(th):
        cb = th[3:].reshape(C, 2)
        Z = np.zeros((len(R), 3))
        Z[:, 0] = th[0] * lm[:, 0] + th[1] + cb[idx, 0]
        Z[:, 1] = th[0] * lm[:, 1] + th[2] + cb[idx, 1]
        Z[:, 2] = th[0] * lm[:, 2]
        return softmax_nll(Z, allmask) + 0.5 * l2 * (cb ** 2).sum()

    th = solve(f_n1, np.r_[1.0, 0.0, 0.0, np.zeros(2 * C)])
    out["n1x2"] = th[:3]
    out["n1x2cb"] = th[3:].reshape(C, 2)

    def f_nO(th):
        cb = th[2:]
        return bin_nll(th[0] * xo + th[1] + cb[idx], yo, allmask) + 0.5 * l2 * (cb ** 2).sum()

    th = solve(f_nO, np.r_[1.0, 0.0, np.zeros(C)])
    out["nOU"] = th[:2]
    out["nOUcb"] = th[2:]

    def f_b(th):
        cb = th[2:]
        return bin_nll(th[0] * xb + th[1] + cb[idx], yb, allmask) + 0.5 * l2 * (cb ** 2).sum()

    th = solve(f_b, np.r_[1.0, 0.0, np.zeros(C)])
    out["btts"] = th[:2]
    out["bttscb"] = th[2:]

    if has1.sum() > 100:
        def f_m1(th):
            cb = th[4:].reshape(C, 2)
            Z = np.zeros((len(R), 3))
            Z[:, 0] = th[0] * lm[:, 0] + th[1] * lk[:, 0] + th[2] + cb[idx, 0]
            Z[:, 1] = th[0] * lm[:, 1] + th[1] * lk[:, 1] + th[3] + cb[idx, 1]
            Z[:, 2] = th[0] * lm[:, 2] + th[1] * lk[:, 2]
            return softmax_nll(Z, has1) + 0.5 * l2 * (cb ** 2).sum()

        th = solve(f_m1, np.r_[0.0, 1.0, 0.0, 0.0, np.zeros(2 * C)])
        out["m1x2"] = th[:4]
        out["m1x2cb"] = th[4:].reshape(C, 2)
    if hasO.sum() > 100:
        def f_mO(th):
            cb = th[3:]
            return bin_nll(th[0] * xo + th[1] * ko + th[2] + cb[idx], yo, hasO) + 0.5 * l2 * (cb ** 2).sum()

        th = solve(f_mO, np.r_[0.0, 1.0, 0.0, np.zeros(C)])
        out["mOU"] = th[:3]
        out["mOUcb"] = th[3:]

    cal = engine.calib[family]
    cal["n1x2"] = [float(v) for v in out["n1x2"]]
    cal["nOU"] = [float(v) for v in out["nOU"]]
    cal["btts"] = [float(v) for v in out["btts"]]
    if "m1x2" in out:
        cal["m1x2"] = [float(v) for v in out["m1x2"]]
    if "mOU" in out:
        cal["mOU"] = [float(v) for v in out["mOU"]]
    for c, i in ci.items():
        cb = engine.comps[c]["cal"]
        if "m1x2" in out:
            cb[0] = float(out["m1x2cb"][i, 0])
            cb[1] = float(out["m1x2cb"][i, 1])
        cb[2] = float(out["n1x2cb"][i, 0])
        cb[3] = float(out["n1x2cb"][i, 1])
        if "mOU" in out:
            cb[4] = float(out["mOUcb"][i])
        cb[5] = float(out["nOUcb"][i])
        cb[6] = float(out["bttscb"][i])


def fit_all_calibration(engine, recs_club, recs_int):
    fit_calibration(engine, recs_club, "CLUB", CLUB_POOLS + CUP_COMPS)
    fit_calibration(engine, recs_int, "INT", INT_COMPS)
    # INT has no odds history: start its market-blend weights from the club ones (documented)
    engine.calib["INT"]["m1x2"] = list(engine.calib["CLUB"]["m1x2"])
    engine.calib["INT"]["mOU"] = list(engine.calib["CLUB"]["mOU"])


# --------------------------------------------------------------------------- calibrated predictions over records
def calib_pass(cal_engine, recs, online, lr=None, lrB=None):
    """Apply (and optionally SGD-update) the learning layer over time-ordered records.
    Adds rec['cn'] (no-market calibrated) and rec['cm'] (market blend, if odds)."""
    e = cal_engine
    if lr is not None:
        e.hyper["calLr"] = lr
    if lrB is not None:
        e.hyper["calLrBias"] = lrB
    out = []
    for r in recs:
        m = r["m"]
        mk1 = devig(m["o1x2"]) if m["o1x2"] is not None else None
        mko = devig(m["oOU"])[0] if m["oOU"] is not None else None
        cn = e.calibrate(m["comp"], r["raw"], None, None)
        cm = e.calibrate(m["comp"], r["raw"], mk1, mko) if (mk1 is not None or mko is not None) else None
        out.append((cn, cm, mk1, mko))
        if online:
            e._sgd_calib(m["comp"], r["raw"], mk1, mko, m["hg"], m["ag"])
    return out


# --------------------------------------------------------------------------- metrics
def ll3(p, y):
    return -math.log(max(p[y], 1e-12))


def br3(p, y):
    return sum((p[k] - (1.0 if k == y else 0.0)) ** 2 for k in range(3))


def ll2(p, y):
    return -math.log(max(p if y else 1 - p, 1e-12))


def metrics_1x2(P, Y):
    n = len(Y)
    if n == 0:
        return None
    return {"n": n, "logloss": sum(ll3(p, y) for p, y in zip(P, Y)) / n,
            "brier": sum(br3(p, y) for p, y in zip(P, Y)) / n,
            "acc": sum(1 for p, y in zip(P, Y) if max(range(3), key=lambda k: p[k]) == y) / n}


def metrics_bin(P, Y):
    n = len(Y)
    if n == 0:
        return None
    return {"n": n, "logloss": sum(ll2(p, y) for p, y in zip(P, Y)) / n,
            "brier": sum((p - y) ** 2 for p, y in zip(P, Y)) / n,
            "acc": sum(1 for p, y in zip(P, Y) if (p >= 0.5) == (y == 1)) / n}


def reliability(P, Y, bins=10):
    """P: list of probabilities for an event, Y: 0/1. -> list of [lo, hi, n, mean_pred, observed]."""
    out = []
    for b in range(bins):
        lo = b / bins
        hi = (b + 1) / bins
        sel = [(p, y) for p, y in zip(P, Y) if (lo <= p < hi) or (b == bins - 1 and p == 1.0)]
        if not sel:
            continue
        out.append([lo, hi, len(sel), sum(s[0] for s in sel) / len(sel), sum(s[1] for s in sel) / len(sel)])
    return out


def base_rates(matches, comps, start, end):
    cnt = {}
    for m in matches:
        if m["comp"] not in comps or m["day"] < start or m["day"] >= end:
            continue
        c = cnt.setdefault(m["comp"], [0, 0, 0, 0, 0, 0])
        hg, ag = m["hg"], m["ag"]
        c[0 if hg > ag else (1 if hg == ag else 2)] += 1
        c[3] += 1 if hg + ag >= 3 else 0
        c[4] += 1 if hg >= 1 and ag >= 1 else 0
        c[5] += 1
    return {k: [v[0] / v[5], v[1] / v[5], v[2] / v[5], v[3] / v[5], v[4] / v[5]] for k, v in cnt.items()}


def roi_1x2(P, recs, thresholds, odds_field="o1x2", kelly_frac=0.25, max_odds=None):
    res = {}
    for th in thresholds:
        st = 0.0
        pr = 0.0
        ks = 0.0
        kp = 0.0
        nb = 0
        wins = 0
        rets = []
        for p, r in zip(P, recs):
            o = r["m"][odds_field]
            if o is None or p is None:
                continue
            best = None
            for k in range(3):
                if max_odds is not None and o[k] > max_odds:
                    continue
                edge = p[k] * o[k] - 1.0
                if edge > th and (best is None or edge > best[0]):
                    best = (edge, k)
            if best is None:
                continue
            edge, k = best
            win = r["y"] == k
            ret = (o[k] - 1.0) if win else -1.0
            st += 1.0
            pr += ret
            rets.append(ret)
            f = kelly_frac * edge / (o[k] - 1.0)
            ks += f
            kp += f * ret
            nb += 1
            wins += 1 if win else 0
        if nb == 0:
            res[str(th)] = {"bets": 0}
            continue
        sd = float(np.std(rets)) / math.sqrt(nb)
        res[str(th)] = {"bets": nb, "hit": wins / nb, "flatROI": pr / st, "flatROI_se": sd,
                        "kellyROI": kp / ks if ks > 0 else 0.0, "kellyProfitUnits": kp}
    return res


def roi_ou(P, recs, thresholds, odds_field="oOU"):
    res = {}
    for th in thresholds:
        nb = 0
        pr = 0.0
        rets = []
        kp = 0.0
        ks = 0.0
        for p, r in zip(P, recs):
            o = r["m"][odds_field]
            if o is None or p is None:
                continue
            y = 1 if r["m"]["hg"] + r["m"]["ag"] >= 3 else 0
            cands = [(p * o[0] - 1.0, 0), ((1 - p) * o[1] - 1.0, 1)]
            cands = [c for c in cands if c[0] > th]
            if not cands:
                continue
            edge, k = max(cands)
            win = (k == 0 and y == 1) or (k == 1 and y == 0)
            ret = (o[k] - 1.0) if win else -1.0
            nb += 1
            pr += ret
            rets.append(ret)
            f = 0.25 * edge / (o[k] - 1.0)
            ks += f
            kp += f * ret
        if nb == 0:
            res[str(th)] = {"bets": 0}
            continue
        res[str(th)] = {"bets": nb, "flatROI": pr / nb, "flatROI_se": float(np.std(rets)) / math.sqrt(nb),
                        "kellyROI": kp / ks if ks > 0 else 0.0}
    return res


# --------------------------------------------------------------------------- main
def main():
    allm = get_matches()
    hook, elo_info = make_elo_hook(allm)
    eng = Engine(tuned_state())

    # Phase A: everything before the test period, records from CAL_FROM (club) / INT_CAL_FROM (int)
    recsA = run(eng, allm, record_from=INT_CAL_FROM, end_day=TEST_FROM, on_day=[(CUP_ELO_DAY, hook)])
    club_comps = set(CLUB_POOLS + CUP_COMPS)
    calA_club = [r for r in recsA if r["m"]["comp"] in club_comps and r["m"]["day"] >= CAL_FROM]
    calA_int = [r for r in recsA if r["m"]["comp"] in INT_COMPS]

    # --- choose on-device SGD learning rate on the validation season (fit on 2018-07..2021-06)
    lr_grid = [0.0, 0.0005, 0.001, 0.002, 0.005, 0.01]
    val_scores = {}
    e_fit = copy.deepcopy(eng)
    fit_all_calibration(e_fit, [r for r in calA_club if r["m"]["day"] < VAL_FROM],
                        [r for r in calA_int if r["m"]["day"] < VAL_FROM])
    val_recs = [r for r in calA_club if r["m"]["day"] >= VAL_FROM]
    for lr in lr_grid:
        e2 = copy.deepcopy(e_fit)
        out = calib_pass(e2, val_recs, online=lr > 0, lr=lr, lrB=lr)
        P = [o[1][:3] if (o[1] is not None and o[2] is not None) else o[0][:3] for o in out]
        val_scores[lr] = metrics_1x2(P, [r["y"] for r in val_recs])["logloss"]
    best_lr = min(val_scores, key=lambda k: (round(val_scores[k], 6), -k))
    if best_lr == 0.0:
        best_lr = 0.001  # keep the layer adaptive on device even if validation is flat
    print("val lr", val_scores, "->", best_lr)

    # --- fit calibration on full calibration window, freeze copy for the test
    fit_all_calibration(eng, calA_club, calA_int)
    eng.hyper["calLr"] = best_lr
    eng.hyper["calLrBias"] = best_lr
    frozen_cal = copy.deepcopy(eng)
    calib_snapshot = {"calib": copy.deepcopy(eng.calib), "compCal": {c: list(v["cal"]) for c, v in eng.comps.items()}}

    # Phase B: held-out test, ratings keep learning online
    recsB = run(eng, allm, start_day=TEST_FROM, record_from=TEST_FROM)
    with open(os.path.join(ROOT, "data", "_recs.pkl"), "wb") as f:
        pickle.dump({"A": recsA, "B": recsB}, f)

    # calibration variants on the test records
    frozen_out = calib_pass(copy.deepcopy(frozen_cal), recsB, online=False)
    online_out = calib_pass(copy.deepcopy(frozen_cal), recsB, online=True)
    ident = Engine(initial_state())
    ident.comps = copy.deepcopy(frozen_cal.comps)
    for c in ident.comps.values():
        c["cal"] = [0.0] * 7
    ident.hyper["calLr"] = best_lr * 5
    ident.hyper["calLrBias"] = best_lr * 5
    cold_out = calib_pass(ident, recsB, online=True)

    br_train = base_rates(allm, club_comps | set(INT_COMPS), eday("2012-07-01"), TEST_FROM)

    results = {"eloInfo": elo_info, "valLr": {str(k): v for k, v in val_scores.items()}, "chosenLr": best_lr,
               "segments": {}}

    def seg(name, flt):
        idx = [i for i, r in enumerate(recsB) if flt(r)]
        if not idx:
            return
        R = [recsB[i] for i in idx]
        Y = [r["y"] for r in R]
        yo = [1 if r["m"]["hg"] + r["m"]["ag"] >= 3 else 0 for r in R]
        yb = [1 if (r["m"]["hg"] >= 1 and r["m"]["ag"] >= 1) else 0 for r in R]
        S = {"n": len(R), "dateFrom": R[0]["m"]["date"], "dateTo": R[-1]["m"]["date"]}
        base = [br_train.get(r["m"]["comp"], [1 / 3, 1 / 3, 1 / 3, 0.5, 0.5]) for r in R]
        raw = [r["raw"] for r in R]
        fz = [frozen_out[i] for i in idx]
        on = [online_out[i] for i in idx]
        cd = [cold_out[i] for i in idx]
        S["all"] = {
            "1x2": {"base": metrics_1x2([b[:3] for b in base], Y), "raw": metrics_1x2([p[:3] for p in raw], Y),
                    "calFrozen": metrics_1x2([o[0][:3] for o in fz], Y),
                    "calOnline": metrics_1x2([o[0][:3] for o in on], Y),
                    "calColdStartOnline": metrics_1x2([o[0][:3] for o in cd], Y)},
            "ou25": {"base": metrics_bin([b[3] for b in base], yo), "raw": metrics_bin([p[3] for p in raw], yo),
                     "calFrozen": metrics_bin([o[0][3] for o in fz], yo),
                     "calOnline": metrics_bin([o[0][3] for o in on], yo)},
            "btts": {"base": metrics_bin([b[4] for b in base], yb), "raw": metrics_bin([p[4] for p in raw], yb),
                     "calFrozen": metrics_bin([o[0][4] for o in fz], yb),
                     "calOnline": metrics_bin([o[0][4] for o in on], yb)},
        }
        # double chance (1X) from calibrated no-market probabilities
        y1x = [1 if y in (0, 1) else 0 for y in Y]
        S["all"]["dc1X"] = {"base": metrics_bin([b[0] + b[1] for b in base], y1x),
                            "raw": metrics_bin([p[0] + p[1] for p in raw], y1x),
                            "calOnline": metrics_bin([o[0][0] + o[0][1] for o in on], y1x)}
        # odds subset: compare to market
        oi = [k for k, r in enumerate(R) if r["m"]["o1x2"] is not None]
        if len(oi) > 50:
            Yo = [Y[k] for k in oi]
            S["odds1x2"] = {"n": len(oi),
                            "base": metrics_1x2([base[k][:3] for k in oi], Yo),
                            "market": metrics_1x2([on[k][2] for k in oi], Yo),
                            "raw": metrics_1x2([raw[k][:3] for k in oi], Yo),
                            "calOnline": metrics_1x2([on[k][0][:3] for k in oi], Yo),
                            "blendFrozen": metrics_1x2([fz[k][1][:3] for k in oi], Yo),
                            "blendOnline": metrics_1x2([on[k][1][:3] for k in oi], Yo)}
            Ro = [R[k] for k in oi]
            S["roi1x2"] = {
                "raw_b365": roi_1x2([raw[k][:3] for k in oi], Ro, [0.0, 0.05, 0.1, 0.2]),
                "calOnline_b365": roi_1x2([on[k][0][:3] for k in oi], Ro, [0.0, 0.05, 0.1, 0.2]),
                "blendOnline_b365": roi_1x2([on[k][1][:3] for k in oi], Ro, [0.0, 0.02, 0.05, 0.1]),
                "calOnline_b365_odds<=3": roi_1x2([on[k][0][:3] for k in oi], Ro, [0.0, 0.05, 0.1], max_odds=3.0),
                "calOnline_maxOdds": roi_1x2([on[k][0][:3] for k in oi], Ro, [0.0, 0.05, 0.1, 0.2], odds_field="m1x2"),
                "blendOnline_maxOdds": roi_1x2([on[k][1][:3] for k in oi], Ro, [0.0, 0.02, 0.05, 0.1], odds_field="m1x2"),
                "market_maxOdds": roi_1x2([on[k][2] for k in oi], Ro, [0.0, 0.02, 0.05], odds_field="m1x2"),
            }
            S["reliability"] = {
                "home_calOnline": reliability([on[k][0][0] for k in oi], [1 if Yo[j] == 0 else 0 for j, k in enumerate(oi)]),
                "home_market": reliability([on[k][2][0] for k in oi], [1 if Yo[j] == 0 else 0 for j, k in enumerate(oi)]),
                "draw_calOnline": reliability([on[k][0][1] for k in oi], [1 if Yo[j] == 1 else 0 for j, k in enumerate(oi)], bins=10),
                "draw_raw": reliability([raw[k][1] for k in oi], [1 if Yo[j] == 1 else 0 for j, k in enumerate(oi)], bins=10),
            }
        ooi = [k for k, r in enumerate(R) if r["m"]["oOU"] is not None]
        if len(ooi) > 50:
            yoo = [yo[k] for k in ooi]
            S["oddsOU"] = {"n": len(ooi), "base": metrics_bin([base[k][3] for k in ooi], yoo),
                           "market": metrics_bin([on[k][3] for k in ooi], yoo),
                           "raw": metrics_bin([raw[k][3] for k in ooi], yoo),
                           "calOnline": metrics_bin([on[k][0][3] for k in ooi], yoo),
                           "blendOnline": metrics_bin([on[k][1][3] for k in ooi], yoo)}
            Roo = [R[k] for k in ooi]
            S["roiOU"] = {"calOnline_b365": roi_ou([on[k][0][3] for k in ooi], Roo, [0.0, 0.05, 0.1]),
                          "blendOnline_b365": roi_ou([on[k][1][3] for k in ooi], Roo, [0.0, 0.02, 0.05])}
        else:
            S["reliability"] = S.get("reliability", {})
        S.setdefault("reliability", {})
        S["reliability"]["home_calOnline_all"] = reliability([o[0][0] for o in on], [1 if y == 0 else 0 for y in Y])
        S["reliability"]["home_raw_all"] = reliability([p[0] for p in raw], [1 if y == 0 else 0 for y in Y])
        S["reliability"]["over25_calOnline_all"] = reliability([o[0][3] for o in on], yo)
        # per season log loss (adaptation): frozen vs online vs cold-start online
        seasons = {}
        for k, r in enumerate(R):
            d = r["m"]["date"]
            s = int(d[:4]) if int(d[5:7]) >= 7 else int(d[:4]) - 1
            seasons.setdefault(s, []).append(k)
        S["bySeason"] = {}
        for s, ks in sorted(seasons.items()):
            Ys = [Y[k] for k in ks]
            S["bySeason"][f"{s}/{(s + 1) % 100:02d}"] = {
                "n": len(ks),
                "raw": metrics_1x2([raw[k][:3] for k in ks], Ys)["logloss"],
                "calFrozen": metrics_1x2([fz[k][0][:3] for k in ks], Ys)["logloss"],
                "calOnline": metrics_1x2([on[k][0][:3] for k in ks], Ys)["logloss"],
                "coldStartOnline": metrics_1x2([cd[k][0][:3] for k in ks], Ys)["logloss"],
            }
        # cold-start adaptation curve in chunks
        ch = max(200, len(R) // 12)
        curve = []
        for s0 in range(0, len(R), ch):
            ks = list(range(s0, min(len(R), s0 + ch)))
            Ys = [Y[k] for k in ks]
            curve.append([R[ks[0]]["m"]["date"], len(ks),
                          metrics_1x2([fz[k][0][:3] for k in ks], Ys)["logloss"],
                          metrics_1x2([on[k][0][:3] for k in ks], Ys)["logloss"],
                          metrics_1x2([cd[k][0][:3] for k in ks], Ys)["logloss"]])
        S["adaptCurve_frozen_online_coldstart"] = curve
        results["segments"][name] = S

    seg("APP_LEAGUES", lambda r: r["m"]["comp"] in APP_POOLS)
    for p in APP_POOLS:
        seg("league_" + p, lambda r, p=p: r["m"]["comp"] == p)
    seg("EURO_CUPS", lambda r: r["m"]["comp"] in CUP_COMPS)
    seg("INTERNATIONAL", lambda r: r["m"]["comp"] in INT_COMPS)
    seg("INT_EUROPE_COMPETITIVE", lambda r: r["m"]["comp"] in ("INT_NL", "INT_Q") and r["m"].get("tournament", "").startswith("UEFA"))
    seg("INT_NATIONS_LEAGUE", lambda r: r["m"]["comp"] == "INT_NL")
    seg("INT_FRIENDLY", lambda r: r["m"]["comp"] == "INT_FR")
    # strong favourites in internationals (PM concern: under-rated favourites)
    seg("INT_FAV_GE_0.65", lambda r: r["m"]["comp"] in INT_COMPS and max(r["raw"][0], r["raw"][2]) >= 0.65)

    results["calibSnapshotAtTestStart"] = calib_snapshot
    with open(os.path.join(EXPORT, "backtest_results.json"), "w") as f:
        json.dump(results, f, indent=1)

    # ---------------- shippable state: ratings through the latest data, calibration = online-updated
    # through the test period (exactly what a phone would hold after these seasons).
    ship = copy.deepcopy(eng)
    ship.calib = copy.deepcopy(online_cal_engine_state(frozen_cal, recsB)["calib"])
    for c, v in online_cal_engine_state(frozen_cal, recsB)["compCal"].items():
        ship.comps[c]["cal"] = v
    last_day = max(m["day"] for m in allm)
    last_date = max(m["date"] for m in allm)
    ship.trained_through = last_date
    with open(os.path.join(ROOT, "data", "_engine_ship.pkl"), "wb") as f:
        pickle.dump(ship.to_state(), f)
    print("done; test n =", len(recsB), "trained through", last_date, last_day)


_ONLINE_CACHE = {}


def online_cal_engine_state(frozen_cal, recsB):
    if "s" not in _ONLINE_CACHE:
        e = copy.deepcopy(frozen_cal)
        calib_pass(e, recsB, online=True)
        _ONLINE_CACHE["s"] = {"calib": e.calib, "compCal": {c: list(v["cal"]) for c, v in e.comps.items()}}
    return _ONLINE_CACHE["s"]


if __name__ == "__main__":
    main()
