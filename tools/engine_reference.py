#!/usr/bin/env python3
"""
Reference implementation of the Bet Analyst engine maths (ENGINE agent).

The Kotlin engine (app/src/main/java/com/rk/betanalyst/engine/) mirrors these
functions one to one. The Kotlin unit tests use expected values printed by
`python3 tools/engine_reference.py`, so if you change a formula here, change it
in Kotlin too (and vice versa) and re-run this script.

Only the standard library is used.
"""
import math

BASE_GOALS = 1.35          # league-average goals per team per match (shrinkage target)
RHO = -0.10                # Dixon-Coles low-score correlation
MAX_GOALS = 10             # score matrix is 0..10 x 0..10
NB_K = 8.0                 # negative binomial size for corners
CORNERS_PRIOR = 5.0        # corners per team prior
GOAL_CAP = 4               # light opponent adjustment: cap goals per match at 4


# ---------------------------------------------------------------- odds / margin
def margin_free_3way(a, b, c):
    inv = [1 / a, 1 / b, 1 / c]
    s = sum(inv)
    return [x / s for x in inv]


def margin_free_dc(dc1x, dc12, dcx2):
    """Double chance prices normalised so the three probabilities sum to 2."""
    inv = [1 / dc1x, 1 / dc12, 1 / dcx2]
    s = sum(inv)
    return [2 * x / s for x in inv]


def margin_free_2way(over, under):
    inv = [1 / over, 1 / under]
    s = sum(inv)
    return [x / s for x in inv]


# ---------------------------------------------------------------- distributions
def poisson_pmf(lam, n):
    out = [math.exp(-lam)]
    for k in range(1, n + 1):
        out.append(out[-1] * lam / k)
    return out


def nb_pmf(mean, k, n):
    """Negative binomial with mean `mean` and size `k` (variance mean + mean^2/k)."""
    p = k / (k + mean)
    out = [p ** k]
    for x in range(1, n + 1):
        out.append(out[-1] * (x + k - 1) / x * (1 - p))
    return out


def convolve(a, b):
    out = [0.0] * (len(a) + len(b) - 1)
    for i, x in enumerate(a):
        for j, y in enumerate(b):
            out[i + j] += x * y
    return out


def p_over(dist, line):
    return sum(p for x, p in enumerate(dist) if x > line)


# ---------------------------------------------------------------- score matrix
def tau(i, j, lh, la, rho):
    if i == 0 and j == 0:
        return 1 - lh * la * rho
    if i == 0 and j == 1:
        return 1 + lh * rho
    if i == 1 and j == 0:
        return 1 + la * rho
    if i == 1 and j == 1:
        return 1 - rho
    return 1.0


def score_matrix(lh, la, rho=RHO, draw_inflation=1.0, n=MAX_GOALS):
    ph = poisson_pmf(lh, n)
    pa = poisson_pmf(la, n)
    m = [[max(0.0, ph[i] * pa[j] * tau(i, j, lh, la, rho)) for j in range(n + 1)] for i in range(n + 1)]
    s = sum(sum(r) for r in m)
    m = [[x / s for x in r] for r in m]
    for i in range(n + 1):
        m[i][i] *= draw_inflation
    s = sum(sum(r) for r in m)
    return [[x / s for x in r] for r in m]


def outcome(m):
    n = len(m)
    h = sum(m[i][j] for i in range(n) for j in range(n) if i > j)
    d = sum(m[i][i] for i in range(n))
    a = sum(m[i][j] for i in range(n) for j in range(n) if i < j)
    return h, d, a


def total_over(m, line):
    n = len(m)
    return sum(m[i][j] for i in range(n) for j in range(n) if i + j > line)


def btts(m):
    n = len(m)
    return sum(m[i][j] for i in range(1, n) for j in range(1, n))


def team_over(m, home, line):
    n = len(m)
    if home:
        return sum(m[i][j] for i in range(n) for j in range(n) if i > line)
    return sum(m[i][j] for i in range(n) for j in range(n) if j > line)


