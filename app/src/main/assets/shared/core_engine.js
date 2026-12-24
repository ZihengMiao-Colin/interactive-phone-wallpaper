/**
 * ============================================================================
 * shared/core_engine.js — Pixi.js 深度视差渲染引擎（壁纸和 App 预览共用）
 * ============================================================================
 *
 * 原理和桌面版 renderer/parallax-scene.js 一样：全屏精灵挂一个自定义滤镜。
 * 深度 t 的内容沿倾斜方向挪 tilt × (t − focus) × strength（带软截断），
 * 深度等于对焦深度的地方完全不动，离得越远挪得越多，形成伪 3D 视差。
 * 片元着色器用光线步进找出每个像素实际显示的图片位置，近处的内容挪过来会盖住远处的。
 *
 * 背景可以是图片或视频，由 source 对象描述：
 *   { type: 'image' | 'video',
 *     url,                       图片或视频的地址
 *     depthUrl: string | null,   深度图地址
 *     motion: 'depth' | 'none' | 'pan',   3D 视差 / 不动 / 整体平移（只对视频有用，图片总是 depth）
 *     crop: { x, y, w, h } | null }       视频的裁剪区域（相对原画面的比例）；深度图对应裁剪后的画面
 *
 * 输入：
 *   - setSensorTarget()  ← 原生 SensorManager 推送的归一化倾斜 [-1, 1]
 *   - setDesktopOffset() ← 桌面左右滑动偏移 (onOffsetsChanged)
 * 生命周期：pause / resume / destroy，WebGL context lost / restored 时重新加载纹理。
 *
 * 依赖：PIXI、WallpaperConfig、ImageLoader、VideoSource、Shared.parallax、着色器源码 (shared/shaders.js)
 */

'use strict';

