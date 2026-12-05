# 诊断报告和问题反馈（安卓版）实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 手机端能一键生成诊断报告（txt）分享给开发者、到 GitHub 反馈，闪退后下次打开时问一次。

**Architecture:** 新包 `com.wallpaper.live3d.diag`。能抽成纯函数的（日志文件、闪退判断、报告拼装、GitHub 地址、厂商系统版本）放在不依赖 Android 的类里做 JVM 单元测试；收集设备信息、分享、对话框这些 Android 胶水代码薄薄一层。生成和分享统一走一个不带 WebView 的 `DiagnosticsActivity`，设置页、长按图标、闪退对话框三个入口都只是启动它。

**Tech Stack:** Kotlin、androidx.core（FileProvider）、androidx.webkit（WebViewCompat）、appcompat（AlertDialog）、JUnit 4；页面是普通 JS / CSS。

**Spec:** `docs/superpowers/specs/2026-12-04-diagnostics-design.md`

## Global Constraints

- minSdk 24：进程退出原因只在 API 30+ 调；静态快捷方式 API 25+；"另存到下载"只在 API 29+。
- 不加新权限，不加新依赖。
- 日志写文件不在调用线程做（单线程后台队列）；只有崩溃处理同步写完。任何日志 IO 出错都吞掉，不能让 App 崩。
- 日志文件 `filesDir/logs/app.log`，上限 512 KB，轮换成 `app.old.log`；每行消息超过 4000 字符截断。
- 报告：`cacheDir/reports/Kirie-诊断报告-yyyyMMdd-HHmmss.txt`，UTF-8 带 BOM、CRLF，只留最近 3 份；日志最后 1500 行、最近问题 30 条、logcat 最后 1000 行（3 秒超时）、退出记录最近 10 条、ANR trace 前 200 行。
- GitHub：`https://github.com/ZihengMiao-Colin/interactive-phone-wallpaper/issues/new`，整个地址 ≤ 6000 字符，正文最多 5 条错误。
- 新 JS 要过 `OldWebViewCompatTest`（老 WebView，Chromium 71 起）。
- 界面、提示、报告里的文字都用中文；代码注释中文。
- 提交等用户说了再做（各任务不单独提交）。

## Review Focus

1. **还没生成过任何东西就点"生成诊断报告"**（刚装好、页面从没跑起来、没有配置图片、没有 GPU 记录）：报告照常生成，相关节写"还没有记录"/"没有"，不报错。→ Task 4 `collect_withEmptyState`（用纯函数部分覆盖：空日志、空 GPU 记录）。
2. **日志里有超长的一行**（页面打出一个巨大的对象或 dataURL）：截断到 4000 字符，日志不会几行就把 512 KB 撑满。→ Task 1 `formatLine_truncatesLongMessage`。
3. **日志目录写不进去**（存储满、目录被删）：记日志静默失败，App 照常运行。→ Task 1 `append_toUnwritableDir_doesNotThrow`。
4. **短时间内连续闪退两次再打开**：只弹一次对话框。→ Task 3 `multipleCrashes_promptOnce`。
5. **报告里某一节读系统信息时抛异常**（厂商 ROM 改了接口、没权限）：那一节写"读取失败：原因"，其余照常，文件照样生成。→ Task 4 `section_throwing_writesFailureAndContinues`。

---

### Task 1: 日志文件和 DiagLog、崩溃处理

**Files:**
- Create: `app/src/main/java/com/wallpaper/live3d/diag/LogFile.kt`（纯 Kotlin：行格式、轮换文件、读末尾）
- Create: `app/src/main/java/com/wallpaper/live3d/diag/DiagLog.kt`（全局入口：logcat + 后台队列写文件）
- Create: `app/src/main/java/com/wallpaper/live3d/diag/CrashHandler.kt`
- Modify: `app/src/main/java/com/wallpaper/live3d/Wallpaper3DApp.kt`（`onCreate` 里 init + install + 启动分隔行）
- Modify: 所有 `android.util.Log.*` 调用换成 `DiagLog.*`：`MainActivity.kt`、`ui/AppBridge.kt`（含 `log()` → `DiagLog.d("[MainUI]", …)`）、`depth/DepthEstimator.kt`、`wallpaper/LiveWallpaperService.kt`、`wallpaper/WallpaperBridge.kt`（`log()` → `DiagLog.d("[WallpaperJS]", …)`）
- Test: `app/src/test/java/com/wallpaper/live3d/diag/LogFileTest.kt`

