package com.wallpaper.live3d.diag

import android.os.Build
import android.webkit.ConsoleMessage
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import androidx.annotation.RequiresApi

/**
 * 把网页里的情况记进日志：控制台输出（含未捕获的 JS 异常、没处理的 Promise 拒绝）、渲染进程退出。
 * 主界面用 tag `[MainUI]`，桌面壁纸用 `[WallpaperJS]`。
 */
object WebViewDiag {

    fun chromeClient(tag: String): WebChromeClient = object : WebChromeClient() {
        override fun onConsoleMessage(msg: ConsoleMessage): Boolean {
            val text = msg.message() ?: ""
            when (msg.messageLevel()) {
                ConsoleMessage.MessageLevel.ERROR -> DiagLog.e(tag, text + where(msg))
                ConsoleMessage.MessageLevel.WARNING -> DiagLog.w(tag, text + where(msg))
                else -> DiagLog.d(tag, text)
            }
            // 已经由 DiagLog 写了 logcat，不让 WebView 再打一份
            return true
        }
    }

    /** 出错的文件名（只取 URL 最后一段）和行号 */
    private fun where(msg: ConsoleMessage): String {
        val file = msg.sourceId()?.substringAfterLast('/')?.substringBefore('?').orEmpty()
        return if (file.isEmpty()) "" else " ($file:${msg.lineNumber()})"
    }

    /**
     * WebView 渲染进程没了：记一行再返回 false，行为和以前一样（App 跟着退出，下次打开会问要不要生成报告）。
     */
    @RequiresApi(Build.VERSION_CODES.O)
    fun onRenderProcessGone(tag: String, detail: RenderProcessGoneDetail): Boolean {
        val why = if (detail.didCrash()) "崩溃" else "被系统回收（内存不足）"
        DiagLog.e(tag, "WebView 渲染进程退出：$why")
        DiagLog.flushSync()
        return false
    }
}
