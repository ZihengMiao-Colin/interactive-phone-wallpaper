package com.wallpaper.live3d.diag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LogFileTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val t0 = 1_764_900_000_000L

    @Test
    fun formatLine_basic() {
        val line = LogLine.format(t0, 123, 'E', "[AppBridge]", "坏了")
        assertTrue(line, Regex("""^\d{4}-\d\d-\d\d \d\d:\d\d:\d\d\.\d{3} 123 E/\[AppBridge\]: 坏了\n$""").matches(line))
    }

    @Test
    fun formatLine_withThrowable() {
        val line = LogLine.format(t0, 1, 'E', "[X]", "出错", IllegalStateException("boom"))
        assertTrue(line, line.contains("IllegalStateException: boom"))
        assertTrue(line, line.contains("\tat "))
        assertTrue(line.endsWith("\n"))
    }

    @Test
    fun formatLine_truncatesLongMessage() {
        val line = LogLine.format(t0, 1, 'D', "[X]", "x".repeat(10_000))
        assertTrue("长度 ${line.length}", line.length < 4100)
        assertTrue(line.contains("（截断）"))
    }

    @Test
    fun append_thenTail() {
        val log = RotatingLogFile(tmp.root)
        for (i in 1..5) log.append("line $i\n")
        assertEquals(listOf("line 3", "line 4", "line 5"), log.tail(3))
    }

    @Test
    fun rotate_whenOverLimit() {
        val log = RotatingLogFile(tmp.root, maxBytes = 200)
        for (i in 1..20) log.append("line number $i\n")
        assertTrue(File(tmp.root, "app.old.log").isFile)
        assertTrue(File(tmp.root, "app.log").length() <= 200)
    }

    @Test
    fun tail_spansOldFile() {
        val log = RotatingLogFile(tmp.root, maxBytes = 200)
        for (i in 1..20) log.append("line number $i\n")
        val all = log.tail(1000)
        assertEquals("line number 20", all.last())
        // 先旧文件后当前文件，编号严格递增
        val numbers = all.map { it.substringAfterLast(' ').toInt() }
        assertEquals(numbers.sorted(), numbers)
        assertTrue("应该跨到旧文件：$numbers", numbers.size > File(tmp.root, "app.log").readLines().size)
    }

    @Test
    fun append_toUnwritableDir_doesNotThrow() {
        val notADir = tmp.newFile("plain-file")
        val log = RotatingLogFile(notADir)
        log.append("x\n")
        assertEquals(emptyList<String>(), log.tail(10))
    }
}