**Interfaces:**
- Produces:
  - `object LogLine { fun format(timeMillis: Long, pid: Int, level: Char, tag: String, message: String, error: Throwable? = null): String }` — `yyyy-MM-dd HH:mm:ss.SSS <pid> <L>/<tag>: <message>`，结尾 `\n`；error 时换行接完整堆栈；message 超过 `MAX_MESSAGE = 4000` 截断并加 `…（截断）`。
  - `class RotatingLogFile(dir: File, maxBytes: Long = 512 * 1024) { fun append(text: String); fun tail(lines: Int): List<String> }` — 文件名 `app.log` / `app.old.log`；`append` 前若当前文件 + text 超过上限，把当前文件改名成 old（覆盖旧的 old）；所有 IO 异常吞掉；`tail` 先取 `app.log` 末尾，不够从 `app.old.log` 末尾补，按时间顺序返回。
  - `object DiagLog { fun init(context: Context); fun d/i/w/e(tag: String, message: String, error: Throwable? = null); fun flushSync(timeoutMs: Long = 1000); fun logDir(context: Context): File; fun tail(lines: Int): List<String> }` — init 前的调用只写 logcat。
  - `object CrashHandler { fun install(context: Context); fun markerFile(context: Context): File }` — 标记文件 `filesDir/logs/crash_pending`，内容是闪退时间（毫秒）。

- [ ] **Step 1: 写失败的测试 `LogFileTest`**

```kotlin
@Test fun formatLine_basic()            // format(固定时间, 123, 'E', "[AppBridge]", "坏了") 匹配 Regex("""^\d{4}-\d\d-\d\d \d\d:\d\d:\d\d\.\d{3} 123 E/\[AppBridge\]: 坏了\n$""")
@Test fun formatLine_withThrowable()    // 含 "IllegalStateException: boom" 和 "\tat "
@Test fun formatLine_truncatesLongMessage() // message = "x".repeat(10_000) → 结果长度 < 4100 且含 "（截断）"
@Test fun append_thenTail()             // 写 5 行，tail(3) == 最后 3 行
@Test fun rotate_whenOverLimit()        // maxBytes = 200，写 20 行 → app.old.log 存在，app.log ≤ 200 字节
@Test fun tail_spansOldFile()           // 轮换后 tail(大数) 先 old 后当前、顺序不乱，最后一行是最后写的
@Test fun append_toUnwritableDir_doesNotThrow() // dir 指向一个已存在的普通文件 → append 不抛、tail 返回空
```

- [ ] **Step 2: 跑测试确认失败**

Run: `./gradlew testDebugUnitTest --tests '*LogFileTest*'`
Expected: 编译失败（`LogLine` / `RotatingLogFile` 未定义）

- [ ] **Step 3: 实现 `LogLine`、`RotatingLogFile`**（`LogFile.kt`，只用 java.io / java.text）

- [ ] **Step 4: 跑测试确认通过**

Run: `./gradlew testDebugUnitTest --tests '*LogFileTest*'`
Expected: 7 个通过

- [ ] **Step 5: 实现 `DiagLog`、`CrashHandler`，接进 `Wallpaper3DApp`，替换所有 `android.util.Log`**

`DiagLog` 用 `Executors.newSingleThreadExecutor`（守护线程）排队写；`flushSync` 提交一个空任务等它完成。`CrashHandler.install` 记住原来的默认处理器，新处理器：`DiagLog.e("[Crash]", "未捕获的异常（线程 <名字>）", e)` → `flushSync()` → 写标记文件 → 交给原处理器。启动分隔行：`===== 进程启动 v<versionName> (<versionCode>) · pid <pid> · Android <release> · <厂商> <型号> =====`。

