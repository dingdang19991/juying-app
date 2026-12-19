# juying 品牌与播放设置记录

## 修改内容

- Android 版本号改为 1.0.0，versionCode 改为 100。
- 更新检查仓库改为 dingdang19991/juying-app。
- Android 启动图标资源替换为用户提供的 file_0000000084cc81fabb6bd20569ce26d6.png，并同步生成各密度图标资源，adaptive icon 背景改为黑色。
- WebDAV 默认远程目录改为 juying，已有 iDuanJu 默认目录会在读取配置时迁移为 juying。
- 去广告默认关闭，保存过用户设置的设备继续使用已保存值。
- 默认播放倍速改为 1.0x。
- 播放设置恢复为固定倍速预设，不再提供自定义倍速。

## 验证

- 使用 JDK 21 执行 android\gradlew.bat :app:testDebugUnitTest :app:assembleDebug --no-daemon，测试和 Debug APK 构建均通过。
- APK aapt dump badging 显示 versionCode=100、versionName=1.0.0。
- Debug APK 已包含替换后的 ic_launcher 各密度资源和内置红果插件。
