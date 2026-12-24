# Kirie 壁纸 · Android 版 — 项目笔记

> 最近更新：2026-12-23（视频壁纸，见 §5.6；生成和应用合并成一个按钮，见 §4；发布 1.4.0，见 §7）
> 用途：后续开发的"地图"。改动代码后请顺手更新本文件。
> 桌面版：`C:\Users\24418\Desktop\2\壁纸`（Electron，Kirie 壁纸），很多算法和界面从那边移植过来，见 §3。

## 1. 一句话概括

Kirie 壁纸（和桌面版同名，Kirie 是日语"切り絵"，剪纸画）的 Android 版，动态壁纸：选一张图片（或一个视频，见 §5.6）→ 按屏幕比例裁剪 → 手机本地用 Depth Anything V2（ONNX Runtime，CPU）生成深度图 → 壁纸服务里的 WebView 用 Pixi.js 自定义 2.5D 视差着色器全屏绘制 → 重力传感器驱动视差，倾斜手机时画面按远近错开。

## 2. 技术栈与运行

| 项 | 现状 |
|---|---|
| 外壳 | Kotlin，AGP 9.0、Gradle 9.3、JDK 17，compileSdk / targetSdk 36，minSdk 24 |
| 界面和渲染 | WebView + Pixi.js 7.4.2（和桌面同版本），普通 JS / CSS，不用框架和构建步骤；要在老 WebView（Chromium 71 起，Pixi 直接用 `globalThis`）上能用，见 §5.4 |
| 动态壁纸 | `WallpaperService` + VirtualDisplay + Presentation 承载 WebView（这样才有 WebGL） |
| 深度模型 | Depth Anything V2 Small fp32，就是桌面根目录的 `depth_anything_v2_small_ir9.onnx`，复制到 `app/src/main/assets/models/depth_anything_v2_small.onnx`（约 100MB，不进 git） |
| 测试 | JVM 单元测试（JUnit 4）：`./gradlew testDebugUnitTest` |

- 构建：`./gradlew assembleDebug`，APK 在 `app/build/outputs/apk/debug/`。装到手机：`adb install -r app/build/outputs/apk/debug/app-debug.apk`。正式版和发布见 §7。
- 停帧检查：调试版壁纸每秒往 logcat 打一次帧数，`adb logcat -s "[WallpaperJS]"`，手机放平几秒后应为 `fps=0`。
- **浏览器开发预览**（没有手机也能看界面和渲染）：`.claude/launch.json` 里的 `phone-dev`（用桌面项目 venv 的 Python 跑 `dev/serve.py 8766`：支持分段请求、不让浏览器缓存；换成 `python -m http.server` 视频不能跳转和循环），打开
  - 主界面：`http://localhost:8766/app/src/main/assets/app/app.html`（手机视口看）
  - 壁纸页：`http://localhost:8766/app/src/main/assets/wallpaper/wallpaper.html`，在控制台执行 `startWallpaper({ type: 'image', url: '/dev/sample.jpg', depthUrl: '/dev/sample-depth.png', motion: 'depth', crop: null })`，视频用 `startWallpaper({ type: 'video', url: '/dev/sample-video.mp4', depthUrl: null, motion: 'none', crop: null })`
  - 不在 App 里时 `app/bridge.js` 用假实现，数据来自 `dev/`；URL 参数：`?fail=depth`（生成失败）、`?active=0`（本应用不是壁纸）、`?xiaomi=0`（非小米）、`?theme=dark|light|system`（界面主题）、`?dark=0`（模拟系统是浅色）、`?pick=video|bad|toobig`（选到视频 / 放不了的视频 / 太大的视频）
  - 浏览器窗格隐藏时 rAF 被节流、截图可能错位，验证时用 DOM 测量或手动推 ticker（`CoreEngine.getApp().ticker.update(t)`）；换页的渐显动画也会卡在半透明，截图前 `document.getAnimations().forEach(a => a.finish())`
  - 窗格显示不出来、又要看真实动画时，用本机 Edge 无头模式（`--headless=new --remote-debugging-port=…`）加 DevTools 协议跑，rAF 和 `requestVideoFrameCallback` 都正常
  - 模拟老 WebView：打开 `http://localhost:8766/app/src/main/assets/app/`（目录页），把 `dev/old-webview.js` 贴进控制台执行，页面按老版本不认识的 CSS / `replaceChildren` 都失效的样子重写一遍

## 3. 文件地图

