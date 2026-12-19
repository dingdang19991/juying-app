package app.iduanju.ui.tv.focus

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.iduanju.ui.tv.theme.TvDimens

/** 是否在一级 Tab 根页面（顶部导航胶囊可见）；决定页面边距。 */
val LocalTvAtTabRoot = staticCompositionLocalOf { true }

/** 页面间跳转的统一入口（原型 Actions）：传入完整路由字符串。 */
val LocalTvNavigate = staticCompositionLocalOf<(String) -> Unit> { {} }

private val TabStartPadding = 48.dp
private val PageStartPadding = 48.dp
private const val SCROLL_KEY = "scroll"
private val TopNavigationPadding = 72.dp

/**
 * 可纵向滚动的页面骨架：一级页顶部为导航胶囊留出空间；滚动位置按页面记忆。
 */
@Composable
fun TvPageShell(
    modifier: Modifier = Modifier,
    fullBleedTop: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val atTabRoot = LocalTvAtTabRoot.current
    val memory = LocalTvPageMemory.current
    val scroll: ScrollState = TvMemory.stateOf(memory, SCROLL_KEY) { ScrollState(0) }
    val start = if (atTabRoot) TabStartPadding else PageStartPadding
    val top = if (fullBleedTop) 0.dp else TvDimens.safeY + if (atTabRoot) TopNavigationPadding else 0.dp
    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(
                start = if (fullBleedTop) 0.dp else start,
                end = if (fullBleedTop) 0.dp else TvDimens.safeX,
                top = top,
                bottom = TvDimens.pageBottom,
            ),
        content = content,
    )
}