- [ ] **Step 6: 确认没有漏掉的 `android.util.Log`，全部测试和构建通过**

Run: `grep -rn "android.util.Log\|import android.util.Log" app/src/main/java | grep -v diag/DiagLog.kt` → 没有输出
Run: `./gradlew testDebugUnitTest assembleDebug`
Expected: BUILD SUCCESSFUL

### Task 2: 记下网页的控制台输出和渲染进程退出

**Files:**
- Create: `app/src/main/java/com/wallpaper/live3d/diag/WebViewDiag.kt`
- Modify: `app/src/main/java/com/wallpaper/live3d/ui/WebViewSetup.kt`（`apply` 里挂上）
- Modify: `app/src/main/java/com/wallpaper/live3d/wallpaper/LiveWallpaperService.kt`（`WallpaperPresentation.onCreate` 里挂上）

**Interfaces:**
- Consumes: `DiagLog`
- Produces: `object WebViewDiag { fun chromeClient(tag: String): WebChromeClient; fun onRenderProcessGone(tag: String, detail: RenderProcessGoneDetail): Boolean }`
  - `chromeClient`：`onConsoleMessage` 按级别（ERROR → e，WARNING → w，其余 → d）写 `DiagLog`；warn / error 在消息后加 ` (<文件名>:<行号>)`（文件名只取 URL 最后一段）；返回 `true`（不再让 WebView 自己往 logcat 打一份）。
  - `onRenderProcessGone`：记 `DiagLog.e(tag, "WebView 渲染进程退出：" + (崩溃 / 被系统回收))`，`flushSync()`，返回 `false`（行为和现在一样）。两个 WebViewClient 都加 `override fun onRenderProcessGone(view, detail) = WebViewDiag.onRenderProcessGone(tag, detail)`（API 26+ 才会被调用，加 `@RequiresApi` 或版本判断）。tag：主界面 `[MainUI]`，壁纸 `[WallpaperJS]`。

- [ ] **Step 1: 实现 `WebViewDiag`，在两个 WebView 上挂好**
- [ ] **Step 2: 构建通过**

Run: `./gradlew assembleDebug` → BUILD SUCCESSFUL（这一块没有纯逻辑可测，真机验证在 Task 8）

### Task 3: 闪退判断和启动时的对话框

**Files:**
- Create: `app/src/main/java/com/wallpaper/live3d/diag/CrashCheck.kt`（纯 Kotlin）
- Create: `app/src/main/java/com/wallpaper/live3d/diag/CrashPrompt.kt`（Android 胶水）
- Create: `app/src/main/java/com/wallpaper/live3d/diag/DiagPrefs.kt`（这里先放 `lastCrashCheck` 的读写，Task 4 加 GPU 记录）
- Test: `app/src/test/java/com/wallpaper/live3d/diag/CrashCheckTest.kt`

**Interfaces:**
- Consumes: `CrashHandler.markerFile`
- Produces:
  - `object DiagPrefs { fun lastCrashCheck(context: Context): Long?; fun setLastCrashCheck(context: Context, time: Long) }` — prefs 文件名 `diagnostics`。
  - `data class ExitRecord(val timestamp: Long, val reason: Int, val description: String?)`
  - `object CrashCheck { val PROMPT_REASONS: Set<Int> /* 4 CRASH, 5 CRASH_NATIVE, 6 ANR */; fun shouldPrompt(lastCheck: Long?, hasMarker: Boolean, exits: List<ExitRecord>): Boolean; fun reasonName(reason: Int): String }` — `shouldPrompt = hasMarker || (lastCheck != null && exits.any { it.timestamp > lastCheck && it.reason in PROMPT_REASONS })`。`reasonName` 把 0~16 号原因翻成中文（崩溃、底层崩溃、应用无响应、低内存被回收、自己退出、被信号终止、用户停止、应用更新……），未知写 `原因 <n>`。原因编号自己定义常量，不引用 `ApplicationExitInfo`（JVM 测试里没有）。
  - `object CrashPrompt { fun consume(context: Context): Boolean }` — 读 prefs `diagnostics` 的 `lastCrashCheck`（没有就是 null）、标记文件、API 30+ 的 `getHistoricalProcessExitReasons(packageName, 0, 10)`；算出 `shouldPrompt` 后，**不管结果**都把 `lastCrashCheck` 设成现在、删掉标记文件。

