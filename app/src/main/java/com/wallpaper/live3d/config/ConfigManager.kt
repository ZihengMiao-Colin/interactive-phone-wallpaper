package com.wallpaper.live3d.config

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

/**
 * ============================================================================
 * ConfigManager — SharedPreferences 封装（App 和壁纸服务共用）
 * ============================================================================
 *
 * 持久化键值:
 *   parallaxMultiplier (int)   - 视差强度, 默认 10 (5~100)
 *   smoothness (float)         - 跟手程度, 默认 0.05 (0.01~0.30)
 *   focusDepth (float)         - 对焦深度, 默认 0.5 (0~1)
 *   deadZoneDeg (float)        - 静止范围, 默认 3.0 (0~10)
 *   maxTiltDeg (float)         - 最大倾斜, 默认 30.0 (10~60)
 *   blurRadius (int)           - 边缘平滑, 默认 5 (0~30)
 *   blurRadiusVersion (int)    - 边缘平滑默认值从 8 改成 5 的标记（见 blurRadius()）
 *   currentImage (string)      - 桌面壁纸正在用的图片或视频文件名（只有"应用壁纸"时写）
 *   depthFile (string)         - 桌面壁纸正在用的深度图文件名（同上）
 *   wallpaperType (string)     - image | video，没有就是 image（1.3.0 及以前没有这个键）
 *   videoEffect (string)       - 视频壁纸的效果 none 不动 | depth 3D 视差 | pan 整体平移
 *   videoCrop (string)         - 视频的裁剪区域 {"x","y","w","h"}（相对原画面的比例），空 = 不裁
 *   hideDebugPanel (boolean)   - 隐藏调试面板, 默认 true
 *   theme (string)             - 界面主题 dark | light | system, 默认 dark（只管 App 界面，壁纸服务不看）
 *
 * SharedPreferences 在进程内是单例：不同 ConfigManager 实例写的改动，
 * 其他实例注册的监听器都能收到（壁纸服务靠这个实时同步）。
 */
class ConfigManager(private val prefs: SharedPreferences) {

