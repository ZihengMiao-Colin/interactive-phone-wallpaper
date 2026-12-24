package com.wallpaper.live3d.ui

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.InputStream

/**
 * WebView 收到响应后会自己按请求的起点跳过前面的字节（Chromium 的 input_stream_reader.cc），
 * 所以这里照着它的读法来读，看拿到的字节对不对。
 */
class RangedFileTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var file: File
    private val content = ByteArray(100) { it.toByte() }

    @Before
    fun setUp() {
        file = tmp.newFile("vid_1.mp4").apply { writeBytes(content) }
    }

    /** 照 Chromium InputStreamReader：available() 当文件大小 → 算出范围 → 循环 skip 到起点 → 读到流结束 */
    private fun chromiumRead(stream: InputStream, range: String?): ByteArray = stream.use { s ->
        val size = s.available()
        val m = range?.let { Regex("""bytes=(\d*)-(\d*)""").matchEntire(it) }
        if (m != null) {
            val (from, to) = m.destructured
            val first = if (from.isEmpty()) maxOf(0, size - to.toInt()) else from.toInt()
            check(first < size) { "ERR_REQUEST_RANGE_NOT_SATISFIABLE" }
            var left = first.toLong()
            while (left > 0) {
                val skipped = s.skip(left)
                check(skipped > 0)
                left -= skipped
            }
        }
        s.readBytes()
    }

    private fun assertRange(range: String, first: Int, last: Int) {
        val r = RangedFile.open(file, range)
        assertEquals(206, r.status)
        assertEquals("bytes $first-$last/100", r.headers["Content-Range"])
        assertArrayEquals(content.copyOfRange(first, last + 1), chromiumRead(r.stream, range))
    }

    @Test
    fun noRange_wholeFile() {
        val r = RangedFile.open(file, null)
        assertEquals(200, r.status)
        assertEquals("bytes", r.headers["Accept-Ranges"])
        assertEquals(null, r.headers["Content-Range"])
        assertArrayEquals(content, chromiumRead(r.stream, null))
    }

    @Test
    fun openEnded_fromStart() = assertRange("bytes=0-", 0, 99)

    @Test
    fun openEnded_fromMiddle() = assertRange("bytes=40-", 40, 99)

    @Test
    fun bounded_stopsAtEnd() = assertRange("bytes=10-19", 10, 19)

    @Test
    fun bounded_endPastFile() = assertRange("bytes=90-500", 90, 99)

    @Test
    fun suffix() = assertRange("bytes=-5", 95, 99)

    @Test
    fun suffix_longerThanFile() = assertRange("bytes=-500", 0, 99)

    @Test
    fun notSatisfiable() {
        for (range in listOf("bytes=100-", "bytes=20-10", "bytes=-0")) {
            val r = RangedFile.open(file, range)
            assertEquals(range, 416, r.status)
            assertEquals("bytes */100", r.headers["Content-Range"])
            assertEquals(0, r.stream.use { it.readBytes() }.size)
        }
    }

    @Test
    fun unknownRange_wholeFile() {
        for (range in listOf("items=1-2", "bytes=0-1,5-6", "bytes=-", "bytes=a-b", "bytes=99999999999999999999-")) {
            val r = RangedFile.open(file, range)
            assertEquals(range, 200, r.status)
            assertEquals(100, r.stream.use { it.readBytes() }.size)
        }
    }

    @Test
    fun stream_singleByteReadAlsoStopsAtEnd() {
        RangedFile.open(file, "bytes=0-1").stream.use { s ->
            assertEquals(2, s.available())
            assertEquals(0, s.read())
            assertEquals(1, s.read())
            assertEquals(-1, s.read())
            assertEquals(0, s.available())
        }
    }
}
