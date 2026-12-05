package com.wallpaper.live3d.diag

import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 日志行格式：`2026-12-04 21:16:05.123 1234 E/[AppBridge]: 消息`，有异常时下面接完整堆栈。
 * 纯 Kotlin，不依赖 Android，单元测试直接测。
 */
object LogLine {
    /** 一条消息最多留这么多字符：页面打出一个巨大的对象时，不至于几行就把日志文件撑满 */
    const val MAX_MESSAGE = 4000

    private val dateFormat = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    }

    fun format(timeMillis: Long, pid: Int, level: Char, tag: String, message: String, error: Throwable? = null): String {
        val msg = if (message.length > MAX_MESSAGE) message.take(MAX_MESSAGE) + "…（截断）" else message
        val sb = StringBuilder()
            .append(dateFormat.get()!!.format(Date(timeMillis))).append(' ')
            .append(pid).append(' ')
            .append(level).append('/').append(tag).append(": ")
            .append(msg).append('\n')
        if (error != null) {
            val sw = StringWriter()
            error.printStackTrace(PrintWriter(sw))
            sb.append(sw.toString().trimEnd()).append('\n')
        }
        return sb.toString()
    }
}

/**
 * 会轮换的日志文件：`app.log` 写满 maxBytes 就改名成 `app.old.log`（只留一份旧的）。
 * 所有读写出错都吞掉：记日志失败不能影响 App。调用方负责串行（DiagLog 用单线程队列）。
 */
class RotatingLogFile(private val dir: File, private val maxBytes: Long = 512 * 1024) {

    private val current get() = File(dir, "app.log")
    private val old get() = File(dir, "app.old.log")

    fun append(text: String) {
        try {
            dir.mkdirs()
            val bytes = text.toByteArray(Charsets.UTF_8)
            val cur = current
            if (cur.length() > 0 && cur.length() + bytes.size > maxBytes) {
                old.delete()
                cur.renameTo(old)
            }
            java.io.FileOutputStream(cur, true).use { it.write(bytes) }
        } catch (_: Exception) {
            // 存储满、目录不能写：这一条就不记了
        }
    }

    /** 最后 lines 行，按写入顺序；当前文件不够时从旧文件末尾补 */
    fun tail(lines: Int): List<String> {
        val now = readLines(current)
        if (now.size >= lines) return now.takeLast(lines)
        return readLines(old).takeLast(lines - now.size) + now
    }

    private fun readLines(file: File): List<String> = try {
        if (file.isFile) file.readLines(Charsets.UTF_8) else emptyList()
    } catch (_: Exception) {
        emptyList()
    }
}
