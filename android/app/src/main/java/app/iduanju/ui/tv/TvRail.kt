package app.iduanju.ui.tv

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.iduanju.ui.theme.IdjThemeColors
import app.iduanju.ui.tv.components.TvIcon
import app.iduanju.ui.tv.components.TvIconView
import app.iduanju.ui.tv.focus.LocalTvCatchAll
import app.iduanju.ui.tv.focus.LocalTvFocusScope
import app.iduanju.ui.tv.focus.LocalTvRegistry
import app.iduanju.ui.tv.focus.RAIL_CATCH_ALL
import app.iduanju.ui.tv.focus.TvFocusEngine
import app.iduanju.ui.tv.focus.TvFocusRegistry
import app.iduanju.ui.tv.focus.tvFocus
import app.iduanju.ui.tv.theme.TvDimens

private val RAIL_ZONE = "rail"
private const val RAIL_FOCUS_WAIT_MS = 1_000L

private data class RailTab(val route: String, val label: String, val icon: TvIcon)

/**
 * 顶部居中导航胶囊：方向键左右切换，向下进入页面，向上回到胶囊。
 */
@Composable
fun TvRail(currentTab: String, onSelect: (String) -> Unit) {
    val registry = LocalTvRegistry.current
    val pageScope = registry.pageScope ?: return
    val latestOnSelect by rememberUpdatedState(onSelect)
    // 当前 Tab 即导航胶囊的记忆位置：页面挂好各自分区记忆后再写入。
    SideEffect { registry.zoneMemory[RAIL_ZONE] = railKey(currentTab) }
    RailPendingFocus(registry, currentTab)
    CompositionLocalProvider(LocalTvFocusScope provides pageScope, LocalTvCatchAll provides RAIL_CATCH_ALL) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            RailBody(currentTab, latestOnSelect)
        }
    }
}

/** 切回首页后焦点停在导航胶囊目标 Tab：等节点附加后聚焦一次。 */
@Composable
private fun RailPendingFocus(registry: TvFocusRegistry, route: String) {
    LaunchedEffect(route, registry.pendingRailFocus) {
        val pending = registry.pendingRailFocus ?: return@LaunchedEffect
        if (pending != railKey(route)) return@LaunchedEffect
        val zones = registry.memory.page(route).zones
        val node = withTimeoutOrNull(RAIL_FOCUS_WAIT_MS) {
            snapshotFlow {
                registry.nodesVersion
                val scope = registry.pageScope
                registry.find(pending)?.takeIf { it.isAttached && it.scope === scope && registry.zoneMemory === zones }
            }.filterNotNull().first()
        }
        if (node == null || !registry.requestFocus(pending)) return@LaunchedEffect
        // 节点切换作用域时可能保持 Compose 焦点，此时不会再收到焦点变化回调。
        if (registry.currentKey != pending) registry.noteFocused(pending)
        registry.pendingRailFocus = null
    }
}

