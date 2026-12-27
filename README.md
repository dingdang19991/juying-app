# 聚影 Android / Android TV

> **找剧、选集、接着看。让你的观看体验更上一层。**
>
> 免费开源，采用 GPL-3.0 协议。禁止以收费方式分发本应用或代码。

聚影是一款面向 Android 手机、平板和 Android TV 的短剧播放器。我们把发现作品、查看详情、选择剧集、播放和续看串成一条顺手的观看路径：从榜单或搜索找到想看的内容，打开详情选集播放，再通过历史、收藏和续播入口轻松回到正在追的剧。

播放器支持自动连播；在片源支持连续播放且画质、编码兼容时，可预缓冲并衔接下一集，减少切集等待。手机和平板使用触屏界面，电视则适配大屏与遥控器操作，同一份 Android APK 即可按设备提供合适的交互方式。

应用内置红果短剧插件，其他片源由用户自行添加。红果账号支持二维码登录；还可配置 WebDAV，在多台设备间同步观看进度、收藏和已安装插件。

## 主要功能

- **发现内容：** 首页榜单与剧星榜、找剧榜单、筛选和搜索。
- **连贯观看：** 查看作品详情、选择剧集、自动连播、续播与播放速度预设；兼容时预缓冲并衔接下一集。
- **整理片单：** 观看历史、收藏和用户管理的播放来源。
- **账号与同步：** 红果二维码登录，以及通过 WebDAV 同步观看进度、收藏和已安装插件。
- **手机与电视：** 手机和平板触屏操作；Android TV 大屏布局和遥控器焦点导航。
- **视频播放：** 基于 Media3 ExoPlayer，包含 FFmpeg 音频扩展。

## 界面预览

以下截图展示聚影在 MuMu 模拟器中的手机版与电视版界面。

### 手机版

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/mobile-home.png" width="260" alt="手机版首页"><br><sub>首页</sub></td>
    <td align="center"><img src="docs/screenshots/mobile-find.png" width="260" alt="手机版找剧榜单"><br><sub>找剧榜单</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/mobile-detail.png" width="260" alt="手机版短剧详情和选集"><br><sub>短剧详情与选集</sub></td>
    <td align="center"><img src="docs/screenshots/mobile-settings.png" width="260" alt="手机版设置"><br><sub>设置</sub></td>
  </tr>
  <tr>
    <td align="center" colspan="2"><img src="docs/screenshots/mobile-player.png" width="480" alt="手机版横屏视频播放界面"><br><sub>横屏播放与播放控制</sub></td>
  </tr>
</table>

### Android TV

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
    <td align="center" colspan="2"><img src="docs/screenshots/tv-player.png" width="480" alt="电视版视频播放"><br><sub>视频播放</sub></td>
  </tr>
</table>

## 下载与安装

前往 [GitHub Releases](https://github.com/dingdang19991/juying-app/releases) 下载 Android APK。手机、平板和 Android TV 使用同一安装包。

## 本地构建

构建环境：JDK 21、Android SDK 35、Gradle Wrapper 8.11.1。在 `android` 目录运行：

```powershell
.\gradlew.bat :core:test :app:testDebugUnitTest :app:assembleDebug -PidjIsolatedQa=true
```

正式版 Release APK 需要配置 `ANDROID_KEYSTORE_PATH` 和 `ANDROID_KEYSTORE_PASSWORD`，然后运行：

```powershell
.\gradlew.bat :app:assembleRelease
```

GitHub Actions 正式发布工作流还会校验 APK 的包名、版本和签名，并上传 APK 与 SHA-256 校验文件。

## 项目结构

- `android/app/`：Android 应用、手机/平板界面、Android TV 界面、播放器、设置和插件宿主。
- `android/core/`：纯 Kotlin/JVM 核心逻辑、协议、数据模型和单元测试。
- `shared/`：Android 与核心模块共享的插件及测试资源。
- `docs/`：截图、发布说明、工程资料与任务记录。

## 支持项目

如果聚影对你有帮助，欢迎在 GitHub 点亮 ⭐ Star。每一份支持，都是项目持续改进的动力。

## 开源协议与致谢

本项目以 [GPL-3.0](LICENSE) 发布。第三方开源组件许可见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

本项目改编自 [my-name-is-alan](https://github.com/my-name-is-alan) 的源码，并在此基础上进行 Android 与 Android TV 定制开发。

## 内容来源与免责声明

本项目是通用 Android 播放应用，不存储或分发视频内容。应用内置红果短剧入口；其他片源由用户自行选择和管理。使用时请遵守相关服务条款及当地法律法规。
