# 首页与底部导航入口移除记录

## 修改内容

- 底部胶囊源码保留首页、找剧、观看历史、收藏、设置，音乐和小说不再属于底部导航定义。
- 首页 `HomeSource` 不再包含 Telegram 频道、漫画和小说，内置首页源列表不再创建这些页面。
- 首页频道工作台不再提供频道、漫画、小说、音乐的开关和关闭入口。
- 片源管理页移除了对应的功能开关和底栏音乐、小说入口开关。
- 移除了音乐、漫画相关的不可达导航路由、转场分支、旧开关备份字段和首页指纹字段。
- 兼容旧配置时不再恢复这些已删除的首页或底栏开关。

## 验证

- 工作目录为 `E:\ceshiiduanju\iDuanJu-1.0.36-release`。
- 使用 JDK 21 执行 `android\gradlew.bat :app:testDebugUnitTest :app:assembleDebug --no-daemon`，测试和 Debug APK 构建均通过。
- 源码检索确认不再存在 `showMusicTab`、`showNovelTab`、`showChannelsTab`、`showMangaTab`、`HomeSource.channels`、`HomeSource.manga`、`HomeSource.novel` 等入口定义。
- 音乐、小说和漫画底层模块仍保留给播放器、同步等其他代码使用，用户可见导航和首页入口已从源码移除。
