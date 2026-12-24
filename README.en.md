# Kirie · Android

[简体中文](README.md) | **English**

Kirie (Japanese 切り絵, paper-cut art) is a pseudo-3D parallax live wallpaper for Android phones: pick an image (or a video), an AI model generates its depth map right on the phone, and as you tilt the phone the scene shifts by distance, like looking at a 3D scene through a window.

The Windows version lives in [interactive-desktop-wallpaper](https://github.com/ZihengMiao-Colin/interactive-desktop-wallpaper); the parallax shader and depth-map algorithm of this Android version are ported from it, and the UI uses the same style.

## Features

- **Depth parallax wallpaper**: Depth Anything V2 generates the depth map on the phone (no network), and a custom shader offsets the image by depth. Parallax strength, smoothing, focus depth and edge smoothing are adjustable.
  - The depth map grows the outline of near objects outward before smoothing, so the subject stays intact when tilting and the stretching falls on the background instead of tearing the subject.
- **Video wallpaper**: loop a video from your phone as the wallpaper. Crop the part you want, then choose an effect: still, 3D parallax (one frame of the video is turned into a depth map used for the whole clip; works best with a fixed camera) or pan (the whole picture moves as you tilt). No sound; up to 2 GB per video.
- **Gyroscope driven**: tilting the phone produces parallax, plus the home-screen page-swipe offset; a "rest zone" (to ignore hand shake) and "max tilt" are adjustable.
- **Live preview in the app**: a phone-shaped preview follows the gyroscope, or your finger while you press it; switch between the image and its depth map.
- **Live sync**: parameter changes and newly applied images show up on the home screen immediately. Picking and cropping never touch the wallpaper in use; only "Generate and apply" (or "Apply wallpaper") does.
- **Battery friendly**: rendering stops once the phone is still and the image has settled (0 fps at rest), at most 60 fps while moving, and pauses while the wallpaper is not visible. A video wallpaper keeps playing on the home screen, so it uses more battery than an image.
- **Dark / light theme**: choose dark, light or follow system in Settings; the status bar and launch screen follow it.
- **Restore your previous wallpaper**: one tap in Settings opens the system wallpaper settings so you can pick your old wallpaper again (on Xiaomi it opens "System personalization").
- **Xiaomi / HyperOS tweaks**: battery-optimization shortcut, lock-screen note, a working live-wallpaper entry (see "Xiaomi phones" below).

## Requirements

- Android 7.0 (API 24) or later with OpenGL ES 2.0; works without a gyroscope (it just won't react to tilting).
- Android System WebView 71 or later. Phones without Google Play often keep the WebView they shipped with; the UI has fallbacks for older versions (tested by emulation on a desktop browser).
- Android only: iPhones don't allow third-party live wallpapers.
- Tested on a Xiaomi 24129PN74C, Android 17 (HyperOS), WebView 159. Other brands use standard Android APIs but have not been tested.

## Install

1. On your phone, open this repository's [Releases](https://github.com/ZihengMiao-Colin/interactive-phone-wallpaper/releases) page and download the latest `Kirie-<version>.apk` (about 140 MB).
2. Open the downloaded file to install it. The first time you install an app that isn't from an app store, the system asks you to allow your browser / file manager to install unknown apps; turn that on, go back and continue.
3. "Kirie 壁纸" now appears on your home screen; see "Usage" below.

If GitHub is slow or blocked where you are (mainland China), the same package is on [123 Pan](https://4007773044.share.123pan.cn/123pan/Utm4wh-eMteA) (no login needed) and [Quark Drive](https://pan.quark.cn/s/756b9310bd34), in the "手机端（安卓）" folder. There is also a one-page guide sized for phone screens, in Chinese: [PDF](docs/install/Kirie-手机端安装指导.pdf), [image](docs/install/Kirie-手机端安装指导.png).

- **Xiaomi / HyperOS**: with "Pure mode" on, packages not downloaded from the app store are blocked; choose to continue installing in the prompt, or turn Pure mode off for a moment. The security-scan prompt before installing can also be continued.
- **Updating**: install the new version over the old one; your settings and images are kept.
- The package is not in an app store and has not been checked by phone makers, so these prompts are expected.

## Building

Requires Android Studio (or JDK 17 + the Android SDK).

1. **Get the model** (about 100 MB, not in the repo): the fp32 ONNX model of Depth Anything V2 Small, placed at
   `app/src/main/assets/models/depth_anything_v2_small.onnx`.
   You can copy `depth_anything_v2_small_ir9.onnx` from the root of the Windows project (rename it), or export it with that project's `export_onnx.py`.
   The app still builds without the model; generating a depth map will just report a failure.
2. Build the debug APK:

```bash
./gradlew assembleDebug
```

3. Install it on the phone (USB debugging enabled):

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

You can also open the project in Android Studio and run it from there.

### Release build

The release build is shrunk, ships only the arm64 and 32-bit arm libraries, and must be signed with your own key.

1. **Create a signing key** (once; every later version is signed with it. Back up the key file and passwords — if they are lost, users can't update in place):

```bash
keytool -genkeypair -v -keystore C:/Users/<you>/kirie-keys/kirie-release.jks -alias kirie -keyalg RSA -keysize 4096 -validity 36500
```

2. Copy `keystore.properties.example` to `keystore.properties` and fill in the key file path and passwords (this file is not committed).
3. Bump `versionCode` (by 1 each time) and `versionName` in `app/build.gradle.kts`, then:

```bash
./gradlew assembleRelease
```

   The APK is at `app/build/outputs/apk/release/app-release.apk`. The build stops with an error if the model is missing.
4. To try the release build on a phone before you have the real key, use `./gradlew assembleRelease -PdebugSignRelease`: it is signed with the debug key, installs over a debug build, but must not be published.

## Usage

1. Open the app, tap "选图片或视频" (Choose image or video) and crop it to the screen ratio. For a video, also choose an effect.
2. Tap "生成并应用" (Generate and apply); the depth map takes a few seconds (the first run unpacks the model and is slower) and is then applied automatically. A video set to "不动" (still) or "整体平移" (pan) needs no depth map, so the button reads "应用壁纸" (Apply wallpaper).
3. The first time, a system page opens: choose "Kirie 壁纸", then tap "Set wallpaper". You won't need this step for later changes.
4. Tune strength, smoothing, focus depth etc. on the "视差" (Parallax) tab; the home screen updates live.
5. To go back to your old wallpaper: on the "设置" (Settings) tab tap "恢复原来的壁纸" (Restore previous wallpaper) and pick it again in the system page that opens.

### When something goes wrong

On the "设置" (Settings) tab, under "问题反馈" (Feedback), tap "生成诊断报告" (Generate diagnostic report): it writes a txt file and opens the share sheet so you can send it to the developer. "到 GitHub 反馈" (Feedback on GitHub) opens a new issue instead. If the app's screen won't open or respond, long-press the app icon on the home screen and pick "生成诊断报告". After a crash, the app also asks once the next time you open it.

The report contains app and system versions, phone model, WebView and GPU, settings, recent errors and the app's log. It does not contain your photos.

### Xiaomi phones

- **"Set as wallpaper" opens the live-wallpaper list**: HyperOS's "open this live wallpaper's preview" entry checks a Xiaomi-specific permission (AppOp 10045) that third-party apps don't have by default, and the page just closes. On Xiaomi the app opens the live-wallpaper list instead; choose "Kirie 壁纸" there.
- **Lock screen**: Xiaomi manages the lock-screen wallpaper separately and this app only changes the home screen. If the lock screen doesn't change, first apply any system live wallpaper in the Themes app, then set this app again.
- **Killed in the background**: on the Settings tab tap "去关闭" to turn off battery optimization.

## Development

Unit tests (JVM: depth post-processing matching the Windows version's Pillow reference data value for value, gyroscope normalization and debouncing, config, file cleanup, etc.):

```bash
./gradlew testDebugUnitTest
```

**Browser preview**: see the UI and rendering without a phone. Start a static server in the repo root:

```bash
python dev/serve.py 8766
```

- Main UI: `http://localhost:8766/app/src/main/assets/app/app.html` (use the browser's phone viewport). Outside the app, `app/bridge.js` uses a fake implementation with data from `dev/`; query parameters `?fail=depth` (generation fails), `?active=0` (this app is not the wallpaper), `?xiaomi=0` (not a Xiaomi phone), `?theme=light` (light theme; also `dark`, `system`), `?dark=0` (simulate a light system theme), `?pick=video` (the picker returns a video).
- Wallpaper page: `http://localhost:8766/app/src/main/assets/wallpaper/wallpaper.html`, then run `startWallpaper({ type: 'image', url: '/dev/sample.jpg', depthUrl: '/dev/sample-depth.png', motion: 'depth', crop: null })` (for a video, `startWallpaper({ type: 'video', url: '/dev/sample-video.mp4', depthUrl: null, motion: 'none', crop: null })`) in the console.

**On-device debugging**: debug builds enable WebView remote debugging, so you can inspect the pages from `chrome://inspect` in desktop Chrome. The wallpaper logs its frames per second to logcat:

```bash
adb logcat -s "[WallpaperJS]"
```

## Project layout

| Path | Contents |
|---|---|
| `app/src/main/java/.../MainActivity.kt` | Main screen: WebView, edge-to-edge, gyroscope while in the foreground, opening system wallpaper pages |
| `app/src/main/java/.../wallpaper/` | Live wallpaper service: VirtualDisplay + WebView, sensors, pushing config changes to the wallpaper page live |
| `app/src/main/java/.../depth/` | Depth-map generation: ONNX inference, Pillow-compatible resizing and post-processing (ported from the Windows version) |
| `app/src/main/java/.../ui/`, `config/`, `util/` | JS bridge, config storage, gyroscope, file naming and cleanup, Xiaomi handling |
| `app/src/main/assets/shared/` | Render engine, parallax shader, idle-frame logic (shared by the wallpaper and the in-app preview; partly copied from the Windows version) |
| `app/src/main/assets/app/`, `ui/` | Main UI: Wallpaper / Parallax / Settings tabs, cropping, preview, theme; colors and controls (`ui/tokens.css`), fonts and icon are copied from the desktop version |
| `app/src/main/assets/wallpaper/` | Page loaded inside the wallpaper service |
| `app/src/test/` | JVM unit tests |
| `dev/` | Sample image, depth map and video, and the static server for the browser preview |
| `docs/install/` | One-page installation guide for users (Chinese): `install-guide.html` is the source, `export.py` exports the PDF and the image |
| `docs/superpowers/` | Design documents and implementation plans |

For architecture details, the mapping to the Windows version and known issues, see [PROJECT_NOTES.md](PROJECT_NOTES.md) (Chinese).

## Technical notes

- **Parallax formula**: `offset = tilt × (depth − focus) × strength` with a soft clamp, the same GLSL as the Windows version; objects at the focus depth don't move.
- **Depth maps**: the model takes a fixed 518×518 input; the output is upscaled to at most 1920 on the long side, near outlines are dilated and then smoothed with three box blurs approximating a Gaussian. The Kotlin port matches the Windows JS value for value (the unit tests contain Pillow-generated reference data). Very large images are downsampled while decoding to avoid running out of memory.
- **WebGL inside a wallpaper**: the `WallpaperService` surface is handed to a VirtualDisplay, and a Presentation on it hosts the WebView, which is what makes WebGL work.
- **Idle frames**: the native side debounces the gyroscope (changes under 0.01 are not sent), and the renderer stops its ticker 30 frames after the tilt settles; new input, parameter changes or a new image wake it up.
- **Video**: a `<video>` element is used as a WebGL texture and refreshed once per new video frame; the native side serves local videos with byte ranges, which looping depends on.
- **Why the previous wallpaper can't be restored automatically**: since Android 13, regular apps can't read the current wallpaper image (it needs "All files access"), so the restore feature opens the system wallpaper settings and lets you pick it.
