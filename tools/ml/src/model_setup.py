"""Initial state construction + the chronological runner shared by tuning, backtest and export."""
import copy
import math
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from engine import Engine, pool_of  # noqa: E402
from data import DIV2POOL  # noqa: E402

VERSION = "bet-analyst-ml-1.0.0"

CLUB_POOLS = list(DIV2POOL.values())
CUP_COMPS = ["UCL", "UEL", "UECL"]
INT_COMPS = ["INT_FR", "INT_Q", "INT_NL", "INT_T"]

DEFAULT_HYPER = {
    "k": 0.035, "boost": 1.5, "boostN": 8.0, "kMu": 0.002, "kH": 0.002, "kC": 0.02,
    "goalCap": 6.0, "rho": -0.06, "maxGoals": 10, "lamMin": 0.05, "lamMax": 8.0,
    "activeDays": 400, "calLr": 0.002, "calLrBias": 0.002, "calL2": 0.01,
}
DEFAULT_CLUB_POOL = {"c": 0.0, "priorAtt": -0.15, "priorDef": -0.15, "gapShort": 45, "shrinkShort": 0.9,
                     "gapLong": 200, "shrinkLong": 0.5, "lastDay": 0}
DEFAULT_INT_POOL = {"c": 0.0, "priorAtt": -0.3, "priorDef": -0.3, "gapShort": 100000, "shrinkShort": 1.0,
                    "gapLong": 1000, "shrinkLong": 0.7, "lastDay": 0}

COMP_ALIASES = {
    # club leagues
    "EPL": "E0", "PL": "E0", "PREMIER LEAGUE": "E0", "ENGLISH PREMIER LEAGUE": "E0", "SOCCER_EPL": "E0", "39": "E0",
    "PD": "SP1", "LA LIGA": "SP1", "LALIGA": "SP1", "PRIMERA DIVISION": "SP1", "SOCCER_SPAIN_LA_LIGA": "SP1", "140": "SP1",
    "SA": "I1", "SERIE A": "I1", "SOCCER_ITALY_SERIE_A": "I1", "135": "I1",
    "BL1": "D1", "BUNDESLIGA": "D1", "SOCCER_GERMANY_BUNDESLIGA": "D1", "78": "D1",
    "FL1": "F1", "LIGUE 1": "F1", "SOCCER_FRANCE_LIGUE_ONE": "F1", "61": "F1",
    "PPL": "P1", "PRIMEIRA LIGA": "P1", "LIGA PORTUGAL": "P1", "SOCCER_PORTUGAL_PRIMEIRA_LIGA": "P1", "94": "P1",
    "DED": "N1", "EREDIVISIE": "N1", "SOCCER_NETHERLANDS_EREDIVISIE": "N1", "88": "N1",
    "BJL": "B1", "PRO LEAGUE": "B1", "JUPILER PRO LEAGUE": "B1", "SOCCER_BELGIUM_FIRST_DIV": "B1", "144": "B1",
    "ROM": "RO1", "SUPERLIGA": "RO1", "LIGA I": "RO1", "SOCCER_ROMANIA_LIGA_1": "RO1", "283": "RO1",
    "TSL": "T1", "SUPER LIG": "T1", "SÜPER LIG": "T1", "SOCCER_TURKEY_SUPER_LEAGUE": "T1", "203": "T1",
    "GSL": "G1", "SUPER LEAGUE GREECE": "G1", "SUPER LEAGUE 1": "G1", "SOCCER_GREECE_SUPER_LEAGUE": "G1", "197": "G1",
    "SPL": "SC0", "SCOTTISH PREMIERSHIP": "SC0",
    # european cups
    "CL": "UCL", "CHAMPIONS LEAGUE": "UCL", "UEFA CHAMPIONS LEAGUE": "UCL", "SOCCER_UEFA_CHAMPS_LEAGUE": "UCL", "2": "UCL",
    "EL": "UEL", "EUROPA LEAGUE": "UEL", "UEFA EUROPA LEAGUE": "UEL", "SOCCER_UEFA_EUROPA_LEAGUE": "UEL", "3": "UEL",
    "ECL": "UECL", "UCOL": "UECL", "CONFERENCE LEAGUE": "UECL", "UEFA EUROPA CONFERENCE LEAGUE": "UECL",
    "UEFA CONFERENCE LEAGUE": "UECL", "SOCCER_UEFA_EUROPA_CONFERENCE_LEAGUE": "UECL", "848": "UECL",
    # national teams
    "FRIENDLY": "INT_FR", "FRIENDLIES": "INT_FR", "INTERNATIONAL FRIENDLY": "INT_FR", "10": "INT_FR",
    "UNL": "INT_NL", "NATIONS LEAGUE": "INT_NL", "UEFA NATIONS LEAGUE": "INT_NL", "5": "INT_NL",
    "WCQ": "INT_Q", "WC QUALIFIERS": "INT_Q", "WORLD CUP QUALIFIERS": "INT_Q", "EURO QUALIFIERS": "INT_Q",
    "QUALIFIERS": "INT_Q", "QUALIFICATION": "INT_Q", "32": "INT_Q", "960": "INT_Q",
    "WC": "INT_T", "WORLD CUP": "INT_T", "EC": "INT_T", "EURO": "INT_T", "EUROPEAN CHAMPIONSHIP": "INT_T", "1": "INT_T", "4": "INT_T",
}