# ---------------------------------------------------------------- expected goals
def team_rates(form, stats_gf, stats_ga, stats_matches, window, ha):
    """form: list of (date, home:bool, gf, ga, friendly). Returns (attack, defence, n_eff)."""
    recent = sorted([f for f in form if not f[4]], key=lambda f: -f[0])[:window]
    gfs, gas = [], []
    for (_, home, gf, ga, _) in recent:
        gf = min(gf, GOAL_CAP)
        ga = min(ga, GOAL_CAP)
        if home:
            gf, ga = gf - ha / 2, ga + ha / 2
        else:
            gf, ga = gf + ha / 2, ga - ha / 2
        gfs.append(max(0.0, gf))
        gas.append(max(0.0, ga))
    n = len(recent)
    ws = 0.5 * min(stats_matches, 10) if (stats_gf is not None and stats_ga is not None) else 0.0
    if n + ws <= 0:
        return BASE_GOALS, BASE_GOALS, 0.0
    att = (sum(gfs) + ws * (stats_gf or 0)) / (n + ws)
    de = (sum(gas) + ws * (stats_ga or 0)) / (n + ws)
    neff = n + ws
    att = (neff * att + 3 * BASE_GOALS) / (neff + 3)
    de = (neff * de + 3 * BASE_GOALS) / (neff + 3)
    return att, de, neff


def expected_goals(att_h, def_h, att_a, def_a, ha, neutral=False, miss_h=0, miss_a=0):
    h_adv = 0.0 if neutral else ha / 2
    lh = att_h * def_a / BASE_GOALS + h_adv
    la = att_a * def_h / BASE_GOALS - h_adv
    if miss_h >= 3:
        lh *= 0.94
    if miss_a >= 3:
        la *= 0.94
    return min(4.5, max(0.15, lh)), min(4.5, max(0.15, la))


def shrink(raw, prior, n, k=6.0):
    return prior + (raw - prior) * n / (n + k)


# ---------------------------------------------------------------- calibration
def calibrate(p, predicted_sum, actual_sum, count):
    if count < 20 or predicted_sum <= 0:
        return p
    ratio = actual_sum / predicted_sum
    target = p * ratio
    shift = (target - p) * count / (count + 20.0)
    shift = max(-0.10, min(0.10, shift))
    return min(0.99, max(0.01, p + shift))


# ---------------------------------------------------------------- staking
def stake(balance, min_frac=0.5, threshold=100.0, above=None):
    if balance <= 0:
        return 0.0
    f = min_frac if balance <= threshold else (above if above is not None else min_frac)
    return round(balance * f * 100) / 100


# ---------------------------------------------------------------- builders
# ---------------------------------------------------------------- synthetic fixtures (same as Kotlin test)
# Mirrors EngineTestData in app/src/test/java/com/rk/betanalyst/engine/EngineTestData.kt
ODDS_1X2 = [(1.55, 4.2, 6.0), (1.80, 3.6, 4.5), (2.10, 3.4, 3.6), (2.50, 3.2, 2.9),
            (1.40, 4.8, 8.0), (2.00, 3.5, 3.8), (1.65, 3.9, 5.5), (2.30, 3.3, 3.1)]
H_FOR = [[2, 1, 3, 2, 1, 2], [1, 1, 2, 0, 2, 1], [1, 2, 0, 1, 1, 2], [0, 1, 1, 2, 1, 0],
         [3, 2, 4, 2, 3, 1], [2, 0, 1, 1, 2, 1], [2, 2, 1, 3, 0, 2], [1, 0, 1, 2, 1, 1]]
H_AG = [[0, 1, 1, 0, 1, 0], [1, 0, 1, 1, 0, 2], [1, 1, 1, 0, 2, 1], [1, 1, 2, 1, 0, 1],
        [0, 0, 1, 0, 1, 0], [1, 1, 0, 2, 1, 1], [0, 1, 1, 1, 1, 0], [1, 1, 2, 1, 0, 1]]
A_FOR = [[0, 1, 0, 1, 1, 0], [1, 0, 1, 1, 0, 1], [1, 1, 2, 0, 1, 1], [2, 1, 1, 0, 2, 1],
         [0, 0, 1, 0, 0, 1], [1, 1, 0, 1, 2, 0], [0, 1, 0, 1, 1, 1], [1, 2, 1, 1, 0, 1]]
A_AG = [[2, 1, 2, 1, 3, 2], [1, 2, 1, 0, 2, 1], [1, 1, 0, 2, 1, 1], [1, 0, 1, 1, 1, 2],
        [2, 3, 1, 2, 2, 1], [1, 2, 1, 1, 0, 2], [2, 1, 2, 0, 1, 2], [1, 1, 0, 2, 1, 1]]
