package com.rk.betanalyst.ui.common

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.rk.betanalyst.core.AppContainer
import com.rk.betanalyst.core.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Simple factory: receives the AppContainer and a constructor lambda. */
class AppVmFactory(
    private val container: AppContainer,
    private val creator: (AppContainer) -> ViewModel,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = creator(container) as T
}

/**
 * Process-wide observable wrapper around SettingsStore.activeTournamentId, so every screen
 * reacts when the user switches tournament (SettingsStore itself is not observable).
 */
class ActiveTournamentStore private constructor(private val settings: SettingsStore) {
    private val _id = MutableStateFlow(readSafely())
    val id: StateFlow<Long?> = _id.asStateFlow()

    private fun readSafely(): Long? = try {
        settings.activeTournamentId
    } catch (e: Exception) {
        null
    }

    fun set(id: Long?) {
        if (_id.value == id) return
        _id.value = id
        try {
            settings.activeTournamentId = id
        } catch (e: Exception) {
            // keep in-memory value even if persisting failed
        }
    }

    companion object {
        @Volatile
        private var instance: ActiveTournamentStore? = null

        fun get(container: AppContainer): ActiveTournamentStore =
            instance ?: synchronized(this) {
                instance ?: ActiveTournamentStore(container.settings).also { instance = it }
            }
    }
}

/** Runs [block] and wraps failures (never swallows coroutine cancellation). */
suspend fun <T> attempt(block: suspend () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}

/** Specific, user-visible description: type, message and root cause (the user must see what failed). */
fun Throwable.readable(): String {
    val head = "${this::class.java.simpleName}: ${message?.takeIf { it.isNotBlank() } ?: "(no message)"}"
    val root = generateSequence(cause) { it.cause }.lastOrNull()
    return if (root != null && root !== this) {
        "$head\nCause: ${root::class.java.simpleName}: ${root.message ?: "(no message)"}"
    } else {
        head
    }
}
