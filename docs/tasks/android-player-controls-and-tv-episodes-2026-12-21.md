# Android 播放器控制与 TV 选集优化

## 本轮修改

- TV 播放器选集改为每页 50 集，210 集时分为 50、50、50、50、10。详情页继续使用原有分组。
- TV 播放器集数网格由 10 列调整为 8 列，数字标签限制为单行，避免两位和三位集号被挤成多行。
- TV 播放控件左右两侧改为上一集和下一集，首集与末集对应按钮禁用。
- 手机和平板播放器移除跳过片头与独立音轨字幕入口，音轨和字幕选择并入播放设置。
- 播放设置替代右上角三点入口，面板移除画质快捷项。横屏播放器五个底部胶囊等宽分配，竖屏播放器新增播放设置入口。
- 顶部状态徽标保留原有点击打开播放设置的行为。
- 直播播放器的独立音轨字幕入口改为播放设置。
- 内置红果插件版本保持 2.0.24。

## 验证结果

- `:core:test` 共 240 项，0 失败，0 错误，16 项跳过。
- `:app:testDebugUnitTest` 共 106 项，0 失败，0 错误，0 项跳过。新增 TV 选集测试覆盖 50 集分组、详情页默认分组和当前集分页定位。
- `:app:assembleDebug -PidjIsolatedQa=true` 构建成功。隔离版 APK 为 `android/app/build/outputs/apk/debug/app-debug.apk`，包名 `app.juying.android.legadoport`，版本名 1.0.0，版本码 100。
- `PortraitDockLayoutTest` 在已连接的手机模拟器上单独运行通过。
- 全量 Android instrumentation 共运行 42 项，其中 12 项失败。失败集中在首页侧栏、找剧入口、M3U 页面与 TV 导航焦点流程。当前连接设备为手机模拟器，TV 播放界面尚未在实体电视上验收。
- `git diff --check` 无空白错误。

## 播放设置样式与 TV 红果登录首帧补充

- 播放设置中的“音轨字幕”入口改为与“弹幕设置”相同的卡片行，摘要展示当前音轨和字幕状态。点击后进入音轨/字幕选项面板，该面板添加关闭按钮。
- TV 红果登录页的隐藏 WebView 改为原生扫码卡片显示一帧后再创建，手机登录仍立即挂载 WebView。若刷新发生在网页就绪前，会在页面就绪后执行。
- 新增 `PlayerSettingsEntryRowTest` 与 `HongguoLoginStartupTest`。
- 最后一次 `:app:testDebugUnitTest :app:assembleDebug -PidjIsolatedQa=true` 成功。针对新增播放器和登录入口的模拟器 instrumentation 运行 4 项，0 失败。
- 二维码图像仍依赖红果网页与登录服务的网络响应，本地延后 WebView 挂载只改善登录页首帧，不改变上游二维码响应时间。

## TV 红果登录入口卡顿修复

- 用户补充卡顿发生在点击账号中心“红果账号扫码登录”后、登录页出现前。核对入口链后，点击仅直接导航，原入口卡顿来自目标页同步构造隐藏 WebView 并启动完整 PC 网页。
- TV 登录页现在不创建 WebView，改为原生登录卡片和 `get_qrcode` 请求。二维码网络请求在后台执行，响应 Cookie 写入共享 `CookieManager`，登录状态继续使用原生 `check_qrconnect` 与现有账号资料同步。手机 WebView 登录流程保留。
- 实测红果 QR 接口返回 HTTP 200、有效 PNG 二维码和 3 个 Cookie，工具环境样本请求用时约 767 ms。实际设备耗时仍随网络与服务状态变化。
- 内置二维码请求参数、响应解析测试加入 `HongguoWebAccountQrStartTest`。`HongguoLoginStartupTest` 验证 TV 登录视图不挂载 WebView、手机登录仍挂载 WebView。
- `:core:test :app:testDebugUnitTest :app:assembleDebug -PidjIsolatedQa=true` 构建成功；app 单测 109 项，0 失败。播放器/登录专项 instrumentation 4 项，0 失败。
- 使用同一请求 URL、User-Agent 和 Referer 对红果扫码接口实测 HTTP 200，返回二维码 PNG 与 Cookie，样本耗时约 767 ms。
