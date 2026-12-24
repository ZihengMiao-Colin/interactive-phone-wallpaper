package com.wallpaper.live3d.diag

import android.app.ActivityManager
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.os.StatFs
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.Display
import androidx.webkit.WebViewCompat
import com.wallpaper.live3d.BuildConfig
import com.wallpaper.live3d.config.ConfigManager
import com.wallpaper.live3d.wallpaper.LiveWallpaperService
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * 收集诊断报告的各节（spec「报告」1~12）。在后台线程调；每一节由 ReportBuilder 单独兜住异常。
 */
object ReportCollector {

    private const val LOG_LINES = 1500
    private const val PROBLEM_LINES = 30
    private const val LOGCAT_LINES = 1000
    private const val EXIT_RECORDS = 10
    private const val ANR_TRACE_LINES = 200
    private const val COMMAND_TIMEOUT_MS = 3000L

    private fun time(ms: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(ms))
    private fun mb(bytes: Long) = String.format(Locale.US, "%.1f MB", bytes / 1048576.0)
    private fun kv(vararg pairs: Pair<String, Any?>) = pairs.joinToString("\n") { "${it.first}：${it.second ?: "读不到"}" }

    fun build(context: Context): String {
        DiagLog.i("[Diag]", "生成诊断报告")
        val props = getprop()
        val log = DiagLog.tail(LOG_LINES)
        val header = "Kirie 壁纸 · 诊断报告\n生成时间：${time(System.currentTimeMillis())}\n" +
            "报告里没有你的照片，只有按时间命名的文件名（如 wp_1764900000000.jpg）和手机型号。"
        return ReportBuilder(header).apply {
            section("基本信息") { basic(context, props) }
            section("WebView") { webView(context) }
            section("显卡") { gpu(context) }
            section("屏幕") { screen(context) }
            section("内存和存储") { memory(context) }
            section("壁纸状态") { wallpaperState(context) }
            section("配置") { ConfigManager(context).getAll().toString(2) }
            section("最近的退出记录") { exits(context) }
            section("最近的问题（最后 $PROBLEM_LINES 条警告和错误）") {
                ReportText.recentProblems(log, PROBLEM_LINES).joinToString("\n").ifEmpty { "没有" }
            }
            section("日志（最后 $LOG_LINES 行）") { log.joinToString("\n").ifEmpty { "还没有日志" } }
            section("系统日志（本次运行，最后 $LOGCAT_LINES 行）") {
                runCommand("logcat", "-d", "-v", "threadtime", "--pid=${Process.myPid()}", "-t", LOGCAT_LINES.toString())
            }
        }.build()
    }

    /** GitHub 反馈正文里的基本信息 */
    fun basicInfo(context: Context): List<Pair<String, String>> {
        val list = mutableListOf(
            "版本" to "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
            "手机" to "${Build.MANUFACTURER} ${Build.MODEL}",
            "Android" to "${Build.VERSION.RELEASE}（API ${Build.VERSION.SDK_INT}）",
        )
        runCatching { ReportText.romVersion(getprop()) }.getOrNull()?.let { list += "厂商系统" to it }
        runCatching { webView(context) }.getOrNull()?.let { list += "WebView" to it }
        runCatching {
            DiagPrefs.gpuRecords(context).firstOrNull()?.let { JSONObject(it.third).optString("renderer") }
        }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { list += "显卡" to it }
        return list
    }

    // ==================== 各节 ====================

    private fun basic(context: Context, props: Map<String, String>): String {
        val pkg = context.packageManager.getPackageInfo(context.packageName, 0)
        val uptime = SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()
        return kv(
            "App 版本" to "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})" + if (BuildConfig.DEBUG) " · 调试版" else " · 正式版",
            "安装时间" to time(pkg.firstInstallTime),
            "更新时间" to time(pkg.lastUpdateTime),
            "手机" to "${Build.MANUFACTURER} / ${Build.BRAND} / ${Build.MODEL}（${Build.DEVICE}）",
            "Android" to "${Build.VERSION.RELEASE}（API ${Build.VERSION.SDK_INT}）",
            "系统版本号" to Build.DISPLAY,
            "厂商系统" to (ReportText.romVersion(props) ?: "读不到"),
            "CPU 架构" to Build.SUPPORTED_ABIS.joinToString(", "),
            "语言" to Locale.getDefault().toLanguageTag(),
            "时区" to ReportText.utcOffset(TimeZone.getDefault().getOffset(System.currentTimeMillis())),
            "进程已运行" to "${uptime / 60000} 分 ${uptime / 1000 % 60} 秒",
        )
    }

    private fun webView(context: Context): String {
        val pkg = WebViewCompat.getCurrentWebViewPackage(context) ?: return "读不到（可能没有装或被停用）"
        return "${pkg.packageName} ${pkg.versionName}"
    }

