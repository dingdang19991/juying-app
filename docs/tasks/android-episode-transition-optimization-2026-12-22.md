# Android 手机与 TV 无感切集优化

> 历史任务记录。本文中的 1.0.1、版本码 101、APK 大小与 SHA-256 均是当时的构建快照，不代表 1.0.2 发布包。

## 切集实现

- 播放下一集时复用当前 ExoPlayer 播放队列。当前集播放期间把已准备的下一集追加到队列，由 Media3 自动接续，自动切集不再暂停播放器、替换媒体源并重新 prepare。
- 手机与 TV 共用切集状态。保留当前画面，在目标首帧已缓存时覆盖交接画面，加载提示延后 280 毫秒。
- 播放器队列最多预备一个后继集。Media3 转换回调同步更新集数、线路媒体、画质、弹幕、观看进度和转场状态，并移除已播放的旧队列项。
- ExoPlayer 为后继媒体项额外预加载 15 秒内容，手动选下一集时也优先直接切到队列项。
- 下一集由独立 ExoPlayer 提前准备，并绑定到第二个独立的 PlayerView/TextureView。不能把 STATE_READY 当作首帧已解码，切换前必须确认隐藏表面已实际渲染首帧。
- 隐藏播放器静音且不申请音频焦点。第一帧出现后停在片头位置，继续等待 Media3 填充至少 5 秒前向缓冲，最多等待 8 秒；自动切换只有在首帧和前向缓冲都达标时才提升侧车，慢网会保留当前画面等待侧车，超时才回退到正常取流。
- 自动连播在上一集剩余约 1,000 毫秒时提升隐藏播放器。手机和 TV 只交换两个表面的可见层，不在切换时重新绑定可见 Surface。自动切换不再叠加可能模糊的 TextureView 位图，已附着且完成首帧预热的侧车会在同一主线程交接点直接提升，旧表面随后才清理交接状态和释放旧播放器。播放器不接管 TextureView/SurfaceTexture 的内部帧监听，避免影响 Media3 的纹理更新。已释放播放器会忽略延迟到达的 AndroidView 回调。
- 若下一集未能在边界前解析、解码首帧或填充到预期缓冲，沿用已有取流回退路径。远端网络、过期播放地址及片源分段仍可能触发回退。
- 手动下一集会跳到已准备的队列项。关闭自动连播时播放器停在当前集边界，用户仍可手动继续。“本集播完暂停”继续优先于自动接续。
- 短集播放稳定后开始解析并预热下一集。当前集进入最后 25 秒且自身至少有 8 秒前向缓冲时，最多 3 分钟的下一集会完整预取。CENC 媒体下载完整文件，本地 HLS 预取全部媒体段，渐进式 HTTP 媒体预取完整内容。
- 完整预取任务会在切集、换线路、换画质、强制重新取流、退出播放器或关闭预取时取消，不会把刚切入的当前集再次当作后台下载目标。
- 下一集预热缓存按线路隔离。首帧缓存按实际位图分配量限为 12 MiB，API 21–26 提取的全尺寸帧先缩小到不超过 720×1280。

## 其他源码优化

- Android 主源码中没有独立的漫画阅读器、Telegram 频道、音乐播放器或小说阅读器模块。备份与同步仍会过滤历史非视频字段以兼容旧数据。
- 保留红果漫剧榜，因为该榜使用现有视频详情与播放路径。通用视频插件、直播频道和 Android TV 播放保持可用。
- 删除无效的小说夹具调试接收器和未使用的底栏音乐图标分支。
- org.json 只作为核心模块编译时依赖与测试依赖，不重复打包 Android 系统已有的 JSON 类。
- Lint 使用 8.10.0，避开 AGP 8.7.3 默认 Compose lint 检测器的 Kotlin Analysis API 崩溃。API 21 的锁屏安全状态检测兼容旧系统，播放器 BOM 字符使用转义字面量。过期 lint baseline 已删除。

## 验证

