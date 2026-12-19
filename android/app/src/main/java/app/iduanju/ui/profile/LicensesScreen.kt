package app.iduanju.ui.profile

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.iduanju.ui.components.dsCard
import app.iduanju.ui.theme.IdjThemeColors

/** Android / Android TV 1.0.0 third-party notices. */
@Composable
fun LicensesScreen(onBack: () -> Unit) {
    SettingsListPage("开源许可", onBack, spacing = 14.dp) {
        license("聚影", "GPL-3.0 · 禁止付费分发", "本应用源码以 GPL-3.0 开源。")
        license("AndroidX · Jetpack Compose · Media3 · Android TV Material", "Apache License 2.0", "手机、平板和 Android TV 界面、导航、生命周期与播放器基础组件。")
        license("Jellyfin Media3 FFmpeg Decoder", "GPL-3.0", "音频软件解码。使用 org.jellyfin.media3:media3-ffmpeg-decoder:1.5.0+1，源码见 github.com/jellyfin/jellyfin-androidx-media。")
        license("OkHttp · Okio", "Apache License 2.0 · Square, Inc.", "网络请求与安全 DNS。")
        license("LibRtmp Client for Android 3.2.0", "Apache License 2.0 · Ant Media", "RTMP 播放（media3-datasource-rtmp 的依赖，未修改），封装 RTMPDump 的 librtmp（LGPL-2.1）；来源 github.com/mekya/LibRtmp-Client-for-Android。")
        license("Haze", "Apache License 2.0 · Chris Banes", "毛玻璃材质。")
        license("Coil", "Apache License 2.0", "封面与图片加载。")
        license("Kotlin · kotlinx.coroutines", "Apache License 2.0 · JetBrains", null)
        license("QuickJS", "MIT License", "插件脚本运行时（经 QuickJS 包装库），沙箱封装为本应用代码。")
        license("Gson 2.11.0", "Apache License 2.0 · Google Inc.", "JSON 序列化库，未修改；来源 github.com/google/gson。")
        license("hongguo-open-player", "GPL-3.0-only · zfdang (commit 3f687c5)",
            "红果播放签名（Argus 551 / Ladon）参考其 src/server/native/argus.js 移植，Android 与 Android TV 共用。")
        license("红果当前播放器签名", "Apache-2.0 变换来源 · OpenHongguo 05aa580 / gateway 0613b49",
            "当前 Medusa 封装移植自 get_video_streaming，KS/自定义变换源自 OpenHongguo，已按原生合成向量验证。源码、修改范围和许可见仓库 THIRD_PARTY_NOTICES.md。")
        license("MangaDex API", null, "MangaDex API 仅请求全年龄 / 轻度分级内容。")
    }
}

/** One card per third-party project. */
private fun LazyListScope.license(name: String, license: String?, note: String?) = item(name, "license") {
    val c = IdjThemeColors
    Column(Modifier.fillMaxWidth().dsCard(18.dp).padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(name, color = c.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        license?.let { Text(it, color = c.secondary, fontSize = 14.sp, lineHeight = 19.sp) }
        note?.let { Text(it, color = c.secondary, fontSize = 12.sp, lineHeight = 17.sp) }
    }
}