@Composable
private fun RailBody(currentTab: String, onSelect: (String) -> Unit) {
    val settings = app.iduanju.IdjApp.instance.settings
    val bottomOrder = settings.bottomTabOrder
    val bottomLabels = settings.bottomTabLabels
    val railTabs = remember(bottomOrder, bottomLabels) {
        val ordered = app.iduanju.data.BottomTabPrefs.orderedTvTabKeys(bottomOrder)
        buildList {
            add(RailTab(TvRoutes.SEARCH, "搜索", TvIcon.Search))
            ordered.forEach { key ->
                when (key) {
                    app.iduanju.data.BottomTabPrefs.KEY_HOME -> add(
                        RailTab(TvRoutes.HOME, app.iduanju.data.BottomTabPrefs.displayLabel(bottomLabels, key, "首页"), TvIcon.Home),
                    )
                    app.iduanju.data.BottomTabPrefs.KEY_DISCOVER -> add(
                        RailTab(TvRoutes.DISCOVER, app.iduanju.data.BottomTabPrefs.displayLabel(bottomLabels, key, "找剧"), TvIcon.Grid),
                    )
                    app.iduanju.data.BottomTabPrefs.KEY_HISTORY -> add(
                        RailTab(TvRoutes.HISTORY, app.iduanju.data.BottomTabPrefs.displayLabel(bottomLabels, key, "观看历史"), TvIcon.History),
                    )
                    app.iduanju.data.BottomTabPrefs.KEY_FAVORITES -> add(
                        RailTab(TvRoutes.FAVORITES, app.iduanju.data.BottomTabPrefs.displayLabel(bottomLabels, key, "收藏"), TvIcon.HeartOutline),
                    )
                    app.iduanju.data.BottomTabPrefs.KEY_PROFILE -> add(
                        RailTab(TvRoutes.MINE, app.iduanju.data.BottomTabPrefs.displayLabel(bottomLabels, key, "设置"), TvIcon.Person),
                    )
                }
            }
        }
    }
    val shape = RoundedCornerShape(26.dp)
    Row(
        Modifier
            .wrapContentWidth()
            .background(Color(0xE0111218), shape)
            .border(1.dp, Color.White.copy(alpha = 0.14f), shape)
            .padding(horizontal = 6.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        railTabs.forEach { tab ->
            RailItem(tab, isCurrent = tab.route == currentTab, onSelect = onSelect)
        }
    }
}

@Composable
private fun RailItem(tab: RailTab, isCurrent: Boolean, onSelect: (String) -> Unit) {
    val key = railKey(tab.route)
    val c = IdjThemeColors
    val registry = LocalTvRegistry.current
    val itemShape = RoundedCornerShape(16.dp)
    val focus = tvFocus(
        key = key,
        onClick = {
            if (isCurrent) {
                TvFocusEngine.focusContent(registry)
            } else {
                registry.requestFocus(key)
                onSelect(tab.route)
            }
        },
        shape = itemShape,
        zone = RAIL_ZONE, showFocusRing = false, scaleOnFocus = false,
    )
    LaunchedEffect(focus.focused) {
        if (focus.focused && !isCurrent) onSelect(tab.route)
    }
    val background by animateColorAsState(railBackground(focus.focused, isCurrent), tween(120), label = "railBackground")
    val borderColor by animateColorAsState(
        when {
            focus.focused -> c.accent
            isCurrent -> c.accent.copy(alpha = 0.38f)
            else -> Color.Transparent
        },
        tween(120),
        label = "railBorder",
    )
    val tint = when {
        focus.focused -> c.onAccent
        isCurrent -> c.accent
        else -> c.text.copy(alpha = 0.64f)
    }
    Row(
        focus.modifier
            .height(46.dp)
            .background(background, itemShape)
            .border(1.dp, borderColor, itemShape)
            .padding(horizontal = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        TvIconView(tab.icon, tint = tint, size = 19.dp)
        Spacer(Modifier.width(8.dp))
        Text(
            tab.label,
            color = tint,
            fontSize = 14.sp,
            fontWeight = if (isCurrent || focus.focused) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun railBackground(isFocused: Boolean, isCurrent: Boolean): Color = when {
    isFocused -> IdjThemeColors.accent
    isCurrent -> Color.White.copy(alpha = 0.11f)
    else -> Color.Transparent
}

@Composable
private fun railTint(bright: Boolean, isCurrent: Boolean, transitioning: Boolean): Color = when {
    bright -> Color.Black
    transitioning -> Color.White
    isCurrent -> IdjThemeColors.accent
    else -> IdjThemeColors.text.copy(alpha = 0.62f)
}

/** TV 顶部导航项焦点 key：rail:<route 去 tv- 前缀>。 */
fun railKey(route: String): String = "rail:" + route.removePrefix("tv-")

/** 按键提示（原型 .key-hint），只展示不聚焦，仅在一级页显示。 */
@Composable
fun TvKeyHint() {
    val c = IdjThemeColors
    Column(
        Modifier.padding(start = TvDimens.railLeft, bottom = TvDimens.spaceSm),
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        listOf("方向 移动", "OK 确认", "返回 上级").forEach {
            Text(it, color = c.text.copy(alpha = 0.56f), fontSize = 10.sp, lineHeight = 13.sp, maxLines = 1, softWrap = false)
        }
    }
}
