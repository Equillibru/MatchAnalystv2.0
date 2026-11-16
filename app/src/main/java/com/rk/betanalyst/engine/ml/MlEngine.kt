package com.rk.betanalyst.engine.ml

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * Learning football model: online attack/defence ratings (Dixon-Coles Poisson) + online-calibrated
 * blend with market odds. Port of src/engine.py + src/resolve.py (numerically identical).
 *
 * Thread-safety: all public methods are @Synchronized on this instance; share one instance app-wide.
 * Cost: predict ~ 121-cell score matrix; update = one predict + a few dozen multiply-adds. No allocation-heavy work.
 *
 * @param seedJson    contents of assets/model_weights.json
 * @param aliasesJson contents of assets/team_aliases.json (may be null: then only exact/fuzzy name matching)
 * @param store       persistence of the learned state; loaded at construction if its version equals the seed's
 */
class MlEngine(
    seedJson: String,
    aliasesJson: String? = null,
    private val store: MlStateStore? = null,
    /** EV threshold (prob*odds-1) above which a selection is flagged as value. */
    @Volatile var valueThreshold: Double = 0.05
) {
    // ------------------------------------------------------------------ state
    internal class Team(val key: String, var name: String, var a: Double, var d: Double, var n: Int, var last: Int)

    internal class Pool(
        var c: Double, var priorAtt: Double, var priorDef: Double, var gapShort: Double, var shrinkShort: Double,
        var gapLong: Double, var shrinkLong: Double, var lastDay: Int
    )

    internal class Comp(var mu: Double, var h: Double, var kMult: Double, val family: String, val cal: DoubleArray)

    internal class CalFamily(
        val m1x2: DoubleArray, val n1x2: DoubleArray, val mOU: DoubleArray, val nOU: DoubleArray, val btts: DoubleArray
    )

    internal class Eff(val a: Double, val d: Double, val n: Int, val status: Int)

    private var version: String = ""
    private var trainedThrough: String = ""
    private val hyper = LinkedHashMap<String, Double>()
    private val pools = LinkedHashMap<String, Pool>()
    private val comps = LinkedHashMap<String, Comp>()
    private val calib = LinkedHashMap<String, CalFamily>()
    private val teams = LinkedHashMap<String, Team>()
    private val compAliases = LinkedHashMap<String, String>()
    private val aliases = HashMap<String, List<String>>()
    private val seen = ArrayDeque<String>()
    private val seenSet = HashSet<String>()

    private var k = 0.0
    private var boost = 0.0
    private var boostN = 1.0
    private var kMu = 0.0
    private var kH = 0.0
    private var kC = 0.0
    private var goalCap = 5.0
    private var rho = 0.0
    private var maxGoals = 10
    private var lamMin = 0.05
    private var lamMax = 8.0
    private var activeDays = 400
    private var calLr = 0.0
    private var calLrBias = 0.0
    private var calL2 = 0.0

    init {
        val seed = MlJson.obj(MlJson.parse(seedJson))
        val seedVersion = MlJson.str(seed["version"])
        var loaded = false
        val saved = try { store?.load() } catch (e: Exception) { null }
        if (saved != null) {
            try {
                val st = MlJson.obj(MlJson.parse(saved))
                if (st["version"] == seedVersion) {
                    loadState(st)
                    loaded = true
                }
            } catch (e: Exception) {
                loaded = false
            }
        }
        if (!loaded) loadState(seed)
        if (aliasesJson != null) {
            val root = MlJson.obj(MlJson.parse(aliasesJson))
            val am = root["aliases"]
            val map = if (am is Map<*, *>) MlJson.obj(am) else root
            for ((alias, keys) in map) {
                val lst = ArrayList<String>()
                for (x in MlJson.arr(keys)) lst.add(MlJson.str(x))
                aliases[alias] = lst
            }
        }
    }

    private fun loadState(st: Map<String, Any?>) {
        hyper.clear(); pools.clear(); comps.clear(); calib.clear(); teams.clear(); compAliases.clear()
        seen.clear(); seenSet.clear()
        version = MlJson.str(st["version"])
        trainedThrough = (st["trainedThrough"] as? String) ?: ""
        for ((key, v) in MlJson.obj(st["hyper"])) hyper[key] = MlJson.num(v)
        k = hyper.getValue("k")
        boost = hyper.getValue("boost")
        boostN = hyper.getValue("boostN")
        kMu = hyper.getValue("kMu")
        kH = hyper.getValue("kH")
        kC = hyper.getValue("kC")
        goalCap = hyper.getValue("goalCap")
        rho = hyper.getValue("rho")
        maxGoals = hyper.getValue("maxGoals").toInt()
        lamMin = hyper.getValue("lamMin")
        lamMax = hyper.getValue("lamMax")
        activeDays = hyper.getValue("activeDays").toInt()
        calLr = hyper.getValue("calLr")
        calLrBias = hyper.getValue("calLrBias")
        calL2 = hyper.getValue("calL2")
        for ((code, v) in MlJson.obj(st["pools"])) {
            val p = MlJson.obj(v)
            pools[code] = Pool(
                MlJson.num(p["c"]), MlJson.num(p["priorAtt"]), MlJson.num(p["priorDef"]),
                MlJson.num(p["gapShort"]), MlJson.num(p["shrinkShort"]), MlJson.num(p["gapLong"]),
                MlJson.num(p["shrinkLong"]), MlJson.num(p["lastDay"]).toInt()
            )
        }
        for ((code, v) in MlJson.obj(st["comps"])) {
            val c = MlJson.obj(v)
            comps[code] = Comp(
                MlJson.num(c["mu"]), MlJson.num(c["h"]), MlJson.num(c["kMult"]), MlJson.str(c["family"]),
                MlJson.doubles(c["cal"])
            )
        }
        for ((fam, v) in MlJson.obj(st["calib"])) {
            val f = MlJson.obj(v)
            calib[fam] = CalFamily(
                MlJson.doubles(f["m1x2"]), MlJson.doubles(f["n1x2"]), MlJson.doubles(f["mOU"]),
                MlJson.doubles(f["nOU"]), MlJson.doubles(f["btts"])
            )
        }
        for (row in MlJson.arr(st["teams"])) {
            val r = MlJson.arr(row)
            val t = Team(
                MlJson.str(r[0]), MlJson.str(r[1]), MlJson.num(r[2]), MlJson.num(r[3]),
                MlJson.num(r[4]).toInt(), MlJson.num(r[5]).toInt()
            )
            teams[t.key] = t
        }
        val ca = st["compAliases"]
        if (ca is Map<*, *>) for ((a, c) in MlJson.obj(ca)) compAliases[a] = MlJson.str(c)
        val sn = st["seen"]
        if (sn is List<*>) for (x in sn) if (x is String) { seen.addLast(x); seenSet.add(x) }
    }

    /** Serialises the full learned state (same schema as the seed, plus "seen" match ids). */
    @Synchronized
    fun exportState(): String {
        val root = LinkedHashMap<String, Any?>()
        root["version"] = version
        root["trainedThrough"] = trainedThrough
        val hp = LinkedHashMap<String, Any?>()
        for ((key, v) in hyper) hp[key] = v
        root["hyper"] = hp
        val pm = LinkedHashMap<String, Any?>()
        for ((code, p) in pools) {
            val o = LinkedHashMap<String, Any?>()
            o["c"] = p.c; o["priorAtt"] = p.priorAtt; o["priorDef"] = p.priorDef
            o["gapShort"] = p.gapShort; o["shrinkShort"] = p.shrinkShort
            o["gapLong"] = p.gapLong; o["shrinkLong"] = p.shrinkLong; o["lastDay"] = p.lastDay
            pm[code] = o
        }
        root["pools"] = pm
        val cm = LinkedHashMap<String, Any?>()
        for ((code, c) in comps) {
            val o = LinkedHashMap<String, Any?>()
            o["mu"] = c.mu; o["h"] = c.h; o["kMult"] = c.kMult; o["family"] = c.family; o["cal"] = c.cal.toList()
            cm[code] = o
        }
        root["comps"] = cm
        val fm = LinkedHashMap<String, Any?>()
        for ((fam, f) in calib) {
            val o = LinkedHashMap<String, Any?>()
            o["m1x2"] = f.m1x2.toList(); o["n1x2"] = f.n1x2.toList(); o["mOU"] = f.mOU.toList()
            o["nOU"] = f.nOU.toList(); o["btts"] = f.btts.toList()
            fm[fam] = o
        }
        root["calib"] = fm
        val tl = ArrayList<Any?>()
        for (t in teams.values) tl.add(listOf<Any?>(t.key, t.name, t.a, t.d, t.n, t.last))
        root["teams"] = tl
        val ca = LinkedHashMap<String, Any?>()
        for ((a, c) in compAliases) ca[a] = c
        root["compAliases"] = ca
        root["seen"] = seen.toList()
        return MlJson.write(root)
    }

    /** Replace the learned state (e.g. restore a backup). Throws on malformed JSON. */
    @Synchronized
    fun importState(json: String) {
        loadState(MlJson.obj(MlJson.parse(json)))
    }

    val modelVersion: String
        @Synchronized get() = version

    val trainingCutoff: String
        @Synchronized get() = trainedThrough

    // ------------------------------------------------------------------ helpers (mirror engine.py)
    private fun poolOf(key: String): String {
        val i = key.indexOf('|')
        if (i < 0) return "UNK"
        return key.substring(0, i)
    }

    private fun pool(code: String): Pool = pools[code] ?: pools.getValue("UNK")

    internal fun canonicalComp(code: String): String {
        if (comps.containsKey(code)) return code
        val u = code.trim().uppercase(java.util.Locale.ROOT)
        if (comps.containsKey(u)) return u
        val a = compAliases[u]
        if (a != null && comps.containsKey(a)) return a
        return "UNK"
    }

    private fun comp(code: String): Comp = comps.getValue(canonicalComp(code))

    private fun poolMean(poolCode: String): DoubleArray {
        val pl = pool(poolCode)
        val cutoff = pl.lastDay - activeDays
        var sa = 0.0
        var sd = 0.0
        var cnt = 0
        for (t in teams.values) {
            if (poolOf(t.key) != poolCode) continue
            if (t.n > 0 && t.last >= cutoff) {
                sa += t.a
                sd += t.d
                cnt += 1
            }
        }
        if (cnt == 0) return doubleArrayOf(0.0, 0.0)
        return doubleArrayOf(sa / cnt, sd / cnt)
    }

    private fun effective(key: String, day: Int): Eff {
        val pc = poolOf(key)
        val pl = pool(pc)
        val t = teams[key]
        if (t == null) {
            val m = poolMean(pc)
            return Eff(m[0] + pl.priorAtt, m[1] + pl.priorDef, 0, 1)
        }
        if (day >= 0 && t.last >= 0) {
            val gap = day - t.last
            if (gap.toDouble() > pl.gapLong) {
                val m = poolMean(pc)
                val pa = m[0] + pl.priorAtt
                val pd = m[1] + pl.priorDef
                return Eff(pa + pl.shrinkLong * (t.a - pa), pd + pl.shrinkLong * (t.d - pd), t.n, 2)
            }
            if (gap.toDouble() > pl.gapShort) {
                val m = poolMean(pc)
                return Eff(m[0] + pl.shrinkShort * (t.a - m[0]), m[1] + pl.shrinkShort * (t.d - m[1]), t.n, 3)
            }
        }
        return Eff(t.a, t.d, t.n, 0)
    }

    private class Raw(val lamH: Double, val lamA: Double, val pr: DoubleArray, val eh: Eff, val ea: Eff)

    private fun raw(compCode: String, hkey: String, akey: String, day: Int, neutral: Boolean): Raw {
        val cp = comp(compCode)
        val eh = effective(hkey, day)
        val ea = effective(akey, day)
        val cH = pool(poolOf(hkey)).c
        val cA = pool(poolOf(akey)).c
        val h = if (neutral) 0.0 else cp.h
        val lh = cp.mu + h + (eh.a + 0.5 * cH) - (ea.d + 0.5 * cA)
        val la = cp.mu + (ea.a + 0.5 * cA) - (eh.d + 0.5 * cH)
        val lamH = MlMath.clamp(exp(lh), lamMin, lamMax)
        val lamA = MlMath.clamp(exp(la), lamMin, lamMax)
        val pr = MlMath.scoreProbs(lamH, lamA, rho, maxGoals)
        return Raw(lamH, lamA, pr, eh, ea)
    }

    /** Learning layer. pr = raw [H,D,A,O,B]; mk1x2 de-vigged or null; mkOU de-vigged P(over) or null. */
    private fun calibrate(compCode: String, pr: DoubleArray, mk1x2: DoubleArray?, mkOU: Double?): DoubleArray {
        val cp = comp(compCode)
        val cal = calib.getValue(cp.family)
        val cb = cp.cal
        val lmH = ln(maxOf(pr[0], MlMath.EPS))
        val lmD = ln(maxOf(pr[1], MlMath.EPS))
        val lmA = ln(maxOf(pr[2], MlMath.EPS))
        val zH: Double
        val zD: Double
        val zA: Double
        if (mk1x2 != null) {
            val w = cal.m1x2
            val lkH = ln(maxOf(mk1x2[0], MlMath.EPS))
            val lkD = ln(maxOf(mk1x2[1], MlMath.EPS))
            val lkA = ln(maxOf(mk1x2[2], MlMath.EPS))
            zH = w[0] * lmH + w[1] * lkH + w[2] + cb[0]
            zD = w[0] * lmD + w[1] * lkD + w[3] + cb[1]
            zA = w[0] * lmA + w[1] * lkA
        } else {
            val w = cal.n1x2
            zH = w[0] * lmH + w[1] + cb[2]
            zD = w[0] * lmD + w[2] + cb[3]
            zA = w[0] * lmA
        }
        val m = maxOf(zH, maxOf(zD, zA))
        val eH = exp(zH - m)
        val eD = exp(zD - m)
        val eA = exp(zA - m)
        val s = eH + eD + eA
        val pH = eH / s
        val pD = eD / s
        val pA = eA / s
        val xo: Double
        if (mkOU != null) {
            val u = cal.mOU
            xo = u[0] * MlMath.logit(pr[3]) + u[1] * MlMath.logit(mkOU) + u[2] + cb[4]
        } else {
            val u = cal.nOU
            xo = u[0] * MlMath.logit(pr[3]) + u[1] + cb[5]
        }
        val t = cal.btts
        val xb = t[0] * MlMath.logit(pr[4]) + t[1] + cb[6]
        return doubleArrayOf(pH, pD, pA, MlMath.sigmoid(xo), MlMath.sigmoid(xb))
    }

    private fun sgdCalib(compCode: String, pr: DoubleArray, mk1: DoubleArray?, mko: Double?, hg: Int, ag: Int) {
        val cp = comp(compCode)
        val cal = calib.getValue(cp.family)
        val cb = cp.cal
        val lr = calLr
        val lrB = calLrBias
        val l2 = calL2
        val yH = if (hg > ag) 1.0 else 0.0
        val yD = if (hg == ag) 1.0 else 0.0
        val yA = if (hg < ag) 1.0 else 0.0
        val yO = if (hg + ag >= 3) 1.0 else 0.0
        val yB = if (hg >= 1 && ag >= 1) 1.0 else 0.0
        val lmH = ln(maxOf(pr[0], MlMath.EPS))
        val lmD = ln(maxOf(pr[1], MlMath.EPS))
        val lmA = ln(maxOf(pr[2], MlMath.EPS))
        // no-market 1x2 (always)
        val pn = calibrate(compCode, pr, null, null)
        var gH = pn[0] - yH
        var gD = pn[1] - yD
        var gA = pn[2] - yA
        var w = cal.n1x2
        var gw0 = gH * lmH + gD * lmD + gA * lmA
        w[0] = w[0] - lr * gw0
        w[1] = w[1] - lr * gH
        w[2] = w[2] - lr * gD
        cb[2] = cb[2] - lrB * (gH + l2 * cb[2])
        cb[3] = cb[3] - lrB * (gD + l2 * cb[3])
        // no-market OU (always)
        var go = pn[3] - yO
        var u = cal.nOU
        val xm = MlMath.logit(pr[3])
        u[0] = u[0] - lr * go * xm
        u[1] = u[1] - lr * go
        cb[5] = cb[5] - lrB * (go + l2 * cb[5])
        // btts (always)
        val gb = pn[4] - yB
        val t = cal.btts
        val xb = MlMath.logit(pr[4])
        t[0] = t[0] - lr * gb * xb
        t[1] = t[1] - lr * gb
        cb[6] = cb[6] - lrB * (gb + l2 * cb[6])
        // market versions
        if (mk1 != null) {
            val pm = calibrate(compCode, pr, mk1, null)
            gH = pm[0] - yH
            gD = pm[1] - yD
            gA = pm[2] - yA
            val lkH = ln(maxOf(mk1[0], MlMath.EPS))
            val lkD = ln(maxOf(mk1[1], MlMath.EPS))
            val lkA = ln(maxOf(mk1[2], MlMath.EPS))
            w = cal.m1x2
            gw0 = gH * lmH + gD * lmD + gA * lmA
            val gw1 = gH * lkH + gD * lkD + gA * lkA
            w[0] = w[0] - lr * gw0
            w[1] = w[1] - lr * gw1
            w[2] = w[2] - lr * gH
            w[3] = w[3] - lr * gD
            cb[0] = cb[0] - lrB * (gH + l2 * cb[0])
            cb[1] = cb[1] - lrB * (gD + l2 * cb[1])
        }
        if (mko != null) {
            val pm = calibrate(compCode, pr, null, mko)
            go = pm[3] - yO
            u = cal.mOU
            val xk = MlMath.logit(mko)
            u[0] = u[0] - lr * go * xm
            u[1] = u[1] - lr * go * xk
            u[2] = u[2] - lr * go
            cb[4] = cb[4] - lrB * (go + l2 * cb[4])
        }
    }

    // ------------------------------------------------------------------ name resolution (mirror resolve.py)
    private fun hintPool(compCode: String): String? {
        val code = canonicalComp(compCode)
        if (comps.getValue(code).family == "INT") return "INT"
        if (pools.containsKey(code) && code != "UNK" && code != "INT") return code
        return null
    }

    /** Resolve an app/provider team name to a model team key (existing or a new cold-start key). */
    @Synchronized
    fun resolveTeam(name: String, competition: String): String {
        val n = MlNames.normalize(name)
        val hp = hintPool(competition)
        if (hp != null) {
            val key = "$hp|$n"
            if (teams.containsKey(key)) return key
            val cands = aliases[n]
            if (cands != null) for (c in cands) if (poolOf(c) == hp) return c
        } else {
            var best: String? = null
            var bestLast = -1000000000
            val cands = aliases[n]
            if (cands != null) {
                for (c in cands) {
                    if (poolOf(c) == "INT") continue
                    val t = teams[c]
                    if (t != null && t.last > bestLast) {
                        best = c
                        bestLast = t.last
                    }
                }
            }
            if (best != null) return best
            for (t in teams.values) {
                if (t.key.endsWith("|$n") && poolOf(t.key) != "INT" && t.last > bestLast) {
                    best = t.key
                    bestLast = t.last
                }
            }
            if (best != null) return best
        }
        var best: String? = null
        var bs = 0.0
        var second = 0.0
        for (t in teams.values) {
            val p = poolOf(t.key)
            if (hp != null) {
                if (p != hp) continue
            } else if (p == "INT") {
                continue
            }
            val pl = pool(p)
            if (t.last < pl.lastDay - activeDays) continue
            val s = MlNames.tokenSimilarity(n, t.key.substring(p.length + 1))
            if (s > bs) {
                second = bs
                bs = s
                best = t.key
            } else if (s > second) {
                second = s
            }
        }
        if (best != null && bs >= FUZZY_MIN && bs > second) return best
        if (hp != null) return "$hp|$n"
        return "UNK|$n"
    }

    /**
     * v2: the model's competition code for a code, alias, provider key or name, or null when the model does not know it
     * (unknown names would otherwise silently use the generic "UNK" level). Read-only.
     */
    @Synchronized
    fun knownCompetition(code: String): String? {
        val c = canonicalComp(code)
        return if (c == "UNK") null else c
    }

    /**
     * v2: conservative team lookup for "My model". Returns the key only when the name matches a team the model already
     * holds exactly (same normalised name) or through the alias table; never by fuzzy similarity and never a new
     * cold-start key. Null means "not sure": the caller shows "My model could not match one of these teams".
     */
    @Synchronized
    fun resolveTeamExact(name: String, competition: String): String? {
        val hp = hintPool(competition) ?: return null
        val n = MlNames.normalize(name)
        if (n.isEmpty()) return null
        val key = "$hp|$n"
        if (teams.containsKey(key)) return key
        val cands = aliases[n] ?: return null
        val hits = cands.filter { poolOf(it) == hp && teams.containsKey(it) }.distinct()
        return if (hits.size == 1) hits[0] else null
    }

    /** v2: true when a settled match with this id was already learned from (duplicates are ignored by [update]). */
    @Synchronized
    fun hasSeen(matchId: String): Boolean = seenSet.contains(matchId)

    // ------------------------------------------------------------------ public API
    /**
     * Predict a fixture.
     * @param competition league/competition code or name ("E0", "EPL", "PL", "UCL", "UNL", "FRIENDLY", ...)
     * @param odds        optional bookmaker odds; enables the market blend and EV/value flags
     * @param epochDay    kick-off day (LocalDate.toEpochDay()); -1 = ignore rating staleness
     * @param neutral     neutral venue (no home advantage)
     */
    @Synchronized
    fun predict(
        home: String, away: String, competition: String, odds: MlOdds? = null,
        epochDay: Long = -1L, neutral: Boolean = false
    ): MlPrediction {
        val hkey = resolveTeam(home, competition)
        val akey = resolveTeam(away, competition)
        return predictKeys(hkey, akey, competition, odds, epochDay.toInt(), neutral, home, away)
    }

    private fun predictKeys(
        hkey: String, akey: String, competition: String, odds: MlOdds?, day: Int, neutral: Boolean,
        homeLabel: String, awayLabel: String
    ): MlPrediction {
        val compCode = canonicalComp(competition)
        val o1 = odds?.oneXTwo()
        val oo = odds?.overUnder()
        val mk1 = if (o1 != null) MlMath.devig(o1) else null
        val mko = if (oo != null) MlMath.devig(oo)[0] else null
        val r = raw(compCode, hkey, akey, day, neutral)
        val fin = calibrate(compCode, r.pr, mk1, mko)
        val mo = calibrate(compCode, r.pr, null, null)
        val values = ArrayList<MlValue>()
        if (o1 != null && mk1 != null) {
            val sel = arrayOf("1", "X", "2")
            for (i in 0..2) {
                val ev = mlExpectedValue(fin[i], o1[i])
                values.add(MlValue("1X2", sel[i], fin[i], mk1[i], o1[i], ev, ev > valueThreshold))
            }
        }
        if (oo != null && mko != null) {
            val evO = mlExpectedValue(fin[3], oo[0])
            val evU = mlExpectedValue(1.0 - fin[3], oo[1])
            values.add(MlValue("OU2.5", "Over", fin[3], mko, oo[0], evO, evO > valueThreshold))
            values.add(MlValue("OU2.5", "Under", 1.0 - fin[3], 1.0 - mko, oo[1], evU, evU > valueThreshold))
        }
        val ms = MlMath.mostLikelyScore(r.lamH, r.lamA, rho, maxGoals)
        val reasons = buildReasons(compCode, hkey, akey, r, neutral, mo, mk1, values, homeLabel, awayLabel, ms)
        return MlPrediction(
            compCode, hkey, akey, teams.containsKey(hkey), teams.containsKey(akey), r.lamH, r.lamA,
            "${ms[0]}-${ms[1]}", MlProbs.of(r.pr), MlProbs.of(mo), MlProbs.of(fin), mk1, mko, values, reasons
        )
    }

    /**
     * Learn from a settled match: updates the learning layer (using the pre-match prediction) and then
     * both teams' ratings, league scoring level/home advantage and (cross-league) league strength.
     * Persists the state via [store]. Returns false if ignored (duplicate matchId or same team twice).
     */
    @Synchronized
    fun update(m: MlSettledMatch): Boolean {
        val ok = updateNoSave(m)
        if (ok) save()
        return ok
    }

    /** Batch variant: applies all matches in the given (chronological) order and saves once. */
    @Synchronized
    fun updateAll(matches: List<MlSettledMatch>): Int {
        var n = 0
        for (m in matches) if (updateNoSave(m)) n++
        if (n > 0) save()
        return n
    }

    private fun save() {
        val s = store ?: return
        try { s.save(exportState()) } catch (e: Exception) { /* persistence failure must not break the app */ }
    }

    private fun updateNoSave(m: MlSettledMatch): Boolean {
        val id = m.matchId
        if (id != null && seenSet.contains(id)) return false
        val hkey = resolveTeam(m.home, m.competition)
        val akey = resolveTeam(m.away, m.competition)
        if (hkey == akey) return false
        val o1 = m.odds?.oneXTwo()
        val oo = m.odds?.overUnder()
        val mk1 = if (o1 != null) MlMath.devig(o1) else null
        val mko = if (oo != null) MlMath.devig(oo)[0] else null
        updateKeys(m.competition, hkey, akey, m.epochDay.toInt(), m.neutral, m.homeGoals, m.awayGoals, m.home, m.away, mk1, mko)
        if (id != null) {
            seen.addLast(id)
            seenSet.add(id)
            while (seen.size > MAX_SEEN) seenSet.remove(seen.removeFirst())
        }
        return true
    }

    private fun updateKeys(
        compCode: String, hkey: String, akey: String, day: Int, neutral: Boolean, hg: Int, ag: Int,
        hname: String, aname: String, mk1: DoubleArray?, mko: Double?
    ) {
        val cp = comp(compCode)
        val r = raw(compCode, hkey, akey, day, neutral)
        sgdCalib(compCode, r.pr, mk1, mko, hg, ag)
        val aH = r.eh.a
        val dH = r.eh.d
        val nH = r.eh.n
        val aA = r.ea.a
        val dA = r.ea.d
        val nA = r.ea.n
        val cap = goalCap
        val gh = if (hg.toDouble() < cap) hg.toDouble() else cap
        val ga = if (ag.toDouble() < cap) ag.toDouble() else cap
        val rH = gh - r.lamH
        val rA = ga - r.lamA
        val kHt = k * cp.kMult * (1.0 + boost * exp(-nH.toDouble() / boostN))
        val kAt = k * cp.kMult * (1.0 + boost * exp(-nA.toDouble() / boostN))
        var th = teams[hkey]
        if (th == null) {
            th = Team(hkey, hname, aH, dH, 0, -1)
            teams[hkey] = th
        }
        var ta = teams[akey]
        if (ta == null) {
            ta = Team(akey, aname, aA, dA, 0, -1)
            teams[akey] = ta
        }
        th.a = aH + kHt * rH
        th.d = dH - kHt * rA
        ta.a = aA + kAt * rA
        ta.d = dA - kAt * rH
        th.n = th.n + 1
        ta.n = ta.n + 1
        th.last = day
        ta.last = day
        val ph = poolOf(hkey)
        val pa = poolOf(akey)
        val plH = pool(ph)
        val plA = pool(pa)
        if (day > plH.lastDay) plH.lastDay = day
        if (day > plA.lastDay) plA.lastDay = day
        cp.mu = cp.mu + kMu * cp.kMult * 0.5 * (rH + rA)
        if (!neutral) cp.h = cp.h + kH * cp.kMult * 0.5 * (rH - rA)
        if (ph != pa) {
            plH.c = plH.c + kC * 0.5 * (rH - rA)
            plA.c = plA.c + kC * 0.5 * (rA - rH)
        }
    }

    // ------------------------------------------------------------------ explanations
    private fun pct(x: Double): String = "${(x * 100.0).roundToInt()}%"

    private fun f2(x: Double): String = ((x * 100.0).roundToInt() / 100.0).toString()

    /** rank (1 = best) of value v among active teams of the pool, by attack (useA) or defence. */
    private fun rankInPool(poolCode: String, key: String, v: Double, useA: Boolean): IntArray {
        val pl = pool(poolCode)
        val cutoff = pl.lastDay - activeDays
        var better = 0
        var total = 0
        for (t in teams.values) {
            if (poolOf(t.key) != poolCode || t.n <= 0 || t.last < cutoff || t.key == key) continue
            total++
            val x = if (useA) t.a else t.d
            if (x > v) better++
        }
        return intArrayOf(better + 1, total + 1)
    }

    private fun buildReasons(
        compCode: String, hkey: String, akey: String, r: Raw, neutral: Boolean, mo: DoubleArray,
        mk1: DoubleArray?, values: List<MlValue>, homeLabel: String, awayLabel: String, ms: IntArray
    ): List<String> {
        val out = ArrayList<String>()
        out.add("Expected goals $homeLabel ${f2(r.lamH)} - ${f2(r.lamA)} $awayLabel (most likely ${ms[0]}-${ms[1]})")
        val sides = arrayOf(Triple(hkey, r.eh, homeLabel), Triple(akey, r.ea, awayLabel))
        for ((key, e, label) in sides) {
            val p = poolOf(key)
            when (e.status) {
                1 -> out.add("$label: not in model yet - using ${if (p == "INT") "new-team" else "promoted/new-team"} prior (low confidence)")
                2 -> out.add("$label: long absence - rating pulled toward prior")
                else -> if (e.n < 10) out.add("$label: only ${e.n} rated matches - low confidence")
            }
            if (e.status != 1) {
                val mean = poolMean(p)
                val ra = rankInPool(p, key, e.a, true)
                val rd = rankInPool(p, key, e.d, false)
                out.add(
                    "$label attack ${f2(exp(e.a - mean[0]))}x avg (rank ${ra[0]}/${ra[1]} in $p), " +
                        "defence concedes ${f2(exp(mean[1] - e.d))}x avg (rank ${rd[0]}/${rd[1]})"
                )
            }
        }
        val ph = poolOf(hkey)
        val pa = poolOf(akey)
        if (ph != pa && ph != "INT" && pa != "INT") {
            val diff = pool(ph).c - pool(pa).c
            out.add("League strength $ph vs $pa: ${if (diff >= 0) "+" else ""}${f2(diff)} (log-goal units)")
        }
        if (!neutral) {
            val h = comp(compCode).h
            out.add("Home advantage in $compCode: +${pct(exp(h) - 1.0)} goals")
        } else {
            out.add("Neutral venue: no home advantage")
        }
        if (mk1 != null) {
            val sel = arrayOf("home win", "draw", "away win")
            var bi = 0
            var bd = 0.0
            for (i in 0..2) {
                val d = mo[i] - mk1[i]
                if (kotlin.math.abs(d) > kotlin.math.abs(bd)) { bd = d; bi = i }
            }
            out.add("Model ${pct(mo[bi])} vs market ${pct(mk1[bi])} on ${sel[bi]}")
        } else {
            out.add("No odds supplied: model-only probabilities (backtests: market odds are more accurate when available)")
        }
        for (v in values) {
            if (v.isValue) {
                val evp = (v.expectedValue * 1000.0).roundToInt() / 10.0
                out.add("Value: ${v.market} ${v.selection} @${v.odds} - engine ${pct(v.probability)} vs market ${pct(v.marketProbability)}, EV +$evp%")
            }
        }
        return out
    }

    // ------------------------------------------------------------------ test/debug access (same module)
    internal fun debugTeam(key: String): DoubleArray? {
        val t = teams[key] ?: return null
        return doubleArrayOf(t.a, t.d, t.n.toDouble(), t.last.toDouble())
    }

    internal fun debugComp(code: String): Comp = comp(code)
    internal fun debugPoolC(code: String): Double = pool(code).c
    internal fun debugCalib(family: String): CalFamily = calib.getValue(family)
    internal fun debugTeamCount(): Int = teams.size

    companion object {
        const val FUZZY_MIN = 0.67
        private const val MAX_SEEN = 5000
    }
}
