# Third-party notices — 聚影 Android / Android TV 1.0.0

本文件只记录当前 1.0.0 Android 手机、平板和 Android TV 构建所需的第三方组件与接口来源。旧的 iOS、macOS、Windows、小说、漫画参考实现和历史版本记录已从本项目的第三方说明中移除。

## Android 基础组件

- **AndroidX、Jetpack Compose、Material 3、Navigation、Lifecycle、Android TV Material** — Apache License 2.0。用于 Android 手机、平板和 Android TV 界面、导航与生命周期。
- **Media3 1.5.1** — Apache License 2.0。包含 ExoPlayer、HLS、DASH、SmoothStreaming、RTSP、RTMP 数据源、OkHttp 数据源、UI 与 MediaSession。
- **Jellyfin Media3 FFmpeg Decoder 1.5.0+1** — GPL-3.0。用于 Media3 音频软件解码，来源为 github.com/jellyfin/jellyfin-androidx-media。
- **OkHttp / Okio 4.12.0** — Apache License 2.0。用于网络请求、WebDAV 和播放器网络层。
- **LibRtmp Client for Android 3.2.0** — Apache License 2.0。用于 RTMP 数据源，来源为 github.com/mekya/LibRtmp-Client-for-Android，其封装的 RTMPDump librtmp 按 LGPL-2.1 发布。
- **Haze 1.5.0** — Apache License 2.0。用于液态玻璃和背景材质效果，作者 Chris Banes。
- **Coil 2.7.0** — Apache License 2.0。用于封面与图片加载。
- **Kotlin / kotlinx.coroutines 1.9.0** — Apache License 2.0。用于 Kotlin 运行时和协程。
- **Gson 2.11.0** — Apache License 2.0。用于 JSON 序列化，来源为 github.com/google/gson。
- **desugar_jdk_libs_nio 2.1.5** — Apache License 2.0。用于旧版 Android 的 Java API 兼容。

## JavaScript 插件运行时

- **QuickJS-ng 0.10.1** — MIT。源码以未修改形式保存在 Packages/QuickJS/Sources/CQuickJS，许可证全文见 Packages/QuickJS/LICENSE-quickjs-ng.txt。
- **QuickJS Android wrapper 3.2.3** — 其上游许可证随依赖发布。沙箱、域名白名单、超时和宿主桥接代码由本项目实现。

## 播放协议和接口来源

- **MangaDex API** — 使用 MangaDex 公开 API，仅请求全年龄和轻度分级内容。应用没有捆绑 MangaDex 的代码或内容。
- **红果播放签名** — hongguo-open-player 的 Argus 551 / Ladon 参考实现按 GPL-3.0-only 标注，当前端口与改动范围见 STV/Resources/Licenses/HGCurrentPlayer-NOTICE.md。
- **红果当前播放器变换** — OpenHongguo 的 Apache-2.0 变换来源和 my-name-is-alan/get_video_streaming 的协议实现参考见 STV/Resources/Licenses/HGCurrentPlayer-Apache-2.0.txt 与 HGCurrentPlayer-NOTICE.md。
- **TVBox / CatVod 接口** — Android 端的配置、站点、直播、代理和脚本宿主代码为本项目实现，不捆绑第三方站点配置、spider、JAR 或 Python 源码。

## 本项目代码

插件沙箱、红果协议适配、TVBox 宿主、播放器界面、同步、WebDAV、历史和收藏功能均由本项目实现。旧版第三方说明中涉及的 iOS、桌面端、小说、漫画参考项目和历史发布记录不属于 1.0.0 Android / Android TV 第三方清单。

本项目按 GPL-3.0 发布，完整许可证见 LICENSE。
