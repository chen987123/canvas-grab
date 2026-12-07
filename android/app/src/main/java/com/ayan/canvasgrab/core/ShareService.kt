package com.ayan.canvasgrab.core

import com.ayan.canvasgrab.data.OutputTarget
import com.ayan.canvasgrab.data.SavedFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.util.UUID

private const val PARSE_TIMEOUT = 60_000L
private const val DOWNLOAD_TIMEOUT = 180_000L
private const val MAX_VIDEO = 1024L * 1024L * 1024L
private const val MAX_IMAGE = 32L * 1024L * 1024L

private data class Rendition(
    val url: String,
    val width: Int,
    val height: Int,
    val definition: String,
)

/**
 * 豆老师分享链接 → 无水印直链 → 落盘。
 * 全程不需要登录、不需要 Cookie。
 */
class ShareService(private val fetcher: HttpFetcher) {

    suspend fun parse(input: String): ParseResult = withContext(Dispatchers.IO) {
        val shareUrl = ShareUrl.normalize(input)
        val deadline = System.currentTimeMillis() + PARSE_TIMEOUT
        try {
            val html = fetcher.readText(shareUrl, ResourceKind.SHARE, PARSE_TIMEOUT)
            val videos = ShareHtmlParser.extract(html)
            val resolved = ArrayList<ResolvedVideo>(videos.size)
            val warnings = ArrayList<String>()

            videos.forEachIndexed { index, video ->
                try {
                    resolved += resolve(video, "视频 ${index + 1}")
                } catch (error: Exception) {
                    val message = error.message.orEmpty()
                    warnings += "视频 ${index + 1}：" +
                        if (error is GrabException && !message.contains("http")) message
                        else "解析失败，请稍后重试"
                }
            }

            if (resolved.isEmpty()) {
                throw GrabException(warnings.joinToString("\n").ifEmpty { "暂未找到可用的视频" })
            }
            ParseResult(shareUrl, resolved, warnings)
        } catch (error: GrabException) {
            throw error
        } catch (error: IOException) {
            if (System.currentTimeMillis() >= deadline) throw GrabException("解析超时，请检查网络后重试")
            throw GrabException("服务端暂时没有返回有效数据，请检查网络后重试")
        }
    }

    /**
     * 拉分享页 → 扫出图片直链。
     * 图片没有稳定的接口契约，所以这一层只做「抓页面 + 过滤」，不做二次接口请求。
     */
    suspend fun parseImages(input: String): ImageParseResult = withContext(Dispatchers.IO) {
        val shareUrl = ShareUrl.normalize(input)
        val deadline = System.currentTimeMillis() + PARSE_TIMEOUT
        try {
            val html = fetcher.readText(shareUrl, ResourceKind.SHARE, PARSE_TIMEOUT)
            val scan = ShareImageParser.extract(html)
            ImageParseResult(shareUrl, scan.images, scan.warnings)
        } catch (error: GrabException) {
            throw error
        } catch (error: IOException) {
            if (System.currentTimeMillis() >= deadline) throw GrabException("解析超时，请检查网络后重试")
            throw GrabException("服务端暂时没有返回有效数据，请检查网络后重试")
        }
    }

