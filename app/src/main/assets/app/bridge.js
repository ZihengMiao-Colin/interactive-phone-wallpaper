/**
 * bridge.js — 包装 Kotlin 的 AppBridge（JSON 字符串在这里解析）
 *
 * 不在 App 里时（浏览器开发预览）用假实现，数据来自仓库根目录的 dev/：
 *   ?fail=depth  生成深度图失败
 *   ?active=0    本应用不是当前桌面壁纸
 *   ?xiaomi=0    不是小米手机
 *   ?pick=video  "选择图片或视频"选到的是视频（默认是图片）；bad 选到放不了的视频；toobig 视频太大
 *   ?theme=dark|light|system  界面主题（默认 dark）
 *   ?dark=0      系统是浅色（"跟随系统"时用，默认深色）
 */

'use strict';

window.Bridge = (() => {
    const native = window.AppBridge;
    const LOCAL_BASE = 'https://appassets.androidplatform.net/local/';

    function parse(json, fallback) {
        try {
            return JSON.parse(json);
        } catch (e) {
            return fallback;
        }
    }

    const NO_STATUS = { wallpaperActive: false, batteryOptimizationIgnored: false };

    if (native) {
        return {
            isNative: true,
            getConfig: () => parse(native.getConfig(), {}),
            saveConfig: (partial) => native.saveConfig(JSON.stringify(partial)),
            /** 存界面主题并让原生层换系统栏颜色；返回系统当前是不是深色 */
            setTheme: (value) => native.setTheme(value),
            /** 选图片或视频，结果回调 window.onImageSelected / onVideoSelected */
            openMediaPicker: () => native.openMediaPicker(),
            saveCroppedImage: (picked, dataUrl) => native.saveCroppedImage(picked, dataUrl),
            discardPickedImage: (picked) => native.discardPickedImage(picked),
            /** 保存从视频里取的一帧，返回文件名（失败是空字符串），给 generateDepth 用 */
            saveVideoFrame: (dataUrl) => native.saveVideoFrame(dataUrl),
            /** 只留桌面正在用的和选中的文件，其余删掉 */
            cleanUnused: (image, depth) => native.cleanUnused(image, depth),
            generateDepth: (image, blurRadius) => native.generateAIDepthMap(image, blurRadius),
            applyWallpaper: (image, depth) => native.applyWallpaper(image, depth),
            applyVideoWallpaper: (video, depth, effect, crop) => native.applyVideoWallpaper(video, depth, effect, crop ? JSON.stringify(crop) : ''),
            openLiveWallpaperPicker: () => native.openLiveWallpaperPicker(),
            getStatus: () => parse(native.getStatus(), NO_STATUS),
            getPlatformInfo: () => parse(native.getPlatformInfo(), {}),
            requestBatteryOptimizationBypass: () => native.requestBatteryOptimizationBypass(),
            /** 打开系统壁纸设置（小米是"系统个性化"页），打不开返回 false */
            openSystemWallpaperSettings: () => native.openSystemWallpaperSettings(),
            /** @param {'wallpapers'|'depth_cache'} dir */
            localUrl: (dir, name) => LOCAL_BASE + dir + '/' + encodeURIComponent(name),
            log: (msg) => native.log(String(msg)),
            /** 渲染引擎报上来的显卡信息，原生层存着给诊断报告用 */
            reportGpu: (info) => native.reportGpu(JSON.stringify(info)),
            /** 打开原生的"正在生成诊断报告"小界面，好了弹分享面板 */
            generateDiagnosticReport: () => native.generateDiagnosticReport(),
            /** 同上，好了另存到"下载/Kirie"并打开 GitHub 新建 issue 页面 */
            openGithubFeedback: () => native.openGithubFeedback(),
        };
    }

    // ==================== 浏览器开发用的假实现 ====================

    const query = new URLSearchParams(location.search);
    const xiaomi = query.get('xiaomi') !== '0';
    let wallpaperActive = query.get('active') !== '0';
    const systemDark = query.get('dark') !== '0';
    const PARAM_KEYS = ['parallaxMultiplier', 'smoothness', 'focusDepth', 'deadZoneDeg', 'maxTiltDeg', 'blurRadius'];
    const config = {
        parallaxMultiplier: 10, smoothness: 0.05, focusDepth: 0.5,
        deadZoneDeg: 3, maxTiltDeg: 30, blurRadius: 5,
        wallpaper: { type: 'image', file: 'sample.jpg', depth: 'sample-depth.png', effect: 'depth', crop: null },
        theme: query.get('theme') || 'dark',
    };
    /** 裁剪结果：文件名 → dataUrl */
    const files = {};

    return {
        isNative: false,
        getConfig: () => ({ ...config }),
        saveConfig(partial) {
            for (const key of PARAM_KEYS) if (partial[key] !== undefined) config[key] = partial[key];
            console.log('[Bridge] saveConfig', JSON.stringify(partial));
        },
        setTheme(value) {
            config.theme = value;
            console.log('[Bridge] setTheme', value);
            return systemDark;
        },
        openMediaPicker() {
            const pick = query.get('pick');
            if (!pick) {
                setTimeout(() => window.onImageSelected('sample-src.jpg'), 300);
                return;
            }
            window.onVideoImport(0);
            if (pick === 'toobig') {
                setTimeout(() => window.onVideoSelected(null, '视频超过 2 GB，换个短一点的试试'), 300);
                return;
            }
            for (let p = 10; p <= 100; p += 10) setTimeout(() => window.onVideoImport(p), p * 8);
            setTimeout(() => window.onVideoSelected(pick === 'bad' ? 'sample.jpg' : 'sample-video.mp4', null), 900);
        },
        saveVideoFrame(dataUrl) {
            const name = 'frame_' + Date.now() + '.jpg';
            files[name] = dataUrl;
            return name;
        },
        cleanUnused(image, depth) {
            console.log('[Bridge] cleanUnused 保留', image, depth);
        },
        saveCroppedImage(picked, dataUrl) {
            const name = 'wp_' + Date.now() + '.jpg';
            files[name] = dataUrl;
            return name;
        },
        discardPickedImage(picked) {
            console.log('[Bridge] discardPickedImage', picked);
        },
        generateDepth(image, blurRadius) {
            const steps = [[5, '正在读取图片'], [15, '正在准备模型'], [30, '正在分析深度'], [80, '正在平滑边缘'], [95, '正在保存']];
            steps.forEach(([p, text], i) => setTimeout(() => window.onDepthProgress && window.onDepthProgress(p, text), 350 * i));
            setTimeout(() => {
                if (!window.onAIDepthReady) return;
                if (query.get('fail') === 'depth') window.onAIDepthReady(null, '深度估计失败: 模拟的错误');
                else window.onAIDepthReady('sample-depth.png', null);
            }, 350 * steps.length);
        },
        applyWallpaper(image, depth) {
            config.wallpaper = { type: 'image', file: image, depth, effect: 'depth', crop: null };
            return wallpaperActive;
        },
        applyVideoWallpaper(video, depth, effect, crop) {
            config.wallpaper = { type: 'video', file: video, depth, effect, crop };
            console.log('[Bridge] applyVideoWallpaper', JSON.stringify(config.wallpaper));
            return wallpaperActive;
        },
        openLiveWallpaperPicker() {
            console.log('[Bridge] 打开动态壁纸预览页');
        },
        getStatus: () => ({ wallpaperActive, batteryOptimizationIgnored: false }),
        getPlatformInfo: () => ({
            apiLevel: 34, androidVersion: '14', versionName: '1.1.0',
            manufacturer: xiaomi ? 'Xiaomi' : 'Google', model: xiaomi ? '23127PN0CC' : 'Pixel 8',
            screenWidth: 1080, screenHeight: 2340, isXiaomi: xiaomi, systemDark,
        }),
        requestBatteryOptimizationBypass() {
            console.log('[Bridge] 打开电池优化设置');
        },
        openSystemWallpaperSettings() {
            console.log('[Bridge] 打开系统壁纸设置');
            return true;
        },
        localUrl: (dir, name) => files[name] || '/dev/' + name,
        log: (msg) => console.log('[Bridge]', msg),
        reportGpu: (info) => console.log('[Bridge] reportGpu', JSON.stringify(info)),
        generateDiagnosticReport() {
            console.log('[Bridge] 生成诊断报告');
            Shell.toast('（预览）在手机上这里会生成诊断报告并弹出分享面板');
        },
        openGithubFeedback() {
            console.log('[Bridge] 到 GitHub 反馈');
            Shell.toast('（预览）在手机上这里会打开 GitHub 新建 issue 页面');
        },
    };
})();
