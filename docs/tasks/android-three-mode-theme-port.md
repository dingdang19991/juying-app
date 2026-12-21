# Android 三档外观主题移植记录

## 范围

将 `iDuanJu-1.0.37-release` 中已有的 Android 三档外观选择移植到本目录 `iDuanJu-1.0.36-release`。本次只改 Android 手机/平板主题，不移植其他 1.0.37 功能。

## 实现

- 设置页“外观”增加“跟随系统 / 浅色 / 深色”分段选择。
- 选择保存到本机 `SharedPreferences` 的 `stv.theme.appearance`。首次使用或遇到无效值时采用“跟随系统”。
- Android 主界面根主题即时响应保存值及系统深浅模式变化。
- Android TV 和视频播放器继续使用各自固定深色主题。桌面端已有同类三档主题，本次没有改动桌面源码。

## 验证

- `:core:test` 通过，212 项，16 项可选测试跳过，0 failures、0 errors。新增 `AppAppearanceModeTest` 的 2 项测试通过。
- `:app:testDebugUnitTest` 通过，98 项，0 failures、0 errors。
- `:app:assembleDebug` 通过。APK 元数据为 `app.juying.android`、`1.0.0`、versionCode `100`。
- 未执行模拟器界面点击验收。
