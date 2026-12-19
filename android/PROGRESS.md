# Android 进度 — 聚影 1.0.0

当前记录只对应 Android 手机、平板和 Android TV 的 1.0.0 源码与正式版。旧的 1.5/1.6、iOS、macOS、Windows、小说和漫画阶段进度已移除。

## 1.0.0 已完成

- 应用名称为“聚影”，versionName 为 1.0.0，versionCode 为 100。
- 正式包 applicationId 为 app.juying.android，使用独立 release 签名，可与原版并装。
- 内置 hongguo.idjplugin，首次启动自动安装并启用红果短剧插件。
- 手机和平板底部胶囊为首页、找剧、观看历史、收藏、设置。展开宽度平板使用底部居中胶囊。
- Android TV 使用顶部居中胶囊，支持搜索、首页、找剧、观看历史、收藏、设置和遥控器焦点。
- TV 账号中心只保留红果账号扫码登录，二维码可刷新，登录页移除无用返回键。
- 手机和 TV 详情、播放器选集移除正序/倒序选项。
- 默认播放倍速为 1.0x，片源管理提供 0.75x、1.0x、1.25x、1.5x、2.0x、3.0x 固定预设，去广告默认关闭。
- 启动页使用黑色背景和更新后的应用图标，WebDAV 默认目录为 juying。
- 开源许可页和 THIRD_PARTY_NOTICES.md 已按 1.0.0 Android / Android TV 依赖重整。

## 验证

- GitHub Actions Android 正式构建通过，Release 为 v1.0.0-android。
- APK 已验证 applicationId、版本号、聚影应用名称、签名和 SHA-256。
- app:testDebugUnitTest 最近一次运行通过 106 项测试，app:assembleDebug 构建通过。
- 连接设备为手机模拟器，本记录没有把手机结果冒充平板实机验证。
