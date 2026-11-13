"""Team-name -> team-key resolution (reference for kotlin MlTeamResolver.resolve)."""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from normalize import normalize, token_similarity  # noqa: E402
from engine import pool_of  # noqa: E402

FUZZY_MIN = 0.67


def hint_pool(engine, comp_code):
    """Domestic league comp -> its pool; INT comps -> INT; cups/unknown -> None."""
    code = engine.canonical_comp(comp_code)
    if engine.comps[code]["family"] == "INT":
        return "INT"
    if code in engine.pools and code != "UNK" and code != "INT":
        return code
    return None


def resolve(engine, aliases, name, comp_code):
    """aliases: dict normAlias -> list of keys. Returns key (existing or new)."""
    n = normalize(name)
    hp = hint_pool(engine, comp_code)
    if hp is not None:
        k = hp + "|" + n
        if k in engine.teams:
            return k
        for cand in aliases.get(n, []):
            if pool_of(cand) == hp:
                return cand
    else:
        best = None
        best_last = -10 ** 9
        for cand in aliases.get(n, []):
            if pool_of(cand) == "INT":
                continue
            t = engine.teams.get(cand)
            if t is not None and t.last > best_last:
                best = cand
                best_last = t.last
        if best is not None:
            return best
        for t in engine.teams.values():
            if t.key.endswith("|" + n) and pool_of(t.key) != "INT" and t.last > best_last:
                best = t.key
                best_last = t.last
        if best is not None:
            return best
    # fuzzy among active teams of the hint pool (or all club pools)
    best = None
    bs = 0.0
    second = 0.0
    for t in engine.teams.values():
        p = pool_of(t.key)
        if hp is not None:
            if p != hp:
                continue
        elif p == "INT":
            continue
        pl = engine.pools.get(p, engine.pools["UNK"])
        if t.last < pl["lastDay"] - engine.hyper["activeDays"]:
            continue
        s = token_similarity(n, t.key[len(p) + 1:])
        if s > bs:
            second = bs
            bs = s
            best = t.key
        elif s > second:
            second = s
    if best is not None and bs >= FUZZY_MIN and bs > second:
        return best
    if hp is not None:
        return hp + "|" + n
    return "UNK|" + n
