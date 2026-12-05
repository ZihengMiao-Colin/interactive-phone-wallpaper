package com.wallpaper.live3d.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 主界面和壁纸页要在老 WebView 上能用：国内不少手机（vivo 等）没有 Google Play，系统 WebView 一直是出厂时的版本。
 *
 * 2026-12 一台 vivo 上：预览只剩一条竖线、整页滑不动、"选择图片"被页签栏挡住点不到、深度图生成不了。
 * 原因是 app.css 的 inset（Chromium 87）、aspect-ratio（88）和 JS 的 replaceChildren（86）老 WebView 不认识。
 * 这些多半是从桌面 Electron 版照搬过来的，所以这里扫一遍 assets，不让它们再进来。
 *
 * 下限按 Chromium 71 算（Pixi 7 直接用 globalThis）。flex 的 gap、:focus-visible、color-mix() 在
 * app/compat.js + compat.css 里有退路，不在这里拦。
 */
class OldWebViewCompatTest {

    private val assets = File("src/main/assets")

    /** 括号里是 Chromium 开始支持的版本 */
    private val cssBanned = listOf(
        Regex("""(^|[{;\s])inset\s*:""") to "inset（87），改用 top / right / bottom / left",
        Regex("""(^|[{;\s])aspect-ratio\s*:""") to "aspect-ratio（88），改成显式的宽高",
        Regex("""(^|[{;\s])(border|margin|padding)-(inline|block)[-a-z]*\s*:""") to "逻辑属性 *-inline / *-block（87）",
        Regex("""(^|[{;\s])(translate|scale|rotate)\s*:""") to "单独的 translate / scale / rotate（104），改用 transform",
        Regex("""(^|[{;\s])accent-color\s*:""") to "accent-color（93）",
        Regex("""\b(clamp|min|max)\(""") to "clamp() / min() / max()（79）",
        Regex("""\d(dvh|svh|lvh)\b""") to "dvh / svh / lvh（108）",
        Regex(""":(is|where)\(""") to ":is() / :where()（88）",
        Regex("""@(layer|container)\b""") to "@layer / @container（99 / 105）",
    )

    private val jsBanned = listOf(
        Regex("""\breplaceChildren\b""") to "replaceChildren（86），用 Controls.setChildren",
        Regex("""\?\.(?!\d)""") to "可选链 ?.（80）",
        Regex("""\?\?""") to "空值合并 ??（80）",
        Regex("""(\|\||&&)=""") to "逻辑赋值 ||= / &&=（85）",
        Regex("""\breplaceAll\(""") to "String.replaceAll（85）",
        Regex("""[\w)\]]\.at\(""") to "Array / String .at()（92）",
        Regex("""\bstructuredClone\b""") to "structuredClone（98）",
        Regex("""\bObject\.(hasOwn|fromEntries)\b""") to "Object.hasOwn（93）/ Object.fromEntries（73）",
        Regex("""\b(matchAll|allSettled|findLast|findLastIndex|toSorted|toReversed)\b""") to "matchAll / allSettled / findLast / toSorted 等（73 以上）",
    )

    private fun files(ext: String): List<File> =
        listOf("app", "ui", "shared", "wallpaper").flatMap { dir ->
            File(assets, dir).walkTopDown()
                .filter { it.isFile && it.extension == ext && !it.name.endsWith(".min.js") }
                .toList()
        }

    /** 去掉注释，保留换行（报行号用） */
    private fun stripComments(text: String, lineComments: Boolean): String {
        var s = Regex("""/\*[\s\S]*?\*/""").replace(text) { m -> m.value.replace(Regex("[^\n]"), "") }
        if (lineComments) s = Regex("""(^|[^:])//[^\n]*""").replace(s) { m -> m.groupValues[1] }
        return s
    }

    private fun violations(files: List<File>, banned: List<Pair<Regex, String>>, lineComments: Boolean): List<String> =
        files.flatMap { file ->
            stripComments(file.readText(), lineComments).lines().flatMapIndexed { i, line ->
                banned.filter { (re, _) -> re.containsMatchIn(line) }
                    .map { (_, why) -> "${file.relativeTo(assets)}:${i + 1}  $why\n    ${line.trim()}" }
            }
        }

    @Test
    fun assetsExist() {
        assertTrue("找不到 ${assets.absolutePath}（单元测试要在 app 模块目录下跑）", File(assets, "app/app.css").isFile)
        assertTrue(files("css").size >= 2)
        assertTrue(files("js").size >= 10)
    }

    @Test
    fun css_noFeaturesNewerThanOldWebView() {
        val found = violations(files("css"), cssBanned, lineComments = false)
        assertTrue("老 WebView 不认识的 CSS：\n" + found.joinToString("\n"), found.isEmpty())
    }

    @Test
    fun js_noFeaturesNewerThanOldWebView() {
        val found = violations(files("js"), jsBanned, lineComments = true)
        assertTrue("老 WebView 不认识的 JS：\n" + found.joinToString("\n"), found.isEmpty())
    }
}
