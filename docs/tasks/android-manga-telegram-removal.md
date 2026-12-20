# Android / Android TV 漫画与 Telegram 功能移除

## 范围

仅清理 Android 手机、平板和 Android TV 构建。iOS 与桌面端代码保留，红果“漫剧”作为短剧视频分类继续支持。

## 代码改动

- 删除 Android 独立漫画页面、状态仓库、站点 provider、漫画插件适配、漫画状态测试及漫画专用稳定性配置。Android 插件 manifest 不再接受 `comic` 类型。
- 删除 Telegram 频道与聊天页面、TDLib 服务、登录/媒体/图片实现、`tg:` / `td:` 播放路由与测试代码。Gradle 移除 TDLib AAR 和两套 TDLib source set，Manifest 删除其 `overrideLibrary`。
- 从应用启动、Coil、首页、RootScreen、Catalog、播放器和插件管理界面移除漫画与 Telegram 路由或注册。
- 备份/WebDAV 不再导入或导出这些功能的数据。读取旧归档时忽略对应字段与墓碑，写回归档时清除字段，旧 SharedPreferences 键不再同步。
- 保留普通直播、M3U/TVBox、红果漫剧、小说正文中的 HTML 图片，以及视频/小说插件共用的 `idjimg://` 图片处理与 AES/XOR/stripes 变换。
- 修正 Android TV WebDAV instrumentation 的 mock 路径，使之与应用默认同步目录 `juying` 一致。

## 验证

- `:app:testDebugUnitTest`：100 项通过。
- `:core:test`：274 项中 250 项通过，24 项可选网络或本地夹具用例跳过，0 项失败。
- `:app:connectedDebugAndroidTest`：TV 同步定向测试 10 项全部通过。
- `:app:assembleRelease`：JDK 21 下通过，Release APK 安装并启动 `MainActivity` 与 `TvActivity`。
- 本地 Release APK 为 12,464,677 bytes，签名 SHA-256 `7d28c6c082c48b8244a1ed1ad80352a2379f94dba2154e3d2050f93bb46a0473`。
- GitHub Actions 已重建并更新 `v1.0.0-android`。正式 APK 为 12,464,630 bytes，SHA-256 `621134cc059ccdd460813f02240a8109d1cd09c60f30589f5660dbca67d2062c`，applicationId 为 `app.juying.android`，versionName `1.0.0`，versionCode `100`。签名与本地构建相同。
- 相较之前 50,880,077 bytes 的 Release APK，正式资产减少约 75.5%。APK 压缩包中未找到 TDLib 文件，定义包列表中未找到漫画或 Telegram 包。
- 从 GitHub Release 下载的 APK 已按 SHA-256、包信息和签名校验，并在模拟器安装启动。