TOTALS_25 = (1.90, 1.90)
BTTS_ODDS = (1.85, 1.95)


def form_list(gf, ga):
    # k = 0 is the newest match; home on even k
    return [(1000 - k, k % 2 == 0, gf[k], ga[k], False) for k in range(len(gf))]


def multi_candidates(i, w=0.70, ha=0.25):
    ah, dh, _ = team_rates(form_list(H_FOR[i], H_AG[i]), None, None, 0, 7, ha)
    aa, da, _ = team_rates(form_list(A_FOR[i], A_AG[i]), None, None, 0, 7, ha)
    lh, la = expected_goals(ah, dh, aa, da, ha)
    m = score_matrix(lh, la)
    mh, md, ma = outcome(m)
    mr = margin_free_3way(*ODDS_1X2[i])
    c = []  # (p, priced)
    c.append((w * mr[0] + (1 - w) * mh, True))
    c.append((w * mr[1] + (1 - w) * md, True))
    c.append((w * mr[2] + (1 - w) * ma, True))
    c.append((w * (mr[0] + mr[1]) + (1 - w) * (mh + md), False))
    c.append((w * (mr[0] + mr[2]) + (1 - w) * (mh + ma), False))
    c.append((w * (mr[1] + mr[2]) + (1 - w) * (md + ma), False))
    tot = margin_free_2way(*TOTALS_25)
    for line in (0.5, 1.5, 2.5, 3.5, 4.5):
        po, pu = total_over(m, line), 1 - total_over(m, line)
        if line == 2.5:
            c.append((w * tot[0] + (1 - w) * po, True))
            c.append((w * tot[1] + (1 - w) * pu, True))
        else:
            c.append((po, False))
            c.append((pu, False))
    bt = margin_free_2way(*BTTS_ODDS)
    pb = btts(m)
    c.append((w * bt[0] + (1 - w) * pb, True))
    c.append((w * bt[1] + (1 - w) * (1 - pb), True))
    for home in (True, False):
        for line in (0.5, 1.5, 2.5):
            po = team_over(m, home, line)
            c.append((po, False))
            c.append((1 - po, False))
    c = [x for x in c if 0.30 <= x[0] <= 0.92]
    return (lh, la, mh, md, ma), c



# ---------------------------------------------------------------- news nudges (NewsAdjuster.kt)
MAX_NUDGE = 0.05


def nudge_triplet(p, deltas, cap=MAX_NUDGE):
    """Apply per-outcome deltas to (H, D, A): each raises/lowers one outcome and rescales the other two
    proportionally; then the total change vector is scaled so no outcome moves more than `cap`."""
    q = list(p)
    for i in range(3):
        d = deltas[i]
        if d == 0:
            continue
        old = q[i]
        new = min(0.98, max(0.01, old + d))
        rest, new_rest = 1 - old, 1 - new
        for j in range(3):
            if j != i:
                q[j] = q[j] * new_rest / rest if rest > 0 else new_rest / 2
        q[i] = new
    delta = [q[i] - p[i] for i in range(3)]
    m = max(abs(x) for x in delta)
    if m > cap:
        delta = [x * cap / m for x in delta]
    return [p[i] + delta[i] for i in range(3)]


def triplet_deltas(adj):
    """adj: dict key -> already scaled/clamped delta. DC nudges act on the complementary outcome."""
    g = lambda k: adj.get(k, 0.0)
    c = lambda x: max(-MAX_NUDGE, min(MAX_NUDGE, x))
    return [c(g("MATCH_RESULT|1") - g("DOUBLE_CHANCE|X2")),
            c(g("MATCH_RESULT|X") - g("DOUBLE_CHANCE|12")),
            c(g("MATCH_RESULT|2") - g("DOUBLE_CHANCE|1X"))]


# ---------------------------------------------------------------- correlation (Correlation.kt)
def pair_joint(pi, pj, rho):
    v = pi * pj + rho * math.sqrt(pi * (1 - pi) * pj * (1 - pj))
    return min(min(pi, pj), max(max(0.0, pi + pj - 1), v))


def corr_joint(ps, rho):
    """ps: leg probabilities, rho[i][j]: pairwise correlation of the leg indicators.
    Pairwise (Bahadur first-order) factor model, clamped to the Frechet bounds."""
    n = len(ps)
    j = 1.0
    for p in ps:
        j *= p
    for a in range(n):
        for b in range(a + 1, n):
            j *= pair_joint(ps[a], ps[b], rho[a][b]) / (ps[a] * ps[b])
    lo = max(0.0, sum(ps) - (n - 1))
    hi = min(ps)
    return min(hi, max(lo, j))