window.CoreEngine = (() => {
    /** 背景深度视差滤镜（uniform 和桌面版一致） */
    class DepthParallaxFilter extends PIXI.Filter {
        constructor(imageTexture, depthTexture) {
            super(PARALLAX_VERTEX_SHADER, PARALLAX_FRAGMENT_SHADER, {
                uImage: imageTexture,
                uDepth: depthTexture,
                uDepthSize: new Float32Array([1.0, 1.0]),
                uMouse: new Float32Array([0.0, 0.0]),
                uStrength: 0.025,
                uFocus: 0.50,
                uCoverScale: new Float32Array([1.0, 1.0]),
                uCoverOffset: new Float32Array([0.0, 0.0]),
                uImageScale: new Float32Array([1.0, 1.0]),
                uImageOffset: new Float32Array([0.0, 0.0]),
            });
        }
    }

    // ==================== 内部状态 ====================

    let app = null;              // PIXI.Application
    let mode = 'wallpaper';      // 'wallpaper' | 'preview'
    let container = null;        // 预览模式下画布所在的元素
    let screenSprite = null;     // 全屏精灵（本身是白色贴图，画面完全由滤镜采样得到）
    let filter = null;
    let bgTexture = null;
    let depthTexture = null;
    /** 画面的像素尺寸（视频是裁剪后的） */
    let bgWidth = 0;
    let bgHeight = 0;
    /** 背景是视频时的 VideoSource 对象，图片时为 null */
    let bgVideo = null;
    /** 当前效果：'depth' 按深度图视差（图片总是这个）| 'none' 不动 | 'pan' 整体平移 */
    let motion = 'depth';
    /** 视频的裁剪区域，没有时为 null */
    let crop = null;
    /** 整体平移时画面按这个强度放大过（强度变了要重算） */
    let panStrength = 0;
    let view = 'image';          // 'image' 显示原图，'depth' 显示深度图

    let targetX = 0, targetY = 0;
    let currentX = 0, currentY = 0;
    let desktopOffsetX = 0;

    let glLost = false;
    let source = null;           // 最近一次要显示的（地址不带时间戳）
    let loadedVideoUrl = null;   // bgVideo 的地址（不带时间戳）
    /** 每次加载加一，加载完发现序号变了就作废（期间又换了别的，或者引擎销毁了） */
    let loadSeq = 0;
    /** 视频没加载成功或播放中途出错（比如解码器被别的应用抢走）：下次 resume() 时重新加载一次 */
    let needsReload = false;

    // ==================== 空闲停帧 ====================
    // 倾斜不变、画面已经停稳时停掉 ticker，最后一帧一直留在屏幕上；有新输入或参数变化再唤醒。
    // 和桌面版 renderer/main.js 的做法一样。

    /** 渲染帧率上限（手机屏幕多是 90 / 120Hz，壁纸不需要满帧） */
    const MAX_FPS = 60;
    /** 连续空闲这么多帧（约半秒）后停帧，让倾斜停下后的平滑过渡走完 */
    const IDLE_GRACE_FRAMES = 30;
    const idleTracker = new Shared.framePacing.IdleTracker({ graceFrames: IDLE_GRACE_FRAMES });
    /** pause() 之后到 resume() 之前不自己唤醒（壁纸不可见） */
    let paused = false;
    /** 累计渲染帧数（调试和验证停帧用） */
    let frameCount = 0;

    /** 画面可能要变了：重新开始出帧（已经在跑时只重置空闲计数） */
    function wake() {
        idleTracker.reset();
        if (app && !paused && !glLost && !app.ticker.started) app.ticker.start();
    }

    /** 每帧末尾调用：满足空闲条件就停掉 ticker */
    function sleepIfIdle() {
        const { isSettled } = Shared.framePacing;
        const settled = isSettled(targetX, currentX) && isSettled(targetY, currentY);
        if (idleTracker.frame(settled)) app.ticker.stop();
    }

    // ==================== 尺寸与 Cover ====================

    /** 画面尺寸（CSS 像素）：预览按容器，壁纸按窗口 */
    function viewSize() {
        if (mode === 'preview' && container && container.clientWidth > 0 && container.clientHeight > 0) {
            return { w: container.clientWidth, h: container.clientHeight };
        }
        return { w: window.innerWidth, h: window.innerHeight };
    }

    /** 按当前尺寸更新精灵大小和 Cover 映射（原图以 Cover 方式铺满画面） */
    function updateCover() {
        const { w, h } = viewSize();
        if (!w || !h) return;
        if (screenSprite) {
            screenSprite.width = w;
            screenSprite.height = h;
        }
        if (filter) {
            let cover = Shared.parallax.coverTransform(w, h, bgWidth || w, bgHeight || h);
            // 整体平移：画面放大一点，移到最边上也不露出边缘被拉伸的像素
            if (motion === 'pan') {
                panStrength = currentStrength();
                cover = Shared.parallax.panCover(cover, panStrength);
            }
            // 必须整体赋值数组，才能触发 Pixi UniformGroup 的脏标记
            filter.uniforms.uCoverScale = [cover.scaleX, cover.scaleY];
            filter.uniforms.uCoverOffset = [cover.offsetX, cover.offsetY];
        }
    }

    /** 预览模式没有 resizeTo，尺寸变了要手动调整渲染器 */
    function fitRenderer() {
        if (!app) return;
        if (mode === 'preview') {
            const { w, h } = viewSize();
            if (w && h && (app.screen.width !== w || app.screen.height !== h)) app.renderer.resize(w, h);
        }
        updateCover();
    }

    // ==================== 纹理 ====================

    function makeTexture(source) {
        const texture = PIXI.Texture.from(source);
        texture.baseTexture.wrapMode = PIXI.WRAP_MODES.CLAMP;
        return texture;
    }

    /** 1×1 全白深度图：视频"不动""整体平移"用，整张画面都在深度 1（配合 Shared.parallax.motionParams） */
    function createFlatDepth() {
        const canvas = document.createElement('canvas');
        canvas.width = 1;
        canvas.height = 1;
        const ctx = canvas.getContext('2d');
        ctx.fillStyle = '#ffffff';
        ctx.fillRect(0, 0, 1, 1);
        return canvas;
    }

    /** 按当前视图（原图 / 深度图）设置取色的纹理。裁剪只对视频画面有效，深度图本来就是裁剪后的 */
    function applyView() {
        if (!filter) return;
        const showDepth = view === 'depth';
        const c = !showDepth && crop ? crop : { x: 0, y: 0, w: 1, h: 1 };
        filter.uniforms.uImage = showDepth ? depthTexture : bgTexture;
        filter.uniforms.uImageScale = [c.w, c.h];
        filter.uniforms.uImageOffset = [c.x, c.y];
    }

    /** 给 URL 加时间戳，防止 WebView 拿到旧文件（data: URL 不需要） */
    function bust(url) {
        if (!url || url.indexOf('data:') === 0) return url;
        return url + (url.indexOf('?') >= 0 ? '&' : '?') + 't=' + Date.now();
    }

    /** 深度图加载不出来时返回 null */
    async function loadDepth(url) {
        if (!url) return null;
        try {
            return await ImageLoader.loadImage(url);
        } catch (err) {
            console.warn('[CoreEngine] 深度图加载失败');
            return null;
        }
    }

    /**
     * 加载（或更换）壁纸与深度图。首次调用建好精灵和滤镜，之后只替换纹理并释放旧纹理。
     * 还是同一个视频、只换了效果或深度图时，视频接着播，不重新加载。
     * 加载期间又换了别的（或引擎销毁了）就悄悄作废。
     * @param {object} next - source 对象，背景加载失败会抛错
     * @param {{cacheBust?: boolean, forceNew?: boolean}} [options]
     *   cacheBust 图片地址加时间戳；forceNew 同一个视频也重新打开
     */
    async function load(next, { cacheBust = false, forceNew = false } = {}) {
        const seq = ++loadSeq;
        const isStale = () => !app || seq !== loadSeq;
        const isVideo = next.type === 'video';
        const imageUrl = (url) => (cacheBust ? bust(url) : url);
        source = next;

        const keepVideo = isVideo && !!bgVideo && !needsReload && !forceNew && loadedVideoUrl === next.url;
        let nextVideo = null;
        let bgImg = null;
        try {
            if (keepVideo) nextVideo = bgVideo;
            else if (isVideo) nextVideo = await VideoSource.create(next.url);
            else bgImg = await ImageLoader.loadImage(imageUrl(next.url));
        } catch (err) {
            if (isStale()) return;
            needsReload = isVideo;
            throw err;
        }
        // 视频只有"3D 视差"用得到深度图；没有深度图（比如没生成过）时按"不动"播放
        const depthImg = isStale() || (isVideo && next.motion !== 'depth') ? null : await loadDepth(imageUrl(next.depthUrl));
        if (isStale()) {
            if (nextVideo && !keepVideo) nextVideo.destroy();
            return;
        }

        const oldBg = bgTexture;
        const oldVideo = bgVideo;
        const oldDepth = depthTexture;

        if (isVideo) {
            motion = next.motion === 'pan' || (next.motion === 'depth' && depthImg) ? next.motion : 'none';
            crop = next.crop || null;
            bgVideo = nextVideo;
            loadedVideoUrl = next.url;
            bgTexture = nextVideo.texture;
            bgWidth = Math.round(nextVideo.width * (crop ? crop.w : 1));
            bgHeight = Math.round(nextVideo.height * (crop ? crop.h : 1));
        } else {
            motion = 'depth';
            crop = null;
            bgVideo = null;
            loadedVideoUrl = null;
            bgTexture = makeTexture(bgImg);
            bgWidth = bgImg.naturalWidth || bgImg.width;
            bgHeight = bgImg.naturalHeight || bgImg.height;
        }
        needsReload = false;
        const depthSrc = depthImg || (isVideo ? createFlatDepth() : ImageLoader.createFallbackDepthImage(bgWidth, bgHeight));
        depthTexture = makeTexture(depthSrc);
        // 光线步进在分支和循环里读深度图，读的时候算不出该用哪级 mipmap，所以深度图不要 mipmap
        depthTexture.baseTexture.mipmap = PIXI.MIPMAP_MODES.OFF;

        if (!filter) {
            screenSprite = new PIXI.Sprite(PIXI.Texture.WHITE);
            filter = new DepthParallaxFilter(bgTexture, depthTexture);
            screenSprite.filters = [filter];
            app.stage.addChild(screenSprite);
        }
        applyView();
        filter.uniforms.uDepth = depthTexture;
        // 深度图的像素尺寸（光线步进按它决定走几步）
        filter.uniforms.uDepthSize = [depthSrc.naturalWidth || depthSrc.width, depthSrc.naturalHeight || depthSrc.height];
        fitRenderer();
        applyParallax();

        // 新纹理已经挂上滤镜，旧纹理可以连同 GPU 资源一起释放（视频要整个销毁）
        if (oldVideo) {
            if (oldVideo !== bgVideo) oldVideo.destroy();
        } else if (oldBg) {
            oldBg.destroy(true);
        }
        if (oldDepth) oldDepth.destroy(true);

        // 立刻出一帧：之后可能马上被暂停或停帧，保证画面不留空白
        app.renderer.render(app.stage);
        if (bgVideo) {
            bgVideo.onFrame(onVideoFrame);
            bgVideo.onError(() => { needsReload = true; });
            if (!paused) bgVideo.play();
        }
        wake();
        console.log('[CoreEngine] 已加载' + (isVideo ? '视频' : '') + '壁纸 ' + bgWidth + '×' + bgHeight + '（' + motion + '）'
            + '，画面 ' + app.screen.width + '×' + app.screen.height);
    }

    // ==================== 动画循环 ====================

    function currentStrength() {
        return Shared.parallax.strengthFromMultiplier(WallpaperConfig.parallaxMultiplier);
    }

    /** 把当前倾斜、强度、对焦深度写进滤镜 */
    function applyParallax() {
        if (!filter) return;
        const strength = currentStrength();
        if (motion === 'pan' && strength !== panStrength) updateCover();
        const p = Shared.parallax.motionParams(motion, strength, Number(WallpaperConfig.focusDepth));
        // 不取反：方向和旧版 DisplacementFilter 一致（采样偏移 = +tilt × (depth − 0.5) × 系数）
        let x = currentX + desktopOffsetX * WallpaperConfig.desktopOffsetWeight;
        // 整体平移只为 ±1 的位移留了余量，叠加桌面滑页后不能超过，否则会露出边缘
        if (motion === 'pan') x = Math.min(1, Math.max(-1, x));
        filter.uniforms.uMouse = [x, currentY];
        filter.uniforms.uStrength = p.strength;
        filter.uniforms.uFocus = p.focus;
    }

    /**
     * 每帧更新（Pixi ticker 驱动）。
     * @param {number} delta - 以 60fps 为 1 的帧时间倍数，保证不同帧率下跟手速度一致
     */
    function updateLoop(delta) {
        const k = 1 - Math.pow(1 - WallpaperConfig.smoothness, delta);
        currentX += (targetX - currentX) * k;
        currentY += (targetY - currentY) * k;
        applyParallax();
        frameCount++;
        sleepIfIdle();
    }

    /** 视频出了新画面。ticker 在跑时下一帧自然会画；停着时只画这一帧，所以手机不动时按视频自己的帧率画 */
    function onVideoFrame() {
        if (!app || paused || glLost || app.ticker.started) return;
        app.renderer.render(app.stage);
        frameCount++;
    }

    // ==================== 显卡信息（诊断报告用） ====================

    let gpuReported = false;

    /**
     * 渲染器建好后读一次显卡信息，交给页面定义的 window.onGpuInfo（再由它告诉原生层存起来）。
     * 每个页面只报一次；读不到不影响渲染。
     */
    function reportGpu() {
        if (gpuReported || typeof window.onGpuInfo !== 'function') return;
        gpuReported = true;
        try {
            const gl = app.renderer.gl;
            const ext = gl.getExtension('WEBGL_debug_renderer_info');
            window.onGpuInfo({
                renderer: String(gl.getParameter(ext ? ext.UNMASKED_RENDERER_WEBGL : gl.RENDERER)),
                vendor: String(gl.getParameter(ext ? ext.UNMASKED_VENDOR_WEBGL : gl.VENDOR)),
                version: String(gl.getParameter(gl.VERSION)),
                webgl2: app.renderer.context.webGLVersion === 2,
            });
        } catch (e) {
            console.warn('[CoreEngine] 读不到显卡信息', e);
        }
    }

    // ==================== 公开 API ====================

    return {
        /**
         * 初始化渲染引擎。已有实例时先销毁。
         * @param {object} next - 要显示的图片或视频，字段见文件头的 source
         * @param {'wallpaper'|'preview'} engineMode
         * @param {HTMLElement} [previewContainer] - 预览模式的画布容器，默认 #preview-container
         * @returns {Promise<void>}
         */
        init(next, engineMode, previewContainer) {
            if (app) this.destroy();
            mode = engineMode === 'preview' ? 'preview' : 'wallpaper';
            container = mode === 'preview'
                ? (previewContainer || document.getElementById('preview-container'))
                : null;

            const { w, h } = viewSize();
            const options = {
                width: w,
                height: h,
                backgroundColor: 0x000000,
                antialias: true,
                resolution: window.devicePixelRatio || 1,
                autoDensity: true,
            };
            if (mode === 'wallpaper') options.resizeTo = window;
            app = new PIXI.Application(options);
            reportGpu();
            app.ticker.maxFPS = MAX_FPS;
            paused = false;
            idleTracker.reset();

            // ---- WebGL Context 丢失处理（Android 后台会回收 GPU） ----
            // 用 on 属性而不是 addEventListener，destroy() 置 null 就能挡住旧 canvas 的异步事件
            const canvas = app.view;
            canvas.onwebglcontextlost = (e) => {
                if (!app) return;
                e.preventDefault();
                glLost = true;
                app.ticker.stop();
                console.warn('[WebGL] Context lost, 渲染已暂停');
            };
            canvas.onwebglcontextrestored = () => {
                if (!app) return;
                console.log('[WebGL] Context restored, 正在恢复纹理...');
                load(source, { cacheBust: true, forceNew: true }).catch((err) => {
                    console.error('[WebGL] 恢复时加载失败', err);
                }).then(() => {
                    glLost = false;
                    wake();
                    console.log('[WebGL] 完全恢复');
                });
            };

            if (mode === 'preview' && container) {
                // 旧界面的静态占位 canvas
                const staticCanvas = document.getElementById('preview-canvas');
                if (staticCanvas) staticCanvas.remove();
                container.appendChild(canvas);
            } else {
                document.body.appendChild(canvas);
            }

            app.ticker.add(updateLoop);
            return load(next).then(() => {
                console.log('[CoreEngine] 初始化完成 (' + mode + ' 模式)');
            });
        },

        /** 预览模式：把画布挪到另一个容器（切页签时用），按新容器尺寸重算 */
        mount(el) {
            if (mode !== 'preview' || !el) return;
            container = el;
            if (app && app.view.parentNode !== el) el.appendChild(app.view);
            fitRenderer();
            wake();
        },

        /** 窗口或容器尺寸变化 */
        resize() {
            fitRenderer();
            wake();
        },

        /**
         * 更新视差参数（写进 WallpaperConfig，未初始化时也可以调用）
         * @param {{parallaxMultiplier?: number, smoothness?: number, focusDepth?: number}} p
         */
        setParams(p) {
            if (!p) return;
            for (const key of ['parallaxMultiplier', 'smoothness', 'focusDepth']) {
                if (p[key] !== undefined && p[key] !== null) WallpaperConfig[key] = Number(p[key]);
            }
            wake();
        },

        /** 显示原图或深度图（深度图视图同样有视差） */
        setView(next) {
            view = next === 'depth' ? 'depth' : 'image';
            applyView();
            wake();
        },

        /**
         * 倾斜输入
         * @param {number} x - 归一化的 X 轴倾斜 [-1, 1]
         * @param {number} y - 归一化的 Y 轴倾斜 [-1, 1]
         */
        setSensorTarget(x, y) {
            // NaN 进来以后插值永远是 NaN：画面坏掉，停帧判断也永远不成立
            if (!Number.isFinite(x) || !Number.isFinite(y)) return;
            if (x === targetX && y === targetY) return;
            targetX = x;
            targetY = y;
            wake();
        },

        /** 桌面滑动偏移 (Engine.onOffsetsChanged 推送)，xOffset ∈ [0, 1] */
        setDesktopOffset(xOffset) {
            const next = (xOffset - 0.5) * 2;  // 中心化到 [-1, 1]
            if (next === desktopOffsetX) return;
            // 桌面偏移没有插值，直接生效；唤醒出几帧把新偏移画出来
            desktopOffsetX = next;
            wake();
        },

        /** 暂停渲染和视频（壁纸不可见） */
        pause() {
            paused = true;
            if (app) app.ticker.stop();
            if (bgVideo) bgVideo.pause();
        },

        /** 恢复渲染，视频接着播；上次没加载成功或中途出错的视频重新加载一次 */
        resume() {
            paused = false;
            if (bgVideo) bgVideo.play();
            if (app && needsReload && source) {
                load(source, { forceNew: true }).catch((err) => console.warn('[CoreEngine] 重新加载视频失败: ' + err.message));
            }
            wake();
        },

        /** 累计渲染帧数（调试和验证停帧用） */
        getFrameCount() { return frameCount; },

        /** 当前画面的像素尺寸（视频是裁剪后的） */
        getImageSize() { return { width: bgWidth, height: bgHeight }; },

        /**
         * 更换壁纸（热替换纹理，不重建 Pixi 实例）
         * @param {object} next - 字段见文件头的 source
         * @returns {Promise<void>}
         */
        reload(next) {
            if (!app) return Promise.resolve();
            return load(next, { cacheBust: true });
        },

        /**
         * 销毁 Pixi 实例，释放 WebGL 上下文和显存。
         * MainActivity.onStop 时调用，防止和壁纸服务的 WebView 同时占两份显存。
         */
        destroy() {
            loadSeq++;   // 还在加载的作废
            if (bgVideo) bgVideo.destroy();
            bgVideo = null;
            loadedVideoUrl = null;
            needsReload = false;
            if (app) {
                const canvas = app.view;
                if (canvas) {
                    canvas.onwebglcontextlost = null;
                    canvas.onwebglcontextrestored = null;
                }
                app.ticker.stop();
                app.stage.removeChildren();
                // destroy(true) 删除 canvas 并释放 WebGL 上下文
                app.destroy(true, { children: true, texture: true, baseTexture: true });
                app = null;
            }
            screenSprite = null;
            filter = null;
            bgTexture = null;
            depthTexture = null;
            glLost = false;
            console.log('[CoreEngine] 已销毁，GPU 资源已释放');
        },

        /** Pixi Application（调试用） */
        getApp() { return app; },
    };
})();
