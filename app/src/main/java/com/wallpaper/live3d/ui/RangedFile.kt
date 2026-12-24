package com.wallpaper.live3d.ui

import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream

/**
 * 把本地文件按网页的分段请求（Range）包成响应，给 <video> 用。
 *
 * WebViewAssetLoader 不看 Range，一律回 200 整个文件，网页就认为这个视频不能跳转，
 * 取 30% 处的画面和循环播放都会失败，所以要自己回 206。
 *
 * 注意 WebView 拿到响应后会自己做两件事（Chromium 的 android_stream_reader_url_loader.cc、input_stream_reader.cc）：
 *   - 按请求的起点在流里跳过前面的字节 → [stream] 必须从文件开头给，这里不能先跳，否则跳两次、内容错位；
 *   - 用 available() 当文件大小算 Content-Length，但不会在终点截断 → [stream] 自己在终点结束。
 */
class RangedFile private constructor(
    val status: Int,
    val reason: String,
    val headers: Map<String, String>,
    val stream: InputStream,
) {

    companion object {
        private val SINGLE_RANGE = Regex("""\s*bytes\s*=\s*(\d*)\s*-\s*(\d*)\s*""", RegexOption.IGNORE_CASE)

        fun open(file: File, rangeHeader: String?): RangedFile {
            val size = file.length()
            val base = mapOf("Accept-Ranges" to "bytes")
            // 没有 Range，或者看不懂（别的单位、多段、数字太大）：回整个文件
            val match = rangeHeader?.let { SINGLE_RANGE.matchEntire(it) }
            val from = match?.groupValues?.get(1).orEmpty()
            val to = match?.groupValues?.get(2).orEmpty()
            val fromNumber = from.toLongOrNull()
            val toNumber = to.toLongOrNull()
            if (match == null || (from.isEmpty() && to.isEmpty()) ||
                (from.isNotEmpty() && fromNumber == null) || (to.isNotEmpty() && toNumber == null)
            ) {
                return RangedFile(200, "OK", base, BoundedFileStream(file, size))
            }

            val first: Long
            val last: Long
            if (fromNumber == null) {
                // bytes=-N：最后 N 个字节
                first = maxOf(0L, size - toNumber!!)
                last = size - 1
            } else {
                first = fromNumber
                last = minOf(toNumber ?: (size - 1), size - 1)
            }
            if (first >= size || last < first) {
                return RangedFile(
                    416, "Range Not Satisfiable", base + ("Content-Range" to "bytes */$size"),
                    ByteArrayInputStream(ByteArray(0)),
                )
            }
            return RangedFile(
                206, "Partial Content", base + ("Content-Range" to "bytes $first-$last/$size"),
                BoundedFileStream(file, last + 1),
            )
        }
    }

    /** 只给文件的前 [length] 个字节 */
    private class BoundedFileStream(file: File, length: Long) : InputStream() {
        private val input = file.inputStream()
        private var remaining = length

        override fun available(): Int = minOf(remaining, Int.MAX_VALUE.toLong()).toInt()

        override fun read(): Int {
            if (remaining <= 0) return -1
            val b = input.read()
            if (b >= 0) remaining--
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (remaining <= 0) return -1
            val n = input.read(b, off, minOf(len.toLong(), remaining).toInt())
            if (n > 0) remaining -= n
            return n
        }

        override fun skip(n: Long): Long {
            if (n <= 0 || remaining <= 0) return 0
            val skipped = input.skip(minOf(n, remaining))
            remaining -= skipped
            return skipped
        }

        override fun close() = input.close()
    }
}