- [ ] **Step 1: 写失败的测试 `CrashCheckTest`**

```kotlin
@Test fun firstRun_noMarker_oldCrashes_noPrompt()   // lastCheck = null，exits 里有 CRASH → false
@Test fun firstRun_withMarker_prompts()              // lastCheck = null，hasMarker = true → true
@Test fun crashAfterLastCheck_prompts()              // CRASH_NATIVE 和 ANR 各自 → true
@Test fun crashBeforeLastCheck_noPrompt()            // timestamp < lastCheck → false
@Test fun lowMemoryOrUserStop_noPrompt()             // reason 3、10、11、1 → false
@Test fun multipleCrashes_promptOnce()               // 两次 CRASH 在 lastCheck 之后 → true；把 lastCheck 设成现在再算 → false
@Test fun reasonName_knownAndUnknown()               // 6 → "应用无响应"，99 → "原因 99"
```

- [ ] **Step 2: 跑测试确认失败** — `./gradlew testDebugUnitTest --tests '*CrashCheckTest*'`，编译失败
- [ ] **Step 3: 实现 `CrashCheck`**
- [ ] **Step 4: 跑测试确认通过** — 7 个通过
- [ ] **Step 5: 实现 `DiagPrefs`（lastCrashCheck 部分）、`CrashPrompt.consume`**（对话框在 Task 5 接，那时才有 `DiagnosticsActivity`）

- [ ] **Step 6: 构建通过** — `./gradlew testDebugUnitTest assembleDebug`

### Task 4: 报告内容

**Files:**
- Create: `app/src/main/java/com/wallpaper/live3d/diag/ReportText.kt`（纯 Kotlin：报告拼装、最近问题、厂商系统、GitHub 地址、旧报告清理）
- Create: `app/src/main/java/com/wallpaper/live3d/diag/ReportCollector.kt`（Android：收集各节）
- Modify: `app/src/main/java/com/wallpaper/live3d/diag/DiagPrefs.kt`（加 GPU 记录）
- Test: `app/src/test/java/com/wallpaper/live3d/diag/ReportTextTest.kt`

