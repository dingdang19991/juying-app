# 成人设置清理与 TV 筛选分页

## 成人内容设置

- 移除“成人频道”和“成人漫画源”两个设置项及其运行时子开关。对应 Telegram / 漫画模块不在当前 Android 视频版中。
- 保留成人总开关、黄果子开关与设备身份验证锁。
- 清理新备份和 WebDAV 合并中的成人频道/漫画状态导出。读取旧 Android / iOS 备份时仍接受原字段，用于兼容总开关迁移，之后不会写回已移除字段。

## TV 找剧筛选

- TV 筛选每批向片源请求 14 条，适配当前 7 列网格的两整行布局。
- 内置红果筛选接口使用同样的 14 条 limit 和 offset 步长，第二次加载继续从 14 开始，避免页间偏移不一致。
- 内置红果插件版本保持为用户指定的 2.0.24。筛选脚本修改后重新计算 `main.js` SHA-256 完整性值。

## 验证

- `:core:test` 通过，240 项，16 项可选/联网测试跳过，0 failures、0 errors。
- `:app:testDebugUnitTest` 通过，103 项，0 failures、0 errors、0 skipped。
- `:app:assembleDebug -PidjIsolatedQa=true` 成功，模拟器安装并启动 `app.juying.android.legadoport`。界面截图检查确认每批 14 条，点击加载更多后总数继续到 28。
- 插件资产测试验证内置红果 2.0.25 版本、limit/offset 约定与完整性哈希匹配。
