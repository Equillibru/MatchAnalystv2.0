"""Reference implementation of the on-device engine (Python).

kotlin/MlEngine.kt is a line-by-line port. Every arithmetic expression here has the same operand
order as in Kotlin so the two agree to ~1e-12 (golden test tolerance 1e-6).

State layout (also the JSON layout of export/model_weights.json and of the persisted state):
  version, trainedThrough, hyper{...}, pools{code:{c,priorAtt,priorDef,gapShort,shrinkShort,gapLong,shrinkLong,lastDay}},
  comps{code:{mu,h,kMult,family,cal:[m1x2H,m1x2D,n1x2H,n1x2D,mOU,nOU,btts]}},
  calib{family:{m1x2:[wM,wK,bH,bD], n1x2:[vM,bH,bD], mOU:[uM,uK,u0], nOU:[uM,u0], btts:[tM,t0]}},
  teams:[[key, name, a, d, n, lastDay], ...]   (array => insertion order is preserved)
"""
import math

EPS = 1e-6


def clamp(x, lo, hi):
    if x < lo:
        return lo
    if x > hi:
        return hi
    return x


def logit(p):
    q = clamp(p, EPS, 1.0 - EPS)
    return math.log(q / (1.0 - q))


def sigmoid(x):
    if x >= 0.0:
        return 1.0 / (1.0 + math.exp(-x))
    e = math.exp(x)
    return e / (1.0 + e)


def devig(odds):
    """Proportional (multiplicative) de-vig. odds: list of decimal odds (all > 1)."""
    inv = [1.0 / o for o in odds]
    s = 0.0
    for v in inv:
        s += v
    return [v / s for v in inv]


def score_probs(lh, la, rho, max_goals):
    """Dixon-Coles adjusted Poisson score matrix -> [pH, pD, pA, pOver25, pBTTS]."""
    ph = [0.0] * (max_goals + 1)
    pa = [0.0] * (max_goals + 1)
    ph[0] = math.exp(-lh)
    pa[0] = math.exp(-la)
    for i in range(1, max_goals + 1):
        ph[i] = ph[i - 1] * lh / i
        pa[i] = pa[i - 1] * la / i
    tot = 0.0
    hw = 0.0
    dr = 0.0
    aw = 0.0
    ov = 0.0
    bt = 0.0
    for i in range(max_goals + 1):
        for j in range(max_goals + 1):
            p = ph[i] * pa[j]
            if i == 0 and j == 0:
                tau = 1.0 - lh * la * rho
            elif i == 0 and j == 1:
                tau = 1.0 + lh * rho
            elif i == 1 and j == 0:
                tau = 1.0 + la * rho
            elif i == 1 and j == 1:
                tau = 1.0 - rho
            else:
                tau = 1.0
            if tau < 0.0:
                tau = 0.0
            p = p * tau
            tot += p
            if i > j:
                hw += p
            elif i == j:
                dr += p
            else:
                aw += p
            if i + j >= 3:
                ov += p
            if i >= 1 and j >= 1:
                bt += p
    return [hw / tot, dr / tot, aw / tot, ov / tot, bt / tot]


class Team:
    __slots__ = ("key", "name", "a", "d", "n", "last")

    def __init__(self, key, name, a, d, n, last):
        self.key = key
        self.name = name
        self.a = a
        self.d = d
        self.n = n
        self.last = last


def pool_of(key):
    i = key.find("|")
    if i < 0:
        return "UNK"
    return key[:i]


