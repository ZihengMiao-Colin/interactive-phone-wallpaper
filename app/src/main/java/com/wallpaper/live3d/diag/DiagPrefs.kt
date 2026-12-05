package com.wallpaper.live3d.diag

import android.content.Context

/** 诊断用的少量状态（prefs 文件 diagnostics），和壁纸配置分开放 */
object DiagPrefs {
    private const val NAME = "diagnostics"
    private const val KEY_LAST_CRASH_CHECK = "lastCrashCheck"

    private fun prefs(context: Context) = context.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    /** 上次检查闪退的时间；没有表示第一次装上带这个功能的版本 */
    fun lastCrashCheck(context: Context): Long? =
        prefs(context).let { if (it.contains(KEY_LAST_CRASH_CHECK)) it.getLong(KEY_LAST_CRASH_CHECK, 0) else null }

    fun setLastCrashCheck(context: Context, time: Long) {
        prefs(context).edit().putLong(KEY_LAST_CRASH_CHECK, time).apply()
    }

    private const val GPU_PREFIX = "gpu:"
    private const val GPU_TIME_PREFIX = "gpuTime:"

    /**
     * 页面初始化渲染引擎时报上来的显卡信息（每个来源只留最新一条）。
     * 存下来是为了界面坏了以后生成的报告里也有上次的值。
     * @param source 主界面 / 桌面壁纸
     */
    fun saveGpu(context: Context, source: String, json: String) {
        prefs(context).edit()
            .putString(GPU_PREFIX + source, json.take(2000))
            .putLong(GPU_TIME_PREFIX + source, System.currentTimeMillis())
            .apply()
    }

    /** (来源, 记录时间, JSON) */
    fun gpuRecords(context: Context): List<Triple<String, Long, String>> {
        val p = prefs(context)
        return p.all.keys.filter { it.startsWith(GPU_PREFIX) }.sorted().map { key ->
            val source = key.removePrefix(GPU_PREFIX)
            Triple(source, p.getLong(GPU_TIME_PREFIX + source, 0), p.getString(key, "").orEmpty())
        }
    }
}
