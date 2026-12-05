package com.wallpaper.live3d.diag

import android.content.Context
import java.io.File

/**
 * Java 层未捕获的异常：先把堆栈同步写进日志、留一个"有未处理的闪退"标记，再交给系统原来的处理（进程照常退出）。
 * 下次打开 App 时 CrashPrompt 看到标记就问要不要生成诊断报告。
 * 底层库崩溃（ONNX、WebView 显卡进程）走不到这里，Android 11 起靠系统的进程退出记录发现。
 */
object CrashHandler {

    @Volatile
    private var installed = false

    /** 标记文件，内容是闪退时间（毫秒） */
    fun markerFile(context: Context): File = File(DiagLog.logDir(context), "crash_pending")

    fun install(context: Context) {
        if (installed) return
        installed = true
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                DiagLog.e("[Crash]", "未捕获的异常（线程 ${thread.name}）", error)
                DiagLog.flushSync()
                val marker = markerFile(app)
                marker.parentFile?.mkdirs()
                marker.writeText(System.currentTimeMillis().toString())
            } catch (_: Throwable) {
            }
            if (previous != null) {
                previous.uncaughtException(thread, error)
            } else {
                android.os.Process.killProcess(android.os.Process.myPid())
                kotlin.system.exitProcess(10)
            }
        }
    }
}
