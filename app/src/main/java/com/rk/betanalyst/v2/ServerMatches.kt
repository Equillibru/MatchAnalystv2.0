package com.rk.betanalyst.v2

import android.content.Context
import com.rk.betanalyst.core.AppContainer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

/**
 * Process-wide holder of the server matches shown on the Matches tab and the match detail screen, plus the on-phone
 * model's forecasts for them. Read only; the phone's numbers never leave the phone.
 */
object ServerMatches {
    data class State(
        val loading: Boolean = false,
        val signedIn: Boolean = false,
        val fixtures: List<FixtureWithForecast>? = null,
        val error: String? = null,
        val my: MyModelPhase = MyModelPhase.Loading,
        val loadedAt: Long = 0L,
        /** Set when the odds read failed although the matches loaded: quotes are then "could not load", not "none yet". */
        val oddsError: String? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    fun fixture(id: Long): FixtureWithForecast? = _state.value.fixtures?.firstOrNull { it.id == id }

    fun clear() { _state.value = State() }

    suspend fun refresh(context: Context, container: AppContainer) {
        val store = SessionStore(context)
        val session = store.load()
        if (session == null) { _state.value = State(signedIn = false); return }
        val api = SupabaseApi(store)
        _state.value = _state.value.copy(loading = true, signedIn = true, error = null)
        var oddsError: String? = null
        val list = try {
            api.upcoming().also { oddsError = it.oddsError }.fixtures
        } catch (e: SupabaseException) {
            if (e.code == 401) store.clear()
            _state.value = _state.value.copy(loading = false, signedIn = e.code != 401, error = e.message)
            return
        } catch (e: java.io.IOException) {
            _state.value = _state.value.copy(
                loading = false,
                error = "No connection. Shared forecasts need internet; the rest of the app still works offline.",
            )
            return
        } catch (e: Exception) {
            _state.value = _state.value.copy(loading = false, error = "Could not read matches: ${e.message}")
            return
        }
        _state.value = State(loading = false, signedIn = true, fixtures = list, my = MyModelPhase.Loading, loadedAt = System.currentTimeMillis(), oddsError = oddsError)
        val controller = MyModelController(context, container, api)
        val phase = controller.refresh(list) { p -> _state.value = _state.value.copy(my = p) }
        _state.value = _state.value.copy(my = phase)
    }
}

/** Filters of the Matches list (mockup chips). */
enum class MatchFilter(val label: String) { TODAY("Today"), TOMORROW("Tomorrow"), WEEKEND("Weekend"), ALL("All leagues") }

object MatchFilters {
    private fun day(iso: String, zone: ZoneId): LocalDate? = try {
        OffsetDateTime.parse(iso).atZoneSameInstant(zone).toLocalDate()
    } catch (e: Exception) { null }

    fun matches(f: MatchFilter, kickoffIso: String, today: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Boolean {
        val d = day(kickoffIso, zone) ?: return f == MatchFilter.ALL
        return when (f) {
            MatchFilter.ALL -> true
            MatchFilter.TODAY -> d == today
            MatchFilter.TOMORROW -> d == today.plusDays(1)
            // Saturday and Sunday on or after today.
            MatchFilter.WEEKEND -> !d.isBefore(today) &&
                (d.dayOfWeek == java.time.DayOfWeek.SATURDAY || d.dayOfWeek == java.time.DayOfWeek.SUNDAY)
        }
    }

    /** Today if anything is on today, else all leagues, so the first screen is never empty by default. */
    fun default(fixtures: List<FixtureWithForecast>, today: LocalDate, zone: ZoneId = ZoneId.systemDefault()): MatchFilter =
        if (fixtures.any { matches(MatchFilter.TODAY, it.kickoffAt, today, zone) }) MatchFilter.TODAY else MatchFilter.ALL
}
