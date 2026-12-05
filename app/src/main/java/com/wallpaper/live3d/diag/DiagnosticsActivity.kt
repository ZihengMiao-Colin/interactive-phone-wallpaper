package com.wallpaper.live3d.diag

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import com.wallpaper.live3d.R
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 生成诊断报告的小界面（不带 WebView，主界面坏了也能用）：一行"正在生成诊断报告…"，好了就
 *   - share：弹系统分享面板，用微信、QQ 发给开发者；
 *   - github：另存一份到"下载/Kirie"（Android 10 起），打开 GitHub 新建 issue 页面。
 * 然后关掉自己。入口：设置页"问题反馈"、长按桌面图标、闪退后的对话框。
 */
class DiagnosticsActivity : AppCompatActivity() {

    companion object {
        const val MODE_SHARE = "share"
        const val MODE_GITHUB = "github"
        private const val EXTRA_MODE = "mode"

        fun intent(context: Context, mode: String): Intent =
            Intent(context, DiagnosticsActivity::class.java).putExtra(EXTRA_MODE, mode)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_diagnostics)
        // 清单里设了 configChanges，转屏不会重建；进程被回收后系统再恢复它时就直接关掉，不再生成
        if (savedInstanceState != null) {
            finish()
            return
        }
        val mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_SHARE
        Thread({ generate(mode) }, "DiagReport").start()
    }

    private fun generate(mode: String) {
        try {
            val file = writeReport()
            if (mode == MODE_GITHUB) {
                val hint = saveToDownloads(file)
                val url = ReportText.githubIssueUrl(
                    ReportCollector.basicInfo(this),
                    ReportText.recentProblems(DiagLog.tail(1500), 5),
                    hint,
                )
                runOnUiThread { openUrl(url) }
            } else {
                runOnUiThread { share(file) }
            }
        } catch (e: Throwable) {
            DiagLog.e("[Diag]", "诊断报告没有生成", e)
            runOnUiThread {
                Toast.makeText(this, "诊断报告没有生成：${e.message ?: e.javaClass.simpleName}", Toast.LENGTH_LONG).show()
                finish()
            }
        }
    }

    /** 写到 cacheDir/reports/，UTF-8 带 BOM（电脑记事本打开不乱码），只留最近 3 份 */
    private fun writeReport(): File {
        val dir = File(cacheDir, "reports").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val file = File(dir, "Kirie-诊断报告-$stamp.txt")
        val text = ReportCollector.build(this)
        file.outputStream().use {
            it.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
            it.write(text.toByteArray(Charsets.UTF_8))
        }
        ReportText.pruneReports(dir)
        DiagLog.i("[Diag]", "诊断报告已生成：${file.name}（${file.length()} 字节）")
        return file
    }

    private fun share(file: File) {
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.diagnostics", file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, file.name)
                clipData = ClipData.newRawUri(file.name, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(send, "发给开发者"))
        } catch (e: Exception) {
            DiagLog.e("[Diag]", "打开分享面板失败", e)
            Toast.makeText(this, "打不开分享面板：${e.message}", Toast.LENGTH_LONG).show()
        }
        finish()
    }

    /**
     * Android 10 起另存一份到"下载/Kirie"（不要权限），GitHub 上从那里加附件；更老的系统提示先分享出来。
     * @return 写在 GitHub 正文"诊断报告"一节里的提示
     */
    private fun saveToDownloads(file: File): String {
        val fallback = "先在 App 的 设置 → 问题反馈 → 生成诊断报告 分享出来，再加到这里"
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return fallback
        return try {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
                put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Kirie")
            }
            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("无法写入下载文件夹")
            (contentResolver.openOutputStream(uri) ?: throw IOException("无法写入下载文件夹")).use { out ->
                file.inputStream().use { it.copyTo(out) }
            }
            "附件在手机的\"下载/Kirie\"文件夹里：${file.name}"
        } catch (e: Exception) {
            DiagLog.w("[Diag]", "报告另存到下载失败", e)
            fallback
        }
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "没有能打开网页的应用", Toast.LENGTH_LONG).show()
        }
        finish()
    }
}
