"""Offline tests for model/grid_markets.py. Run: python3 -B model/test_grid_markets.py"""
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
sys.path.insert(0, os.path.join(HERE, "..", "tools", "ml", "src"))
import grid_markets as gm  # noqa: E402
from engine import score_probs  # noqa: E402

FAILS = []


def ok(name, cond, extra=""):
    print(("PASS " if cond else "FAIL ") + name + (" " + extra if extra and not cond else ""))
    if not cond:
        FAILS.append(name)


CASES = [(1.60, 1.10, -0.06), (0.9, 0.9, -0.06), (2.8, 0.5, -0.06), (0.4, 0.35, 0.0), (1.35, 1.35, -0.10), (3.9, 3.1, -0.06)]

for lh, la, rho in CASES:
    cells, tail = gm.build_grid(lh, la, rho)
    n = gm.quantise(cells)
    tag = "%.2f/%.2f" % (lh, la)
    ok("sum is exactly 1e9 " + tag, sum(map(sum, n)) == gm.SCALE)
    ok("consistency checks pass " + tag, gm.check(n) == [], str(gm.check(n)))
    m = gm.markets(n)
    ref = score_probs(lh, la, rho, 10)  # engine.py: [pH, pD, pA, pOver2.5, pBTTS]
    d = max(abs(m["match_result"]["1"] - ref[0]), abs(m["match_result"]["X"] - ref[1]), abs(m["match_result"]["2"] - ref[2]),
            abs(m["total_goals"]["2.5"]["over"] - ref[3]), abs(m["btts"]["yes"] - ref[4]))
    ok("agrees with engine.py score_probs to 1e-8 " + tag, d < 1e-8, "diff %.2e" % d)
    ok("tail mass is small and reported " + tag, 0 <= tail < 0.01 or lh > 3, "tail %.4f" % tail)

# impossible combination is exactly zero; draw + BTTS no + over 1.5 (v1.3 priced it at 0.08)
cells, _ = gm.build_grid(1.6, 1.1, -0.06)
n = gm.quantise(cells)
z = gm.joint(n, [lambda i, j: i == j, lambda i, j: i == 0 or j == 0, lambda i, j: i + j > 1.5])
ok("draw + btts no + over 1.5 is exactly 0 (v1.3 gave 0.0807)", z == 0.0)
# a joint cannot exceed any of its legs; the two sides of a split sum to the whole
a = gm.joint(n, [lambda i, j: i > j, lambda i, j: i + j > 2.5])
b = gm.joint(n, [lambda i, j: i > j])
c = gm.joint(n, [lambda i, j: i > j, lambda i, j: i + j < 2.5])
ok("home win and over 2.5 plus home win and under 2.5 equals home win", abs(a + c - b) < 1e-12)
ok("joint 1 + over 2.5 matches the table in MODEL_REVIEW (0.2960)", abs(a - 0.2960) < 5e-5, "%.4f" % a)

# check() catches broken input
bad = [row[:] for row in n]
bad[0][0] += 5
ok("check flags a grid whose cells do not sum to 1e9", any("1e9" in p for p in gm.check(bad)))
m = gm.markets(n)
m["double_chance"]["1X"] += 1e-6
ok("check flags double chance that is not 1 + X", any("double chance" in p for p in gm.check(n, m)))
try:
    gm.quantise([[0.0, 0.0], [0.0, 0.0]])
    ok("quantise rejects an all-zero grid", False)
except ValueError:
    ok("quantise rejects an all-zero grid", True)

# fitting: margins hit the targets, then every market is still read from the one grid
cells, _ = gm.build_grid(1.6, 1.1, -0.06)
g = gm.fit_to_targets(cells, result=(0.50, 0.26, 0.24), over25=0.55)
n2 = gm.quantise(g)
m2 = gm.markets(n2)
ok("fitted 1X2 equals the target within 1e-8", max(abs(m2["match_result"]["1"] - 0.50), abs(m2["match_result"]["X"] - 0.26), abs(m2["match_result"]["2"] - 0.24)) < 1e-8)
ok("fitted over 2.5 equals the target within 1e-8", abs(m2["total_goals"]["2.5"]["over"] - 0.55) < 1e-8)
ok("fitted grid passes all consistency checks", gm.check(n2) == [])
g1 = gm.fit_to_targets(cells, result=(0.50, 0.26, 0.24))
m1 = gm.markets(gm.quantise(g1))
ok("fitting 1X2 only hits 1X2 and leaves a valid grid", abs(m1["match_result"]["X"] - 0.26) < 1e-8 and gm.check(gm.quantise(g1)) == [])
ok("no targets leaves the grid unchanged", max(abs(a - b) for r1, r2 in zip(cells, gm.fit_to_targets(cells)) for a, b in zip(r1, r2)) < 1e-15)

print("TESTS: %d failed" % len(FAILS))
sys.exit(1 if FAILS else 0)