```
app/src/main/
├── java/com/wallpaper/live3d/
│   ├── MainActivity.kt          主界面：WebView、全面屏 inset、界面主题（系统栏和底色）、前台时陀螺仪推给预览、回前台通知页面、跳动态壁纸预览页
│   ├── Wallpaper3DApp.kt        进程启动：装日志和崩溃处理，写一行启动分隔
│   ├── config/ConfigManager.kt  SharedPreferences：参数（带范围钳位）、界面主题、setWallpaper / setVideoWallpaper、监听器（壁纸服务实时同步靠它）
│   ├── diag/                    诊断报告和问题反馈（§5.5）
│   │   ├── DiagLog.kt / LogFile.kt      日志：logcat + filesDir/logs/app.log（512 KB 轮换），后台线程写
│   │   ├── CrashHandler.kt / CrashCheck.kt / CrashPrompt.kt   Java 层崩溃标记、闪退判断（纯函数）、启动时检查
│   │   ├── WebViewDiag.kt               两个 WebView 的控制台输出、渲染进程退出记进日志
│   │   ├── ReportText.kt / ReportCollector.kt   报告拼装和纯文本处理（有测试）、收集各节
│   │   ├── DiagPrefs.kt                 上次检查闪退的时间、页面报上来的显卡信息
│   │   └── DiagnosticsActivity.kt       不带 WebView 的"正在生成"小界面：分享 / GitHub
│   ├── depth/
│   │   ├── DepthProcessing.kt   深度图数值处理（纯函数）— 移植自桌面 src/depth/processing.js，结果逐值一致
│   │   └── DepthEstimator.kt    解码（大图降采样）→ 518×518 → ONNX → 后处理 → depth_<时间戳>.png，分阶段报进度
│   ├── ui/AppBridge.kt          主界面 JS 桥：选图 / 导入视频 / 裁剪 / 生成 / 应用壁纸 / 状态，文件名校验
│   ├── ui/WebViewSetup.kt       WebViewAssetLoader：/assets/ → assets，/local/ → filesDir；视频走 RangedFile
│   ├── ui/RangedFile.kt         本地视频的分段读取（Range → 206），流的约定见文件头
│   ├── util/SensorHelper.kt     重力传感器：节流 + 去抖，死区 / 最大倾斜每次读配置，pushLatest
│   ├── util/TiltMath.kt         倾斜归一化、TiltDebouncer（纯函数，有测试）
│   ├── util/WallpaperFiles.kt   文件命名（带时间戳）和清理没被引用的旧文件
│   ├── util/VideoImport.kt      导入视频：判断类型、检查大小和空间、带进度复制（纯函数，有测试）
│   └── wallpaper/
│       ├── LiveWallpaperService.kt  壁纸服务：VirtualDisplay + WebView、传感器、配置变化实时推给 JS
│       └── WallpaperBridge.kt       壁纸页 JS 桥（只读配置、日志、isDebug）
└── assets/
    ├── shared/                  主界面预览和壁纸共用
    │   ├── core_engine.js       渲染引擎：视差滤镜、Cover、空闲停帧、帧率上限 60、WebGL 丢失恢复；图片和视频都由一个 source 对象描述
    │   ├── video-source.js      视频 → Pixi 纹理（播放、逐帧更新、释放），取一帧
    │   ├── shaders.js           视差着色器（节选自桌面 renderer/shaders.js）
    │   ├── parallax-math.js     Cover 映射、视差公式（复制自桌面）
    │   ├── frame-pacing.js      空闲停帧判断（复制自桌面）
    │   ├── config-sync.js       配置节流保存（复制自桌面）
    │   ├── config.js            默认参数
    │   └── image_loader.js      图片加载、占位深度图
    ├── ui/tokens.css            配色（夜间 / 日间）、基础控件 — 复制自桌面 ui/tokens.css，和桌面的不同写在文件头
    ├── ui/icons.js              Lucide 图标雪碧图 + 滑块填充（基于桌面 ui/icons.js，只留用到的）
    ├── ui/fonts/                思源宋体（按字切片）、Saira 和许可证 — 复制自桌面 ui/fonts/
    ├── ui/icon.svg              软件图标（K 字）— 复制自桌面 assets/icon.svg
    ├── app/                     主界面
    │   ├── app.html / app.css   结构和布局（三个页签 + 裁剪 + 提示条），外观照桌面 settings/settings.css
    │   ├── compat.js / compat.css   老 WebView 兼容：<head> 里检测 flex gap、:focus-visible，不支持时加类名补退路（§5.4）
    │   ├── theme.js             界面主题：<head> 里同步执行，首次绘制前写 <html data-theme>
    │   ├── bridge.js            包装 AppBridge；浏览器里用假实现
    │   ├── main.js              共享状态（applied / selected）、事件、页面注册
    │   ├── shell.js / controls.js   页签、提示条 / 滑块、分段按钮
    │   ├── preview.js           实时预览（陀螺仪 + 手指），在两个页签之间挪画布
    │   ├── cropper.js           裁剪（单指移动、双指缩放、比例锁定为屏幕）
    │   └── wallpaper-page.js / parallax-page.js / system-page.js
    ├── wallpaper/               壁纸服务里的页面（wallpaper.html、wallpaper_render.js、pixi.min.js）
    └── models/                  ONNX 模型（不进 git）
app/src/main/res/                名字（strings.xml）、启动图标（drawable/ic_launcher_*，K 字取自桌面 assets/icon.svg）、
                                 启动底色（values/ 夜间、values-notnight-v31/ 日间）
dev/                             浏览器开发预览用的示例图、深度图、示例视频、静态服务器 serve.py，模拟老 WebView 的 old-webview.js
docs/install/                    给用户的一页安装说明：install-guide.html 是源文件，python docs/install/export.py 用 Edge 无头模式导出
                                 PDF 和长图。故意不写版本号和 SHA-256，发版不用改；App 按钮文字、下载地址、网盘文件夹名变了才要改并重新导出
docs/superpowers/                设计文档和实施计划
```

**和桌面同步的文件**（文件头有来源注释，改一边要改另一边）：`shared/parallax-math.js`、`frame-pacing.js`、`config-sync.js`（内容逐字复制，只多一行注释；桌面有的文件是 CRLF，核对用 `diff --strip-trailing-cr`）、`shared/shaders.js`（节选；裁剪的做法和桌面不同，见 §5.6）、`DepthProcessing.kt`（移植，测试里的 Pillow 对照数据也来自桌面）。`ui/tokens.css`（复制后改了主题选择器、触控尺寸、字体和悬停，见文件头）、`ui/fonts/`、`ui/icon.svg`（原样复制）、`res/drawable/ic_launcher_foreground.xml`（路径取自桌面 `assets/icon.svg`）；`ui/icons.js`、`app/app.css` 是照桌面改的。夜间 / 日间的 `--ink`、`--bg` 还写在 `res/values*/colors.xml` 和 `MainActivity` 里，改色要几处一起改。