**Interfaces:**
- Consumes: `DiagLog.tail`、`CrashCheck.reasonName`、`ConfigManager.getAll()`
- Produces:
  - `class ReportBuilder { fun section(title: String, body: () -> String); fun build(): String }` — 每节 `== <title> ==` + 内容 + 空行；body 抛异常时内容写 `读取失败：<异常类名>: <message>`；`build()` 用 `\r\n` 换行（不含 BOM）。
  - `object ReportText { fun recentProblems(lines: List<String>, max: Int = 30): List<String>; fun romVersion(props: Map<String, String>): String?; fun parseGetprop(text: String): Map<String, String>; fun githubIssueUrl(info: List<Pair<String, String>>, errors: List<String>, attachmentHint: String, maxLength: Int = 6000): String; fun pruneReports(dir: File, keep: Int = 3) }`
    - `recentProblems`：只取匹配 `^\S+ \S+ \d+ [WE]/` 的行（堆栈的续行不算），最后 max 条。
    - `romVersion`：按顺序找，第一个有值的返回 `"<系统名> <值>"`，都没有返回 null：`ro.vivo.os.build.display.id`、`ro.vivo.os.version` → `OriginOS / Funtouch OS`；`ro.mi.os.version.name` → `HyperOS`；`ro.miui.ui.version.name` → `MIUI`；`ro.build.version.oplusrom`、`ro.build.version.opporom` → `ColorOS`；`ro.build.version.emui` → `EMUI`；`ro.build.version.magic` → `MagicOS`；`hw_sc.build.platform.version` → `HarmonyOS`。
    - `parseGetprop`：解析 `[key]: [value]` 行。
    - `githubIssueUrl`：标题空；正文 `### 问题描述\n\n（请写一下遇到了什么问题、怎么操作出现的）\n\n### 诊断报告\n\n<attachmentHint>\n\n### 基本信息\n\n- <k>：<v> …\n\n### 最近的错误\n\n```\n<最多 5 条>\n````；用 `URLEncoder`（UTF-8，空格换成 `%20`）编码；超过 maxLength 就逐条少放错误，再超就去掉错误整节。
    - `pruneReports`：按修改时间只留最新 keep 个 `.txt`。
  - `object ReportCollector { fun build(context: Context): String; fun basicInfo(context: Context): List<Pair<String, String>> }` — 节的顺序和内容照 spec「报告」1~12；GPU 节读 `DiagPrefs.gpuRecords`，没有写 `还没有记录（页面还没成功画过画面）`；logcat 用 `ProcessBuilder("logcat", "-d", "-v", "threadtime", "--pid=<pid>", "-t", "1000")`，另起线程读、3 秒超时后 `destroy()`；getprop 同样 3 秒超时。`basicInfo` 给 GitHub 正文用：版本、型号、Android、厂商系统、WebView、显卡。
  - `DiagPrefs` 加 `fun saveGpu(context: Context, source: String, json: String); fun gpuRecords(context: Context): List<Triple<String, Long, String>>`（来源、记录时间、JSON）— source 是 `主界面` / `桌面壁纸`，每个来源只留最新一条。

- [ ] **Step 1: 写失败的测试 `ReportTextTest`**

```kotlin
@Test fun section_throwing_writesFailureAndContinues() // 3 节，中间一节 throw IllegalStateException("boom") → 含 "读取失败：IllegalStateException: boom"，第 3 节内容也在
@Test fun build_usesCrlf()                            // 不含单独的 "\n"（每个 \n 前都是 \r）
@Test fun recentProblems_onlyHeadLinesOfWarnAndError() // 混 D/I/W/E 和 "\tat ..." 续行 → 只剩 W/E 的头一行，max 生效
@Test fun collect_withEmptyState()                    // recentProblems(emptyList()) 为空；ReportBuilder 里 body 返回 "" 的节照常输出标题
@Test fun romVersion_vivoAndMiuiAndNone()             // {ro.vivo.os.version=5.0} → "OriginOS / Funtouch OS 5.0"；只有 miui 键 → "MIUI V140"；空 map → null；值是空串的键跳过
@Test fun parseGetprop_basic()                        // "[ro.a]: [1]\n[ro.b]: []" → {ro.a=1, ro.b=}
@Test fun githubUrl_encodedAndWithinLimit()           // 以 issues/new?title=&body= 开头；含 "%E5"（中文已编码）；50 条长错误时长度 ≤ 6000 且仍含基本信息
@Test fun pruneReports_keepsNewest3()                 // 5 个文件不同修改时间 → 剩最新 3 个
```

- [ ] **Step 2: 跑测试确认失败** — `./gradlew testDebugUnitTest --tests '*ReportTextTest*'`，编译失败
- [ ] **Step 3: 实现 `ReportBuilder`、`ReportText`**
- [ ] **Step 4: 跑测试确认通过** — 8 个通过
- [ ] **Step 5: 实现 `DiagPrefs`、`ReportCollector`**；清单加 `<queries><intent><action android:name="android.intent.action.MAIN"/><category android:name="android.intent.category.HOME"/></intent></queries>`
- [ ] **Step 6: 构建通过** — `./gradlew testDebugUnitTest assembleDebug`

### Task 5: 生成和分享（DiagnosticsActivity）、长按图标入口

