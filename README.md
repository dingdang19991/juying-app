# 聚影 Android / Android TV

> 本项目免费开源，采用 GPL-3.0 协议。禁止以收费方式分发本应用或代码。

## 项目简介

聚影是一款面向 Android 手机、平板和 Android TV 的短剧播放器，围绕发现内容、查看详情、选择剧集和继续观看整理了完整的浏览与播放流程。同一份 Android APK 会根据设备提供触屏操作界面或电视遥控器界面。

应用首页通过榜单展示短剧内容，找剧页面提供榜单浏览、筛选和搜索入口。进入详情页后，可以查看作品介绍与选集列表，选择剧集开始播放。观看历史、收藏和续播入口方便查找看过的内容并接着观看。

应用内置红果短剧插件，打开后即可使用红果内容入口。其他片源由用户自行添加。红果账号支持二维码登录，设置中还可配置 WebDAV 多端同步观看进度、收藏和已安装插件。

手机和平板界面以触屏浏览为主，电视界面针对大屏布局和遥控器焦点操作进行了适配，支持通过遥控器完成搜索、找剧、选集与播放。

本项目改编自 [my-name-is-alan](https://github.com/my-name-is-alan) 的源码，并在此基础上进行 Android 与 Android TV 定制开发。

## 界面预览

以下图片为聚影在 MuMu 模拟器中运行时截取的界面，按手机版和电视版分别展示。

### 手机版

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/mobile-home.png" width="260" alt="手机版首页"><br><sub>首页</sub></td>
    <td align="center"><img src="docs/screenshots/mobile-find.png" width="260" alt="手机版找剧榜单"><br><sub>找剧榜单</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/mobile-detail.png" width="260" alt="手机版短剧详情和选集"><br><sub>短剧详情与选集</sub></td>
    <td align="center"><img src="docs/screenshots/mobile-player.png" width="480" alt="手机版横屏视频播放界面"><br><sub>横屏播放与播放控制</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/mobile-settings.png" width="260" alt="手机版设置"><br><sub>设置</sub></td>
    <td></td>
  </tr>
</table>

### 电视版

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/tv-home.png" width="480" alt="电视版首页"><br><sub>首页</sub></td>
    <td align="center"><img src="docs/screenshots/tv-find.png" width="480" alt="电视版找剧榜单"><br><sub>找剧榜单</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/tv-search.png" width="480" alt="电视版搜索"><br><sub>搜索</sub></td>
    <td align="center"><img src="docs/screenshots/tv-detail.png" width="480" alt="电视版短剧详情与选集"><br><sub>短剧详情与选集</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/tv-player.png" width="480" alt="电视版视频播放"><br><sub>视频播放</sub></td>
    <td></td>
  </tr>
</table>

## 功能

- 手机和平板提供首页、找剧、观看历史、收藏和设置入口。
- Android TV 提供遥控器导航、搜索、观看历史、收藏和设置。
- 支持红果账号二维码登录。
- 支持短剧搜索、详情、选集、续播和播放速度预设。
- 支持内置短剧插件、用户管理的播放来源、观看记录和收藏。
- 支持 WebDAV 配置同步。
- Android 播放使用 Media3 ExoPlayer 和 FFmpeg 音频扩展。

## 下载与安装

前往 [GitHub Releases](https://github.com/dingdang19991/juying-app/releases) 下载 Android APK。手机、平板和 Android TV 使用同一安装包。

## 构建

使用 JDK 21 和 Android SDK 35。配置正式版签名环境变量 `ANDROID_KEYSTORE_PATH` 与 `ANDROID_KEYSTORE_PASSWORD` 后，在 `android` 目录运行 `gradlew.bat :app:assembleRelease`。

## 许可证

本项目按 [GPL-3.0](LICENSE) 发布。第三方开源组件许可见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

## 免责声明

本项目是通用 Android 播放应用，不存储或分发视频内容。只提供红果资源，其余需用户自行选择片源，并遵守相关服务条款和当地法律法规。
