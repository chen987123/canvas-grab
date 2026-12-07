package com.ayan.canvasgrab.core

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/**
 * 从分享页里捞图片直链。
 *
 * 两条路，优先走第一条：
 *
 *  1) **结构化字段**（稳）：`creation_block.creations[].image.image_ori_raw.url`。
 *     这是豆包自己渲染用的原图字段，一条分享里几张图就有几个 creation，天然分好组，
 *     不用猜哪个变体干净。同结构也出现在 `rich_media_layout_block.media[].creation` 里。
 *
 *  2) **整页扫描**（兜底）：页面改版、字段改名时还能捞到东西。靠
 *     `~tplv-<模板id>-<变体>.<扩展名>` 区分同一张图的多个变体：
 *
 *       ~tplv-a9rns2rl98-image_raw.png     原图，无水印（3.87 MB）
 *       ~tplv-a9rns2rl98-cgen_lwm3.png     带「豆包 AI 生成」水印（3.89 MB，比原图还大一点）
 *       ~tplv-a9rns2rl98-cthumb_lwm3.png   带水印缩略图（99 KB）
 *       *.heic                             同样内容，HEIC 封装，体积小但兼容性别扭
 *
 * 变体分散在 p3 / p6 / p11 / p26 等不同主机上，所以分组只看 path，不能带主机。
 * 签名绑定完整 URL，不能自己拼后缀（改一个字符就 403），只能在页面给出的候选里挑。
 * 也正因为如此，体积不能用来判断哪张干净——带水印的反而更大。
 */
object ShareImageParser {

    /** 解析结果：能下的图 + 跳过的原因。 */
    data class Scan(val images: List<ResolvedImage>, val warnings: List<String>)

    private val IMAGE_HOSTS = listOf(
        "byteimg.com",
        "ibytedtos.com",
        "bytecdn.cn",
        "volccdn.com",
        "doubao.com",
        "doubaocdn.com",
        "dola.com",
    )

    /** 页面装饰性图片：头像、bot 图标、表情、静态资源。 */
    private val EXCLUDE_PATH = listOf(
        "user-avatar",
        "filebiztype",
        "icon-tiny",
        "/icon/",
        "/icons/",
        "/avatar/",
        "/avatars/",
        "/emoticon/",
        "/emoji/",
        "/obj/",
        "/static/",
        "/assets/",
    )

    /** 扩展名后面可能还跟着 `~tplv-xxx`，所以不能只锚 $。 */
    private val IMAGE_EXT = Regex(
        """\.(?:jpe?g|png|webp|heic|heif|avif|gif)(?:$|~)""",
        RegexOption.IGNORE_CASE,
    )

    /** 一个 creation 里取原图的字段优先级：raw 最干净，其余按显示尺寸退让。 */
    private val CREATION_FIELDS = listOf(
        "image_ori_raw",
        "image_ori",
        "image_raw",
        "image_preview",
        "image_thumb",
    )

    private const val MAX_IMAGE = 60
    private const val MAX_URLS = 400

    private data class Candidate(val url: String, val watermark: Int, val format: Int)

    fun extract(html: String): Scan {
        val collector = Collector()
        for (root in ShareHtmlParser.roots(html)) {
            runCatching { collector.walk(root) }
        }

        val structured = fromCreations(collector.creations)
        if (structured.isNotEmpty()) {
            return Scan(
                images = structured.mapIndexed { index, url ->
                    ResolvedImage(id = "img-$index", name = "图片 ${index + 1}", url = url)
                },
                warnings = emptyList(),
            )
        }

        return fromScan(collector.allUrls)
    }

    // ---------------------------------------------------------------- 结构化

    /** 每个 creation 取一张原图，按 path 去重（同一张图可能在多个块里重复出现）。 */
    private fun fromCreations(creations: List<JSONObject>): List<String> {
        val picked = LinkedHashMap<String, String>()
        for (creation in creations) {
            val url = creationUrl(creation) ?: continue
            val parsed = url.toHttpUrlOrNull() ?: continue
            if (classify(parsed) == null) continue
            picked.getOrPut(stemOf(parsed)) { url }
            if (picked.size >= MAX_IMAGE) break
        }
        return picked.values.toList()
    }

    private fun creationUrl(creation: JSONObject): String? {
        val image = when (val raw = creation.opt("image")) {
            is JSONObject -> raw
            is String -> runCatching { JSONObject(raw) }.getOrNull()
            else -> null
        } ?: return null

        for (field in CREATION_FIELDS) {
            val url = urlOf(image.opt(field)) ?: continue
            // `image_ori_raw` 之外可能出现 `~tplv-xxx-lwm` 这类带水印变体，跳过
            if (watermarkOf(url) >= 2) continue
            return url
        }
        return null
    }

    private fun urlOf(value: Any?): String? = when (value) {
        is String -> value.trim().takeIf { it.startsWith("http") }
        is JSONObject -> value.optString("url", "").trim().takeIf { it.startsWith("http") }
        else -> null
    }

    // ---------------------------------------------------------------- 扫描兜底

