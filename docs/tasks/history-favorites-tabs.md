# 观看历史与收藏底部入口记录

## 修改内容

- 底部胶囊顺序固定为首页、找剧、观看历史、收藏、设置。
- 观看历史和收藏使用现有 `library/{kind}` 页面路由，直接复用已有列表页面。
- 历史和收藏列表隐藏左上角返回按钮，收藏页标题统一为“收藏”。
- 收藏管理浮动操作条按底部胶囊高度计算底部间距，展开后位于胶囊上方。
- 设置页移除观看历史、我的收藏和下载管理。
- 删除设置页中对应的继续观看、收藏卡片和下载管理实现，保留剧星榜及其他设置。
- 底栏排序页同步识别观看历史和收藏两个新入口。

## 验证

- 工作目录为 `E:\ceshiiduanju\iDuanJu-1.0.36-release`。
- 使用 JDK 21 执行 `android\gradlew.bat :app:testDebugUnitTest :app:assembleDebug --no-daemon`，测试和 Debug APK 构建均通过。
- 最新底部导航定义位于 `android/app/src/main/java/app/iduanju/data/SettingsStore.kt`，路由与图标位于 `RootScreen.kt`。
