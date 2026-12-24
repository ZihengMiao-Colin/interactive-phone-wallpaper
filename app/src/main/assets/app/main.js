/**
 * main.js — 入口：共享状态、事件、页面注册
 *
 * 页面脚本加载时调用 App.registerPage({ name, init })；
 * DOMContentLoaded 时读配置、状态和平台信息，然后依次 init。
 *
 * 状态：
 *   applied  —— 桌面壁纸正在用的（只有壁纸页的主按钮才改：应用，或者生成完自动应用）
 *   selected —— 界面里选中的（选图、导入视频、裁剪、换效果只改它）
 *   两个都是 { type: 'image'|'video', image: 文件名, depth: 深度图文件名,
 *             effect: 'depth'|'none'|'pan'（图片总是 depth）, crop: 视频的裁剪区域|null }
 * 事件：'selected' | 'applied' | 'status' | 'config' | 'resume'（回到前台）| 'stop'（进了后台）
 */

'use strict';

window.App = (() => {
    const listeners = {};
    const pages = [];

    const emptySelection = () => ({ type: 'image', image: '', depth: '', effect: 'depth', crop: null });

    const state = {
        config: {},
        applied: emptySelection(),
        selected: emptySelection(),
        status: { wallpaperActive: false, batteryOptimizationIgnored: false },
        platform: {},
    };

    function on(event, cb) {
        (listeners[event] = listeners[event] || []).push(cb);
    }

    function emit(event) {
        for (const cb of listeners[event] || []) {
            try {
                cb(state);
            } catch (e) {
                console.error('[App] ' + event + ' 处理出错', e);
            }
        }
    }

    /** 这个选择用不用得到深度图：图片都要，视频只有"3D 视差"要 */
    function needsDepth(selection) {
        return selection.type !== 'video' || selection.effect === 'depth';
    }

    /** 选中的就是桌面壁纸正在用的（文件、效果、裁剪都一样；用得到深度图时深度图也一样） */
    function isSelectedApplied() {
        const { selected, applied } = state;
        return !!selected.image
            && selected.image === applied.image
            && selected.effect === applied.effect
            && JSON.stringify(selected.crop) === JSON.stringify(applied.crop)
            && (!needsDepth(selected) || selected.depth === applied.depth);
    }

    /** App 在后台时看不见的页面放不了视频，要读视频画面的先等回到前台 */
    let background = false;
    let waiting = [];
    const isBackground = () => background;
    function whenForeground() {
        return background ? new Promise((resolve) => waiting.push(resolve)) : Promise.resolve();
    }

    function registerPage(page) {
        pages.push(page);
    }

    function refreshStatus() {
        state.status = Bridge.getStatus();
        emit('status');
    }

    /** 拖滑块时节流保存：第一次立即发，之后每 100ms 最多一次，最后一个值一定发出去 */
    const saver = Shared.configSync.createConfigSaver((partial) => Bridge.saveConfig(partial), 100);

    // MainActivity.onResume 调用：从系统壁纸页、图片选择器或后台回来
    window.onAppResume = () => {
        background = false;
        refreshStatus();
        emit('resume');
        const callbacks = waiting;
        waiting = [];
        for (const cb of callbacks) cb();
    };

    // MainActivity.onStop 调用（紧接着会销毁渲染引擎）：App 进了后台
    window.onAppStop = () => {
        background = true;
        emit('stop');
    };

    document.addEventListener('DOMContentLoaded', () => {
        state.config = Bridge.getConfig();
        const w = state.config.wallpaper;
        if (w) state.applied = { type: w.type, image: w.file, depth: w.depth, effect: w.effect, crop: w.crop };
        state.selected = { ...state.applied };
        state.status = Bridge.getStatus();
        state.platform = Bridge.getPlatformInfo();
        // App 里的预览用同一个渲染引擎，参数也从配置来
        CoreEngine.setParams(state.config);

        Shell.init();
        for (const page of pages) {
            try {
                page.init();
            } catch (e) {
                console.error('[App] 页面初始化失败: ' + page.name, e);
            }
        }
    });

    return { state, on, emit, emptySelection, needsDepth, isSelectedApplied, isBackground, whenForeground, registerPage, refreshStatus, saver };
})();
