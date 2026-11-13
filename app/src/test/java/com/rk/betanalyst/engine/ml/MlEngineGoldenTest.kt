package com.rk.betanalyst.engine.ml

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Checks the Kotlin port against values produced by the Python reference (src/export.py).
 * Put GoldenVectors.json in app/src/test/resources/ (classpath root).
 */
class MlEngineGoldenTest {

    private val tol = 1e-6

    private fun golden(): Map<String, Any?> {
        val stream = javaClass.classLoader?.getResourceAsStream("GoldenVectors.json")
        val text = if (stream != null) {
            stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } else {
            val candidates = listOf("src/test/resources/GoldenVectors.json", "app/src/test/resources/GoldenVectors.json")
            val f = candidates.map { File(it) }.firstOrNull { it.exists() }
            assertNotNull("GoldenVectors.json not found on classpath or in src/test/resources", f)
            f!!.readText(Charsets.UTF_8)
        }
        return MlJson.obj(MlJson.parse(text))
    }

    private fun newEngine(g: Map<String, Any?>, store: MlStateStore? = null): MlEngine =
        MlEngine(MlJson.write(g["seed"]), MlJson.write(g["aliases"]), store)

    private fun odds(input: Map<String, Any?>): MlOdds? {
        val o1 = input["odds1x2"]
        val oo = input["oddsOU"]
        if (o1 == null && oo == null) return null
        val a = if (o1 != null) MlJson.doubles(o1) else null
        val b = if (oo != null) MlJson.doubles(oo) else null
        return MlOdds(a?.get(0), a?.get(1), a?.get(2), b?.get(0), b?.get(1))
    }

    private fun probsArray(p: MlProbs): DoubleArray = doubleArrayOf(p.home, p.draw, p.away, p.over25, p.bttsYes)

    private fun assertArr(msg: String, exp: DoubleArray, act: DoubleArray) {
        assertEquals("$msg length", exp.size, act.size)
        for (i in exp.indices) assertEquals("$msg[$i]", exp[i], act[i], tol)
    }

    private fun checkPrediction(msg: String, e: MlEngine, exp: Map<String, Any?>, input: Map<String, Any?>) {
        val p = e.predict(
            MlJson.str(input["home"]), MlJson.str(input["away"]), MlJson.str(input["comp"]), odds(input),
            MlJson.num(input["day"]).toLong(), input["neutral"] == true
        )
        assertEquals("$msg homeKey", MlJson.str(exp["homeKey"]), p.homeKey)
        assertEquals("$msg awayKey", MlJson.str(exp["awayKey"]), p.awayKey)
        assertEquals("$msg lamH", MlJson.num(exp["lamH"]), p.lambdaHome, tol)
        assertEquals("$msg lamA", MlJson.num(exp["lamA"]), p.lambdaAway, tol)
        assertArr("$msg raw", MlJson.doubles(exp["raw"]), probsArray(p.raw))
        assertArr("$msg cal", MlJson.doubles(exp["cal"]), probsArray(p.final))
        assertArr("$msg modelOnly", MlJson.doubles(exp["modelOnly"]), probsArray(p.modelOnly))
        assertTrue("$msg reasons", p.reasons.isNotEmpty())
    }

    @Test
    fun normalizeMatchesPython() {
        val g = golden()
        for (row in MlJson.arr(g["normalize"])) {
            val r = MlJson.arr(row)
            assertEquals("normalize(${r[0]})", MlJson.str(r[1]), MlNames.normalize(MlJson.str(r[0])))
        }
        for (row in MlJson.arr(g["similarity"])) {
            val r = MlJson.arr(row)
            assertEquals(
                "similarity(${r[0]},${r[1]})", MlJson.num(r[2]),
                MlNames.tokenSimilarity(MlJson.str(r[0]), MlJson.str(r[1])), 1e-12
            )
        }
        for (row in MlJson.arr(g["devig"])) {
            val r = MlJson.arr(row)
            assertArr("devig", MlJson.doubles(r[1]), MlMath.devig(MlJson.doubles(r[0])))
        }
    }

    @Test
    fun predictionsMatchPython() {
        val g = golden()
        val e = newEngine(g)
        var i = 0
        for (row in MlJson.arr(g["predictions"])) {
            val exp = MlJson.obj(row)
            checkPrediction("prediction#$i", e, exp, MlJson.obj(exp["input"]))
            i++
        }
    }

