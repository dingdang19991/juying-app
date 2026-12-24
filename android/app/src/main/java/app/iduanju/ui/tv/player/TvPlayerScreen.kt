package app.iduanju.ui.tv.player

import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.iduanju.IdjApp
import app.iduanju.ui.player.DanmakuOverlay
import app.iduanju.ui.player.PlayerPrefs
import app.iduanju.ui.player.PlayerSession
import app.iduanju.ui.player.shouldShowEpisodeSwitchLoading
import app.iduanju.ui.tv.TvRoutes
import app.iduanju.ui.tv.components.LocalTvOverlayHost
import app.iduanju.ui.tv.components.TvOverlayHost
import app.iduanju.ui.tv.components.TvButton
import app.iduanju.ui.tv.components.TvButtonTone
import app.iduanju.ui.tv.theme.TvDimens
import app.iduanju.ui.tv.focus.LocalTvRegistry
import app.iduanju.ui.tv.focus.LocalTvToast
import app.iduanju.ui.tv.focus.TvPage
import app.iduanju.ui.tv.focus.TvPageBack
import app.iduanju.ui.tv.focus.TvPageKeys
import app.iduanju.ui.tv.focus.TvToast
import kotlinx.coroutines.delay

private const val RETRY_KEY = "player:retry"
private const val TOGGLE_KEY = "player:toggle"

/**
 * 电视端播放页：复用 PlayerSession（加载、线路、续播与进度记录），只重写控件层。
 * 按键分流见 [TvPlayerKeys]；返回键先收起控件，再按一次退出。
 */
@Composable
fun TvPlayerScreen(seriesId: String, startEp: Int, lineId: String? = null) {
    val ctx = LocalContext.current
    val registry = LocalTvRegistry.current
    val scope = rememberCoroutineScope()
    val session = remember(seriesId, startEp, lineId) {
        PlayerSession(ctx.applicationContext, seriesId, startEp, null, scope, startLineId = lineId, tvPlayback = true)
    }
    val keys = remember(session) { TvPlayerKeys(session, registry) }
    val host = LocalTvOverlayHost.current
    val toast = LocalTvToast.current
    val panels = remember(host, session) { TvPlayerPanels(host, session) }
    DisposableEffect(panels) { onDispose { panels.close() } }
    val prefsContext = ctx.applicationContext
    var danmaku by remember(prefsContext) { mutableStateOf(PlayerPrefs.getDanmaku(prefsContext)) }
    val toggleDanmaku: () -> Unit = {
        danmaku = !danmaku
        PlayerPrefs.setDanmaku(prefsContext, danmaku)
    }
    val handlers = playerHandlers(
        session = session,
        toast = toast,
        panels = panels,
        onDanmaku = toggleDanmaku,
        onDanmakuSettings = {
            panels.danmaku(
                isEnabled = { danmaku },
                onToggleEnabled = toggleDanmaku,
                onToast = toast::show,
            )
        },
    )
    PlayerLifecycle(session)
    PlayerChromeTiming(keys, session, host)
    ResumeNotice(session, startEp, toast)
    // Let the overlay own navigation; otherwise a stale seek focus can consume Left/Right.
    TvPageKeys { !host.isShowing && keys.handleKey(it) }
    TvPageBack { keys.handleBack() }
    TvPlayerStage(seriesId, startEp, session, keys, danmaku, panels.isDanmakuPanelOpen, handlers)
}

