package com.ayan.canvasgrab.core

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/**
 * 从分享页 HTML 里挖出 video_model。
 *
 * 两个入口都要认（实测缺一个就会整页扫不到）：
 *  1) data-fn-args 属性，双引号与单引号两种写法；
 *  2) 内联脚本里的 window._ROUTER_DATA / _SSR_DATA。
 * 值可能是 JSON 字符串套 JSON，所以 walk 对字符串会再解一层。
 */
object ShareHtmlParser {

    /**
     * 注意：`{` 必须写成 `\{`。
     * 桌面 V8 允许裸 `{` 当字面量，但 Android 的 ICU 正则引擎（Android 14 起更严）
     * 会抛 PatternSyntaxException；而它发生在 <clinit> 里会被包成
     * ExceptionInInitializerError，整个类直接加载失败。
     */
    private val ATTR = Regex("""data-fn-args=(?:"([^"]+)"|'([^']+)')""")
    private val SCRIPT = Regex("""(?:_ROUTER_DATA|_SSR_DATA)\s*=\s*(\{[\s\S]*?)</script>""")
    private val ENTITY = Regex("""&(?:quot|apos|amp|lt|gt|#\d+|#x[0-9a-f]+);""", RegexOption.IGNORE_CASE)

    fun extract(html: String): List<SharedVideo> {
        val walker = Walker()
        val allRoots = roots(html)

        // 通道一：结构化容器，按数组顺序收，多视频编号与页面一致
        for (root in allRoots) runCatching { walker.findContainers(root) }
        // 通道二：整页扫描兜底，容器改名或结构变化时还能捞到
        for (root in allRoots) runCatching { walker.walk(root) }

        if (walker.found.isEmpty()) {
            throw GrabException(
                "没有找到可解析的视频。请确认分享中包含已生成的视频，且链接未失效；目前支持 thread 视频分享。"
            )
        }
        if (walker.found.size > 20) throw GrabException("单次最多解析 20 个视频，请缩小分享范围")
        return walker.found.values.toList()
    }

    /**
     * 把页面里所有能当 JSON 的块解析出来（data-fn-args 属性 + 内联脚本）。
     * 视频和图片两条解析链共用这一层，避免各自重复实现 HTML 抽取。
     */
    internal fun roots(html: String): List<Any?> {
        // 按出现位置排序后再解析：同一个页面里 data-fn-args 与内联脚本交替出现，
        // 分开两轮收集会把顺序打乱，导致多图/多视频的编号和页面上的先后对不上。
        val blocks = ArrayList<Pair<Int, String>>()
        for (match in ATTR.findAll(html)) {
            val payload = match.groupValues[1].ifEmpty { match.groupValues[2] }
            if (payload.isEmpty()) continue
            blocks += match.range.first to unescapeHtml(payload)
        }
        for (match in SCRIPT.findAll(html)) {
            val body = match.groupValues[1].trim().removeSuffix(";")
            if (body.isEmpty()) continue
            blocks += match.range.first to body
        }
        blocks.sortBy { it.first }

        val out = ArrayList<Any?>(blocks.size)
        for ((_, text) in blocks) runCatching { out += parse(text) }
        return out
    }

    private fun parse(text: String): Any? = JSONTokener(text).nextValue()

    private fun unescapeHtml(value: String): String {
        val named = mapOf("&quot;" to "\"", "&apos;" to "'", "&amp;" to "&", "&lt;" to "<", "&gt;" to ">")
        return ENTITY.replace(value) { match ->
            val entity = match.value
            val lower = entity.lowercase()
            named[lower] ?: run {
                val code = if (lower.startsWith("&#x")) {
                    lower.substring(3, lower.length - 1).toIntOrNull(16)
                } else {
                    lower.substring(2, lower.length - 1).toIntOrNull(10)
                }
                if (code != null && code in 0..0x10ffff) String(Character.toChars(code)) else entity
            }
        }
    }

    private class Walker {
        val found = LinkedHashMap<String, SharedVideo>()
        private var visited = 0
        private var containerVisited = 0

        /**
         * 通道一：找 creations / media 容器。
         * 每一项要么自己就是视频对象（vid + video_model），要么把视频包在 video / creation.video 下。
         */
        fun findContainers(value: Any?, depth: Int = 0) {
            if (depth > 32 || ++containerVisited > 80_000) return
            when (value) {
                is String -> {
                    val head = value.trimStart()
                    if (head.startsWith("[") || head.startsWith("{")) {
                        runCatching { findContainers(JSONTokener(value).nextValue(), depth + 1) }
                    }
                }
                is JSONObject -> {
                    val keys = value.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        val child = value.opt(key)
                        // video_list 是 video_model 内部的清晰度档位数组，不是创作容器
                        if ((key == "creations" || key == "media") && child is JSONArray) takeContainer(child)
                        findContainers(child, depth + 1)
                    }
                }
                is JSONArray -> for (index in 0 until value.length()) findContainers(value.opt(index), depth + 1)
                else -> Unit
            }
        }

        private fun takeContainer(list: JSONArray) {
            for (index in 0 until list.length()) {
                val item = list.optJSONObject(index) ?: continue
                add(item)
                add(item.optJSONObject("video"))
                add(item.optJSONObject("creation")?.optJSONObject("video"))
            }
        }

        /** 通道二：整页递归扫描。 */
        fun walk(value: Any?, depth: Int = 0) {
            if (depth > 32 || ++visited > 160_000) return
            when (value) {
                is String -> {
                    val head = value.trimStart()
                    if (head.startsWith("[") || head.startsWith("{")) {
                        runCatching { walk(JSONTokener(value).nextValue(), depth + 1) }
                    }
                }
                is JSONObject -> {
                    add(value)
                    val keys = value.keys()
                    while (keys.hasNext()) walk(value.opt(keys.next()), depth + 1)
                }
                is JSONArray -> for (index in 0 until value.length()) walk(value.opt(index), depth + 1)
                else -> Unit
            }
        }

        /** vid + video_model.fallback_api 齐了才算一条可解析的视频，两条通道共用。 */
        private fun add(node: JSONObject?) {
            if (node == null) return
            val raw = node.opt("video_model") ?: return
            val model = when (raw) {
                is JSONObject -> raw
                is String -> runCatching { JSONObject(raw) }.getOrNull()
                else -> null
            } ?: return
            if (model.opt("fallback_api") !is String) return

            val vid = node.opt("vid")?.toString()?.takeIf { it.isNotEmpty() && it != "null" }
                ?: model.optString("video_id", "")
            if (!VID_PATTERN.matches(vid)) return
            found[vid] = SharedVideo(vid, model)
        }
    }
}
