package com.wallpaper.live3d.util

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class VideoImportTest {

    private val mb = 1024L * 1024
    private val gb = 1024L * mb

    @Test
    fun isVideo_trustsMimeFirst() {
        assertTrue(VideoImport.isVideo("video/mp4", "a.jpg"))
        assertFalse(VideoImport.isVideo("image/jpeg", "a.mp4"))
    }

    @Test
    fun isVideo_unknownMimeUsesExtension() {
        for (mime in listOf(null, "", "application/octet-stream", "*/*")) {
            assertTrue("$mime", VideoImport.isVideo(mime, "旅行.MP4"))
            assertTrue("$mime", VideoImport.isVideo(mime, "a.b.webm"))
            assertFalse("$mime", VideoImport.isVideo(mime, "a.jpg"))
            assertFalse("$mime", VideoImport.isVideo(mime, "没有扩展名"))
        }
    }

    @Test
    fun extension_keepsKnown_restIsMp4() {
        assertEquals("webm", VideoImport.extensionFor("video/webm", "a.WEBM"))
        assertEquals("mov", VideoImport.extensionFor("video/quicktime", "IMG_1.MOV"))
        // 系统给的名字可能被补成 .jpg，按 mime 来
        assertEquals("webm", VideoImport.extensionFor("video/webm", "12345.jpg"))
        assertEquals("mp4", VideoImport.extensionFor("video/x-whatever", "a.xyz"))
        assertEquals("mp4", VideoImport.extensionFor(null, "../../a.mp4/../x"))
    }

    @Test
    fun checkSize_limits() {
        assertNull(VideoImport.checkSize(300 * mb, 10 * gb))
        assertNotNull(VideoImport.checkSize(2 * gb, 100 * gb))
        assertNull(VideoImport.checkSize(2 * gb - 1, 100 * gb))
        // 复制完至少留 200 MB
        assertNotNull(VideoImport.checkSize(300 * mb, 499 * mb))
        assertNull(VideoImport.checkSize(300 * mb, 500 * mb))
        // 有的应用不给大小：先复制，边复制边检查
        assertNull(VideoImport.checkSize(-1, 10 * gb))
        assertNotNull(VideoImport.checkSize(-1, 100 * mb))
    }

    @Test
    fun copy_reportsProgressOncePerPercent() {
        val data = ByteArray(1_000_000) { (it % 251).toByte() }
        val out = ByteArrayOutputStream()
        val seen = mutableListOf<Int>()
        VideoImport.copy(ByteArrayInputStream(data), out, data.size.toLong(), { Long.MAX_VALUE }) { seen += it }
        assertArrayEquals(data, out.toByteArray())
        assertEquals(seen.distinct().sorted(), seen)
        assertEquals(100, seen.last())
    }

    @Test
    fun copy_unknownSizeHasNoProgress() {
        val out = ByteArrayOutputStream()
        val seen = mutableListOf<Int>()
        VideoImport.copy(ByteArrayInputStream(ByteArray(500_000)), out, -1, { Long.MAX_VALUE }) { seen += it }
        assertEquals(500_000, out.size())
        assertEquals(emptyList<Int>(), seen)
    }

    @Test
    fun copy_stopsWhenStorageRunsOut() {
        val out = ByteArrayOutputStream()
        val error = runCatching {
            VideoImport.copy(ByteArrayInputStream(ByteArray(5_000_000)), out, -1, { 100 * mb }) {}
        }.exceptionOrNull()
        assertTrue("$error", error is VideoImport.ImportException)
        assertTrue(out.size() < 5_000_000)
    }
}
