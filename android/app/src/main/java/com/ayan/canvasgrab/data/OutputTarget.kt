package com.ayan.canvasgrab.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import com.ayan.canvasgrab.core.GrabException
import java.io.BufferedOutputStream
import java.io.OutputStream

/** 一次落盘的结果：给人看的路径 + 可直接打开的 uri。 */
data class SavedFile(val path: String, val uri: Uri?)

/** 一个正在写的文件；commit 之后才算成功，abort 负责清掉半截文件。 */
interface Sink {
    val output: OutputStream
    fun commit(): SavedFile
    fun abort()
}

/** 保存位置策略：默认走 MediaStore（Download/无水印），也可换成用户选的 SAF 目录。 */
interface OutputTarget {
    val label: String
    fun open(fileName: String, mimeType: String): Sink
}

/**
 * 默认保存位置。走 MediaStore 的 Downloads 集合，不需要任何存储权限，
 * 文件会出现在「下载/无水印」里，其它 App 也能看到。
 * IS_PENDING=1 → 写完置 0，避免下载中途被相册/播放器扫到半截文件。
 */
class MediaStoreTarget(private val context: Context) : OutputTarget {

    override val label: String = "下载/无水印"

    override fun open(fileName: String, mimeType: String): Sink {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/无水印")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw GrabException("无法创建文件，请检查「下载」目录是否可用")
        val raw = (try {
            resolver.openOutputStream(uri)
        } catch (error: Exception) {
            null
        }) ?: run {
            runCatching { resolver.delete(uri, null, null) }
            throw GrabException("无法写入下载目录，请检查剩余空间")
        }

        return object : Sink {
            override val output: OutputStream = BufferedOutputStream(raw, 128 * 1024)

            override fun commit(): SavedFile {
                val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
                return SavedFile("下载/无水印/$fileName", uri)
            }

            override fun abort() {
                runCatching { output.close() }
                runCatching { resolver.delete(uri, null, null) }
            }
        }
    }
}

/**
 * 用户自选目录（SAF）。权限通过 takePersistableUriPermission 持久化，重启后仍可用。
 * 失败时直接删除半截文件，不留残渣。
 */
class SafTarget(
    private val context: Context,
    private val treeUri: Uri,
    override val label: String,
) : OutputTarget {

    override fun open(fileName: String, mimeType: String): Sink {
        val parent = DocumentFile.fromTreeUri(context, treeUri)
            ?: throw GrabException("保存文件夹已失效，请重新选择")
        if (!parent.canWrite()) throw GrabException("保存文件夹不可写，请重新选择")
        val document = parent.createFile(mimeType, fileName)
            ?: throw GrabException("无法在所选文件夹创建文件")
        val raw = (try {
            context.contentResolver.openOutputStream(document.uri)
        } catch (error: Exception) {
            null
        }) ?: run {
            runCatching { document.delete() }
            throw GrabException("无法写入所选文件夹")
        }

        return object : Sink {
            override val output: OutputStream = BufferedOutputStream(raw, 128 * 1024)

            override fun commit(): SavedFile =
                SavedFile("${label}/${document.name ?: fileName}", document.uri)

            override fun abort() {
                runCatching { output.close() }
                runCatching { document.delete() }
            }
        }
    }
}
