package com.wallpaper.live3d.diag

import android.app.ActivityManager
import android.content.Context
import android.os.Build

/**
 * 打开 App 时判断上次是不是闪退了（Java 层崩溃的标记 + Android 11 起系统的进程退出记录）。
 * 不管结果如何，检查完都把"上次检查时间"更新成现在、删掉标记，同一次闪退只问一遍。
 */
object CrashPrompt {

    /** @return 要不要问用户生成诊断报告 */
    fun consume(context: Context): Boolean {
        return try {
            val marker = CrashHandler.markerFile(context)
            val prompt = CrashCheck.shouldPrompt(DiagPrefs.lastCrashCheck(context), marker.isFile, exitRecords(context, 10))
            DiagPrefs.setLastCrashCheck(context, System.currentTimeMillis())
            marker.delete()
            if (prompt) DiagLog.i("[Diag]", "上次是意外退出，询问要不要生成诊断报告")
            prompt
        } catch (e: Exception) {
            DiagLog.w("[Diag]", "检查上次是否闪退失败", e)
            false
        }
    }

    /** 系统记录的最近几次进程退出（Android 11 以前返回空） */
    fun exitRecords(context: Context, max: Int): List<ExitRecord> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
        val am = context.getSystemService(ActivityManager::class.java) ?: return emptyList()
        return am.getHistoricalProcessExitReasons(context.packageName, 0, max)
            .map { ExitRecord(it.timestamp, it.reason, it.description) }
    }
}
