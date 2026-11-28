import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

/**
 * 正式版签名：读仓库根目录的 keystore.properties（不进 git，格式见 keystore.properties.example）。
 * 没有这个文件时正式版不签名（得到 app-release-unsigned.apk，装不上），不会悄悄用调试密钥签。
 * 想在手机上先试正式版（混淆后的包）又还没有正式密钥时：./gradlew assembleRelease -PdebugSignRelease
 * 这样签出来的包和调试版同一个签名，能直接覆盖安装，但不能拿去发布。
 */
val releaseKeyProps = rootProject.file("keystore.properties").takeIf { it.exists() }?.let { file ->
    Properties().apply { file.inputStream().use { load(it) } }
}

android {
    namespace = "com.wallpaper.live3d"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.wallpaper.live3d"
        minSdk = 24
        targetSdk = 36
        versionCode = 3
        versionName = "1.2.0"

        // 只带手机用的两种处理器：64 位 arm（这几年的手机）和 32 位 arm（老手机）。
        // x86 / x86_64 只有模拟器和极少数平板用，ONNX Runtime 的库每份 18MB，不带
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    signingConfigs {
        if (releaseKeyProps != null) {
            create("release") {
                storeFile = file(releaseKeyProps.getProperty("storeFile"))
                storePassword = releaseKeyProps.getProperty("storePassword")
                keyAlias = releaseKeyProps.getProperty("keyAlias")
                keyPassword = releaseKeyProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = when {
                project.hasProperty("debugSignRelease") -> signingConfigs.getByName("debug")
                releaseKeyProps != null -> signingConfigs.getByName("release")
                else -> null
            }
            // 主界面 WebView 能不能用电脑 Chrome 远程调试：只给 -PdebugSignRelease 的自测包开，发布的包关着
            buildConfigField("boolean", "WEBVIEW_DEBUG", project.hasProperty("debugSignRelease").toString())
        }
        debug {
            isMinifyEnabled = false
            buildConfigField("boolean", "WEBVIEW_DEBUG", "true")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        buildConfig = true
    }

    // 不压缩 assets 中的 JS/HTML/CSS (WebViewAssetLoader 直接映射)
    aaptOptions {
        noCompress("js", "html", "css", "onnx")
    }
}

// 深度模型不在 git 里（约 100MB）。调试版没有模型也能编译；正式版缺了它就生成不了深度图，直接报错
val depthModel = file("src/main/assets/models/depth_anything_v2_small.onnx")
tasks.matching { it.name == "preReleaseBuild" }.configureEach {
    doFirst {
        check(depthModel.exists()) {
            "正式版缺少深度模型：$depthModel（复制桌面项目的 depth_anything_v2_small_ir9.onnx，见 README「构建」）"
        }
    }
}

dependencies {
    // AndroidX
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.appcompat:appcompat:1.6.1")

    // WebKit (WebViewAssetLoader)
    implementation("androidx.webkit:webkit:1.10.0")

    // Lifecycle
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")
    implementation("androidx.lifecycle:lifecycle-process:2.7.0")

    // ONNX Runtime (AI 深度估计)
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.17.3")

    // Coroutines (ONNX 推理在后台线程)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.0")

    // Testing
    testImplementation("junit:junit:4.13.2")
    // JVM 单元测试里 android.jar 的 org.json 只是空壳，换成真的实现
    testImplementation("org.json:json:20240303")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.5.1")
}
