# 聚影 Android 与 Android TV

本目录包含聚影 Android 手机、平板和 Android TV 的 Kotlin / Jetpack Compose 工程。触屏与电视遥控器界面共享同一个 Android APK。

## 当前正式版

- versionName：`1.0.1`
- versionCode：`101`
- applicationId：`app.juying.android`
- 内置红果插件：`2.0.24`

## 构建环境

- JDK 21
- Android SDK 35
- Gradle Wrapper 8.11.1

## 常用命令

在本目录执行以下命令运行 Android 核心测试、应用单元测试和 Debug 构建。

```powershell
.\gradlew.bat :core:test :app:testDebugUnitTest :app:assembleDebug -PidjIsolatedQa=true
```

构建正式发行 APK 时，配置 `ANDROID_KEYSTORE_PATH` 与 `ANDROID_KEYSTORE_PASSWORD`，然后运行以下命令。

```powershell
.\gradlew.bat :app:assembleRelease
```

Release APK 输出到 `app/build/outputs/apk/release/app-release.apk`。Android GitHub Actions Release 还会校验包名、版本号和签名，并上传 APK 与 SHA-256 文件。

## 结构

- `app/` 包含 Android 应用、手机/平板播放器、Android TV 界面、设置和插件宿主。
- `core/` 包含纯 Kotlin/JVM 播放协议、数据模型、同步逻辑与单元测试。
- Android 专用内置插件与运行时资源位于 `app/src/main/assets`。
- Android Debug 与 instrumentation 媒体夹具位于 `app/src/debug/assets`。
