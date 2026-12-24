package com.wallpaper.live3d.ui

import com.wallpaper.live3d.diag.DiagLog
import com.wallpaper.live3d.diag.DiagPrefs
import com.wallpaper.live3d.diag.DiagnosticsActivity
import android.net.Uri
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebView
import com.wallpaper.live3d.BuildConfig
import com.wallpaper.live3d.MainActivity
import com.wallpaper.live3d.config.ConfigManager
import com.wallpaper.live3d.depth.DepthEstimator
import com.wallpaper.live3d.util.FileUtils
import com.wallpaper.live3d.util.VideoImport
import com.wallpaper.live3d.util.WallpaperFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * ============================================================================
 * AppBridge — 主界面 WebView 的 @JavascriptInterface 桥接
 * ============================================================================
 *
 * 暴露为 "AppBridge" 给 assets/app/bridge.js 调用。
 *
 * 选择和应用分开：
 *   - 选图、导入视频、裁剪、生成深度图都只产生新文件（文件名带时间戳），不写配置；
 *   - 只有 applyWallpaper / applyVideoWallpaper 写配置，壁纸服务监听到后马上换。
 *
 * Kotlin → JS 回调（调用前都判断函数是否存在）：
 *   window.onImageSelected(pickedName | null, error)
 *   window.onVideoImport(percent)                     ← 正在复制视频
 *   window.onVideoSelected(fileName | null, error | null)
 *   window.onDepthProgress(percent, text)
 *   window.onAIDepthReady(fileName | null, error | null)
 *   window.onSensorTilt(x, y) / window.onAppResume()   ← 由 MainActivity 推送
 */
