# 聚影项目改动总记录

记录本仓库从首次建立 Git 基线到目前已完成的 Android 源码和 TV 界面调整。当前工作副本位于 `E:\ceshiiduanju\iDuanJu-1.0.36-release`，活动分支为 `main`。

## 红果插件

- 将 `hongguo.idjplugin`（2.0.24）放入 Android `assets/builtins`，启动时校验插件包和 ID，并在首次启动或内置版本更新时自动安装启用。
- 更新时保留已有用户的启用状态和更高版本。
- 修正 Android 测试夹具 `Plugins` 与正式资源目录大小写冲突造成 Debug 首次安装漏读插件的问题，内置插件改用独立 `builtins` 路径。
- 已在 Android 模拟器验证插件安装到应用私有目录，插件索引记录 `enabled=true`、来源 `builtin`。

## 手机导航、设置与资料库

- 底部胶囊原“我的”改为“设置”，并兼容旧配置里的 `profile=我的` 标签。
- 最终手机底部胶囊顺序为首页、找剧、观看历史、收藏、设置。观看历史和收藏使用已有资料库列表页面。
- 设置页移除 Telegram 频道、漫画、小说、音乐与音源设置、观看历史、我的收藏、下载管理入口。
- 之后又从源码中移除首页内置频道/漫画/小说入口、音乐/小说底栏路由、相关开关、设置开关、备份开关字段和失效路由。当前 Android/Android TV 视频版已进一步删除独立音乐与小说模块。
- 收藏列表改称“收藏”，隐藏历史/收藏列表左上角返回按钮，管理操作条按胶囊导航高度抬高，避免遮挡。
- 详情页统计文字固定为单行并按可用宽度省略，修复截图中热度和收藏数量逐字换行的问题。
- 手机版短剧详情页顶部背景与主体统一为页面背景色，封面作为圆角卡片展示，移除了顶部模糊封面渐变造成的背景分层。

## TV 导航、账号中心与登录

- TV 原左侧导航改为屏幕顶部居中横向胶囊，始终显示图标和文字。最终顺序为搜索、首页、找剧、观看历史、收藏、设置。TV 胶囊顺序固定，不跟随手机自定义顺序。
- TV 一级内容区域为顶部导航预留空间，遥控器可左右移动导航、向下进入内容、向上返回导航。
- TV 首页品牌图标和设置工作台图标改用应用启动图标。
- TV 设置页分段名称改为“账号中心”，“资料库管理”改为“账号管理”，收藏栏目改称“收藏”。账号中心删除重复的继续观看和收藏货架及历史/收藏列表行，仅保留红果账号扫码登录入口。
- TV 红果扫码登录页隐藏左上角返回按钮，改由遥控器返回键退出。刷新二维码、保存二维码、检查登录状态按钮均支持遥控器焦点。已在模拟器验证入口可打开且二维码成功生成、刷新。

## 选集、倍速与去广告

- 手机详情、手机播放器选集抽屉、TV 详情与 TV 播放器选集移除正序/倒序开关和反向排序状态，固定按原集序排列。
- 默认播放倍速最终为 `1.0×`。片源管理提供固定预设 `0.75×、1.0×、1.25×、1.5×、2.0×、3.0×`。
- 曾按阶段需求实现自定义倍速输入，后按用户要求完整撤回；最终没有自定义倍速输入或播放器“自定义”项。
- 去广告默认关闭；新安装或没有保存过设置的设备默认关闭，用户已经保存的设置保持原值。

## 品牌、版本与更新

- Android 应用及 Android TV 显示名称统一为“聚影”。为支持与原版并装，正式版应用 ID 改为 `app.juying.android`。
- Android `versionName` 为 `1.0.0`，`versionCode` 为 `100`。
- 更新检查仓库改为 `dingdang19991/juying-app`。
- WebDAV 默认远程目录改为 `juying`。旧配置中的默认值 `iDuanJu` 会迁移为 `juying`，其他已自定义的目录保留。
- WebDAV 手机与 TV 页面默认目录文案也已更新。
- 应用图标替换为用户提供的 `file_0000000084cc81fabb6bd20569ce26d6.png`，重新生成 Android 多密度 mipmap 图标，并强化锐化。
- 普通启动窗口背景和 Android 12+ 系统 Splash 背景设为纯黑，Splash 使用高分辨率图标。
- TV 首页和桌面品牌使用启动图标作为图形标识。

