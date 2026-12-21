# Android-only源码收敛

## 删除内容

- 删除 iOS Swift 应用源码 `STV/`、iOS 测试 `STVTests/` 与 `STVUITests/`。
- 删除 XcodeGen/Swift 配置、Swift QuickJS Package 和 iOS 专属发布/验证工作流。
- 删除 iOS 专属 Swift 脚本与 novel-validation 中依赖 Swift/Xcode 的脚本。
- 保留 Android/Android TV 源码、`shared/`、`configs/` 和桌面目录。桌面端未纳入本轮删除范围。

## Android 依赖迁移

- 播放器调试视频迁移到 `android/app/src/debug/assets`。
- Android instrumentation 使用的 `m3u-cases.json` 迁移到 `android/app/src/androidTest/assets`。
- 红果当前播放器和 FFmpeg 许可迁移到 `android/app/src/main/assets/licenses`。
- Android Gradle 不再引用 `STVTests/Fixtures` 或 iOS 插件目录。
- 核心插件测试移除已删除的 `STV/Resources/Plugins` 路径断言。

## 验证

- `:core:test` 通过，联网/可选测试按现有配置跳过。
- `:app:testDebugUnitTest` 通过。
- `:app:assembleDebug -PidjIsolatedQa=true` 通过。
- `git diff --check` 通过。
