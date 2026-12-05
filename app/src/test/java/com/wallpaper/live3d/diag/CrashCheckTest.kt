package com.wallpaper.live3d.diag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashCheckTest {

    private val now = 1_764_900_000_000L
    private fun exit(minutesAgo: Long, reason: Int) = ExitRecord(now - minutesAgo * 60_000, reason, null)

    @Test
    fun firstRun_noMarker_oldCrashes_noPrompt() {
        // 第一次装上带这个功能的版本：以前版本的闪退不问
        assertFalse(CrashCheck.shouldPrompt(null, false, listOf(exit(5, CrashCheck.REASON_CRASH))))
    }

    @Test
    fun firstRun_withMarker_prompts() {
        // 标记只可能是这个版本留下的
        assertTrue(CrashCheck.shouldPrompt(null, true, emptyList()))
    }

    @Test
    fun crashAfterLastCheck_prompts() {
        val last = now - 60 * 60_000
        assertTrue(CrashCheck.shouldPrompt(last, false, listOf(exit(5, CrashCheck.REASON_CRASH_NATIVE))))
        assertTrue(CrashCheck.shouldPrompt(last, false, listOf(exit(5, CrashCheck.REASON_ANR))))
        assertTrue(CrashCheck.shouldPrompt(last, false, listOf(exit(5, CrashCheck.REASON_CRASH))))
    }

    @Test
    fun crashBeforeLastCheck_noPrompt() {
        val last = now - 10 * 60_000
        assertFalse(CrashCheck.shouldPrompt(last, false, listOf(exit(30, CrashCheck.REASON_CRASH))))
    }

    @Test
    fun lowMemoryOrUserStop_noPrompt() {
        val last = now - 60 * 60_000
        for (reason in listOf(1, 3, 10, 11)) {
            assertFalse("原因 $reason", CrashCheck.shouldPrompt(last, false, listOf(exit(5, reason))))
        }
    }

    @Test
    fun multipleCrashes_promptOnce() {
        val last = now - 60 * 60_000
        val exits = listOf(exit(20, CrashCheck.REASON_CRASH), exit(10, CrashCheck.REASON_CRASH))
        assertTrue(CrashCheck.shouldPrompt(last, false, exits))
        // 问过之后上次检查时间更新成现在，同样的记录不再问
        assertFalse(CrashCheck.shouldPrompt(now, false, exits))
    }

    @Test
    fun reasonName_knownAndUnknown() {
        assertEquals("应用无响应", CrashCheck.reasonName(6))
        assertEquals("崩溃", CrashCheck.reasonName(4))
        assertEquals("原因 99", CrashCheck.reasonName(99))
    }
}