# ---------------------------------------------------------------- multi optimiser (BuilderOptimiser.kt)
def beam_optimise(stages, target, min_legs, max_legs, width=200):
    """stages: list of lists of (key, p, odds, weight). One option per stage at most.
    Maximise sum ln(p*weight) subject to product odds >= target, min_legs <= legs <= max_legs."""
    lnt = math.log(target)
    beam = [((), 0.0, 0.0, 0.0)]  # (legs keys, score, logOdds, logP)
    best = None

    def better(a, b):
        if b is None:
            return True
        if a[1] > b[1] + 1e-12:
            return True
        if a[1] < b[1] - 1e-12:
            return False
        if a[3] > b[3] + 1e-12:
            return True
        if a[3] < b[3] - 1e-12:
            return False
        if len(a[0]) != len(b[0]):
            return len(a[0]) < len(b[0])
        return "|".join(sorted(a[0])) < "|".join(sorted(b[0]))

    for stage in stages:
        nxt = []
        for st in beam:
            nxt.append(st)
            if len(st[0]) >= max_legs:
                continue
            for (key, p, odds, w) in stage:
                ns = (st[0] + (key,), st[1] + math.log(p * w), st[2] + math.log(odds), st[3] + math.log(p))
                if len(ns[0]) >= min_legs and ns[2] >= lnt - 1e-12:
                    if better(ns, best):
                        best = ns
                    continue
                if len(ns[0]) < max_legs:
                    nxt.append(ns)
        nxt.sort(key=lambda s: (-(s[1] - max(0.0, lnt - s[2])), "|".join(sorted(s[0]))))
        beam = nxt[:width]
    return best


def brute_force(stages, target, min_legs, max_legs):
    best = None

    def rec(i, keys, lp, lo):
        nonlocal best
        if i == len(stages):
            if min_legs <= len(keys) <= max_legs and lo >= math.log(target) - 1e-12:
                if best is None or lp > best[1] + 1e-12:
                    best = (keys, lp)
            return
        rec(i + 1, keys, lp, lo)
        for (key, p, odds, w) in stages[i]:
            rec(i + 1, keys + (key,), lp + math.log(p), lo + math.log(odds))

    rec(0, (), 0.0, 0.0)
    return best


# Mirrors OptimiserTest.STAGES in the Kotlin tests: (p, odds) per option, 3 options per match.
OPT_STAGES = [
    [(0.80, 1.22), (0.55, 1.75), (0.30, 3.10)],
    [(0.72, 1.35), (0.50, 1.95), (0.25, 3.80)],
    [(0.85, 1.15), (0.60, 1.60), (0.40, 2.40)],
    [(0.66, 1.45), (0.45, 2.10), (0.33, 2.90)],
    [(0.78, 1.25), (0.52, 1.85), (0.20, 4.60)],
    [(0.70, 1.38), (0.48, 2.00), (0.35, 2.70)],
]


CORR_TABLE = {}


def _put(a, b, v):
    CORR_TABLE[tuple(sorted((a, b)))] = v


for _s, _o in (("HOME", "AWAY"), ("AWAY", "HOME")):
    _put(_s + "_SIDE", _o + "_BLANK", 0.25); _put(_s + "_SIDE", _s + "_SCORES", 0.20)
    _put(_s + "_SIDE", _o + "_SCORES", -0.15); _put("GOALS_HIGH", _s + "_SCORES", 0.25)
    _put("GOALS_LOW", _s + "_BLANK", 0.20); _put("GOALS_LOW", _s + "_SCORES", -0.10)
    _put("BTTS_YES", _s + "_SCORES", 0.30); _put("BTTS_NO", _s + "_BLANK", 0.30)
    _put("BTTS_YES", _s + "_BLANK", -0.30); _put(_s + "_ATTACK", _s + "_SCORES", 0.20)
    _put(_s + "_ATTACK", _s + "_SIDE", 0.15); _put(_s + "_ATTACK", "GOALS_HIGH", 0.10)
