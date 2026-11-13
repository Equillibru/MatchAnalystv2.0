package okhttp3
import java.util.concurrent.TimeUnit
// Stand-ins mirroring the OkHttp 4.12 API surface used by the app (signatures from OkHttp 4.x).
class Headers(private val m: Map<String, String> = emptyMap()) { operator fun get(name: String): String? = m.entries.firstOrNull { it.key.equals(name, true) }?.value }
class HttpUrl private constructor(val s: String) {
    class Builder(private var s: String) {
        fun addPathSegments(p: String): Builder { s = s.trimEnd('/') + "/" + p; return this }
        fun addPathSegment(p: String): Builder { s = s.trimEnd('/') + "/" + p; return this }
        fun addQueryParameter(name: String, value: String?): Builder { s += (if ('?' in s) "&" else "?") + name + "=" + (value ?: ""); return this }
        fun addEncodedQueryParameter(name: String, value: String?): Builder = addQueryParameter(name, value)
        fun build(): HttpUrl = HttpUrl(s)
    }
    fun newBuilder(): Builder = Builder(s)
    override fun toString(): String = s
    companion object { @JvmStatic @JvmName("get") fun String.toHttpUrl(): HttpUrl = HttpUrl(this) }
}
class ResponseBody { fun string(): String = "" }
class Response : java.io.Closeable { val code: Int = 0; val body: ResponseBody? = null; val headers: Headers = Headers(); override fun close() {} }
interface Call { fun execute(): Response }
class Request private constructor() {
    class Builder { fun url(u: HttpUrl): Builder = this; fun get(): Builder = this; fun header(n: String, v: String): Builder = this; fun build(): Request = Request() }
}
class OkHttpClient private constructor() {
    fun newCall(r: Request): Call = object : Call { override fun execute(): Response = Response() }
    class Builder {
        fun connectTimeout(t: Long, u: TimeUnit): Builder = this
        fun readTimeout(t: Long, u: TimeUnit): Builder = this
        fun writeTimeout(t: Long, u: TimeUnit): Builder = this
        fun callTimeout(t: Long, u: TimeUnit): Builder = this
        fun retryOnConnectionFailure(b: Boolean): Builder = this
        fun build(): OkHttpClient = OkHttpClient()
    }
}
