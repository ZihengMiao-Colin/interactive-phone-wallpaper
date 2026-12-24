# 视频壁纸（安卓版）实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 手机端能导入视频做桌面动态壁纸，效果有不动、3D 视差、整体平移。

**Architecture:** 视频复制进 `filesDir/wallpapers/`，两个 WebView 都通过自己写的分段响应读它；`core_engine.js` 把 `<video>` 当背景纹理，三种效果沿用桌面 `parallax-math.js` 的参数换算。裁剪只存区域，深度图对裁剪后的画面生成。

**Tech Stack:** Kotlin、WebView + Pixi 7.4.2、普通 JS / CSS、JUnit 4。

**Spec:** `docs/superpowers/specs/2026-12-23-video-wallpaper-design.md`

## Global Constraints

- 不加新权限、新依赖。minSdk 24。
- 新 JS / CSS 要过 `OldWebViewCompatTest`（Chromium 71 起）。
- 日志用 `DiagLog`。界面文字、注释用中文。
- 视频一直静音。单个视频 ≤ 2 GB（`Int.MAX_VALUE` 字节），复制后至少留 200 MB 空间。
- 取帧位置：时长 30%。读视频超时 15 秒。
- 放不了的提示原文：`这个视频格式不支持，换成 MP4 或 WebM 试试`。
- 图片壁纸的行为不变。
- 提交等用户说了再做（各任务不单独提交）。

## Review Focus

1. 从 1.3.0 升级（配置里没有 `wallpaperType`）：当前图片壁纸照常显示。→ Task 2 `wallpaper_oldConfigIsImage`
2. 分段请求带终点、后缀、超出文件：字节数和 `Content-Range` 对得上，不错位。→ Task 1 `RangedFileTest`
3. 视频太大或空间不够：给出明确原因，不留残留文件。→ Task 2 `VideoImportTest`
4. 视频加载到一半又换了别的 / App 进后台：旧视频要释放，不会后台一直解码。→ Task 3 浏览器里查 `VideoSource.live()`
5. 横屏视频放竖屏：只显示框里的部分，倾斜到底也不露出裁掉的内容。→ Task 3 浏览器里看

---

### Task 1: 本地视频的分段响应

**Files:** Create `app/src/main/java/com/wallpaper/live3d/ui/RangedFile.kt`；Modify `ui/WebViewSetup.kt`、`wallpaper/LiveWallpaperService.kt`；Test `app/src/test/java/com/wallpaper/live3d/ui/RangedFileTest.kt`

**Interfaces — Produces:**
- `class RangedFile(val status: Int, val reason: String, val headers: Map<String, String>, val stream: InputStream)`
- `RangedFile.open(file: File, rangeHeader: String?): RangedFile`
- `WebViewSetup.intercept(context: Context, assetLoader: WebViewAssetLoader, request: WebResourceRequest): WebResourceResponse?`

- [ ] 写失败的测试：用一个照着 Chromium `InputStreamReader` 写的 `chromiumRead(r, start, end)`（`available()` 定大小 → 循环 `skip` → 读到底）来读，断言
  - 没有 Range：200，`Accept-Ranges: bytes`，内容是整个文件
  - `bytes=0-`：206，`Content-Range: bytes 0-99/100`
  - `bytes=40-`：读到 40..99
  - `bytes=10-19`：正好 10 个字节，`Content-Range: bytes 10-19/100`
  - `bytes=-5`：最后 5 个字节
  - `bytes=100-`、`bytes=20-10`：416，`Content-Range: bytes */100`
  - 看不懂的 Range（`items=1`、多段）：200 整个文件
- [ ] 跑 `./gradlew testDebugUnitTest --tests '*RangedFileTest'`，编译失败（类不存在）
- [ ] 实现 `RangedFile`；流从文件开头给、在终点结束。`WebViewSetup.intercept` 只管 `/local/wallpapers/vid_*`，其余交给 assetLoader；两个 WebViewClient 都改用它，并设 `mediaPlaybackRequiresUserGesture = false`
- [ ] 再跑，通过

### Task 2: 配置、导入、清理

**Files:** Create `util/VideoImport.kt`；Modify `config/ConfigManager.kt`、`util/WallpaperFiles.kt`、`ui/AppBridge.kt`、`MainActivity.kt`、`diag/ReportCollector.kt`；Test `VideoImportTest.kt`、`ConfigManagerTest.kt`、`WallpaperFilesTest.kt`