## 4. 核心流程

- **选择和应用分开**：选图（复制成 `pick_*`）→ 裁剪（存成 `wp_*.jpg`，删 pick）都只改界面里的"选中"状态；点主按钮才写配置 `currentImage` / `depthFile`。主按钮只有一个（2026-12-23 起，之前"生成深度图"和"应用壁纸"是两个，用户反馈生成完常忘记点应用）：要生成时是"生成并应用"，生成好自动应用；深度图已经有了、只是没应用时是"应用壁纸"；正在用的图也能"重新生成并应用"。判断在 `wallpaper-page.js` 的 `nextStep()`。生成完预览不自动切到深度图（和桌面不同，用户要求）。生成期间切到后台、本应用又还不是壁纸时，等回到前台再打开系统页面（系统不让后台应用跳页面）。本应用已是壁纸时壁纸服务监听到配置变化马上热替换；不是时跳到本应用的动态壁纸预览页。App 启动时、每次导入新图片或视频后，删掉没用到的旧图片、旧视频和深度图。
- **桌面壁纸不跟手指**：壁纸只跟陀螺仪和桌面左右滑页（`onOffsetsChanged`）。1.2.0 及以前壁纸服务开着触摸事件，把手指位置当倾斜推给画面，桌面上点图标、点空白处壁纸都会跳（2026-11-29 去掉，连同 `SensorHelper.pushLatest` 和 JS 里没生效的 `setupTouchFallback`）。App 里预览的"按住拖动"是另一回事，保留。真机（小米 24129PN74C，正式密钥签名覆盖安装）：手机平放在桌面上点击，壁纸进程 0 帧；拿起来倾斜正常渲染。测法：`adb shell dumpsys gfxinfo com.wallpaper.live3d` 的 `Total frames rendered` 当帧计数（静止时不变），`dumpsys input` 的 `RecentQueue` 看最近触摸的时间（`age`）；Git Bash 里调 `adb shell getevent ... /dev/input/...` 要先 `export MSYS_NO_PATHCONV=1`，不然路径会被改写。
- **参数同步**：视差页拖滑块 → 预览马上变 + 节流保存 → 壁纸服务的 SharedPreferences 监听器把强度 / 跟手程度 / 对焦深度推给壁纸页；静止范围 / 最大倾斜由 SensorHelper 每次事件读配置。壁纸不可见期间的变化在变可见时补推。
- **空闲停帧**：传感器去抖（变化 < 0.01 不推），引擎在倾斜收敛后再过 30 帧停 ticker，有新输入、参数变化、换图、resume 时唤醒。
- **生命周期**：`MainActivity.onStop` 销毁 Pixi 释放显存，回前台时 `window.onAppResume()` → 页面重建预览、刷新状态。壁纸服务暂停时**不能**调 `WebView.pauseTimers()`（进程全局，会冻住 App 页面的定时器）。

## 5. 1.1.0 这一轮（2026-10-29）

设计：[docs/superpowers/specs/2026-10-29-phone-depth-ui-idle-design.md](docs/superpowers/specs/2026-10-29-phone-depth-ui-idle-design.md)；计划：[docs/superpowers/plans/2026-10-29-phone-depth-ui-idle.md](docs/superpowers/plans/2026-10-29-phone-depth-ui-idle.md)。

- 修割裂：渲染换成桌面的 2.5D 视差着色器（对焦深度、软截断、highp）；深度图后处理换成桌面的"近处外扩 + 高斯"，输出最长边 1920。去掉了 JS 端质量很差的传统算法降级。
- 新界面：底部"壁纸 / 视差 / 设置"三个页签，手机形状的实时预览（陀螺仪驱动），生成进度，"原图 | 深度图"切换，边缘平滑、对焦深度滑块，提示条代替 alert。
- 空闲停帧 + 帧率上限 60 + 传感器去抖。
- 调参数、换壁纸后桌面壁纸实时同步；应用壁纸直达本应用的动态壁纸预览页。
- 删掉了不再使用的深度缓存索引（`DepthCacheManager`）。
- 整分支审查后修了：静止范围 = 最大倾斜时算出 NaN（壁纸黑屏且满帧）、取消裁剪后预览空白、后台完成深度图时在后台重建渲染引擎、裁剪输出最长边限制 4096 和占位深度图缩小、在系统预览页退出后壁纸页按钮可直接重新设置。

验证：单元测试 32 个全过（DepthProcessing 对照桌面 Pillow 数据、倾斜归一化和去抖、配置钳位、文件清理）；浏览器里走过主界面全部流程和停帧逻辑。**真机（2026-10-29，小米 24129PN74C / Android 16 / WebView 156）**：第一次装上去所有按钮都没反应——`ConfigManager.getAll()` 在 `JSONObject().apply {}` 里写的 `getString` 调到了 `JSONObject.getString`，启动时抛异常，页面脚本整个没跑起来（已修，`ConfigManagerTest.getAll_*` 覆盖）。修好后通过 WebView 远程调试在手机页面里点过：页签切换、原图 / 深度图切换、重新生成深度图（新算法，约 1 秒出结果）都正常，静止时预览 0 帧。小米默认不允许 adb 模拟点击，自动测试走的是 WebView 调试协议。第二个问题：在小米上"设为桌面壁纸"没反应——澎湃 OS 的系统动态壁纸选择器 `LiveWallpaperChange`（`ACTION_CHANGE_LIVE_WALLPAPER`）对第三方壁纸检查小米自定义 AppOp 10045，默认不允许，打一行 `No permission to change wall paper` 就关掉，启动本身是成功的，代码里的降级接不住。现在小米上改为打开动态壁纸列表（`ACTION_LIVE_WALLPAPER_CHOOSER`，不查这个权限）并用 Toast 提示选哪个（`util/WallpaperPicker.kt`）。设成壁纸后 logcat 里静止时 `fps=0`、动起来约 55 帧。下面的清单里 1~6 还要人在手机上设成壁纸后看：

