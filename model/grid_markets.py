"""Markets from one scoreline grid (pilot prototype). Pure Python, no network.

Stored shape proposed in docs/v2/model/SERVER_JOB_DESIGN.md section 3:
  grid = 11 x 11 integer cells `n[h][a]` (h = home goals 0..10, a = away goals 0..10), each the probability
  of exactly that score in units of 1e-9, summing to exactly 10**9. No overflow cell: mass beyond 10 goals
  for either side is discarded and the rest renormalised (as engine.py score_probs does); that mass is reported
  as tail_mass.
Every market probability is a sum of cells divided by 1e9, so the numbers are mutually consistent exactly.
"""
import math

N = 10                 # highest goal count stored per side
SCALE = 10 ** 9


def build_grid(lh, la, rho, n=N):
    """Dixon-Coles adjusted Poisson grid, same maths as tools/ml/src/engine.py score_probs.
    Returns (float cells normalised to sum 1, tail_mass of the untruncated Poisson product)."""
    ph, pa = [math.exp(-lh)], [math.exp(-la)]
    for i in range(1, n + 1):
        ph.append(ph[-1] * lh / i)
        pa.append(pa[-1] * la / i)

    def tau(i, j):
        if i == 0 and j == 0:
            return 1.0 - lh * la * rho
        if i == 0 and j == 1:
            return 1.0 + lh * rho
        if i == 1 and j == 0:
            return 1.0 + la * rho
        if i == 1 and j == 1:
            return 1.0 - rho
        return 1.0
    m = [[max(0.0, ph[i] * pa[j] * tau(i, j)) for j in range(n + 1)] for i in range(n + 1)]
    tot = sum(map(sum, m))
    return [[v / tot for v in row] for row in m], max(0.0, 1.0 - sum(ph) * sum(pa))


def quantise(cells):
    """Float cells -> integer cells summing to exactly SCALE (largest remainder)."""
    flat = [v for row in cells for v in row]
    s = sum(flat)
    if not (s > 0) or any(v < 0 or math.isnan(v) for v in flat):
        raise ValueError("grid must be non-negative with a positive sum")
    raw = [v / s * SCALE for v in flat]
    base = [int(math.floor(x)) for x in raw]
    short = SCALE - sum(base)
    order = sorted(range(len(raw)), key=lambda k: (raw[k] - base[k], -k), reverse=True)
    for k in order[:short]:
        base[k] += 1
    w = len(cells[0])
    return [base[r * w:(r + 1) * w] for r in range(len(cells))]


def _sum(n, pred):
    return sum(v for i, row in enumerate(n) for j, v in enumerate(row) if pred(i, j))


def markets(n, lines=(0.5, 1.5, 2.5, 3.5, 4.5)):
    """Integer grid -> the four first-release markets, as probabilities (integer sum / 1e9)."""
    c = lambda pred: _sum(n, pred) / SCALE
    out = {
        "match_result": {"1": c(lambda i, j: i > j), "X": c(lambda i, j: i == j), "2": c(lambda i, j: i < j)},
        "double_chance": {"1X": c(lambda i, j: i >= j), "12": c(lambda i, j: i != j), "X2": c(lambda i, j: i <= j)},
        "total_goals": {},
        "btts": {"yes": c(lambda i, j: i >= 1 and j >= 1), "no": c(lambda i, j: i == 0 or j == 0)},
    }
    for ln in lines:
        out["total_goals"]["%.1f" % ln] = {"over": c(lambda i, j, ln=ln: i + j > ln),
                                            "under": c(lambda i, j, ln=ln: i + j < ln)}
    return out


def joint(n, preds):
    """Probability that every leg (function of (i, j)) holds: the sum of the cells that satisfy all."""
    return _sum(n, lambda i, j: all(p(i, j) for p in preds)) / SCALE


def check(n, m=None, tol=1e-12):
    """Consistency checks; returns a list of problems (empty = consistent)."""
    bad = []
    if len(n) != N + 1 or any(len(r) != N + 1 for r in n):
        bad.append("grid is not 11 x 11")
    if any((not isinstance(v, int)) or v < 0 for r in n for v in r):
        bad.append("cells must be non-negative integers")
    if sum(sum(r) for r in n) != SCALE:
        bad.append("cells do not sum to 1e9")
    m = m or markets(n)
    r, dc = m["match_result"], m["double_chance"]
    if abs(r["1"] + r["X"] + r["2"] - 1) > tol:
        bad.append("match result does not sum to 1")
    for a, b, k in (("1", "X", "1X"), ("1", "2", "12"), ("X", "2", "X2")):
        if abs(r[a] + r[b] - dc[k]) > tol:
            bad.append("double chance %s != %s + %s" % (k, a, b))
    if abs(m["btts"]["yes"] + m["btts"]["no"] - 1) > tol:
        bad.append("btts does not sum to 1")
    prev = None
    for ln, ou in sorted(m["total_goals"].items(), key=lambda kv: float(kv[0])):
        if abs(ou["over"] + ou["under"] - 1) > tol:
            bad.append("totals %s do not sum to 1" % ln)
        if prev is not None and ou["over"] > prev + tol:
            bad.append("over probability rises with the line at %s" % ln)
        prev = ou["over"]
    return bad


def fit_to_targets(cells, result=None, over25=None, iters=200, tol=1e-12):
    """Iterative proportional fitting of a float grid so its margins hit the targets exactly:
    result = (p1, pX, p2), over25 = P(total goals >= 3). Either may be None. Returns new float cells.
    Used to blend model and market (design doc 4.1): the market enters once, through the targets."""
    g = [row[:] for row in cells]
    parts = []
    if result is not None:
        parts.append(([lambda i, j: i > j, lambda i, j: i == j, lambda i, j: i < j], list(result)))
    if over25 is not None:
        parts.append(([lambda i, j: i + j > 2.5, lambda i, j: i + j < 2.5], [over25, 1.0 - over25]))
    for _ in range(iters):
        worst = 0.0
        for preds, tgt in parts:
            masses = [sum(v for i, row in enumerate(g) for j, v in enumerate(row) if p(i, j)) for p in preds]
            worst = max(worst, max(abs(m - t) for m, t in zip(masses, tgt)))
            fac = [t / m if m > 0 else 1.0 for m, t in zip(masses, tgt)]
            for i, row in enumerate(g):
                for j in range(len(row)):
                    for p, f in zip(preds, fac):
                        if p(i, j):
                            row[j] *= f
                            break
        if worst < tol:
            break
    return g
