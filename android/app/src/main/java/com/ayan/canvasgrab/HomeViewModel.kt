package com.ayan.canvasgrab

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import com.ayan.canvasgrab.core.ShareUrl
import com.ayan.canvasgrab.data.CrashLog
import com.ayan.canvasgrab.data.DownloadKind
import com.ayan.canvasgrab.service.DownloadService

class HomeViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = application.getSharedPreferences("doubao_prefs", Context.MODE_PRIVATE)

    var links by mutableStateOf("")
        private set

    /** 当前 tab：视频下载 / 图片下载。链接输入框是共用的，切 tab 不丢内容。 */
    var tab by mutableStateOf(DownloadKind.VIDEO)
        private set

    /** 用户自选的保存目录（SAF tree uri），null 表示走默认的「下载/无水印」。 */
    var treeUri: String? by mutableStateOf(prefs.getString(KEY_TREE_URI, null))
        private set

    val dirLabel: String
        get() = treeUri?.let { raw ->
            Uri.parse(raw).lastPathSegment?.substringAfterLast(':')?.ifEmpty { "存储根目录" } ?: "已选文件夹"
        } ?: "下载/无水印"

    fun updateLinks(value: String) {
        links = value
    }

    fun selectTab(value: DownloadKind) {
        if (tab == value) return
        tab = value
    }

    /** 从「分享」进来时追加，不覆盖已经输入的内容。 */
    fun appendLinks(value: String) {
        if (value.isBlank()) return
        val trimmed = value.trim()
        links = if (links.isBlank()) trimmed else "${links.trimEnd()}\n$trimmed"
    }

    fun updateTreeUri(value: String?) {
        treeUri = value
        prefs.edit().putString(KEY_TREE_URI, value).apply()
    }

    /** 返回 null 表示已启动；否则是需要提示给用户的原因。 */
    fun start(context: Context): String? {
        val list = ShareUrl.splitLinks(links)
        if (list.isEmpty()) return "请先粘贴分享链接"
        return try {
            ContextCompat.startForegroundService(context, DownloadService.intent(context, list, treeUri, tab))
            null
        } catch (error: Throwable) {
            // 后台启动前台服务被系统拦下（部分 ROM）时，给提示而不是闪退
            CrashLog.write(context, error, "startForegroundService")
            "启动下载服务失败：" + (error.message ?: error.javaClass.simpleName)
        }
    }

    private companion object {
        const val KEY_TREE_URI = "tree_uri"
    }
}
