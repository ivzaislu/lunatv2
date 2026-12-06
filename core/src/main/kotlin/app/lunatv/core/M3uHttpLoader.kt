package app.lunatv.core

import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.PushbackInputStream
import java.nio.charset.CodingErrorAction
import java.util.Locale
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.GZIPInputStream
import okhttp3.Authenticator
import okhttp3.CookieJar
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

enum class M3uLoadFailure { INVALID_SOURCE, HTTP, PARTIAL_RESPONSE, EMPTY_PLAYLIST, REDIRECT, WIRE_LIMIT, DECODED_LIMIT, INVALID_PLAYLIST, UNSUPPORTED_ENCODING, NETWORK }
class M3uLoadException(val reason: M3uLoadFailure, val httpCode: Int? = null, val parseReason: M3uFailure? = null) : IOException(reason.name)

data class M3uHttpLimits(
    val maxWireBytes: Long = 32L * 1024 * 1024,
    val maxDecodedBytes: Long = 32L * 1024 * 1024,
    val connectTimeoutMs: Long = 15_000,
    val readTimeoutMs: Long = 20_000,
    val totalTimeoutMs: Long = 60_000,
    val maxRedirects: Int = 5,
    val parser: M3uLimits = M3uLimits()
) {
    init {
        require(maxWireBytes in 1..(128L * 1024 * 1024) && maxDecodedBytes in 1..(128L * 1024 * 1024))
        require(connectTimeoutMs in 1..300_000 && readTimeoutMs in 1..300_000 && totalTimeoutMs in 1..300_000)
        require(maxRedirects in 0..10)
    }
}

/** No logging or automatic retries. Each operation is single-use, blocking and must run off main.
 * The future coroutine/SAF/catalog adapter owns scheduling and must call cancel on cancellation. */
class M3uHttpLoader internal constructor(client: OkHttpClient, private val limits: M3uHttpLimits) {
    constructor(limits: M3uHttpLimits = M3uHttpLimits()) : this(OkHttpClient(), limits)
    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false)
        .cookieJar(CookieJar.NO_COOKIES).authenticator(Authenticator.NONE).proxyAuthenticator(Authenticator.NONE)
        .retryOnConnectionFailure(false).connectTimeout(limits.connectTimeoutMs, TimeUnit.MILLISECONDS)
        .readTimeout(limits.readTimeoutMs, TimeUnit.MILLISECONDS).callTimeout(limits.totalTimeoutMs, TimeUnit.MILLISECONDS).build()

    fun newLoad(url: String, headers: Map<String, String> = emptyMap()): M3uHttpLoad {
        if (url.any { it.isISOControl() }) throw M3uLoadException(M3uLoadFailure.INVALID_SOURCE)
        val parsed = url.toHttpUrlOrNull()
        if (parsed == null || parsed.username.isNotEmpty() || parsed.password.isNotEmpty() || parsed.fragment != null)
            throw M3uLoadException(M3uLoadFailure.INVALID_SOURCE)
        val allowed = setOf("user-agent", "referer", "origin", "cookie", "authorization")
        if (headers.any { (key, value) -> key.lowercase(Locale.ROOT) !in allowed ||
                value.isEmpty() || value.any { it.code !in 32..126 } })
            throw M3uLoadException(M3uLoadFailure.INVALID_SOURCE)
        return M3uHttpLoad(http, limits, parsed, headers.toMap())
    }
    override fun toString() = "M3uHttpLoader(redacted)"
}