## 开源许可页

- 许可记录已重置为 1.0.0 Android / Android TV 清单，删除旧的 iOS、桌面端、小说、漫画历史说明和旧站点解析参考条目。
- 当前清单保留 MangaDex API、AndroidX、Media3、Jellyfin FFmpeg Decoder、OkHttp、LibRtmp、Haze、Coil、Kotlin/coroutines、QuickJS、Gson 与红果签名来源。

## 构建、测试与设备验证

- 使用 JDK 21 执行 Android `:app:testDebugUnitTest` 和 `:app:assembleDebug`，最近一次相关变更验证通过。
- APK 元数据显示应用名“聚影”、`versionName=1.0.0`、`versionCode=100`。
- TV 模拟器已实际启动验证顶部导航、账号中心的红果登录入口和有效扫码二维码。
- 旧 Release APK 约 65.6MB，Debug APK 约 85MB。Debug APK 多出的体积主要来自 Debug 测试夹具资源（拆包约 8.4MB）及未经过 Release 优化的 DEX。Release APK 仍约 65.6MB。
- 正式版使用独立 release 签名密钥；密钥材料保存在 `E:\Tools\android\keystores`，不纳入 Git。新应用 ID 和新签名用于与原版并装，应用数据相互独立。
- GitHub Actions 正式构建使用同一独立 release 密钥，证书 alias 为 `juying`。
- Core 全量测试曾观察到 `PluginHostTest.manifestAndBundle` 的完整性断言失败，另有 25 项跳过。该失败不影响已通过的 Android app 单元测试及 APK 构建。

## Git 提交记录

- d3c6b34 — 首次源码基线。
- 1519fb5 — Android 内置并自动安装红果插件。
- 82a75bb — 底部“我的”改名“设置”并清理设置链接。
- d43fc9c — 移除音乐/小说底栏和频道/漫画首页入口。
- 50c6b7f — 加入观看历史和收藏底部入口。
- e6c29d6 — 接通历史/收藏胶囊路由。
- 3c8eaea — 调整历史/收藏列表返回键、标题与管理操作条。
- 0bc31bf — juying 品牌、版本、更新地址、WebDAV 与播放设置。
- b86e1d0 — 聚影名称、黑色启动页与 TV 红果登录入口。
- 7189db8 — 恢复固定倍速预设和默认 1.0×。
- f06bd4e — 片源管理增加 3.0× 固定倍速。
- fc5c32e — TV 导航移至顶部并加入红果扫码登录。
- 682f623 — 修正 TV 胶囊顺序、账号中心名称和收藏标题。
- 387f4b2 — 删除正倒序选集控件并统一手机版详情背景。
- 51fc69d — 删除 TV 账号中心重复历史/收藏区块。
- 55ab9a8 — 修复详情统计文字换行并初次调整许可列表。
- 43f8f44 — 按用户澄清恢复未指定删除的许可条目。

## GitHub 私人仓库

