@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.iduanju.ui.player

import android.content.Context
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import app.iduanju.BuildConfig
import app.iduanju.IdjApp
import app.iduanju.core.hongguo.HGEpisode
import app.iduanju.core.hongguo.HGPlayLine
import app.iduanju.core.hongguo.HGSeriesDetail
import app.iduanju.core.hongguo.HGStream
import app.iduanju.core.playback.PrefetchSettings
import app.iduanju.data.WatchProgress
import app.iduanju.ui.UiEvidence
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** A resolved video queue whose owner manages chapter loading and the player lifetime. */
class VideoQueueSession(val player: ExoPlayer, val detail: HGSeriesDetail, val index: Int,
    val loading: Boolean, val failure: String?, val select: (Int) -> Unit)

private const val FULL_EPISODE_PREFETCH_LEAD_MS = 90_000L
private const val FULL_EPISODE_PREFETCH_MIN_BUFFER_AHEAD_MS = 12_000L
private const val NEXT_MEDIA_ITEM_PRELOAD_US = 15_000_000L
private const val NEXT_SIDECAR_WARM_TIMEOUT_MS = 8_000L
private const val NEXT_SIDECAR_BUFFER_GRACE_MS = 500L
private const val LONG_EPISODE_MS = 15 * 60_000L
private const val NEXT_PREFETCH_RETRY_COUNT = 4

private fun Playable.canContinueWith(next: Playable): Boolean {
    fun Playable.isProgressiveVideo() = !live && !hls &&
        (kind == MediaKind.Progressive || (kind == null && uri.endsWith(".mp4", ignoreCase = true)))
    if (!isProgressiveVideo() || !next.isProgressiveVideo()) return false
    if (quality.isNullOrBlank() || quality != next.quality) return false
    // Disk cache filenames encode an unspecified codec as "q".
    return codec.ifBlank { "q" }.equals(next.codec.ifBlank { "q" }, ignoreCase = true)
}

internal fun shouldDeferEpisodeWarmup(durationMs: Long, positionMs: Long, longVideo: Boolean): Boolean =
    (longVideo && durationMs <= 0L) ||
        (durationMs > LONG_EPISODE_MS && durationMs - positionMs > FULL_EPISODE_PREFETCH_LEAD_MS)

internal fun canPrefetchWholeEpisode(longVideo: Boolean, currentDurationMs: Long, nextDurationSec: Int): Boolean =
    !longVideo && currentDurationMs in 1..LONG_EPISODE_MS && nextDurationSec in 1..180

internal fun canWarmFirstFrame(positionMs: Long, durationMs: Long, scrubbing: Boolean): Boolean =
    !scrubbing && positionMs >= 6_000L && durationMs - positionMs > PREVIEW_MIN_REMAINING_MS

internal fun needsMoreStartupBuffer(
    bufferedAheadMs: Long,
    playbackSpeed: Float,
    bitrate: Int,
    bandwidth: Long,
): Boolean {
    if (bitrate <= 0 || bandwidth <= 0 || bandwidth >= bitrate * playbackSpeed * 1.25f) return false
    return bufferedAheadMs < (1_500f * playbackSpeed).coerceIn(1_000f, 3_000f)
}

internal fun canStartCompleteEpisodePrefetch(
    durationMs: Long,
    positionMs: Long,
    isBuffering: Boolean,
    bufferedAheadMs: Long,
): Boolean {
    val remainingMs = durationMs - positionMs
    return durationMs > 0L && remainingMs in 0L..FULL_EPISODE_PREFETCH_LEAD_MS &&
        !isBuffering && bufferedAheadMs >= FULL_EPISODE_PREFETCH_MIN_BUFFER_AHEAD_MS
}

internal fun shouldShowEpisodeSwitchLoading(
    waiting: Boolean,
    episodeSwitching: Boolean,
    handoffAvailable: Boolean,
    graceElapsed: Boolean,
): Boolean = waiting && (!episodeSwitching || (!handoffAvailable && graceElapsed))

/** High-frequency playback state. Read it in lambdas / draw blocks only, never in a screen's composition. */
@Stable
class PlaybackClock {
    // Consecutive episodes may share both the player and the same duration.
    internal var generation by mutableIntStateOf(0)
        private set
    var pos by mutableLongStateOf(0L)
        internal set
    var dur by mutableLongStateOf(0L)
        internal set
    var buffered by mutableLongStateOf(0L)
        internal set

    private var seekHoldTargetMs: Long = -1L
    private var seekHoldSoftUntilMs: Long = 0L
    private var seekHoldHardUntilMs: Long = 0L

    internal fun activeSeekTargetMs(nowMs: Long = android.os.SystemClock.elapsedRealtime()): Long? =
        if (seekHoldTargetMs >= 0L && nowMs < seekHoldHardUntilMs) seekHoldTargetMs else null

    internal fun beginSeekHold(
        targetMs: Long,
        nowMs: Long = android.os.SystemClock.elapsedRealtime(),
        softWindowMs: Long = 3_000L,
        hardWindowMs: Long = 10_000L,
    ) {
        val clamped = targetMs.coerceAtLeast(0L)
        seekHoldTargetMs = clamped
        seekHoldSoftUntilMs = nowMs + softWindowMs
        seekHoldHardUntilMs = nowMs + hardWindowMs
        pos = clamped
    }

    internal fun clearSeekHold() {
        seekHoldTargetMs = -1L
        seekHoldSoftUntilMs = 0L
        seekHoldHardUntilMs = 0L
    }

    /**
     * Applies a player clock sample without snapping the scrubber back to 0 during long-video seeks:
     * - keeps the seek target while buffering/seeking until the engine settles near the target (or hard timeout);
     * - preserves a previously known positive duration when ExoPlayer transiently reports `C.TIME_UNSET` (`<= 0`).
     */
    internal fun updateFromPlayer(
        rawPosMs: Long,
        rawDurMs: Long,
        rawBufferedMs: Long,
        live: Boolean,
        buffering: Boolean,
        nowMs: Long = android.os.SystemClock.elapsedRealtime(),
    ) {
        val safePos = rawPosMs.coerceAtLeast(0L)
        val shownPos = if (seekHoldTargetMs >= 0L) {
            val settled = !buffering && (kotlin.math.abs(safePos - seekHoldTargetMs) <= 1_500L || nowMs >= seekHoldSoftUntilMs)
            if (settled || nowMs >= seekHoldHardUntilMs) {
                clearSeekHold()
                safePos
            } else {
                seekHoldTargetMs
            }
        } else {
            safePos
        }
        pos = shownPos
        if (live) {
            dur = 0L
        } else if (rawDurMs > 0L) {
            dur = rawDurMs
        }
        buffered = rawBufferedMs.coerceAtLeast(0L)
    }

    internal fun reset() {
        generation++
        clearSeekHold()
        pos = 0L
        dur = 0L
        buffered = 0L
    }
}

/** One selectable audio / subtitle track. */
@Stable
class TrackChoice(val label: String, val detail: String, val selected: Boolean, internal val group: Tracks.Group, internal val index: Int)

/**
 * Everything the one player knows for short drama, long video and live playlists.
 * books. It owns loading (resolve → open → first frame), lines and qualities, the first-frame watchdog with automatic
 * switching, progress and the sleep timer; the composables only read it and call it. Main thread only.
 */
