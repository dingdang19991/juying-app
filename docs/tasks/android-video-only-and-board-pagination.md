# Android / Android TV 视频版清理与榜单分页修复

## 产品边界

Android 手机、平板和 Android TV 仅保留视频能力。保留长视频、短剧、直播、M3U/TVBox、视频插件、红果账号、观看历史、收藏、WebDAV 同步和视频播放器。独立小说阅读器、音乐播放器、音乐/小说插件类型及对应播放服务已移除。共用二维码编码器迁移到 ui/components，仍服务视频插件登录和 TV 输入。

## 代码清理

- 删除 app/music、app/novel、core/novel 和 PluginNovel，移除音乐与小说初始化、UI、音频互斥层、后台服务、备份合并分支和账号书架同步。
- PluginManifest 只接受 video、shortdrama 和 live。插件索引重载时会清理旧音乐、小说及其他非视频插件记录。
- 移除 Rhino、Gson、OkHttp DoH、xmlpull/KXml2 依赖与对应许可说明。Jsoup、Media3、FFmpeg、RTMP、OkHttp、Coil、Haze、QuickJS 仍为视频链路所需依赖。
- 固定六段 Sync v2 归档协议继续保留 novels / legado 段名以兼容其他设备，但视频版不再解析、生成或启动小说/音乐运行时。旧字段在同步写回时清理。
- 开源许可页仅保留当前视频版实际依赖和红果/TVBox 播放协议来源。

## 榜单修复

- 找剧页不再用“已加载条目数除以 12”推算下一页，改为独立保存 page/offset/session 游标。
- 跨页去重后如果当前页没有新条目，会继续按上游游标请求后续页，直到获得需要的条目、上游明确结束或达到空页保护上限。
- 插件榜单统一把 plugin:<id>:<base64> SID 解包成当前插件需要的原始内容 ID，再传入 seenIds / filter_ids。
- 手机和 TV 首页共享同一榜单缓存逻辑，每个榜单收集前 12 条唯一短剧；每个首页榜单货架独立固定展示前 12 张并显示排名。Hero 轮播单独展示，不从货架的 12 张名额中扣除。若上游实际不足则显示实际数量。

## 验证

- :app:testDebugUnitTest 98 项与 :core:test 210 项通过，合计 308 项，0 failures、0 errors，16 项网络探针跳过。
- 新增分页测试覆盖每页 10 条、重复页、hasMore 提前为 false、静止视口触发续页与插件 SID 解包。
- 对应用户截图，找剧首屏曾停在 #11 并误报无更多，手机首页热播榜没有名次且缓存只有 11 条，TV 首页只给货架前三张加名次。实时红果接口首屏实测返回 11 条、hasMore=true、nextOffset=10，下一页 offset=10 返回 10 条。调试模拟器确认手机首页完整显示 #1–#12，找剧榜单已滚动到 #21，手机和 TV 榜单统一标出完整名次。
- Release 构建成功，本地 APK 为 11,826,202 bytes，SHA-256 5fd6fef251d1e71545d0299805f6a1047ec944dde3d515c32725dc1ab1e8a270；前一份 GitHub Release APK 已通过校验，下一次 Actions 发布将覆盖为本轮构建。
- APK 通过 applicationId、版本、签名校验，压缩包中未找到音乐、小说、漫画、Telegram、TDLib、Rhino 或 Gson 类/资源。安装到模拟器后手机 MainActivity 与 TV TvActivity 均启动成功。

## 未覆盖

本轮没有实体平板或实体 Android TV 设备，UI 验收使用现有 Android 模拟器完成。固定六段同步协议的旧小说/Legado段仍保留格式测试，避免破坏跨设备归档读取。