for _a, _b, _v in (("GOALS_HIGH", "BTTS_YES", 0.35), ("GOALS_HIGH", "BTTS_NO", -0.20), ("GOALS_LOW", "BTTS_YES", -0.15),
                   ("GOALS_LOW", "BTTS_NO", 0.25), ("DRAW", "GOALS_LOW", 0.15), ("NO_DRAW", "GOALS_HIGH", 0.10),
                   ("CARDS_HIGH", "FOULS_HIGH", 0.20), ("CORNERS_HIGH", "GOALS_HIGH", 0.05)):
    _put(_a, _b, _v)


def sgb_demo():
    """Mirrors OptimiserTest.sameGameSearchRespectsRangeAndContradictions (no contradictions in the best set)."""
    import itertools
    legs = [("RESULT", "HOME_SIDE", .82), ("RESULT", "HOME_SIDE", .62), ("TOTAL", "GOALS_LOW", .80), ("TOTAL", "GOALS_LOW", .30),
            ("BTTS", "BTTS_NO", .58), ("BTTS", "BTTS_YES", .42), ("TG_H", "HOME_SCORES", .78), ("TG_A", "AWAY_BLANK", .80)]
    best = None
    for k in (3, 4, 5):
        for c in itertools.combinations(range(len(legs)), k):
            if len(set(legs[i][0] for i in c)) < k:
                continue
            ps = [legs[i][2] for i in c]
            tg = [legs[i][1] for i in c]
            rho = [[0 if a == b else CORR_TABLE.get(tuple(sorted((tg[a], tg[b]))), 0) for b in range(k)] for a in range(k)]
            j = corr_joint(ps, rho)
            if 2 <= 1 / j <= 4 and (best is None or j > best[0]):
                best = (j, c)
    print("== same-game search: best in-range joint %.6f legs %s" % (best[0], best[1]))


def optimiser_demo():
    print("== builder optimiser: beam vs brute force on OPT_STAGES")
    stages = [[("m%do%d" % (i, k), p, o, 1.0) for k, (p, o) in enumerate(st)] for i, st in enumerate(OPT_STAGES)]
    for target in (2.0, 5.0, 20.0):
        b = beam_optimise(stages, target, 2, 8)
        f = brute_force(stages, target, 2, 8)
        odds = 1.0
        for k in b[0]:
            i, o = int(k[1]), int(k[3])
            odds *= OPT_STAGES[i][o][1]
        print("target %5.1f beam legs=%s p=%.6f odds=%.4f | brute p=%.6f legs=%s  equal=%s"
              % (target, sorted(b[0]), math.exp(b[3]), odds, math.exp(f[1]), sorted(f[0]),
                 abs(b[3] - f[1]) < 1e-9))
    print("== news nudges")
    print("X2 +0.04 on (0.5,0.3,0.2):", ["%.6f" % x for x in nudge_triplet([0.5, 0.3, 0.2], triplet_deltas({"DOUBLE_CHANCE|X2": 0.04}))])
    r = nudge_triplet([0.5, 0.3, 0.2], triplet_deltas({"MATCH_RESULT|1": 0.05, "MATCH_RESULT|2": -0.05}))
    print("1 +0.05, 2 -0.05 on (0.5,0.3,0.2):", ["%.6f" % x for x in r], "sum=%.9f" % sum(r))
    print("== correlation joint")
    print("HOME_SIDE .80, AWAY_BLANK .75, GOALS_LOW .60 (rho .25, 0, .20) -> %.6f (product %.6f)"
          % (corr_joint([0.80, 0.75, 0.60], [[0, 0.25, 0.0], [0.25, 0, 0.20], [0.0, 0.20, 0]]), 0.8 * 0.75 * 0.6))
    print("GOALS_HIGH .55, BTTS_YES .52 rho .35 -> %.6f" % corr_joint([0.55, 0.52], [[0, 0.35], [0.35, 0]]))
    print("GOALS_LOW .70, BTTS_YES .52 rho -.15 -> %.6f" % corr_joint([0.70, 0.52], [[0, -0.15], [-0.15, 0]]))
    print(".9 .9 rho .9 -> %.6f (within bounds)" % corr_joint([0.9, 0.9], [[0, 0.9], [0.9, 0]]))
    print(".3 .3 rho -.9 -> %.6f (Frechet lower)" % corr_joint([0.3, 0.3], [[0, -0.9], [-0.9, 0]]))
    print(".9 .9 .9 rho -.9 -> %.6f (pair bounds 0.8 each)" % corr_joint([0.9] * 3, [[0, -.9, -.9], [-.9, 0, -.9], [-.9, -.9, 0]]))