@Stable
@Suppress("SuspiciousIndentation")
class PlayerSession internal constructor(
    private val ctx: Context,
    val seriesId: String,
    private val startEp: Int,
    queue: VideoQueueSession?,
    private val scope: CoroutineScope,
    private val startLineId: String? = null,
    private val tvPlayback: Boolean = false,
) {
    private data class PreparedNextEpisode(
        val lineIndex: Int,
        val index: Int,
        val episode: HGEpisode,
        val mediaId: String,
        val playable: Playable,
        val streams: List<HGStream>,
        val stream: HGStream?,
        val danmakuUrl: String?,
    )

    private data class PendingAutoTransition(
        val mediaId: String,
        val index: Int,
        val episode: HGEpisode,
        val durationMs: Long,
    )

    private val lib = IdjApp.instance.library
    val fixture = BuildConfig.DEBUG && PlayerFixture.isFixture(seriesId)
    /** Chapters of a video book: the owner loads them and keeps the player. */
    val queued = queue != null
    private var queue: VideoQueueSession? = queue
    private var activePlayer by mutableStateOf(queue?.player ?: PlayerFactory.create(ctx).also {
        it.playWhenReady = true
        it.setPreloadConfiguration(ExoPlayer.PreloadConfiguration(NEXT_MEDIA_ITEM_PRELOAD_US))
    })
    val player: ExoPlayer get() = activePlayer
    val clock = PlaybackClock()
    val seekExtractor = SeekPreviewExtractor()
    internal val seekPreview = SeekPreviewState()

    // ── what is playing ─────────────────────────────────────────────────────────────────────────────────

    var detail by mutableStateOf<HGSeriesDetail?>(null)
        private set
    var epIndex by mutableIntStateOf(-1)
        private set
    private var lineIndex by mutableIntStateOf(0)
    val lines: List<HGPlayLine> get() = detail?.lines.orEmpty()
    val multiLine: Boolean get() = lines.size > 1
    val line: HGPlayLine? get() = lines.getOrNull(lineIndex)
    val currentLineIndex: Int get() = lineIndex
    internal val episodeSwitching: Boolean get() = switchingEpisode
    private var switchingEpisode by mutableStateOf(false)
    /** Episodes of the current line (the default line's when the title has one). */
    val episodes: List<HGEpisode> get() = line?.episodes?.takeIf { it.isNotEmpty() } ?: detail?.episodes.orEmpty()
    val episode: HGEpisode? get() = episodes.getOrNull(epIndex)

    internal fun cachedFirstFrame(index: Int): android.graphics.Bitmap? =
        episodes.getOrNull(index)?.let { EpisodeCache.peekFirstFrame(it.vid, cacheScope(lineIndex)) }

    private fun cacheScope(forLine: Int = lineIndex): String =
        if (multiLine) lines.getOrNull(forLine)?.id.orEmpty() else ""

    private fun cacheId(ep: HGEpisode, forLine: Int = lineIndex): String =
        EpisodeCache.cacheId(ep.vid, cacheScope(forLine))
    private val livePlugin: Boolean = app.iduanju.core.plugin.PluginVideo.pluginId(seriesId)?.let { pid ->
        val store = IdjApp.instance.plugins
        store.plugins.firstOrNull { it.id == pid }?.type == "live" ||
            store.manifest(pid)?.type == app.iduanju.core.plugin.PluginType.live
    } == true
    /** A live channel list: episodes are channels, navigation wraps around, nothing is resumed. */
    val channelList: Boolean get() = detail?.isLive == true || livePlugin
    /** Playing the live signal: no time line, speed or seeking. */
    val live: Boolean get() = channelList
    val hasPrev: Boolean get() = if (channelList) episodes.size > 1 else epIndex > 0
    val hasNext: Boolean get() = if (channelList) episodes.size > 1 else epIndex >= 0 && epIndex + 1 < episodes.size
    /** Official 红果 comments, or an external danmaku address delivered with the stream. */
    var danmakuUrl by mutableStateOf<String?>(null)
        private set
    val danmakuCapable: Boolean get() = seriesId.all { it.isDigit() } || danmakuUrl != null || PluginDanmaku.capable(seriesId)

    var streams by mutableStateOf<List<HGStream>>(emptyList())
        private set
    var stream by mutableStateOf<HGStream?>(null)
        private set
    var quality by mutableStateOf<String?>(null)
        private set
    private var playable: Playable? = null
    private var preparedNextEpisode: PreparedNextEpisode? = null
    private var pendingAutoTransition: PendingAutoTransition? = null
    private var nextPlayer by mutableStateOf<ExoPlayer?>(null)
    private var retiredPlayer by mutableStateOf<ExoPlayer?>(null)
    /** Stable video slots. Each ExoPlayer keeps its own PlayerView across a handoff. */
    private var surfaceSlotA by mutableStateOf<ExoPlayer?>(null)
    private var surfaceSlotB by mutableStateOf<ExoPlayer?>(null)
    private var waitingForPlaybackSurface: ExoPlayer? = null
    /** The sidecar has decoded at least one video frame into its warm surface. */
    private var nextPlayerRenderedFirstFrame = false
    private var nextPlayerSurfaceListener: Player.Listener? = null
    private var autoTransitionWaitJob: Job? = null
    /** The promoted sidecar is visible only after the corresponding Compose slot updates. */
    private var promotedSurfaceAwaitingAttach by mutableStateOf(false)
    private val playbackObservers = LinkedHashSet<Player.Listener>()
    private val attachedVideoSurfaces = LinkedHashSet<ExoPlayer>()
    private val videoSurfaceViews = java.util.IdentityHashMap<ExoPlayer, android.view.View>()
    private val pendingSurfaceRelease = LinkedHashSet<ExoPlayer>()
    private val releasedPlayers = LinkedHashSet<ExoPlayer>()
    /** True once the promoted layer is visible and a detached retired surface may be released immediately. */
    private var retiredReleaseEligible = false

    init {
        surfaceSlotA = activePlayer
    }

    private fun slotOf(candidate: ExoPlayer): Int = when {
        surfaceSlotA === candidate -> 0
        surfaceSlotB === candidate -> 1
        else -> -1
    }

    private fun installSidecarSurface(sidecar: ExoPlayer) {
        val activeSlot = slotOf(player).takeIf { it >= 0 } ?: 0
        val slot = if (activeSlot == 0) 1 else 0
        val displaced = if (slot == 0) surfaceSlotA else surfaceSlotB
        if (displaced != null && displaced !== player) {
            clearSurfaceSlot(displaced)
            if (displaced === retiredPlayer) {
                playbackObservers.forEach(displaced::removeListener)
                releasePlayerWhenSurfaceDetached(displaced)
            }
        }
        if (slot == 0) surfaceSlotA = sidecar else surfaceSlotB = sidecar
    }

    private fun clearSurfaceSlot(candidate: ExoPlayer) {
        if (surfaceSlotA === candidate) surfaceSlotA = null
        if (surfaceSlotB === candidate) surfaceSlotB = null
    }

    internal val hasPreparedNextEpisode: Boolean
        get() = preparedNextEpisode != null && nextPlayer?.playbackState == Player.STATE_READY && nextPlayerRenderedFirstFrame

    internal fun addPlaybackObserver(observer: Player.Listener) {
        if (!playbackObservers.add(observer)) return
        player.addListener(observer)
        nextPlayer?.addListener(observer)
    }

    internal fun removePlaybackObserver(observer: Player.Listener) {
        if (!playbackObservers.remove(observer)) return
        player.removeListener(observer)
        nextPlayer?.removeListener(observer)
        retiredPlayer?.removeListener(observer)
    }

    // ── state shown by the chrome ───────────────────────────────────────────────────────────────────────

    /** Text while something is prepared ("取流中…"); empty = media handed to the player. */
    var status by mutableStateOf("加载中…")
        private set
    var error by mutableStateOf<String?>(null)
        private set
    /** The error card offers another line / quality / source. */
    var canSwitchSource by mutableStateOf(false)
        private set
    /** Short centred hint ("+10s", "已锁定屏幕", automatic-switch notices); cleared by the screen. */
    var hint by mutableStateOf<String?>(null)
    var playing by mutableStateOf(false)
        private set
    var buffering by mutableStateOf(false)
        private set
    var firstFrame by mutableStateOf(false)
        private set
    var tags by mutableStateOf(TechTags())
        private set
    var videoAspect by mutableFloatStateOf(0f)
        private set
    private var videoAspectMediaId by mutableStateOf<String?>(null)
    val currentVideoAspect: Float
        get() = videoAspectForCurrentMedia(videoAspect, videoAspectMediaId, player.currentMediaItem?.mediaId)
    val nativeHdr: Boolean by derivedStateOf { tags.range != null && tags.range != "SDR" }
    /** First-frame picture carried over a swipe / auto-next until the new episode renders. */
    var handoff by mutableStateOf<android.graphics.Bitmap?>(null)
    /** Hides the previous episode's last frame while the next one loads. */
    var shade by mutableStateOf(false)
        private set
    var seekTick by mutableIntStateOf(0)
        private set
    var speed by mutableFloatStateOf(PlayerPrefs.getSpeed(ctx))
        private set
    var holding by mutableStateOf(false)
        private set
    var holdSpeed by mutableFloatStateOf(2f)
        private set
    var holdLocked by mutableStateOf(false)
        private set
    var muted by mutableStateOf(false)
        private set
    var autoNext by mutableStateOf(PlayerPrefs.getAutoNext(ctx))
        private set
    /** 0 = off, -1 = after the current episode, > 0 = minutes. */
    var sleepMode by mutableIntStateOf(0)
        private set
    var sleepEndMs by mutableLongStateOf(0L)
        private set
    var audioTracks by mutableStateOf<List<TrackChoice>>(emptyList())
        private set
    var textTracks by mutableStateOf<List<TrackChoice>>(emptyList())
        private set
    /** Set when the final episode ends (播完连刷推荐). */
    var ended by mutableStateOf(false)
        internal set
    /** Monotonic episode-transition sequence observed by [DanmakuOverlay] to preserve continuous stage time. */
    var transitionSeq by mutableIntStateOf(0)
        private set
    /** True when the most recent transition was a gapless auto-advance (ep N → ep N+1). */
    var lastTransitionSeamless by mutableStateOf(false)
        private set
    /** Duration (seconds) of the episode just completed before a seamless auto-advance. */
    var previousEpisodeDurationSec by mutableDoubleStateOf(0.0)
        private set

    /** The video-effect pipeline failed: the screen turns enhancement off and returns true to resume in place. */
    internal var onEffectFailure: () -> Boolean = { false }
    /** Installs the GPU effects this media needs, right before it is prepared. */
    internal var beforePrepare: () -> Unit = {}
    internal var canUsePreparedNextPlayer: () -> Boolean = { true }
    internal var captureCurrentFrame: () -> android.graphics.Bitmap? = { null }
    /** False while the video has no surface (screen off, app in the background): no first frame can be rendered then. */
    internal var hasSurface: () -> Boolean = { true }
    /** The host permits playback while visible, in PiP, or explicitly playing in the background. */
    internal var inForeground: () -> Boolean = { true }
    /** The last episode ended and nothing follows. */
    internal var onFinalEnded: () -> Unit = {}
    /** The centre transport stays hidden after an episode change until the user taps. */
    var centerSuppressed by mutableStateOf(false)

    private var loadJob: Job? = null
    private var watchJob: Job? = null
    private var stallJob: Job? = null
    private var prefetchJob: Job? = null
    private var completeEpisodePrefetchJob: Job? = null
    private var completeEpisodePrefetchTargetId: String? = null

    private fun cancelCompleteEpisodePrefetch() {
        completeEpisodePrefetchJob?.cancel()
        completeEpisodePrefetchJob = null
        completeEpisodePrefetchTargetId = null
    }

    internal val videoSurfacePlayers: List<ExoPlayer>
        get() = listOfNotNull(surfaceSlotA, surfaceSlotB).distinct()

    internal val promotionAwaitingSurface: Boolean
        get() = promotedSurfaceAwaitingAttach

    internal fun isVideoSurfaceVisible(candidate: ExoPlayer): Boolean = when {
        candidate === player -> !promotedSurfaceAwaitingAttach
        candidate === retiredPlayer -> promotedSurfaceAwaitingAttach
        else -> false
    }

    internal fun isActiveVideoSurface(candidate: ExoPlayer): Boolean = candidate === player && firstFrame

    internal fun isRetiredVideoSurface(candidate: ExoPlayer): Boolean = candidate === retiredPlayer

    internal fun onPlaybackSurfaceAttached(attachedPlayer: ExoPlayer, visible: Boolean = true) {
        if (attachedPlayer in releasedPlayers) return
        attachedVideoSurfaces.add(attachedPlayer)
        val promotionAttach = attachedPlayer === player && promotedSurfaceAwaitingAttach
        TransitionTrace.log(
            "surface_attached",
            attachedPlayer,
            "visible=" + visible + " promotion=" + promotionAttach +
                " waiting=" + (waitingForPlaybackSurface === attachedPlayer) +
                " active=" + (attachedPlayer === player) + " retired=" + (attachedPlayer === retiredPlayer),
        )
        // Hidden slot attachment is intentional. Start the sidecar against its own TextureView so the decoder emits
        // a real first frame before the episode boundary. It pauses on that frame while buffering continues.
        if (!visible && attachedPlayer === nextPlayer && !nextPlayerRenderedFirstFrame) {
            waitingForPlaybackSurface = attachedPlayer
            attachedPlayer.playWhenReady = true
            attachedPlayer.play()
            TransitionTrace.log("hidden_sidecar_play", attachedPlayer, "reason=warm_surface")
            return
        }
        if (!visible && !promotionAttach) return
        if (waitingForPlaybackSurface === attachedPlayer) {
            waitingForPlaybackSurface = null
            // The sidecar has already been decoding on its hidden surface. Restore audio only
            // after its slot becomes visible, then keep the old decoder paused behind it.
            val seamlessPromotion = promotionAttach && lastTransitionSeamless
            if (!seamlessPromotion) {
                retiredPlayer?.takeIf { it !== attachedPlayer }?.let {
                    TransitionTrace.log("retired_pause", it, "reason=surface_attached_manual")
                    it.pause()
                }
            }
            // The automatic-promotion sidecar already has the old player's audio attributes,
            // but intentionally has no audio-focus manager. Re-requesting focus here creates
            // a measurable stop/restart gap. Manual promotion still uses the normal manager.
            if (!promotionAttach || !lastTransitionSeamless) {
                attachedPlayer.setAudioAttributes(attachedPlayer.audioAttributes, true)
            }
            // Keep the promoted sidecar muted until its first visible frame is committed. This
            // prevents the old and new audio tracks from overlapping while the layers swap.
            attachedPlayer.volume = if (seamlessPromotion || muted) 0f else 1f
            if (!seamlessPromotion && inForeground()) attachedPlayer.play()
            TransitionTrace.log("promoted_sidecar_play", attachedPlayer, "seamless=" + seamlessPromotion)
        }
        // A hidden warm surface has already rendered this sidecar's first frame. The visible
        // PlayerView only changes z-order, so no second renderer callback is guaranteed. Release
        // the old decoder only after the new slot has entered the visible composition.
    }

    internal fun onPlaybackSurfaceCreated(attachedPlayer: ExoPlayer) {
        if (attachedPlayer in releasedPlayers) return
        attachedVideoSurfaces.add(attachedPlayer)
    }

    internal fun onPlaybackSurfaceCreated(attachedPlayer: ExoPlayer, surfaceView: android.view.View) {
        onPlaybackSurfaceCreated(attachedPlayer)
        videoSurfaceViews[attachedPlayer] = surfaceView
    }

    internal fun onPlaybackSurfaceFramePresented(attachedPlayer: ExoPlayer) {
        if (attachedPlayer !== player || !promotedSurfaceAwaitingAttach) return
        TransitionTrace.log(
            "frame_presented_begin",
            attachedPlayer,
            "retired=" + (retiredPlayer?.let { it.javaClass.simpleName + "@" + Integer.toHexString(System.identityHashCode(it)) } ?: "none"),
        )
        val startOnPresentation = waitingForPlaybackSurface === attachedPlayer && !lastTransitionSeamless
        waitingForPlaybackSurface = null
        // Either slot may be on top. Swap both layers before the next Compose pass.
        videoSurfaceViews[attachedPlayer]?.alpha = 1f
        retiredPlayer?.let { videoSurfaceViews[it]?.alpha = 0f }
        promotedSurfaceAwaitingAttach = false
        retiredReleaseEligible = true
        // The sidecar is already decoding against the hidden surface. Commit its audio only
        // after the new layer is made visible, then stop the old player. This keeps the old
        // frame and audio covering the whole surface handoff window.
        attachedPlayer.volume = if (muted) 0f else 1f
        // A manual promotion can present before attachment. Only the first callback may start it.
        if (startOnPresentation && inForeground()) {
            attachedPlayer.setAudioAttributes(attachedPlayer.audioAttributes, true)
            attachedPlayer.play()
        }
        playing = attachedPlayer.isPlaying
        retiredPlayer?.takeIf { it !== attachedPlayer }?.let {
            TransitionTrace.log("retired_pause", it, "reason=frame_presented")
            it.pause()
        }
        frameShown(releaseRetired = false)
        // Let Compose commit the alpha swap before removing the retired PlayerView.
        android.view.Choreographer.getInstance().postFrameCallback {
            if (attachedPlayer === player && !promotedSurfaceAwaitingAttach) {
                releaseRetiredPlayerAfterFirstFrame()
                // Only start warming the following episode after the promoted layer has
                // completed its handoff. Otherwise a third sidecar can consume the retired
                // player's slot while the old surface is still covering the transition.
                episode?.let(::prefetch)
            }
        }
        TransitionTrace.log("frame_presented_end", attachedPlayer, "oldVisible=" + (retiredPlayer != null))
    }

    internal fun onPlaybackSurfaceReleased(detachedPlayer: ExoPlayer) {
        attachedVideoSurfaces.remove(detachedPlayer)
        videoSurfaceViews.remove(detachedPlayer)
        if (pendingSurfaceRelease.remove(detachedPlayer) ||
            (detachedPlayer === retiredPlayer && retiredReleaseEligible)) {
            releasePlayer(detachedPlayer)
        }
    }

    private fun releasePlayerWhenSurfaceDetached(candidate: ExoPlayer) {
        if (candidate in attachedVideoSurfaces) {
            pendingSurfaceRelease.add(candidate)
        } else {
            releasePlayer(candidate)
        }
    }

    private fun releasePlayer(candidate: ExoPlayer) {
        TransitionTrace.log("player_release", candidate, "retired=" + (candidate === retiredPlayer) + " active=" + (candidate === player))
        if (releasedPlayers.add(candidate)) candidate.release()
        if (retiredPlayer === candidate) {
            retiredPlayer = null
            retiredReleaseEligible = false
        }
    }

    private fun releaseNextPlayer() {
        val next = nextPlayer
        nextPlayer = null
        if (waitingForPlaybackSurface === next) waitingForPlaybackSurface = null
        autoTransitionWaitJob?.cancel()
        autoTransitionWaitJob = null
        if (next != null) clearSurfaceSlot(next)
        nextPlayerSurfaceListener?.let { listener -> next?.removeListener(listener) }
        nextPlayerSurfaceListener = null
        nextPlayerRenderedFirstFrame = false
        if (next != null && next !== player) {
            next.removeListener(listener)
            playbackObservers.forEach(next::removeListener)
            releasePlayerWhenSurfaceDetached(next)
        }
    }

    private fun releaseRetiredPlayerAfterFirstFrame() {
        val retired = retiredPlayer ?: return
        TransitionTrace.log("retired_release_after_first_frame", retired, "active=" + Integer.toHexString(System.identityHashCode(player)))
        clearSurfaceSlot(retired)
        if (retired !== player) {
            playbackObservers.forEach(retired::removeListener)
            releasePlayerWhenSurfaceDetached(retired)
        }
    }

    private var streamsJob: Job? = null
    private var pollJob: Job? = null
    private var completedJob: Job? = null
    private var longVideoPrefetch: LongVideoPrefetchDriver? = null
    private var mediaReady = false
    private var loadedAt = 0L
    /** When this stream began to be opened: the first-frame limit counts from here. */
    private var openedAt = 0L
    /** The address was resolved earlier (next-episode warm-up, the last few minutes) and may have expired since. */
    private var reused = false
    /** Where this load started, so a switch before the first frame keeps the position. */
    private var startedAt = 0L
    private val watchedMs = longArrayOf(0L)

    // Automatic switching, per episode.
    private var autoSwitches = 0
    private val triedStreams = HashSet<String>()
    private val triedLines = HashSet<Int>()
    private var refreshed = false
    private var resniffed = false
    private var liveRetries = 0
    /** Uninterrupted playback since the last load or stall. */
    private var steadyMs = 0L
    /** Where a stream broke off; stopping there again means its announced length is wrong. */
    private var cutAt = -1L
    private var renderedCount = 0L
    private var stillMs = 0L
    private val pollWake = MutableStateFlow(0)
    private fun wakePoll() { pollWake.value = pollWake.value + 1 }

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(state: Int) {
            if (BuildConfig.DEBUG && state != Player.STATE_IDLE) {
                TransitionTrace.log(
                    "active_state",
                    player,
                    "state=" + state + " switching=" + switchingEpisode + " promotedWaiting=" + promotedSurfaceAwaitingAttach,
                )
            }
            buffering = state == Player.STATE_BUFFERING
            if (buffering) steadyMs = 0L
            if (state == Player.STATE_READY) {
                error = null
                stallJob?.cancel()
                if (mediaReady) {
                    clock.updateFromPlayer(
                        rawPosMs = player.currentPosition,
                        rawDurMs = player.duration,
                        rawBufferedMs = player.bufferedPosition,
                        live = live,
                        buffering = false,
                    )
                }
                // Radio channels and audio-only files never render a frame.
                if (player.currentTracks.groups.isNotEmpty() && !player.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO)) frameShown()
            }
            if (state == Player.STATE_BUFFERING && firstFrame && mediaReady) watchStall()
            if (state == Player.STATE_ENDED && mediaReady) {
                val prepared = preparedNextEpisode
                val nextIsCurrent = prepared != null && player.currentMediaItem?.mediaId == prepared.mediaId
                val nextIsQueued = prepared != null && !nextIsCurrent && player.currentMediaItemIndex + 1 < player.mediaItemCount
                if (!nextIsCurrent && (!nextIsQueued || sleepMode == -1)) onEnded()
            }
            else if (state == Player.STATE_READY || state == Player.STATE_BUFFERING) ended = false
            wakePoll()
        }
        override fun onPlayerError(e: PlaybackException) = onFailed(e)
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady) autoTransitionWaitJob?.cancel()
            // With a queued successor Media3 pauses at the boundary without entering STATE_ENDED.
            if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM &&
                !queued && sleepMode == -1 && player.hasNextMediaItem()) {
                finishEpisodeSleep()
            }
        }
        override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
            TransitionTrace.log("media_item_transition_callback", player, "reason=" + reason + " mediaId=" + mediaItem?.mediaId)
            handlePreparedNextTransition(mediaItem?.mediaId, reason)
        }
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            TransitionTrace.log("is_playing_changed", player, "isPlaying=" + isPlaying + " switching=" + switchingEpisode)
            playing = isPlaying
            wakePoll()
        }
        override fun onTracksChanged(tracks: Tracks) {
            tags = TechTags.from(player, quality)
            audioTracks = choices(tracks, C.TRACK_TYPE_AUDIO)
            textTracks = choices(tracks, C.TRACK_TYPE_TEXT)
        }
        // videoFormat / audioFormat are populated once the renderers start, after onTracksChanged
        override fun onRenderedFirstFrame() {
            // During a player handoff the decoder may deliver its first frame synchronously
            // while the promoted flag is still being committed. The retired surface must stay
            // alive until the explicit surface-present callback, including fixture sessions that
            // do not have a real PlayerView attached.
            if (!promotedSurfaceAwaitingAttach && retiredPlayer == null) frameShown()
        }
        override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
            val prepared = preparedNextEpisode
            if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION && prepared != null && prepared.index == epIndex + 1) {
                val previousEpisode = episode
                if (previousEpisode != null) {
                    pendingAutoTransition = PendingAutoTransition(
                        mediaId = prepared.mediaId,
                        index = epIndex,
                        episode = previousEpisode,
                        durationMs = clock.dur.takeIf { it > 0L } ?: old.positionMs.coerceAtLeast(0L),
                    )
                }
            }
            if (mediaReady) {
                clock.updateFromPlayer(
                    rawPosMs = player.currentPosition,
                    rawDurMs = player.duration,
                    rawBufferedMs = player.bufferedPosition,
                    live = live,
                    buffering = player.playbackState == Player.STATE_BUFFERING,
                )
            }
            if (reason == Player.DISCONTINUITY_REASON_SEEK || reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT) seekTick++
            wakePoll()
        }
        override fun onVideoSizeChanged(size: VideoSize) {
            tags = TechTags.from(player, quality)
            updateVideoAspect(size)
        }
    }

    private fun updateVideoAspect(size: VideoSize, mediaId: String? = player.currentMediaItem?.mediaId) {
        if (size.width > 0 && size.height > 0 && mediaId != null) {
            videoAspectMediaId = mediaId
            videoAspect = size.width * size.pixelWidthHeightRatio / size.height.toFloat()
        }
    }

    private fun carryVideoAspectToMedia(mediaId: String?) {
        if (mediaId == null) return
        // A playlist transition can keep the same renderer size without another onVideoSizeChanged callback.
        // Retain the last known aspect for the new item until a changed output size arrives.
        if (videoAspect > 0f) videoAspectMediaId = mediaId
        updateVideoAspect(player.videoSize, mediaId)
    }

    internal fun start() {
        current = this
        player.setPreloadConfiguration(ExoPlayer.PreloadConfiguration(NEXT_MEDIA_ITEM_PRELOAD_US))
        if (!queued) player.pauseAtEndOfMediaItems = !autoNext
        player.addListener(listener)
        if (!queued) loadDetail()
        pollJob = scope.launch { poll() }
        scope.launch(Dispatchers.IO) { EpisodeCache.index() }
        completedJob = scope.launch {
            EpisodeCache.completed.collect { cacheId ->
                val current = episode ?: return@collect
                if (cacheId == cacheId(current) && mediaReady) {
                    playable?.let { bindSeekPreview(current, it) }
                }
            }
        }
    }

    internal fun release() {
        recordProgress(force = true)
        longVideoPrefetch?.stop()
        longVideoPrefetch = null
        listOf(loadJob, watchJob, stallJob, prefetchJob, streamsJob, pollJob, completedJob).forEach { it?.cancel() }
        cancelCompleteEpisodePrefetch()
        releaseNextPlayer()
        waitingForPlaybackSurface = null
        retiredPlayer?.let {
            clearSurfaceSlot(it)
            playbackObservers.forEach(it::removeListener)
            releasePlayerWhenSurfaceDetached(it)
        }
        surfaceSlotA = null
        surfaceSlotB = null
        player.removeListener(listener)
        playbackObservers.forEach(player::removeListener)
        playbackObservers.clear()
        seekExtractor.release()
        // the next player may be loading already
        if (current === this) {
            current = null
            CencStore.focus(null)
            EpisodeCache.abandon(null)
        }
        if (!queued) releasePlayerWhenSurfaceDetached(player)
    }

    /** The queue owner published a new chapter / state. */
    internal fun onQueue(q: VideoQueueSession) {
        queue = q
        val changed = epIndex != q.index
        detail = q.detail
        epIndex = q.index
        if (changed) { firstFrame = false; clock.reset() }
        error = q.failure
        canSwitchSource = false
        status = if (q.loading) "正在打开章节…" else ""
        mediaReady = !q.loading && q.failure == null
    }

    // ── detail ──────────────────────────────────────────────────────────────────────────────────────────

    private fun loadDetail() {
        error = null; status = "加载中…"
        loadJob?.cancel()
        loadJob = scope.launch {
            if (fixture) {
                detail = PlayerFixture.detailProvider?.invoke(seriesId) ?: HGSeriesDetail(seriesId = seriesId, title = "本地彩条测试 · 非真实片源", totalEps = 48, source = "本地测试",
                    episodes = (1..48).map { HGEpisode(it, "fixture-$it", 60, "彩条第 $it 段") })
                if (tvPlayback) chooseStartLine(requireNotNull(detail))
                moveTo(fixtureStartIndex(startEp))
                return@launch
            }
            try {
                // 播完连刷推荐 may have warmed this drama's detail while the previous one was on its last episodes.
                val d = PlayerNextDrama.takeDetail(seriesId) ?: app.iduanju.data.Catalog.load(seriesId)
                if (d.episodes.isEmpty() && (!tvPlayback || d.lines.none { it.episodes.isNotEmpty() })) throw IllegalStateException("empty")
                detail = d
                chooseStartLine(d)
                val at = if (d.isLive) {
                    app.iduanju.data.Catalog.channel(seriesId, startEp).find(episodes)
                } else {
                    val byEp = episodes.indexOfFirst { it.ep == startEp }
                    if (byEp >= 0) byEp
                    else if (tvPlayback) {
                        val fallback = lines.indexOfFirst { line -> line.episodes.any { it.ep == startEp } }
                        if (fallback < 0) 0 else {
                            lineIndex = fallback
                            episodes.indexOfFirst { it.ep == startEp }
                        }
                    } else lib.progress(seriesId)?.episodeIndex?.takeIf { it in episodes.indices } ?: 0
                }
                moveTo(at.takeIf { it >= 0 } ?: 0)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                android.util.Log.w("IDJ", "Player detail load failed", e)
                status = ""; canSwitchSource = false
                error = (e as? app.iduanju.core.util.ProviderException)?.message?.takeIf { it.isNotBlank() } ?: "无法加载节目详情"
            }
        }
    }

    private fun chooseStartLine(d: HGSeriesDetail) {
        lineIndex = sequenceOf(startLineId, lib.preferredLine(seriesId)).filterNotNull()
            .map { id -> d.lines.indexOfFirst { it.id == id && it.episodes.isNotEmpty() } }
            .firstOrNull { it >= 0 }
            ?: (if (tvPlayback) d.lines.indexOfFirst { it.episodes.isNotEmpty() }.takeIf { it >= 0 } else null)
            ?: 0
    }

    // ── navigation ──────────────────────────────────────────────────────────────────────────────────────

    fun select(index: Int) {
        val q = queue
        if (q != null) { q.select(index); return }
        if (index == epIndex && error == null && mediaReady) return
        if (index !in episodes.indices) return
        val prepared = preparedNextEpisode
        val preparedMediaIndex = if (prepared == null) -1 else
            (0 until player.mediaItemCount).firstOrNull { player.getMediaItemAt(it).mediaId == prepared.mediaId } ?: -1
        if (prepared != null && prepared.lineIndex == lineIndex && prepared.index == index && nextPlayer != null) {
            recordProgress(force = true)
            if (switchToPreparedNext(Player.MEDIA_ITEM_TRANSITION_REASON_SEEK)) return
        }
        if (prepared != null && prepared.lineIndex == lineIndex && prepared.index == index && preparedMediaIndex > player.currentMediaItemIndex) {
            switchingEpisode = true
            handoff = cachedFirstFrame(index)
            centerSuppressed = true
            recordProgress(force = true)
            player.seekToNextMediaItem()
            player.play()
            return
        }
        val switching = epIndex >= 0 && index != epIndex
        switchingEpisode = switching
        if (switching) handoff = cachedFirstFrame(index)
        recordProgress(force = true)
        moveTo(index)
    }

    private fun mediaIdFor(line: Int, index: Int, ep: HGEpisode): String = "ep:$line:$index:${ep.vid}"

    /** Live lists wrap around. */
    fun neighbour(step: Int): Int? {
        val n = episodes.size
        if (n == 0 || epIndex < 0) return null
        val t = epIndex + step
        return if (channelList) ((t % n) + n) % n else t.takeIf { it in 0 until n }
    }

    fun next() { neighbour(1)?.let { select(it) } }
    fun prev() { neighbour(-1)?.let { select(it) } }

    private fun switchToPreparedNext(reason: Int, allowBufferGrace: Boolean = true): Boolean {
        if (!canUsePreparedNextPlayer()) return false
        val prepared = preparedNextEpisode ?: return false
        val sidecar = nextPlayer ?: return false
        if (sidecar.currentMediaItem?.mediaId != prepared.mediaId) return false
        if (sidecar.playbackState != Player.STATE_READY || !nextPlayerRenderedFirstFrame) return false
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && allowBufferGrace && sidecar.isLoading) {
            val bitrate = sidecar.videoFormat?.bitrate?.takeIf { it > 0 } ?: prepared.stream?.bitrate ?: 0
            val bandwidth = androidx.media3.exoplayer.upstream.DefaultBandwidthMeter.getSingletonInstance(ctx).bitrateEstimate
            if (needsMoreStartupBuffer(sidecar.bufferedPosition - sidecar.currentPosition, speed, bitrate, bandwidth)) return false
        }
        TransitionTrace.log(
            "switch_begin",
            sidecar,
            "reason=" + reason + " old=" + Integer.toHexString(System.identityHashCode(player)) +
                " oldPos=" + player.currentPosition + " oldDur=" + player.duration +
                " bufferedAhead=" + (sidecar.bufferedPosition - sidecar.currentPosition),
        )
        val previous = episode
        // The hidden sidecar already owns a decoded first frame. Avoid placing a scaled bitmap
        // over the promotion because that bitmap can look soft for one frame at the boundary.
        // Manual jumps still keep the captured frame while Compose attaches the new surface.
        handoff = if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && nextPlayerRenderedFirstFrame) {
            null
        } else {
            captureCurrentFrame() ?: cachedFirstFrame(prepared.index)
        }
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && previous != null) {
            pendingAutoTransition = PendingAutoTransition(
                mediaId = prepared.mediaId,
                index = epIndex,
                episode = previous,
                durationMs = clock.dur.takeIf { it > 0L } ?: (previous.duration * 1_000L),
            )
        }
        val old = player
        sidecar.pauseAtEndOfMediaItems = old.pauseAtEndOfMediaItems
        old.removeListener(listener)
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
            // Start the prepared decoder on its hidden surface before Compose swaps the visible
            // layer. It stays muted and without audio focus until the visible slot attaches.
            sidecar.setAudioAttributes(old.audioAttributes, false)
            sidecar.volume = 0f
            sidecar.setPlaybackSpeed(speed)
            sidecar.playWhenReady = true
            sidecar.play()
            TransitionTrace.log("sidecar_play_requested", sidecar, "reason=auto")
        } else {
            TransitionTrace.log("old_pause", old, "reason=manual")
            old.pause()
        }
        retiredPlayer?.takeIf { it !== old }?.let { stale ->
            clearSurfaceSlot(stale)
            playbackObservers.forEach(stale::removeListener)
            releasePlayerWhenSurfaceDetached(stale)
        }
        retiredPlayer = old
        retiredReleaseEligible = false
        nextPlayerSurfaceListener?.let { sidecar.removeListener(it) }
        nextPlayerSurfaceListener = null
        sidecar.removeListener(listener)
        sidecar.addListener(listener)
        nextPlayer = null
        activePlayer = sidecar
        // The prepared player has already rendered before its listener is attached; seed the size now.
        updateVideoAspect(sidecar.videoSize, prepared.mediaId)
        handlePreparedNextTransition(prepared.mediaId, reason)
        audioTracks = choices(sidecar.currentTracks, C.TRACK_TYPE_AUDIO)
        textTracks = choices(sidecar.currentTracks, C.TRACK_TYPE_TEXT)
        tags = TechTags.from(sidecar, quality)
        waitingForPlaybackSurface = sidecar
        promotedSurfaceAwaitingAttach = true
        // Compose may take several frames to recompose after activePlayer changes. The sidecar
        // has already rendered its first frame on this attached TextureView, so promote the
        // actual Android view immediately and use the next VSync as the retirement boundary.
        videoSurfaceViews[sidecar]?.let { surfaceView ->
            surfaceView.alpha = 1f
            if (surfaceView.isAttachedToWindow) {
                // The sidecar's first frame is already resident in this attached TextureView.
                // Commit the handoff in the same main-thread turn so a busy Compose frame cannot
                // keep the old audio/video layer alive for another 100 ms. The old view is kept
                // attached underneath until the next Choreographer callback releases it.
                TransitionTrace.log("surface_immediate_promotion", sidecar)
                onPlaybackSurfaceFramePresented(sidecar)
            } else {
                surfaceView.postOnAnimation { onPlaybackSurfaceFramePresented(sidecar) }
            }
        }
        TransitionTrace.log("switch_waiting_surface", sidecar, "old=" + Integer.toHexString(System.identityHashCode(old)))
        return true
    }

    private fun handlePreparedNextTransition(mediaId: String?, reason: Int) {
        val prepared = preparedNextEpisode ?: return
        if (mediaId != prepared.mediaId || reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) return
        if (prepared.lineIndex != lineIndex || prepared.index != epIndex + 1) return
        if (player.currentMediaItem?.mediaId != prepared.mediaId) return

        TransitionTrace.log("media_transition", player, "reason=" + reason + " mediaId=" + mediaId)

        val previousEpisode = episode ?: return
        val pendingProgress = pendingAutoTransition?.takeIf { it.mediaId == prepared.mediaId }
        val previousDurationMs = pendingProgress?.durationMs
            ?: clock.dur.takeIf { it > 0L }
            ?: (previousEpisode.duration * 1_000L)
        val seamlessAuto = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO
        if (seamlessAuto) {
            val completedIndex = pendingProgress?.index ?: epIndex
            val completedEpisode = pendingProgress?.episode ?: previousEpisode
            recordEpisodeProgress(completedIndex, completedEpisode, previousDurationMs, previousDurationMs, force = true)
        }

        val currentMediaIndex = player.currentMediaItemIndex
        val isPlaylistTransition = currentMediaIndex > 0
        if (isPlaylistTransition) {
            carryVideoAspectToMedia(prepared.mediaId)
            player.removeMediaItems(0, currentMediaIndex)
        }
        pendingAutoTransition = null
        preparedNextEpisode = null
        cancelCompleteEpisodePrefetch()
        loadJob?.cancel()
        watchJob?.cancel()
        stallJob?.cancel()
        streamsJob?.cancel()
        prefetchJob?.cancel()
        longVideoPrefetch?.stop()
        longVideoPrefetch = null

        epIndex = prepared.index
        watchedMs[0] = 0L
        resetAttempts()
        cutAt = -1L
        streams = prepared.streams
        stream = prepared.stream
        danmakuUrl = prepared.danmakuUrl
        playable = prepared.playable
        quality = prepared.playable.quality
        reused = true
        openedAt = System.currentTimeMillis()
        loadedAt = openedAt
        startedAt = 0L
        mediaReady = true
        // A continuous renderer may never signal another first frame. The alternate player
        // has already rendered on its own surface before automatic promotion.
        val keepVideo = seamlessAuto && player.playbackState == Player.STATE_READY &&
            (if (isPlaylistTransition) firstFrame else nextPlayerRenderedFirstFrame)
        firstFrame = keepVideo
        buffering = player.playbackState == Player.STATE_BUFFERING
        error = null
        status = ""
        shade = false
        switchingEpisode = !keepVideo
        handoff = if (seamlessAuto) null else handoff ?: cachedFirstFrame(epIndex)
        centerSuppressed = true
        previousEpisodeDurationSec = if (seamlessAuto && previousDurationMs > 0L) previousDurationMs / 1_000.0 else 0.0
        lastTransitionSeamless = seamlessAuto
        transitionSeq++
        ended = false
        holding = false
        holdLocked = false
        clock.reset()
        if (isPlaylistTransition) {
            clock.updateFromPlayer(
                rawPosMs = player.currentPosition,
                rawDurMs = player.duration,
                rawBufferedMs = player.bufferedPosition,
                live = live,
                buffering = buffering,
            )
            tags = TechTags.from(player, quality)
        }
        bindSeekPreview(prepared.episode, prepared.playable)
        CencStore.focus(prepared.playable.uri.takeIf { it.startsWith("$CENC_SCHEME://") }?.removePrefix("$CENC_SCHEME://"))
        player.setPlaybackSpeed(if (live) 1f else speed)
        if (!keepVideo) watchFirstFrame()
        startLongVideoPrefetch(prepared.playable)
        // Playlist advances have no surface promotion callback to queue the following episode.
        if (isPlaylistTransition) prefetch(prepared.episode, afterTransition = true)
        wakePoll()
    }

    /** 彩条夹具沿用「startEp 即下标」的旧约定；电视端夹具按集号定位。 */
    private fun fixtureStartIndex(startEp: Int): Int =
        if (seriesId.startsWith(PlayerFixture.TV_PREFIX)) episodes.indexOfFirst { it.ep == startEp }.coerceAtLeast(0) else startEp.coerceIn(0, 47)

    private fun moveTo(
        index: Int,
        positionMs: Long? = null,
        seamlessAuto: Boolean = false,
        prevDurSec: Double = 0.0,
    ) {
        if (!seamlessAuto) {
            autoTransitionWaitJob?.cancel()
            autoTransitionWaitJob = null
        }
        val changingEp = epIndex >= 0 && epIndex != index
        if (changingEp) {
            switchingEpisode = true
            if (handoff == null) handoff = episodes.getOrNull(index)?.let { EpisodeCache.peekFirstFrame(it.vid, cacheScope()) }
            centerSuppressed = true
            previousEpisodeDurationSec = if (seamlessAuto) prevDurSec else 0.0
            lastTransitionSeamless = seamlessAuto
            transitionSeq++
        }
        val switching = epIndex >= 0
        epIndex = index
        watchedMs[0] = 0L
        resetAttempts()
        cutAt = -1L
        streams = emptyList(); stream = null; danmakuUrl = null
        ended = false
        holding = false
        holdLocked = false
        load(positionMs = positionMs, switching = switching, seamlessAuto = seamlessAuto)
    }

    private fun resetAttempts() {
        autoSwitches = 0; triedStreams.clear(); triedLines.clear(); refreshed = false; resniffed = false; liveRetries = 0
    }

    // ── lines / qualities ───────────────────────────────────────────────────────────────────────────────

    /** From the TV picker: switch directly to the requested episode on the selected line. */
    internal fun selectTvEpisode(lineId: String, episodeNumber: Int) {
        val index = lines.indexOfFirst { it.id == lineId && it.episodes.isNotEmpty() }
        if (index < 0 || index == lineIndex) {
            episodes.indexOfFirst { it.ep == episodeNumber }.takeIf { it >= 0 }?.let(::select)
            return
        }
        val target = lines[index]
        val next = target.episodes.indexOfFirst { it.ep == episodeNumber }
        if (next < 0) return
        cancelCompleteEpisodePrefetch()
        val at = if (episode?.ep == episodeNumber) resumeAnchor() else null
        handoff = EpisodeCache.peekFirstFrame(target.episodes[next].vid, target.id)
        switchingEpisode = episode != null
        recordProgress(force = true)
        lib.setPreferredLine(seriesId, target.id)
        lineIndex = index
        hint = "线路：${target.name}"
        moveTo(next, at ?: 0L)
    }

    /** Keeps the episode index and the position; remembered for the series. */
    fun selectLine(index: Int) {
        if (index == lineIndex && error == null) return
        val target = lines.getOrNull(index)?.takeIf { it.episodes.isNotEmpty() } ?: return
        cancelCompleteEpisodePrefetch()
        lib.setPreferredLine(seriesId, target.id)
        val at = resumeAnchor()
        val before = epIndex
        val beforeNumber = episode?.ep
        switchLine(index)
        hint = "线路：${target.name}"
        autoSwitches = 0; triedLines.clear(); triedStreams.clear(); refreshed = false
        // A shorter line may not have this episode: its last one then starts from its own progress.
        load(positionMs = at.takeIf { if (tvPlayback) episode?.ep == beforeNumber else epIndex == before })
    }

    private fun switchLine(index: Int) {
        val number = episode?.ep
        lineIndex = index
        epIndex = episodeIndexOnLine(index, number).takeIf { it >= 0 }
            ?: epIndex.coerceIn(0, (episodes.size - 1).coerceAtLeast(0))
        streams = emptyList(); stream = null; danmakuUrl = null
        refreshed = false; resniffed = false
    }

    private fun episodeIndexOnLine(index: Int, number: Int?): Int {
        val eps = lines[index].episodes
        return if (tvPlayback) eps.indexOfFirst { it.ep == number } else epIndex.takeIf { it in eps.indices } ?: -1
    }

    fun selectStream(s: HGStream) {
        if (s.streamId == stream?.streamId && error == null) return
        if (!channelList) lib.setPreferredQuality(seriesId, s.quality)
        autoSwitches = 0; triedStreams.clear(); triedLines.clear(); refreshed = false
        hint = if (channelList) "线路：${liveLineName(s)}" else "画质：${s.quality ?: "自动"}"
        load(positionMs = resumeAnchor(), forced = s)
    }

    /** "线路 2" unless the list names its sources. */
    fun liveLineName(s: HGStream): String = s.quality?.takeIf { it.isNotBlank() } ?: "线路 ${streams.indexOfFirst { it.streamId == s.streamId } + 1}"

    /** 画质 list for an episode that started from the local cache. */
    fun ensureStreams() {
        if (queued || fixture || streams.isNotEmpty() || streamsJob?.isActive == true) return
        val ep = episode ?: return
        streamsJob = scope.launch {
            val r = try { EpisodeCache.resolve(ep, cacheScope = cacheScope()).await() } catch (e: CancellationException) { currentCoroutineContext().ensureActive(); return@launch } catch (e: Exception) { return@launch }
            if (episode?.vid == ep.vid && streams.isEmpty()) {
                streams = r.streams
                if (stream == null) stream = r.streams.firstOrNull { it.quality == quality }
            }
        }
    }

    // ── loading ─────────────────────────────────────────────────────────────────────────────────────────

    private fun resumeAnchor(): Long? = if (live) null else (if (mediaReady && firstFrame) clock.pos else startedAt).takeIf { it > 0L }

    private fun resumeFor(index: Int): Long {
        val r = lib.progress(seriesId) ?: return 0L
        val sameEpisode = if (tvPlayback) episodes.getOrNull(index)?.ep == r.episodeNumber else r.episodeIndex == index
        return if (sameEpisode && r.seconds > 3 && r.fraction < 0.95f) (r.seconds * 1000).toLong() else 0L
    }

    private fun load(
        positionMs: Long?,
        forced: HGStream? = null,
        forceResolve: Boolean = false,
        forceSniff: Boolean = false,
        switching: Boolean = false,
        seamlessAuto: Boolean = false,
    ) {
        if (switching || forced != null || forceResolve || forceSniff || !IdjApp.instance.settings.prefetchEnabled) {
            cancelCompleteEpisodePrefetch()
        }
        // A line change can reload the same episode index with a different successor.
        releaseNextPlayer()
        longVideoPrefetch?.stop()
        longVideoPrefetch = null
        loadJob?.cancel(); watchJob?.cancel(); stallJob?.cancel(); prefetchJob?.cancel(); streamsJob?.cancel()
        preparedNextEpisode = null
        pendingAutoTransition = null
        val ep = episode ?: return
        val episodeCacheScope = cacheScope()
        val episodeCacheId = cacheId(ep)
        if (completeEpisodePrefetchTargetId != null && completeEpisodePrefetchTargetId != episodeCacheId) {
            cancelCompleteEpisodePrefetch()
        }
        val hadRenderedFrame = firstFrame
        EpisodeCache.abandon(episodeCacheId)
        mediaReady = false
        steadyMs = 0L; stillMs = 0L
        error = null
        firstFrame = false
        shade = switching && !seamlessAuto && !hadRenderedFrame && handoff == null
        clock.reset()
        seekExtractor.setSource(null)
        // Pause instead of stop(): the decoder stays allocated and is reused for the next media.
        player.pause()
        val startAt = if (channelList) positionMs?.takeIf { !live } ?: 0L else positionMs ?: resumeFor(epIndex)
        startedAt = startAt
        loadJob = scope.launch {
            // Flipping through channels: only the one the user stops at is opened.
            if (live && switching) delay(220)
            try {
                if (fixture) { playFixture(); return@launch }
                val prefer = if (channelList) null else lib.preferredQuality(seriesId)
                val useVidCache = !channelList
                val quick = if (useVidCache && forced == null && !forceResolve && !forceSniff && !channelList)
                    EpisodeCache.peek(ep.vid, episodeCacheScope)?.takeIf { prefer == null || it.quality == prefer } else null
                if (quick != null) {
                    EpisodeCache.peekResolved(ep, episodeCacheScope)?.let { r ->
                        streams = r.streams; danmakuUrl = r.danmaku
                        stream = r.streams.firstOrNull { it.quality == quick.quality && it.codec == quick.codec }
                    }
                    reused = quick.hls || !quick.uri.startsWith("/")
                    openedAt = System.currentTimeMillis()
                    play(ep, quick, startAt)
                    return@launch
                }
                if (switching && !seamlessAuto && !hadRenderedFrame && handoff == null) shade = true
                status = if (live) "正在连接…" else "取流中…"
                // Episode 1 of a 播完连刷推荐 drama is usually already prepared; fall back to a fresh resolve on any failure.
                val prepared = if (useVidCache && !multiLine && forced == null && !forceResolve && !channelList) PlayerNextDrama.takePrepared(ep.vid)?.let { pre ->
                    try { pre.await() } catch (e: Exception) { currentCoroutineContext().ensureActive(); null }
                } else null
                reused = prepared != null || !forceResolve && EpisodeCache.peekResolved(ep, episodeCacheScope) != null
                val r = EpisodeCache.peekResolved(ep, episodeCacheScope)?.takeIf { !forceResolve }
                    ?: EpisodeCache.resolve(ep, forceResolve, episodeCacheScope).await()
                streams = r.streams
                danmakuUrl = r.danmaku
                val s = forced?.let { f -> r.streams.firstOrNull { it.streamId == f.streamId } ?: r.streams.firstOrNull { it.quality == f.quality } }
                    ?: withContext(Dispatchers.Default) { DecoderCaps.pick(r.streams, prefer) } ?: throw IllegalStateException(r.err ?: "无可用流")
                stream = s
                openedAt = System.currentTimeMillis()
                val p = prepared?.takeIf { it.quality == s.quality }
                    ?: if (useVidCache && forced == null && !forceResolve && !forceSniff) {
                        EpisodeCache.get(ep, prefer, episodeCacheScope).await()
                    } else {
                        EpisodeCache.open(ep.vid, s, channelList, forceSniff, onStatus = { status = it }, cacheScope = episodeCacheScope)
                    }
                if (useVidCache) EpisodeCache.remember(ep.vid, p, episodeCacheScope)
                play(ep, p, startAt)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                android.util.Log.w("IDJ", "Player media load failed", e)
                if (!refreshed && !channelList && (reused || app.iduanju.data.Catalog.isHongguo(seriesId))) {
                    refreshed = true
                    EpisodeCache.forget(ep, cacheScope())
                    status = "重新取流中…"
                    delay(350L)
                    load(positionMs = startAt.takeIf { it > 0L }, forced = null, forceResolve = true)
                    return@launch
                }
                status = ""
                val reason = (e as? app.iduanju.core.util.ProviderException)?.message?.takeIf { it.isNotBlank() }
                    ?: (e as? IllegalStateException)?.message?.takeIf { it.isNotBlank() && it.any { c -> c.code > 0x2e80 } }
                if (!failover("当前线路取流失败")) fail(reason ?: "无法打开这条播放线路")
            }
        }
    }

    private fun bindSeekPreview(ep: HGEpisode, p: Playable) {
        if (!p.uri.startsWith("$CENC_SCHEME://")) {
            seekExtractor.setSource(p.uri, p.headers, p.hls || channelList)
            return
        }
        // Completion can precede promotion. Bind the new line's local file or detach the old preview.
        val local = EpisodeCache.peek(ep.vid, cacheScope())?.takeIf { it.uri.startsWith("/") && !it.hls }
        val partial = if (local == null && !channelList && android.os.Build.VERSION.SDK_INT >= 23) {
            CencStore.get(p.uri.removePrefix("$CENC_SCHEME://"))
        } else null
        if (partial != null) seekExtractor.setPartialSource(partial) else seekExtractor.setSource(local?.uri)
    }

    private fun play(ep: HGEpisode, p: Playable, startAt: Long) {
        preparedNextEpisode = null
        pendingAutoTransition = null
        playable = p
        quality = p.quality
        status = ""
        loadedAt = System.currentTimeMillis()
        bindSeekPreview(ep, p)
        p.note?.let { android.util.Log.i("IDJ", "hls: $it") }
        CencStore.focus(p.uri.takeIf { it.startsWith("$CENC_SCHEME://") }?.removePrefix("$CENC_SCHEME://"))
        val source = PlayerSources.create(ctx, p, mediaId = mediaIdFor(lineIndex, epIndex, ep), longVideo = isLongVideo)
        if (startAt > 0L) player.setMediaSource(source, startAt) else player.setMediaSource(source)
        mediaReady = true
        player.setPlaybackSpeed(if (live) 1f else if (holding || holdLocked) holdSpeed else speed)
        beforePrepare()
        player.prepare()
        if (inForeground()) player.play() else player.playWhenReady = false
        watchFirstFrame()
        prefetch(ep)
        startLongVideoPrefetch(p)
        if (channelList) recordProgress(force = true)
    }

    private suspend fun playFixture() {
        // 缓存文件名跟随资产名，换夹具视频后不会复用旧文件
        val local = java.io.File(ctx.cacheDir, PlayerFixture.videoAsset)
        if (!local.exists()) withContext(Dispatchers.IO) { ctx.assets.open(PlayerFixture.videoAsset).use { input -> local.outputStream().use { input.copyTo(it) } } }
        playable = Playable(local.absolutePath, null, "", false)
        val ep = episode ?: return
        // 电视端夹具从记录的位置续播（startedAt 由 load 按续播规则算出）
        val source = PlayerSources.create(ctx, playable!!, mediaId = mediaIdFor(lineIndex, epIndex, ep))
        if (startedAt > 0L) player.setMediaSource(source, startedAt) else player.setMediaSource(source)
        seekExtractor.setSource(local.absolutePath)
        mediaReady = true
        beforePrepare()
        status = ""
        player.prepare(); player.play()
        prefetch(ep)
    }

    private fun frameShown(releaseRetired: Boolean = true) {
        handoff = null
        switchingEpisode = false
        firstFrame = true
        shade = false
        buffering = false
        error = null
        watchJob?.cancel()
        liveRetries = 0
        tags = TechTags.from(player, quality)
        if (releaseRetired) releaseRetiredPlayerAfterFirstFrame()
    }

    /** Next episodes: resolved, opened and their first bytes local, plus danmaku prefetch. */
    private fun prefetch(ep: HGEpisode, afterTransition: Boolean = false) {
        if (channelList || queued || !IdjApp.instance.settings.prefetchEnabled) {
            if (BuildConfig.DEBUG) android.util.Log.d("IDJ", "prefetch skipped ep=${ep.ep} channel=$channelList queued=$queued enabled=${IdjApp.instance.settings.prefetchEnabled}")
            return
        }
        val index = epIndex
        prefetchJob = scope.launch {
            TransitionTrace.log("prefetch_job_start", player, "ep=" + ep.ep + " index=" + index)
            // Let the new episode present its opening frames before queueing another item.
            // Initial startup still begins prefetch immediately for short videos.
            if (afterTransition) delay(150L)
            val longVideo = isLongVideo
            // READY can precede a usable timeline. Keep signed URLs fresh by waiting for the last 90 s.
            fun durationMs() = clock.dur.takeIf { it > 0L } ?: ep.duration * 1_000L
            while (shouldDeferEpisodeWarmup(durationMs(), clock.pos, longVideo)) {
                if (epIndex != index || !IdjApp.instance.settings.prefetchEnabled) return@launch
                delay(if (player.playbackState == Player.STATE_BUFFERING) 250L else 2_000L)
            }
            if (epIndex != index || !IdjApp.instance.settings.prefetchEnabled) return@launch
            if (BuildConfig.DEBUG) android.util.Log.d("IDJ", "prefetch resolving next from ep=${ep.ep} index=$index")
            val prefer = lib.preferredQuality(seriesId)
            val nextEp = episodes.getOrNull(index + 1)
            if (nextEp != null) {
                val nextCacheScope = cacheScope()
                val deferCencHead = !longVideo && seekExtractor.isPartial
                val lan = stream?.lan ?: true
                // Prefetch i+1 danmaku concurrently with video preload so transitions have zero danmaku delay.
                DanmakuCache.prefetch(seriesId, nextEp.vid, EpisodeCache.peekResolved(nextEp, nextCacheScope)?.danmaku, lan)
                var nextPlayable: Playable? = null
                var attempt = 0
                while (currentCoroutineContext().isActive && epIndex == index &&
                    nextPlayable == null && attempt < NEXT_PREFETCH_RETRY_COUNT) {
                    if (attempt > 0) delay((attempt * 750L).coerceAtMost(3_000L))
                    TransitionTrace.log(
                        "prefetch_attempt",
                        player,
                        "ep=" + nextEp.ep + " index=" + (index + 1) + " attempt=" + (attempt + 1),
                    )
                    nextPlayable = if (fixture) {
                        java.io.File(ctx.cacheDir, PlayerFixture.videoAsset).takeIf { it.length() > 0L }
                            ?.let { Playable(it.absolutePath, null, "", false) }
                    } else withContext(Dispatchers.IO) {
                        if (longVideo) {
                            // The prepared player fills LongVideoCache. Avoid a second download into media-head.
                            try {
                                EpisodeCache.get(nextEp, prefer, nextCacheScope).await()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                null
                            }
                        } else {
                            EpisodeCache.warm(nextEp, prefer, nextCacheScope, deferCencHead)
                            EpisodeCache.peek(nextEp.vid, nextCacheScope)
                        }
                    }
                    attempt++
                }
                if (nextPlayable != null) {
                    val resolved = if (fixture) null else EpisodeCache.peekResolved(nextEp, nextCacheScope)
                    appendPreparedNext(index + 1, nextEp, nextPlayable, resolved)
                    TransitionTrace.log("prefetch_prepared_next", player, "ep=" + nextEp.ep + " index=" + (index + 1))
                    // Only defer speculative bytes. Media3 can still open the queued source on demand.
                    if (deferCencHead && nextPlayable.uri.startsWith("$CENC_SCHEME://")) {
                        withTimeoutOrNull(4_000L) {
                            while (seekExtractor.isPartial && durationMs() - clock.pos > 15_000L &&
                                player.bufferedPosition - player.currentPosition < 40_000L) {
                                delay(150L)
                            }
                        }
                        if (epIndex != index || !IdjApp.instance.settings.prefetchEnabled) return@launch
                        EpisodeCache.warmCencHead(nextPlayable)
                    }
                } else if (BuildConfig.DEBUG) {
                    android.util.Log.d("IDJ", "prefetch next unavailable ep=${nextEp.ep} index=$index")
                }
                if (!fixture && !longVideo && nextEp.duration in 1..180) {
                    prefetchCompleteEpisodeWhenReady(index, nextEp, prefer, nextCacheScope)
                }
                if (epIndex != index) return@launch
                EpisodeCache.peekResolved(nextEp, nextCacheScope)?.danmaku?.let { extUrl ->
                    DanmakuCache.prefetch(seriesId, nextEp.vid, extUrl, lan)
                }
            }
            if (!fixture && !longVideo && durationMs() <= LONG_EPISODE_MS && seriesId.all { it.isDigit() }) {
                delay(4_500)
                if (epIndex == index) episodes.getOrNull(index + 2)?.let { EpisodeCache.warm(it, prefer, cacheScope()) }
            }
        }.also { job ->
            if (BuildConfig.DEBUG) {
                job.invokeOnCompletion { cause ->
                    TransitionTrace.log(
                        "prefetch_job_end",
                        details = "ep=" + ep.ep + " index=" + index + " cause=" + (cause?.javaClass?.simpleName ?: "completed"),
                    )
                }
            }
        }
    }

    private fun prefetchCompleteEpisodeWhenReady(
        currentIndex: Int,
        nextEpisode: HGEpisode,
        prefer: String?,
        cacheScope: String,
    ) {
        val targetId = EpisodeCache.cacheId(nextEpisode.vid, cacheScope)
        if (completeEpisodePrefetchTargetId == targetId && completeEpisodePrefetchJob?.isActive == true) return
        completeEpisodePrefetchJob?.cancel()
        completeEpisodePrefetchTargetId = targetId
        completeEpisodePrefetchJob = scope.launch {
            try {
                while (true) {
                    if (!IdjApp.instance.settings.prefetchEnabled) return@launch
                    if (epIndex != currentIndex) return@launch
                    if (clock.dur > LONG_EPISODE_MS) return@launch
                    if (canPrefetchWholeEpisode(isLongVideo, clock.dur, nextEpisode.duration) &&
                        clock.dur - clock.pos <= FULL_EPISODE_PREFETCH_LEAD_MS) {
                        val canStartCompletePrefetch = canStartCompleteEpisodePrefetch(
                            durationMs = clock.dur,
                            positionMs = clock.pos,
                            isBuffering = buffering,
                            bufferedAheadMs = player.bufferedPosition - player.currentPosition,
                        )
                        if (canStartCompletePrefetch) {
                            withContext(Dispatchers.IO) { EpisodeCache.preload(nextEpisode, prefer, cacheScope) }
                            return@launch
                        }
                    }
                    delay(500L)
                }
            } finally {
                if (completeEpisodePrefetchTargetId == targetId) {
                    completeEpisodePrefetchJob = null
                    completeEpisodePrefetchTargetId = null
                }
            }
        }
    }

    private fun appendPreparedNext(index: Int, ep: HGEpisode, nextPlayable: Playable, resolved: app.iduanju.core.hongguo.HGResolvedVideo?) {
        if (queued || channelList || sleepMode == -1 || epIndex + 1 != index || !IdjApp.instance.settings.prefetchEnabled) return
        val currentEpisode = episode ?: return
        if (player.currentMediaItem?.mediaId != mediaIdFor(lineIndex, epIndex, currentEpisode)) return
        val nextMediaId = mediaIdFor(lineIndex, index, ep)
        if (preparedNextEpisode?.mediaId == nextMediaId) return
        removePreparedNextFromPlaylist()

        val selectedStream = resolved?.streams?.firstOrNull {
            it.quality == nextPlayable.quality && it.codec == nextPlayable.codec
        } ?: resolved?.streams?.firstOrNull { it.quality == nextPlayable.quality }
        preparedNextEpisode = PreparedNextEpisode(
            lineIndex = lineIndex,
            index = index,
            episode = ep,
            mediaId = nextMediaId,
            playable = nextPlayable,
            streams = resolved?.streams.orEmpty(),
            stream = selectedStream,
            danmakuUrl = resolved?.danmaku,
        )
        // For matching short episodes Media3 can keep the codec, audio sink and TextureView
        // running across the exact boundary. A plugin may supply only the quality label.
        val usePlaylist = autoNext && !isLongVideo && playable?.canContinueWith(nextPlayable) == true
        val sidecarAllowed = !usePlaylist && canUsePreparedNextPlayer()
        if (BuildConfig.DEBUG) android.util.Log.d("IDJ", "next sidecar candidate media=$nextMediaId allowed=$sidecarAllowed")
        val sidecar = if (!sidecarAllowed) null else runCatching {
            PlayerFactory.create(ctx, handleAudioFocus = false).apply {
                playWhenReady = false
                // The warm player is silent while it renders into the hidden slot. Its volume is
                // restored only after it becomes the visible player.
                volume = 0f
                trackSelectionParameters = player.trackSelectionParameters
                setPreloadConfiguration(ExoPlayer.PreloadConfiguration(NEXT_MEDIA_ITEM_PRELOAD_US))
                setMediaSource(PlayerSources.create(ctx, nextPlayable, mediaId = nextMediaId, longVideo = isLongVideo))
                prepare()
            }
        }.onFailure {
            android.util.Log.w("IDJ", "next sidecar create failed media=$nextMediaId", it)
        }.getOrNull()
        if (sidecar != null) {
            nextPlayerRenderedFirstFrame = false
            // The sidecar is paused as soon as its first frame is decoded. A normal decoder
            // speed avoids delaying that first frame while preserving the hidden buffer.
            sidecar.setPlaybackSpeed(1f)
            installSidecarSurface(sidecar)
            val warmListener = object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    // Session-only fixture tests do not create Compose PlayerViews, so no hidden
                    // Surface is available there. Treat READY as the fixture's deterministic
                    // warm marker. Production media always waits for onRenderedFirstFrame.
                    if (fixture && state == Player.STATE_READY && sidecar !in attachedVideoSurfaces) {
                        nextPlayerRenderedFirstFrame = true
                        wakePoll()
                    }
                }

                override fun onRenderedFirstFrame() {
                    nextPlayerRenderedFirstFrame = true
                    if (BuildConfig.DEBUG) android.util.Log.d("IDJ", "next sidecar first frame media=$nextMediaId")
                    // Park the first frame and let Media3 fill its load-control buffer while
                    // paused. Keeping the playhead at the start avoids consuming the opening
                    // seconds or seeking back outside the HLS/progressive back buffer.
                    sidecar.pause()
                    // Keep the sidecar free of audio focus while it is hidden. The visible
                    // surface restores the focus policy at promotion time.
                    sidecar.setAudioAttributes(player.audioAttributes, false)
                    wakePoll()
                }
            }
            sidecar.addListener(warmListener)
            nextPlayerSurfaceListener = warmListener
            playbackObservers.forEach(sidecar::addListener)
            nextPlayer = sidecar
            if (BuildConfig.DEBUG) android.util.Log.d("IDJ", "next sidecar attached media=$nextMediaId")
        } else {
            TransitionTrace.log("playlist_append", player, "mediaId=$nextMediaId")
            // The Media3 transition callback needs this episode's metadata even without a sidecar.
            player.addMediaSource(PlayerSources.create(ctx, nextPlayable, mediaId = nextMediaId, longVideo = isLongVideo))
        }
    }

    internal fun onPlaybackPipelineChanged() {
        if (canUsePreparedNextPlayer()) return
        val prepared = preparedNextEpisode ?: return
        if (nextPlayer == null) return
        releaseNextPlayer()
        player.addMediaSource(PlayerSources.create(ctx, prepared.playable, mediaId = prepared.mediaId, longVideo = isLongVideo))
    }

    private fun removePreparedNextFromPlaylist() {
        cancelCompleteEpisodePrefetch()
        val prepared = preparedNextEpisode ?: return
        releaseNextPlayer()
        val mediaIndex = (0 until player.mediaItemCount).firstOrNull { player.getMediaItemAt(it).mediaId == prepared.mediaId } ?: -1
        if (mediaIndex > player.currentMediaItemIndex) player.removeMediaItem(mediaIndex)
        preparedNextEpisode = null
        pendingAutoTransition = null
    }

    /** Only wait for a decoder that is already preparing. A normal load can reuse an in-flight resolve. */
    private fun waitForPreparedAutoTransition(): Boolean {
        val sidecar = nextPlayer ?: return false
        if (!canUsePreparedNextPlayer() || sidecar.playerError != null || !IdjApp.instance.settings.prefetchEnabled) return false
        if (autoTransitionWaitJob?.isActive == true) return true
        val endedPlayer = player
        val currentIndex = epIndex
        handoff = null
        switchingEpisode = false
        centerSuppressed = true
        autoTransitionWaitJob = scope.launch {
            try {
                val start = android.os.SystemClock.elapsedRealtime()
                while (player === endedPlayer && epIndex == currentIndex && nextPlayer === sidecar &&
                    endedPlayer.playbackState == Player.STATE_ENDED && shouldAutoAdvance()) {
                    val elapsed = android.os.SystemClock.elapsedRealtime() - start
                    if (switchToPreparedNext(Player.MEDIA_ITEM_TRANSITION_REASON_AUTO, elapsed < NEXT_SIDECAR_BUFFER_GRACE_MS)) return@launch
                    if (sidecar.playerError != null || elapsed >= NEXT_SIDECAR_WARM_TIMEOUT_MS) {
                        loadNextAfterEnd()
                        return@launch
                    }
                    delay(16L)
                }
            } finally {
                if (autoTransitionWaitJob === currentCoroutineContext()[Job]) autoTransitionWaitJob = null
            }
        }
        return true
    }

    private val isLongVideo: Boolean
        get() {
            if (channelList || fixture || queued) return false
            if (app.iduanju.data.Catalog.isHongguo(seriesId)) return false
            if (app.iduanju.core.huangguo.HuangguoClient.isHuangguo(seriesId)) return false
            return !PlayerNextDrama.isPluginShortDrama(seriesId)
        }

    private fun startLongVideoPrefetch(p: Playable) {
        longVideoPrefetch?.stop()
        longVideoPrefetch = null
        if (!isLongVideo || p.live || p.uri.startsWith("$CENC_SCHEME://")) return
        if (!p.hls && p.kind != MediaKind.Progressive) return
        val budget = PrefetchSettings.budgetBytes(
            isLongVideo = true,
            megabytes = IdjApp.instance.settings.longVideoPrefetchMB,
        )
        if (budget <= 0L) return
        longVideoPrefetch = LongVideoPrefetchDriver(player, p, budget).also { it.start(scope) }
    }

    // ── watchdog / failover ─────────────────────────────────────────────────────────────────────────────

    private fun watchFirstFrame() {
        watchJob?.cancel()
        if (queued || fixture) return
        watchJob = scope.launch {
            // opening (container check, playlist) is part of the limit
            delay(((if (live) LIVE_FIRST_FRAME_MS else FIRST_FRAME_MS) - (System.currentTimeMillis() - openedAt)).coerceAtLeast(MIN_FIRST_FRAME_MS))
            if (firstFrame || !mediaReady || playsUnseen()) return@launch
            // Some OEM codecs reuse the surface across back-to-back episodes without firing onRenderedFirstFrame again.
            if (player.playbackState == Player.STATE_READY && player.isPlaying && player.currentPosition > startedAt + 400L) {
                frameShown()
                return@launch
            }
            if (!refreshed && !channelList) {
                refreshed = true
                episode?.let { ep ->
                    val cur = playable
                    if (cur != null && cur.encrypted && cur.uri.startsWith("/")) EpisodeCache.discard(ep, cur.uri, cacheScope()) else EpisodeCache.forget(ep, cacheScope())
                }
                hint = "加载较慢，正在重新取流…"
                load(resumeAnchor(), forced = null, forceResolve = true)
                return@launch
            }
            if (failover(if (live) "信号较慢" else "加载较慢")) return@launch
            // Nothing else to try: give the only source more time before giving up.
            delay(LAST_CHANCE_MS)
            if (!firstFrame && mediaReady && !playsUnseen()) {
                player.pause()
                fail(if (live) "信号源暂时不可用" else if (streams.size > 1 || multiLine) "长时间没有画面，请换一个画质或线路" else "加载超时，请检查网络后重试")
            }
        }
    }

    /** Playing on without a surface: nothing will ever render, and nothing is wrong. */
    private fun playsUnseen(): Boolean = !hasSurface() && player.playbackState == Player.STATE_READY

    private fun watchStall() {
        if (stallJob?.isActive == true || queued || fixture) return
        stallJob = scope.launch {
            if (live) {
                delay(8_000)
                if (player.playbackState != Player.STATE_BUFFERING || !mediaReady) return@launch
                if (!failover("信号中断")) reconnect()
                return@launch
            }
            // VOD stall watchdog: if buffering stalls without advancing bufferedPosition for 15s, recover automatically.
            var lastBuffered = player.bufferedPosition
            var stalledMs = 0L
            while (stalledMs < 15_000L) {
                delay(1_000L)
                if (player.playbackState != Player.STATE_BUFFERING || !mediaReady) return@launch
                val curBuffered = player.bufferedPosition
                if (curBuffered > lastBuffered + 1_500L) {
                    lastBuffered = curBuffered
                    stalledMs = 0L
                } else {
                    stalledMs += 1_000L
                }
            }
            if (player.playbackState != Player.STATE_BUFFERING || !mediaReady) return@launch
            if (failover("缓冲超时")) return@launch
            if (autoSwitches < MAX_AUTO_SWITCHES) {
                autoSwitches++
                hint = "缓冲超时，正在重新连接…"
                episode?.let { EpisodeCache.forget(it, cacheScope()) }
                load(resumeAnchor(), forced = stream, forceResolve = true)
            } else {
                player.pause()
                fail("缓冲超时，请检查网络或切换线路后重试")
            }
        }
    }

    /** Live only: the same address again, at the live edge. */
    private fun reconnect() {
        if (liveRetries >= 3) { fail("信号源暂时不可用"); return }
        liveRetries++
        hint = "正在重新连接…"
        load(null, forced = stream, forceResolve = true)
    }

    /** Next quality of this line, then the next line; at most three automatic switches per episode. */
    private fun failover(reason: String): Boolean {
        if (queued || fixture || autoSwitches >= MAX_AUTO_SWITCHES) return false
        val at = resumeAnchor()
        stream?.let { triedStreams.add(streamKey(it)) }
        val untried = streams.filter { streamKey(it) !in triedStreams }
        val candidate = untried.firstOrNull { DecoderCaps.canPlay(it) } ?: untried.firstOrNull()
        if (candidate != null) {
            autoSwitches++
            hint = "$reason，已切换到「${if (channelList) liveLineName(candidate) else candidate.quality?.ifBlank { null } ?: "其他画质"}」"
            load(at, forced = candidate)
            return true
        }
        triedLines.add(lineIndex)
        val other = lines.indices.firstOrNull { it !in triedLines && episodeIndexOnLine(it, episode?.ep) >= 0 } ?: return false
        autoSwitches++
        val failed = line?.name.orEmpty()
        switchLine(other)
        hint = "「$failed」不可用，已切换到「${lines[other].name}」"
        load(at)
        return true
    }

    /**
     * A server that closes early leaves a still picture under a running clock: nothing is rendered any more, far from the
     * announced end. Not the next episode: the rest is fetched again, from a fresh address.
     */
    private fun brokeOff(): Boolean {
        if (live || queued || fixture || !mediaReady) return false
        val pos = player.currentPosition
        val dur = player.duration
        if (dur <= 0 || dur - pos < maxOf(15_000L, dur / 20) || autoSwitches >= MAX_AUTO_SWITCHES) return false
        val at = (pos - stillMs).coerceAtLeast(0L)
        if (cutAt >= 0 && kotlin.math.abs(at - cutAt) < 4_000) return false
        cutAt = at
        autoSwitches++
        hint = "播放中断，正在恢复…"
        episode?.let { EpisodeCache.forget(it, cacheScope()) }
        load(at, forced = stream, forceResolve = true)
        return true
    }

    /** Every 250 ms while playing. */
    private fun watchRendering() {
        if (!firstFrame || !mediaReady) return
        val videoCounters = player.videoDecoderCounters
        val audioCounters = player.audioDecoderCounters
        if (videoCounters == null && audioCounters == null) return
        var n = 0L
        // Keep the original video-then-audio update order without allocating a list on every tick.
        videoCounters?.let {
            it.ensureUpdated()
            n += it.renderedOutputBufferCount.toLong() + it.skippedOutputBufferCount + it.droppedBufferCount
        }
        audioCounters?.let {
            it.ensureUpdated()
            n += it.renderedOutputBufferCount.toLong() + it.skippedOutputBufferCount + it.droppedBufferCount
        }
        if (n != renderedCount) { renderedCount = n; stillMs = 0L } else if (!player.isLoading) { stillMs += 250L; if (stillMs == 5_000L) brokeOff() }
    }

    /** After a minute without trouble the next failure starts with all its options again. */
    private fun refill() {
        steadyMs += 250L
        if (steadyMs != 60_000L) return
        autoSwitches = 0; triedStreams.clear(); triedLines.clear(); refreshed = false; resniffed = false; liveRetries = 0
    }

    private fun streamKey(s: HGStream) = "$lineIndex|${s.streamId}|${s.url.hashCode()}"

    private fun fail(message: String) {
        watchJob?.cancel(); stallJob?.cancel()
        handoff = null
        switchingEpisode = false
        shade = false
        status = ""
        canSwitchSource = streams.size > 1 || if (tvPlayback) {
            lines.indices.any { it != lineIndex && episodeIndexOnLine(it, episode?.ep) >= 0 }
        } else multiLine
        error = message
    }

    /** 重试: a fresh address for the same episode, from where it stopped. */
    fun retry() {
        val q = queue
        if (q != null) { q.select(epIndex); return }
        if (detail == null) { loadDetail(); return }
        resetAttempts()
        load(resumeAnchor(), forced = stream, forceResolve = true)
    }

    /** 换线路 on the error card: the next line / quality by hand. */
    fun switchSource() {
        val n = streams.size
        if (n > 1) {
            val i = streams.indexOfFirst { it.streamId == stream?.streamId }
            val next = streams[(i + 1).mod(n)]
            if (!multiLine || i + 1 < n) { autoSwitches = 0; triedStreams.clear(); load(resumeAnchor(), forced = next); return }
        }
        if (tvPlayback && multiLine) {
            val next = (1 until lines.size).asSequence().map { (lineIndex + it).mod(lines.size) }
                .firstOrNull { episodeIndexOnLine(it, episode?.ep) >= 0 }
            if (next != null) selectLine(next) else if (n > 1) selectStream(streams.first()) else retry()
        } else if (multiLine) selectLine((lineIndex + 1).mod(lines.size)) else retry()
    }

    private fun onFailed(e: PlaybackException) {
        if (e.errorCode in 7000..7009 && onEffectFailure()) {
            val at = player.currentPosition.coerceAtLeast(0L)
            val go = player.playWhenReady
            if (at > 0L && !live) player.seekTo(at)
            player.prepare()
            player.playWhenReady = go
            hint = "当前设备不支持 GPU 画质增强，已自动回退"
            return
        }
        // A late error of the previous episode while the next one is still being resolved.
        if (queued || !mediaReady) return
        android.util.Log.w("IDJ", "playback error ${e.errorCodeName}", e)
        if (live && e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
            player.seekToDefaultPosition(); player.prepare(); return
        }
        val http = generateSequence<Throwable>(e) { it.cause }.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode
        // A signed address that outlived its validity: resolve again once before blaming the source.
        val expired = if (reused) http != null && http in 400..499 else (http == 401 || http == 403 || http == 404 || http == 410) && System.currentTimeMillis() - loadedAt > 30_000L
        if (!refreshed && expired && !channelList) {
            refreshed = true
            episode?.let { EpisodeCache.forget(it, cacheScope()) }
            load(resumeAnchor(), forced = stream, forceResolve = true)
            return
        }
        val current = playable
        val ep = episode
        if (!refreshed && current != null && ep != null && current.encrypted) {
            // A damaged cache file, or a download whose address ran out half way: start over with a fresh one.
            refreshed = true
            if (current.uri.startsWith("/")) EpisodeCache.discard(ep, current.uri, cacheScope()) else EpisodeCache.forget(ep, cacheScope())
            load(resumeAnchor(), forced = stream, forceResolve = true)
            return
        }
        // The address looked like one container and is another.
        if (!resniffed && playable?.sniffed == false && playable?.encrypted == false &&
            (e.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED || e.errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED ||
                e.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED)) {
            resniffed = true
            load(resumeAnchor(), forced = stream, forceSniff = true)
            return
        }
        val reason = when {
            e.errorCode in 4000..4999 -> "当前画质无法解码"
            http != null -> "播放地址失效（$http）"
            live -> "信号中断"
            else -> "播放失败"
        }
        if (failover(reason)) return
        if (live && firstFrame) { reconnect(); return }
        fail(
            when {
                generateSequence<Throwable>(e) { it.cause }.any { it is PlayerLanRefused } -> "该片源不允许访问局域网地址"
                e.errorCode in 4000..4999 -> "设备无法解码这个视频"
                e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED || e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "网络连接失败，请检查网络后重试"
                http != null -> "播放地址失效（HTTP $http）"
                e.errorCode in 2000..2999 -> "视频加载失败，请重试"
                e.errorCode in 3000..3999 -> "无法识别这个视频的格式"
                live -> "信号源暂时不可用"
                else -> "播放失败：${e.errorCodeName.removePrefix("ERROR_CODE_")}"
            },
        )
    }

    private fun finishEpisodeSleep() {
        setSleep(0, quiet = true)
        player.pause()
        hint = "本集已播完，定时暂停"
    }

    private fun shouldAutoAdvance(): Boolean = autoNext && player.playWhenReady && sleepMode != -1 &&
        (sleepEndMs <= 0L || System.currentTimeMillis() < sleepEndMs)

    private fun onEnded() {
        if (brokeOff()) return
        if (sleepMode == -1) {
            removePreparedNextFromPlaylist()
            finishEpisodeSleep()
            return
        }
        if (queued) return
        if (live) { reconnect(); return }
        val n = episodes.size
        if (epIndex + 1 < n) {
            if (shouldAutoAdvance()) {
                if (switchToPreparedNext(Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)) return
                if (waitForPreparedAutoTransition()) return
                loadNextAfterEnd()
            }
        } else if (n > 0) {
            ended = true
            onFinalEnded()
        }
    }

    private fun loadNextAfterEnd() {
        val previous = episode ?: return
        val durationMs = clock.dur.takeIf { it > 0L } ?: previous.duration * 1_000L
        recordEpisodeProgress(epIndex, previous, durationMs, durationMs, force = true)
        val durationSec = (durationMs / 1_000.0).takeIf { it > 0.5 } ?: previous.duration.toDouble()
        moveTo(epIndex + 1, positionMs = 0L, seamlessAuto = true, prevDurSec = durationSec)
    }

    // ── transport ───────────────────────────────────────────────────────────────────────────────────────

    fun togglePlay() {
        // what the player still holds is the previous episode
        if (!mediaReady) return
        if (player.isPlaying || autoTransitionWaitJob?.isActive == true) player.pause()
        else if (player.playbackState == Player.STATE_ENDED && !queued && !live && autoNext && epIndex + 1 < episodes.size) next()
        else {
            if (live && mediaReady && player.playbackState != Player.STATE_IDLE) player.seekToDefaultPosition()
            if (player.playbackState == Player.STATE_IDLE && mediaReady && error == null) player.prepare()
            player.play()
        }
    }

    fun seekBy(deltaMs: Long) {
        if (live) return
        val max = player.duration.takeIf { it > 0L } ?: clock.dur.takeIf { it > 0L } ?: Long.MAX_VALUE
        val base = clock.activeSeekTargetMs() ?: player.currentPosition.coerceAtLeast(0L)
        val t = (base + deltaMs).coerceIn(0L, max)
        if (mediaReady) clock.beginSeekHold(t)
        player.seekTo(t)
        hint = if (deltaMs < 0) "-${-deltaMs / 1000}s" else "+${deltaMs / 1000}s"
    }

    fun seekTo(ms: Long) {
        if (live) return
        val max = player.duration.takeIf { it > 0L } ?: clock.dur.coerceAtLeast(0L)
        val t = if (max > 0L) ms.coerceIn(0L, max) else ms.coerceAtLeast(0L)
        if (mediaReady) clock.beginSeekHold(t)
        player.seekTo(t)
    }

    fun applySpeed(value: Float) {
        if (live) return
        speed = value
        holdLocked = false
        holding = false
        PlayerPrefs.setSpeed(ctx, value)
        player.setPlaybackSpeed(value)
    }

    fun startHold(initial: Float = 2f) {
        if (live) return
        holding = true
        holdLocked = false
        holdSpeed = initial
        player.setPlaybackSpeed(initial)
    }

    fun updateHoldSpeed(value: Float) {
        if (live || (!holding && !holdLocked)) return
        holdSpeed = value
        player.setPlaybackSpeed(value)
    }

    fun lockHold() {
        if (live || !holding) return
        holdLocked = true
        holding = false
        player.setPlaybackSpeed(holdSpeed)
    }

    fun endHold(force: Boolean = false) {
        if (force) holdLocked = false
        if (!holding && !force) return
        holding = false
        if (!holdLocked && !live) player.setPlaybackSpeed(speed)
    }

    fun hold(on: Boolean) {
        if (on) startHold(2f) else endHold(force = false)
    }

    /** Re-sync Compose playing state with ExoPlayer after Activity resume / PiP transition. */
    fun syncPlayingState() {
        playing = player.isPlaying
        wakePoll()
    }

    fun toggleMute() {
        muted = !muted
        player.volume = if (muted) 0f else 1f
        hint = if (muted) "已静音" else "已取消静音"
    }

    fun applyAutoNext(on: Boolean) {
        autoNext = on
        PlayerPrefs.setAutoNext(ctx, on)
        if (!queued) player.pauseAtEndOfMediaItems = !on || sleepMode == -1
    }

    fun setSleep(mode: Int, quiet: Boolean = false) {
        setSleepAt(mode, System.currentTimeMillis(), quiet)
    }

    internal fun setSleepAt(mode: Int, nowMs: Long, quiet: Boolean = false) {
        sleepMode = mode
        sleepEndMs = if (mode > 0) nowMs + mode * 60_000L else 0L
        if (!queued) player.pauseAtEndOfMediaItems = !autoNext || mode == -1
        wakePoll()
        if (!quiet) hint = when (mode) {
            0 -> "定时关闭：已取消"
            -1 -> "定时关闭：播完本集暂停"
            else -> "定时关闭：$mode 分钟后暂停"
        }
    }

    // ── tracks ──────────────────────────────────────────────────────────────────────────────────────────

    private fun choices(tracks: Tracks, type: Int): List<TrackChoice> {
        val out = ArrayList<TrackChoice>()
        for (g in tracks.groups) {
            if (g.type != type) continue
            for (i in 0 until g.length) {
                if (!g.isTrackSupported(i)) continue
                val f = g.getTrackFormat(i)
                val n = out.size + 1
                val lang = f.language?.takeIf { it.isNotBlank() && it != "und" }?.let { java.util.Locale.forLanguageTag(it).displayLanguage.ifBlank { it } }
                val label = f.label?.takeIf { it.isNotBlank() } ?: lang ?: if (type == C.TRACK_TYPE_AUDIO) "音轨 $n" else "字幕 $n"
                val detail = if (type == C.TRACK_TYPE_AUDIO) listOfNotNull(
                    lang?.takeIf { it != label }, TechTags.audioName(f.sampleMimeType), f.channelCount.takeIf { it > 0 }?.let { if (it == 6) "5.1" else if (it == 8) "7.1" else "$it.0" },
                ).joinToString(" · ") else lang?.takeIf { it != label }.orEmpty()
                out.add(TrackChoice(label, detail, g.isTrackSelected(i), g, i))
            }
        }
        return out
    }

    fun selectAudio(t: TrackChoice) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(t.group.mediaTrackGroup, t.index)).build()
    }

    /** null = subtitles off. */
    fun selectText(t: TrackChoice?) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, t == null)
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .apply { if (t != null) addOverride(TrackSelectionOverride(t.group.mediaTrackGroup, t.index)) }.build()
        hint = if (t == null) "字幕：关闭" else "字幕：${t.label}"
    }

    // ── clock / progress ────────────────────────────────────────────────────────────────────────────────

    private suspend fun poll() {
        var tick = 0
        while (currentCoroutineContext().isActive) {
            val isPlaying = player.isPlaying
            if (mediaReady) {
                clock.updateFromPlayer(
                    rawPosMs = player.currentPosition,
                    rawDurMs = player.duration,
                    rawBufferedMs = player.bufferedPosition,
                    live = live,
                    buffering = player.playbackState == Player.STATE_BUFFERING,
                )
            }
            playing = isPlaying
            if (isPlaying && !firstFrame && mediaReady && player.playbackState == Player.STATE_READY && clock.pos > startedAt + 500L && hasSurface()) {
                frameShown()
            }
            if (isPlaying) {
                watchedMs[0] += 250L
                if (firstFrame) { refill(); watchRendering() }
            }
            if (sleepMode > 0 && sleepEndMs > 0L && System.currentTimeMillis() >= sleepEndMs) {
                player.pause()
                setSleep(0, quiet = true)
                hint = "定时关闭已暂停"
            }
            if (BuildConfig.DEBUG) {
                UiEvidence.playerPositionMs = clock.pos
                UiEvidence.playerPlaying = isPlaying
            }
            if (++tick % 20 == 0 && isPlaying && !channelList) recordProgress(force = false)
            if (isPlaying || player.playbackState == Player.STATE_BUFFERING) {
                delay(250)
            } else if (sleepMode > 0 && sleepEndMs > 0L) {
                delay(1000)
            } else {
                val snap = pollWake.value
                pollWake.first { it != snap }
            }
        }
    }

    private fun recordProgress(force: Boolean) {
        if (queued || seriesId == PlayerFixture.COLOR_BARS) return
        val d = detail ?: return
        val ep = episode ?: return
        if (d.isLive) {
            lib.record(WatchProgress(seriesId, d.title, d.cover, epIndex, ep.ep, 0.0, 0.0, System.currentTimeMillis(), ep.title.ifBlank { d.title }, ep.page.orEmpty()))
            return
        }
        if (!mediaReady || !(firstFrame || player.playbackState == Player.STATE_READY)) return
        val pos = runCatching { player.currentPosition }.getOrDefault(clock.pos).coerceAtLeast(0L)
        val dur = runCatching { player.duration.coerceAtLeast(0L) }.getOrDefault(clock.dur)
        recordEpisodeProgress(epIndex, ep, pos, dur, force)
    }

    private fun recordEpisodeProgress(index: Int, ep: HGEpisode, pos: Long, dur: Long, force: Boolean) {
        if (queued || seriesId == PlayerFixture.COLOR_BARS) return
        val d = detail ?: return
        if (d.isLive) return
        val now = System.currentTimeMillis()
        lib.record(WatchProgress(seriesId, d.title, d.cover, index, ep.ep, pos / 1000.0, dur / 1000.0, now))
        val pluginEp = app.iduanju.core.plugin.PluginVideo.parseEp(ep.vid)
        if (pluginEp != null && pos > 0L) {
            val (pid, rawSid, rawEid) = pluginEp
            if (!force) IdjApp.instance.pluginAccounts.reportProgressAsync(pid, rawSid, rawEid, ep.ep, pos, dur, watchedMs[0].coerceAtLeast(1500L), force = false)
            else if (watchedMs[0] >= 1000L) IdjApp.instance.pluginAccounts.reportProgressAsync(pid, rawSid, rawEid, ep.ep, pos, dur, watchedMs[0], force = true)
        } else if (app.iduanju.data.Catalog.isHongguo(seriesId) && pos > 0L) {
            if (!force) IdjApp.instance.hgWebAccount.reportProgressAsync(seriesId, ep.vid, ep.ep, pos, watchedMs[0].coerceAtLeast(1500L), force = false)
            else if (watchedMs[0] >= 1000L) IdjApp.instance.hgWebAccount.reportProgressAsync(seriesId, ep.vid, ep.ep, pos, watchedMs[0], force = true)
        }
    }

    internal companion object {
        /** Started last: while one screen fades into the next, both sessions are there for a moment. */
        @Volatile private var current: PlayerSession? = null
        val hasActiveSession: Boolean get() = current != null

        /** Swipe previews use a second decoder. Let playback and user-requested frames go first. */
        internal fun canWarmEpisodeFrame(): Boolean {
            val session = current ?: return true
            return session.firstFrame && !session.buffering &&
                canWarmFirstFrame(session.clock.pos, session.clock.dur, session.seekPreview.active)
        }

        private const val MIN_FIRST_FRAME_MS = 2_000L
        private const val FIRST_FRAME_MS = 8_000L
        private const val LIVE_FIRST_FRAME_MS = 6_000L
        private const val LAST_CHANCE_MS = 17_000L
        private const val MAX_AUTO_SWITCHES = 3
    }
}
