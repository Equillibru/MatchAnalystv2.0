"""Consistency checks: state JSON round-trip and golden replay against the reference engine."""
import json
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from engine import Engine  # noqa: E402
from resolve import resolve  # noqa: E402
from tune import ROOT  # noqa: E402


def close(a, b, tol=1e-12):
    return all(abs(x - y) <= tol for x, y in zip(a, b))


def main():
    g = json.load(open(os.path.join(ROOT, "kotlin", "GoldenVectors.json"), encoding="utf-8"))
    e = Engine(json.loads(json.dumps(g["seed"])))
    for p in g["predictions"]:
        i = p["input"]
        hk = resolve(e, g["aliases"], i["home"], i["comp"])
        ak = resolve(e, g["aliases"], i["away"], i["comp"])
        assert (hk, ak) == (p["homeKey"], p["awayKey"])
        r = e.predict(i["comp"], hk, ak, i["day"], i["neutral"], i["odds1x2"], i["oddsOU"])
        assert close(r["cal"], p["cal"]) and close(r["raw"], p["raw"]), i
    # round trip
    e2 = Engine(json.loads(json.dumps(e.to_state())))
    assert json.dumps(e2.to_state()) == json.dumps(e.to_state())
    w = json.load(open(os.path.join(ROOT, "export", "model_weights.json"), encoding="utf-8"))
    Engine(w)
    size = os.path.getsize(os.path.join(ROOT, "export", "model_weights.json"))
    assert size < 2_000_000
    print("selfcheck OK; model_weights.json bytes =", size)


if __name__ == "__main__":
    main()