1. 同一张图用新算法重新生成后，前后左右倾斜：主体轮廓不撕，没有明显拉丝（和旧版对比）。
2. 陀螺仪方向和手感跟旧版一样（方向是按旧 DisplacementFilter 推导的）。
3. 平放 3 秒后壁纸停帧（logcat `fps=0`），拿起来马上跟上。
4. 选新图、裁剪、生成深度图过程中桌面壁纸不变；点"应用壁纸"后回到桌面已经换了。
5. 在视差页调参数后回到桌面，壁纸已经按新参数动。
6. 本应用还不是壁纸时，"应用壁纸"直接进入本应用的动态壁纸预览页。
7. 从后台回到 App，预览正常显示。
8. 小米手机上提示出现，电池优化跳转可用。

## 5.1 恢复原来的壁纸（2026-10-29）

- 设置页"恢复原来的壁纸"：只在本应用是当前桌面壁纸时可点，点了打开系统的壁纸设置，让用户自己选回原来的壁纸（`MainActivity.openSystemWallpaperSettings`、`WallpaperPicker.systemSettingsRoutes`）。
  - 小米：`theme://zhuti.xiaomi.com/personalize`（主题应用对外开放的链接，打开"系统个性化"页）；打不开再退到下面的标准方式。
  - 其他手机：安卓标准的 `Intent.ACTION_SET_WALLPAPER`，各品牌打开自己的壁纸设置（Pixel 是"壁纸与风格"，三星是壁纸设置，华为 / OPPO / vivo 一般是主题或壁纸应用）；有多个应用能处理时系统先弹列表让用户选。只在小米上实测过。
- 为什么不能自动换回：安卓 13 起普通应用读不到当前壁纸的图片（真机实测 `getWallpaperFile` / `getDrawable` 抛 SecurityException，要"所有文件访问"权限，用户不要额外权限）；小米的静态壁纸服务也不在可选的动态壁纸列表里。
- 走过的弯路：第一版有"恢复系统默认壁纸"，用户以为是恢复自己的壁纸，结果换成了小米默认图；第二版改成"设之前从相册备份原图、之后一键换回"，用户觉得流程不好用。都已去掉，第二版留在手机里的备份照片启动时会删掉。

## 5.2 同步桌面的光线步进视差（2026-10-30）

桌面版把视差改成光线步进、边缘平滑默认值从 8 改成 5（桌面 `PROJECT_NOTES.md` §9 阶段 8，提交 `86eebac`），这里跟着同步：
- 着色器：每个像素从最近一层往最远一层找第一个碰到的表面，前景挪动时盖住背景，不再被拉扯、对折出重影。`shared/shaders.js` 重新从桌面节选，`shared/parallax-math.js` 逐字复制（多了 JS 版 `rayMarchUV`，桌面有单元测试，这里只是带着）。
- `core_engine.js`：滤镜加 `uDepthSize`（深度图像素尺寸，决定走几步），深度图关掉 mipmap（循环里读纹理算不出 mipmap 级别）。"深度图"视图也走同一个着色器。
- 边缘平滑默认 5：`ConfigManager`、`shared/config.js`、视差页"恢复推荐值"、滑块初始值、`DepthProcessing.DEFAULT_BLUR`、浏览器预览的假数据。旧版本"恢复推荐值"会把 8 存进 SharedPreferences，所以没有 `blurRadiusVersion` 标记时存着的 8 读成 5；保存边缘平滑时写上标记，之后用户自己调回 8 不会再被改（`ConfigManagerTest.blur_*`）。滑块下面的说明改成"太小时毛发、胡须这类细的东西容易被切断，太大时主体周围一圈背景会跟着晃"。
- 验证：单元测试 42 个全过，`assembleDebug` 通过；浏览器预览里壁纸页（手机视口、强度 30、倾斜到底）和主界面都正常渲染，没有报错。**没上真机**（当时没连手机）。
- 要在真机上看的：①性能——每个像素最多读约 47 次深度图（原来 2 次），默认强度 10 时约 20 次；手机 GPU 比电脑弱，倾斜时看 logcat 帧数有没有明显掉（原来约 55 帧）。②前景边缘：同一张图按 5 重新生成深度图后倾斜到底，主体不该再有对折出的重影。已经生成过的深度图还是旧值，要重新生成才换。

## 5.3 方舟风格界面、夜间 / 日间主题、改名 Kirie 壁纸（2026-11-24）

