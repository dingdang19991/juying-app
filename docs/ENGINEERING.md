# Android 工程规范

本仓库只构建聚影 Android 手机、平板和 Android TV 应用。Android 工程位于 `android/`，包含 Android 应用模块 `app/` 与纯 Kotlin/JVM 核心模块 `core/`。

## 架构边界

- `android/app` 管理 Android 生命周期、Compose 界面、Media3 播放器、插件宿主和本地数据。
- `android/core` 实现可在 JVM 上测试的协议解析、播放模型、分页、同步和业务规则。`core` 不引入 Android 平台依赖。
- `shared/` 存放 Android 与外部同步数据兼容需要的 JSON 规范和测试向量。修改共享归档格式时，保留旧归档读取兼容。
- `configs/` 存放 Android 使用的协议配置。

## 构建与测试

使用 JDK 21 与 Android SDK 35，在 `android/` 目录运行以下命令。

```powershell
.\gradlew.bat :core:test :app:testDebugUnitTest :app:assembleDebug -PidjIsolatedQa=true
```

Android instrumentation 测试需要已启动的模拟器或已连接的设备。正式 APK 使用 `:app:assembleRelease` 构建，发行工作流负责读取 GitHub Secrets 中的签名配置。

## 代码与资源规则

- 新增或修改业务逻辑时优先复用现有 Kotlin 实现，避免引入重复抽象。
- Debug 与 instrumentation 夹具分别放入 Android 专用的 `app/src/debug/assets` 和 `app/src/androidTest/assets`。
- 正式版共享资源与内置插件放在 `app/src/main/assets`。
- 不在正式 APK 中打包测试视频或调试专用数据。
- 用户版本号只能按明确的发布请求更新，并同步更新 Release workflow 校验和发布说明。

## Git 与发布

采用 Conventional Commits。Android 正式 Release 使用 `.github/workflows/android-release.yml`，标签格式为 `v<version>-android`。发布前运行核心测试、应用单测和 Android Debug 构建，并确认 Release APK 的 applicationId、版本、签名和 SHA-256。