def initial_state(hyper=None, club_pool=None, int_pool=None):
    hp = dict(DEFAULT_HYPER)
    if hyper:
        hp.update(hyper)
    cpool = dict(DEFAULT_CLUB_POOL)
    if club_pool:
        cpool.update(club_pool)
    ipool = dict(DEFAULT_INT_POOL)
    if int_pool:
        ipool.update(int_pool)
    pools = {p: dict(cpool) for p in CLUB_POOLS}
    pools["UNK"] = dict(cpool, priorAtt=0.0, priorDef=0.0)
    pools["INT"] = dict(ipool)
    zero_cal = [0.0] * 7
    comps = {}
    for p in CLUB_POOLS:
        comps[p] = {"mu": math.log(1.35), "h": 0.25, "kMult": 1.0, "family": "CLUB", "cal": list(zero_cal)}
    for c in CUP_COMPS:
        comps[c] = {"mu": math.log(1.4), "h": 0.25, "kMult": 1.0, "family": "CLUB", "cal": list(zero_cal)}
    comps["UNK"] = {"mu": math.log(1.35), "h": 0.25, "kMult": 1.0, "family": "CLUB", "cal": list(zero_cal)}
    for c in INT_COMPS:
        comps[c] = {"mu": math.log(1.3), "h": 0.3, "kMult": 1.0, "family": "INT", "cal": list(zero_cal)}
    ident = {"m1x2": [0.0, 1.0, 0.0, 0.0], "n1x2": [1.0, 0.0, 0.0], "mOU": [0.0, 1.0, 0.0],
             "nOU": [1.0, 0.0], "btts": [1.0, 0.0]}
    calib = {"CLUB": copy.deepcopy(ident), "INT": copy.deepcopy(ident)}
    return {"version": VERSION, "trainedThrough": "", "hyper": hp, "pools": pools, "comps": comps,
            "calib": calib, "teams": [], "compAliases": dict(COMP_ALIASES)}


def outcome(m):
    hg, ag = m["hg"], m["ag"]
    return 0 if hg > ag else (1 if hg == ag else 2)


def run(engine, matches, start_day=None, end_day=None, record_from=None, on_day=None, learn_calib=False,
        frozen=None, record_fn=None):
    """Feed matches chronologically. Returns list of records for matches with day >= record_from.
    on_day: optional list of (day, fn(engine)) hooks executed once before the first match with day >= hook day."""
    recs = []
    hooks = sorted(on_day or [], key=lambda x: x[0])
    hi = 0
    for m in matches:
        d = m["day"]
        if start_day is not None and d < start_day:
            continue
        if end_day is not None and d >= end_day:
            break
        while hi < len(hooks) and d >= hooks[hi][0]:
            hooks[hi][1](engine)
            hi += 1
        rec = None
        if record_from is not None and d >= record_from:
            o1 = m["o1x2"]
            oo = m["oOU"]
            if record_fn is not None:
                rec = record_fn(engine, m)
        r = engine.update(m["comp"], m["hkey"], m["akey"], d, m["neutral"], m["hg"], m["ag"],
                          m["hname"], m["aname"], m["o1x2"], m["oOU"], learn_calib)
        if r is None:
            continue
        if record_from is not None and d >= record_from:
            lamH, lamA, pr = r
            base = {"m": m, "lamH": lamH, "lamA": lamA, "raw": pr, "y": outcome(m)}
            if rec:
                base.update(rec)
            recs.append(base)
    return recs