目标：手机和桌面看起来是同一个软件（设计 `docs/superpowers/specs/2026-11-24-ark-ui-kirie-design.md`，计划 `docs/superpowers/plans/2026-11-24-ark-ui-kirie.md`）。桌面后来加的功能（元素、天气、视频特效、唱片机等）不跟。
- **界面**：`ui/tokens.css` 换成桌面那份（用户个人 skill `ark-style-ui` 的色值：黑白灰 + 青色，直角，色条加细框，黑白反转），按手指放大（按钮 44px、分段 36px、滑块竖条 10×24）。悬停样式收进 `@media (hover: hover)`，不然手机上点完按钮会一直停在悬停色。`app.css` 照桌面组件改：壁纸页顶栏是桌面标题栏的样子（K 图标 + Kirie + "互动 3D 壁纸"），视差 / 设置页是"8px 色条 + 宋体 + 英文小字"的页面标题，分组标题 4px 色条，预览四角 L 形细线，"应用壁纸"和裁剪"确认"是黑白反转按钮，小米提示用警示斜纹，提示条是实底加左边色条，页签栏选中项顶边一条主色。压在图片上的东西（预览提示、裁剪框）固定用夜间颜色。
- **主题**：设置页最上面"界面主题"：夜间（默认）/ 日间 / 跟随系统，存在配置 `theme`。`app/theme.js` 在 `<head>` 里读 `AppBridge.getConfig()` 和 `getPlatformInfo().systemDark`，首次绘制前写好 `<html data-theme>`；点了马上换，不重新加载页面。原生层 `MainActivity.applyTheme()` 换状态栏 / 导航栏图标深浅、根布局和 WebView 底色；清单 `configChanges` 加了 `uiMode`，系统切深浅时不重建 Activity，`onConfigurationChanged` 里调 `window.onSystemThemeChange(dark)`。`systemDark` 读 `Resources.getSystem()`，不受应用自己的深浅影响。
- **启动底色**：`values/colors.xml` 一律夜间，`values-notnight-v31/colors.xml` 放日间；Android 12 起 `UiModeManager.setApplicationNightMode` 把用户选的主题告诉系统（系统会记着），启动画面按它挑。Android 12 以下启动画面只能跟系统深浅，默认主题是夜间，所以那里一律夜间（选了日间的人启动那一下是深色）。
- **名字和图标**：`app_name` = Kirie 壁纸，壁纸说明"互动 3D 视差动态壁纸"，删了没用的旧字符串和颜色。自适应图标：底色 `#0f0f10`，前景是桌面 `assets/icon.svg` 的三个 K（路径原样，缩放 50/212 放进 66dp 安全区）。包名 `com.wallpaper.live3d`、prefs 文件名都没改（改包名等于换一个应用，已装的会丢设置）。
- `AppBridge.setTheme(value)` 返回系统当前是不是深色：主题强制成夜间 / 日间时系统切深浅不会触发 `onConfigurationChanged`，页面里记的系统深浅会过期，改选"跟随系统"时用返回值。
- **真机（2026-11-24，小米 24129PN74C / Android 16 / WebView 157）**：三个页面夜间、日间都正常，宋体和 Saira 都加载了；切主题不重新加载页面（选中的图还在），日间时状态栏 / 导航栏图标变深色、底色是日间 `--ink`；"跟随系统"时 `adb shell cmd uimode night no|yes` 界面马上跟着变。从"日间"切到"跟随系统"（系统深色）时 `setTheme` 返回的 `systemDark` 是应用自己被强制的浅色（`Resources.getSystem()` 带着应用自己的深浅），约 10ms 后 `onConfigurationChanged` 把它纠正成深色，肉眼看不出。冷启动：选日间时小米开应用动画里的窗口是浅色、选夜间是深色。应用详情和系统动态壁纸列表里都是"Kirie 壁纸"和 K 图标。没测：设成桌面壁纸后的视差手感（这轮没动渲染）。测试方法：`adb forward tcp:9333 localabstract:webview_devtools_remote_<pid>` 后用 DevTools 协议的 `Runtime.evaluate` 点页面（小米默认不让 adb 模拟点击）。

## 5.4 老 WebView 上布局错乱、点不到按钮（2026-12-04）

用户在 vivo 手机上报：点不到"选择图片"、页面滑不动、界面看着不对（截图：预览只剩一条竖线，"选择图片""生成深度图"压在页签栏下面，深度图状态那一行是空的）。国内不少手机没有 Google Play，系统 WebView 停在出厂版本。从截图推断那台的 WebView 低于 Chromium 84（flex 的 gap 没生效、点过的页签有一圈老式橙色焦点框），具体版本不知道。
- **原因**：
  - `.page` 用 `inset: 0`（Chromium 87）：老版本不认识，页面不再被限高，`overflow-y: auto` 失效所以滑不动；内容一直往下画到页签栏底下，页签按钮（`position: relative`）叠在上面，点"选择图片"点到的是页签。
  - 预览用 `aspect-ratio`（88）定宽：不认识时宽度是 0，只剩左右两条边框，看着像一条竖线。
  - `replaceChildren()`（86）：壁纸页 `render()` 画深度图状态时就抛异常，页面初始化断在中间；点"生成深度图"也是先 `render()` 再调 `Bridge.generateDepth`，所以**深度图根本生成不了**；提示条也用它，一个都弹不出来。
  - 次要的：flex 的 `gap`（84）没有，图标和文字挤在一起；`:focus-visible`（86）不认识，点过的按钮留一圈橙框；`color-mix()`（111）不认识，状态标签没有淡色底。裁剪界面的 `#crop-overlay` 也用了 `inset`，在那台手机上同样会铺不满。
