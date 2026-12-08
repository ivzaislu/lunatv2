package app.lunatv.core

import java.io.FilterInputStream
import java.io.IOException
import java.io.PushbackInputStream
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.GZIPInputStream
import okhttp3.Authenticator
import okhttp3.Call
import okhttp3.CookieJar
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

data class XmltvHttpLimits(
    val maxWireBytes: Long = 64L * 1024 * 1024,
    val totalTimeoutMs: Long = 300_000,
    val maxRedirects: Int = 5,
    val xml: XmltvLimits = XmltvLimits()
) {
    init { require(maxWireBytes > 0 && totalTimeoutMs in 1..300_000 && maxRedirects in 0..10) }
}

/** Only fixed failure categories and numeric HTTP status leave the transport. */
enum class XmltvFailure(val code: Int) {
    INVALID_URL(1), HTTP_STATUS(2), REDIRECT(3), WIRE_LIMIT(4), ENCODING(5),
    TIMEOUT(6), NETWORK(7), XML_OR_PROCESSING(8), EMPTY_BODY(9)
}
class XmltvLoadException(val reason: XmltvFailure, val httpCode: Int = 0) : IOException(reason.name)
data class XmltvTransferProgress(val httpCode: Int, val receivedBytes: Long, val contentBytes: Long)

/** Blocking, single-use operation: execute off the UI thread, cancel from coroutine cancellation. */
class XmltvHttpLoader(private val limits: XmltvHttpLimits = XmltvHttpLimits()) {
    private val http = OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false)
        .cookieJar(CookieJar.NO_COOKIES)
        .authenticator(Authenticator.NONE).proxyAuthenticator(Authenticator.NONE)
        .retryOnConnectionFailure(false)
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
        .build()

    fun newLoad(url: String): XmltvHttpLoad = XmltvHttpLoad(http, limits, url)
}

class XmltvHttpLoad internal constructor(
    private val http: OkHttpClient, private val limits: XmltvHttpLimits, private val url: String
) {
    private val used = AtomicBoolean()
    private val canceled = AtomicBoolean()
    private val active = AtomicReference<Call?>()

    fun cancel() { canceled.set(true); active.get()?.cancel() }

    fun execute(
        wantedIds: Set<String>?, fromMs: Long, toMs: Long, shiftMinutes: Int = 0,
        onProgress: (XmltvTransferProgress) -> Unit = {},
        onChannel: (XmltvChannel) -> Unit = {},
        onProgramme: (XmltvProgramme) -> Unit
    ): XmltvResult {
        check(used.compareAndSet(false, true)) { "XMLTV load already used" }
        val started = System.nanoTime()
        fun checkActive() {
            if (canceled.get()) throw CancellationException("XMLTV canceled")
            if (TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) >= limits.totalTimeoutMs)
                throw XmltvLoadException(XmltvFailure.TIMEOUT)
        }
        var processing = false
        try {
            var target = url.toHttpUrlOrNull()?.takeIf {
                it.username.isEmpty() && it.password.isEmpty() && it.fragment == null &&
                    url.none { c -> c.isISOControl() }
            } ?: throw XmltvLoadException(XmltvFailure.INVALID_URL)
            for (hop in 0..limits.maxRedirects) {
                checkActive()
                val remaining = (limits.totalTimeoutMs -
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)).coerceAtLeast(1)
                val call = http.newCall(Request.Builder().url(target).header("Accept-Encoding", "identity").build())
                call.timeout().timeout(remaining, TimeUnit.MILLISECONDS)
                active.set(call)
                if (canceled.get()) call.cancel()
                call.execute().use { response ->
                    checkActive()
                    if (response.code in setOf(301, 302, 303, 307, 308)) {
                        val next = response.header("Location")?.let { target.resolve(it) }
                            ?.takeIf { it.username.isEmpty() && it.password.isEmpty() && it.fragment == null }
                            ?: throw XmltvLoadException(XmltvFailure.REDIRECT)
                        if (hop == limits.maxRedirects || (target.isHttps && !next.isHttps))
                            throw XmltvLoadException(XmltvFailure.REDIRECT)
                        target = next
                    } else {
                        if (response.code != 200) throw XmltvLoadException(XmltvFailure.HTTP_STATUS, response.code)
                        val body = response.body ?: throw XmltvLoadException(XmltvFailure.EMPTY_BODY)
                        if (body.contentLength() > limits.maxWireBytes) throw XmltvLoadException(XmltvFailure.WIRE_LIMIT)
                        var received = 0L
                        var lastReport = System.nanoTime()
                        val length = body.contentLength()
                        onProgress(XmltvTransferProgress(response.code, 0, length))
                        val wire = object : FilterInputStream(body.byteStream()) {
                            fun account(n: Int) {
                                if (n > 0) {
                                    received += n
                                    if (received > limits.maxWireBytes) throw XmltvLoadException(XmltvFailure.WIRE_LIMIT)
                                    val now = System.nanoTime()
                                    if (now - lastReport >= 2_000_000_000L) {
                                        lastReport = now
                                        onProgress(XmltvTransferProgress(response.code, received, length))
                                    }
                                }
                            }
                            override fun read(): Int { checkActive(); return super.read().also { if (it >= 0) account(1) } }
                            override fun read(b: ByteArray, off: Int, len: Int): Int {
                                checkActive(); return super.read(b, off, len).also { account(it) }
                            }
                        }
                        val stream = PushbackInputStream(wire, 2)
                        val first = stream.read()
                        val second = stream.read()
                        if (second >= 0) stream.unread(second)
                        if (first >= 0) stream.unread(first)
                        val gzipped = first == 0x1f && second == 0x8b
                        val encoding = response.header("Content-Encoding")?.trim()?.lowercase(java.util.Locale.ROOT)
                        if (encoding != null && encoding != "identity" && (encoding != "gzip" || !gzipped))
                            throw XmltvLoadException(XmltvFailure.ENCODING)
                        processing = true
                        val decoded = if (gzipped) GZIPInputStream(stream) else stream
                        decoded.use {
                            val result = XmltvParser.parse(it, wantedIds, fromMs, toMs, shiftMinutes,
                                limits.xml, ::checkActive, onChannel, onProgramme)
                            onProgress(XmltvTransferProgress(response.code, received, length))
                            return result
                        }
                    }
                }
            }
            throw XmltvLoadException(XmltvFailure.REDIRECT)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            checkActive()
            // Never propagate a transport or parser exception containing URL, header or XML content.
            if (e is XmltvLoadException) throw e
            throw XmltvLoadException(when {
                e is java.io.InterruptedIOException -> XmltvFailure.TIMEOUT
                processing -> XmltvFailure.XML_OR_PROCESSING
                else -> XmltvFailure.NETWORK
            })
        } finally {
            active.getAndSet(null)?.cancel()
        }
    }
}