    constructor(context: Context) : this(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE))

    companion object {
        private const val PREFS_NAME = "wallpaper3d_config"

        // 键名
        const val KEY_PARALLAX = "parallaxMultiplier"
        const val KEY_SMOOTHNESS = "smoothness"
        const val KEY_FOCUS = "focusDepth"
        const val KEY_DEAD_ZONE = "deadZoneDeg"
        const val KEY_MAX_TILT = "maxTiltDeg"
        const val KEY_BLUR = "blurRadius"
        const val KEY_CURRENT_IMAGE = "currentImage"
        const val KEY_DEPTH_FILE = "depthFile"
        const val KEY_TYPE = "wallpaperType"
        const val KEY_EFFECT = "videoEffect"
        const val KEY_CROP = "videoCrop"
        const val KEY_HIDE_DEBUG = "hideDebugPanel"
        const val KEY_THEME = "theme"
        private const val KEY_BLUR_VERSION = "blurRadiusVersion"

        private val THEMES = setOf("dark", "light", "system")

        /** 决定桌面上显示什么的键（变了壁纸服务要重新加载） */
        val WALLPAPER_KEYS: Set<String> = setOf(KEY_CURRENT_IMAGE, KEY_DEPTH_FILE, KEY_TYPE, KEY_EFFECT, KEY_CROP)

        private val EFFECTS = setOf("none", "depth", "pan")

        /** 视频效果只认 none / depth / pan，其他值（含 null）当 none */
        fun sanitizeEffect(value: String?): String = if (value in EFFECTS) value!! else "none"

        /** 裁剪区域的边长小于这个就当坏数据（和桌面 shared/crop.js 一致） */
        private const val MIN_CROP = 0.01

        /** 裁剪区域收回 0 ~ 1 以内；读不出来或太小返回空字符串（= 不裁） */
        fun sanitizeCrop(json: String?): String {
            val o = try {
                JSONObject(json ?: return "")
            } catch (_: Exception) {
                return ""
            }
            val v = listOf("x", "y", "w", "h").map { o.optDouble(it, Double.NaN) }
            if (v.any { it.isNaN() || it.isInfinite() }) return ""
            val x = v[0].coerceIn(0.0, 1.0)
            val y = v[1].coerceIn(0.0, 1.0)
            val w = minOf(v[2] + minOf(v[0], 0.0), 1 - x)
            val h = minOf(v[3] + minOf(v[1], 0.0), 1 - y)
            if (w < MIN_CROP || h < MIN_CROP) return ""
            return JSONObject().put("x", x).put("y", y).put("w", w).put("h", h).toString()
        }

        /** 界面主题只认 dark / light / system，其他值（含 null）当 dark */
        fun sanitizeTheme(value: String?): String = if (value in THEMES) value!! else "dark"

        /** 按设置和系统当前深浅算出界面是不是深色 */
        fun resolveDark(theme: String, systemDark: Boolean): Boolean = when (sanitizeTheme(theme)) {
            "light" -> false
            "system" -> systemDark
            else -> true
        }

        /**
         * 边缘平滑的旧默认值。视差改成光线步进后默认值改成 5（和桌面一致）；
         * 旧版本"恢复推荐值"会把 8 存进去，没有 blurRadiusVersion 标记时存着的 8 当成没调过，读成新默认值。
         * 保存边缘平滑时一起写标记，之后用户自己调回 8 不会再被改。
         */
        private const val LEGACY_BLUR_DEFAULT = 8
        private const val BLUR_VERSION = 2

        /** 参数的默认值和范围；isInt 的存成 Int，其余存成 Float */
        private class Param(val default: Double, val min: Double, val max: Double, val isInt: Boolean)

        private val PARAMS = linkedMapOf(
            KEY_PARALLAX to Param(10.0, 5.0, 100.0, true),
            KEY_SMOOTHNESS to Param(0.05, 0.01, 0.30, false),
            KEY_FOCUS to Param(0.5, 0.0, 1.0, false),
            KEY_DEAD_ZONE to Param(3.0, 0.0, 10.0, false),
            KEY_MAX_TILT to Param(30.0, 10.0, 60.0, false),
            KEY_BLUR to Param(5.0, 0.0, 30.0, true),
        )

        /** 界面能改的参数 */
        val PARAM_KEYS: Set<String> = PARAMS.keys

        /** 渲染引擎要用的参数（变了要推给壁纸页） */
        val RENDER_KEYS: Set<String> = setOf(KEY_PARALLAX, KEY_SMOOTHNESS, KEY_FOCUS)

        /** 参数值钳到范围内，整数参数四舍五入；不是参数键或不是数字返回 null */
        fun sanitize(key: String, value: Double): Number? {
            val p = PARAMS[key] ?: return null
            if (value.isNaN()) return null
            val v = value.coerceIn(p.min, p.max)
            return if (p.isInt) Math.round(v).toInt() else v.toFloat()
        }
    }

    /** 读一个参数的当前值（Int 或 Float） */
    private fun param(key: String): Number {
        if (key == KEY_BLUR) return blurRadius()
        val p = PARAMS.getValue(key)
        return if (p.isInt) prefs.getInt(key, p.default.toInt()) else prefs.getFloat(key, p.default.toFloat())
    }

    /** 边缘平滑：没有新版本标记、存着的还是旧默认值 8 的，读成新默认值 */
    private fun blurRadius(): Int {
        val default = PARAMS.getValue(KEY_BLUR).default.toInt()
        val v = prefs.getInt(KEY_BLUR, default)
        val migrated = prefs.getInt(KEY_BLUR_VERSION, 0) == BLUR_VERSION
        return if (!migrated && v == LEGACY_BLUR_DEFAULT) default else v
    }

    /** 返回所有配置 */
    fun getAll(): JSONObject = JSONObject().apply {
        for (key in PARAM_KEYS) put(key, param(key))
        // 必须写明 this@ConfigManager：apply 里直接写 getString 会调到 JSONObject.getString（抛异常）
        put(KEY_CURRENT_IMAGE, this@ConfigManager.getString(KEY_CURRENT_IMAGE))
        put(KEY_DEPTH_FILE, this@ConfigManager.getString(KEY_DEPTH_FILE))
        put("wallpaper", wallpaperJson())
        put(KEY_HIDE_DEBUG, prefs.getBoolean(KEY_HIDE_DEBUG, true))
        put(KEY_THEME, theme())
    }

    /** 界面主题：dark | light | system */
    fun theme(): String = sanitizeTheme(prefs.getString(KEY_THEME, null))

    fun setTheme(value: String) {
        prefs.edit().putString(KEY_THEME, sanitizeTheme(value)).apply()
    }

    /** 推给渲染引擎的参数 {parallaxMultiplier, smoothness, focusDepth} */
    fun paramsJson(): JSONObject = JSONObject().apply {
        for (key in RENDER_KEYS) put(key, param(key))
    }

    /** 保存界面传来的参数：只认 PARAM_KEYS，按范围钳住；currentImage / depthFile 等一律忽略 */
    fun applyParams(json: JSONObject) {
        val editor = prefs.edit()
        for (key in PARAM_KEYS) {
            if (!json.has(key)) continue
            when (val v = sanitize(key, json.optDouble(key, Double.NaN))) {
                is Int -> editor.putInt(key, v)
                is Float -> editor.putFloat(key, v)
                else -> {}
            }
        }
        if (json.has(KEY_BLUR)) editor.putInt(KEY_BLUR_VERSION, BLUR_VERSION)
        editor.apply()
    }

    /** 应用图片壁纸：一次写入图片和深度图，壁纸服务只会收到一组改动 */
    fun setWallpaper(image: String, depthFile: String) = putWallpaper("image", image, depthFile, "", "")

    /** 应用视频壁纸。depthFile 可以为空（不动、整体平移用不到） */
    fun setVideoWallpaper(video: String, depthFile: String, effect: String, cropJson: String) =
        putWallpaper("video", video, depthFile, sanitizeEffect(effect), sanitizeCrop(cropJson))

    private fun putWallpaper(type: String, file: String, depthFile: String, effect: String, crop: String) {
        prefs.edit()
            .putString(KEY_TYPE, type)
            .putString(KEY_CURRENT_IMAGE, file)
            .putString(KEY_DEPTH_FILE, depthFile)
            .putString(KEY_EFFECT, effect)
            .putString(KEY_CROP, crop)
            .apply()
    }

    /**
     * 桌面壁纸正在用的：{type: image|video, file, depth, effect: none|depth|pan, crop: {x,y,w,h}|null}。
     * 图片的 effect 总是 depth、不带 crop（图片在导入时就裁好了）。
     */
    fun wallpaperJson(): JSONObject {
        val video = getString(KEY_TYPE) == "video"
        val crop = if (video) sanitizeCrop(getString(KEY_CROP)) else ""
        return JSONObject()
            .put("type", if (video) "video" else "image")
            .put("file", getString(KEY_CURRENT_IMAGE))
            .put("depth", getString(KEY_DEPTH_FILE))
            .put("effect", if (video) sanitizeEffect(getString(KEY_EFFECT)) else "depth")
            .put("crop", if (crop.isEmpty()) JSONObject.NULL else JSONObject(crop))
    }

    fun registerListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun unregisterListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
    }

    /** 获取 SharedPreferences.Editor 用于部分更新 */
    fun edit(): SharedPreferences.Editor = prefs.edit()

    /** 读取单个字符串值 */
    fun getString(key: String, default: String = ""): String = prefs.getString(key, default) ?: default

    /** 读取单个浮点值 */
    fun getFloat(key: String, default: Float = 0f): Float = prefs.getFloat(key, default)
}
