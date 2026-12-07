package com.ayan.canvasgrab.core

/**
 * 分享链接归一化：只认 https://www.{doubao,dola}.com/thread/<id>，多余参数一律丢掉。
 * 国内站与国际站共用同一套分享页结构，所以两条域名都收。
 */
object ShareUrl {

    private const val MAX_INPUT = 10_000

    // 结尾必须紧跟字符串结束或空白/常见中文标点，避免把后面粘的文字一起吃进来。
    private val THREAD = Regex(
        """https://(?:www\.)?((?:doubao|dola)\.com)/thread/([A-Za-z0-9_-]+)(?=${'$'}|[\s/?#。，、）)\]」])"""
    )

    private val SEPARATORS = Regex("""[\s，,;；]+""")

    fun normalize(input: String?): String {
        if (input == null || input.length > MAX_INPUT) {
            throw GrabException("请粘贴有效的分享链接")
        }
        val match = THREAD.find(input)
            ?: throw GrabException("请使用分享功能生成的分享链接，形如 https://www.doubao.com/thread/…")
        val domain = match.groupValues[1]
        val id = match.groupValues[2]
        return "https://www.$domain/thread/$id"
    }

    /** 一次贴多条：按空白/中英文逗号分号切开，去空去重，保持原顺序。 */
    fun splitLinks(text: String): List<String> =
        text.split(SEPARATORS)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
}
