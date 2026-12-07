package com.ayan.canvasgrab.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import com.ayan.canvasgrab.MainActivity
import com.ayan.canvasgrab.R
import com.ayan.canvasgrab.core.GrabException
import com.ayan.canvasgrab.core.ShareService
import com.ayan.canvasgrab.core.HttpFetcher
import com.ayan.canvasgrab.data.CrashLog
import com.ayan.canvasgrab.data.DownloadItem
import com.ayan.canvasgrab.data.DownloadJob
import com.ayan.canvasgrab.data.DownloadKind
import com.ayan.canvasgrab.data.DownloadStore
import com.ayan.canvasgrab.data.ItemStatus
import com.ayan.canvasgrab.data.JobState
import com.ayan.canvasgrab.data.MediaStoreTarget
import com.ayan.canvasgrab.data.OutputTarget
import com.ayan.canvasgrab.data.SafTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

/**
 * 下载任务跑在前台服务里：切到后台、锁屏都不会被杀。
 * 状态写在 DownloadStore，Activity 只负责渲染。
 */
class DownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var wakeLock: PowerManager.WakeLock? = null

    /** onStartCommand 跑在主线程，普通布尔量足够；防止连点两次起两个任务。 */
    private var started = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        // 建通道失败（极少数 ROM）不能让服务创建就崩，否则点下载直接闪退
        runCatching { createChannel() }
            .onFailure { CrashLog.write(this, it, "createChannel") }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        // 已有任务在跑：保留原来的通知和协程，绝不能 stopSelf（会把正在跑的任务一起带走）
        if (started || DownloadStore.isRunning) return START_NOT_STICKY

        val links = intent.getStringArrayListExtra(EXTRA_LINKS)?.filter { it.isNotBlank() }.orEmpty()
        val treeUri = intent.getStringExtra(EXTRA_TREE_URI)
        val kind = if (intent.getStringExtra(EXTRA_KIND) == "image") DownloadKind.IMAGE else DownloadKind.VIDEO

        // 用 startForegroundService 拉起来的服务必须先 startForeground，否则 5 秒后 ANR/崩溃。
        // 这一步本身也可能抛（类型/权限/通知不合法），所以单独兜住，出问题也要留下堆栈。
        try {
            startAsForeground("准备中…", "正在启动下载任务")
        } catch (error: Throwable) {
            CrashLog.write(this, error, "startForeground")
            DownloadStore.set(
                DownloadJob(
                    id = UUID.randomUUID().toString(),
                    dirLabel = "",
                    state = JobState.FAILED,
                    kind = kind,
                    message = "无法启动前台服务：" + describe(error),
                    finishedAt = System.currentTimeMillis(),
                )
            )
            stopSelf()
            return START_NOT_STICKY
        }

        if (links.isEmpty()) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        started = true

        scope.launch {
            try {
                run(links, treeUri, kind)
            } catch (error: Throwable) {
                // 连 Error（OOM / StackOverflow）也兜住：宁可报错，也不要让进程直接死
                CrashLog.write(this@DownloadService, error, "DownloadService.run")
                val message = describe(error)
                DownloadStore.set(
                    DownloadJob(
                        id = UUID.randomUUID().toString(),
                        dirLabel = "",
                        state = JobState.FAILED,
                        kind = kind,
                        message = message,
                        finishedAt = System.currentTimeMillis(),
                    )
                )
                finishNotification("任务失败", message)
            } finally {
                started = false
                ServiceCompat.stopForeground(this@DownloadService, ServiceCompat.STOP_FOREGROUND_DETACH)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        releaseWakeLock()
        scope.cancel()
        super.onDestroy()
    }

    // ---- 任务主流程 ----

    private suspend fun run(links: List<String>, treeUri: String?, kind: DownloadKind) {
        acquireWakeLock()
        val target: OutputTarget = if (treeUri.isNullOrEmpty()) {
            MediaStoreTarget(applicationContext)
        } else {
            SafTarget(applicationContext, Uri.parse(treeUri), labelOf(treeUri))
        }
        val share = ShareService(HttpFetcher(HttpFetcher.defaultClient()))
        val noun = if (kind == DownloadKind.IMAGE) "图片" else "视频"

        var job = DownloadJob(
            id = UUID.randomUUID().toString(),
            dirLabel = target.label,
            state = JobState.PARSING,
            kind = kind,
        )
        DownloadStore.set(job)
        notifyProgress("正在解析链接…", "共 ${links.size} 条链接", percent = 0, indeterminate = true)

        val items = ArrayList<DownloadItem>()
        val warnings = ArrayList<String>()

        try {
            // 多条链接 × 每条多张图/多个视频：全部并到一个队列里，按 key 去重
            for (link in links) {
                try {
                    if (kind == DownloadKind.IMAGE) {
                        val parsed = share.parseImages(link)
                        warnings += parsed.warnings
                        for (image in parsed.images) {
                            if (items.none { it.key == image.url }) {
                                items += DownloadItem(
                                    id = UUID.randomUUID().toString(),
                                    name = image.name,
                                    key = image.url,
                                    url = image.url,
                                )
                            }
                        }
                    } else {
                        val parsed = share.parse(link)
                        warnings += parsed.warnings
                        for (video in parsed.videos) {
                            if (items.none { it.key == video.vid }) {
                                items += DownloadItem(
                                    id = UUID.randomUUID().toString(),
                                    name = video.name,
                                    key = video.vid,
                                    url = video.url,
                                )
                            }
                        }
                    }
                } catch (error: Exception) {
                    warnings += "$link：${error.message ?: "解析失败"}"
                }
            }

            if (items.isEmpty()) {
                throw GrabException(warnings.joinToString("；").ifEmpty { "没有找到可下载的$noun" })
            }

            // 合并后统一编号，否则每条链接都从「图片 1」开始，列表里全是重名
            for (index in items.indices) {
                items[index] = items[index].copy(name = "$noun ${index + 1}")
            }

            job = job.copy(state = JobState.DOWNLOADING, items = items.toList(), warnings = warnings.toList())
            DownloadStore.set(job)

            var lastPublish = 0L
            var lastNotify = 0L

            for (index in items.indices) {
                items[index] = items[index].copy(status = ItemStatus.SAVING, bytes = 0)
                DownloadStore.set(job.copy(items = items.toList(), warnings = warnings.toList()))
                val item = items[index]

                try {
                    val onProgress: (Long, Long) -> Unit = { bytes, total ->
                        items[index] = items[index].copy(bytes = bytes, total = total)
                        val now = System.currentTimeMillis()
                        // 每 64 KB 都推一次会让 UI 抖，节流到 250ms / 900ms
                        if (now - lastPublish > 250) {
                            lastPublish = now
                            DownloadStore.set(job.copy(items = items.toList(), warnings = warnings.toList()))
                        }
                        if (now - lastNotify > 900) {
                            lastNotify = now
                            val percent = if (total > 0) ((bytes * 100) / total).toInt().coerceIn(0, 100) else 0
                            notifyProgress(
                                "正在下载 ${index + 1}/${items.size}",
                                "${items[index].name} · ${if (total > 0) "$percent%" else formatSize(bytes)}",
                                percent = percent,
                                indeterminate = total <= 0,
                            )
                        }
                    }
                    val saved = if (kind == DownloadKind.IMAGE) {
                        share.saveImage(item.url, target, onProgress)
                    } else {
                        share.save(item.url, item.key, target, onProgress)
                    }
                    items[index] = items[index].copy(status = ItemStatus.DONE, path = saved.path, uri = saved.uri)
                } catch (error: Exception) {
                    items[index] = items[index].copy(status = ItemStatus.FAILED, error = error.message ?: "下载失败")
                }
                DownloadStore.set(job.copy(items = items.toList(), warnings = warnings.toList()))
            }

            job = job.copy(
                state = JobState.DONE,
                items = items.toList(),
                warnings = warnings.toList(),
                finishedAt = System.currentTimeMillis(),
            )
            DownloadStore.set(job)

            val done = items.count { it.status == ItemStatus.DONE }
            val failed = items.size - done
            finishNotification(
                if (failed == 0) "全部完成 · $done ${job.unit}" else "完成 $done ${job.unit}，失败 $failed 个",
                "已保存到 ${target.label}",
            )
        } catch (error: Exception) {
            val message = error.message ?: "任务失败"
            job = job.copy(
                state = JobState.FAILED,
                message = message,
                items = items.map {
                    if (it.status == ItemStatus.QUEUED || it.status == ItemStatus.SAVING) {
                        it.copy(status = ItemStatus.FAILED, error = message)
                    } else {
                        it
                    }
                },
                warnings = warnings.toList(),
                finishedAt = System.currentTimeMillis(),
            )
            DownloadStore.set(job)
            finishNotification("任务失败", message)
        } finally {
            releaseWakeLock()
        }
    }

    // ---- 通知 ----

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.notif_channel_desc)
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    private fun contentIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun buildNotification(
        title: String,
        text: String,
        percent: Int,
        indeterminate: Boolean,
        ongoing: Boolean,
    ): Notification = NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(android.R.drawable.stat_sys_download)
        .setContentTitle(title)
        .setContentText(text)
        .setStyle(NotificationCompat.BigTextStyle().bigText(text))
        .setOngoing(ongoing)
        .setOnlyAlertOnce(true)
        .setContentIntent(contentIntent())
        .setProgress(100, percent, indeterminate)
        .build()

    private fun startAsForeground(title: String, text: String) {
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(title, text, 0, true, true),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
    }

    private fun notifyProgress(title: String, text: String, percent: Int, indeterminate: Boolean) {
        runCatching {
            NotificationManagerCompat.from(this)
                .notify(NOTIFICATION_ID, buildNotification(title, text, percent, indeterminate, true))
        }
    }

    private fun finishNotification(title: String, text: String) {
        runCatching {
            val notification = NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setOngoing(false)
                .setAutoCancel(true)
                .setContentIntent(contentIntent())
                .build()
            NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, notification)
        }
    }

    // ---- 杂项 ----

    private fun acquireWakeLock() {
        if (wakeLock != null) return
        val power = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "doubao:download").apply {
            setReferenceCounted(false)
            runCatching { acquire(30 * 60 * 1000L) }
        }
    }

    private fun releaseWakeLock() {
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        wakeLock = null
    }

    private fun labelOf(treeUri: String): String {
        val segment = Uri.parse(treeUri).lastPathSegment ?: return "已选文件夹"
        return segment.substringAfterLast(':').ifEmpty { "存储根目录" }
    }

    private fun formatSize(bytes: Long): String = when {
        bytes >= 1024L * 1024 * 1024 -> String.format(Locale.US, "%.1f GB", bytes / 1024.0 / 1024 / 1024)
        bytes >= 1024L * 1024 -> String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024)
        bytes >= 1024 -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    /**
     * 给用户看的错误串。可预期的失败只显示 message；
     * 其它异常把整条 cause 链展开——ExceptionInInitializerError 这类
     * 真正的原因藏在 cause 里，不展开等于没信息。
     */
    private fun describe(error: Throwable): String {
        if (error is GrabException) return error.message ?: "任务失败"
        val chain = ArrayList<String>()
        var current: Throwable? = error
        var guard = 0
        while (current != null && guard < 6) {
            val label = current.javaClass.name + (current.message?.let { ": $it" } ?: "")
            if (chain.lastOrNull() != label) chain += label
            current = current.cause
            guard++
        }
        return chain.joinToString("\n  ← ")
    }

    companion object {
        private const val CHANNEL_ID = "doubao_download"
        private const val NOTIFICATION_ID = 17650
        const val EXTRA_LINKS = "extra_links"
        const val EXTRA_TREE_URI = "extra_tree_uri"
        const val EXTRA_KIND = "extra_kind"

        fun intent(
            context: Context,
            links: List<String>,
            treeUri: String?,
            kind: DownloadKind,
        ): Intent = Intent(context, DownloadService::class.java).apply {
            putStringArrayListExtra(EXTRA_LINKS, ArrayList(links))
            putExtra(EXTRA_TREE_URI, treeUri)
            putExtra(EXTRA_KIND, if (kind == DownloadKind.IMAGE) "image" else "video")
        }
    }
}
