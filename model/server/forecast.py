"""Forecast rows from ratings + market (SERVER_JOB_DESIGN sections 3 and 4). Uses model/grid_markets.py and tools/ml engine.py."""
import math
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.dirname(HERE))
import grid_markets as gm  # noqa: E402

DEFAULT_TOTAL_GOALS = 2.7     # used only to fit a market-only grid when no totals price exists


def fmt_markets(n):
    """Integer grid -> market_probabilities, rounded to 9 decimals like private.grid_markets."""
    m = gm.markets(n)
    out = {"match_result": {k: round(v, 9) for k, v in m["match_result"].items()},
           "double_chance": {k: round(v, 9) for k, v in m["double_chance"].items()},
           "btts": {k: round(v, 9) for k, v in m["btts"].items()},
           "total_goals": {ln: {s: round(v, 9) for s, v in ou.items()} for ln, ou in m["total_goals"].items()}}
    return out


def grid_json(n, tail):
    return {"max_goals": gm.N, "unit": 1e-9, "n": n, "tail_mass": round(tail, 9)}


def margins(cells):
    n = gm.quantise(cells)
    m = gm.markets(n)
    return m["match_result"], m["total_goals"]["2.5"]["over"]


def blend_targets(model_cells, market, w):
    """target = w * market + (1 - w) * model for each market the bookmaker priced; None for the others."""
    res, over = margins(model_cells)
    t_res = t_over = None
    mr = (market or {}).get("match_result")
    if mr:
        t_res = tuple(w * mr[k] + (1 - w) * res[k] for k in ("1", "X", "2"))
    ov = ((market or {}).get("total_goals") or {}).get("2.5")
    if ov:
        t_over = w * ov["over"] + (1 - w) * over
    return t_res, t_over


def fit_lambdas(market, rho, iters=400):
    """Market-only grid: choose expected goals so the grid's 1X2 and over 2.5 match the market as closely as possible.
    With no totals price the sum of expected goals is fixed at DEFAULT_TOTAL_GOALS. Coordinate descent in log space."""
    mr = market.get("match_result")
    ov = (market.get("total_goals") or {}).get("2.5")
    if not mr:
        return None
    def err(lh, la):
        cells, _ = gm.build_grid(lh, la, rho)
        res, over = margins(cells)
        e = sum((res[k] - mr[k]) ** 2 for k in ("1", "X", "2"))
        if ov:
            e += (over - ov["over"]) ** 2
        return e
    if not ov:
        # one free parameter: the home share of a fixed total
        best, bs = None, 1e9
        for i in range(1, 200):
            sh = i / 200
            e = err(DEFAULT_TOTAL_GOALS * sh, DEFAULT_TOTAL_GOALS * (1 - sh))
            if e < bs:
                best, bs = sh, e
        return DEFAULT_TOTAL_GOALS * best, DEFAULT_TOTAL_GOALS * (1 - best)
    x, y, step = math.log(1.4), math.log(1.1), 0.4
    cur = err(math.exp(x), math.exp(y))
    for _ in range(iters):
        moved = False
        for dx, dy in ((step, 0), (-step, 0), (0, step), (0, -step)):
            e = err(math.exp(x + dx), math.exp(y + dy))
            if e < cur - 1e-15:
                x, y, cur, moved = x + dx, y + dy, e, True
        if not moved:
            step /= 2
            if step < 1e-5:
                break
    return math.exp(x), math.exp(y)


def build_rows(fixture_id, engine, aliases, comp_code, home, away, day, market_probs, market_snapshot_id,
               params, params_version):
    """-> (rows, note). rows: model, blend (and none for market: ingest writes that kind). note explains skips.
    market_probs: de-vigged dict from the 'market' forecast row, or None."""
    from resolve import resolve   # tools/ml/src is on sys.path via seed.load_engine
    w, rho = float(params["blend_weight"]), float(params["rho"])
    rows = []
    if comp_code is None:
        # no ratings (Championship): market-only grid
        if not market_probs:
            return [], "no ratings and no market"
        fit = fit_lambdas(market_probs, rho)
        if fit is None:
            return [], "market has no 1X2"
        lh, la = fit
        cells, tail = gm.build_grid(lh, la, rho)
        t_res, t_over = blend_targets(cells, market_probs, 1.0)
        cells = gm.fit_to_targets(cells, t_res, t_over)
        n = gm.quantise(cells)
        problems = gm.check(n)
        if problems or tail > 0.005:
            return [], "grid rejected: %s tail %.4f" % (problems, tail)
        rows.append(_row(fixture_id, "blend", engine.version, n, tail, lh, la, rho, 1.0, "market_only", market_snapshot_id, params_version))
        return rows, "market_only"
    hk = resolve(engine, aliases, home, comp_code)
    ak = resolve(engine, aliases, away, comp_code)
    lh, la, _, _ = engine.lambdas(comp_code, hk, ak, day, False)
    cells, tail = gm.build_grid(lh, la, rho)
    if tail > 0.005:
        return [], "tail mass %.4f above 0.005" % tail
    n_model = gm.quantise(cells)
    problems = gm.check(n_model)
    if problems:
        return [], "model grid rejected: %s" % problems
    rows.append(_row(fixture_id, "model", engine.version, n_model, tail, lh, la, rho, None, None, None, params_version))
    t_res, t_over = blend_targets(cells, market_probs, w)
    if t_res is None and t_over is None:
        rows.append(_row(fixture_id, "blend", engine.version, n_model, tail, lh, la, rho, 0.0, "model_only", None, params_version))
        return rows, "model_only"
    fitted = gm.fit_to_targets(cells, t_res, t_over)
    n = gm.quantise(fitted)
    problems = gm.check(n)
    if problems:
        return rows, "blend grid rejected: %s" % problems
    rows.append(_row(fixture_id, "blend", engine.version, n, tail, lh, la, rho, w, "blend", market_snapshot_id, params_version))
    return rows, "blend"


def _row(fixture_id, kind, version, n, tail, lh, la, rho, w, basis, snap, pv):
    return {"fixture_id": fixture_id, "kind": kind, "model_version": version, "scoreline_table": grid_json(n, tail),
            "market_probabilities": fmt_markets(n), "lambda_home": round(lh, 6), "lambda_away": round(la, 6),
            "rho": rho, "blend_weight": w, "basis": basis, "odds_snapshot_id": snap, "params_version": pv}
