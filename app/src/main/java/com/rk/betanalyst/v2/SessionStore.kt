package com.rk.betanalyst.v2

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/** The Supabase session (tokens), kept in EncryptedSharedPreferences like the v1.3 settings. */
class SessionStore(context: Context) {
    data class Session(val accessToken: String, val refreshToken: String, val userId: String, val email: String?)

    private val prefs: SharedPreferences = try {
        val key = MasterKey.Builder(context.applicationContext).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(
            context.applicationContext, "v2_session", key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    } catch (e: Exception) {
        // Same fallback idea as v1.3 settings, but tokens are short-lived; plain prefs are acceptable here.
        context.applicationContext.getSharedPreferences("v2_session_plain", Context.MODE_PRIVATE)
    }

    fun load(): Session? {
        return try {
            val a = prefs.getString("access", null) ?: return null
            val r = prefs.getString("refresh", null) ?: return null
            val u = prefs.getString("uid", null) ?: return null
            Session(a, r, u, prefs.getString("email", null))
        } catch (e: Exception) { null }
    }

    fun save(s: Session) {
        try {
            prefs.edit().putString("access", s.accessToken).putString("refresh", s.refreshToken)
                .putString("uid", s.userId).putString("email", s.email).apply()
        } catch (_: Exception) {}
    }

    fun clear() {
        try { prefs.edit().clear().apply() } catch (_: Exception) {}
    }
}