- **改法**：`inset` / `*-inline` / `*-block` 换成四边分开写；预览宽度改成 `calc(高 × --screen-aspect)`；`replaceChildren` 换成 `Controls.setChildren`。flex gap、`:focus-visible` 由 `app/compat.js` 在 `<head>` 里检测，不支持就在 `<html>` 上加 `no-flex-gap` / `no-focus-visible`，`app/compat.css` 按类名用外边距补间距、去掉焦点框；`color-mix()` 用 `@supports not` 给状态标签补一层 12% 同色底。新 WebView 上这些都不生效，界面和原来一样。`ui/tokens.css` 开关的 `inset` 也换了（文件头记了和桌面的这处不同）。
- **防回退**：`OldWebViewCompatTest` 扫 `assets` 下的 CSS / JS，拦 Chromium 71 以后才有、又没有退路的写法（`inset`、`aspect-ratio`、逻辑属性、`clamp()`、`dvh`、`:is()`、`replaceChildren`、`?.`、`??`、`.at()` 等）。从桌面版搬样式和脚本过来时最容易带进来。
- 设置页"设备"那一行后面加了 WebView 大版本（`navigator.userAgent` 里的 `Chrome/xx`），以后再有人报界面问题，截图里就能看到。
- **验证**：单元测试 50 个全过，`assembleDebug` 通过。浏览器里用 `dev/old-webview.js` 模拟老 WebView：修之前的画面和用户截图一致（预览一条竖线、按钮在页签栏下、点"选择图片"命中页签、控制台 `replaceChildren is not a function`）；修之后预览 175×380 和新版一样，能滚到底，点"选择图片" → 裁剪 → 确认 → 生成深度图（有进度）→ 提示条都正常，视差页、设置页的间距也补回来了。新 WebView 上界面和原来一致，没有加兼容类名。**没在真机老 WebView 上测过**（本机没有老版本模拟器镜像，也没有那台 vivo）。
- 没覆盖到的：WebView 低于 71 时 Pixi 加载就会报错（预览和桌面壁纸都是黑的），这里没处理；老版本的 WebGL 差异也模拟不了。

## 5.5 诊断报告和问题反馈（2026-12-05）

照桌面版的"问题反馈"给手机加一套。设计 `docs/superpowers/specs/2026-12-04-diagnostics-design.md`，计划 `docs/superpowers/plans/2026-12-05-diagnostics.md`。用户定的：只在闪退后主动问。
- **日志**：`DiagLog` 同时写 logcat 和 `filesDir/logs/app.log`（512 KB 换成 `app.old.log`，每条最多 4000 字），后台单线程写，出错就丢。原来的 `android.util.Log` 全换成了它，以后新加日志也用它。两个 WebView 的 `onConsoleMessage`（含未捕获的 JS 异常）记成 `[MainUI]` / `[WallpaperJS]`，warn / error 带文件名和行号；`onRenderProcessGone` 记一行后返回 false（App 照旧跟着退出）。每次进程启动写一行 `===== 进程启动 … =====`。
- **闪退后问**：`Application` 里装的崩溃处理同步写堆栈、留 `logs/crash_pending` 标记；Android 11 起再看系统的进程退出记录（崩溃、底层崩溃、应用无响应）。`MainActivity` 启动时判断，弹系统对话框问一次；检查完就把"上次检查时间"（prefs `diagnostics`）更新成现在。第一次装上带这个功能的版本时不为以前的闪退弹。被系统杀后台、用户划掉不弹，只写进报告。
- **报告**：`cacheDir/reports/Kirie-诊断报告-<时间>.txt`，UTF-8 带 BOM、CRLF，只留 3 份。内容：基本信息（含厂商系统版本，读 `getprop`）、WebView、显卡（页面初始化渲染引擎时通过 `window.onGpuInfo` → 桥存进 prefs，界面坏了以后也有上次的值）、屏幕、内存和存储、壁纸状态（含当前桌面应用，清单里加了 `<queries>`）、配置、最近 10 次退出记录（ANR 带 trace 前 200 行）、最近 30 条警告和错误、日志最后 1500 行、本进程 logcat 最后 1000 行。每节单独兜住异常，失败写"读取失败"。
- **入口**：设置页"问题反馈"两行（生成诊断报告 / 到 GitHub 反馈）、长按桌面图标的快捷菜单（`res/xml/shortcuts.xml`，Android 7.1 起）、闪退对话框。都是启动 `DiagnosticsActivity`（透明底的小卡片"正在生成诊断报告…"，不带 WebView），好了弹分享面板（`FileProvider`，authority `<包名>.diagnostics`）或另存到"下载/Kirie"（Android 10 起）再打开 GitHub 新建 issue 页面（地址 ≤ 6000 字符，正文带基本信息和最近 5 条错误）。
- **测法**：单元测试覆盖日志文件、闪退判断、报告拼装、GitHub 地址、厂商系统识别（`diag/` 下 3 个测试类，22 个）。浏览器开发预览里设置页两个按钮只弹"（预览）"提示条，主界面加载后控制台有 `[Bridge] reportGpu`。真机上要看：设置页两个按钮、分享到微信、GitHub 页面、长按图标入口；调试版里故意抛异常或让页面报错，重开后对话框只出现一次，报告里有那条堆栈和那行 JS 报错。
- **真机（2026-12-05，小米 24129PN74C / HyperOS OS3.0 / Android 16 / WebView 158，正式密钥签名覆盖安装，数据保留）**：长按图标的快捷方式已注册（`adb shell cmd shortcut get-shortcuts --user 0 com.wallpaper.live3d`）；装上后第一次打开不弹对话框；`am start -n com.wallpaper.live3d/.diag.DiagnosticsActivity --es mode share|github` 两种模式都正常：分享面板里是"Kirie-诊断报告-…txt"，GitHub 模式另存到 `/sdcard/Download/Kirie/` 并打开浏览器（手机浏览器没登录 GitHub 时先跳登录页）。拉回来的报告带 BOM、全是 CRLF，各节都读到了（HyperOS OS3.0、Adreno 830、桌面应用 com.miui.home、退出记录、本进程 logcat）。`adb shell am crash com.wallpaper.live3d` 在这台手机上是让 WebView 渲染进程崩溃：日志记了"WebView 渲染进程退出：崩溃"，系统退出记录是"底层崩溃"，再打开 App 弹对话框；强行停止后再打开不再弹。真机测试时发现时区写成了 `America/Toronto`（能看出城市），改成只写 UTC 偏移。小米不让 adb 模拟点击，设置页两个按钮、长按图标、对话框按钮、分享到微信、GitHub 登录后的页面由用户手动测过，都正常；Java 层崩溃那条路（`[Crash]` 堆栈 + 标记）在正式版上没法用 adb 触发，没测到。
- `adb` 在 Git Bash 里访问 `/sdcard/...` 要先 `export MSYS_NO_PATHCONV=1`。

