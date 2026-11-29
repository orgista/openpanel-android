package com.orgista.openpanel

import android.content.Context
import android.util.Base64
import coil3.ImageLoader
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import java.net.URI
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import okio.buffer

val LocalHomeImageLoader = androidx.compose.runtime.staticCompositionLocalOf<ImageLoader?> { null }

object HomeArtworkLoader {
    fun create(context: Context) = ImageLoader.Builder(context.applicationContext)
        .memoryCache { MemoryCache.Builder().maxSizeBytes(8L * 1024 * 1024).weakReferencesEnabled(false).build() }
        .diskCache(null)
        .components { add(OkHttpNetworkFetcherFactory(callFactory = {
            OkHttpClient.Builder().dns(Ipv4FirstDns.INSTANCE).callTimeout(5, TimeUnit.SECONDS)
                .followSslRedirects(false).addInterceptor { chain ->
                    val response = chain.proceed(chain.request())
                    val body = response.body ?: return@addInterceptor response
                    val limit = 2 * 1024 * 1024L
                    if (body.contentLength() > limit) { response.close(); throw java.io.IOException("Artwork response too large") }
                    val source = object : okio.ForwardingSource(body.source()) {
                        var total = 0L
                        override fun read(sink: okio.Buffer, byteCount: Long): Long {
                            val count = super.read(sink, minOf(byteCount, limit - total + 1))
                            if (count > 0) total += count
                            if (total > limit) throw java.io.IOException("Artwork response too large")
                            return count
                        }
                    }.buffer()
                    response.newBuilder().body(object : ResponseBody() {
                        override fun contentType() = body.contentType()
                        override fun contentLength() = body.contentLength()
                        override fun source() = source
                    }).build()
                }.build()
        })) }.build()

    fun model(url: String?): Any? {
        if (url == null) return null
        if (url.startsWith("data:image/") && url.length <= 700_000 &&
            Regex("data:image/(?:png|jpe?g|webp);base64,[A-Za-z0-9+/=]+").matches(url)) {
            return try { Base64.decode(url.substringAfter(','), Base64.DEFAULT) } catch (_: IllegalArgumentException) { null }
        }
        val uri = try { URI(url) } catch (_: java.net.URISyntaxException) { return null }
        if (uri.scheme == "https" && uri.host != null) return url
        return null
    }
}
