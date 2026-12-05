package com.wallpaper.live3d

import android.app.Application
import android.os.Build
import android.os.Process
import com.wallpaper.live3d.diag.CrashHandler
import com.wallpaper.live3d.diag.DiagLog

class Wallpaper3DApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // 主界面和壁纸服务在同一个进程里，日志和崩溃处理在这里装一次
        DiagLog.init(this)
        CrashHandler.install(this)
        // 每次进程启动一行分隔，诊断报告里能分出每次运行
        DiagLog.i(
            "[App]",
            "===== 进程启动 v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · pid ${Process.myPid()}" +
                " · Android ${Build.VERSION.RELEASE} · ${Build.MANUFACTURER} ${Build.MODEL} =====",
        )
    }
}
