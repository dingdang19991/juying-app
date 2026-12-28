# 聚影 Android / Android TV 1.0.8

当前 Android 正式版提供手机、平板与 Android TV 两种界面。同一个 APK 通过触屏或电视遥控器交互。

## 版本信息

- versionName：`1.0.8`
- versionCode：`108`
- applicationId：`app.juying.android`
- 内置红果插件：`2.0.24`

## Android 功能范围

- 手机、平板与 Android TV 视频播放、选集、倍速、画质和字幕/音轨控制。
- 红果短剧、用户管理的视频片源、M3U / TVBox 直播播放。
- Android TV 账号中心、历史、收藏、搜索和遥控器焦点导航。
- WebDAV 配置同步、观看进度和收藏同步。
- Android 三档外观、成人内容门控、片源设备锁及长视频预取。
- 首页和找剧榜单分页，以及独立 TV 播放器每页 50 集的选集网格。

## 验证

JDK 21 下使用 Android Gradle Wrapper 执行核心与应用单测、Debug 构建和 Release 构建。正式 APK 由 Android Release workflow 使用分发签名构建，并校验 APK 元数据、签名和 SHA-256。

最新正式包和校验文件发布后位于 GitHub Releases 的 `v1.0.8-android`。
