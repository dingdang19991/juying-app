# Android 进度 — 聚影 1.0.0

当前记录只对应 Android 手机、平板和 Android TV 的 1.0.0 源码与正式版。正式版不包含独立漫画/漫画插件和 Telegram 频道浏览功能。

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
- Android / Android TV 已删除独立漫画 reader/provider、漫画插件类型与 Telegram / TDLib 浏览、账号、图片和媒体路由。保留红果漫剧、直播/M3U/TVBox、小说行内插图和通用插件图片变换。
- 新建 WebDAV 同步归档不再写漫画与 Telegram 字段；旧归档导入和同步写回会丢弃这些字段与墓碑。
- Android / Android TV 已进一步收敛为视频版，删除小说阅读器、音乐播放器、音乐/小说插件类型、Rhino/Gson/DoH/XMLPull 依赖。Media3 视频音频焦点、红果漫剧、长视频、直播、M3U/TVBox 和视频插件保留。
- 找剧榜单改为独立 page/offset/session 游标，去重后继续抓取后续页。手机与 TV 首页榜单共享前 12 条唯一短剧缓存，每榜 12 张独立于 Hero 并标完整名次。

## 验证

- `:app:testDebugUnitTest` 通过 100 项测试；`:core:test` 共 274 项，250 项通过、24 项可选网络/本地夹具用例跳过，未失败。
- TV 同步 instrumentation 定向运行 10 项全部通过。
- JDK 21 下 `:app:assembleRelease` 通过。本地 APK 为 12,464,677 bytes，签名 SHA-256 为 `7d28c6c082c48b8244a1ed1ad80352a2379f94dba2154e3d2050f93bb46a0473`。
- GitHub Actions Android Release 工作流成功更新 `v1.0.0-android`。正式资产为 12,464,630 bytes，SHA-256 为 `621134cc059ccdd460813f02240a8109d1cd09c60f30589f5660dbca67d2062c`，applicationId 为 `app.juying.android`，版本为 `1.0.0` / code `100`，签名与本地构建一致。
- 从 GitHub Release 下载的 APK 通过 SHA-256、签名和包信息校验，并在模拟器启动 `MainActivity` 与 TV `TvActivity`。本记录不代表平板或实体电视实机验收。
- 本地 Release APK 为 11,825,829 bytes，SHA-256 为 ba76b2ad18a07478d19715e48a3b1093686767198695c9e3641ca80a51475753。GitHub Release APK 为 11,825,820 bytes，SHA-256 为 c84018e19390e6b5d29c349debe7ab6832f237066235d4741d24a56eb5bccf6c。APK 包内未发现音乐、小说、漫画、Telegram、TDLib、Rhino 或 Gson 类/资源。
- 最新 :app:testDebugUnitTest 98 项与 :core:test 210 项通过，16 项网络探针跳过，0 failures、0 errors。TV 同步 instrumentation 10 项通过。
