package com.wallpaper.live3d.config

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConfigManagerTest {

    @Test
    fun sanitize_intParamsRoundAndClamp() {
        assertEquals(100, ConfigManager.sanitize(ConfigManager.KEY_PARALLAX, 150.0))
        assertEquals(5, ConfigManager.sanitize(ConfigManager.KEY_PARALLAX, 1.0))
        assertEquals(13, ConfigManager.sanitize(ConfigManager.KEY_PARALLAX, 12.6))
        assertEquals(5, ConfigManager.sanitize(ConfigManager.KEY_BLUR, 5.0))
        assertEquals(30, ConfigManager.sanitize(ConfigManager.KEY_BLUR, 99.0))
    }

    @Test
    fun sanitize_floatParamsClamp() {
        assertEquals(0.30f, ConfigManager.sanitize(ConfigManager.KEY_SMOOTHNESS, 0.5))
        assertEquals(0.05f, ConfigManager.sanitize(ConfigManager.KEY_SMOOTHNESS, 0.05))
        assertEquals(0f, ConfigManager.sanitize(ConfigManager.KEY_FOCUS, -1.0))
        assertEquals(60f, ConfigManager.sanitize(ConfigManager.KEY_MAX_TILT, 90.0))
        assertEquals(3f, ConfigManager.sanitize(ConfigManager.KEY_DEAD_ZONE, 3.0))
    }

    @Test
    fun sanitize_rejectsNonParamsAndNaN() {
        assertNull(ConfigManager.sanitize(ConfigManager.KEY_CURRENT_IMAGE, 1.0))
        assertNull(ConfigManager.sanitize("unknown", 1.0))
        assertNull(ConfigManager.sanitize(ConfigManager.KEY_DEAD_ZONE, Double.NaN))
    }

    @Test
    fun getAll_includesWallpaperFiles() {
        val config = ConfigManager(FakeSharedPreferences())
        config.setWallpaper("wp_1.jpg", "depth_1.png")
        val all = config.getAll()
        assertEquals("wp_1.jpg", all.getString(ConfigManager.KEY_CURRENT_IMAGE))
        assertEquals("depth_1.png", all.getString(ConfigManager.KEY_DEPTH_FILE))
        assertEquals(10, all.getInt(ConfigManager.KEY_PARALLAX))
    }

    @Test
    fun getAll_freshInstallHasEmptyWallpaper() {
        val all = ConfigManager(FakeSharedPreferences()).getAll()
        assertEquals("", all.getString(ConfigManager.KEY_CURRENT_IMAGE))
        assertEquals("", all.getString(ConfigManager.KEY_DEPTH_FILE))
    }

    @Test
    fun blur_freshInstallDefaultsTo5() {
        val all = ConfigManager(FakeSharedPreferences()).getAll()
        assertEquals(5, all.getInt(ConfigManager.KEY_BLUR))
    }

    @Test
    fun blur_oldDefault8ReadsAs5() {
        // 旧版本"恢复推荐值"会把 8 存进去，当成没调过
        val prefs = FakeSharedPreferences()
        prefs.edit().putInt(ConfigManager.KEY_BLUR, 8).apply()
        assertEquals(5, ConfigManager(prefs).getAll().getInt(ConfigManager.KEY_BLUR))
    }

    @Test
    fun blur_oldCustomValueKept() {
        val prefs = FakeSharedPreferences()
        prefs.edit().putInt(ConfigManager.KEY_BLUR, 12).apply()
        assertEquals(12, ConfigManager(prefs).getAll().getInt(ConfigManager.KEY_BLUR))
    }

    @Test
    fun blur_savedAfterMigrationKeeps8() {
        // 改成 5 之后用户自己调回 8，不能再被改掉
        val prefs = FakeSharedPreferences()
        prefs.edit().putInt(ConfigManager.KEY_BLUR, 8).apply()
        val config = ConfigManager(prefs)
        config.applyParams(JSONObject().put(ConfigManager.KEY_BLUR, 8))
        assertEquals(8, config.getAll().getInt(ConfigManager.KEY_BLUR))
    }

    @Test
    fun keySets() {
        assertEquals(6, ConfigManager.PARAM_KEYS.size)
        assertEquals(
            setOf(ConfigManager.KEY_PARALLAX, ConfigManager.KEY_SMOOTHNESS, ConfigManager.KEY_FOCUS),
            ConfigManager.RENDER_KEYS,
        )
    }

    // ==================== 界面主题 ====================

    @Test
    fun theme_defaultsToDark() {
        val config = ConfigManager(FakeSharedPreferences())
        assertEquals("dark", config.theme())
        assertEquals("dark", config.getAll().getString(ConfigManager.KEY_THEME))
    }

    @Test
    fun theme_setThemeRoundTrips() {
        val config = ConfigManager(FakeSharedPreferences())
        config.setTheme("light")
        assertEquals("light", config.theme())
        assertEquals("light", config.getAll().getString(ConfigManager.KEY_THEME))
        config.setTheme("system")
        assertEquals("system", config.theme())
    }

    @Test
    fun theme_invalidFallsBackToDark() {
        assertEquals("dark", ConfigManager.sanitizeTheme("blue"))
        assertEquals("dark", ConfigManager.sanitizeTheme(null))
        val prefs = FakeSharedPreferences()
        prefs.edit().putString(ConfigManager.KEY_THEME, "blue").apply()
        assertEquals("dark", ConfigManager(prefs).theme())
        val config = ConfigManager(FakeSharedPreferences())
        config.setTheme("purple")
        assertEquals("dark", config.theme())
    }

    @Test
    fun theme_resolveDark() {
        assertEquals(true, ConfigManager.resolveDark("dark", false))
        assertEquals(false, ConfigManager.resolveDark("light", true))
        assertEquals(true, ConfigManager.resolveDark("system", true))
        assertEquals(false, ConfigManager.resolveDark("system", false))
        assertEquals(true, ConfigManager.resolveDark("blue", false))
    }

    @Test
    fun theme_saveConfigIgnoresTheme() {
        val config = ConfigManager(FakeSharedPreferences())
        config.applyParams(JSONObject("""{"theme":"light"}"""))
        assertEquals("dark", config.theme())
    }

    // ==================== 视频壁纸 ====================

    @Test
    fun wallpaper_oldConfigIsImage() {
        // 1.3.0 及以前只有这两个键
        val prefs = FakeSharedPreferences()
        prefs.edit().putString(ConfigManager.KEY_CURRENT_IMAGE, "wp_1.jpg")
            .putString(ConfigManager.KEY_DEPTH_FILE, "depth_1.png").apply()
        val w = ConfigManager(prefs).wallpaperJson()
        assertEquals("image", w.getString("type"))
        assertEquals("wp_1.jpg", w.getString("file"))
        assertEquals("depth_1.png", w.getString("depth"))
        assertEquals("depth", w.getString("effect"))
        assertEquals(true, w.isNull("crop"))
    }

    @Test
    fun wallpaper_videoRoundTrips() {
        val config = ConfigManager(FakeSharedPreferences())
        config.setVideoWallpaper("vid_1.mp4", "", "pan", """{"x":0.25,"y":0,"w":0.5,"h":1}""")
        val w = config.wallpaperJson()
        assertEquals("video", w.getString("type"))
        assertEquals("vid_1.mp4", w.getString("file"))
        assertEquals("", w.getString("depth"))
        assertEquals("pan", w.getString("effect"))
        assertEquals(0.25, w.getJSONObject("crop").getDouble("x"), 1e-9)
        assertEquals(0.5, w.getJSONObject("crop").getDouble("w"), 1e-9)
        // 页面启动时从 getConfig 拿的是同一份
        assertEquals(w.toString(), config.getAll().getJSONObject("wallpaper").toString())
        assertEquals("vid_1.mp4", config.getString(ConfigManager.KEY_CURRENT_IMAGE))
    }

    @Test
    fun wallpaper_imageAfterVideoClearsVideoSettings() {
        val config = ConfigManager(FakeSharedPreferences())
        config.setVideoWallpaper("vid_1.mp4", "depth_1.png", "depth", """{"x":0,"y":0,"w":0.5,"h":1}""")
        config.setWallpaper("wp_2.jpg", "depth_2.png")
        val w = config.wallpaperJson()
        assertEquals("image", w.getString("type"))
        assertEquals("depth", w.getString("effect"))
        assertEquals(true, w.isNull("crop"))
    }

    @Test
    fun effect_unknownIsNone() {
        assertEquals("none", ConfigManager.sanitizeEffect("zoom"))
        assertEquals("none", ConfigManager.sanitizeEffect(null))
        assertEquals("depth", ConfigManager.sanitizeEffect("depth"))
        assertEquals("pan", ConfigManager.sanitizeEffect("pan"))
    }

    @Test
    fun crop_clampedOrDropped() {
        val c = JSONObject(ConfigManager.sanitizeCrop("""{"x":-0.1,"y":0.5,"w":2,"h":0.9}"""))
        assertEquals(0.0, c.getDouble("x"), 1e-9)
        assertEquals(0.5, c.getDouble("y"), 1e-9)
        assertEquals(1.0, c.getDouble("w"), 1e-9)
        assertEquals(0.5, c.getDouble("h"), 1e-9)
        for (bad in listOf(null, "", "null", "abc", "{}", """{"x":0,"y":0,"w":0,"h":1}""", """{"x":1,"y":0,"w":1,"h":1}""", """{"x":"a","y":0,"w":1,"h":1}""")) {
            assertEquals("$bad", "", ConfigManager.sanitizeCrop(bad))
        }
    }
}
