package com.rk.betanalyst.v2

import android.content.Context
import com.rk.betanalyst.core.AppContainer
import com.rk.betanalyst.engine.ml.MlEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

sealed interface MyModelPhase {
    object Loading : MyModelPhase
    data class CatchingUp(val n: Int) : MyModelPhase
    data class Ready(val results: Map<Long, MyModelResult>, val learnedFrom: Int) : MyModelPhase
    object Error : MyModelPhase
}

/**
 * Keeps the on-device model learning from server results and produces its forecasts for the listed fixtures.
 * Read only against the server; the phone's numbers never leave the phone.
 *
 * State: the model's own file (`ml_state.json`, written by [MlEngine]) plus two small preferences: the kickoff time up to
 * which server results were read, and how many matches this phone has learned from the server.
 */
class MyModelController(context: Context, private val container: AppContainer, private val api: SupabaseApi) {
    private val prefs = context.applicationContext.getSharedPreferences("my_model_feed", Context.MODE_PRIVATE)

    private fun engine(): MlEngine? = container.ml

    fun learnedFrom(): Int = prefs.getInt(KEY_COUNT, 0)

    /** Reads new results, learns from them, then forecasts [fixtures]. [onPhase] reports "catching up". */
    suspend fun refresh(fixtures: List<FixtureWithForecast>, onPhase: (MyModelPhase) -> Unit): MyModelPhase =
        withContext(Dispatchers.Default) {
            val engine = try { engine() } catch (e: Throwable) { null } ?: return@withContext MyModelPhase.Error
            val mapper = MyModelMapper(engine)
            try {
                catchUp(engine, mapper, onPhase)
            } catch (e: Exception) {
                // Offline or the server refused: keep what the phone already knows and forecast with it.
            }
            try {
                val now = System.currentTimeMillis()
                val res = fixtures.filter { it.forecast != null }.associate { it.id to mapper.forecast(it, now) }
                MyModelPhase.Ready(res, learnedFrom())
            } catch (e: Exception) {
                MyModelPhase.Error
            }
        }

    private suspend fun catchUp(engine: MlEngine, mapper: MyModelMapper, onPhase: (MyModelPhase) -> Unit) {
        // Start a week before the last position: late results for earlier kickoffs are picked up, and the model
        // ignores a match it has already learned from (match id "sv:<fixture id>").
        var after = startIso(engine)
        val fetched = ArrayList<SettledFixture>()
        var pages = 0
        while (pages < MAX_PAGES) {
            val page = api.finishedFixtures(after, PAGE)
            fetched.addAll(page)
            pages++
            if (page.size < PAGE) break
            after = page.last().kickoffAt
        }
        if (fetched.isEmpty()) return
        val fresh = fetched.filter { !engine.hasSeen("sv:${it.id}") }
        val ko = fresh.associate { it.id to it.kickoffAt }
        val odds = if (fresh.isEmpty()) emptyMap() else try { api.marketOdds(fresh.map { it.id }, ko) } catch (e: Exception) { emptyMap() }
        val matches = fresh.map { it.copy(odds = odds[it.id]) }.mapNotNull { mapper.settled(it) }
        if (matches.isNotEmpty()) {
            onPhase(MyModelPhase.CatchingUp(matches.size))
            val n = engine.updateAll(matches.sortedBy { it.epochDay })
            prefs.edit().putInt(KEY_COUNT, learnedFrom() + n).apply()
        }
        // Everything read (learned or deliberately skipped) is behind the position now.
        val latest = fetched.maxByOrNull {
            try { java.time.OffsetDateTime.parse(it.kickoffAt).toInstant() } catch (e: Exception) { Instant.EPOCH }
        }!!
        prefs.edit().putString(KEY_THROUGH, latest.kickoffAt).apply()
    }

    private fun startIso(engine: MlEngine): String {
        val saved = prefs.getString(KEY_THROUGH, null)
        val base: Instant = try {
            if (saved != null) Instant.parse(normalise(saved)).minusSeconds(7 * 86_400L)
            else LocalDate.parse(engine.trainingCutoff).atStartOfDay().toInstant(ZoneOffset.UTC)
        } catch (e: Exception) {
            Instant.now().minusSeconds(60L * 86_400L)
        }
        return base.toString()
    }

    private fun normalise(iso: String): String =
        java.time.OffsetDateTime.parse(iso).toInstant().toString()

    private companion object {
        const val KEY_THROUGH = "read_through"
        const val KEY_COUNT = "learned_from_server"
        const val PAGE = 200
        const val MAX_PAGES = 10
    }
}