@Composable
private fun TvPlayerStage(
    seriesId: String,
    startEp: Int,
    session: PlayerSession,
    keys: TvPlayerKeys,
    danmaku: Boolean,
    danmakuPreview: Boolean,
    handlers: TvPlayerHandlers,
) {
    val registry = LocalTvRegistry.current
    val error = session.error
    val host = LocalTvOverlayHost.current
    val waitingDuringSwitch = session.episodeSwitching && session.handoff == null && (session.buffering || !session.firstFrame)
    var showSwitchLoading by remember(session) { mutableStateOf(false) }
    LaunchedEffect(waitingDuringSwitch) {
        showSwitchLoading = false
        if (waitingDuringSwitch) {
            delay(280)
            showSwitchLoading = waitingDuringSwitch
        }
    }
    TvPage(routeKey = "${TvRoutes.PLAYER}/$seriesId/$startEp", modifier = Modifier.fillMaxSize(), initialFocus = { TOGGLE_KEY }) {
        LaunchedEffect(error != null) {
            if (!host.isShowing && (error != null || keys.isChromeVisible)) {
                keys.showChrome()
                registry.requestFocus(if (error != null) RETRY_KEY else TOGGLE_KEY)
            }
        }
        Box(
            Modifier.fillMaxSize().background(Color.Black).pointerInput(keys, host) {
                detectTapGestures {
                    if (!host.isShowing && session.error == null) {
                        if (keys.isChromeVisible) keys.hideChrome() else keys.showChrome()
                    }
                }
            },
        ) {
            TvPlayerSurface(session)
            session.handoff?.let { bitmap ->
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit,
                )
            }
            if (error != null) {
                TvPlaybackError(session, error, Modifier.align(Alignment.Center))
            } else {
                if (danmaku || danmakuPreview) TvPlayerDanmaku(session, previewActive = danmakuPreview)
                // A dedicated stage target keeps the root remote dispatcher connected without hidden buttons.
                val stageFocus = remember { FocusRequester() }
                if (!keys.isChromeVisible) {
                    Box(Modifier.size(1.dp).focusRequester(stageFocus).focusTarget())
                }
                if (keys.isChromeVisible) {
                    TvPlayerChrome(session, handlers, danmakuEnabled = danmaku, hasOverlay = host.isShowing)
                }
                // Restart focus recovery when the seek target enters or leaves the chrome, not on each clock tick.
                val canSeek = !session.live && session.clock.dur > 0L
                LaunchedEffect(keys.isChromeVisible, host.isShowing, canSeek) {
                    if (host.isShowing) return@LaunchedEffect
                    if (keys.isChromeVisible) {
                        val preferred = keys.takeChromeFocus()
                        val current = registry.currentKey
                        if (preferred != null || current == null || (!canSeek && current == SEEK_KEY)) {
                            val target = preferred ?: keys.lastChromeFocus
                            if ((!canSeek && target == SEEK_KEY) || !registry.requestFocus(target)) {
                                registry.requestFocus(TOGGLE_KEY)
                            }
                        }
                    } else {
                        stageFocus.requestFocus()
                    }
                }
                val showTransitionLoading = shouldShowEpisodeSwitchLoading(
                    waiting = session.buffering || !session.firstFrame,
                    episodeSwitching = session.episodeSwitching,
                    handoffAvailable = session.handoff != null,
                    graceElapsed = showSwitchLoading,
                )
                val status = when {
                    session.episodeSwitching && !showTransitionLoading -> ""
                    session.episodeSwitching -> if (!session.firstFrame) (if (session.live) "正在连接…" else "正在加载视频…") else "正在缓冲…"
                    session.status.isNotEmpty() -> session.status
                    session.buffering || !session.firstFrame -> if (session.live) "正在连接…" else "正在缓冲…"
                    else -> ""
                }
                if (status.isNotEmpty()) {
                    Text(status, color = Color.White, fontSize = TvDimens.textBody, modifier = Modifier.align(Alignment.Center))
                }
            }
        }
    }
}

@Composable
private fun TvPlaybackError(session: PlayerSession, message: String, modifier: Modifier) {
    Column(
        modifier.padding(horizontal = TvDimens.safeX),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(TvDimens.spaceMd),
    ) {
        Text("播放失败", color = Color.White, fontSize = TvDimens.textTitle)
        Text(message, color = Color.White, fontSize = TvDimens.textBody)
        Row(horizontalArrangement = Arrangement.spacedBy(TvDimens.spaceMd)) {
            TvButton(key = RETRY_KEY, text = "重试", tone = TvButtonTone.Primary, onClick = session::retry)
            if (session.canSwitchSource) {
                TvButton(key = "player:switch-source", text = "换线路", onClick = session::switchSource)
            }
        }
    }
}

