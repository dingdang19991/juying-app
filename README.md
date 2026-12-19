# 聚影 Android / Android TV

> 本项目免费开源，采用 GPL-3.0 协议。禁止以收费方式分发本应用或代码。

## 项目简介

聚影专注于 Android 手机、平板和 Android TV 的短剧播放体验。同一份 Android APK 同时提供触屏界面和电视遥控器界面。

应用内置红果短剧插件，打开后即可使用红果内容入口。应用本身不提供或托管视频内容，其他片源由用户自行管理。

本项目改编自 [my-name-is-alan](https://github.com/fish2018) 的源码，并在此基础上进行 Android 与 Android TV 定制开发。

## 功能

- 手机和平板提供首页、找剧、观看历史、收藏和设置入口。
- Android TV 提供遥控器导航、搜索、观看历史、收藏和设置。
- 支持红果账号二维码登录。
- 支持短剧搜索、详情、选集、续播和播放速度预设。
- 支持内置短剧插件、用户管理的播放来源、观看记录和收藏。
- 支持 WebDAV 配置同步。
- Android 播放使用 Media3 ExoPlayer 和 FFmpeg 音频扩展。

## 下载与安装

前往 [GitHub Releases](https://github.com/dingdang19991/juying-app/releases) 下载 Android APK。该 GitHub 仓库为私人仓库，下载需要有仓库访问权限。手机、平板和 Android TV 使用同一安装包。

此版本使用独立的 Android 应用 ID `app.juying.android` 和新签名，可与原版并装。两者的应用数据相互隔离，原版的偏好设置和本地数据不会自动迁入。

## 构建

使用 JDK 21 和 Android SDK 35。配置正式版签名环境变量 `ANDROID_KEYSTORE_PATH` 与 `ANDROID_KEYSTORE_PASSWORD` 后，在 `android` 目录运行 `gradlew.bat :app:assembleRelease`。

## 许可证

本项目按 [GPL-3.0](LICENSE) 发布。第三方开源组件许可见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

## 免责声明

本项目是通用 Android 播放应用，不内置、不存储或分发视频内容。用户需自行选择片源，并遵守相关服务条款和当地法律法规。
