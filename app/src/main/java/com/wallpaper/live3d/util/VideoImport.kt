package com.wallpaper.live3d.util

import java.io.InputStream
import java.io.OutputStream

/**
 * 导入视频壁纸：判断选中的是不是视频、检查大小、复制（纯逻辑，不依赖 Android）。
 *
 * 视频要整个复制进 App：系统给的读取授权重启后就没了，原文件也可能被删或移走。
 */
object VideoImport {

    /** 播放时文件大小要用 Int 告诉 WebView（见 ui/RangedFile），超过就读不了 */
    private const val MAX_BYTES = Int.MAX_VALUE.toLong()

    /** 复制完至少给手机留这么多空间 */
    private const val RESERVE_BYTES = 200L * 1024 * 1024

    private const val BUFFER_BYTES = 256 * 1024

    /** 每复制这么多检查一次剩余空间 */
    private const val SPACE_CHECK_BYTES = 16L * 1024 * 1024

    private const val TOO_BIG = "视频超过 2 GB，换个短一点的试试"
    private const val NO_SPACE = "手机存储空间不够，清理后再试"

    private val EXTENSIONS = listOf("mp4", "m4v", "webm", "mov", "mkv", "3gp")

    /** message 直接显示给用户 */
    class ImportException(message: String) : Exception(message)

    private fun extensionOf(fileName: String) = fileName.substringAfterLast('.', "").lowercase()

    /** 先看系统给的类型，说不清时（空、octet-stream）看扩展名 */
    fun isVideo(mime: String?, fileName: String): Boolean = when {
        mime == null || mime.isEmpty() || mime == "application/octet-stream" || mime == "*/*" ->
            extensionOf(fileName) in EXTENSIONS
        else -> mime.startsWith("video/")
    }

    /** 存成什么扩展名：文件名里的认识就用，不然按类型，都不认识当 mp4（播放时按内容识别，不靠扩展名） */
    fun extensionFor(mime: String?, fileName: String): String {
        val ext = extensionOf(fileName)
        return when {
            ext in EXTENSIONS -> ext
            mime == "video/webm" -> "webm"
            else -> "mp4"
        }
    }

    /**
     * @param size 视频大小，不知道时 -1
     * @return 不能导入的原因，可以导入返回 null
     */
    fun checkSize(size: Long, usable: Long): String? = when {
        size > MAX_BYTES -> TOO_BIG
        usable - maxOf(size, 0) < RESERVE_BYTES -> NO_SPACE
        else -> null
    }

    /**
     * 复制并报进度（每个百分比最多报一次；大小未知时不报）。
     * 有的应用不给大小或给得不准，所以边复制边再检查。
     */
    fun copy(input: InputStream, output: OutputStream, total: Long, usable: () -> Long, onPercent: (Int) -> Unit) {
        val buffer = ByteArray(BUFFER_BYTES)
        var copied = 0L
        var nextCheck = 0L
        var lastPercent = -1
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            if (copied + n > MAX_BYTES) throw ImportException(TOO_BIG)
            if (copied >= nextCheck) {
                if (usable() < RESERVE_BYTES) throw ImportException(NO_SPACE)
                nextCheck = copied + SPACE_CHECK_BYTES
            }
            output.write(buffer, 0, n)
            copied += n
            if (total > 0) {
                val percent = (copied * 100 / total).coerceAtMost(100).toInt()
                if (percent != lastPercent) {
                    lastPercent = percent
                    onPercent(percent)
                }
            }
        }
    }
}
