package com.ayan.canvasgrab.core

import android.util.Base64
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 播放地址信封解密。
 *
 * 协议：SHA512( SHA512(seed) || SALT ) 取前 32 字节，前 16 字节做 AES-128 密钥、后 16 字节做 CBC 的 IV，
 * 密文去掉开头 4 字节前缀后按 PKCS#7 填充解出明文 URL。
 * 若 base64 解出来本身就是 https:// 开头的明文，直接使用（新版本接口有这种返回）。
 */
object PlaybackDecoder {

    private const val SALT_B64 =
        "TdTC5rgxYgkOUrPHpnM7pByyRiuCmrWKGWs521cXdST0m69/COjWjSanLjfBqVovHwWlGJKu8pSXMrYqOKrdWA=="

    private val MEDIA_DOMAINS = listOf(
        "doubao.com",
        // 封面/缩略图走 aka.doubaocdn.com，不在 doubao.com 域下
        "doubaocdn.com",
        "dola.com",
        "byteimg.com", "ibytedtos.com", "365yg.com", "douyinvod.com", "douyin.com",
    )
    private val PLAYBACK_DOMAINS = listOf("snssdk.com")

    fun decode(encoded: String, seed: String?): String {
        var bytes = base64(encoded)
        val head = if (bytes.size >= 8) String(bytes, 0, 8, Charsets.UTF_8) else ""
        if (!head.startsWith("https://")) {
            if (seed.isNullOrEmpty() || bytes.size < 20) throw GrabException("视频地址格式已变化")
            val sha512 = MessageDigest.getInstance("SHA-512")
            val seedHash = sha512.digest(base64(seed))
            val salt = base64(SALT_B64)
            val material = MessageDigest.getInstance("SHA-512").digest(seedHash + salt)

            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(material.copyOfRange(0, 16), "AES"),
                IvParameterSpec(material.copyOfRange(16, 32)),
            )
            // 前 4 字节是信封前缀，不参与解密。
            bytes = cipher.doFinal(bytes, 4, bytes.size - 4)
        }
        val text = String(bytes, Charsets.UTF_8).trimEnd { it.code in 0..0x20 }
        return validate(text, ResourceKind.MEDIA).toString()
    }

    /** 只放行 https、默认端口、无 userinfo、且域名在白名单里的地址。 */
    fun validate(raw: String, kind: ResourceKind): HttpUrl {
        val url = raw.toHttpUrlOrNull() ?: throw GrabException("返回了不受支持的资源地址")
        val domains = if (kind == ResourceKind.MEDIA) MEDIA_DOMAINS else PLAYBACK_DOMAINS
        val hostAllowed = domains.any { url.host.endsWith(".$it") }
        if (url.scheme != "https" ||
            url.username.isNotEmpty() ||
            url.password.isNotEmpty() ||
            url.port != 443 ||
            !hostAllowed
        ) {
            throw GrabException("返回了不受支持的资源地址")
        }
        if (kind == ResourceKind.PLAYBACK && !url.encodedPath.startsWith("/video/fplay/")) {
            throw GrabException("视频播放信息格式已变化，请稍后重试")
        }
        return url
    }

    private fun base64(value: String): ByteArray = try {
        Base64.decode(value, Base64.DEFAULT)
    } catch (error: IllegalArgumentException) {
        // 少数接口用 URL-safe 字母表
        Base64.decode(value, Base64.URL_SAFE or Base64.NO_WRAP)
    }
}
