# Android-only源码收敛

## 删除内容

- 删除 iOS Swift 应用源码 `STV/`、iOS 测试 `STVTests/` 与 `STVUITests/`。
- 删除 XcodeGen/Swift 配置、Swift QuickJS Package 和 iOS 专属发布/验证工作流。
- 删除 iOS 专属 Swift 脚本与 novel-validation 中依赖 Swift/Xcode 的脚本。
- 保留 Android/Android TV 源码、`shared/` 和 `configs/`。桌面端源码也已删除。
- 删除浏览器版 TV 原型、旧 iPad 设计稿与跨平台/iOS 专用工程说明，避免仓库保留非 Android 实现样例。

## Android 依赖迁移

- 播放器调试视频迁移到 `android/app/src/debug/assets`。
- Android instrumentation 从保留的 `shared/legado-port` 读取 `m3u-cases.json`。
- 红果当前播放器和 FFmpeg 许可迁移到 `android/app/src/main/assets/licenses`。
- Android Gradle 不再引用 `STVTests/Fixtures` 或 iOS 插件目录。
- 核心插件测试移除已删除的 `STV/Resources/Plugins` 路径断言。

## 验证

- `:core:test` 通过，联网/可选测试按现有配置跳过。
- `:app:testDebugUnitTest` 通过。
- `:app:assembleDebug -PidjIsolatedQa=true` 通过。
- `git diff --check` 通过。
- Android Gradle 直接使用 `app/src/main/assets/licenses` 中的许可文件，不再运行指向旧 iOS 目录的生成任务。
- Android 单测与 instrumentation 所需资源均位于 Android 自有目录或 Android 测试继续使用的 `shared/legado-port`。

## Android-only最终核对

- Git 跟踪文件中未发现 Swift、Dart、Rust、Xcode、Flutter 或 Cargo 工程文件。
- 顶层源码树保留 `android/`，以及 Android 仍使用的 `shared/`、`configs/`、视频插件示例和通用脚本。
- 删除旧小说示例、小说许可证和浏览器版 TV 原型，避免源码仓库保留已移除功能的工程样例。
- `:core:test` 240 项，0 失败、0 错误、16 项跳过。
- `:app:testDebugUnitTest` 109 项，0 失败、0 错误、0 项跳过。
- `:app:assembleDebug` 与 `:app:assembleDebugAndroidTest` 均成功。
