"""The derived 'market' series: payout odds of the chosen bookmaker and de-vigged probabilities (CHANGE_REQUESTS_R2 section 1)."""
import hashlib
import json
import statistics

COST_NOTE = "pinnacle if complete 1X2, else per-outcome lower median"


def devig(prices, total=1.0):
    """Proportional de-vig. total=1 for outcomes that exclude each other (1X2, over/under, yes/no); total=2 for double chance, whose three
    outcomes overlap (1X, 12, X2 each hold two of the three results, so the fair probabilities sum to 2)."""
    inv = [1.0 / p for p in prices]
    s = sum(inv)
    return [total * v / s for v in inv]


def _book_markets(book, home, away):
    """One bookmaker -> {'h2h': (h, d, a) | None, 'totals': {line: (over, under)}}; only prices > 1."""
    h2h, totals = None, {}
    for m in book.get("markets") or []:
        outs = m.get("outcomes") or []
        if m.get("key") == "h2h":
            by = {o.get("name"): o.get("price") for o in outs}
            h, a, d = by.get(home), by.get(away), by.get("Draw")
            if all(isinstance(x, (int, float)) and x > 1 for x in (h, d, a)):
                h2h = (float(h), float(d), float(a))
        elif m.get("key") == "totals":
            for o in outs:
                if str(o.get("name")).lower() != "over" or o.get("point") is None:
                    continue
                u = next((x for x in outs if str(x.get("name")).lower() == "under" and x.get("point") == o.get("point")), None)
                if u and all(isinstance(x, (int, float)) and x > 1 for x in (o.get("price"), u.get("price"))):
                    totals.setdefault(float(o["point"]), (float(o["price"]), float(u["price"])))
    return {"h2h": h2h, "totals": totals}


