package com.rk.betanalyst.data.remote

import com.rk.betanalyst.data.ApiCacheEntity
import com.rk.betanalyst.data.ApiDao
import com.rk.betanalyst.data.ApiUsageEntity
import com.rk.betanalyst.data.AppDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException

internal class HttpResult(val code: Int, val body: String, val headers: Headers)

internal object Http {
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .callTimeout(40, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    /** Blocking OkHttp call moved to Dispatchers.IO. Throws IOException on network failure. */
    suspend fun get(url: HttpUrl, headers: Map<String, String>): HttpResult = withContext(Dispatchers.IO) {
        val builder = Request.Builder().url(url).get()
        for ((k, v) in headers) builder.header(k, v)
        client.newCall(builder.build()).execute().use { resp ->
            HttpResult(resp.code, resp.body?.string() ?: "", resp.headers)
        }
    }
}

/**
 * Response cache + request counters. Uses the Room tables when the database is open
 * (AppDatabase.peek()), otherwise an in-memory fallback. All failures are swallowed: the cache
 * is an optimisation, never a reason to fail a request.
 */
internal class ApiStore {
    private val memCache = ConcurrentHashMap<String, ApiCacheEntity>()
    private val memUsage = ConcurrentHashMap<String, Long>()

    private fun dao(): ApiDao? = AppDatabase.peek()?.apiDao()

    suspend fun cached(key: String, maxAgeMs: Long, now: Long): String? {
        val e = safe { dao()?.cache(key) } ?: memCache[key]
        return if (e != null && now - e.fetchedAt in 0..maxAgeMs) e.json else null
    }

    suspend fun putCache(key: String, json: String, now: Long) {
        if (json.length > MAX_CACHE_CHARS) return
        val e = ApiCacheEntity(key, json, now)
        val d = dao()
        if (d == null || safe { d.putCache(e) } == null) memCache[key] = e
    }

    suspend fun usage(key: String): Long? {
        val d = dao()
        return if (d != null) safe { d.usage(key) }?.value ?: memUsage[key] else memUsage[key]
    }

    suspend fun setUsage(key: String, value: Long, now: Long) {
        memUsage[key] = value
        val d = dao() ?: return
        safe { d.putUsage(ApiUsageEntity(key, value, now)) }
    }

    suspend fun addUsage(key: String, delta: Long, now: Long): Long {
        val next = (usage(key) ?: 0L) + delta
        setUsage(key, next, now)
        return next
    }

    suspend fun prune(now: Long) {
        val d = dao() ?: return
        safe { d.pruneCache(now - 8L * DAY_MS) }
        safe { d.pruneUsage(now - 40L * DAY_MS) }
    }

    private suspend fun <T> safe(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    companion object {
        private const val MAX_CACHE_CHARS = 900_000   // stay well below the 2 MB CursorWindow limit
    }
}

internal const val MINUTE_MS = 60_000L
internal const val HOUR_MS = 3_600_000L
internal const val DAY_MS = 86_400_000L

internal fun utcDay(epochMillis: Long): String =
    Instant.ofEpochMilli(epochMillis).atZone(ZoneOffset.UTC).toLocalDate().toString() // yyyy-MM-dd

internal fun utcMonth(epochMillis: Long): String = utcDay(epochMillis).substring(0, 7)

/** Parses ISO-8601 timestamps with 'Z' or an offset ("2026-11-10T20:00:00+00:00"). */
internal fun parseIsoMillis(s: String?): Long? {
    if (s.isNullOrBlank()) return null
    return runCatching { Instant.parse(s).toEpochMilli() }.getOrNull()
        ?: runCatching { OffsetDateTime.parse(s).toInstant().toEpochMilli() }.getOrNull()
}

/** Parses "yyyy-MM-dd" to UTC midnight millis. */
internal fun parseDayMillis(s: String?): Long? {
    if (s.isNullOrBlank()) return null
    return runCatching {
        java.time.LocalDate.parse(s.take(10)).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    }.getOrNull()
}
