package com.wallpaper.live3d.diag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ReportTextTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun section_throwing_writesFailureAndContinues() {
        val report = ReportBuilder().apply {
            section("一") { "第一节" }
            section("二") { throw IllegalStateException("boom") }
            section("三") { "第三节" }
        }.build()
        assertTrue(report, report.contains("第一节"))
        assertTrue(report, report.contains("读取失败：IllegalStateException: boom"))
        assertTrue(report, report.contains("== 三 =="))
        assertTrue(report, report.contains("第三节"))
    }

    @Test
    fun build_usesCrlf() {
        val report = ReportBuilder().apply {
            section("一") { "a\nb" }
            section("二") { "c" }
        }.build()
        assertTrue(report.contains("\r\n"))
        assertFalse("有不带 \\r 的换行", Regex("(?<!\r)\n").containsMatchIn(report))
    }

    @Test
    fun recentProblems_onlyHeadLinesOfWarnAndError() {
        val lines = listOf(
            "2026-12-04 21:16:05.123 100 D/[A]: 普通",
            "2026-12-04 21:16:05.124 100 W/[A]: 警告一",
            "2026-12-04 21:16:05.125 100 E/[A]: 错误一",
            "java.lang.IllegalStateException: boom",
            "\tat com.example.Foo.bar(Foo.kt:1)",
            "2026-12-04 21:16:05.126 100 I/[A]: 信息",
            "2026-12-04 21:16:05.127 100 E/[MainUI]: Uncaught TypeError (app.js:3)",
        )
        assertEquals(
            listOf("2026-12-04 21:16:05.124 100 W/[A]: 警告一", "2026-12-04 21:16:05.125 100 E/[A]: 错误一",
                "2026-12-04 21:16:05.127 100 E/[MainUI]: Uncaught TypeError (app.js:3)"),
            ReportText.recentProblems(lines),
        )
        assertEquals(1, ReportText.recentProblems(lines, max = 1).size)
        assertTrue(ReportText.recentProblems(lines, max = 1).single().contains("Uncaught TypeError"))
    }

    @Test
    fun collect_withEmptyState() {
        assertEquals(emptyList<String>(), ReportText.recentProblems(emptyList()))
        val report = ReportBuilder().apply { section("空的") { "" } }.build()
        assertTrue(report.contains("== 空的 =="))
    }

    @Test
    fun romVersion_vivoAndMiuiAndNone() {
        assertEquals("OriginOS / Funtouch OS 5.0", ReportText.romVersion(mapOf("ro.vivo.os.version" to "5.0")))
        assertEquals("MIUI V140", ReportText.romVersion(mapOf("ro.miui.ui.version.name" to "V140")))
        assertNull(ReportText.romVersion(emptyMap()))
        // 值是空串的键跳过，往后找
        assertEquals("HyperOS OS2.0", ReportText.romVersion(mapOf("ro.vivo.os.version" to "", "ro.mi.os.version.name" to "OS2.0")))
    }

    @Test
    fun parseGetprop_basic() {
        assertEquals(mapOf("ro.a" to "1", "ro.b" to ""), ReportText.parseGetprop("[ro.a]: [1]\n[ro.b]: []\n乱七八糟的行"))
    }

    @Test
    fun githubUrl_encodedAndWithinLimit() {
        val info = listOf("版本" to "1.2.1", "型号" to "vivo V2134A")
        val url = ReportText.githubIssueUrl(info, listOf("E/[A]: 出错"), "附件在下载文件夹里")
        assertTrue(url, url.startsWith("https://github.com/ZihengMiao-Colin/interactive-phone-wallpaper/issues/new?title=&body="))
        assertTrue(url, url.contains("%E5"))
        assertFalse(url, url.contains(' '))

        val many = (1..50).map { "E/[MainUI]: " + "很长的错误".repeat(40) + it }
        val long = ReportText.githubIssueUrl(info, many, "附件在下载文件夹里")
        assertTrue("长度 ${long.length}", long.length <= 6000)
        assertTrue(java.net.URLDecoder.decode(long, "UTF-8").contains("vivo V2134A"))
    }

    @Test
    fun utcOffset_noCityName() {
        // 报告里只写和 UTC 差几小时，不写 America/Toronto 这种能看出城市的时区名
        assertEquals("UTC-05:00", ReportText.utcOffset(-5 * 3_600_000))
        assertEquals("UTC+08:00", ReportText.utcOffset(8 * 3_600_000))
        assertEquals("UTC+05:30", ReportText.utcOffset(5 * 3_600_000 + 30 * 60_000))
        assertEquals("UTC+00:00", ReportText.utcOffset(0))
    }

    @Test
    fun pruneReports_keepsNewest3() {
        val dir = tmp.newFolder("reports")
        for (i in 1..5) File(dir, "r$i.txt").apply { writeText("x"); setLastModified(1_000_000L * i) }
        ReportText.pruneReports(dir)
        assertEquals(setOf("r3.txt", "r4.txt", "r5.txt"), dir.list()!!.toSet())
    }
}
