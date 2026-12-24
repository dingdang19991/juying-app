package app.iduanju.ui.category

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.iduanju.core.hongguo.HGSeries
import app.iduanju.ui.components.DSNavBar
import app.iduanju.ui.components.ErrorState
import app.iduanju.ui.components.GlassIconButton
import app.iduanju.ui.components.GlassSpinner
import app.iduanju.ui.components.GlassTextButton
import app.iduanju.ui.components.LocalLayoutMetrics
import app.iduanju.ui.components.LocalReduceMotion
import app.iduanju.ui.components.Motion
import app.iduanju.ui.components.PosterSkeleton
import app.iduanju.ui.components.continuitySharedElement
import app.iduanju.ui.components.dsPinned
import app.iduanju.ui.home.BoardSpec
import app.iduanju.ui.home.BoardPageCursor
import app.iduanju.ui.home.BoardViewportState
import app.iduanju.ui.home.DISCOVER_BOARD_ITEM_LIMIT
import app.iduanju.ui.home.collectUniqueBoardPages
import app.iduanju.ui.theme.IdjThemeColors
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.distinctUntilChanged

/** Survives opening a drama from the board: list, paging cursor and scroll position stay when coming back. */
class BoardState : ViewModel() {
    val items = mutableStateListOf<HGSeries>()
    val page = mutableIntStateOf(1)
    val nextOffset = mutableIntStateOf(0)
    val sessionId = mutableStateOf<String?>(null)
    val hasMore = mutableStateOf(true)
    val loading = mutableStateOf(false)
    val err = mutableStateOf<String?>(null)
    val grid = LazyGridState()
}

/**
 * Full board behind a home section's 「全部」 (numbered grid, paged) with Mode a scroll-driven
 * large-title collapse into the top bar (transform-only, zero relayout) and Predictive Back.
 */