class AppBridge(
    private val activity: MainActivity,
    private val webView: WebView
) {
    private val configManager = ConfigManager(activity)
    private val depthEstimator = DepthEstimator(activity)
    private val scope = CoroutineScope(Dispatchers.Main)

    private val wallpapersDir get() = File(activity.filesDir, "wallpapers")
    private val depthDir get() = File(activity.filesDir, "depth_cache")

    /** JS 传来的文件名只允许是单纯的文件名，不能带路径跳出目录 */
    private fun safeName(name: String): String? =
        name.takeIf { it.isNotEmpty() && !it.contains('/') && !it.contains('\\') && !it.startsWith(".") }

    private fun callJs(script: String) {
        activity.runOnUiThread { webView.evaluateJavascript(script, null) }
    }

    // ==================== 配置 ====================

    /** 参数 + currentImage + depthFile */
    @JavascriptInterface
    fun getConfig(): String {
        return configManager.getAll().toString()
    }

    /** 保存参数（只认参数键，currentImage / depthFile 要走 applyWallpaper） */
    @JavascriptInterface
    fun saveConfig(json: String) {
        try {
            configManager.applyParams(JSONObject(json))
        } catch (e: Exception) {
            DiagLog.e("[AppBridge]", "saveConfig error", e)
        }
    }

    /**
     * 换界面主题（dark | light | system，其他值当 dark）：存配置，原生层换系统栏和底色。
     * 返回系统当前是不是深色：页面选"跟随系统"时用它算，不用等 onSystemThemeChange。
     */
    @JavascriptInterface
    fun setTheme(value: String): Boolean {
        configManager.setTheme(value)
        activity.runOnUiThread { activity.applyTheme(syncNightMode = true) }
        return activity.isSystemDark()
    }

    // ==================== 选图与裁剪 ====================

    /** 打开系统的选择框（图片或视频），结果 → onMediaSelected → window.onImageSelected / onVideoSelected */
    @JavascriptInterface
    fun openMediaPicker() {
        activity.runOnUiThread { activity.openMediaPicker() }
    }

    fun onMediaSelected(uri: Uri) {
        val mime = activity.contentResolver.getType(uri)
        val fileName = FileUtils.getFileName(activity, uri)
        if (VideoImport.isVideo(mime, fileName)) importVideo(uri, VideoImport.extensionFor(mime, fileName))
        else onImageSelected(uri)
    }

    /** 用户选了视频：在后台复制成 vid_<时间戳>.<扩展名>，能不能播由页面去试 */
    private fun importVideo(uri: Uri, ext: String) {
        val target = File(wallpapersDir, WallpaperFiles.newName("vid", ext))
        callJs("window.onVideoImport && window.onVideoImport(0)")
        scope.launch {
            val error = withContext(Dispatchers.IO) {
                try {
                    wallpapersDir.mkdirs()
                    val size = FileUtils.getFileSize(activity, uri)
                    VideoImport.checkSize(size, wallpapersDir.usableSpace)?.let { throw VideoImport.ImportException(it) }
                    val input = activity.contentResolver.openInputStream(uri) ?: throw IllegalStateException("openInputStream = null")
                    input.use { from ->
                        target.outputStream().use { to ->
                            VideoImport.copy(from, to, size, { wallpapersDir.usableSpace }) { percent ->
                                callJs("window.onVideoImport && window.onVideoImport($percent)")
                            }
                        }
                    }
                    DiagLog.d("[AppBridge]", "视频已导入: ${target.name} (${target.length()} 字节)")
                    null
                } catch (e: Exception) {
                    DiagLog.e("[AppBridge]", "导入视频失败", e)
                    target.delete()
                    if (e is VideoImport.ImportException) e.message else "视频导入失败，换一个试试"
                }
            }
            val name = if (error == null) JSONObject.quote(target.name) else "null"
            callJs("window.onVideoSelected && window.onVideoSelected($name, ${error?.let { JSONObject.quote(it) } ?: "null"})")
        }
    }

    /** 用户选了图片：复制成 pick_<时间戳>.<扩展名>，交给 JS 裁剪 */
    private fun onImageSelected(uri: Uri) {
        val ext = FileUtils.getFileName(activity, uri)
            .substringAfterLast('.', "jpg").lowercase()
            .takeIf { it.isNotEmpty() && it.length <= 5 && it.all(Char::isLetterOrDigit) } ?: "jpg"
        val name = WallpaperFiles.newName("pick", ext)
        try {
            wallpapersDir.mkdirs()
            activity.contentResolver.openInputStream(uri)?.use { input ->
                File(wallpapersDir, name).outputStream().use { input.copyTo(it) }
            } ?: throw IllegalStateException("无法打开图片")
            webView.evaluateJavascript("window.onImageSelected && window.onImageSelected(${JSONObject.quote(name)})", null)
        } catch (e: Exception) {
            DiagLog.e("[AppBridge]", "Failed to copy image", e)
            File(wallpapersDir, name).delete()
            webView.evaluateJavascript(
                "window.onImageSelected && window.onImageSelected(null, ${JSONObject.quote(e.message ?: "图片保存失败")})", null
            )
        }
    }

    /**
     * 保存裁剪结果（JPEG Data URL）为 wp_<时间戳>.jpg，删掉 pick 文件。不写配置。
     * @return 新文件名，失败返回空字符串
     */
    @JavascriptInterface
    fun saveCroppedImage(pickedName: String, croppedDataUrl: String): String {
        return try {
            val base64 = croppedDataUrl.substringAfter("base64,", croppedDataUrl)
            val bytes = Base64.decode(base64, Base64.DEFAULT)
            val name = WallpaperFiles.newName("wp", "jpg")
            wallpapersDir.mkdirs()
            File(wallpapersDir, name).writeBytes(bytes)
            discardPickedImage(pickedName)
            DiagLog.d("[AppBridge]", "Cropped image saved: $name (${bytes.size} bytes)")
            name
        } catch (e: Throwable) {
            // 大图的 base64 很大，OutOfMemoryError 也要接住，界面提示保存失败而不是崩溃
            DiagLog.e("[AppBridge]", "saveCroppedImage error", e)
            ""
        }
    }

    /** 用完或取消时删掉中间文件：选图时复制的 pick_、放不了或取消裁剪的 vid_、生成深度图用的 frame_ */
    @JavascriptInterface
    fun discardPickedImage(pickedName: String) {
        val name = safeName(pickedName) ?: return
        if (name == configManager.getString(ConfigManager.KEY_CURRENT_IMAGE)) return
        if (DISCARDABLE.any { name.startsWith(it) }) File(wallpapersDir, name).delete()
    }

    /**
     * 保存从视频里取的一帧（已经按裁剪区域裁好的 JPEG Data URL），给生成深度图用。
     * @return 文件名 frame_<时间戳>.jpg，失败返回空字符串
     */
    @JavascriptInterface
    fun saveVideoFrame(dataUrl: String): String = try {
        val name = WallpaperFiles.newName("frame", "jpg")
        wallpapersDir.mkdirs()
        File(wallpapersDir, name).writeBytes(Base64.decode(dataUrl.substringAfter("base64,"), Base64.DEFAULT))
        name
    } catch (e: Throwable) {
        DiagLog.e("[AppBridge]", "saveVideoFrame error", e)
        ""
    }

    /** 导入新的图片或视频后调用：只留桌面正在用的和界面里选中的，其余删掉 */
    @JavascriptInterface
    fun cleanUnused(selectedFile: String, selectedDepth: String) {
        WallpaperFiles.cleanUnreferenced(
            wallpapersDir, depthDir,
            setOf(configManager.getString(ConfigManager.KEY_CURRENT_IMAGE), selectedFile),
            setOf(configManager.getString(ConfigManager.KEY_DEPTH_FILE), selectedDepth),
        )
    }

    // ==================== 深度图 ====================

    /**
     * 使用 Depth Anything V2 AI 模型生成深度图（不写配置）。
     * 进度通过 window.onDepthProgress(percent, text) 通知，
     * 完成后通过 window.onAIDepthReady(fileName, error) 通知。
     */
    @JavascriptInterface
    fun generateAIDepthMap(imageName: String, blurRadius: Int) {
        DiagLog.d("[AppBridge]", "generateAIDepthMap: $imageName (blur $blurRadius)")
        scope.launch {
            try {
                val name = safeName(imageName)
                val imageFile = name?.let { File(wallpapersDir, it) }
                if (imageFile == null || !imageFile.exists()) {
                    fireAIDepthReady(null, "图片文件不存在")
                    return@launch
                }
                val depthFileName = depthEstimator.estimateDepth(imageFile, depthDir, blurRadius) { percent, text ->
                    callJs("window.onDepthProgress && window.onDepthProgress($percent, ${JSONObject.quote(text)})")
                }
                if (depthFileName != null) {
                    fireAIDepthReady(depthFileName, null)
                } else {
                    fireAIDepthReady(null, depthEstimator.lastError ?: "ONNX 推理失败 (无详细错误)")
                }
            } catch (e: Exception) {
                DiagLog.e("[AppBridge]", "generateAIDepthMap 异常", e)
                fireAIDepthReady(null, e.message ?: "未知异常")
            }
        }
    }

    /** 用 JSONObject.quote() 转义，错误消息里的特殊字符不会破坏 JS 语法 */
    private fun fireAIDepthReady(fileName: String?, error: String?) {
        val f = fileName?.let { JSONObject.quote(it) } ?: "null"
        val e = error?.let { JSONObject.quote(it) } ?: "null"
        callJs("window.onAIDepthReady && window.onAIDepthReady($f, $e)")
    }

    // ==================== 应用壁纸 ====================

    /**
     * 写配置（壁纸服务监听到后马上换）。
     * @return 本应用已是当前动态壁纸返回 true；否则打开本应用的动态壁纸预览页并返回 false
     */
    @JavascriptInterface
    fun applyWallpaper(imageName: String, depthFile: String): Boolean {
        val image = safeName(imageName) ?: return false
        configManager.setWallpaper(image, safeName(depthFile) ?: "")
        return openPickerIfInactive()
    }

    /**
     * 应用视频壁纸，返回值同 [applyWallpaper]。
     * @param effect none | depth | pan
     * @param cropJson 裁剪区域 {"x","y","w","h"}，空字符串表示不裁
     */
    @JavascriptInterface
    fun applyVideoWallpaper(videoName: String, depthFile: String, effect: String, cropJson: String): Boolean {
        val video = safeName(videoName) ?: return false
        configManager.setVideoWallpaper(video, safeName(depthFile) ?: "", effect, cropJson)
        return openPickerIfInactive()
    }

    private fun openPickerIfInactive(): Boolean {
        if (activity.isOurWallpaperActive()) return true
        activity.runOnUiThread { activity.openLiveWallpaperPicker() }
        return false
    }

    /** 跳到本应用的动态壁纸预览页（设置页"设为壁纸 / 重新设置"） */
    @JavascriptInterface
    fun openLiveWallpaperPicker() {
        activity.runOnUiThread { activity.openLiveWallpaperPicker() }
    }

    // ==================== 恢复原来的壁纸 ====================

    /** 打开系统壁纸设置（小米是"系统个性化"页），让用户自己换回原来的壁纸。打不开返回 false */
    @JavascriptInterface
    fun openSystemWallpaperSettings(): Boolean {
        var opened = false
        val latch = java.util.concurrent.CountDownLatch(1)
        activity.runOnUiThread {
            opened = activity.openSystemWallpaperSettings()
            latch.countDown()
        }
        latch.await(3, java.util.concurrent.TimeUnit.SECONDS)
        return opened
    }

    /** {"wallpaperActive": Boolean, "batteryOptimizationIgnored": Boolean} */
    @JavascriptInterface
    fun getStatus(): String = JSONObject().apply {
        put("wallpaperActive", activity.isOurWallpaperActive())
        put("batteryOptimizationIgnored", activity.isIgnoringBatteryOptimizations())
    }.toString()

    // ==================== 系统适配 ====================

    @JavascriptInterface
    fun requestBatteryOptimizationBypass() {
        activity.runOnUiThread {
            activity.requestBatteryOptimizationBypass()
        }
    }

    @JavascriptInterface
    fun requestOverlayPermission() {
        activity.runOnUiThread {
            activity.requestOverlayPermission()
        }
    }

    /**
     * 返回平台信息 JSON。
     * JS 端用于小米提示、预览比例、"关于"等。
     */
    @JavascriptInterface
    fun getPlatformInfo(): String {
        // 获取设备真实屏幕分辨率（px）
        val displayMetrics = android.util.DisplayMetrics()
        @Suppress("DEPRECATION")
        activity.windowManager?.defaultDisplay?.getRealMetrics(displayMetrics)
            ?: activity.windowManager?.defaultDisplay?.getMetrics(displayMetrics)

        val info = JSONObject().apply {
            put("apiLevel", android.os.Build.VERSION.SDK_INT)
            put("androidVersion", android.os.Build.VERSION.RELEASE)
            put("manufacturer", android.os.Build.MANUFACTURER)
            put("model", android.os.Build.MODEL)
            put("versionName", BuildConfig.VERSION_NAME)
            put("screenWidth", displayMetrics.widthPixels)
            put("screenHeight", displayMetrics.heightPixels)
            put("hasOverlayPermission",
                android.provider.Settings.canDrawOverlays(activity))
            put("isXiaomi",
                android.os.Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true))
            put("systemDark", activity.isSystemDark())
        }
        return info.toString()
    }

    // ==================== 工具 ====================

    @JavascriptInterface
    fun log(message: String) {
        DiagLog.d("[MainUI]", message)
    }

    /** 渲染引擎报上来的显卡信息（JSON），存着给诊断报告用 */
    @JavascriptInterface
    fun reportGpu(json: String) {
        DiagPrefs.saveGpu(activity, "主界面", json)
    }

    // ==================== 问题反馈 ====================

    /** 设置页"生成诊断报告"：打开原生的小界面，好了弹分享面板 */
    @JavascriptInterface
    fun generateDiagnosticReport() {
        activity.runOnUiThread {
            activity.startActivity(DiagnosticsActivity.intent(activity, DiagnosticsActivity.MODE_SHARE))
        }
    }

    /** 设置页"到 GitHub 反馈"：生成报告、另存到下载，再打开 GitHub 新建 issue 页面 */
    @JavascriptInterface
    fun openGithubFeedback() {
        activity.runOnUiThread {
            activity.startActivity(DiagnosticsActivity.intent(activity, DiagnosticsActivity.MODE_GITHUB))
        }
    }

    private companion object {
        val DISCARDABLE = listOf("pick_", "vid_", "frame_")
    }
}