    /**
     * 拉播放信息 → 挑最干净的一档 → 落盘。
     * 校验：MP4 头、字节数与 Content-Length 一致、总量不超 1 GB。
     */
    fun save(url: String, vid: String, target: OutputTarget, onProgress: (Long, Long) -> Unit): SavedFile {
        val fileName = "canvas-$vid-${UUID.randomUUID().toString().take(8)}.mp4"
        return fetcher.open(url, ResourceKind.MEDIA, DOWNLOAD_TIMEOUT).use { response ->
            val body = response.body ?: throw GrabException("视频文件为空")
            val declared = response.header("Content-Length")?.toLongOrNull() ?: -1L
            if (declared > MAX_VIDEO) throw GrabException("视频超过 1 GB，暂不支持保存")

            val sink = target.open(fileName, "video/mp4")
            var size = 0L
            var header = ByteArray(0)
            var checked = false
            try {
                body.byteStream().use { input ->
                    sink.output.use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            size += read
                            if (size > MAX_VIDEO) throw GrabException("视频超过 1 GB，已停止保存")
                            if (!checked) {
                                header += buffer.copyOf(read)
                                if (header.size >= 12) {
                                    if (String(header, 4, 4, Charsets.US_ASCII) != "ftyp") {
                                        throw GrabException("返回内容不是 MP4 视频，请重新解析")
                                    }
                                    checked = true
                                    output.write(header)
                                    header = ByteArray(0)
                                }
                            } else {
                                output.write(buffer, 0, read)
                            }
                            onProgress(size, declared)
                        }
                    }
                }
                if (!checked || size < 32) throw GrabException("视频文件不完整，请重试")
                if (declared > 0 && size != declared) throw GrabException("视频下载不完整，请重试")
                sink.commit()
            } catch (error: Exception) {
                sink.abort()
                when (error) {
                    is GrabException -> throw error
                    is InterruptedIOException -> throw GrabException("下载超时，请重新解析后重试")
                    is IOException -> throw GrabException("视频下载失败，请检查网络后重试")
                    else -> throw error
                }
            }
        }
    }

    /**
     * 图片落盘。MIME 靠「读前 16 字节嗅探 + Content-Type 兜底」确定，
     * 因为 CDN 有时返回 application/octet-stream，直接信头会存成打不开的文件。
     */
    fun saveImage(url: String, target: OutputTarget, onProgress: (Long, Long) -> Unit): SavedFile {
        return fetcher.open(url, ResourceKind.MEDIA, DOWNLOAD_TIMEOUT).use { response ->
            val body = response.body ?: throw GrabException("图片内容为空")
            val declared = response.header("Content-Length")?.toLongOrNull() ?: -1L
            if (declared > MAX_IMAGE) throw GrabException("图片超过 32 MB，已跳过")

            // 先读 16 字节判类型，然后**接着往下读**，不能 reset——
            // reset 会让后面的循环把这段重新读一遍，最终 size 比 Content-Length 多 16。
            val input = BufferedInputStream(body.byteStream())
            val head = ByteArray(16)
            var headLen = 0
            while (headLen < head.size) {
                val n = input.read(head, headLen, head.size - headLen)
                if (n < 0) break
                headLen += n
            }
            if (headLen < 4) throw GrabException("图片内容为空")

            val headerMime = response.header("Content-Type")
                ?.substringBefore(';')?.trim()?.lowercase()
                ?.takeIf { it.startsWith("image/") }
            val mime = sniffImageMime(head, headLen) ?: headerMime ?: "image/jpeg"
            val ext = imageExtension(mime)
            val tag = Integer.toHexString(url.hashCode())
            val fileName = "canvas-img-$tag-${UUID.randomUUID().toString().take(6)}.$ext"

            val sink = target.open(fileName, mime)
            var size = headLen.toLong()
            try {
                sink.output.use { output ->
                    output.write(head, 0, headLen)
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        size += read
                        if (size > MAX_IMAGE) throw GrabException("图片超过 32 MB，已停止保存")
                        output.write(buffer, 0, read)
                        onProgress(size, declared)
                    }
                }
                if (size < 16) throw GrabException("图片文件不完整，请重试")
                // 只判截断：图片多几个尾部字节不影响解码，少了才是真坏
                if (declared > 0 && size < declared) throw GrabException("图片下载不完整，请重试")
                sink.commit()
            } catch (error: Exception) {
                sink.abort()
                when (error) {
                    is GrabException -> throw error
                    is InterruptedIOException -> throw GrabException("下载超时，请重新解析后重试")
                    is IOException -> throw GrabException("图片下载失败，请检查网络后重试")
                    else -> throw error
                }
            }
        }
    }

    // ---- 内部：把一条 video_model 变成可下载直链 ----

    private fun resolve(video: SharedVideo, name: String): ResolvedVideo {
        if (!VID_PATTERN.matches(video.vid)) throw GrabException("无法识别选中的视频")

        // 页面里 fallback_api 的路径斜杠常被转义成 \u002f，先还原再校验。
        val rawApi = video.model.optString("fallback_api", "").replace(Regex("""\\u002[fF]"""), "/")
        val api = PlaybackDecoder.validate(rawApi, ResourceKind.PLAYBACK)
        if (api.queryParameter("key_seed").isNullOrEmpty()) {
            throw GrabException("此视频暂不支持原文件解析")
        }

        val endpoint = api.newBuilder()
            .setQueryParameter("logo_type", "unwatermarked")
            .removeAllQueryParameters("force_fids")
            .setQueryParameter("channel", "no")
            .setQueryParameter("codec_type", "8")
            .build()

        val text = fetcher.readText(endpoint.toString(), ResourceKind.PLAYBACK, PARSE_TIMEOUT)
        val payload = try {
            JSONObject(text)
        } catch (error: JSONException) {
            throw GrabException("服务端暂时没有返回有效数据，请检查网络后重试")
        }

        if (payload.optInt("code", -1) != 0) throw GrabException("暂未返回可用的播放信息")
        val info = payload.optJSONObject("video_info") ?: throw GrabException("暂未返回可用的播放信息")
        if (info.optInt("code", -1) != 0) throw GrabException("暂未返回可用的播放信息")
        val data = info.optJSONObject("data") ?: throw GrabException("暂未返回可用的播放信息")

        val returnedVid = data.optString("video_id", "")
        if (returnedVid.isNotEmpty() && returnedVid != video.vid) {
            throw GrabException("视频信息不匹配，已停止下载，请重新解析")
        }

        val best = selectCleanRendition(data)
        return ResolvedVideo(
            id = UUID.randomUUID().toString(),
            name = name,
            vid = video.vid,
            url = best.url,
            width = best.width,
            height = best.height,
            definition = best.definition,
        )
    }

    /** 分辨率 → 码率 → 体积降序，取第一个没有水印标记、没有加密、mp4 的档位。 */
    private fun selectCleanRendition(model: JSONObject): Rendition {
        val entries = ArrayList<JSONObject>()
        when (val raw = model.opt("video_list")) {
            is JSONObject -> {
                val keys = raw.keys()
                while (keys.hasNext()) raw.optJSONObject(keys.next())?.let { entries += it }
            }
            is JSONArray -> for (index in 0 until raw.length()) raw.optJSONObject(index)?.let { entries += it }
        }

        entries.sortWith(
            compareByDescending<JSONObject> { positive(it.opt("vwidth")) * positive(it.opt("vheight")) }
                .thenByDescending { entry ->
                    val real = positive(entry.opt("real_bitrate"))
                    if (real > 0) real else positive(entry.opt("bitrate"))
                }
                .thenByDescending { positive(it.opt("size")) }
        )

        for (entry in entries) {
            // org.json 里显式 null 会拿到 JSONObject.NULL，按空值处理（和 JS 的 `?? ''` 一致）
            val logoRaw = entry.opt("logo_type")
            val logoType = if (logoRaw == null || logoRaw == JSONObject.NULL) {
                ""
            } else {
                logoRaw.toString().trim().lowercase()
            }
            if (logoType.isNotEmpty() && logoType != "0" && logoType != "unwatermarked") continue
            if (truthy(entry.opt("encryption_method"))) continue
            if (entry.optString("vtype") != "mp4") continue

            for (key in arrayOf("main_url", "backup_url_1")) {
                val encoded = entry.optString(key, "")
                if (encoded.isEmpty()) continue
                try {
                    val url = PlaybackDecoder.decode(encoded, model.optString("key_seed").ifEmpty { null })
                    val label = url.toHttpUrlOrNull()?.queryParameter("lr")?.trim()?.lowercase().orEmpty()
                    if (label != "unwatermarked" && label.contains("watermark")) continue
                    return Rendition(
                        url = url,
                        width = entry.optInt("vwidth"),
                        height = entry.optInt("vheight"),
                        definition = entry.optString("definition"),
                    )
                } catch (error: Exception) {
                    // 这一档坏了就试备份地址或下一档
                }
            }
        }
        throw GrabException("暂未获得可下载的无水印视频，请重新解析或稍后重试；没有用带水印版本代替。")
    }
}

