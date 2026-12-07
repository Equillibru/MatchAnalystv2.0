package com.rk.betanalyst.v2

import android.content.Context
import com.google.android.gms.tasks.Task
import com.google.android.play.core.integrity.IntegrityManagerFactory
import com.google.android.play.core.integrity.StandardIntegrityManager.PrepareIntegrityTokenRequest
import com.google.android.play.core.integrity.StandardIntegrityManager.StandardIntegrityTokenProvider
import com.google.android.play.core.integrity.StandardIntegrityManager.StandardIntegrityTokenRequest
import com.rk.betanalyst.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.MessageDigest
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Play Integrity standard requests for the claude-proxy Edge Function (backend/supabase/functions/claude-proxy/integrity.ts).
 *
 * Each token is bound to one request: requestHash = base64url(SHA-256(userId + "\n" + body)), the same digest the server
 * recomputes. A token lifted from one call cannot be replayed onto another user or another body.
 *
 * The Google Cloud project number is public (it identifies the project, it grants nothing) and comes from the Gradle property
 * playIntegrityCloudProject. With 0 (not set up yet) no token is sent; the server then refuses unless INTEGRITY_MODE=off.
 */
object AppIntegrity {
    private val lock = Mutex()
    @Volatile private var provider: StandardIntegrityTokenProvider? = null

    /** Same digest as the server's requestHash(). Pure; unit-tested. */
    fun requestHash(userId: String, body: String): String {
        val d = MessageDigest.getInstance("SHA-256").digest("$userId\n$body".toByteArray(Charsets.UTF_8))
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(d)
    }

    /** A token for this request, or null when integrity is not configured or Play services cannot give one. */
    suspend fun token(context: Context, userId: String, body: String): String? {
        val project = BuildConfig.PLAY_INTEGRITY_CLOUD_PROJECT
        if (project == 0L) return null
        val hash = requestHash(userId, body)
        repeat(2) { attempt ->
            val p = provider(context, project) ?: return null
            try {
                return p.request(StandardIntegrityTokenRequest.builder().setRequestHash(hash).build()).await().token()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Most often INTEGRITY_TOKEN_PROVIDER_INVALID (the provider expired): prepare a new one once.
                if (attempt == 0) provider = null else return null
            }
        }
        return null
    }

    /** Prepares the provider ahead of time (call after sign-in) so the first Claude call is not slowed down. */
    suspend fun warmUp(context: Context) {
        val project = BuildConfig.PLAY_INTEGRITY_CLOUD_PROJECT
        if (project != 0L) provider(context, project)
    }

    private suspend fun provider(context: Context, project: Long): StandardIntegrityTokenProvider? = lock.withLock {
        provider ?: try {
            IntegrityManagerFactory.createStandard(context.applicationContext)
                .prepareIntegrityToken(PrepareIntegrityTokenRequest.builder().setCloudProjectNumber(project).build())
                .await()
                .also { provider = it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { cont.resume(it) }
        addOnFailureListener { cont.resumeWithException(it) }
        addOnCanceledListener { cont.cancel() }
    }
}
