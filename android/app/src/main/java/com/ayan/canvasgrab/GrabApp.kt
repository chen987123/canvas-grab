package com.ayan.canvasgrab

import android.app.Application
import com.ayan.canvasgrab.data.CrashLog

/**
 * 兜住所有没人接的异常：先落盘，再交给系统走正常崩溃流程。
 * 目的不是「假装没崩」，而是让下一次启动能看到真实堆栈。
 */
class GrabApp : Application() {

    override fun onCreate() {
        super.onCreate()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { CrashLog.write(this, error, "uncaught/${thread.name}") }
            previous?.uncaughtException(thread, error)
        }
    }
}