/** 读文件头判断图片类型；认不出返回 null，交给 Content-Type。 */
private fun sniffImageMime(bytes: ByteArray, len: Int): String? {
    if (len < 4) return null
    if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()) return "image/jpeg"
    if (len >= 8 &&
        bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
        bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
    ) {
        return "image/png"
    }
    if (len >= 12 &&
        bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
        bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
        bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte()
    ) {
        return "image/webp"
    }
    if (bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 'F'.code.toByte()) {
        return "image/gif"
    }
    if (len >= 12 && bytes[4] == 'f'.code.toByte() && bytes[5] == 't'.code.toByte() &&
        bytes[6] == 'y'.code.toByte() && bytes[7] == 'p'.code.toByte()
    ) {
        // HEIC/AVIF 都走 ftyp 盒子
        val brand = String(bytes, 8, 4, Charsets.US_ASCII).lowercase()
        if (brand.startsWith("heic") || brand.startsWith("heix") || brand.startsWith("mif1")) return "image/heic"
        if (brand.startsWith("avif")) return "image/avif"
    }
    return null
}

private fun imageExtension(mime: String): String = when (mime.lowercase()) {
    "image/png" -> "png"
    "image/webp" -> "webp"
    "image/gif" -> "gif"
    "image/heic", "image/heif" -> "heic"
    "image/avif" -> "avif"
    else -> "jpg"
}

private fun positive(value: Any?): Double = when (value) {
    is Number -> value.toDouble().let { if (it > 0) it else 0.0 }
    is String -> value.toDoubleOrNull()?.let { if (it > 0) it else 0.0 } ?: 0.0
    else -> 0.0
}

private fun truthy(value: Any?): Boolean {
    if (value == null || value == JSONObject.NULL) return false
    return when (value) {
        is Boolean -> value
        is Number -> value.toDouble() != 0.0
        is String -> value.isNotEmpty()
        else -> true
    }
}
