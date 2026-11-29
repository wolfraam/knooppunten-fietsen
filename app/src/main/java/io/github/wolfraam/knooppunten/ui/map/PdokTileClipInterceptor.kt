package io.github.wolfraam.knooppunten.ui.map

import okhttp3.Interceptor
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.util.zip.GZIPInputStream

/** Knipt PDOK-vectortegels bij voordat MapLibre ze ziet; zie [MvtClipper]. */
class PdokTileClipInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val response = chain.proceed(request)
        val url = request.url
        if (response.code != 200 || url.host != "api.pdok.nl" || "/tiles/" !in url.encodedPath) return response
        val body = response.body ?: return response
        var bytes = body.bytes()
        if (bytes.size > 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) {
            bytes = GZIPInputStream(bytes.inputStream()).use { it.readBytes() }
        }
        val clipped = runCatching { MvtClipper.clip(bytes) }.getOrDefault(bytes)
        return response.newBuilder()
            .removeHeader("Content-Encoding")
            .removeHeader("Content-Length")
            .body(clipped.toResponseBody(body.contentType()))
            .build()
    }
}