def main():
    print("== margin removal")
    print("3way 2.10/3.40/3.60 ->", ["%.6f" % x for x in margin_free_3way(2.10, 3.40, 3.60)])
    print("dc 1.30/1.33/1.75   ->", ["%.6f" % x for x in margin_free_dc(1.30, 1.33, 1.75)])
    print("2way 1.90/1.90      ->", ["%.6f" % x for x in margin_free_2way(1.90, 1.90)])
    print("2way 1.80/2.05      ->", ["%.6f" % x for x in margin_free_2way(1.80, 2.05)])

    print("== score matrix lh=1.4 la=1.1 rho=-0.1")
    m = score_matrix(1.4, 1.1)
    h, d, a = outcome(m)
    print("sum=%.9f H=%.6f D=%.6f A=%.6f" % (sum(map(sum, m)), h, d, a))
    print("1X=%.6f X2=%.6f 12=%.6f" % (h + d, d + a, h + a))
    for line in (0.5, 1.5, 2.5, 3.5, 4.5):
        print("over %.1f = %.6f" % (line, total_over(m, line)))
    print("btts=%.6f homeOver0.5=%.6f awayOver0.5=%.6f" % (btts(m), team_over(m, True, 0.5), team_over(m, False, 0.5)))
    m2 = score_matrix(1.4, 1.1, draw_inflation=1.15)
    h2, d2, a2 = outcome(m2)
    print("drawInfl 1.15: H=%.6f D=%.6f A=%.6f" % (h2, d2, a2))
    m0 = score_matrix(1.4, 1.1, rho=0.0)
    print("rho=0: H=%.6f D=%.6f A=%.6f" % outcome(m0))

    print("== poisson / nb")
    print("poisson(0.9) P(>=1) = %.6f" % (1 - math.exp(-0.9)))
    nb = nb_pmf(5.0, NB_K, 40)
    print("nb(5,8) sum=%.9f mean=%.6f var=%.6f" % (sum(nb), sum(i * p for i, p in enumerate(nb)),
                                                    sum(i * i * p for i, p in enumerate(nb)) - sum(i * p for i, p in enumerate(nb)) ** 2))
    tot = convolve(nb_pmf(5.5, NB_K, 40), nb_pmf(4.5, NB_K, 40))
    print("corners 5.5+4.5 over 8.5=%.6f over 9.5=%.6f" % (p_over(tot, 8.5), p_over(tot, 9.5)))
    print("shrink(7.0, 5, n=6) = %.6f" % shrink(7.0, CORNERS_PRIOR, 6))

    print("== expected goals example")
    form_h = [(10 - i, i % 2 == 0, gf, ga, False) for i, (gf, ga) in enumerate([(2, 0), (1, 1), (3, 1), (0, 0), (2, 1), (1, 0), (2, 2)])]
    form_a = [(10 - i, i % 2 == 0, gf, ga, False) for i, (gf, ga) in enumerate([(0, 1), (0, 2), (0, 0), (0, 3), (1, 1), (1, 2), (0, 1)])]
    ah, dh, nh = team_rates(form_h, None, None, 0, 7, 0.25)
    aa, da, na = team_rates(form_a, None, None, 0, 7, 0.25)
    lh, la = expected_goals(ah, dh, aa, da, 0.25)
    print("home att=%.6f def=%.6f  away att=%.6f def=%.6f" % (ah, dh, aa, da))
    print("lambda home=%.6f away=%.6f" % (lh, la))
    mm = score_matrix(lh, la)
    print("H=%.6f D=%.6f A=%.6f" % outcome(mm))

    print("== calibration")
    print("calibrate(0.75, pred=30, act=21, n=40) = %.6f" % calibrate(0.75, 30.0, 21.0, 40))
    print("calibrate(0.75, pred=30, act=10, n=40) = %.6f (capped)" % calibrate(0.75, 30.0, 10.0, 40))

    print("== stake")
    for b in (0, 50, 150):
        print("balance %s -> %.2f" % (b, stake(b)))
    print("balance 150 above=0.25 -> %.2f" % stake(150, above=0.25))

    print("calibrate(0.75, pred=30, act=27, n=40) = %.6f" % calibrate(0.75, 30.0, 27.0, 40))
    optimiser_demo()
    sgb_demo()


if __name__ == "__main__":
    main()
