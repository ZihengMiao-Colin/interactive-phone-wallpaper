/**
 * ============================================================================
 * wallpaper/wallpaper_render.js — 壁纸服务 WebView 入口
 * ============================================================================
 *
 * 在 WallpaperService 的 WebView 中运行。极轻量：无 Transformers.js、无 UI。
 * 职责：
 *   1. 接收 Kotlin 推送的 init 命令 (CoreEngine.init + 监听器绑定)
 *   2. 接收原生 SensorManager (evaluateJavascript) 推送的倾斜数据
 *   3. 接收 onOffsetsChanged 桌面滑动偏移
 *   4. 处理生命周期回调 (pause/resume)
 *   壁纸不跟手指：桌面上点图标、点空白处画面都不动。
 *
 * 启动流程:
 *   - 页面加载时: 从 AndroidBridge 读取配置参数 (视差强度等)
 *   - onPageFinished 后: Kotlin 推送 startWallpaper(source) 触发渲染
 *   - 避免 JS 自动 init 与 Kotlin 推送 init 冲突导致双次初始化
 */

(function() {
    'use strict';

    console.log('[Wallpaper] 壁纸服务 WebView 启动');

    // 渲染引擎第一次建好时报上来的显卡信息，交给原生层存着（诊断报告用）
    window.onGpuInfo = function(info) {
        if (window.AndroidBridge && typeof AndroidBridge.reportGpu === 'function') {
            AndroidBridge.reportGpu(JSON.stringify(info));
        }
    };

    // ==================== 配置加载 (页面加载时执行) ====================

    function loadConfigParams() {
        var configJson = '{}';
        if (window.AndroidBridge && typeof AndroidBridge.getConfig === 'function') {
            try {
                configJson = AndroidBridge.getConfig();
            } catch (e) {
                console.warn('[Wallpaper] getConfig 失败:', e);
            }
        }

        try {
            var config = JSON.parse(configJson);
            // 强度、跟手程度、对焦深度；之后的改动由 Kotlin 推 CoreEngine.setParams
            CoreEngine.setParams(config);
        } catch (e) {
            console.warn('[Wallpaper] 配置解析失败, 使用默认值');
        }

        console.log('[Wallpaper] 配置已加载');
    }

    // ==================== 壁纸初始化 (由 Kotlin onPageFinished 调用) ====================

    /**
     * 启动壁纸渲染，或者换成新的壁纸。由 Kotlin 在 onPageFinished 时、配置变化时通过 evaluateJavascript 调用。
     *
     * @param {object} source - 图片或视频，字段见 shared/core_engine.js 文件头（地址由 Kotlin 侧拼好）
     */
    window.startWallpaper = function(source) {
        if (CoreEngine.getApp()) {
            console.log('[Wallpaper] 已初始化，热替换壁纸');
            CoreEngine.reload(source).catch(function(err) {
                console.error('[Wallpaper] 换壁纸失败:', err);
            });
            return;
        }

        console.log('[Wallpaper] 启动渲染: ' + source.url);
        CoreEngine.init(source, 'wallpaper').catch(function(err) {
            console.error('[Wallpaper] 初始化失败:', err);
            // 视频由引擎在下次变可见时重试；图片马上再试一次
            if (source.type === 'video') throw err;
            return CoreEngine.reload(source);
        }).then(function() {
            console.log('[Wallpaper] 启动完成，等待传感器数据...');
            // 通知原生层渲染就绪
            if (window.AndroidBridge && typeof AndroidBridge.notifyReady === 'function') {
                AndroidBridge.notifyReady();
            }
        }).catch(function(err) {
            console.error('[Wallpaper] 没能启动:', err);
        });
    };

    window.addEventListener('resize', function() {
        CoreEngine.resize();
    });

    // ==================== 调试：每秒帧数 ====================

    // 调试版每秒往 logcat 打一次这一秒渲染了几帧，静止时应为 0（adb logcat -s "[WallpaperJS]"）
    function startFpsLog() {
        if (!window.AndroidBridge || typeof AndroidBridge.isDebug !== 'function') return;
        try {
            if (!AndroidBridge.isDebug()) return;
        } catch (e) {
            return;
        }
        var last = CoreEngine.getFrameCount();
        setInterval(function() {
            var now = CoreEngine.getFrameCount();
            AndroidBridge.log('fps=' + (now - last));
            last = now;
        }, 1000);
    }

    // ==================== 自动加载配置 ====================

    // 页面加载时读取配置参数 (不触发 CoreEngine.init)
    // CoreEngine.init 由 Kotlin 在 onPageFinished 后显式推送
    loadConfigParams();
    startFpsLog();

})();
