/**
 * shared/video-source.js — 视频壁纸的素材：把本地视频变成 Pixi 纹理，或者取其中一帧
 *
 * 做法和桌面 renderer/video-wallpaper.js 一样：<video> 不放进页面，纹理不让 Pixi 自己更新，
 * 每个新视频帧由这里更新纹理，再通知引擎要不要重画。这样引擎停帧时视频也按自己的帧率出画面。
 *
 * 视频一直静音：有声播放会抢占系统的音频焦点，打断用户正在听的歌。
 *
 * 依赖：PIXI
 */

'use strict';

window.VideoSource = (() => {
    /** 读取视频的超时 */
    const LOAD_TIMEOUT_MS = 15000;
    /** 取时长的哪里做深度图和裁剪画面（和桌面一致，避开开头的黑场） */
    const FRAME_AT = 0.3;
    /** 跳转后最多再等这么久让新画面出来 */
    const FRAME_WAIT_MS = 500;
    /** 老 WebView 上播放位置至少走这么多秒才更新一次画面（约 30 帧 / 秒） */
    const POLL_STEP_S = 0.03;

    /** 还没 destroy 的视频个数（调试用：换来换去应该一直是 0 或 1） */
    let liveCount = 0;

    function createElement() {
        const video = document.createElement('video');
        video.muted = true;
        video.defaultMuted = true;
        video.loop = true;
        video.playsInline = true;
        video.preload = 'auto';
        return video;
    }

    /** 停掉并释放解码器 */
    function release(video) {
        video.pause();
        video.removeAttribute('src');
        video.load();
    }

    /** 等某个事件；出错或超时就 reject */
    function waitFor(video, event) {
        return new Promise((resolve, reject) => {
            function done(fn, value) {
                clearTimeout(timer);
                video.removeEventListener(event, onEvent);
                video.removeEventListener('error', onError);
                fn(value);
            }
            const onEvent = () => done(resolve);
            const onError = () => done(reject, new Error('视频无法播放' + (video.error ? '（' + video.error.code + ' ' + video.error.message + '）' : '')));
            const timer = setTimeout(() => done(reject, new Error('视频读取超时')), LOAD_TIMEOUT_MS);
            video.addEventListener(event, onEvent);
            video.addEventListener('error', onError);
        });
    }

    /** 加载到能播放为止。先 play 再等：省流量模式和移动网络下，手机浏览器不播放就不往下读 */
    async function open(url) {
        const video = createElement();
        try {
            const ready = waitFor(video, 'canplay');
            video.src = url;
            video.play().catch(() => {});
            await ready;
            if (!video.videoWidth || !video.videoHeight) throw new Error('视频里没有画面');
            return video;
        } catch (err) {
            release(video);
            throw err;
        }
    }

    /**
     * 每出一个新画面调一次 cb，返回取消函数。
     * 老 WebView（Chromium 83 以前）没有 requestVideoFrameCallback，退回看播放位置。
     * 播放位置每次屏幕刷新都在变，不代表有新画面，所以要隔开一段才算，不然会按屏幕刷新率重画、白费电。
     */
    function watchFrames(video, cb) {
        let handle = 0;
        if (typeof video.requestVideoFrameCallback === 'function') {
            const onFrame = () => {
                handle = video.requestVideoFrameCallback(onFrame);
                cb();
            };
            handle = video.requestVideoFrameCallback(onFrame);
            return () => video.cancelVideoFrameCallback(handle);
        }
        let last = -1;
        const poll = () => {
            handle = requestAnimationFrame(poll);
            if (video.readyState < 2) return;
            // 循环回到开头时位置会变小，也算
            const now = video.currentTime;
            if (now >= last && now - last < POLL_STEP_S) return;
            last = now;
            cb();
        };
        handle = requestAnimationFrame(poll);
        return () => cancelAnimationFrame(handle);
    }

    /**
     * 打开一个视频做纹理。返回时是暂停的，要自己调 play()。
     * @param {string} url
     * @returns {Promise<{texture: PIXI.Texture, width: number, height: number, play: () => void, pause: () => void,
     *   onFrame: (cb: () => void) => void, onError: (cb: () => void) => void, destroy: () => void}>}
     */
    async function create(url) {
        const video = await open(url);
        video.pause();

        const texture = PIXI.Texture.from(video, { resourceOptions: { autoPlay: false } });
        const resource = texture.baseTexture.resource;
        resource.autoUpdate = false;
        // 不要 mipmap：每个视频帧都重新生成一遍太费
        texture.baseTexture.mipmap = PIXI.MIPMAP_MODES.OFF;
        texture.baseTexture.wrapMode = PIXI.WRAP_MODES.CLAMP;

        let frameCallback = null;
        let errorCallback = null;
        let destroyed = false;
        const stopWatching = watchFrames(video, () => {
            resource.update();
            if (frameCallback) frameCallback();
        });
        // 播放中途出错（destroy 时清掉 src 也会触发，那时不算）
        video.addEventListener('error', () => {
            if (destroyed) return;
            console.error('[VideoSource] 播放出错: ' + (video.error ? video.error.code + ' ' + video.error.message : ''));
            if (errorCallback) errorCallback();
        });
        liveCount++;

        return {
            texture,
            width: video.videoWidth,
            height: video.videoHeight,
            play() {
                if (destroyed || !video.paused) return;
                video.play().catch((err) => {
                    // 还没开始播就被 pause() 打断是正常的
                    if (err.name !== 'AbortError') console.warn('[VideoSource] 播放失败: ' + err.message);
                });
            },
            pause() {
                if (!destroyed) video.pause();
            },
            onFrame(cb) { frameCallback = cb; },
            onError(cb) { errorCallback = cb; },
            destroy() {
                if (destroyed) return;
                destroyed = true;
                frameCallback = null;
                stopWatching();
                release(video);
                texture.destroy(true);
                liveCount--;
            },
        };
    }

    /**
     * 跳到某个时间，等那里的画面真的能画出来。
     * 手机上 seeked 事件比新画面早到十来毫秒，这时去画拿到的还是跳转前的画面。
     */
    async function seek(video, at) {
        const before = video.currentTime;
        const seeked = waitFor(video, 'seeked');
        const shown = new Promise((resolve) => {
            // 老 WebView 没有这个接口，也可能不触发：靠下面的超时
            if (typeof video.requestVideoFrameCallback !== 'function') return;
            const onFrame = (now, { mediaTime }) => {
                // 跳转前的那一帧也可能这时才报上来，不算
                if (Math.abs(mediaTime - at) <= Math.abs(mediaTime - before)) resolve();
                else video.requestVideoFrameCallback(onFrame);
            };
            video.requestVideoFrameCallback(onFrame);
        });
        video.currentTime = at;
        await seeked;
        await Promise.race([shown, new Promise((resolve) => setTimeout(resolve, FRAME_WAIT_MS))]);
    }

    /**
     * 取时长 30% 处的一帧。
     * @param {string} url
     * @param {{x: number, y: number, w: number, h: number}|null} crop - 只要这一块（相对原画面的比例）
     * @param {number} maxSide - 输出的最长边上限
     * @returns {Promise<{dataUrl: string, width: number, height: number}>} JPEG；width / height 是整个视频的像素尺寸
     */
    async function capture(url, crop, maxSide) {
        const video = await open(url);
        try {
            video.pause();
            const duration = Number.isFinite(video.duration) ? video.duration : 0;
            const at = Math.min(duration * FRAME_AT, Math.max(0, duration - 0.1));
            if (at > 0) await seek(video, at);
            const c = crop || { x: 0, y: 0, w: 1, h: 1 };
            const w = video.videoWidth * c.w;
            const h = video.videoHeight * c.h;
            const scale = Math.min(1, maxSide / Math.max(w, h));
            const canvas = document.createElement('canvas');
            canvas.width = Math.max(1, Math.round(w * scale));
            canvas.height = Math.max(1, Math.round(h * scale));
            const ctx = canvas.getContext('2d');
            ctx.imageSmoothingQuality = 'high';
            ctx.drawImage(video, video.videoWidth * c.x, video.videoHeight * c.y, w, h, 0, 0, canvas.width, canvas.height);
            return { dataUrl: canvas.toDataURL('image/jpeg', 0.92), width: video.videoWidth, height: video.videoHeight };
        } finally {
            release(video);
        }
    }

    return { create, capture, live: () => liveCount };
})();