**Interfaces — Produces:**
- `VideoImport.isVideo(mime: String?, fileName: String): Boolean`、`extensionFor(mime: String?, fileName: String): String`、`checkSize(size: Long, usable: Long): String?`（返回错误文字，null = 可以）、`copy(input, output, total: Long, usable: () -> Long, onPercent: (Int) -> Unit)`（边复制边查空间）
- `ConfigManager.KEY_TYPE / KEY_EFFECT / KEY_CROP`、`WALLPAPER_KEYS: Set<String>`、`setVideoWallpaper(video: String, depthFile: String, effect: String, cropJson: String)`、`sanitizeEffect(String?)`、`sanitizeCrop(String?)`、`wallpaperJson(): JSONObject` → `{type, file, depth, effect, crop}`
- `WallpaperFiles.cleanUnreferenced(wallpapersDir, depthDir, keepImages: Set<String>, keepDepths: Set<String>)`
- 桥（JS 调用）：`openMediaPicker()`、`applyVideoWallpaper(video, depth, effect, cropJson): Boolean`、`saveVideoFrame(dataUrl): String`（`frame_<时间戳>.jpg`）、`cleanUnused(image, depth)`、`discardPickedImage` 也认 `vid_` / `frame_`
- 回调（Kotlin → JS）：`window.onVideoImport(percent)`、`window.onVideoSelected(name | null, error | null)`

- [ ] 测试：`isVideo`（mime 优先，`application/octet-stream` 时看扩展名）；`extensionFor`（保留 mp4 / m4v / webm / mov / mkv / 3gp，其余 mp4）；`checkSize`（超 2 GB、空间不够、未知大小 -1 放行）；`copy` 进度递增且以 100 结尾
- [ ] 测试：`wallpaper_oldConfigIsImage`；视频读写一轮；应用图片后类型和裁剪清空；效果乱填当 `none`；裁剪越界收回、坏 JSON 当没有
- [ ] 测试：清理保留多个文件
- [ ] 跑，失败 → 实现 → 跑，通过

### Task 3: 渲染引擎支持视频

**Files:** Create `assets/shared/video-source.js`、`dev/serve.py`、`dev/sample-video.mp4`；Modify `shared/parallax-math.js`（重新从桌面复制）、`shared/shaders.js`、`shared/core_engine.js`、`app/preview.js`、`wallpaper/wallpaper_render.js`、两个 html、`.claude/launch.json`

**Interfaces — Produces:**
- `VideoSource.create(url): Promise<{texture, width, height, play, pause, onFrame, onError, destroy}>`、`VideoSource.capture(url, crop, maxSide): Promise<{dataUrl, width, height}>`、`VideoSource.live(): number`
- source 对象：`{ type: 'image'|'video', url, depthUrl: string|null, motion: 'depth'|'none'|'pan', crop: {x,y,w,h}|null }`
- `CoreEngine.init(source, mode, container)`、`CoreEngine.reload(source)`：同一个视频只换效果 / 深度图时不重新加载视频
- `Preview.show(selection)`，selection = `{ type, image, depth, effect, crop }`
- `window.startWallpaper(source)`

- [ ] `load` 加序号：过时的加载丢掉并释放视频；`destroy()` 也让进行中的加载作废
- [ ] ticker 停着时每个新视频帧只画一次（计入 `frameCount`）；`pause()` / `resume()` 同时管视频；加载失败或播放出错后 `resume()` 重新加载一次
- [ ] 浏览器里查：图片壁纸和以前一样、静止 0 帧；视频三种效果；连续快速切换后 `VideoSource.live()` ≤ 1，`destroy()` 后为 0；循环能接上

### Task 4: 主界面

**Files:** Modify `app/app.html`、`app.css`、`compat.css`、`bridge.js`、`main.js`、`cropper.js`、`wallpaper-page.js`、`parallax-page.js`

- [ ] `App.state.selected / applied` = `{ type, image, depth, effect, crop }`；`isSelectedApplied` 只在用得到深度图时比较深度图
- [ ] `Cropper.open(pickedName, aspect)` 不变；新增 `Cropper.openFrame(dataUrl, aspect): Promise<crop|null>`，框默认最大
- [ ] 导入进度、效果分段、说明文字、按钮状态、视差页提示
- [ ] 假桥：`?pick=video`、`?pick=bad`、`?pick=toobig`
- [ ] 浏览器里走一遍：导入 → 裁剪 → 三种效果 → 生成深度图 → 应用；取消裁剪；放不了的文件；图片流程照旧

### Task 5: 壁纸服务

**Files:** Modify `wallpaper/LiveWallpaperService.kt`

- [ ] `pushWallpaperInit` 用 `configManager.wallpaperJson()` 拼 source 推给 `startWallpaper`；监听 `WALLPAPER_KEYS`；`pushedImage / pushedDepth` 合成一个字符串比较

### Task 6: 全部测试、构建、文档

- [ ] `./gradlew testDebugUnitTest assembleDebug` 通过
- [ ] 更新 `PROJECT_NOTES.md`、`README.md`、`README.en.md`
