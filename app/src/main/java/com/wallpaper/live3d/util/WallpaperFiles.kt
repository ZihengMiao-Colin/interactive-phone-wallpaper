package com.wallpaper.live3d.util

import java.io.File

/**
 * 壁纸图片和深度图的文件命名与清理。
 *
 * 选图、裁剪、导入视频、生成深度图都写新文件（名字带时间戳），从不覆盖桌面壁纸正在用的那张；
 * 没用到的旧文件在 App 启动时、每次导入新图片或视频后清掉（视频很大，等不到下次启动）。
 */
object WallpaperFiles {

    /** "${prefix}_${时间戳}.$ext"，例如 wp_1700000000000.jpg */
    fun newName(prefix: String, ext: String, now: Long = System.currentTimeMillis()): String =
        "${prefix}_${now}.$ext"

    /**
     * 删掉 wallpapersDir 里除 keepFiles 以外的文件，删掉 depthDir 里除 keepDepths 以外的 *.png
     * （depthDir 里的 index.json 等其他文件不动）。目录不存在时什么都不做。
     */
    fun cleanUnreferenced(wallpapersDir: File, depthDir: File, keepFiles: Set<String>, keepDepths: Set<String>) {
        wallpapersDir.listFiles()?.forEach { f ->
            if (f.isFile && f.name !in keepFiles) f.delete()
        }
        depthDir.listFiles()?.forEach { f ->
            if (f.isFile && f.name.endsWith(".png") && f.name !in keepDepths) f.delete()
        }
    }
}