class M3uHttpLoad internal constructor(
    private val http: OkHttpClient, private val limits: M3uHttpLimits,
    private val initialUrl: HttpUrl, private val headers: Map<String, String>
) {
    private val canceled = AtomicBoolean()
    private val started = AtomicBoolean()
    private val active = AtomicReference<Call?>()

    fun cancel() { canceled.set(true); active.get()?.cancel() }
    private fun checkCanceled() {
        if (canceled.get() || Thread.currentThread().isInterrupted) {
            cancel()
            throw CancellationException("M3U load cancelled")
        }
    }

    /** Callback entries are staging data, not a committed catalog. Return is successful only at EOF. */
    fun execute(onEntry: (M3uChannel) -> Unit): M3uParseResult = executeWithProgress({}, onEntry)

    /** Counts wire bytes only, without exposing URLs or response bodies. */
    fun executeWithProgress(onBytes: (Long) -> Unit, onEntry: (M3uChannel) -> Unit): M3uParseResult {
        check(started.compareAndSet(false, true)) { "M3U load is single-use" }
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(limits.totalTimeoutMs)
        fun checkBudget() {
            checkCanceled()
            if (System.nanoTime() >= deadline) {
                active.get()?.cancel()
                throw M3uLoadException(M3uLoadFailure.NETWORK)
            }
        }
        var url = initialUrl
        var forwardHeaders = true
        for (hop in 0..limits.maxRedirects) {
            checkBudget()
            val remaining = deadline - System.nanoTime()
            if (remaining <= 0) throw M3uLoadException(M3uLoadFailure.NETWORK)
            val request = Request.Builder().url(url).header("User-Agent", "LunaTV").header("Accept-Encoding", "gzip").header("Cache-Control", "no-cache").apply {
                if (forwardHeaders) headers.forEach { (key, value) -> header(key, value) }
            }.build()
            val call = http.newCall(request)
            call.timeout().timeout(remaining, TimeUnit.NANOSECONDS)
            active.set(call)
            if (canceled.get()) call.cancel()
            var exceeded: M3uLoadFailure? = null
            var wireFailed = false
            var readingBody = false
            try {
                call.execute().use { response ->
                    try {
                        checkBudget()
                        if (response.code in listOf(301, 302, 303, 307, 308)) {
                            val next = response.header("Location")?.let(url::resolve)
                            if (next == null || next.username.isNotEmpty() || next.password.isNotEmpty() ||
                                next.fragment != null || hop == limits.maxRedirects || (url.isHttps && !next.isHttps))
                                throw M3uLoadException(M3uLoadFailure.REDIRECT, response.code)
                            val sameOrigin = url.scheme == next.scheme && url.host == next.host && url.port == next.port
                            forwardHeaders = forwardHeaders && sameOrigin // never restore secrets on redirect back
                            url = next
                        } else {
                            if (response.code == 206 || response.header("Content-Range") != null)
                                throw M3uLoadException(M3uLoadFailure.PARTIAL_RESPONSE, response.code)
                            if (response.code != 200) throw M3uLoadException(M3uLoadFailure.HTTP, response.code)
                            readingBody = true
                            val body = response.body ?: throw M3uLoadException(M3uLoadFailure.INVALID_PLAYLIST)
                            if (body.contentLength() > limits.maxWireBytes) throw M3uLoadException(M3uLoadFailure.WIRE_LIMIT)
                            val encoding = response.header("Content-Encoding").orEmpty().trim().lowercase(Locale.ROOT)
                            if (encoding !in listOf("", "identity", "gzip")) throw M3uLoadException(M3uLoadFailure.UNSUPPORTED_ENCODING)
                            val wire = BoundedBytes(body.byteStream(), limits.maxWireBytes,
                                { exceeded = M3uLoadFailure.WIRE_LIMIT }, { wireFailed = true }, ::checkBudget, onBytes)
                            val peek = PushbackInputStream(wire, 2)
                            val first = peek.read()
                            val second = if (first < 0) -1 else peek.read()
                            if (second >= 0) peek.unread(second)
                            if (first >= 0) peek.unread(first)
                            val compressed = first == 0x1f && second == 0x8b
                            val decoded = if (compressed || encoding == "gzip") GZIPInputStream(peek) else peek
                            val bounded = BoundedBytes(decoded, limits.maxDecodedBytes,
                                { exceeded = M3uLoadFailure.DECODED_LIMIT }, {}, ::checkBudget)
                            val charset = body.contentType()?.charset() ?: Charsets.UTF_8
                            val decoder = charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                            val result = InputStreamReader(bounded, decoder).use { reader ->
                                try {
                                    M3uParser.parse(reader, url.toString(), limits.parser, ::checkBudget) {
                                        checkBudget()
                                        try { onEntry(it) } catch (e: Exception) { throw StagingFailure(e) }
                                    }
                                } finally { call.cancel() }

                            }
                            checkBudget()
                            if (result.entries == 0) throw M3uLoadException(M3uLoadFailure.EMPTY_PLAYLIST)
                            return result
                        }
                    } finally { call.cancel() } // abort unread bodies before Response.close can drain them
                }
            } catch (e: StagingFailure) {
                throw e.failure
            } catch (e: M3uLoadException) {
                checkCanceled()
                throw e
            } catch (e: M3uParseException) {
                checkCanceled()
                throw M3uLoadException(exceeded ?: if (wireFailed || System.nanoTime() >= deadline) M3uLoadFailure.NETWORK else M3uLoadFailure.INVALID_PLAYLIST, parseReason = e.reason)
            } catch (_: IOException) {
                checkCanceled()
                throw M3uLoadException(exceeded ?: if (wireFailed || !readingBody || System.nanoTime() >= deadline) M3uLoadFailure.NETWORK else M3uLoadFailure.INVALID_PLAYLIST)
            } finally {
                active.compareAndSet(call, null)
            }
        }
        throw M3uLoadException(M3uLoadFailure.REDIRECT)
    }
    override fun toString() = "M3uHttpLoad(redacted)"
}

private class StagingFailure(val failure: Exception) : RuntimeException()

/** Read no more than one byte past the limit, including buffered/GZIP readers. */
private class BoundedBytes(
    source: InputStream, private val limit: Long, private val overLimit: () -> Unit,
    private val ioFailure: () -> Unit, private val checkCanceled: () -> Unit,
    private val progress: (Long) -> Unit = {}
) : FilterInputStream(source) {
    private var count = 0L
    override fun read(): Int {
        val bytes = ByteArray(1)
        return if (read(bytes, 0, 1) < 0) -1 else bytes[0].toInt() and 255
    }
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        checkCanceled()
        val maximum = minOf(length.toLong(), limit - count + 1L).toInt()
        val read = try { super.read(buffer, offset, maximum) } catch (e: IOException) { ioFailure(); throw e }
        if (read > 0) count += read
        if (count > limit) { overLimit(); throw IOException("M3U byte limit") }
        if (read > 0) progress(count)
        return read
    }
}
