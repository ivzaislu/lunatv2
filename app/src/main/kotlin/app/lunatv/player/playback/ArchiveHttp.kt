package app.lunatv.player.playback

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Scope provider headers to the archive origin, including redirect hops and manifest children. */
internal object ArchiveHttp {
    private val shared = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followSslRedirects(false)
        .build()

    fun client(url: String, providerHeaders: Set<String>): OkHttpClient {
        val root = url.toHttpUrl()
        val guard = Interceptor { chain ->
            val request = chain.request()
            val target = request.url
            if (root.isHttps && !target.isHttps) throw IOException("Archive protocol downgrade")
            if (!sameOrigin(root, target)) {
                val builder = request.newBuilder()
                (providerHeaders + setOf("Authorization", "Cookie", "Referer", "Origin", "Proxy-Authorization"))
                    .forEach { builder.removeHeader(it) }
                builder.header("User-Agent", "LunaTV")
                chain.proceed(builder.build())
            } else chain.proceed(request)
        }
        // Application layer handles direct child requests before connecting;
        // network layer handles every follow-up redirect before writing headers.
        return shared.newBuilder().addInterceptor(guard).addNetworkInterceptor(guard).build()
    }

    private fun sameOrigin(first: HttpUrl, second: HttpUrl) =
        first.scheme == second.scheme && first.host == second.host && first.port == second.port
}