/** 从记录位置续播时提示「已从 mm:ss 继续播放第 N 集」（原型 handleMetadata）。 */
@Composable
private fun ResumeNotice(session: PlayerSession, startEp: Int, toast: TvToast) {
    val progress = remember(session.seriesId) { IdjApp.instance.library.progress(session.seriesId) }
    val shouldResume = remember(progress) { app.iduanju.ui.tv.shouldResumeAt(progress, startEp) }
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(session.firstFrame, session.live) {
        if (session.live || !shouldResume || shown || !session.firstFrame || progress == null) return@LaunchedEffect
        shown = true
        toast.show("已从 ${app.iduanju.ui.tv.formatSeconds(progress.seconds)} 继续播放第 ${startEp} 集")
    }
}

@Composable
private fun PlayerLifecycle(session: PlayerSession) {
    val owner = LocalLifecycleOwner.current
    DisposableEffect(session, owner) {
        session.inForeground = { owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> { session.player.playWhenReady = false; session.player.pause() }
                Lifecycle.Event.ON_RESUME -> session.syncPlayingState()
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        session.start()
        onDispose {
            owner.lifecycle.removeObserver(observer)
            session.release()
        }
    }
}

/** 控件 5 秒无操作后自动隐藏；暂停中或有弹层打开时不隐藏。 */
@Composable
private fun PlayerChromeTiming(keys: TvPlayerKeys, session: PlayerSession, host: TvOverlayHost) {
    LaunchedEffect(keys.isChromeVisible, keys.actionTick, session.playing, session.error, host.isShowing) {
        if (!keys.isChromeVisible || !session.playing || session.error != null || host.isShowing) return@LaunchedEffect
        delay(CHROME_HIDE_MS)
        keys.hideChrome()
    }
}

@Composable
private fun playerHandlers(
    session: PlayerSession,
    toast: TvToast,
    panels: TvPlayerPanels,
    onDanmaku: () -> Unit,
    onDanmakuSettings: () -> Unit,
): TvPlayerHandlers {
    val lib = IdjApp.instance.library
    return TvPlayerHandlers(
        onEpisodes = panels::episodes,
        onSpeed = panels::speed,
        onQuality = panels::quality,
        onDanmaku = onDanmaku,
        onDanmakuSettings = onDanmakuSettings,
        onFavorite = {
            val detail = session.detail
            val added = !lib.isFavorite(session.seriesId)
            lib.toggleFavorite(session.seriesId, detail?.title.orEmpty(), detail?.cover.orEmpty())
            toast.show(if (added) "已收藏《${detail?.title.orEmpty()}》" else "已移出收藏")
        },
    )
}

/** Same sources, filtering, settings and Media3 clock as the phone player. */
@Composable
private fun TvPlayerDanmaku(session: PlayerSession, previewActive: Boolean = false) {
    val episode = session.episode
    if (session.channelList) return
    var everCapable by androidx.compose.runtime.remember(session.seriesId) { androidx.compose.runtime.mutableStateOf(false) }
    if (session.danmakuCapable) everCapable = true
    if (!previewActive && (!(session.danmakuCapable || everCapable) || episode == null || episode.vid.isBlank())) return
    val externalUrl = session.danmakuUrl
    androidx.compose.runtime.key(session.seriesId) {
        DanmakuOverlay(
            player = session.player,
            seriesId = session.seriesId,
            vid = episode?.vid.orEmpty(),
            laneTop = 44.dp,
            bottomLimit = 110.dp,
            previewActive = previewActive,
            externalUrl = externalUrl,
            externalLan = session.stream?.lan ?: true,
            playing = session.playing,
            transitionSeq = session.transitionSeq,
            lastTransitionSeamless = session.lastTransitionSeamless,
            previousEpisodeDurationSec = session.previousEpisodeDurationSec,
        ) { android.util.Log.i("IDJ", "TV danmaku: $it") }
    }
}

/** 视频表面：media3 PlayerView 铺满，不使用自带控件。 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun TvPlayerSurface(session: PlayerSession) {
    // Keep a real video surface attached to the pre-rolled sidecar. A player can be READY while
    // still lacking a decoded frame if it has no surface, which is the source of the TV handoff
    // hitch. The sidecar layer remains transparent until it becomes the active player.
    Box(Modifier.fillMaxSize()) {
        session.videoSurfacePlayers.forEach { surfacePlayer ->
            key(surfacePlayer) {
                val visible = session.isVideoSurfaceVisible(surfacePlayer)
                val presentCandidate = surfacePlayer === session.player && session.promotionAwaitingSurface
                AndroidView(
                    factory = { ctx ->
                        (android.view.LayoutInflater.from(ctx).inflate(app.iduanju.R.layout.player_texture_view, null) as PlayerView).apply {
                            useController = false
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                            setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                            setKeepContentOnPlayerReset(true)
                            setEnableComposeSurfaceSyncWorkaround(true)
                            isFocusable = false
                            isFocusableInTouchMode = false
                            descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
                            layoutParams = android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
                            app.iduanju.ui.player.TransitionTrace.log(
                                "tv_surface_view_factory",
                                surfacePlayer,
                                "visible=" + visible + " presentCandidate=" + presentCandidate,
                            )
                            alpha = if (visible || presentCandidate) 1f else 0f
                            session.onPlaybackSurfaceCreated(surfacePlayer, this)
                            player = surfacePlayer
                            // Warm hidden sidecars as soon as their TextureView is attached.
                            post {
                                app.iduanju.ui.player.TransitionTrace.log(
                                    "tv_surface_view_post_attach",
                                    surfacePlayer,
                                    "visible=" + visible + " presentCandidate=" + presentCandidate,
                                )
                                session.onPlaybackSurfaceAttached(surfacePlayer, visible = visible)
                                if (visible || presentCandidate) postOnAnimation { session.onPlaybackSurfaceFramePresented(surfacePlayer) }
                            }
                        }
                    },
                    update = { view ->
                        session.videoAspect
                        if (view.player !== surfacePlayer) view.player = surfacePlayer
                        view.alpha = if (visible || presentCandidate) 1f else 0f
                        if (presentCandidate) {
                            app.iduanju.ui.player.TransitionTrace.log("tv_surface_view_update_promotion", surfacePlayer, "visible=" + visible)
                        }
                        // Re-run hidden slots through the view queue. Promotion is already on
                        // the main thread, so skip that extra hop and commit on the next VSync.
                        if (presentCandidate) {
                            app.iduanju.ui.player.TransitionTrace.log("tv_surface_view_post_promotion", surfacePlayer, "visible=" + visible)
                            session.onPlaybackSurfaceAttached(surfacePlayer, visible = visible)
                            view.postOnAnimation { session.onPlaybackSurfaceFramePresented(surfacePlayer) }
                        } else {
                            view.post {
                                session.onPlaybackSurfaceAttached(surfacePlayer, visible = visible)
                                if (visible) view.postOnAnimation { session.onPlaybackSurfaceFramePresented(surfacePlayer) }
                            }
                        }
                        if (visible) {
                            session.captureCurrentFrame = { (view.videoSurfaceView as? android.view.TextureView)?.let { runCatching { it.bitmap }.getOrNull() } }
                        }
                    },
                    onRelease = {
                        app.iduanju.ui.player.TransitionTrace.log("tv_surface_view_release", surfacePlayer)
                        it.player = null
                        session.onPlaybackSurfaceReleased(surfacePlayer)
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}