    private fun gpu(context: Context): String {
        val records = DiagPrefs.gpuRecords(context)
        if (records.isEmpty()) return "还没有记录（页面还没成功画过画面）"
        return records.joinToString("\n") { (source, at, json) -> "$source（${time(at)} 记录）：$json" }
    }

    private fun screen(context: Context): String {
        val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val m = DisplayMetrics()
        @Suppress("DEPRECATION")
        display.getRealMetrics(m)
        return kv(
            "分辨率" to "${m.widthPixels} × ${m.heightPixels}",
            "密度" to "${m.densityDpi} dpi（${m.density}x）",
            "刷新率" to String.format(Locale.US, "%.0f Hz", display.refreshRate),
        )
    }

    private fun memory(context: Context): String {
        val am = context.getSystemService(ActivityManager::class.java)
        val info = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val files = context.filesDir
        return kv(
            "总内存" to mb(info.totalMem),
            "可用内存" to mb(info.availMem),
            "系统认为内存紧张" to if (info.lowMemory) "是" else "否",
            "壁纸图片" to mb(dirSize(File(files, "wallpapers"))),
            "深度图" to mb(dirSize(File(files, "depth_cache"))),
            "模型" to mb(dirSize(File(files, "models"))),
            "日志" to mb(dirSize(DiagLog.logDir(context))),
            "剩余空间" to mb(StatFs(files.path).availableBytes),
        )
    }

    private fun wallpaperState(context: Context): String {
        val config = ConfigManager(context)
        val image = config.getString(ConfigManager.KEY_CURRENT_IMAGE)
        val depth = config.getString(ConfigManager.KEY_DEPTH_FILE)
        val active = WallpaperManager.getInstance(context).wallpaperInfo?.component ==
            ComponentName(context, LiveWallpaperService::class.java)
        val power = context.getSystemService(PowerManager::class.java)
        return kv(
            "本应用是当前动态壁纸" to if (active) "是" else "否",
            "电池优化已关闭" to if (power.isIgnoringBatteryOptimizations(context.packageName)) "是" else "否",
            "桌面应用" to launcher(context),
            "壁纸类型" to config.wallpaperJson().let { if (it.getString("type") == "video") "视频（${it.getString("effect")}）" else "图片" },
            "壁纸文件" to fileState(File(context.filesDir, "wallpapers"), image),
            "深度图" to fileState(File(context.filesDir, "depth_cache"), depth),
            "模型文件" to fileState(File(context.filesDir, "models"), "depth_anything_v2_small.onnx"),
        )
    }

    private fun launcher(context: Context): String {
        val pm = context.packageManager
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val pkg = pm.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
            ?: return "读不到"
        val version = runCatching { pm.getPackageInfo(pkg, 0).versionName }.getOrNull()
        return if (version == null) pkg else "$pkg $version"
    }

    private fun fileState(dir: File, name: String): String {
        if (name.isEmpty()) return "没有"
        val f = File(dir, name)
        return if (f.isFile) "$name（${mb(f.length())}）" else "$name（文件不存在）"
    }

    private fun exits(context: Context): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return "Android 11 以前的系统没有这项记录"
        val am = context.getSystemService(ActivityManager::class.java)
        val list = am.getHistoricalProcessExitReasons(context.packageName, 0, EXIT_RECORDS)
        if (list.isEmpty()) return "没有"
        return list.joinToString("\n") { e ->
            val line = "${time(e.timestamp)}  ${CrashCheck.reasonName(e.reason)}  " +
                "${e.description.orEmpty()}  重要程度 ${e.importance}  内存 ${mb(e.pss * 1024)}"
            if (e.reason != CrashCheck.REASON_ANR) line
            else line + "\n" + runCatching {
                e.traceInputStream?.bufferedReader()?.useLines { it.take(ANR_TRACE_LINES).joinToString("\n") { l -> "    $l" } }
            }.getOrNull().orEmpty()
        }
    }

    // ==================== 工具 ====================

    private fun dirSize(dir: File): Long = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    private fun getprop(): Map<String, String> =
        runCatching { ReportText.parseGetprop(runCommand("getprop")) }.getOrDefault(emptyMap())

    /** 跑一个系统命令，超时就停掉，返回已经读到的输出 */
    private fun runCommand(vararg command: String): String {
        val process = ProcessBuilder(*command).redirectErrorStream(true).start()
        val out = StringBuilder()
        val reader = Thread {
            try {
                process.inputStream.bufferedReader().forEachLine { synchronized(out) { out.append(it).append('\n') } }
            } catch (_: Exception) {
            }
        }
        reader.start()
        reader.join(COMMAND_TIMEOUT_MS)
        val timedOut = reader.isAlive
        if (timedOut) {
            process.destroy()
            reader.join(500)
        }
        val text = synchronized(out) { out.toString() }
        return if (timedOut) "$text\n（${COMMAND_TIMEOUT_MS / 1000} 秒没读完，只有这些）" else text.ifEmpty { "（没有输出）" }
    }
}
