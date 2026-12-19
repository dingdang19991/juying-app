# Android / Android TV 性能优化记录

## 1.0.0 优化内容

- Release 构建启用 R8 代码压缩和资源压缩，减少未使用的字节码、资源和 Compose 相关包体积。
- 首页、搜索、分类、榜单和漫画阅读的滚动 `snapshotFlow` 增加 `distinctUntilChanged()`，相同滚动索引不再重复触发状态写入、分页判断或重组。
- 保留现有业务接口、路由、播放器、插件运行时、历史收藏同步和 TV 遥控器逻辑。

## 验证

- `:app:testDebugUnitTest` 通过，106 项测试、0 failures、0 errors。
- `:app:assembleRelease` 通过，R8 和资源压缩均完成。
- Release APK applicationId 为 `app.juying.android`，versionName 为 `1.0.0`，versionCode 为 `100`。
- APK 签名校验通过，证书 SHA-256 为 `7d28c6c082c48b8244a1ed1ad80352a2379f94dba2154e3d2050f93bb46a0473`。
- APK 从原 Release 的 65,626,385 字节降至 50,880,077 字节，减少 14,746,308 字节，约 22.47%。
- 当前优化 APK SHA-256 为 `bd161c69010a55b6040c11827c155f44188172ee63d5aebdd9761fe4c9db5415`。
- Debug APK 安装到 `emulator-5554` 后，手机 `MainActivity` 与 `TvActivity` 均成功启动，未发现 `FATAL EXCEPTION`。
- `:app:lintDebug` 仍受现有 Android Lint / Compose `FrequentlyChangingValueDetector` 与 Kotlin Analysis API 二进制不兼容问题影响，未把该工具崩溃当作源码错误。