## 5.6 视频壁纸（2026-12-23）

照桌面版的视频壁纸给手机加一套。设计 `docs/superpowers/specs/2026-12-23-video-wallpaper-design.md`，计划 `docs/superpowers/plans/2026-12-23-video-wallpaper.md`。
- **流程**：同一个按钮选图片或视频 → 视频复制成 `vid_<时间戳>.<扩展名>`（显示进度；超过 2 GB、复制后剩不到 200 MB 时拒绝）→ 取时长 30% 处一帧进裁剪界面，只记区域、不重新编码 → 选效果 → 应用。
- **三种效果**：不动（默认）、3D 视差（取裁剪后的那一帧存成 `frame_*.jpg` 生成深度图，整段共用，用完删）、整体平移（画面放大一点留余量，倾斜和桌面滑页合起来限制在 ±1）。后两者公式就是桌面的 `motionParams` / `panCover`。
- **和桌面不同的**：①视频复制进 App（系统给的读取授权重启就没了）；②一直静音（有声播放会抢音频焦点，打断用户听歌）；③没有"我的壁纸"列表；④裁剪：桌面在整幅画面的坐标里算，这里视差全在裁剪后的坐标里算，取色时才用 `uImageScale` / `uImageOffset` 换回原视频，因为竖屏裁横屏视频只留约 1/4 宽，整幅生成的深度图会太粗。
- **分段读取**：`WebViewAssetLoader` 不管 Range，一律回 200，视频就不能跳转和循环，所以 `vid_*` 由 `RangedFile` 回 206。WebView 会**自己**按起点跳过前面的字节，流要从文件开头给、在终点结束，不要自己先跳、也不要写 Content-Length（查 Chromium 源码得出，2018 年版和现在的一致）。
- **画面更新**：引擎停帧时，视频每出一帧（`requestVideoFrameCallback`）画一次；Chromium 83 以前没有这个接口，退回看播放位置，至少走 0.03 秒才画（`currentTime` 每次屏幕刷新都变，不限制会按屏幕刷新率重画）。
- **省电**：看不见时视频暂停；设置页上预览也暂停；`onStop` 销毁时释放解码器。老 WebView（Chromium 74 的源码如此）有视频在播就让屏幕常亮，壁纸的 WebView 忽略 `setKeepScreenOn`。停在桌面时视频一直在播，比图片（0 帧）费电。
- **出错**：放不了的视频导入时就提示换格式并删掉；播放中途出错或初始化失败，下次变可见时重新加载一次。`CoreEngine.load` 加了序号保护，快速连续换壁纸时过时的加载会作废。
- **验证**：单元测试 96 个全过，`assembleDebug` 通过；浏览器（Edge 无头模式）里测了：循环、暂停 / 恢复、三种效果、平移到底不露边（去掉余量会拉伸 93 列，能查出来）、图片静止仍是 0 帧、来回切换只剩一个视频、WebGL 丢失恢复、切后台、取消裁剪、放不了和太大的视频、竖拍（带旋转标记）的视频、没有 `requestVideoFrameCallback` 的情况。
- **真机（2026-12-23，小米 24129PN74C / 澎湃 OS 4.0 / Android 17 / WebView 159，单独包名的测试版）**：①导入（进度到 100%）、取帧、裁剪、循环播放都正常，竖拍 1080p 方向对，稳定 30 帧；4K60 HEVC HDR（HLG）能放，桌面上约 56 帧，个别帧丢掉；②「生成并应用」从点下去到应用好约 1.5～2.5 秒，视图留在原图；③在 App 里时桌面那边的视频暂停（0 帧），回桌面接着放；锁屏时 0 帧、不解码，解锁后 1 秒内继续；④没有让屏幕常亮的锁；⑤放不了的文件提示换格式；导入到一半切出去，回来再弹裁剪，不会误报超时；⑥桌面上播放时占用（单个核算 100%）：1080p30 加 3D 视差约 46% + 网页渲染进程 26%，4K60 约 65% + 37%。
- **真机测出来修掉的**：手机上 `seeked` 事件比新画面早十来毫秒，马上取帧拿到的是视频开头那一帧（裁剪界面和深度图都会用错画面）。现在跳转后等 `requestVideoFrameCallback` 报上那个位置的画面再取，最多等 0.5 秒（`VideoSource` 的 `seek`）。电脑上的 Edge 不会出现这个问题，要在真机上才看得到。
- **还没测的**：长时间播放的发热和耗电；HDR 视频的颜色和相册里比差多少；老 WebView 的真机。
- **真机测试时要注意**：连着 DevTools 调试时 WebView 会让屏幕常亮，查 `mHoldScreenWindow` 前先断开；`am force-stop` 会让系统把壁纸换回默认的；页面在后台时定时器会被冻住，采样要在电脑这边计时。

## 6. 已知但没做