    private fun runUpdates(g: Map<String, Any?>, e: MlEngine) {
        val probes = listOf(
            mapOf<String, Any?>("home" to "Man United", "away" to "Brand New FC", "comp" to "E0", "neutral" to false,
                "odds1x2" to listOf(1.5, 4.2, 6.5), "oddsOU" to listOf(1.8, 2.0)),
            mapOf<String, Any?>("home" to "Slovakia", "away" to "Czech Republic", "comp" to "INT_Q", "neutral" to false,
                "odds1x2" to null, "oddsOU" to null),
            mapOf<String, Any?>("home" to "Chelsea", "away" to "Benfica", "comp" to "UCL", "neutral" to false,
                "odds1x2" to null, "oddsOU" to null)
        )
        var s = 0
        for (row in MlJson.arr(g["updates"])) {
            val step = MlJson.obj(row)
            val inp = MlJson.obj(step["input"])
            val comp = MlJson.str(inp["comp"])
            val hk = e.resolveTeam(MlJson.str(inp["home"]), comp)
            val ak = e.resolveTeam(MlJson.str(inp["away"]), comp)
            assertEquals("step$s homeKey", MlJson.str(step["homeKey"]), hk)
            assertEquals("step$s awayKey", MlJson.str(step["awayKey"]), ak)
            val day = MlJson.num(inp["day"]).toLong()
            val ok = e.update(
                MlSettledMatch(
                    MlJson.str(inp["home"]), MlJson.str(inp["away"]), comp, day,
                    MlJson.num(inp["homeGoals"]).toInt(), MlJson.num(inp["awayGoals"]).toInt(),
                    inp["neutral"] == true, odds(inp), "golden-$s"
                )
            )
            assertTrue("step$s applied", ok)
            assertArr("step$s homeTeam", MlJson.doubles(step["homeTeam"]), e.debugTeam(hk)!!)
            assertArr("step$s awayTeam", MlJson.doubles(step["awayTeam"]), e.debugTeam(ak)!!)
            val cm = MlJson.doubles(step["compMuH"])
            val c = e.debugComp(comp)
            assertEquals("step$s mu", cm[0], c.mu, tol)
            assertEquals("step$s h", cm[1], c.h, tol)
            assertArr("step$s compCal", MlJson.doubles(step["compCal"]), c.cal)
            for ((fam, fv) in MlJson.obj(step["calib"])) {
                val f = MlJson.obj(fv)
                val kc = e.debugCalib(fam)
                assertArr("step$s $fam m1x2", MlJson.doubles(f["m1x2"]), kc.m1x2)
                assertArr("step$s $fam n1x2", MlJson.doubles(f["n1x2"]), kc.n1x2)
                assertArr("step$s $fam mOU", MlJson.doubles(f["mOU"]), kc.mOU)
                assertArr("step$s $fam nOU", MlJson.doubles(f["nOU"]), kc.nOU)
                assertArr("step$s $fam btts", MlJson.doubles(f["btts"]), kc.btts)
            }
            for ((pc, v) in MlJson.obj(step["poolC"])) assertEquals("step$s pool $pc c", MlJson.num(v), e.debugPoolC(pc), tol)
            val probeDay = MlJson.num(MlJson.obj(MlJson.obj(MlJson.arr(g["updates"])[0])["input"])["day"]) + 10.0
            var j = 0
            for (pr in MlJson.arr(step["probes"])) {
                val inputWithDay = LinkedHashMap(probes[j])
                inputWithDay["day"] = probeDay
                checkPrediction("step$s probe$j", e, MlJson.obj(pr), inputWithDay)
                j++
            }
            s++
        }
        assertEquals("team count", MlJson.num(MlJson.obj(g["finalState"])["teamCount"]).toInt(), e.debugTeamCount())
    }

    @Test
    fun updatesMatchPython() {
        val g = golden()
        val e = newEngine(g)
        runUpdates(g, e)
        // duplicate match id is ignored
        val first = MlJson.obj(MlJson.obj(MlJson.arr(g["updates"])[0])["input"])
        val dup = e.update(
            MlSettledMatch(MlJson.str(first["home"]), MlJson.str(first["away"]), MlJson.str(first["comp"]),
                MlJson.num(first["day"]).toLong(), 1, 1, false, null, "golden-0")
        )
        assertTrue("duplicate ignored", !dup)
    }

    @Test
    fun persistenceRoundTrip() {
        val g = golden()
        val mem = object : MlStateStore {
            var v: String? = null
            override fun load(): String? = v
            override fun save(json: String) { v = json }
        }
        val e = newEngine(g, mem)
        runUpdates(g, e)
        assertNotNull("state saved", mem.v)
        val e2 = newEngine(g, mem) // must pick up the saved (learned) state, not the seed
        val last = MlJson.obj(MlJson.arr(g["updates"]).last())
        val probeDay = MlJson.num(MlJson.obj(MlJson.obj(MlJson.arr(g["updates"])[0])["input"])["day"]) + 10.0
        val probe = mapOf<String, Any?>("home" to "Man United", "away" to "Brand New FC", "comp" to "E0",
            "neutral" to false, "odds1x2" to listOf(1.5, 4.2, 6.5), "oddsOU" to listOf(1.8, 2.0), "day" to probeDay)
        checkPrediction("roundtrip", e2, MlJson.obj(MlJson.arr(last["probes"])[0]), probe)
        assertEquals(e.exportState(), e2.exportState())
    }
}
