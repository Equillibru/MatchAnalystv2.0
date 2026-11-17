"""Credit governor and schedule planner (PILOT_DATA_PLAN sections 2.2 and 2.3). Pure functions, no I/O."""
import datetime as dt

HOUR = dt.timedelta(hours=1)
COST_ODDS = 2
COST_SCORES = 2
RESERVE = 60                 # credits kept for settlement
ODDS_HORIZON_H = 72          # a cluster is considered once its first kickoff is this close (was 48)
SCORES_TRIGGER_H = 18        # oldest unfinished match this many hours past kickoff + 2 h
SCORES_MIN_GAP_H = 30
SCORES_URGENT_H = 40         # 48 h void rule minus a safety margin
SCORES_WINDOW_H = 70         # the Odds API only looks back 3 days


def clusters(kickoffs, gap_h=36):
    """Sorted kickoff datetimes -> list of clusters (lists); a new cluster starts after a gap of gap_h hours."""
    out = []
    for k in sorted(kickoffs):
        if out and (k - out[-1][-1]) < gap_h * HOUR:
            out[-1].append(k)
        else:
            out.append([k])
    return out


def anchors(cluster):
    """At most 3 refresh anchors for a cluster: opening T0-36h, T0-3h, and 3 h before the first kickoff of a later
    kickoff day when the cluster spans three or more calendar days. -> list of (time, kind)."""
    t0 = cluster[0]
    out = [(t0 - 36 * HOUR, "opening"), (t0 - 3 * HOUR, "pre")]
    days = sorted({k.date() for k in cluster})
    if len(days) >= 3:
        later = min(k for k in cluster if k.date() == days[len(days) // 2])
        out.append((later - 3 * HOUR, "extra"))
    return out[:3]


def odds_due(now, sports, last_call):
    """sports: {sport: kickoffs of fixtures from the last 4 days to the next 14 days, past ones included so that a
    cluster keeps its anchors while it is being played}; last_call: {sport: datetime of the last odds call or None}.
    -> list of dicts {sport, kind, urgent, anchor} for calls that are due now (at most one per sport)."""
    due = []
    for sport, kicks in sports.items():
        lc = last_call.get(sport)
        for cl in clusters(kicks):
            future = [k for k in cl if k > now]
            if not future or cl[0] - now > ODDS_HORIZON_H * HOUR:
                continue
            hit = None
            for at, kind in anchors(cl):
                if at <= now and (lc is None or lc < at):
                    hit = (at, kind)
            if hit:
                stale = lc is None or (now - lc) > 12 * HOUR
                due.append({"sport": sport, "kind": hit[1], "anchor": hit[0],
                            "urgent": (min(future) - now) <= 6 * HOUR and stale})
                break
    return due


def scores_due(now, sport, unfinished_kickoffs, last_call):
    """unfinished_kickoffs: kickoffs of fixtures of this sport not yet finished. -> (due, urgent)."""
    ages = [(now - k) / HOUR - 2 for k in unfinished_kickoffs]
    ages = [a for a in ages if 0 <= a + 2 <= SCORES_WINDOW_H + 2]
    if not ages:
        return False, False
    oldest = max(ages)
    gap = None if last_call is None else (now - last_call) / HOUR
    urgent = oldest + 2 >= SCORES_URGENT_H and (gap is None or gap >= 6)
    due = oldest >= SCORES_TRIGGER_H and (gap is None or gap >= SCORES_MIN_GAP_H)
    return due or urgent, urgent


def plan(now, remaining, month_days_left, spent_today, odds_candidates, scores_candidates):
    """Choose the calls to make this run. Priorities (design 2.3): urgent odds, scores, opening, other odds.
    Odds spending stops at RESERVE credits; scores may use the reserve. -> ordered list of {'type','sport',...}."""
    allowance = max(0.0, (remaining - RESERVE) / max(1, month_days_left))
    pri = []
    for c in odds_candidates:
        rank = 0 if c["urgent"] else (3 if c["kind"] == "opening" else (4 if c["kind"] == "extra" else 1))   # fill and pre: 1
        pri.append((rank, "odds", c))
    for s in scores_candidates:
        pri.append((2, "scores", s))
    pri.sort(key=lambda x: (x[0], x[2].get("nearest_ts", 1e18), x[2]["sport"]))
    chosen, left, spent = [], remaining, spent_today
    for rank, typ, c in pri:
        cost = COST_ODDS if typ == "odds" else COST_SCORES
        if left - cost < 0:
            continue
        if typ == "odds":
            if left - cost < RESERVE:
                continue
            if rank != 0 and spent + cost > max(allowance * 1.5, cost):
                continue
        chosen.append(dict(c, type=typ, rank=rank))
        left -= cost
        spent += cost
    return chosen
