# Kirie 壁纸 · Android 版

**简体中文** | [English](README.en.md)

Kirie（日语"切り絵"，剪纸画）是安卓手机上的伪 3D 视差动态壁纸：选一张图片（或一个视频），手机本地用 AI 生成深度图，倾斜手机时画面按远近错开，像透过窗户看一个立体场景。

电脑版（Windows）在 [interactive-desktop-wallpaper](https://github.com/ZihengMiao-Colin/interactive-desktop-wallpaper)，手机版的视差着色器和深度图算法都移植自那边，界面也是同一套样式。

## 功能

- **深度视差壁纸**：Depth Anything V2 在手机本地生成深度图（不联网），自定义着色器按深度偏移画面。可调视差强度、跟手程度、对焦深度、边缘平滑。
  - 深度图把近处物体的轮廓先向外扩再平滑，倾斜时主体边缘保持完整，拉伸落在背景上，不容易出现割裂。
- **视频壁纸**：手机里的视频循环播放做壁纸，先裁出要显示的部分，再选效果：不动、3D 视差（取视频里的一帧生成深度图，整段共用，镜头固定的视频效果最好）、整体平移（整个画面跟着倾斜移动）。没有声音，单个视频不超过 2 GB。
- **陀螺仪驱动**：倾斜手机产生视差，另外叠加桌面左右滑动的偏移；可调"静止范围"（防手抖）和"最大倾斜"。
- **App 内实时预览**：手机形状的预览跟着陀螺仪动，手指按住时改为跟手指；可切换原图 / 深度图。
- **实时同步**：在 App 里调参数、换图后，桌面壁纸马上跟着变。选图、裁剪不会动到正在用的壁纸，点"生成并应用"（或"应用壁纸"）才换。
- **省电**：手机静止、画面停稳后停止渲染（静止时 0 帧），动起来最多 60 帧；壁纸看不见时暂停。视频壁纸在桌面上会一直播放，比图片费电。
- **夜间 / 日间主题**：设置页可选夜间、日间、跟随系统，状态栏和启动画面跟着变。
- **恢复原来的壁纸**：设置页一键打开系统的壁纸设置，选回原来的壁纸（小米打开"系统个性化"页）。
- **小米 / 澎湃 OS 适配**：电池优化引导、锁屏说明、动态壁纸设置入口（见下文"小米手机"）。

## 系统要求

- Android 7.0（API 24）及以上，支持 OpenGL ES 2.0；没有陀螺仪也能用（只是不会随倾斜动）。
- Android System WebView 71 及以上。没有 Google Play 的手机 WebView 常常停在出厂版本，界面对老版本做了兼容（在电脑上模拟测过）。
- 只有安卓版：iPhone 不允许第三方应用做动态壁纸。
- 实测机型：小米 24129PN74C，Android 17（澎湃 OS），WebView 159。其他品牌按安卓标准接口实现，没有实测。

## 安装

1. 在手机浏览器里打开本仓库的 [Releases](https://github.com/ZihengMiao-Colin/interactive-phone-wallpaper/releases) 页面，下载最新的 `Kirie-<版本>.apk`（约 140MB）。
2. 下载完点开安装。第一次安装不是从应用商店来的应用时，系统会提示"允许 浏览器 / 文件管理 安装未知应用"，打开开关后返回继续安装。
3. 装好后桌面上出现"Kirie 壁纸"，用法见下面的"使用"。

国内打不开 GitHub 时，可以从 [123 云盘](https://4007773044.share.123pan.cn/123pan/Utm4wh-eMteA)（不用登录）或 [夸克网盘](https://pan.quark.cn/s/756b9310bd34) 下载，进"手机端（安卓）"文件夹。适合手机上看、可以直接转发的一页说明：[PDF](docs/install/Kirie-手机端安装指导.pdf)、[长图](docs/install/Kirie-手机端安装指导.png)。

- **小米 / 澎湃 OS**：开着"纯净模式"时会拦下不是从应用商店下载的安装包，按提示选择继续安装，或者暂时关掉纯净模式；安装前的安全检测提示也可以继续安装。
- **升级**：直接安装新版本覆盖旧版本，设置和图片都会保留。
- 安装包没有上架应用商店，也没有经过手机厂商的检测，所以会有上面这些提示，这是正常的。

## 构建

需要 Android Studio（或 JDK 17 + Android SDK）。

1. **准备模型**（约 100MB，不在仓库里）：Depth Anything V2 Small 的 fp32 ONNX 模型，放到
   `app/src/main/assets/models/depth_anything_v2_small.onnx`。
   可以直接用电脑版项目根目录的 `depth_anything_v2_small_ir9.onnx`（改名复制过来），或用电脑版的 `export_onnx.py` 导出。
   没有模型也能编译，只是生成深度图时会提示失败。
2. 编译调试版：

```bash
./gradlew assembleDebug
```

3. 装到手机（USB 调试打开）：

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

也可以直接用 Android Studio 打开项目运行。

### 正式版（发布用）

正式版会做代码压缩，只带 arm64 和 32 位 arm 两种处理器的库，要用自己的密钥签名。

1. **建签名密钥**（只建一次，以后每个版本都用它；密钥文件和密码一定要备份，丢了用户就没法直接升级）：

```bash
keytool -genkeypair -v -keystore C:/Users/<你的用户名>/kirie-keys/kirie-release.jks -alias kirie -keyalg RSA -keysize 4096 -validity 36500
```

2. 把 `keystore.properties.example` 复制成 `keystore.properties`，填上密钥文件的路径和密码（这个文件不进仓库）。
3. 改 `app/build.gradle.kts` 里的 `versionCode`（每次加 1）和 `versionName`，然后：

```bash
./gradlew assembleRelease
```

   安装包在 `app/build/outputs/apk/release/app-release.apk`。缺模型时会直接报错。
4. 还没有正式密钥、想先在手机上试正式版时，用 `./gradlew assembleRelease -PdebugSignRelease`：用调试密钥签，能覆盖安装调试版，但不能拿去发布。

## 使用

1. 打开 App，点"选图片或视频"，按屏幕比例裁剪。选的是视频时再选一种效果。
2. 点"生成并应用"，生成深度图大约几秒（第一次要先解压模型，会慢一些），好了自动应用。视频选"不动"或"整体平移"时不用生成，按钮是"应用壁纸"。
3. 第一次用时会打开系统页面，选"Kirie 壁纸"，再点"设置壁纸"。以后换壁纸不用再做这一步。
4. 在"视差"页调强度、跟手程度、对焦深度等，桌面壁纸实时跟着变。
5. 想换回原来的壁纸：在"设置"页点"恢复原来的壁纸"，在打开的系统页面里选回去。

### 遇到问题

在"设置"页的"问题反馈"里点"生成诊断报告"，会生成一个 txt 并弹出分享面板，用微信、QQ 发给开发者就行；也可以点"到 GitHub 反馈"提 issue。界面打不开或点不动时，长按桌面上的 App 图标，选"生成诊断报告"。App 闪退后再打开，也会问一次要不要生成。

报告里有 App 和系统版本、手机型号、WebView 和显卡、配置、最近的报错和运行日志，没有你的照片。

### 小米手机

- **设为壁纸会打开动态壁纸列表**：澎湃 OS 的"直接进动态壁纸预览页"入口会检查一个小米自定义权限（AppOp 10045），第三方应用默认没有，页面会直接关掉。所以小米上改为打开动态壁纸列表，在里面选"Kirie 壁纸"即可。
- **锁屏**：小米的锁屏壁纸是单独管理的，本应用只改桌面。锁屏壁纸不生效时，先在"个性主题"里应用任意一个系统动态壁纸，再回来重新设置本应用。
- **后台被清理**：在"设置"页点"去关闭"，关闭电池优化。

## 开发

单元测试（JVM，深度图后处理和电脑版的 Pillow 对照数据逐值一致、陀螺仪归一化和去抖、配置、文件清理等）：

```bash
./gradlew testDebugUnitTest
```

**浏览器预览**：不用手机也能看界面和渲染。在仓库根目录起一个静态服务器：

```bash
python dev/serve.py 8766
```

- 主界面：`http://localhost:8766/app/src/main/assets/app/app.html`（用浏览器的手机视口看）。不在 App 里时 `app/bridge.js` 用假实现，数据来自 `dev/`；可加参数 `?fail=depth`（生成失败）、`?active=0`（本应用不是壁纸）、`?xiaomi=0`（非小米）、`?theme=light`（日间，也可以是 `dark`、`system`）、`?dark=0`（模拟系统是浅色）、`?pick=video`（选到的是视频）。
- 壁纸页：`http://localhost:8766/app/src/main/assets/wallpaper/wallpaper.html`，在控制台执行 `startWallpaper({ type: 'image', url: '/dev/sample.jpg', depthUrl: '/dev/sample-depth.png', motion: 'depth', crop: null })`，视频用 `startWallpaper({ type: 'video', url: '/dev/sample-video.mp4', depthUrl: null, motion: 'none', crop: null })`。

**真机调试**：调试版开启了 WebView 远程调试，可以在电脑 Chrome 打开 `chrome://inspect` 查看页面。壁纸每秒的渲染帧数打在 logcat 里：

```bash
adb logcat -s "[WallpaperJS]"
```

## 目录结构

| 路径 | 内容 |
|---|---|
| `app/src/main/java/.../MainActivity.kt` | 主界面：WebView、全面屏、前台陀螺仪、打开系统壁纸页面 |
| `app/src/main/java/.../wallpaper/` | 动态壁纸服务：VirtualDisplay + WebView、传感器、配置变化实时推给壁纸页 |
| `app/src/main/java/.../depth/` | 深度图生成：ONNX 推理、Pillow 兼容的缩放和后处理（移植自电脑版） |
| `app/src/main/java/.../ui/`、`config/`、`util/` | JS 桥、配置存储、陀螺仪、文件命名和清理、小米适配 |
| `app/src/main/assets/shared/` | 渲染引擎、视差着色器、停帧判断（壁纸和 App 预览共用，部分复制自电脑版） |
| `app/src/main/assets/app/`、`ui/` | 主界面：壁纸 / 视差 / 设置三个页面、裁剪、预览、主题；配色和控件（`ui/tokens.css`）、字体、图标复制自电脑版 |
| `app/src/main/assets/wallpaper/` | 壁纸服务里加载的页面 |
| `app/src/test/` | JVM 单元测试 |
| `dev/` | 浏览器预览用的示例图、深度图、示例视频和静态服务器 |
| `docs/install/` | 给用户的一页安装说明：`install-guide.html` 是源文件，`export.py` 导出 PDF 和长图 |
| `docs/superpowers/` | 设计文档和实施计划 |

更详细的架构说明、和电脑版的对应关系、已知问题见 [PROJECT_NOTES.md](PROJECT_NOTES.md)。

## 技术要点

- **视差公式**：`offset = tilt × (depth − focus) × strength`，带软截断，和电脑版是同一段 GLSL；对焦深度处的物体不动。
- **深度图**：模型固定 518×518 输入，输出放大到最长边 1920，近处轮廓外扩后做三次均值滤波逼近高斯。Kotlin 移植和电脑版 JS 逐值一致（单元测试里有 Pillow 生成的对照数据）。超大图先降采样解码，防内存溢出。
- **壁纸里的 WebGL**：`WallpaperService` 的 Surface 交给 VirtualDisplay，在上面用 Presentation 承载 WebView，才能跑 WebGL。
- **停帧**：原生层对陀螺仪去抖（变化小于 0.01 不推送），渲染端倾斜收敛后再过 30 帧停掉 ticker，有新输入、参数变化、换图时唤醒。
- **视频**：`<video>` 当 WebGL 纹理，每出一个新画面更新一次；本地视频的分段读取（Range）由原生层实现，不然不能循环。
- **为什么不能自动恢复原来的壁纸**：安卓 13 起普通应用读不到当前壁纸的图片（需要"所有文件访问"权限），所以恢复功能是打开系统的壁纸设置让用户自己选。
