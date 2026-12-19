# 聚影名称与黑色启动页记录

## 修改内容

- Android launcher 与电视应用显示名称统一为“聚影”，共用 `app_name` 字符串。
- Android 普通窗口背景设为纯黑，Android 12+ 系统启动页也设为纯黑。
- 用户提供的高分辨率图标用于启动页，并生成锐化后的各密度 launcher icon 资源。
- 内容过滤词表说明调整为“插件、黄果的结果”。
- 设置页清空播放缓存下方新增可打开 GitHub 的“GitHub原作者：my-name-is-alan”。

## 验证

- 使用 JDK 21 执行 android/gradlew.bat :app:testDebugUnitTest :app:assembleDebug --no-daemon。
- APK 版本标识为 versionName 1.0.0、versionCode 137。
- Debug APK 内包含 mipmap 图标资源和高分辨率启动页图标。
