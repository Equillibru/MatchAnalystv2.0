"""The derived 'market' series: payout odds of the chosen bookmaker and de-vigged probabilities (CHANGE_REQUESTS_R2 section 1)."""
import hashlib
import json
import statistics

COST_NOTE = "pinnacle if complete 1X2, else per-outcome lower median"


def devig(prices):
    inv = [1.0 / p for p in prices]
    s = sum(inv)
    return [v / s for v in inv]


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
