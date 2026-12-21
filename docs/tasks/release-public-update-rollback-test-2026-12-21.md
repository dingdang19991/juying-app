# 公开仓库与 Android 更新回退验证

## 发布调整

- GitHub 仓库已改为公开，仓库地址为 `dingdang19991/juying-app`。
- `v1.0.1-android` Release 简介首段改为“聚影 1.0.1 面向 Android 手机、平板和 Android TV。”。
- 保留 `v1.0.0-android` 与 `v1.0.1-android` 两个正式 Android Release，供更新和回退测试。

## 实机模拟器验证

- 安装 GitHub Release 的 `juying-1.0.0-android.apk`，应用元数据为 versionName `1.0.0`、versionCode `100`。
- 在设置中点击“检查更新”，成功发现 `1.0.1`，更新弹窗显示当前 `1.0.0` 与新版本 `1.0.1`。
- 打开“版本列表与回退”，成功显示 `v1.0.1` 和 `v1.0.0` 两个版本。
- 安装 `juying-1.0.1-android.apk` 后再次打开版本列表，`v1.0.1` 显示“当前”，`v1.0.0` 显示“回退”。
- 版本列表由公开 GitHub Releases API 返回，测试设备无需登录仓库。
- 从 `1.0.0` 更新弹窗点击“更新”后，应用实际下载到安装器，确认安装后设备包元数据变为 versionName `1.0.1`、versionCode `101`，系统安装器显示“已安装应用”。

## 发布资产

- `v1.0.1-android` APK SHA-256 为 `56cd1e5602abe96349f39258dc8951239675bc3251fc48e5dbfbb7637e109e96`。
- `v1.0.1-android` Release 页面为 `https://github.com/dingdang19991/juying-app/releases/tag/v1.0.1-android`。