    private fun fromScan(raw: Set<String>): Scan {
        // 按「去掉 ~tplv 模板段和扩展名的 path」分组：同一张图的多个变体归到一起
        val groups = LinkedHashMap<String, MutableList<Candidate>>()
        for (text in raw) {
            val parsed = text.toHttpUrlOrNull() ?: continue
            val candidate = classify(parsed) ?: continue
            groups.getOrPut(stemOf(parsed)) { ArrayList() } += candidate
        }

        val picked = ArrayList<String>()
        var onlyWatermark = 0
        for (variants in groups.values) {
            val best = variants.minWithOrNull(
                compareBy({ it.watermark }, { it.format })
            ) ?: continue
            // 宁可不给，也不拿带水印的凑数
            if (best.watermark >= 2) {
                onlyWatermark++
                continue
            }
            picked += best.url
            if (picked.size >= MAX_IMAGE) break
        }

        if (picked.isEmpty()) {
            throw GrabException(
                if (onlyWatermark > 0) "这条分享里的 $onlyWatermark 张图只有带水印版本，已跳过。"
                else "没有找到可下载的图片。请确认这条分享里包含已生成的图片（视频请切到「视频下载」）。"
            )
        }

        val warnings = ArrayList<String>()
        if (onlyWatermark > 0) warnings += "$onlyWatermark 张图只有带水印版本，已跳过"

        return Scan(
            images = picked.mapIndexed { index, url ->
                ResolvedImage(id = "img-$index", name = "图片 ${index + 1}", url = url)
            },
            warnings = warnings,
        )
    }

    // ---------------------------------------------------------------- 页面遍历

    /**
     * 一次遍历同时收两样东西：
     *  - creations：长得像「一条作品」的节点（含 image 对象），用于结构化取图；
     *  - allUrls：所有 http 字符串，用于兜底扫描。
     */
    private class Collector {
        val creations = ArrayList<JSONObject>()
        val allUrls = LinkedHashSet<String>()
        private var visited = 0

        fun walk(value: Any?, depth: Int = 0) {
            if (depth > 32 || ++visited > 120_000) return
            if (creations.size > MAX_IMAGE * 2) return
            when (value) {
                is String -> {
                    val trimmed = value.trim()
                    if (trimmed.startsWith("http")) {
                        if (trimmed.length <= 4096 && allUrls.size < MAX_URLS) allUrls += trimmed
                    } else if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
                        // JSON 字符串套 JSON，再解一层
                        runCatching { walk(JSONTokener(trimmed).nextValue(), depth + 1) }
                    }
                }
                is JSONObject -> {
                    harvest(value)
                    val keys = value.keys()
                    while (keys.hasNext()) walk(value.opt(keys.next()), depth + 1)
                }
                is JSONArray -> for (i in 0 until value.length()) walk(value.opt(i), depth + 1)
                else -> Unit
            }
        }

        private fun harvest(node: JSONObject) {
            if (node.opt("image") is JSONObject) {
                creations += node
            }
            // 嵌套容器：creations / media 数组里直接放作品对象
            for (key in CONTAINER_KEYS) {
                val arr = node.optJSONArray(key) ?: continue
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    if (item.opt("image") is JSONObject) {
                        creations += item
                    }
                    // rich_media_layout_block.media[].creation.image
                    val nested = item.optJSONObject("creation") ?: continue
                    if (nested.opt("image") is JSONObject) creations += nested
                }
            }
        }

        private companion object {
            val CONTAINER_KEYS = listOf("creations", "media", "items")
        }
    }

    // ---------------------------------------------------------------- URL 判定

    /** 通过筛选的返回候选，否则 null。 */
    private fun classify(url: HttpUrl): Candidate? {
        if (url.scheme != "https" || url.port != 443) return null
        if (IMAGE_HOSTS.none { url.host == it || url.host.endsWith(".$it") }) return null

        val path = url.encodedPath.lowercase()
        if (EXCLUDE_PATH.any { path.contains(it) }) return null

        val hasExt = IMAGE_EXT.containsMatchIn(path)
        if (!hasExt) {
            // 少数地址不带扩展名，用「图片 CDN 主机 + 签名参数」兜一下
            val imageHost = url.host.contains("imagex") || url.host.contains("image")
            val signed = url.queryParameter("x-signature") != null ||
                url.queryParameter("lk3s") != null ||
                url.queryParameter("rk3s") != null
            if (!(imageHost && signed)) return null
        }

        val format = when (path.substringAfterLast('.', "")) {
            "png", "jpg", "jpeg" -> 0
            "webp", "" -> 1
            else -> 2 // heic / heif / avif：体积小但相册兼容性差
        }
        return Candidate(url.toString(), watermarkOf(url.toString()), format)
    }

    /** 0 = 无水印 / 未标变体，1 = 未知变体，2 = 明确带水印。 */
    private fun watermarkOf(raw: String): Int {
        val path = raw.substringBefore('?').lowercase()
        val tplv = path.substringAfter("~tplv", "")
        return when {
            tplv.contains("image_raw") || tplv.contains("ori_raw") -> 0
            tplv.isEmpty() -> 0
            tplv.contains("lwm") || tplv.contains("watermark") -> 2
            else -> 1
        }
    }

    /** 去掉 `~tplv` 模板段与扩展名，且**不带主机**——同一张图的变体分布在不同 CDN 主机上。 */
    private fun stemOf(url: HttpUrl): String {
        var path = url.encodedPath
        val cut = path.indexOf("~tplv")
        if (cut > 0) path = path.substring(0, cut)
        val dot = path.lastIndexOf('.')
        if (dot > path.lastIndexOf('/')) path = path.substring(0, dot)
        return path
    }
}
