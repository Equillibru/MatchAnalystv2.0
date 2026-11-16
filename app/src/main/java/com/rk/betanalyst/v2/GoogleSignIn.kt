package com.rk.betanalyst.v2

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import java.security.MessageDigest
import java.util.UUID

/** Google sign-in through Credential Manager. Returns the Google ID token and the raw nonce Supabase needs. */
object GoogleSignIn {
    data class Result(val idToken: String, val rawNonce: String)

    fun activityOf(context: Context): Activity? {
        var c: Context? = context
        while (c is ContextWrapper) { if (c is Activity) return c; c = c.baseContext }
        return null
    }

    fun sha256Hex(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    /** Throws androidx.credentials.exceptions.GetCredentialException (e.g. cancelled, no account). */
    suspend fun request(activity: Activity): Result {
        val rawNonce = UUID.randomUUID().toString()
        val option = GetSignInWithGoogleOption.Builder(V2Config.GOOGLE_WEB_CLIENT_ID)
            .setNonce(sha256Hex(rawNonce)).build()
        val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
        val response = CredentialManager.create(activity).getCredential(activity, request)
        val cred = response.credential
        if (cred is CustomCredential && cred.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
            val g = GoogleIdTokenCredential.createFrom(cred.data)
            return Result(g.idToken, rawNonce)
        }
        error("Unexpected credential type")
    }
}
