package app.iduanju.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.Icon
import java.util.Locale
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.iduanju.IdjApp
import app.iduanju.core.playback.PrefetchSettings
import app.iduanju.data.BottomTabPrefs
import app.iduanju.ui.player.EpisodeCache.ClearResult
import app.iduanju.ui.player.LongVideoCache
import app.iduanju.ui.components.ButtonTone
import app.iduanju.ui.components.GlassButton
import app.iduanju.ui.components.GlassConfirm
import app.iduanju.ui.components.GlassDialog
import app.iduanju.ui.components.GlassSlider
import app.iduanju.ui.components.GlassTextField
import app.iduanju.ui.components.rememberDeviceAuth
import app.iduanju.ui.components.pressClick
import app.iduanju.ui.components.rowClick
import app.iduanju.ui.player.DanmakuPrefs
import app.iduanju.ui.player.PlayerPrefs
import app.iduanju.ui.theme.IdjThemeColors
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * iOS SourcesView (我的 → 片源管理): 内置 sources, adult gate (with 18+ confirmation),
 * playback options. The 红果 device override is an advanced option, folded at the bottom.
 */
@Composable
fun SourcesScreen(onBack: () -> Unit) {
    val c = IdjThemeColors
    val ia = IdjApp.instance
    val ctx = LocalContext.current
    var confirmAdult by remember { mutableStateOf(false) }
    var adStrip by remember { mutableStateOf(app.iduanju.core.hls.HLSAdFilter.enabled) }
    var prefetch by remember { mutableStateOf(ia.settings.prefetchEnabled) }
    var cacheMB by remember { mutableIntStateOf(ia.settings.playbackCacheMB) }
    var longPrefetchMB by remember { mutableIntStateOf(ia.settings.longVideoPrefetchMB) }
    var prefetchCacheBytes by remember { mutableLongStateOf(-1L) }
    val prefetchScope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        prefetchCacheBytes = withContext(Dispatchers.IO) { LongVideoCache.totalBytes() }
    }
    val speedOptions = DefaultPlaybackSpeeds.values
    var followVideoOrientation by remember { mutableStateOf(PlayerPrefs.getFollowVideoOrientation(ctx)) }
    val showFollowVideoOrientation = ctx.resources.configuration.smallestScreenWidthDp < 600
    var defaultSpeed by remember {
        mutableFloatStateOf(PlayerPrefs.getSpeed(ctx))
    }
    var autoNext by remember { mutableStateOf(PlayerPrefs.getAutoNext(ctx)) }
    var doubleTapSeek by remember { mutableStateOf(PlayerPrefs.getDoubleTapSeek(ctx)) }
    var pictureInPicture by remember { mutableStateOf(PlayerPrefs.getPictureInPicture(ctx)) }
    var autoContinueNextDrama by remember { mutableStateOf(PlayerPrefs.getAutoContinueNextDrama(ctx)) }
    var backgroundPlay by remember { mutableStateOf(PlayerPrefs.getBackgroundPlay(ctx)) }
    var danmakuOn by remember { mutableStateOf(PlayerPrefs.getDanmaku(ctx)) }
    var message by remember { mutableStateOf<String?>(null) }
    var renamingBottomTabKey by remember { mutableStateOf<String?>(null) }
    val deviceAuth = rememberDeviceAuth(
        onUnavailable = { message = it },
        onFailed = { message = "身份验证未通过" },
    )
    val adult = ia.settings.adultUnlocked
    val sourceLockOn = ia.settings.lockEnabled
    val sourceUnlocked = ia.settings.sourceLockUnlocked
    val visibleBottomTabs = ia.settings.orderedBottomTabKeys()
    val bottomTabCustomized = ia.settings.bottomTabOrder.isNotEmpty() || ia.settings.bottomTabLabels.isNotEmpty()

    SettingsPage("片源管理", onBack) {
        Group("底栏排序与命名", footer = "调整底部导航栏（平板与电视端侧栏）的顺序与短标签名称，支持 WebDAV 多端同步；建议 2–4 字（最多 12 字）。") {
            visibleBottomTabs.forEachIndexed { idx, tabKey ->
                if (idx > 0) RowDivider()
                val defaultLabel = BottomTabPrefs.DEFAULT_LABELS[tabKey] ?: tabKey
                val currentLabel = ia.settings.bottomTabDisplayLabel(tabKey, defaultLabel)
                val renamed = currentLabel != defaultLabel
                val icon = when (tabKey) {
                    BottomTabPrefs.KEY_HOME -> Icons.Filled.Home
                    BottomTabPrefs.KEY_DISCOVER -> Icons.Filled.GridView
                    BottomTabPrefs.KEY_HISTORY -> Icons.Filled.History
                    BottomTabPrefs.KEY_FAVORITES -> Icons.Filled.Favorite
                    else -> Icons.Filled.Person
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(icon, null, tint = c.text, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(6.dp))
                    Column(Modifier.weight(1f)) {
                        Text(currentLabel, color = c.text, fontSize = 15.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (renamed) {
                            Text("默认：$defaultLabel", color = c.secondary, fontSize = 11.5.sp, maxLines = 1)
                        }
                    }
                    Box(
                        Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(c.glass)
                            .graphicsLayer { alpha = if (idx > 0) 1f else 0.35f }
                            .pressClick(enabled = idx > 0, label = "上移 $currentLabel") {
                                if (idx > 0) {
                                    val next = visibleBottomTabs.toMutableList()
                                    val moved = next.removeAt(idx)
                                    next.add(idx - 1, moved)
                                    ia.settings.setBottomTabOrder(next)
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.KeyboardArrowUp, null, tint = c.text, modifier = Modifier.size(18.dp))
                    }
                    Box(
                        Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(c.glass)
                            .graphicsLayer { alpha = if (idx < visibleBottomTabs.lastIndex) 1f else 0.35f }
                            .pressClick(enabled = idx < visibleBottomTabs.lastIndex, label = "下移 $currentLabel") {
                                if (idx < visibleBottomTabs.lastIndex) {
                                    val next = visibleBottomTabs.toMutableList()
                                    val moved = next.removeAt(idx)
                                    next.add(idx + 1, moved)
                                    ia.settings.setBottomTabOrder(next)
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.KeyboardArrowDown, null, tint = c.text, modifier = Modifier.size(18.dp))
                    }
                    Box(
                        Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(c.glass)
                            .pressClick(label = "重命名 $currentLabel") {
                                renamingBottomTabKey = tabKey
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Edit, null, tint = c.accent, modifier = Modifier.size(16.dp))
                    }
                }
            }
            RowDivider()
            Row(
                Modifier
                    .fillMaxWidth()
                    .graphicsLayer { alpha = if (bottomTabCustomized) 1f else 0.45f }
                    .rowClick(enabled = bottomTabCustomized) {
                        ia.settings.resetBottomTabs()
                        message = "已恢复默认底栏排序与命名"
                    }
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Rounded.RestartAlt, null, tint = c.accent, modifier = Modifier.size(20.dp))
                Text("恢复默认", color = c.accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        Group("成人内容（默认隐藏）", footer = "开启后成人视频插件与黄果来源才会显示；所有成人视频结果一律过滤未成年人及非自愿题材。") {
            SwitchRow("显示成人片源", ProfileIcons.film, "成人视频插件 / 黄果 · 仅限年满 18 周岁", adult) {
                if (it) confirmAdult = true else { ia.settings.adultUnlocked = false; message = "已隐藏成人片源" }
            }
            RowDivider()
            SwitchRow("黄果", ProfileIcons.film, "控制黄果视频站与 AI 站是否出现在首页", ia.settings.adultHuangguo, enabled = adult) {
                ia.settings.adultHuangguo = it
            }
        }
        Group("隐私", footer = "开启后，应用每次重新启动或从后台返回都要验证系统锁屏身份，才会显示 18+ 视频插件和黄果来源。") {
            SwitchRow("隐藏片源锁（指纹 / 面容）", Icons.Outlined.Lock, "每次启动后需验证才显示 18+ 片源", sourceLockOn) { enabled ->
                if (enabled) {
                    deviceAuth("开启隐藏片源锁", "请验证系统身份以开启 18+ 片源锁") {
                        ia.settings.setSourceLock(true)
                        message = "已开启隐藏片源锁"
                    }
                } else if (ia.settings.needsAuthToTurnOffSourceLock) {
                    deviceAuth("关闭隐藏片源锁", "请验证身份以关闭隐藏片源锁") {
                        ia.settings.setSourceLock(false)
                        message = "已关闭隐藏片源锁"
                    }
                } else {
                    ia.settings.setSourceLock(false)
                    message = "已关闭隐藏片源锁"
                }
            }
            if (sourceLockOn && !sourceUnlocked) {
                RowDivider()
                LinkRow("验证以显示 18+ 片源", Icons.Outlined.Lock, sub = "18+ 片源已锁定，验证身份后显示") {
                    deviceAuth("解锁隐藏片源", "请验证系统身份以显示 18+ 片源") {
                        ia.settings.unlockSources()
                        message = "已解锁 18+ 片源"
                    }
                }
            }
        }
        Group("播放体验") {
            if (showFollowVideoOrientation) {
                SwitchRow(
                    "跟随视频横竖屏",
                    ProfileIcons.play,
                    "根据视频画幅自动切换横屏或竖屏；播放器按钮仍可手动切换",
                    followVideoOrientation,
                ) {
                    followVideoOrientation = it
                    PlayerPrefs.setFollowVideoOrientation(ctx, it)
                }
                RowDivider()
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("默认播放倍速", color = c.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
                    Text(
                        String.format(Locale.US, if (defaultSpeed % 1f == 0f) "%.1f×" else "%.2f×", defaultSpeed),
                        color = c.accent,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Spacer(Modifier.height(8.dp))
                PreferencePillRow(
                    labels = DefaultPlaybackSpeeds.labels,
                    selectedIndex = speedOptions.indexOfFirst { abs(it - defaultSpeed) < 0.01f },
                    onSelect = { idx ->
                        val v = speedOptions[idx]
                        defaultSpeed = v
                        PlayerPrefs.setSpeed(ctx, v)
                    },
                )
            }
            RowDivider()
            SwitchRow("自动连播下一集", ProfileIcons.play, "当前剧集播完后自动切至下一集", autoNext) {
                autoNext = it
                PlayerPrefs.setAutoNext(ctx, it)
            }
            RowDivider()
            SwitchRow("播完连刷推荐", ProfileIcons.film, "追完最后一集后自动衔接推荐短剧", autoContinueNextDrama) {
                autoContinueNextDrama = it
                PlayerPrefs.setAutoContinueNextDrama(ctx, it)
            }
            RowDivider()
            SwitchRow("画中画模式", ProfileIcons.play, "离开应用时将正在播放的视频缩为悬浮小窗", pictureInPicture) {
                pictureInPicture = it
                PlayerPrefs.setPictureInPicture(ctx, it)
            }
            RowDivider()
            SwitchRow("后台播放（熄屏听剧）", ProfileIcons.play, "切到后台或锁屏时保持音频继续播放", backgroundPlay) {
                backgroundPlay = it
                PlayerPrefs.setBackgroundPlay(ctx, it)
            }
        }
        Group("播放控制") {
            SwitchRow("双击快进/快退", ProfileIcons.play, "开启后双击画面两侧可快退/快进 10 秒，并显示播放器前进/后退按钮", doubleTapSeek) {
                doubleTapSeek = it
                PlayerPrefs.setDoubleTapSeek(ctx, it)
            }
            RowDivider()
            SwitchRow("去广告", ProfileIcons.adblock, "去掉 HLS 片源里插播的广告片段（adjump、异域名短片段、重复片段）", adStrip) {
                adStrip = it
                app.iduanju.core.hls.HLSAdFilter.enabled = it
                ia.settings.adStripEnabled = it
            }
        }
        Group("缓存与预加载") {
            SwitchRow("预加载下一集", ProfileIcons.download, "播放时提前缓存下一集，可减少切集等待", prefetch) {
                prefetch = it
                ia.settings.prefetchEnabled = it
            }
            RowDivider()
            Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("长视频预缓冲", color = c.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
                    Text(PrefetchSettings.label(longPrefetchMB), color = c.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
                Text(
                    "播放长视频时向前预取到本机，弱网下拖动或连续观看更流畅；短剧仍按下一集设置预加载",
                    color = c.secondary, fontSize = 12.sp, lineHeight = 16.sp,
                    modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
                )
                PreferencePillRow(
                    labels = PrefetchSettings.OPTIONS.map(PrefetchSettings::label),
                    selectedIndex = PrefetchSettings.OPTIONS.indexOf(longPrefetchMB).coerceAtLeast(0),
                    onSelect = { index ->
                        longPrefetchMB = PrefetchSettings.OPTIONS[index]
                        ia.settings.longVideoPrefetchMB = longPrefetchMB
                    },
                )
            }
            RowDivider()
            LinkRow(
                "清空预缓冲缓存", ProfileIcons.trash,
                trailing = if (prefetchCacheBytes < 0L) "…" else formatPrefetchBytes(prefetchCacheBytes),
                sub = "上限 2 GB · 长视频预缓冲专用，与播放缓存分开",
            ) {
                prefetchScope.launch {
                    val result = withContext(Dispatchers.IO) { LongVideoCache.clear() }
                    prefetchCacheBytes = withContext(Dispatchers.IO) { LongVideoCache.totalBytes() }
                    message = when (result) {
                        ClearResult.InUse -> "缓存使用中，请退出播放后重试"
                        ClearResult.Incomplete -> "长视频预缓冲缓存未完全清空，请重试"
                        ClearResult.Cleared -> "已清空长视频预缓冲缓存"
                    }
                }
            }
            RowDivider()
            Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("播放缓存上限", color = c.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
                    Text("${cacheMB} MB", color = c.secondary, fontSize = 14.sp)
                }
                GlassSlider(cacheMB.toFloat(), { cacheMB = (it / 100f).roundToInt() * 100 }, valueRange = 100f..2000f, steps = 18,
                    onValueChangeFinished = { ia.settings.playbackCacheMB = cacheMB }, label = "播放缓存上限", valueText = { "${it.roundToInt()} MB" })
            }
        }
        Group("全局弹幕偏好") {
            SwitchRow("默认开启弹幕", ProfileIcons.send, "进入播放器时默认展示弹幕流", danmakuOn) {
                danmakuOn = it
                PlayerPrefs.setDanmaku(ctx, it)
            }
            RowDivider()
            Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("弹幕显示区域", color = c.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
                    Text(DanmakuPrefs.areaLabel, color = c.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(8.dp))
                PreferencePillRow(
                    labels = DanmakuPrefs.AREA_STEPS,
                    selectedIndex = DanmakuPrefs.areaLevel,
                    onSelect = { DanmakuPrefs.areaLevel = it },
                )
            }
            RowDivider()
            Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("弹幕滚动速度", color = c.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
                    Text("${DanmakuPrefs.speedLabel} · ${DanmakuPrefs.speedDurationLabel}", color = c.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(8.dp))
                PreferencePillRow(
                    labels = DanmakuPrefs.SPEED_LABELS,
                    selectedIndex = DanmakuPrefs.speedLevel,
                    onSelect = { DanmakuPrefs.speedLevel = it },
                )
            }
            RowDivider()
            Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("弹幕不透明度", color = c.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
                    Text("${(DanmakuPrefs.opacity * 100f).roundToInt()}%", color = c.secondary, fontSize = 14.sp)
                }
                GlassSlider(
                    value = DanmakuPrefs.opacity,
                    onValueChange = { DanmakuPrefs.opacity = it },
                    valueRange = 0.20f..1.0f,
                    steps = 15,
                    label = "弹幕不透明度",
                    valueText = { "${(it * 100f).roundToInt()}%" },
                )
            }
            RowDivider()
            Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("弹幕字号缩放", color = c.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
                    Text("${DanmakuPrefs.fontPercent}% · ${DanmakuPrefs.fontSp.roundToInt()} sp", color = c.secondary, fontSize = 14.sp)
                }
                GlassSlider(
                    value = DanmakuPrefs.fontScale,
                    onValueChange = { DanmakuPrefs.fontScale = it },
                    valueRange = DanmakuPrefs.MIN_FONT_SCALE..DanmakuPrefs.MAX_FONT_SCALE,
                    steps = 37,
                    label = "弹幕字号缩放",
                    valueText = { "${(it * 100f).roundToInt()}% · ${(DanmakuPrefs.BASE_FONT_SP * it).roundToInt()} sp" },
                )
                Spacer(Modifier.height(6.dp))
                PreferencePillRow(
                    labels = DanmakuPrefs.FONT_PRESETS.map { it.first },
                    selectedIndex = DanmakuPrefs.FONT_PRESETS.indexOfFirst { kotlin.math.abs(DanmakuPrefs.fontScale - it.second) < 0.05f },
                    onSelect = { idx -> DanmakuPrefs.fontScale = DanmakuPrefs.FONT_PRESETS[idx].second },
                )
            }
            RowDivider()
            SwitchRow("防挡字幕", ProfileIcons.sources, "自动避开画面底部字幕显示区", DanmakuPrefs.avoidSubtitle) {
                DanmakuPrefs.avoidSubtitle = it
            }
        }
        Note(message)
    }
    if (confirmAdult) GlassConfirm(
        onDismissRequest = { confirmAdult = false },
        title = "显示成人片源？",
        message = "仅限年满 18 周岁的用户。开启后你自行安装的成人片源才会显示；可随时在这里关闭。",
        confirmText = "我已年满 18 周岁",
        onConfirm = { ia.settings.adultUnlocked = true; confirmAdult = false; message = "已显示成人片源" },
    )
    renamingBottomTabKey?.let { tabKey ->
        val defaultLabel = BottomTabPrefs.DEFAULT_LABELS[tabKey] ?: tabKey
        var draft by remember(tabKey) { mutableStateOf(ia.settings.bottomTabLabels[tabKey] ?: defaultLabel) }
        GlassDialog({ renamingBottomTabKey = null }, title = "修改底栏名称") {
            Text("修改底栏名称", color = c.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text("默认：$defaultLabel · 建议 2–4 字，最多 ${BottomTabPrefs.MAX_LABEL_LENGTH} 字（留空恢复默认）", color = c.secondary, fontSize = 12.5.sp)
            Spacer(Modifier.height(10.dp))
            GlassTextField(
                value = draft,
                onValueChange = { draft = it.take(BottomTabPrefs.MAX_LABEL_LENGTH) },
                placeholder = "输入短标签名称…",
            )
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                GlassButton("恢复默认", Modifier.weight(1f), ButtonTone.Glass) {
                    ia.settings.setBottomTabLabel(tabKey, null)
                    renamingBottomTabKey = null
                }
                GlassButton("保存", Modifier.weight(1f), ButtonTone.Tinted) {
                    ia.settings.setBottomTabLabel(tabKey, draft)
                    renamingBottomTabKey = null
                }
            }
        }
    }
}

private fun formatPrefetchBytes(bytes: Long): String = when {
    bytes < 0L -> "…"
    bytes < 1_024L -> "$bytes B"
    bytes < 1_048_576L -> "${bytes / 1_024L} KB"
    bytes < 1_073_741_824L -> String.format(Locale.US, "%.1f MB", bytes / 1_048_576.0)
    else -> String.format(Locale.US, "%.2f GB", bytes / 1_073_741_824.0)
}

@Composable
private fun PreferencePillRow(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    val c = IdjThemeColors
    val rows = remember(labels) {
        if (labels.size <= 6) listOf(labels.indices.toList())
        else {
            val split = (labels.size + 1) / 2
            listOf((0 until split).toList(), (split until labels.size).toList())
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rows.forEach { rowIndices ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                rowIndices.forEach { idx ->
                    val label = labels[idx]
                    val on = idx == selectedIndex
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (on) c.accentSoft else c.glass)
                            .border(
                                width = if (on) 1.dp else 0.6.dp,
                                color = if (on) c.accent.copy(alpha = 0.65f) else c.hairline,
                                shape = RoundedCornerShape(10.dp),
                            )
                            .clickable { if (!on) onSelect(idx) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            label,
                            color = if (on) c.accent else c.secondary,
                            fontSize = 12.sp,
                            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}
