package com.rk.betanalyst.v2

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.IOException

/**
 * The only images the app will load (QA M-3). Team crests and national flags come from football-data.org
 * (crests.football-data.org), and, once the server stores API-Football logos in teams.image_url, team logos come from the single
 * host media.api-sports.io (live audit: https, .png, e.g. https://media.api-sports.io/football/teams/50.png). Both hosts are listed
 * exactly: never a wildcard such as *.api-sports.io, so api-sports.io, cdn.api-sports.io and media.api-sports.io.evil.com stay refused.
 * Every host serves them over https, as PNG or SVG. Anything else (http, another host, a login in the address, an odd
 * port, an unknown file type, a very long address) is treated as "no image" and the initials circle is shown.
 * SVG decoding therefore only ever sees files from this host. Add a host here only after checking what the server stores.
 */
object BadgeUrls {
    val ALLOWED_HOSTS = setOf("crests.football-data.org", "media.api-sports.io")
    val ALLOWED_EXTENSIONS = setOf("png", "svg", "jpg", "jpeg", "webp")
    const val MAX_URL_LENGTH = 300
    const val MAX_BYTES = 1_000_000L // a crest is a few kilobytes; one megabyte is far more than any real one

    /** The address if it may be loaded, else null. */
    fun accept(url: String?): String? {
        val u = url?.trim() ?: return null
        if (u.isEmpty() || u.length > MAX_URL_LENGTH) return null
        val parsed = u.toHttpUrlOrNull() ?: return null
        if (!hostAllowed(parsed)) return null
        val ext = parsed.encodedPath.substringAfterLast('/').substringAfterLast('.', "").lowercase()
        return if (ext in ALLOWED_EXTENSIONS) u else null
    }

    /** https, an allowed host, the default port and no user name or password. Used for the first request and for every redirect. */
    fun hostAllowed(url: okhttp3.HttpUrl): Boolean =
        url.isHttps && url.host in ALLOWED_HOSTS && url.port == 443 && url.username.isEmpty() && url.password.isEmpty()

    /** Decides on a response: null = fine, else the reason it is refused. Pure, so it is unit tested. */
    fun refusal(url: okhttp3.HttpUrl, contentLength: Long): String? = when {
        !hostAllowed(url) -> "badge host not allowed"
        contentLength > MAX_BYTES -> "badge too large"
        else -> null
    }

    /** Network interceptor: runs for the first request and for every redirect hop, so a redirect to another host is refused. */
    private val guard = Interceptor { chain ->
        val req = chain.request()
        if (!hostAllowed(req.url)) throw IOException("badge host not allowed")
        val resp: Response = chain.proceed(req)
        val len = resp.body?.contentLength() ?: -1L
        refusal(resp.request.url, len)?.let { resp.close(); throw IOException(it) }
        if (len < 0) {
            // unknown length: look at most one byte past the limit
            if ((resp.peekBody(MAX_BYTES + 1)).contentLength() > MAX_BYTES) { resp.close(); throw IOException("badge too large") }
        }
        resp
    }

    /** The HTTP client of the image loader: https only, allowed host on every hop, bounded size, short timeouts. */
    fun client(): OkHttpClient = OkHttpClient.Builder()
        .addNetworkInterceptor(guard)
        .followSslRedirects(true).followRedirects(true)
        .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS).readTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
        .callTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
        .build()
}
