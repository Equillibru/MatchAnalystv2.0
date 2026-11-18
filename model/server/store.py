"""Supabase REST writer (service role) and an in-memory stand-in that also emulates the forecast trigger, for offline tests."""
import json
import urllib.parse

from . import util

SCALE = 10 ** 9


class StoreError(Exception):
    pass


class SupabaseStore:
    def __init__(self, url, service_key, send=util.real_send, get=util.real_get):
        u = url.strip().rstrip("/")
        if u.endswith("/rest/v1"):  # tolerate the REST address being pasted as the project URL
            u = u[: -len("/rest/v1")]
        self.base = u + "/rest/v1/"
        self.h = {"apikey": service_key, "Authorization": "Bearer " + service_key}
        self.send, self.get = send, get

    def _qs(self, params):
        return urllib.parse.urlencode(params or {}, safe="().,*:")

    def select(self, table, params=None):
        status, _, body = self.get(self.base + table + "?" + self._qs(params), self.h)
        if status != 200:
            raise StoreError("select %s: HTTP %s %s" % (table, status, body[:200]))
        return json.loads(body)

    def insert(self, table, rows, on_conflict=None, ignore_duplicates=False):
        rows = rows if isinstance(rows, list) else [rows]
        if not rows:
            return []
        prefer = ["return=representation"] + (["resolution=ignore-duplicates"] if ignore_duplicates else [])
        q = "?on_conflict=" + on_conflict if on_conflict else ""
        status, body = self.send("POST", self.base + table + q, dict(self.h, Prefer=",".join(prefer)), rows)
        if status not in (200, 201):
            raise StoreError("insert %s: HTTP %s %s" % (table, status, body[:300]))
        return json.loads(body) if body else []

    def update(self, table, params, values):
        status, body = self.send("PATCH", self.base + table + "?" + self._qs(params),
                                 dict(self.h, Prefer="return=representation"), values)
        if status not in (200, 204):
            raise StoreError("update %s: HTTP %s %s" % (table, status, body[:300]))
        return json.loads(body) if body else []

    def delete(self, table, params):
        if not params:
            raise StoreError("refusing to delete without a filter")
        status, body = self.send("DELETE", self.base + table + "?" + self._qs(params), dict(self.h, Prefer="return=representation"), None)
        if status not in (200, 204):
            raise StoreError("delete %s: HTTP %s %s" % (table, status, body[:300]))
        return json.loads(body) if body else []

    def rpc(self, fn, args):
        status, body = self.send("POST", self.base + "rpc/" + fn, self.h, args)
        if status not in (200, 204):
            raise StoreError("rpc %s: HTTP %s %s" % (fn, status, body[:300]))
        return json.loads(body) if body else None


# ---------------------------------------------------------------------------------------------
# Python re-implementation of private.grid_valid / private.grid_markets (0001_init.sql; tail limit 0.02 since 0005)
# ---------------------------------------------------------------------------------------------
def sql_grid_valid(g):
    try:
        if g["max_goals"] != 10 or abs(g["unit"] - 1e-9) > 1e-18 or not (0 <= g["tail_mass"] <= 0.02):
            return False
        n = g["n"]
        if len(n) != 11 or any(len(r) != 11 for r in n):
            return False
        flat = [v for r in n for v in r]
        return all(isinstance(v, int) and not isinstance(v, bool) and v >= 0 for v in flat) and sum(flat) == SCALE
    except (KeyError, TypeError):
        return False


def sql_grid_markets(g):
    cells = [(i, j, v) for i, r in enumerate(g["n"]) for j, v in enumerate(r)]

    def s(pred):
        return round(sum(v for i, j, v in cells if pred(i, j)) / 1e9, 9)
    return {"match_result": {"1": s(lambda i, j: i > j), "X": s(lambda i, j: i == j), "2": s(lambda i, j: i < j)},
            "double_chance": {"1X": s(lambda i, j: i >= j), "12": s(lambda i, j: i != j), "X2": s(lambda i, j: i <= j)},
            "btts": {"yes": s(lambda i, j: i > 0 and j > 0), "no": s(lambda i, j: i == 0 or j == 0)},
            "total_goals": {"%.1f" % (x + 0.5): {"over": s(lambda i, j, l=x + 0.5: i + j > l),
                                                 "under": s(lambda i, j, l=x + 0.5: i + j < l)} for x in range(5)}}


def sql_close(expected, got, tol):
    if isinstance(expected, dict):
        return isinstance(got, dict) and all(k in got and sql_close(v, got[k], tol) for k, v in expected.items())
    return isinstance(got, (int, float)) and abs(expected - got) <= tol