**Files:**
- Create: `app/src/main/java/com/wallpaper/live3d/diag/DiagnosticsActivity.kt`
- Create: `app/src/main/res/layout/activity_diagnostics.xml`（居中一张卡：转圈 + `正在生成诊断报告…`）
- Create: `app/src/main/res/xml/diag_file_paths.xml`（`<cache-path name="reports" path="reports/"/>`）
- Create: `app/src/main/res/xml/shortcuts.xml`、`app/src/main/res/drawable/ic_shortcut_report.xml`（Lucide `file-text` 的路径做成 vector）
- Modify: `app/src/main/AndroidManifest.xml`（activity、provider `${applicationId}.diagnostics`、MainActivity 上 `android.app.shortcuts` meta-data）
- Modify: `app/src/main/java/com/wallpaper/live3d/MainActivity.kt`（`onCreate` 末尾接闪退对话框）
- Modify: `app/src/main/res/values/strings.xml`（`shortcut_report_short` = `诊断报告`，`shortcut_report_long` = `生成诊断报告`）
- Modify: `app/src/main/res/values/themes.xml`（`Theme.Wallpaper3D.Diagnostics`：透明背景、无标题、不全屏变暗即可）

**Interfaces:**
- Consumes: `ReportCollector.build/basicInfo`、`ReportText.pruneReports/githubIssueUrl/recentProblems`、`DiagLog.tail`
- Produces: `class DiagnosticsActivity { companion object { const val MODE_SHARE = "share"; const val MODE_GITHUB = "github"; fun intent(context: Context, mode: String): Intent } }`
  - 后台线程：`ReportCollector.build` → 写 `cacheDir/reports/<文件名>`（先写 BOM `EF BB BF`）→ `pruneReports`。
  - SHARE：`ACTION_SEND`，`type = "text/plain"`，`EXTRA_STREAM` = FileProvider URI，`clipData` 同 URI，`FLAG_GRANT_READ_URI_PERMISSION`，`Intent.createChooser(…, "发给开发者")`。
  - GITHUB：API 29+ 用 MediaStore.Downloads 另存（`RELATIVE_PATH = "Download/Kirie"`），附件提示 `附件在手机的"下载/Kirie"文件夹里：<文件名>`；API 28 及以下提示 `先在 App 的 设置 → 问题反馈 → 生成诊断报告 分享出来，再加到这里`；然后 `ACTION_VIEW` 打开 `githubIssueUrl`。
  - 成功、失败都 `finish()`；失败 `Toast`：`诊断报告没有生成：<原因>`，并 `DiagLog.e`。
  - 清单里 `exported="true"`（长按图标的快捷方式由桌面应用启动；导出也只能让用户自己选分享目标，没有风险，注释写明）。
  - 闪退对话框（`MainActivity.onCreate` 末尾，`savedInstanceState == null` 且 `CrashPrompt.consume(this)` 为真时）：appcompat `AlertDialog`，标题 `Kirie 壁纸上次意外退出了`，正文 `要生成诊断报告发给开发者吗？`，正按钮 `生成报告` → `startActivity(DiagnosticsActivity.intent(this, MODE_SHARE))`，负按钮 `不用了`。

- [ ] **Step 1: 实现上面的文件、清单改动和闪退对话框**
- [ ] **Step 2: 构建通过** — `./gradlew assembleDebug`；`aapt2`/`apkanalyzer` 不要求，确认 `app-debug.apk` 生成即可

### Task 6: 显卡信息

**Files:**
- Modify: `app/src/main/assets/shared/core_engine.js`（`init` 里建好 `PIXI.Application` 后读一次 GPU 信息，调 `window.onGpuInfo(info)`）
- Modify: `app/src/main/assets/app/preview.js`（定义 `window.onGpuInfo = (info) => Bridge.reportGpu(info)`）
- Modify: `app/src/main/assets/wallpaper/wallpaper_render.js`（定义 `window.onGpuInfo`，调 `AndroidBridge.reportGpu(JSON.stringify(info))`，先判断函数存在）
- Modify: `app/src/main/assets/app/bridge.js`（native：`reportGpu: (info) => native.reportGpu(JSON.stringify(info))`；假实现：`console.log`）
- Modify: `app/src/main/java/com/wallpaper/live3d/ui/AppBridge.kt`、`wallpaper/WallpaperBridge.kt`（`@JavascriptInterface fun reportGpu(json: String)` → `DiagPrefs.saveGpu(context, "主界面" / "桌面壁纸", json)`）

