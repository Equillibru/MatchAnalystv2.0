package com.rk.betanalyst.v2

import android.content.Context
import com.rk.betanalyst.data.FailClosedKv
import com.rk.betanalyst.data.SecureKvFactory

/**
 * The Supabase session (tokens) in encrypted storage. It fails closed (QA M-2): if the encrypted storage cannot be opened,
 * the session lives in memory only, so the user signs in again next time. It is never written to plain preferences.
 */
class SessionStore(context: Context) {
    data class Session(val accessToken: String, val refreshToken: String, val userId: String, val email: String?)

    private val kv: FailClosedKv = SecureKvFactory.create(context, "v2_session")

    /** True when the phone's secure storage could not be used and the sign-in is kept only until the app closes. */
    val memoryOnly: Boolean get() = kv.degraded

    fun load(): Session? = SessionCodec.read(kv)
    fun save(s: Session) = SessionCodec.write(kv, s)
    fun clear() = kv.clear()

    companion object {
        const val MEMORY_ONLY_NOTE = "This phone could not open its secure storage. You stay signed in only until you close the app, then you sign in again."
    }
}

/** Reading and writing a session through a [FailClosedKv]; pure, so it is unit tested. */
object SessionCodec {
    fun read(kv: FailClosedKv): SessionStore.Session? {
        val a = kv.get("access") ?: return null
        val r = kv.get("refresh") ?: return null
        val u = kv.get("uid") ?: return null
        return SessionStore.Session(a, r, u, kv.get("email"))
    }

    fun write(kv: FailClosedKv, s: SessionStore.Session) =
        kv.put(mapOf("access" to s.accessToken, "refresh" to s.refreshToken, "uid" to s.userId, "email" to s.email))
}
