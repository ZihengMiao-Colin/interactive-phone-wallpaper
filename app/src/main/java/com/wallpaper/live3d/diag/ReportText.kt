package com.wallpaper.live3d.diag

import java.io.File
import java.net.URLEncoder

/**
 * 拼诊断报告：每一节各自 try / catch，某一节读不到只写"读取失败"，其他节照常。
 * 输出用 CRLF 换行（开发者在电脑记事本里打开）；BOM 由写文件的地方加。
 */
class ReportBuilder(private val header: String = "") {
    private val parts = mutableListOf<String>()

    fun section(title: String, body: () -> String) {
        val content = try {
            body()
        } catch (e: Throwable) {
            "读取失败：${e.javaClass.simpleName}: ${e.message}"
        }
        parts += "== $title ==\n${content.trimEnd()}\n"
    }

    fun build(): String {
        val text = (if (header.isEmpty()) "" else header.trimEnd() + "\n\n") + parts.joinToString("\n")
        return text.replace("\r\n", "\n").replace("\n", "\r\n")
    }
}

/** 报告里用到的纯文本处理（不依赖 Android，单元测试直接测） */
object ReportText {

    const val GITHUB_NEW_ISSUE = "https://github.com/ZihengMiao-Colin/interactive-phone-wallpaper/issues/new"

    /** 日志行开头：日期 时间 pid 级别/ */
    private val warnOrError = Regex("""^\S+ \S+ \d+ [WE]/""")

    /** 日志里最后 max 条警告和错误（只取每条的第一行，堆栈的续行不算） */
    fun recentProblems(lines: List<String>, max: Int = 30): List<String> =
        lines.filter { warnOrError.containsMatchIn(it) }.takeLast(max)

    /** 厂商系统的属性名 → 显示的名字，按顺序找第一个有值的 */
    private val romKeys = listOf(
        "ro.vivo.os.build.display.id" to "OriginOS / Funtouch OS",
        "ro.vivo.os.version" to "OriginOS / Funtouch OS",
        "ro.mi.os.version.name" to "HyperOS",
        "ro.miui.ui.version.name" to "MIUI",
        "ro.build.version.oplusrom" to "ColorOS",
        "ro.build.version.opporom" to "ColorOS",
        "ro.build.version.emui" to "EMUI",
        "ro.build.version.magic" to "MagicOS",
        "hw_sc.build.platform.version" to "HarmonyOS",
    )

    fun romVersion(props: Map<String, String>): String? {
        for ((key, name) in romKeys) {
            val value = props[key]?.trim().orEmpty()
            if (value.isNotEmpty()) return "$name $value"
        }
        return null
    }

    private val propLine = Regex("""^\[(.+?)]: \[(.*)]$""")

    /** 解析 getprop 的输出：每行 `[key]: [value]` */
    fun parseGetprop(text: String): Map<String, String> =
        text.lineSequence().mapNotNull { propLine.find(it.trim())?.destructured?.let { (k, v) -> k to v } }.toMap()

    /**
     * GitHub 新建 issue 的地址：正文带基本信息和最近的错误（最多 5 条，每条最多 300 字）。
     * 整个地址超过 maxLength 就从最早的错误开始少放，错误放不下就去掉那一节。
     */
    fun githubIssueUrl(
        info: List<Pair<String, String>>,
        errors: List<String>,
        attachmentHint: String,
        maxLength: Int = 6000,
    ): String {
        var shown = errors.takeLast(5).map { if (it.length > 300) it.take(300) + "…" else it }
        while (true) {
            val url = "$GITHUB_NEW_ISSUE?title=&body=" + encode(issueBody(info, shown, attachmentHint))
            if (url.length <= maxLength || shown.isEmpty()) return url
            shown = shown.drop(1)
        }
    }

    private fun issueBody(info: List<Pair<String, String>>, errors: List<String>, attachmentHint: String): String {
        val sb = StringBuilder()
            .append("### 问题描述\n\n（请写一下遇到了什么问题、怎么操作出现的）\n\n")
            .append("### 诊断报告\n\n").append(attachmentHint).append("\n\n")
            .append("### 基本信息\n\n")
            .append(info.joinToString("\n") { "- ${it.first}：${it.second}" })
        if (errors.isNotEmpty()) {
            sb.append("\n\n### 最近的错误\n\n```\n").append(errors.joinToString("\n")).append("\n```")
        }
        return sb.toString()
    }

    private fun encode(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /**
     * 和 UTC 差多少（如 UTC-05:00），用来对照日志时间。
     * 不写 America/Toronto 这种时区名：能看出用户在哪个城市，报告里不该有型号以外能认出人的信息
     */
    fun utcOffset(offsetMillis: Int): String {
        val minutes = offsetMillis / 60_000
        val sign = if (minutes >= 0) "+" else "-"
        val abs = kotlin.math.abs(minutes)
        return String.format(java.util.Locale.US, "UTC%s%02d:%02d", sign, abs / 60, abs % 60)
    }

    /** 报告目录里只留最新的 keep 份 */
    fun pruneReports(dir: File, keep: Int = 3) {
        val reports = dir.listFiles { f -> f.isFile && f.name.endsWith(".txt") } ?: return
        reports.sortedByDescending { it.lastModified() }.drop(keep).forEach { it.delete() }
    }
}
