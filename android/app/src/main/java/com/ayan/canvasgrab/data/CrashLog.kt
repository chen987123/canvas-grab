package com.ayan.canvasgrab.data

import android.content.Context
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 崩溃/异常落盘。前台服务里出错时进程会直接死掉，用户只看到「已停止」，
 * 所以所有 catch(Throwable) 都往这里写一份，下次启动在界面上原样显示。
 */
object CrashLog {

    private const val DIR = "logs"
    private const val NAME = "last_crash.txt"

    private fun file(context: Context): File =
        File(File(context.filesDir, DIR).apply { mkdirs() }, NAME)

    fun write(context: Context, error: Throwable, tag: String) {
        runCatching {
            val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
            val text = buildString {
                appendLine("时间: $time")
                appendLine("位置: $tag")
                appendLine(
                    "设备: ${Build.MANUFACTURER} ${Build.MODEL} / Android " +
                        "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
                )
                // 原因链放最前面：卡片可见区域有限，关键信息不能埋在末尾
                appendLine("异常链:")
                var current: Throwable? = error
                var guard = 0
                while (current != null && guard < 6) {
                    appendLine("  " + current.javaClass.name + (current.message?.let { ": $it" } ?: ""))
                    current = current.cause
                    guard++
                }
                appendLine()
                appendLine(error.stackTraceToString())
            }
            file(context).writeText(text)
        }
    }

    fun read(context: Context): String? = runCatching {
        file(context).takeIf { it.exists() }?.readText()?.takeIf { it.isNotBlank() }
    }.getOrNull()

    fun clear(context: Context) {
        runCatching { file(context).delete() }
    }
}