def lower_median(vals):
    s = sorted(vals)
    return s[(len(s) - 1) // 2]


def build_market(event):
    """Odds API event with bookmakers -> {'basis', 'prices', 'probs', 'hash', 'books'} or None when nothing usable."""
    books = {}
    for b in event["bookmakers"]:
        key = (b.get("key") or "").lower()
        if key:
            books[key] = _book_markets(b, event["home"], event["away"])
    prices, probs = {}, {}
    pin = books.get("pinnacle")
    if pin and pin["h2h"]:
        basis = "pinnacle"
        prices["match_result"] = dict(zip(("1", "X", "2"), pin["h2h"]))
        probs["match_result"] = dict(zip(("1", "X", "2"), devig(pin["h2h"])))
        for line, (o, u) in sorted(pin["totals"].items()):
            prices.setdefault("total_goals", {})[str(line)] = {"over": o, "under": u}
            po, pu = devig((o, u))
            probs.setdefault("total_goals", {})[str(line)] = {"over": po, "under": pu}
    else:
        basis = "median"
        full = [b["h2h"] for b in books.values() if b["h2h"]]
        if len(full) >= 3:
            prices["match_result"] = {k: lower_median([f[i] for f in full]) for i, k in enumerate(("1", "X", "2"))}
            med = [statistics.median([devig(f)[i] for f in full]) for i in range(3)]
            s = sum(med)
            probs["match_result"] = {k: med[i] / s for i, k in enumerate(("1", "X", "2"))}
        lines = sorted({ln for b in books.values() for ln in b["totals"]})
        for ln in lines:
            pairs = [b["totals"][ln] for b in books.values() if ln in b["totals"]]
            if len(pairs) >= 3:
                prices.setdefault("total_goals", {})[str(ln)] = {"over": lower_median([p[0] for p in pairs]),
                                                                "under": lower_median([p[1] for p in pairs])}
                mo = statistics.median([devig(p)[0] for p in pairs])
                probs.setdefault("total_goals", {})[str(ln)] = {"over": mo, "under": 1.0 - mo}
    if not prices:
        return None
    h = hashlib.sha1(json.dumps([basis, prices], sort_keys=True).encode()).hexdigest()
    return {"basis": basis, "prices": prices, "probs": probs, "hash": h, "books": sorted(books)}


# ---------------------------------------------------------------------------------------------------------- API-Football
DC_KEYS = ("1X", "12", "X2")
AF_NOTE = ("API-Football bookmakers: per market, Pinnacle's own prices when Pinnacle priced it completely, else the per-outcome lower median of "
           "at least 3 bookmakers; basis is 'pinnacle' when Pinnacle has a complete 1X2, else 'median'")


def _median_pairs(pairs):
    mo = statistics.median([devig(p)[0] for p in pairs])
    return {"over": lower_median([p[0] for p in pairs]), "under": lower_median([p[1] for p in pairs])}, (mo, 1.0 - mo)


def build_market_books(books):
    """API-Football bookmakers (apifootball.parse_odds item['books'], key = lower-case bookmaker name) -> the same result shape as
    build_market: {'basis', 'prices', 'probs', 'hash', 'books'} or None when nothing usable.

    Same rule as build_market for the 1X2 and for every other market: Pinnacle's own prices when Pinnacle priced the market completely,
    else at least 3 bookmakers (payout odds = per-outcome lower median, so a price some bookmaker really offered; probabilities = median of
    the individually de-vigged probabilities, renormalised). The rule is applied market by market, so a fixture whose Pinnacle entry has
    no double chance still gets one from the other bookmakers; `basis` (the database column) describes the 1X2 only.
    Keys, identical to odds_snapshots.prices and market_probabilities in API_CONTRACT.md: match_result {1,X,2}, double_chance {1X,12,X2},
    btts {yes,no}, total_goals {"0.5".."4.5": {over, under}} (lines only from apifootball.GOAL_LINES). Double chance probabilities sum to 2."""
    pin = books.get("pinnacle")
    prices, probs = {}, {}
    use_pin = bool(pin and pin.get("h2h"))
    basis = "pinnacle" if use_pin else "median"

    def pick(getter, n):
        """Pinnacle's value when complete, else the list of all complete values from every bookmaker."""
        if pin and getter(pin) is not None:
            return [getter(pin)], True
        vals = [getter(b) for b in books.values() if getter(b) is not None]
        return (vals, False) if len(vals) >= 3 else (None, False)

    # 1X2
    vals, is_pin = pick(lambda b: b.get("h2h"), 3)
    if vals and (is_pin or not use_pin):
        if is_pin:
            h = vals[0]
            prices["match_result"] = dict(zip(("1", "X", "2"), h))
            probs["match_result"] = dict(zip(("1", "X", "2"), devig(h)))
        else:
            prices["match_result"] = {k: lower_median([f[i] for f in vals]) for i, k in enumerate(("1", "X", "2"))}
            med = [statistics.median([devig(f)[i] for f in vals]) for i in range(3)]
            t = sum(med)
            probs["match_result"] = {k: med[i] / t for i, k in enumerate(("1", "X", "2"))}
    # double chance
    vals, is_pin = pick(lambda b: (tuple(b["dc"][k] for k in DC_KEYS) if b.get("dc") else None), 3)
    if vals:
        if is_pin:
            p = vals[0]
            pr = devig(p, 2.0)
            prices["double_chance"] = dict(zip(DC_KEYS, p))
        else:
            prices["double_chance"] = {k: lower_median([f[i] for f in vals]) for i, k in enumerate(DC_KEYS)}
            med = [statistics.median([devig(f, 2.0)[i] for f in vals]) for i in range(3)]
            t = sum(med)
            pr = [2.0 * m / t for m in med]
        if all(0 < x < 1 for x in pr):
            probs["double_chance"] = dict(zip(DC_KEYS, pr))
        else:
            prices.pop("double_chance")
    # both teams to score
    vals, is_pin = pick(lambda b: b.get("btts"), 2)
    if vals:
        if is_pin:
            yes, no = vals[0]
            prices["btts"] = {"yes": yes, "no": no}
            py, pn = devig((yes, no))
        else:
            prices["btts"] = {"yes": lower_median([v[0] for v in vals]), "no": lower_median([v[1] for v in vals])}
            py = statistics.median([devig(v)[0] for v in vals])
            pn = 1.0 - py
        probs["btts"] = {"yes": py, "no": pn}
    # goal lines
    for ln in sorted({ln for b in books.values() for ln in b.get("totals", {})}):
        vals, is_pin = pick(lambda b, ln=ln: b.get("totals", {}).get(ln), 2)
        if not vals:
            continue
        if is_pin:
            o, u = vals[0]
            prices.setdefault("total_goals", {})[str(ln)] = {"over": o, "under": u}
            po, pu = devig((o, u))
        else:
            pr, (po, pu) = _median_pairs(vals)
            prices.setdefault("total_goals", {})[str(ln)] = pr
        probs.setdefault("total_goals", {})[str(ln)] = {"over": po, "under": pu}
    if not prices:
        return None
    h = hashlib.sha1(json.dumps([basis, prices], sort_keys=True).encode()).hexdigest()
    return {"basis": basis, "prices": prices, "probs": probs, "hash": h, "books": sorted(books)}


def round_probs(d, nd=9):
    """Recursively round a probability dict to the database's 9 decimals."""
    return {k: (round_probs(v, nd) if isinstance(v, dict) else round(v, nd)) for k, v in d.items()}
