/**
 * wallpaper-page.js — "壁纸"页：选图片或视频 → 裁剪 → （视频选效果）→ 生成并应用
 *
 * 选图、裁剪、换效果只改 App.state.selected，桌面壁纸要点主按钮才换。
 * 主按钮只有一个，做什么看当前状态（nextStep）：要生成深度图时，生成完自动应用，免得生成完忘了点应用。
 * 应用 = Bridge.applyWallpaper / applyVideoWallpaper 写配置，壁纸服务马上同步。
 *
 * 视频不重新编码，只记裁剪区域；深度图用时长 30% 处、裁剪后的那一帧生成，整段视频共用。
 */

'use strict';

(() => {
    const $ = (id) => document.getElementById(id);
    const blurText = (v) => (v === 0 ? '关闭' : v + 'px');

    const VIDEO_UNSUPPORTED = '这个视频格式不支持，换成 MP4 或 WebM 试试';
    /** 从视频取的一帧的最长边：深度图最大也只输出 1920 */
    const FRAME_MAX_SIDE = 1920;
    const EFFECT_NOTES = {
        none: '循环播放，不跟着手机动',
        depth: '取视频里的一帧生成深度图，整段共用；镜头固定的视频效果最好',
        pan: '整个画面跟着手机倾斜平移，会稍微放大一点',
    };

    /** 正在导入视频（null = 没在导入）：先复制，复制完再读画面 */
    let importing = null;
    /** 正在为哪张图生成深度图（null = 没在生成）；blur 是用的边缘平滑，frame 是从视频里取的那一帧，用完要删 */
    let generating = null;
    /** 选中的深度图是按多大的边缘平滑生成的（启动时不知道，当作和设置里一样） */
    let depthBlur = 0;
    let progress = { percent: 0, text: '' };
    let depthError = null;
    let resolution = '';
    let viewSeg = null;
    let effectSeg = null;

    function screenAspect() {
        const p = App.state.platform;
        return p.screenWidth && p.screenHeight ? p.screenWidth / p.screenHeight : window.innerWidth / window.innerHeight;
    }

    // ==================== 渲染 ====================

    function renderStatusChip() {
        const active = App.state.status.wallpaperActive;
        $('wp-status-chip').className = 'chip status-chip' + (active ? ' ok' : '');
        $('wp-status-text').textContent = active ? '已设为桌面壁纸' : '未设为桌面壁纸';
    }

    function renderDepthStatus() {
        const sel = App.state.selected;
        const box = $('wp-depth-status');
        let kind, icon, label, sub = '';
        const percent = importing ? importing.percent : progress.percent;
        if (importing) {
            kind = 'busy'; icon = 'loader-circle'; label = importing.reading ? '正在读取视频画面' : '正在导入视频';
            sub = importing.reading ? '' : percent + '%';
        } else if (generating) {
            kind = 'busy'; icon = 'loader-circle'; label = '正在生成深度图'; sub = progress.percent + '%';
        } else if (depthError) {
            kind = 'error'; icon = 'circle-alert'; label = '生成失败，可以重试';
        } else if (sel.depth) {
            kind = 'ready'; icon = 'circle-check'; label = '深度图已就绪';
        } else if (sel.image) {
            kind = 'none'; icon = 'info'; label = '还没有深度图'; sub = '生成后可以预览视差';
        } else {
            kind = 'none'; icon = 'info'; label = '还没有选择图片或视频';
        }
        box.className = 'status ' + kind;
        Controls.setChildren(box, Icons.svg(icon, 'i' + (kind === 'busy' ? ' spin' : '')),
            Controls.el('span', 'label', label), Controls.el('span', 'sub', sub));

        $('wp-progress').hidden = !generating && !importing;
        $('wp-progress').firstElementChild.style.width = percent + '%';
        const text = $('wp-progress-text');
        text.hidden = !!importing || (!generating && !depthError);
        text.classList.toggle('error', !!depthError && !generating);
        text.textContent = generating ? progress.text : (depthError || '');
    }

    /**
     * 主按钮现在该做什么：
     * 'generate' 生成深度图并应用 | 'apply' 直接应用 | 'set' 配置里已经是这张，只差在系统里设成动态壁纸 | 'none' 正在使用，没事可做
     */
    function nextStep() {
        const sel = App.state.selected;
        const needsDepth = App.needsDepth(sel);
        if (needsDepth && (!sel.depth || App.state.config.blurRadius !== depthBlur)) return 'generate';
        if (!App.isSelectedApplied()) return 'apply';
        if (!App.state.status.wallpaperActive) return 'set';
        return needsDepth ? 'generate' : 'none';
    }

    function renderMainButton() {
        const sel = App.state.selected;
        const step = nextStep();
        const btn = $('wp-apply');
        const text = {
            generate: sel.depth ? '重新生成并应用' : '生成并应用',
            apply: '应用壁纸',
            set: '设为桌面壁纸',
            none: '正在使用这个视频',
        }[step];
        btn.querySelector('use').setAttribute('href', step === 'generate' ? '#i-wand-sparkles' : '#i-check');
        btn.querySelector('span').textContent = generating ? '生成中…' : text;
        btn.disabled = !!generating || !!importing || !sel.image || step === 'none';
    }

    function render() {
        const sel = App.state.selected;
        const applied = App.isSelectedApplied();
        const active = App.state.status.wallpaperActive;
        const busy = !!generating || !!importing;
        const isVideo = sel.type === 'video';
        const needsDepth = App.needsDepth(sel);
        const showStatus = busy || needsDepth;

        renderStatusChip();
        renderDepthStatus();
        $('wp-res').textContent = resolution;
        // 配置里是这张、并且本应用确实是桌面壁纸，才算"使用中"
        $('wp-in-use').hidden = !(applied && active);
        $('wp-view').hidden = !needsDepth || !sel.depth;

        // 视频多一组效果；"不动""整体平移"用不到深度图，相关的都收起来
        $('wp-video-ctrl').hidden = !isVideo;
        $('wp-status-part').hidden = !showStatus;
        $('wp-video-divider').hidden = !isVideo || !showStatus;
        $('wp-blur-part').hidden = !needsDepth;
        $('wp-blur-divider').hidden = !needsDepth;
        if (isVideo) {
            effectSeg.set(sel.effect);
            $('wp-effect-note').textContent = EFFECT_NOTES[sel.effect];
        }

        $('wp-pick').disabled = busy;
        $('wp-blur').disabled = busy;
        renderMainButton();
    }

    // ==================== 预览 ====================

    async function showSelected() {
        const sel = App.state.selected;
        try {
            const size = await Preview.show(sel);
            resolution = size ? size.width + '×' + size.height : '';
        } catch (e) {
            console.error('[WallpaperPage] 预览加载失败', e);
            resolution = '';
            Shell.toast('预览加载失败', 'error');
        }
        render();
    }

    function setView(view) {
        viewSeg.set(view);
        Preview.setView(view);
    }

    // ==================== 选图、导入视频 ====================

    /**
     * 打开图片选择器时 onStop 已经销毁了引擎，回来时又因为裁剪界面开着跳过了重建；
     * 没走"确认"这条路（取消、图片打不开、保存失败）就在这里把原来的预览建回来。
     */
    function ensurePreview() {
        if (!CoreEngine.getApp()) showSelected();
    }

    /** 换成新导入的图片或视频，之前选过、没用上的文件删掉 */
    async function select(selection) {
        App.state.selected = selection;
        depthError = null;
        Bridge.cleanUnused(selection.image, selection.depth);
        App.emit('selected');
        setView('image');
        await showSelected();
    }

    window.onImageSelected = async (pickedName, error) => {
        if (!pickedName) {
            Shell.toast(error || '图片保存失败', 'error');
            ensurePreview();
            return;
        }
        const dataUrl = await Cropper.open(pickedName, screenAspect());
        if (!dataUrl) {
            Bridge.discardPickedImage(pickedName);
            ensurePreview();
            return;
        }
        const name = Bridge.saveCroppedImage(pickedName, dataUrl);
        if (!name) {
            Shell.toast('保存裁剪结果失败', 'error');
            ensurePreview();
            return;
        }
        await select({ type: 'image', image: name, depth: '', effect: 'depth', crop: null });
    };

    /**
     * 取视频的一帧。App 在后台时页面放不了视频（导入大视频时用户很可能切出去了），
     * 所以先等回到前台；取到一半切出去的，回来再取一次。
     */
    async function captureFrame(file, crop) {
        for (;;) {
            await App.whenForeground();
            try {
                return await VideoSource.capture(Bridge.localUrl('wallpapers', file), crop, FRAME_MAX_SIDE);
            } catch (e) {
                if (!App.isBackground()) throw e;
            }
        }
    }

    window.onVideoImport = (percent) => {
        const first = !importing;
        importing = { percent, reading: false };
        if (first) render();
        else renderDepthStatus();
    };

    window.onVideoSelected = async (fileName, error) => {
        function giveUp(message) {
            importing = null;
            if (fileName) Bridge.discardPickedImage(fileName);
            if (message) Shell.toast(message, 'error');
            render();
            ensurePreview();
        }
        if (!fileName) {
            giveUp(error || '视频导入失败，换一个试试');
            return;
        }
        importing = { percent: 100, reading: true };
        render();
        let frame;
        try {
            frame = await captureFrame(fileName, null);
        } catch (e) {
            console.error('[WallpaperPage] 视频读不出画面', e);
            giveUp(VIDEO_UNSUPPORTED);
            return;
        }
        const crop = await Cropper.openFrame(frame.dataUrl, screenAspect());
        if (!crop) {
            giveUp(null);
            return;
        }
        importing = null;
        await select({ type: 'video', image: fileName, depth: '', effect: 'none', crop });
    };

    function changeEffect(effect) {
        App.state.selected = { ...App.state.selected, effect };
        App.emit('selected');
        if (effect !== 'depth') setView('image');
        render();
        showSelected();
    }

    // ==================== 主按钮：生成深度图、应用壁纸 ====================

    function onMainButton() {
        if (generating || importing || !App.state.selected.image) return;
        const step = nextStep();
        if (step === 'generate') generate();
        else if (step === 'apply') apply('已应用到桌面壁纸');
        else if (step === 'set') Bridge.openLiveWallpaperPicker();
    }

    /** 生成深度图，完成后在 onAIDepthReady 里自动应用 */
    async function generate() {
        const sel = App.state.selected;
        generating = { image: sel.image, blur: App.state.config.blurRadius, frame: '' };
        progress = { percent: 0, text: sel.type === 'video' ? '正在读取视频画面' : '准备中' };
        depthError = null;
        render();
        if (sel.type === 'video') {
            try {
                const shot = await captureFrame(sel.image, sel.crop);
                generating.frame = Bridge.saveVideoFrame(shot.dataUrl);
            } catch (e) {
                console.error('[WallpaperPage] 视频读不出画面', e);
            }
            if (!generating.frame) {
                generating = null;
                depthError = '读不出视频画面，再试一次';
                render();
                return;
            }
        }
        Bridge.generateDepth(generating.frame || sel.image, generating.blur);
    }

    window.onDepthProgress = (percent, text) => {
        if (!generating) return;
        progress = { percent, text };
        renderDepthStatus();
    };

    window.onAIDepthReady = async (fileName, error) => {
        if (!generating) return;
        const { image: forImage, blur } = generating;
        if (generating.frame) Bridge.discardPickedImage(generating.frame);
        generating = null;
        // 生成期间换了图（理论上按钮已锁住）：结果不属于当前选中的图，丢掉
        if (forImage !== App.state.selected.image) {
            render();
            return;
        }
        if (!fileName) {
            depthError = error || '生成失败';
            render();
            Shell.toast('深度图生成失败', 'error');
            return;
        }
        const next = { ...App.state.selected, depth: fileName };
        App.state.selected = next;
        depthBlur = blur;
        App.emit('selected');
        // 预览留在用户正在看的视图上，不自动切到深度图（和桌面不同）
        showSelected();

        // 还不是桌面壁纸时，应用会跳到系统页面；App 在后台时系统不让跳，等用户回来再说
        if (!App.state.status.wallpaperActive) await App.whenForeground();
        // 这期间换了图，或者视频换成了用不到深度图的效果：不替用户应用
        if (App.state.selected === next && App.needsDepth(next)) apply('已生成并应用到桌面壁纸');
        else Shell.toast('深度图已生成', 'ok');
    };

    /** @param {string} doneText - 已经是桌面壁纸、马上换好时的提示 */
    function apply(doneText) {
        const sel = App.state.selected;
        const active = sel.type === 'video'
            ? Bridge.applyVideoWallpaper(sel.image, sel.depth, sel.effect, sel.crop)
            : Bridge.applyWallpaper(sel.image, sel.depth);
        App.state.applied = { ...sel };
        App.emit('applied');
        render();
        // 本应用还不是壁纸时已经跳到系统的动态壁纸预览页，回来时 onAppResume 会刷新状态
        if (active) Shell.toast(doneText, 'ok');
    }

    // ==================== 初始化 ====================

    App.registerPage({
        name: 'wallpaper',
        init() {
            document.documentElement.style.setProperty('--screen-aspect', String(screenAspect()));
            const big = $('preview-big');
            Preview.mount(big);
            Shell.onTabChange((name) => { if (name === 'wallpaper') Preview.mount(big); });

            viewSeg = Controls.segmented($('wp-view'), (v) => Preview.setView(v));
            viewSeg.set('image');
            effectSeg = Controls.segmented($('wp-effect'), changeEffect);

            depthBlur = App.state.config.blurRadius;
            const blur = $('wp-blur');
            Controls.setRange(blur, App.state.config.blurRadius);
            $('wp-blur-val').textContent = blurText(App.state.config.blurRadius);
            Controls.bindRange(blur, $('wp-blur-val'), blurText, (v) => {
                App.state.config.blurRadius = v;
                App.saver.save({ blurRadius: v });
                renderMainButton();
            });
            App.on('config', () => {
                Controls.setRange(blur, App.state.config.blurRadius);
                $('wp-blur-val').textContent = blurText(App.state.config.blurRadius);
                renderMainButton();
            });

            $('wp-pick').addEventListener('click', () => Bridge.openMediaPicker());
            $('wp-apply').addEventListener('click', onMainButton);

            App.on('status', render);
            // 回到前台：onStop 时引擎已经销毁，裁剪中就先不动（确认后会重新显示）
            App.on('resume', () => {
                if (!Cropper.isOpen()) showSelected();
            });

            render();
            showSelected();
        },
    });
})();
