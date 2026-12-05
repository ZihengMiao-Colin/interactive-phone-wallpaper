package com.wallpaper.live3d.diag

/** 系统记录的一次进程退出（ApplicationExitInfo 里用得到的几样） */
data class ExitRecord(val timestamp: Long, val reason: Int, val description: String?)

/**
 * 闪退后要不要问用户生成诊断报告（纯函数，单元测试直接测）。
 * 原因编号和 android.app.ApplicationExitInfo.REASON_* 一致，这里自己定义，JVM 测试里没有那个类。
 */
object CrashCheck {
    const val REASON_CRASH = 4
    const val REASON_CRASH_NATIVE = 5
    const val REASON_ANR = 6

    /** 这些算"闪退"，要问；低内存被回收、用户自己停止、正常退出都不问 */
    val PROMPT_REASONS = setOf(REASON_CRASH, REASON_CRASH_NATIVE, REASON_ANR)

    /**
     * @param lastCheck 上次检查的时间；null 表示第一次装上带这个功能的版本（以前的闪退不问）
     * @param hasMarker Java 层崩溃处理留下的标记（只可能是这个版本留下的，所以第一次也问）
     * @param exits 系统的进程退出记录（Android 11 起才有，以前是空的）
     */
    fun shouldPrompt(lastCheck: Long?, hasMarker: Boolean, exits: List<ExitRecord>): Boolean =
        hasMarker || (lastCheck != null && exits.any { it.timestamp > lastCheck && it.reason in PROMPT_REASONS })

    fun reasonName(reason: Int): String = when (reason) {
        0 -> "未知"
        1 -> "自己退出"
        2 -> "被信号终止"
        3 -> "低内存被回收"
        REASON_CRASH -> "崩溃"
        REASON_CRASH_NATIVE -> "底层崩溃"
        REASON_ANR -> "应用无响应"
        7 -> "初始化失败"
        8 -> "权限变化"
        9 -> "占用资源过多被停止"
        10 -> "用户要求停止"
        11 -> "用户停止"
        12 -> "依赖的进程退出"
        13 -> "系统其他原因"
        14 -> "冻结后被回收"
        15 -> "应用状态变化"
        16 -> "应用更新"
        else -> "原因 $reason"
    }
}