- `:core:test` 共 240 项，0 失败、0 错误，16 项环境测试跳过。`:app:testDebugUnitTest` 共 112 项，全部通过。
- 模拟器 `PlayerSessionPlaylistTest` 四项与 `PlayerNetworkTransitionHarnessTest` 三项全部通过。测试覆盖预滚播放器交接、旧播放器等 PlayerView 解绑后才释放、真实 TextureView 的隐藏预渲染和层级提升。隐藏 TextureView 在提升前已渲染首帧并预缓冲约 59 秒，提升后没有发生 `STATE_BUFFERING`，sidecar 使用原 TextureView 继续播放。
- `:app:lintDebug` 成功，0 个错误、203 个警告、7 个提示。最新播放器专项 instrumentation 7/7 通过，包含自动切集、手动切集、Surface 交接和网络预热路径。最新 `:app:assembleDebug` 成功。
- 最新 Debug APK 为包名 `app.juying.android`、版本 `1.0.1`、版本码 `101`，大小 37,675,602 字节，SHA-256 `4CEF74033073A8D38E190F63FB5DF8D090A2A4E2FD8816F5ABC5B04DB5D724E8`。
- 最新 APK 在独立目标进程 UID 10131 下通过真实红果 1080p HEVC 片源连续观察多次自动切集。截图 [012.png] 到 [013.png] 显示上一集直接过渡到下一集清晰首帧，没有黑帧、模糊帧或加载提示。日志记录 ep:0:2 到 ep:0:7 的 sidecar candidate、attached、first frame、warm ready，预热量约 5–20 秒，切集窗口没有 `PlaybackException`、`BUFFERING`、`STATE_BUFFERING` 或 `Player media load failed`。

## 实际边界

本地 Surface 网络测试确认预渲染播放器切换后没有缓冲事件，真实片源模拟器测试确认多个集尾连续自动接续。当前证据覆盖目标 APK 和模拟器，实体 Android TV 与其他手机型号尚未实测，设备编码器、系统合成器、网络拥塞、播放地址有效期和 HLS 分段仍可能触发既有回退路径。

## 后续切换时序优化

- 自动提升时侧车先在隐藏表面静音预播放，旧表面保持可见，等新表面完成 UI 帧交接后再暂停旧播放器。自动路径不重复申请音频焦点，避免音轨 stop 到新焦点之间的间隙。
- 自动提升的视觉层与播放器 attach 状态分离，旧 TextureView 覆盖侧车启动窗口，手动切集继续使用原有暂停与交接流程。
- 播放器在集尾没有准备好侧车时，会在当前最后画面上有界等待预取和预热完成，再执行切换，避免直接进入全新取流。
- 弹幕布局的首次计算与后续重算统一放到 `Dispatchers.Default`，避免在切集期间同步构建评论布局阻塞主线程。
- 手机和 TV 的 `PlayerView` 注册实际 Android View。侧车已完成首帧和缓冲预热后，切集先直接提升已附着的 TextureView，再在同一主线程交接点恢复新音频并暂停旧播放器。若 View 尚未附着，沿用下一帧回调路径。
- `frame_presented` 会清除等待中的 Surface 状态，避免后续 AndroidView 回调重复请求音频焦点或重复暂停旧播放器。
- 最新 Debug APK 大小 37,675,602 字节，SHA-256 `4CEF74033073A8D38E190F63FB5DF8D090A2A4E2FD8816F5ABC5B04DB5D724E8`。在 MuMu `127.0.0.1:7555` 的真实红果片源上，最新两次自动切集的 `switch_begin` 到 `frame_presented_begin` 分别约 6.7ms 和 5.0ms，日志没有切集时的 `BUFFERING`、`PlaybackException`、`AudioTrack stop`、重复 `surface_attached_manual` 或重复音频焦点申请。最终证据文件为 `android/final-real-transition-latest-after-clear.log` 和 `android/final-real-playing-latest-after-clear.png`。
- 最新 `:app:testDebugUnitTest`、`:app:lintDebug` 和 7 项播放器 instrumentation 均已重新执行并通过。