- 创建私人仓库 [`dingdang19991/juying-app`](https://github.com/dingdang19991/juying-app)，与 Android 应用内配置的更新仓库地址一致。
- 仓库简介聚焦 Android 与 Android TV 短剧播放。
- 将本地 `main` 分支和全部 18 个现有 Git 提交推送到远端，源代码基线为 `d0dcb30`（`Document cumulative project changes`）。
- 推送内容遵循当前 Git 跟踪状态；忽略的构建输出没有加入仓库。远端 `main` 与本地提交一致。

## Android 正式 Release

- 使用 GitHub Actions 的 Android 专用工作流构建，未再使用本地未完成的 Release 编译。
- Release 已发布为 [`v1.0.0-android`](https://github.com/dingdang19991/juying-app/releases/tag/v1.0.0-android)，标题为“聚影 Android / Android TV 1.0.0”。
- Release 为正式公开状态，包含 `juying-1.0.0-android.apk` 和 `SHA256SUMS.txt`。APK SHA-256 为 `d9b48b73320b23a5345114f3bc262742037729ee4ccf461799f8003c268a2dd0`，大小约 65.6 MB。
- GitHub Actions 已验证 `applicationId=app.juying.android`、`versionName=1.0.0`、`versionCode=100` 和 APK 签名。
- 下载回本地复核的证书 SHA-256 为 `7d28c6c082c48b8244a1ed1ad80352a2379f94dba2154e3d2050f93bb46a0473`，APK SHA-256 与 Release 的 `SHA256SUMS.txt` 一致。
- 第三方许可与更新记录已重置为 1.0.0，旧 `docs/releases` 文件已清理，仅保留 `v1.0.0-android.md`。
- 许可页改动后 `:app:testDebugUnitTest` 通过，Debug 单元测试构建成功。

## 平板底部导航

- Android 平板在展开宽度下使用屏幕底部居中的胶囊导航，不再显示左侧竖向导航栏。
- 桌面大窗口继续使用左侧导航栏，平板页面滚动内容为底部胶囊预留空间。
- 平板迷你播放栏与胶囊在底部居中上下排列，避免右下角悬浮栏与胶囊重叠。
- Android 单元测试 106 项全部通过，Debug APK 构建成功；本次没有平板设备可供实际界面检查。

## Android 性能优化

- Release 开启 R8 代码压缩和资源压缩，APK 从约 65.6 MB 降至约 50.9 MB，减少约 22.47%。
- 首页、搜索、分类、榜单和漫画滚动监听增加 `distinctUntilChanged()`，减少重复状态更新和无效重组。
- 首页热度/播放量格式化改用无 `String.format` 分配的数值格式化，减少高频卡片渲染时的对象创建。
- Debug 单元测试 106 项通过，Release 构建、签名校验、手机 Activity 和 TV Activity 启动检查通过。

## Android / Android TV 删除漫画和 Telegram 频道功能

- 删除独立漫画阅读器、漫画站点 provider、Android 漫画插件适配及其页面/状态/测试代码。Android plugin manifest 不再接受 `comic` 类型，保留 QuickJS、视频、短剧、直播、小说和音乐插件宿主。
- 删除 Android Telegram 频道浏览、频道/私聊页、TDLib 登录与服务、TDLib 图片和播放器数据源、`tg:` / `td:` 影片路由与 Android TDLib AAR。
- 删除备份和 WebDAV 适配层对漫画/频道数据的导入导出，旧归档字段按忽略/清理路径处理，其他历史、收藏、插件、音乐和书源同步保留。
- 保留红果“漫剧”视频榜单、普通直播/M3U/TVBox 播放和 Legado 文本书正文中的行内插图。这些使用通用视频/小说阅读能力，不是独立漫画 reader/provider。
- 更新 Android TV WebDAV mock 目录与默认目录 `juying` 对齐，10 项定向同步 instrumentation 全部通过。
- `:app:testDebugUnitTest` 100 项通过，`:core:test` 250 项通过、24 项可选用例跳过，均无失败。
- GitHub Actions 已更新 `v1.0.0-android` 发布资产，APK 从上一版 50,880,077 bytes 缩至 12,464,630 bytes，SHA-256 为 `621134cc059ccdd460813f02240a8109d1cd09c60f30589f5660dbca67d2062c`，签名与现有发行证书一致。

## 视频版进一步清理与榜单分页

- 删除 Android/Android TV 小说阅读器、Legado 运行时、音乐播放器、音乐/小说插件类型、服务、账号书架同步与非视频测试。保留视频播放和固定六段同步协议的兼容段名。
- 移除 Rhino、Gson、OkHttp DoH、xmlpull/KXml2 依赖及许可证条目。APK 包内容扫描未发现这些已删除模块。
- 找剧分页保存独立游标并跨重复页继续请求，插件榜单 seenIds 统一解包。首页共享缓存每榜收集前 12 条唯一内容，每个首页榜单货架独立展示前 12 张并标全排名，Hero 单独展示。
- :app:testDebugUnitTest 98 项与 :core:test 210 项通过，16 项网络探针跳过，0 failures、0 errors。本地 Release APK 为 11,825,829 bytes，SHA-256 为 ba76b2ad18a07478d19715e48a3b1093686767198695c9e3641ca80a51475753；GitHub Release APK 为 11,825,820 bytes，SHA-256 为 c84018e19390e6b5d29c349debe7ab6832f237066235d4741d24a56eb5bccf6c。
