package com.ayan.canvasgrab.core

/** 分享链接归一化：只认 https://www.doubao.com/thread/<id>，多余参数一律丢掉。 */
object ShareUrl {

    private const val MAX_INPUT = 10_000

    // 结尾必须紧跟字符串结束或空白/常见中文标点，避免把后面粘的文字一起吃进来。
    private val THREAD = Regex(
        """https://(?:www\.)?doubao\.com/thread/[A-Za-z0-9_-]+(?=${'$'}|[\s/?#。，、）)\]」])"""
    )

    private val SEPARATORS = Regex("""[\s，,;；]+""")

    fun normalize(input: String?): String {
        if (input == null || input.length > MAX_INPUT) {
            throw GrabException("请粘贴有效的分享链接")
        }
        val match = THREAD.find(input)
            ?: throw GrabException("请使用分享功能生成的 https://www.doubao.com/thread/… 链接")
        val path = match.value.substringAfter("doubao.com")
        if (!path.startsWith("/thread/")) {
            throw GrabException("请使用分享功能生成的 https://www.doubao.com/thread/… 链接")
        }
        return "https://www.doubao.com$path"
    }

    /** 一次贴多条：按空白/中英文逗号分号切开，去空去重，保持原顺序。 */
    fun splitLinks(text: String): List<String> =
        text.split(SEPARATORS)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
}
