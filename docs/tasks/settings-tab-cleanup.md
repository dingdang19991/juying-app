# 设置页入口调整记录

## 修改内容

- Android 底部胶囊导航的 `我的` 默认名称改为 `设置`。
- 兼容旧设备和同步数据中保存的 `profile=我的` 标签，显示时统一为 `设置`。
- 从设置页快捷入口中移除 Telegram 频道、漫画、小说、音乐与音源设置。
- 保留下载管理、片源管理、插件、备份、外观和维护等设置入口。

## 验证

- 工作目录为 `E:\ceshiiduanju\iDuanJu-1.0.36-release`。
- 使用 JDK 21 执行 `android\gradlew.bat :app:testDebugUnitTest --no-daemon`，测试通过。
- 修改涉及 `SettingsStore.kt`、`RootScreen.kt`、`ProfileScreen.kt` 和 `BottomTabPrefsAndSyncTest.kt`。
