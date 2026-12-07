package com.ayan.canvasgrab.core

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

/**
 * 手动跟跳转（最多 4 次），每一跳都重新做域名/协议校验，
 * 避免被 302 带去任意主机。OkHttp 默认自动跟跳转，这里必须关掉。
 */
class HttpFetcher(private val client: OkHttpClient) {

    fun open(initialUrl: String, kind: ResourceKind, timeoutMs: Long): Response {
        var current = initialUrl
        val callClient = client.newBuilder()
            .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .build()

        for (attempt in 0..4) {
            when (kind) {
                ResourceKind.SHARE -> {
                    val url = current.toHttpUrlOrNull() ?: throw GrabException("分享链接格式不正确")
                    if (url.scheme != "https" || url.host !in SHARE_HOSTS ||
                        !url.encodedPath.startsWith("/thread/")
                    ) {
                        throw GrabException("分享链接跳转到了不支持的页面")
                    }
                }
                else -> PlaybackDecoder.validate(current, kind)
            }

            // 分享页用目标站自己的 origin 当 Referer；CDN 只认国内站的固定值
            val referer = if (kind == ResourceKind.SHARE) {
                current.toHttpUrlOrNull()?.let { "${it.scheme}://${it.host}/" } ?: DEFAULT_REFERER
            } else {
                DEFAULT_REFERER
            }

            val request = Request.Builder()
                .url(current)
                .header("User-Agent", USER_AGENT)
                .header("Referer", referer)
                .build()

            val response = callClient.newCall(request).execute()

            if (response.code in REDIRECTS) {
                val location = response.header("Location")
                val base = response.request.url
                response.close()
                if (location.isNullOrEmpty()) throw GrabException("资源跳转异常")
                current = base.resolve(location)?.toString() ?: throw GrabException("资源跳转异常")
                continue
            }

            if (!response.isSuccessful) {
                val code = response.code
                response.close()
                throw GrabException("资源暂时无法访问（HTTP $code），请重新解析")
            }
            return response
        }
        throw GrabException("跳转次数过多")
    }

    /** 读文本（分享页 HTML / 播放信息 JSON），带体积上限。 */
    fun readText(url: String, kind: ResourceKind, timeoutMs: Long, maxBytes: Int = MAX_HTML): String {
        open(url, kind, timeoutMs).use { response ->
            val body = response.body ?: throw GrabException("服务端返回了空内容，请稍后重试")
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            var total = 0
            body.byteStream().use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > maxBytes) throw GrabException("分享内容过大，请减少分享的视频数量")
                    output.write(buffer, 0, read)
                }
            }
            return output.toString("UTF-8")
        }
    }

    companion object {
        const val USER_AGENT = "Mozilla/5.0"
        const val MAX_HTML = 12 * 1024 * 1024
        const val MAX_VIDEO = 1024L * 1024L * 1024L
        private val REDIRECTS = intArrayOf(301, 302, 303, 307, 308)

        /** 国内站与国际站（dola.com）是同一套产品，分享页结构一致。 */
        val SHARE_HOSTS = setOf("www.doubao.com", "www.dola.com")
        const val DEFAULT_REFERER = "https://www.doubao.com/"

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }
}
