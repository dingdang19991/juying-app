# 成人细粒度门控与长视频预缓冲移植

## 移植范围

功能来源为 `iDuanJu-1.0.37-release`，目标为本地 `iDuanJu-1.0.36-release` 的 Android 手机、平板与 Android TV。保留目标分支的三档主题和首页/找剧布局改动。

## 成人门控与设备锁

- 增加成人内容总开关、黄果分项开关，并继续过滤未成年人及非自愿题材。
- 黄果入口和成人视频插件列表、详情换源、搜索、剧星榜、TV 首页/搜索/找剧均应用设备锁状态。
- 片源管理和 TV 片源设置提供系统设备凭据验证的隐藏片源锁。解锁状态只存在内存中，应用重新启动或离开前台后锁定。锁配置不会进入备份。
- 便携备份映射总开关、频道/漫画分开关和黄果开关，兼容旧版 Android 备份和 iOS 备份的字段语义；细粒度状态参与 WebDAV 合并。
- 成人频道和漫画模块不在当前视频版中，设置页没有保留对应的分开关。旧 Android / iOS 备份中的成人频道和漫画字段仍读取用于迁移总闸语义，新的备份和同步不再写回这些字段。没有恢复 Telegram 频道或漫画模块。

## 长视频预缓冲

- 增加关闭、128 MB、256 MB、500 MB、1000 MB 档位，默认 128 MB。
- 对长视频 HLS VOD 分片与渐进式 MP4 字节块按播放位置预取，短剧继续使用原有下一集预加载。
- 预缓冲使用独立的 2 GB LRU Media3 磁盘缓存，并在播放时从该缓存读取。片源管理可查看和清空预缓冲缓存。

## 验证

- `:core:test` 通过，240 项，16 项可选/联网测试跳过，0 failures、0 errors。新增成人门控、设备锁及长视频预缓冲测试均通过。
- `:app:testDebugUnitTest` 通过，103 项，0 failures、0 errors、0 skipped。
- `:app:assembleDebug -PidjIsolatedQa=true` 成功，APK 元数据为 `app.juying.android.legadoport`、versionName `1.0.0`、versionCode `100`。APK 在 `android/app/build/outputs/apk/debug/app-debug.apk`，大小约 37.9 MB。
- 隔离 Debug APK 已安装到 `emulator-5554`，手机 `MainActivity` 成功成为前台 Activity。日志中未发现该进程的 `FATAL EXCEPTION`。模拟器检查了成人门控、设备锁与长视频预缓冲设置页，并清理了检查截图。
- 模拟器原有 `app.juying.android` 与本次默认 Debug 签名不兼容，未覆盖安装。使用工程已有隔离 QA 包名完成设备安装。
- 本次没有实际通过 Keyguard 指纹/密码流程，也没有用真实长视频网络源验证缓存命中；验证范围为设置界面、Activity 启动和纯 JVM 预缓冲调度测试。

## TV 筛选分页

- TV 找剧筛选每批指定 14 项，内置红果插件请求体的 limit 和默认 offset 步长同步为 14，避免第二行少于 7 部。
- 内置红果插件升级到 2.0.25，并重算 `main.js` SHA-256 完整性值，确保现有安装能识别内置插件更新。
- TV 状态测试验证每次筛选请求传入 14 项，插件资产测试验证 limit、offset 步长和完整性哈希。