class MemoryStore:
    UNIQUE = {"fixtures": [("football_data_id",), ("odds_api_id",), ("api_football_id",)], "teams": [("football_data_id",), ("api_football_id",)],
              "model_params": [("version",)],
              "forecasts": [("fixture_id", "kind", "odds_snapshot_id", "model_version", "params_version")]}

    def __init__(self, now):
        self.t = {}
        self.ids = {}
        self.now = now          # callable returning aware datetime
        self.calls = []

    # -- filtering -------------------------------------------------------------------------
    @staticmethod
    def _cmp(val, cond):
        op, _, arg = cond.partition(".")
        if op == "is":
            return (val is None) == (arg == "null")
        if op == "in":
            return str(val) in arg.strip("()").split(",")
        if isinstance(val, bool):
            val = "true" if val else "false"
        if op == "eq":
            return str(val) == arg
        if val is None:
            return False
        try:
            a, b = (float(val), float(arg))
        except (TypeError, ValueError):
            a, b = str(val), arg
        return {"gt": a > b, "gte": a >= b, "lt": a < b, "lte": a <= b, "neq": a != b}[op]

    def _rows(self, table, params):
        out = list(self.t.get(table, []))
        for k, cond in (params or {}).items():
            if k in ("select", "order", "limit"):
                continue
            out = [r for r in out if self._cmp(r.get(k), cond)]
        if params and "order" in params:
            col, _, d = params["order"].partition(".")
            out.sort(key=lambda r: (r.get(col) is None, r.get(col)), reverse=(d == "desc"))
        if params and "limit" in params:
            out = out[:int(params["limit"])]
        return out

    def select(self, table, params=None):
        self.calls.append(("select", table))
        return [dict(r) for r in self._rows(table, params)]

    # -- writes -----------------------------------------------------------------------------
    def _check_unique(self, table, row):
        for cols in self.UNIQUE.get(table, []):
            vals = tuple(row.get(c) for c in cols)
            if table != "forecasts" and any(v is None for v in vals):
                continue
            for r in self.t.get(table, []):
                if tuple(r.get(c) for c in cols) == vals:
                    return True
        return False

    def _guard_forecast(self, row):
        fx = next((f for f in self.t.get("fixtures", []) if f["id"] == row["fixture_id"]), None)
        if fx is None:
            raise StoreError("forecast: unknown fixture")
        if util.parse_iso(fx["kickoff_at"]) <= self.now():
            raise StoreError("a forecast must be stored before kickoff")
        kind, g, mp = row["kind"], row.get("scoreline_table"), row.get("market_probabilities")
        if kind == "market":
            if g is not None or not isinstance(mp, dict) or not ("match_result" in mp or "total_goals" in mp):
                raise StoreError("bad market forecast")
        elif g is None:
            if kind != "on_device":
                raise StoreError("%s forecast needs a grid" % kind)
        else:
            if not sql_grid_valid(g):
                raise StoreError("scoreline_table must be 11 x 11 non-negative integers summing to 1000000000")
            if not sql_close(sql_grid_markets(g), mp, 1e-9):
                raise StoreError("market_probabilities must have every key and match the grid within 1e-9")
        if row.get("basis") == "model_only" and row.get("blend_weight") != 0:
            raise StoreError("model_only needs blend_weight 0")
        if row.get("basis") == "market_only" and row.get("blend_weight") != 1:
            raise StoreError("market_only needs blend_weight 1")
        if row.get("params_version") is not None and not any(
                p["version"] == row["params_version"] for p in self.t.get("model_params", [])):
            raise StoreError("unknown params_version")

    def insert(self, table, rows, on_conflict=None, ignore_duplicates=False):
        rows = rows if isinstance(rows, list) else [rows]
        out = []
        for row in rows:
            row = dict(row)
            self.calls.append(("insert", table))
            if table == "forecasts":
                row.setdefault("odds_snapshot_id", None)
                row.setdefault("params_version", None)
            if table == "odds_snapshots" and (row["bookmaker"] == "market") != (row.get("source") == "derived"):
                raise StoreError("market row must be derived")
            if self._check_unique(table, row):
                if ignore_duplicates:
                    continue
                raise StoreError("duplicate key in %s" % table)
            if table == "forecasts":
                self._guard_forecast(row)
                row["created_at"] = util.iso(self.now())
            self.ids[table] = self.ids.get(table, 0) + 1
            if table != "model_params":
                row.setdefault("id", self.ids[table])
            if table == "fixtures":
                row.setdefault("status", "scheduled")
            if table == "api_spend_log":
                row.setdefault("created_at", util.iso(self.now()))
            if table == "job_runs":
                row.setdefault("started_at", util.iso(self.now()))
            if table in ("odds_snapshots",):
                row.setdefault("fetched_at", util.iso(self.now()))
                row.setdefault("last_seen_at", row["fetched_at"])
                row.setdefault("is_closing", False)
            self.t.setdefault(table, []).append(row)
            out.append(dict(row))
        return out

    def update(self, table, params, values):
        out = []
        for r in self._rows(table, params):
            self.calls.append(("update", table))
            if table == "forecasts":
                allowed = {"closing_odds", "closing_odds_snapshot_id", "closing_recorded_at"}
                if set(values) - allowed or r.get("closing_recorded_at"):
                    raise StoreError("a forecast is immutable; closing odds can be attached once")
            r.update(values)
            out.append(dict(r))
        return out

    def delete(self, table, params):
        if not params:
            raise StoreError("refusing to delete without a filter")
        gone = self._rows(table, params)
        if table == "odds_snapshots":      # the live database refuses this: set-null on a forecast trips the immutability guard
            ids = {g["id"] for g in gone}
            if any(f.get(c) in ids for f in self.t.get("forecasts", []) for c in ("odds_snapshot_id", "closing_odds_snapshot_id")):
                raise StoreError("delete odds_snapshots: forecasts still reference them (delete forecasts first)")
        self.calls.append(("delete", table))
        self.t[table] = [r for r in self.t.get(table, []) if r not in gone]
        if table == "odds_snapshots":      # on delete set null
            for f in self.t.get("forecasts", []):
                for col in ("odds_snapshot_id", "closing_odds_snapshot_id"):
                    if any(f.get(col) == g["id"] for g in gone):
                        f[col] = None
        return [dict(r) for r in gone]

    def rpc(self, fn, args):
        self.calls.append(("rpc", fn))
        if fn in getattr(self, "fail_rpc", ()):
            raise StoreError("rpc %s: HTTP 500 simulated failure" % fn)
        return 0 if fn == "close_due_tournaments" else {"legs_settled": 0, "bets_settled": 0}
