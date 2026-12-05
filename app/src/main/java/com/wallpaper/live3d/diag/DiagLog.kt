package com.wallpaper.live3d.diag

import android.content.Context
import android.os.Process
import android.util.Log
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 全局日志：同时写 logcat 和 App 自己的日志文件（filesDir/logs/app.log），诊断报告从文件里取。
 *
 * 普通用户拿不到 logcat，所以要自己存一份。写文件在一个后台线程里排队，不阻塞调用方；
 * 只有崩溃处理时用 flushSync 等它写完。init 之前的调用只写 logcat。
 * 不要在每帧、每个传感器事件里调它。
 */
object DiagLog {

    @Volatile
    private var file: RotatingLogFile? = null

    private val writer = Executors.newSingleThreadExecutor { r ->
        Thread(r, "DiagLog").apply { isDaemon = true }
    }

    fun init(context: Context) {
        if (file == null) file = RotatingLogFile(logDir(context))
    }

    fun logDir(context: Context): File = File(context.filesDir, "logs")

    fun d(tag: String, message: String, error: Throwable? = null) = log(Log.DEBUG, 'D', tag, message, error)
    fun i(tag: String, message: String, error: Throwable? = null) = log(Log.INFO, 'I', tag, message, error)
    fun w(tag: String, message: String, error: Throwable? = null) = log(Log.WARN, 'W', tag, message, error)
    fun e(tag: String, message: String, error: Throwable? = null) = log(Log.ERROR, 'E', tag, message, error)

    private fun log(priority: Int, level: Char, tag: String, message: String, error: Throwable?) {
        try {
            Log.println(priority, tag, if (error == null) message else message + '\n' + Log.getStackTraceString(error))
        } catch (_: Throwable) {
        }
        val f = file ?: return
        try {
            val line = LogLine.format(System.currentTimeMillis(), Process.myPid(), level, tag, message, error)
            writer.execute { f.append(line) }
        } catch (_: Throwable) {
            // 记日志失败不影响调用方
        }
    }

    /** 等排队的日志写完（崩溃时用：进程马上要没了） */
    fun flushSync(timeoutMs: Long = 1000) {
        try {
            writer.submit {}.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
        }
    }

    /** 日志文件最后 lines 行（在写日志的线程里读，不会读到写了一半的行） */
    fun tail(lines: Int): List<String> {
        val f = file ?: return emptyList()
        return try {
            writer.submit(Callable { f.tail(lines) }).get(3, TimeUnit.SECONDS)
        } catch (_: Exception) {
            emptyList()
        }
    }
}
