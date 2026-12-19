# Android 内置红果插件记录

## 结果

Android 首次启动时会自动安装内置的红果短剧插件 `com.iduanju.hongguo`，当前插件版本为 `2.0.24`。插件会以启用状态写入本机插件索引，用户已有的更高版本和启用状态会保留。

插件资源位于 `android/app/src/main/assets/builtins/hongguo.idjplugin`。Android `PluginStore` 在启动时读取该资源，校验包格式和插件 ID，再调用现有安装流程完成安装。使用单独的 `builtins` 路径可以避开 Debug 测试资源 `Plugins` 目录的大小写冲突。

## 验证

- JDK 21 下 `:app:assembleDebug`、`:app:testDebugUnitTest` 和 `:app:assembleRelease` 均通过。
- Debug 和 Release APK 均包含 `assets/builtins/hongguo.idjplugin`，文件大小为 195,730 字节。
- Debug APK 在 Android 模拟器首次启动后，应用私有目录出现 `files/plugins/com.iduanju.hongguo/bundle.idjplugin`，插件索引记录版本 `2.0.24`、启用状态 `true` 和来源 `builtin`。
- Release APK 已在模拟器安装并启动。Release 构建不可用 `run-as` 读取私有目录，故私有目录检查使用同源码的 Debug 构建完成。

## Git 与 APK

在源码目录初始化了 `main` 分支，基线提交为 `d3c6b34`。功能实现作为后续独立提交保存。

Release APK 输出到工作区根目录的 `iDuanJu-1.0.36-android-hongguo-builtin.apk`，原有 APK 保持原样。当前环境未配置发行密钥，所以新 APK 使用 Android Debug 证书签名。原有 APK 使用不同证书，新包不能覆盖升级原 APK 的安装。
