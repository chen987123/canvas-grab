package com.ayan.canvasgrab.core

import org.json.JSONObject

/** vid 只允许字母数字下划线连字符，长度 1~100（同时用于防注入文件名）。 */
internal val VID_PATTERN = Regex("""^[\w-]{1,100}$""")

/** 所有可预期的失败都走这里，message 直接展示给用户（与桌面版文案保持一致）。 */
class GrabException(message: String) : Exception(message)

/** 资源类型决定域名白名单与路径校验规则。 */
enum class ResourceKind { SHARE, PLAYBACK, MEDIA }

/** 分享页里扫出来的原始视频块：vid + video_model。 */
data class SharedVideo(val vid: String, val model: JSONObject)

/** 解析完成、已拿到无水印直链的视频。 */
data class ResolvedVideo(
    val id: String,
    val name: String,
    val vid: String,
    val url: String,
    val width: Int,
    val height: Int,
    val definition: String,
)

/** 单条分享链接的解析结果；warnings 里是“这条链接里某个视频失败”的原因，不影响其它视频。 */
data class ParseResult(
    val shareUrl: String,
    val videos: List<ResolvedVideo>,
    val warnings: List<String>,
)

/** 解析完成、已拿到直链的图片。 */
data class ResolvedImage(
    val id: String,
    val name: String,
    val url: String,
)

/** 单条分享链接的图片解析结果。 */
data class ImageParseResult(
    val shareUrl: String,
    val images: List<ResolvedImage>,
    val warnings: List<String>,
)