**Interfaces:**
- Produces: `info = { renderer, vendor, version, webgl2 }` — `renderer` / `vendor` 优先 `WEBGL_debug_renderer_info` 的 `UNMASKED_*`，没有就用 `gl.RENDERER` / `gl.VENDOR`；`version` = `gl.getParameter(gl.VERSION)`；`webgl2` = Pixi 的 `renderer.context.webGLVersion === 2`。整个读取包在 try / catch 里，失败不影响渲染；同一个页面只报一次。

- [ ] **Step 1: 实现**
- [ ] **Step 2: `./gradlew testDebugUnitTest --tests '*OldWebViewCompatTest*'` 通过；浏览器开发预览里主界面加载后控制台有 `[Bridge] reportGpu` 一行，壁纸页 `startWallpaper(...)` 后不报错**

### Task 7: 设置页入口

**Files:**
- Modify: `app/src/main/assets/app/app.html`（"关于"上面加分组）
- Modify: `app/src/main/assets/ui/icons.js`（加 Lucide `file-text`、`external-link`）
- Modify: `app/src/main/assets/app/system-page.js`、`app/src/main/assets/app/bridge.js`
- Modify: `app/src/main/java/com/wallpaper/live3d/ui/AppBridge.kt`

**Interfaces:**
- Consumes: `DiagnosticsActivity.intent`
- Produces: AppBridge `generateDiagnosticReport()`、`openGithubFeedback()`（都在 UI 线程 `startActivity`）；bridge.js 同名方法，假实现 `console.log` + `Shell.toast('（预览）…', 'info')`。

```html
<div class="group-head"><h2>问题反馈</h2></div>
<div class="panel list">
    <div class="row">
        <span class="ic"><svg class="i"><use href="#i-file-text"/></svg></span>
        <div class="txt"><div class="t">生成诊断报告</div><div class="s">生成一个 txt，用微信、QQ 发给开发者</div></div>
        <button type="button" class="btn sm" id="sys-report-btn">生成</button>
    </div>
    <div class="row">
        <span class="ic"><svg class="i"><use href="#i-external-link"/></svg></span>
        <div class="txt"><div class="t">到 GitHub 反馈</div><div class="s">需要 GitHub 账号，内容所有人都能看到</div></div>
        <button type="button" class="btn sm" id="sys-github-btn">打开</button>
    </div>
</div>
```

- [ ] **Step 1: 实现**
- [ ] **Step 2: 验证** — `OldWebViewCompatTest` 通过；浏览器开发预览（手机视口）设置页有新分组、两个按钮点了有提示条；用 `dev/old-webview.js` 模拟老 WebView 时这一组间距正常

### Task 8: 收尾

**Files:**
- Modify: `PROJECT_NOTES.md`（新节 §5.5：日志在哪、报告内容、三个入口、闪退判断、测法；§3 文件地图加 `diag/`；最近更新）
- Modify: `README.md`（"使用"下加"遇到问题"一小段：设置 → 问题反馈 → 生成诊断报告，长按图标也有）
- Modify: `docs/superpowers/specs/2026-12-04-diagnostics-design.md`（「界面」里"点生成按钮变生成中…"改成"打开原生的'正在生成'小界面"，和实现一致）

- [ ] **Step 1: 全部测试和构建** — `./gradlew testDebugUnitTest assembleDebug` → BUILD SUCCESSFUL，测试数 = 原来 50 + 新增
- [ ] **Step 2: 浏览器开发预览走一遍设置页**（Task 7 的验证再跑一次，截图）
- [ ] **Step 3: 写文档**
- [ ] **Step 4: 列出真机要看的清单**（spec「测试」最后一段），告诉用户哪些没测到