- 模型在 assets 和 `filesDir/models/` 各存一份（每次初始化还会重新复制），首次生成慢、多占约 100MB。
- 默认视差强度 10、去抖阈值 0.01、桌面滑动偏移权重 0.33 是按桌面和推算定的，真机手感不对再调。
- 审查时记下、没修的小问题：`SensorHelper.start()` 不重置去抖基准（壁纸页重新加载后手机静止时画面停在中间，动一下就好）；`resizeRgb8` 多复制一份 RGB；缺少后处理随机输入的桌面逐值对照测试；回前台时即使引擎还在也会重新上传纹理；裁剪框四角看起来能拖其实不能。
- 旧代码就有、这轮没碰：选图片在主线程复制（云端大图可能卡顿；视频在后台复制）；不支持 HEIC；没有处理 WebView 渲染进程崩溃（`onRenderProcessGone`）。
- 启动图标只有 `mipmap-anydpi-v26`（自适应图标），minSdk 24，Android 7.x 的手机上没有对应图标（一直如此）。
- 老 WebView（Chromium 105 以前）不认识 `:has()`：`.chip:has(svg.i)` 失效，带图标的状态标签会同时显示小方点（现在没有带图标的标签）。悬停用的几个 `color-mix()` 变量在老版本上是透明的（手机上不触发悬停）。
- 悬浮窗权限相关的旧代码（`SYSTEM_ALERT_WINDOW`、`requestOverlayPermission`）界面上没有入口，没动。

## 7. 发布

安装包放在本仓库的 GitHub Release，用户在手机浏览器里下载 `Kirie-<版本>.apk` 安装（和桌面版一样走 GitHub，不上应用商店）。

**已发布**：
- v1.4.0（2026-12-23，versionCode 6，加视频壁纸，见 §5.6；「生成深度图」和「应用壁纸」合并成一个按钮，见 §4；tag 指向合并 `release/1.4.0` 的提交，`Kirie-1.4.0.apk` 136,976,421 字节，SHA-256 `65e9fc86…f7cd891e`，签名证书和 1.3.0 相同）。在小米 24129PN74C 上覆盖安装 1.3.0 测过：图片和深度图都保留，不误弹闪退对话框；用系统选择器选视频、裁剪、三种效果、生成并应用、设成桌面壁纸都正常，没有崩溃。
- v1.3.0（2026-12-05，versionCode 5，修老 WebView 上界面错乱、点不到按钮，见 §5.4；加诊断报告和问题反馈，见 §5.5；tag 指向合并 `release/1.3.0` 的提交，`Kirie-1.3.0.apk` 136,927,758 字节，SHA-256 `25e4a67e…a985e2e7`，签名证书和 1.2.1 相同）。在小米 24129PN74C 上覆盖安装测过：设置、图片、深度图都保留，打开时不误弹闪退对话框。README 的系统要求从 WebView 111 改成 71。
- v1.2.1（2026-11-29，versionCode 4，修桌面上点屏幕时壁纸跟着手指动，见 §4；tag 指向合并 `release/1.2.1` 的提交，`Kirie-1.2.1.apk` 136,897,541 字节，SHA-256 `c63d6943…3df7103b`）。在小米 24129PN74C 上覆盖安装 1.2.0 测过：设置、图片、深度图都保留，桌面壁纸自己重新起来并正常显示；点屏幕不动、倾斜正常是用同样代码（版本号还是 1.2.0 的正式包）测的。这版只动了壁纸服务，没有重走选图到设壁纸的整套流程。
- v1.2.0（2026-11-28，安卓版第一次发布，tag 指向 `470a3b2`，`Kirie-1.2.0.apk` 136,898,185 字节，SHA-256 `799ea6c5…7e612b0`）。正式签名的包在小米 24129PN74C 上卸载旧版后全新安装测过：选图裁剪、生成深度图、调参数、设成桌面壁纸都正常。

说明的原稿在本机 `dist/release-notes-<版本>.md`（不进 git，发布页上有全文）。

- **签名**：正式版用用户自己的密钥（`keytool` 建的 `.jks`，别名 `kirie`），路径和密码写在仓库根目录的 `keystore.properties`（不进 git，格式见 `keystore.properties.example`）。**密钥和密码丢了，用户就没法覆盖升级**（只能卸载重装，设置和图片会丢），要备份。没有 `keystore.properties` 时正式版不签名，不会悄悄用调试密钥。
- **调试版和正式版签名不同**：装过调试版的手机要先卸载才能装正式版（反过来也一样）。
- **先试正式版**：`./gradlew assembleRelease -PdebugSignRelease` 用调试密钥签，能覆盖安装调试版、不丢数据，用来在真机上测 R8 压缩后的包；这个包开着 WebView 远程调试（`BuildConfig.WEBVIEW_DEBUG`，可以用 DevTools 协议操作页面），不能发布。正式密钥签的包关着远程调试。1.2.0 用它在小米 24129PN74C 上测过：页面和桥接、生成深度图（ONNX，约 2 秒）、切主题、预览渲染都正常。
- **包的大小**：只带 `arm64-v8a` 和 `armeabi-v7a`（`ndk.abiFilters`），不带 x86 / x86_64（ONNX Runtime 每份约 18MB）。1.2.0 约 137MB，其中模型 101MB。装好后模型还会复制一份到 `filesDir`（见 §6），总共占约 300MB。
- **正式版缺模型会直接报错**（`preReleaseBuild` 前检查 `assets/models/depth_anything_v2_small.onnx`）。
- **步骤**：
  1. `app/build.gradle.kts` 改 `versionCode`（每次加 1）和 `versionName`；README、本文件里提到的版本号跟着改。
  2. `./gradlew testDebugUnitTest assembleRelease`，把 `app/build/outputs/apk/release/app-release.apk` 复制成 `dist/Kirie-<版本>.apk`（`dist/` 不进 git）。
  3. 装到手机上走一遍：选图、裁剪、生成并应用、设成桌面壁纸、切主题。
  4. 合并到 `main`、推送，打 tag `v<版本>`，`gh release create v<版本> dist/Kirie-<版本>.apk --title "Kirie 壁纸（安卓）v<版本>" --notes-file <说明>`。说明的格式照桌面版 Release：开头一句介绍、更新内容、功能、安装（含"允许安装未知应用"和小米纯净模式）、系统要求。
