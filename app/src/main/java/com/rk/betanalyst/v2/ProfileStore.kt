package com.rk.betanalyst.v2

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.IOException

/**
 * The signed-in person's own profile (display name, preset avatar). Read from `profiles`, written with an UPDATE of
 * display_name and avatar_id only (the column grant). Memory only; nothing is cached on disk.
 * Saving is optimistic: the screen changes at once and goes back, with a plain sentence, if the server refuses.
 */
object ProfileStore {
    data class State(
        val signedIn: Boolean = false,
        val email: String? = null,
        val displayName: String? = null,
        val avatarId: Int = AvatarCatalog.DEFAULT_ID,
        val saving: Boolean = false,
        val message: String? = null,
    ) {
        val initials: String get() = AvatarCatalog.initials(displayName, email)
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    fun clear() { _state.value = State() }
    fun clearMessage() { _state.value = _state.value.copy(message = null) }

    suspend fun refresh(context: Context) {
        val store = SessionStore(context)
        val session = store.load()
        if (session == null) { _state.value = State(); LocalPhotoStore.clear(context); return }
        _state.value = _state.value.copy(signedIn = true, email = session.email)
        LocalPhotoStore.load(context)
        try {
            val p = SupabaseApi(store).myProfile(session.userId)
            if (p != null) _state.value = _state.value.copy(displayName = p.displayName, avatarId = AvatarCatalog.normalise(p.avatarId))
        } catch (e: SupabaseException) {
            if (e.code != 401) _state.value = _state.value.copy(message = ProfileEdit.errorText(e.code))
        } catch (e: IOException) {
            // Offline: keep what is shown.
        } catch (e: Exception) { /* unreadable answer: keep what is shown */ }
    }

    /** Picks a preset. Shows it at once; on failure goes back to the previous one and says why. */
    suspend fun setAvatar(context: Context, id: Int) {
        val n = AvatarCatalog.normalise(id)
        val before = _state.value
        if (n == before.avatarId || before.saving) return
        _state.value = before.copy(avatarId = n, saving = true, message = null)
        val err = save(context, ProfileEdit.patchBody(null, n))
        _state.value = if (err == null) _state.value.copy(saving = false)
        else _state.value.copy(avatarId = before.avatarId, saving = false, message = err)
    }

    /** Returns null when saved, otherwise the sentence to show. */
    suspend fun setName(context: Context, raw: String): String? {
        ProfileEdit.nameProblem(raw)?.let { return it }
        val before = _state.value
        val name = raw.trim()
        if (name == before.displayName) return null
        _state.value = before.copy(displayName = name, saving = true, message = null)
        val err = save(context, ProfileEdit.patchBody(name, null))
        _state.value = if (err == null) _state.value.copy(saving = false)
        else _state.value.copy(displayName = before.displayName, saving = false, message = err)
        return err
    }

    private suspend fun save(context: Context, body: String): String? {
        val store = SessionStore(context)
        val session = store.load() ?: return ProfileEdit.errorText(401)
        return try {
            val r = SupabaseApi(store).patchProfile(session.userId, body)
            if (r.code in 200..299) { if (ProfileEdit.rowUpdated(r.body)) null else ProfileEdit.errorText(409) } else ProfileEdit.errorText(r.code)
        } catch (e: SupabaseException) { ProfileEdit.errorText(e.code) }
        catch (e: IOException) { ProfileEdit.errorText(null) }
        catch (e: Exception) { ProfileEdit.errorText(500) }
    }
}
