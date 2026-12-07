package com.ayan.canvasgrab.data

import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 任务类型，决定解析方式和落盘 MIME。 */
enum class DownloadKind { VIDEO, IMAGE }

enum class ItemStatus { QUEUED, SAVING, DONE, FAILED }

enum class JobState { PARSING, DOWNLOADING, DONE, FAILED }

data class DownloadItem(
    val id: String,
    val name: String,
    /** 去重用的媒体标识：视频是 vid，图片是图片地址。 */
    val key: String,
    val url: String,
    val status: ItemStatus = ItemStatus.QUEUED,
    val path: String? = null,
    val uri: Uri? = null,
    val error: String? = null,
    val bytes: Long = 0,
    /** -1 表示服务端没给 Content-Length */
    val total: Long = -1,
)

data class DownloadJob(
    val id: String,
    val dirLabel: String,
    val state: JobState,
    val kind: DownloadKind = DownloadKind.VIDEO,
    val items: List<DownloadItem> = emptyList(),
    val warnings: List<String> = emptyList(),
    val message: String? = null,
    val startedAt: Long = System.currentTimeMillis(),
    val finishedAt: Long? = null,
) {
    val finishedCount: Int get() = items.count { it.status == ItemStatus.DONE || it.status == ItemStatus.FAILED }
    val running: Boolean get() = state == JobState.PARSING || state == JobState.DOWNLOADING
    val unit: String get() = if (kind == DownloadKind.IMAGE) "张图片" else "个视频"
}

/**
 * 任务状态的唯一存放点：Service 写，UI 读。
 * 桌面版靠轮询 /api/progress，这里换成 StateFlow，UI 自动重组。
 */
object DownloadStore {

    private val _job = MutableStateFlow<DownloadJob?>(null)
    val job: StateFlow<DownloadJob?> = _job.asStateFlow()

    val isRunning: Boolean
        get() = _job.value?.running == true

    fun set(value: DownloadJob?) {
        _job.value = value
    }
}