class Engine:
    def __init__(self, state):
        self.version = state["version"]
        self.trained_through = state.get("trainedThrough", "")
        self.hyper = dict(state["hyper"])
        self.pools = {k: dict(v) for k, v in state["pools"].items()}
        self.comps = {}
        for k, v in state["comps"].items():
            c = dict(v)
            c["cal"] = list(v["cal"])
            self.comps[k] = c
        self.calib = {f: {m: list(w) for m, w in fam.items()} for f, fam in state["calib"].items()}
        self.teams = {}
        self.pool_index = {}
        for row in state["teams"]:
            t = Team(row[0], row[1], float(row[2]), float(row[3]), int(row[4]), int(row[5]))
            self._add_team(t)
        self.comp_aliases = dict(state.get("compAliases", {}))

    # ------------------------------------------------------------------ state
    def _add_team(self, t):
        self.teams[t.key] = t
        p = pool_of(t.key)
        if p not in self.pool_index:
            self.pool_index[p] = []
        self.pool_index[p].append(t)

    def to_state(self):
        return {
            "version": self.version,
            "trainedThrough": self.trained_through,
            "hyper": dict(self.hyper),
            "pools": {k: dict(v) for k, v in self.pools.items()},
            "comps": {k: dict(v) for k, v in self.comps.items()},
            "calib": {f: {m: list(w) for m, w in fam.items()} for f, fam in self.calib.items()},
            "teams": [[t.key, t.name, t.a, t.d, t.n, t.last] for t in self.teams.values()],
            "compAliases": dict(self.comp_aliases),
        }

    def _pool(self, code):
        if code in self.pools:
            return self.pools[code]
        return self.pools["UNK"]

    def pool_mean(self, pool_code):
        pl = self._pool(pool_code)
        lst = self.pool_index.get(pool_code, [])
        cutoff = pl["lastDay"] - self.hyper["activeDays"]
        sa = 0.0
        sd = 0.0
        cnt = 0
        for t in lst:
            if t.n > 0 and t.last >= cutoff:
                sa += t.a
                sd += t.d
                cnt += 1
        if cnt == 0:
            return 0.0, 0.0
        return sa / cnt, sd / cnt

    def effective(self, key, day):
        """-> (a, d, n, status) with status 0=known,1=new(prior),2=long gap,3=short gap."""
        pc = pool_of(key)
        pl = self._pool(pc)
        t = self.teams.get(key)
        if t is None:
            ma, md = self.pool_mean(pc)
            return ma + pl["priorAtt"], md + pl["priorDef"], 0, 1
        if day >= 0 and t.last >= 0:
            gap = day - t.last
            if gap > pl["gapLong"]:
                ma, md = self.pool_mean(pc)
                pa = ma + pl["priorAtt"]
                pd = md + pl["priorDef"]
                return pa + pl["shrinkLong"] * (t.a - pa), pd + pl["shrinkLong"] * (t.d - pd), t.n, 2
            if gap > pl["gapShort"]:
                ma, md = self.pool_mean(pc)
                return ma + pl["shrinkShort"] * (t.a - ma), md + pl["shrinkShort"] * (t.d - md), t.n, 3
        return t.a, t.d, t.n, 0

    def canonical_comp(self, code):
        """exact code -> trimmed upper-case code -> compAliases[upper] -> 'UNK'."""
        if code in self.comps:
            return code
        u = code.strip().upper()
        if u in self.comps:
            return u
        if u in self.comp_aliases and self.comp_aliases[u] in self.comps:
            return self.comp_aliases[u]
        return "UNK"

    def comp(self, code):
        return self.comps[self.canonical_comp(code)]

    # ------------------------------------------------------------- prediction
    def lambdas(self, comp_code, hkey, akey, day, neutral):
        cp = self.comp(comp_code)
        hp = self.hyper
        aH, dH, nH, sH = self.effective(hkey, day)
        aA, dA, nA, sA = self.effective(akey, day)
        cH = self._pool(pool_of(hkey))["c"]
        cA = self._pool(pool_of(akey))["c"]
        h = 0.0 if neutral else cp["h"]
        lh = cp["mu"] + h + (aH + 0.5 * cH) - (dA + 0.5 * cA)
        la = cp["mu"] + (aA + 0.5 * cA) - (dH + 0.5 * cH)
        lamH = clamp(math.exp(lh), hp["lamMin"], hp["lamMax"])
        lamA = clamp(math.exp(la), hp["lamMin"], hp["lamMax"])
        return lamH, lamA, (aH, dH, nH, sH), (aA, dA, nA, sA)

    def raw(self, comp_code, hkey, akey, day, neutral):
        lamH, lamA, eh, ea = self.lambdas(comp_code, hkey, akey, day, neutral)
        pr = score_probs(lamH, lamA, self.hyper["rho"], int(self.hyper["maxGoals"]))
        return lamH, lamA, pr, eh, ea

    def calibrate(self, comp_code, pr, mk1x2, mkOU):
        """pr = raw [pH,pD,pA,pO,pB]; mk1x2 = de-vigged [H,D,A] or None; mkOU = de-vigged P(over) or None.
        -> [pH,pD,pA,pO,pB] calibrated."""
        cp = self.comp(comp_code)
        cal = self.calib[cp["family"]]
        cb = cp["cal"]
        lmH = math.log(max(pr[0], EPS))
        lmD = math.log(max(pr[1], EPS))
        lmA = math.log(max(pr[2], EPS))
        if mk1x2 is not None:
            w = cal["m1x2"]
            lkH = math.log(max(mk1x2[0], EPS))
            lkD = math.log(max(mk1x2[1], EPS))
            lkA = math.log(max(mk1x2[2], EPS))
            zH = w[0] * lmH + w[1] * lkH + w[2] + cb[0]
            zD = w[0] * lmD + w[1] * lkD + w[3] + cb[1]
            zA = w[0] * lmA + w[1] * lkA
        else:
            w = cal["n1x2"]
            zH = w[0] * lmH + w[1] + cb[2]
            zD = w[0] * lmD + w[2] + cb[3]
            zA = w[0] * lmA
        m = max(zH, zD, zA)
        eH = math.exp(zH - m)
        eD = math.exp(zD - m)
        eA = math.exp(zA - m)
        s = eH + eD + eA
        pH = eH / s
        pD = eD / s
        pA = eA / s
        if mkOU is not None:
            u = cal["mOU"]
            xo = u[0] * logit(pr[3]) + u[1] * logit(mkOU) + u[2] + cb[4]
        else:
            u = cal["nOU"]
            xo = u[0] * logit(pr[3]) + u[1] + cb[5]
        t = cal["btts"]
        xb = t[0] * logit(pr[4]) + t[1] + cb[6]
        return [pH, pD, pA, sigmoid(xo), sigmoid(xb)]

    def predict(self, comp_code, hkey, akey, day=-1, neutral=False, odds1x2=None, oddsOU=None):
        mk1 = devig(odds1x2) if odds1x2 is not None else None
        mko = devig(oddsOU)[0] if oddsOU is not None else None
        lamH, lamA, pr, eh, ea = self.raw(comp_code, hkey, akey, day, neutral)
        pc = self.calibrate(comp_code, pr, mk1, mko)
        return {"lamH": lamH, "lamA": lamA, "raw": pr, "cal": pc, "mk1x2": mk1, "mkOU": mko,
                "effH": eh, "effA": ea}

    # ----------------------------------------------------------------- update
    def _sgd_calib(self, comp_code, pr, mk1, mko, hg, ag):
        cp = self.comp(comp_code)
        cal = self.calib[cp["family"]]
        cb = cp["cal"]
        hp = self.hyper
        lr = hp["calLr"]
        lrB = hp["calLrBias"]
        l2 = hp["calL2"]
        yH = 1.0 if hg > ag else 0.0
        yD = 1.0 if hg == ag else 0.0
        yA = 1.0 if hg < ag else 0.0
        yO = 1.0 if hg + ag >= 3 else 0.0
        yB = 1.0 if (hg >= 1 and ag >= 1) else 0.0
        lmH = math.log(max(pr[0], EPS))
        lmD = math.log(max(pr[1], EPS))
        lmA = math.log(max(pr[2], EPS))
        # --- no-market 1x2 (always)
        pn = self.calibrate(comp_code, pr, None, None)
        gH = pn[0] - yH
        gD = pn[1] - yD
        gA = pn[2] - yA
        w = cal["n1x2"]
        gw0 = gH * lmH + gD * lmD + gA * lmA
        w[0] = w[0] - lr * gw0
        w[1] = w[1] - lr * gH
        w[2] = w[2] - lr * gD
        cb[2] = cb[2] - lrB * (gH + l2 * cb[2])
        cb[3] = cb[3] - lrB * (gD + l2 * cb[3])
        # --- no-market OU (always)
        go = pn[3] - yO
        u = cal["nOU"]
        xm = logit(pr[3])
        u[0] = u[0] - lr * go * xm
        u[1] = u[1] - lr * go
        cb[5] = cb[5] - lrB * (go + l2 * cb[5])
        # --- btts (always)
        gb = pn[4] - yB
        t = cal["btts"]
        xb = logit(pr[4])
        t[0] = t[0] - lr * gb * xb
        t[1] = t[1] - lr * gb
        cb[6] = cb[6] - lrB * (gb + l2 * cb[6])
        # --- market versions
        if mk1 is not None:
            pm = self.calibrate(comp_code, pr, mk1, None)
            gH = pm[0] - yH
            gD = pm[1] - yD
            gA = pm[2] - yA
            lkH = math.log(max(mk1[0], EPS))
            lkD = math.log(max(mk1[1], EPS))
            lkA = math.log(max(mk1[2], EPS))
            w = cal["m1x2"]
            gw0 = gH * lmH + gD * lmD + gA * lmA
            gw1 = gH * lkH + gD * lkD + gA * lkA
            w[0] = w[0] - lr * gw0
            w[1] = w[1] - lr * gw1
            w[2] = w[2] - lr * gH
            w[3] = w[3] - lr * gD
            cb[0] = cb[0] - lrB * (gH + l2 * cb[0])
            cb[1] = cb[1] - lrB * (gD + l2 * cb[1])
        if mko is not None:
            pm = self.calibrate(comp_code, pr, None, mko)
            go = pm[3] - yO
            u = cal["mOU"]
            xk = logit(mko)
            u[0] = u[0] - lr * go * xm
            u[1] = u[1] - lr * go * xk
            u[2] = u[2] - lr * go
            cb[4] = cb[4] - lrB * (go + l2 * cb[4])

    def _get_or_create(self, key, name, a, d):
        t = self.teams.get(key)
        if t is None:
            t = Team(key, name, a, d, 0, -1)
            self._add_team(t)
        return t

    def update(self, comp_code, hkey, akey, day, neutral, hg, ag, hname="", aname="",
               odds1x2=None, oddsOU=None, learn_calib=True):
        if hkey == akey:
            return None
        hp = self.hyper
        cp = self.comp(comp_code)
        mk1 = devig(odds1x2) if odds1x2 is not None else None
        mko = devig(oddsOU)[0] if oddsOU is not None else None
        lamH, lamA, pr, eh, ea = self.raw(comp_code, hkey, akey, day, neutral)
        if learn_calib:
            self._sgd_calib(comp_code, pr, mk1, mko, hg, ag)
        aH, dH, nH, sH = eh
        aA, dA, nA, sA = ea
        cap = hp["goalCap"]
        gh = float(hg) if hg < cap else cap
        ga = float(ag) if ag < cap else cap
        rH = gh - lamH
        rA = ga - lamA
        kH = hp["k"] * cp["kMult"] * (1.0 + hp["boost"] * math.exp(-nH / hp["boostN"]))
        kA = hp["k"] * cp["kMult"] * (1.0 + hp["boost"] * math.exp(-nA / hp["boostN"]))
        th = self._get_or_create(hkey, hname, aH, dH)
        ta = self._get_or_create(akey, aname, aA, dA)
        th.a = aH + kH * rH
        th.d = dH - kH * rA
        ta.a = aA + kA * rA
        ta.d = dA - kA * rH
        th.n = th.n + 1
        ta.n = ta.n + 1
        th.last = day
        ta.last = day
        if hname:
            th.name = hname
        if aname:
            ta.name = aname
        ph = pool_of(hkey)
        pa = pool_of(akey)
        plH = self._pool(ph)
        plA = self._pool(pa)
        if day > plH["lastDay"]:
            plH["lastDay"] = day
        if day > plA["lastDay"]:
            plA["lastDay"] = day
        cp["mu"] = cp["mu"] + hp["kMu"] * cp["kMult"] * 0.5 * (rH + rA)
        if not neutral:
            cp["h"] = cp["h"] + hp["kH"] * cp["kMult"] * 0.5 * (rH - rA)
        if ph != pa:
            plH["c"] = plH["c"] + hp["kC"] * 0.5 * (rH - rA)
            plA["c"] = plA["c"] + hp["kC"] * 0.5 * (rA - rH)
        return lamH, lamA, pr