@Composable
fun BoardScreen(board: BoardSpec, onBack: () -> Unit, onOpenDetail: (String) -> Unit) {
    val c = IdjThemeColors
    val reduceMotion = LocalReduceMotion.current
    val density = LocalDensity.current
    val vm: BoardState = viewModel(key = board.id)
    val items = vm.items
    var page by vm.page
    var nextOffset by vm.nextOffset
    var sessionId by vm.sessionId
    var hasMore by vm.hasMore
    var loading by vm.loading
    var err by vm.err

    fun load() {
        if (loading) return
        loading = true; err = null
        vm.viewModelScope.launch {
            try {
                val batch = withContext(Dispatchers.IO) {
                    collectUniqueBoardPages(
                        existingItems = items.toList(),
                        cursor = BoardPageCursor(page, nextOffset, sessionId),
                        requiredNewItems = DISCOVER_BOARD_ITEM_LIMIT,
                        maxTotalItems = DISCOVER_BOARD_ITEM_LIMIT,
                    ) { cursor, seen ->
                        board.fetch(cursor.page, cursor.offset, cursor.sessionId, seen)
                    }
                }
                items.addAll(batch.items)
                page = batch.cursor.page
                nextOffset = batch.cursor.offset
                sessionId = batch.cursor.sessionId
                hasMore = batch.hasMore
            } catch (e: Exception) { err = (e as? app.iduanju.core.plugin.PluginException)?.friendly ?: (e.message ?: "加载失败") }
            loading = false
        }
    }
    LaunchedEffect(board.id) { if (items.isEmpty()) load() }
    val grid = vm.grid
    LaunchedEffect(grid) {
        snapshotFlow {
            BoardViewportState(
                lastVisibleIndex = grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0,
                totalItems = grid.layoutInfo.totalItemsCount,
                hasMore = hasMore,
                loading = loading,
                failed = err != null,
            )
        }.distinctUntilChanged().collect { viewport ->
            if (viewport.shouldLoadMore(3)) load()
        }
    }

    val predictiveBackProgress = remember { Animatable(0f) }
    PredictiveBackHandler { progressFlow ->
        try {
            progressFlow.collect { event ->
                predictiveBackProgress.snapTo(event.progress.coerceIn(0f, 1f))
            }
            // Keep final gesture progress through pop exit so the board does not snap back before leaving.
            onBack()
        } catch (_: kotlinx.coroutines.CancellationException) {
            predictiveBackProgress.animateTo(0f, tween(Motion.SHORT, easing = Motion.ContinuityEase))
        }
    }

    val collapseRangePx = with(density) { 64.dp.toPx() }.coerceAtLeast(1f)
    val collapseProgressState = remember(collapseRangePx) {
        derivedStateOf {
            if (grid.firstVisibleItemIndex > 0) 1f
            else (grid.firstVisibleItemScrollOffset / collapseRangePx).coerceIn(0f, 1f)
        }
    }
    val pinned by remember { derivedStateOf { grid.firstVisibleItemIndex > 0 || grid.firstVisibleItemScrollOffset > 8 } }

    val cols = LocalLayoutMetrics.current.posterCols
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val full: LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }
    val haze = remember { HazeState() }

    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                val backP = predictiveBackProgress.value
                if (!reduceMotion && backP > 0.001f) {
                    val s = 1f - 0.14f * backP
                    scaleX = s
                    scaleY = s
                    translationX = size.width * 0.06f * backP
                    shape = RoundedCornerShape(24.dp * backP)
                    clip = true
                }
            }
            .background(c.bg),
    ) {
        LazyVerticalGrid(
            GridCells.Fixed(cols),
            Modifier
                .fillMaxSize()
                .then(if (app.iduanju.ui.components.GlassRenderSafety.canUseHazeBlur) Modifier.hazeSource(haze) else Modifier),
            state = grid,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = statusTop + 56.dp, bottom = bottom + 24.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            item(key = "board-large-title", span = full, contentType = "header") {
                Text(
                    text = board.title,
                    color = c.text,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(top = 4.dp, bottom = 14.dp)
                        .semantics { heading() }
                        .graphicsLayer {
                            if (!reduceMotion) {
                                val t = collapseProgressState.value
                                val s = 1f - 0.16f * t
                                transformOrigin = TransformOrigin(0f, 0.5f)
                                scaleX = s
                                scaleY = s
                                translationY = -12f * t
                                alpha = (1f - (t / 0.65f)).coerceIn(0f, 1f)
                            } else {
                                alpha = if (pinned) 0f else 1f
                            }
                        },
                )
            }
            itemsIndexed(items, key = { _, s -> s.seriesId }, contentType = { _, _ -> "poster" }) { i, s ->
                Box(Modifier.animateItem().continuitySharedElement("poster-${s.seriesId}")) {
                    NumberedPosterCell(s, if (board.isRank) i + 1 else null, onOpenDetail)
                }
            }
            if (items.isEmpty()) {
                if (err != null) item("error", full, "state") { ErrorState("加载失败", note = err) { load() } }
                else items(cols * 4, key = { "skeleton$it" }, contentType = { "skeleton" }) { PosterSkeleton(Modifier.padding(bottom = 16.dp)) }
            } else item("footer", full, "footer") {
                Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
                    when {
                        loading -> GlassSpinner(size = 24.dp)
                        err != null -> GlassTextButton("$err · 点击重试", color = c.secondary, fontSize = 13.sp) { load() }
                        !hasMore -> Text("没有更多了", color = c.tertiary, fontSize = 12.sp)
                    }
                }
            }
        }

        val navTitleAlphaState = if (reduceMotion) null else {
            remember(collapseProgressState) {
                derivedStateOf { ((collapseProgressState.value - 0.45f) / 0.45f).coerceIn(0f, 1f) }
            }
        }
        val navTitleAlpha = if (reduceMotion && pinned) 1f else 0f
        Box(Modifier.fillMaxWidth().dsPinned(pinned, haze)) {
            DSNavBar(
                title = board.title,
                modifier = Modifier.statusBarsPadding().padding(bottom = 6.dp),
                titleAlpha = navTitleAlpha,
                titleAlphaState = navTitleAlphaState,
                leading = {
                    GlassIconButton(
                        Icons.AutoMirrored.Rounded.ArrowBackIos,
                        "返回",
                        backdrop = null,
                        size = 36.dp,
                        iconSize = 18.dp,
                        onClick = onBack,
                    )
                },
            )
        }
    }
}
