# 开源许可条目修正记录

开源许可页恢复此前保留的 Android 依赖和项目条目，只移除用户指定的四项：包子漫画、Telegram 网页预览、Rhino 1.7.15、TDLib 1.8.71。同步移除“漫画与频道解析均为本应用独立实现”的说明。MangaDex API 条目及其适龄请求说明保留，其他既有许可条目保留。

使用 JDK 21 执行 `android\gradlew.bat :app:testDebugUnitTest :app:assembleDebug --no-daemon`，测试和 Debug APK 构建通过。
