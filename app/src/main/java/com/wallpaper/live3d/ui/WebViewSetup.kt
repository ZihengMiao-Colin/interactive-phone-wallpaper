package com.wallpaper.live3d.ui

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.view.View
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.RequiresApi
import androidx.webkit.WebViewAssetLoader
import com.wallpaper.live3d.diag.WebViewDiag
import java.io.File

/**
 * ============================================================================
 * WebViewSetup — WebView 统一配置 (WebViewAssetLoader + 硬件加速)
 * ============================================================================
 *
 * 核心职责:
 *   1. 配置 WebViewAssetLoader 将 https://appassets.androidplatform.net/ 域名
 *      映射到本地 assets/ 和 filesDir，实现图片零拷贝加载
 *   2. 启用硬件加速 (WebGL 必需)
 *   3. 统一 JavaScript / DOM Storage 设置
 *
 * JS 端使用示例:
 *   // 加载 assets/ 中的打包文件
 *   fetch("https://appassets.androidplatform.net/assets/wallpaper/wallpaper.html")
 *
 *   // 加载内部存储中的用户文件
 *   PIXI.Texture.from("https://appassets.androidplatform.net/local/wallpapers/current.jpg")
 *   PIXI.Texture.from("https://appassets.androidplatform.net/local/depth_cache/depth_abc.png")
 */
object WebViewSetup {

    private const val ASSET_DOMAIN = "appassets.androidplatform.net"

    /** 主界面页面在诊断日志里的 tag */
    private const val LOG_TAG = "[MainUI]"

    /**
     * 创建 WebViewAssetLoader。
     * 暴露给需要自定义 WebViewClient 的调用方 (如 WallpaperPresentation)。
     */
    fun createAssetLoader(context: Context): WebViewAssetLoader {
        return WebViewAssetLoader.Builder()
            .setDomain(ASSET_DOMAIN)
            // 打包资源: https://appassets.../assets/wallpaper/pixi.min.js
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
            // 本地文件: https://appassets.../local/wallpapers/current.jpg
            .addPathHandler("/local/", WebViewAssetLoader.InternalStoragePathHandler(
                context, context.filesDir
            ))
            .build()
    }

    /** 导入的视频都是 vid_ 开头（见 AppBridge.onMediaSelected） */
    private const val VIDEO_PATH_PREFIX = "/local/wallpapers/vid_"

    /**
     * 两个 WebView（主界面、桌面壁纸）的请求拦截都走这里：
     * 视频要支持分段读取（见 [RangedFile]），其余交给 WebViewAssetLoader。
     */
    fun intercept(context: Context, assetLoader: WebViewAssetLoader, request: WebResourceRequest): WebResourceResponse? {
        val url = request.url
        val path = url.path.orEmpty()
        if (url.host == ASSET_DOMAIN && path.startsWith(VIDEO_PATH_PREFIX)) {
            val name = path.substringAfterLast('/')
            val file = File(File(context.filesDir, "wallpapers"), name)
            if (path == "/local/wallpapers/$name" && file.isFile) {
                val range = request.requestHeaders?.entries?.firstOrNull { it.key.equals("Range", ignoreCase = true) }?.value
                val r = RangedFile.open(file, range)
                return WebResourceResponse(videoMime(name), null, r.status, r.reason, r.headers, r.stream)
            }
        }
        return assetLoader.shouldInterceptRequest(url)
    }

    /** 播放器按文件内容识别格式，这里只要给个 video/ 开头的类型 */
    private fun videoMime(name: String): String = when (name.substringAfterLast('.')) {
        "webm" -> "video/webm"
        "mkv" -> "video/x-matroska"
        "3gp" -> "video/3gpp"
        else -> "video/mp4"
    }

    fun apply(context: Context, webView: WebView) {
        val assetLoader = createAssetLoader(context)

        webView.apply {
            // JavaScript 支持
            @SuppressLint("SetJavaScriptEnabled")
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            // 视频壁纸的预览要能自动播放（默认要用户先点一下）
            settings.mediaPlaybackRequiresUserGesture = false
            // 关闭 file:// 访问 (安全加固)
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.cacheMode = android.webkit.WebSettings.LOAD_NO_CACHE
            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_ALWAYS_ALLOW

            // 硬件加速 (WebGL 必需)
            setLayerType(View.LAYER_TYPE_HARDWARE, null)

            // 拦截 HTTP 请求 → WebViewAssetLoader 处理
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView,
                    request: WebResourceRequest
                ): WebResourceResponse? {
                    return intercept(context, assetLoader, request)
                }

                @RequiresApi(Build.VERSION_CODES.O)
                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean =
                    WebViewDiag.onRenderProcessGone(LOG_TAG, detail)
            }

            // 页面的控制台输出和 JS 报错记进诊断日志
            webChromeClient = WebViewDiag.chromeClient(LOG_TAG)
        }
    }
}
