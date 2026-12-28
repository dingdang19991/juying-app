package app.iduanju.ui.player

import android.content.pm.ActivityInfo
import android.os.SystemClock
import android.graphics.Bitmap
import androidx.media3.common.MediaItem
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.iduanju.IdjApp
import app.iduanju.debug.TvFixture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class PlayerSessionPlaylistTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun doubleTapSeekPreferenceDefaultsOffAndPersistsChanges() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = context.getSharedPreferences("idj_player_prefs", android.content.Context.MODE_PRIVATE)
        val hadValue = preferences.contains("double_tap_seek")
        val previousValue = preferences.getBoolean("double_tap_seek", false)

        try {
            preferences.edit().remove("double_tap_seek").commit()
            assertFalse(PlayerPrefs.getDoubleTapSeek(context))

            PlayerPrefs.setDoubleTapSeek(context, true)
            assertTrue(PlayerPrefs.getDoubleTapSeek(context))
            PlayerPrefs.setDoubleTapSeek(context, false)
            assertFalse(PlayerPrefs.getDoubleTapSeek(context))
        } finally {
            val editor = preferences.edit()
            if (hadValue) editor.putBoolean("double_tap_seek", previousValue) else editor.remove("double_tap_seek")
            editor.commit()
        }
    }

    @Test
    fun preparedManualTransitionKeepsHandoffUntilTheNewSurfaceRenders() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val app = IdjApp.instance
        TvFixture.install()

        val oldAutoNext = PlayerPrefs.getAutoNext(context)
        val oldPrefetch = app.settings.prefetchEnabled
        PlayerPrefs.setAutoNext(context, false)
        app.settings.prefetchEnabled = true
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val sessionRef = AtomicReference<PlayerSession?>()

        instrumentation.runOnMainSync {
            val session = PlayerSession(
                ctx = context,
                seriesId = TvFixture.seriesId(0),
                startEp = 1,
                queue = null,
                scope = scope,
                tvPlayback = true,
            )
            // The production surface supplies this callback. A deterministic bitmap makes the
            // handoff contract testable without depending on TextureView timing in the harness.
            session.captureCurrentFrame = { Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888) }
            session.onPlaybackSurfaceAttached(session.player)
            sessionRef.set(session)
            session.start()
        }

        val session = sessionRef.get()!!
        val initialPlayer = session.player
        try {
            assertTrue("fixture did not reach the first frame", waitUntil(instrumentation, 20_000L) {
                session.firstFrame && session.player.playbackState == Player.STATE_READY
            })
            assertTrue("the following episode was not prepared", waitUntil(instrumentation, 20_000L) {
                session.epIndex == 0 && session.hasPreparedNextEpisode
            })

            instrumentation.runOnMainSync { session.next() }

            // The active player changes before its surface is attached. The previous decoded
            // frame must remain available during this gap, and the new player must not play yet.
            instrumentation.runOnMainSync {
                assertEquals(1, session.epIndex)
                assertTrue("the transition dropped its handoff frame", session.handoff != null)
                assertFalse("the next player started before its surface was attached", session.player.isPlaying)
                assertTrue("the old player was released before the new frame rendered", session.isRetiredVideoSurface(initialPlayer))
            }

            instrumentation.runOnMainSync {
                session.onPlaybackSurfaceAttached(session.player)
                session.onPlaybackSurfaceFramePresented(session.player)
            }
            assertTrue("the prepared episode did not render after surface attachment", waitUntil(instrumentation, 5_000L) {
                session.firstFrame && session.player.isPlaying
            })
            instrumentation.runOnMainSync {
                assertEquals("the handoff frame was not cleared after the first new frame", null, session.handoff)
                assertTrue("the retired player was released before its PlayerView detached", session.isRetiredVideoSurface(initialPlayer))
                session.onPlaybackSurfaceReleased(initialPlayer)
                assertFalse("the retired player survived PlayerView detachment", session.isRetiredVideoSurface(initialPlayer))
            }
        } finally {
            instrumentation.runOnMainSync { session.release() }
            scope.cancel()
            PlayerPrefs.setAutoNext(context, oldAutoNext)
            app.settings.prefetchEnabled = oldPrefetch
        }
    }

    @Test
    fun autoNextUsesPreparedMediaItemWithoutBufferingAtTheTransition() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val app = IdjApp.instance
        TvFixture.install()

        val oldAutoNext = PlayerPrefs.getAutoNext(context)
        val oldPrefetch = app.settings.prefetchEnabled
        PlayerPrefs.setAutoNext(context, true)
        app.settings.prefetchEnabled = true
        app.library.clearHistory()

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val sessionRef = AtomicReference<PlayerSession?>()
        val queued = AtomicBoolean(false)
        val slowed = AtomicBoolean(false)
        val bufferingAfterQueue = java.util.concurrent.CopyOnWriteArrayList<Long>()
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY && slowed.compareAndSet(false, true)) {
                    sessionRef.get()?.player?.setPlaybackSpeed(0.25f)
                }
                if (state == Player.STATE_BUFFERING && queued.get()) {
                    bufferingAfterQueue.add(SystemClock.elapsedRealtime())
                }
            }

        }

        instrumentation.runOnMainSync {
            val session = PlayerSession(
                ctx = context,
                seriesId = TvFixture.seriesId(0),
                startEp = 1,
                queue = null,
                scope = scope,
                tvPlayback = true,
            )
            sessionRef.set(session)
            session.addPlaybackObserver(listener)
            session.start()
        }

        val session = sessionRef.get()!!
        val initialPlayer = session.player
        val oldPlayerStateAtHandoff = AtomicInteger(Player.STATE_IDLE)
        val oldPlayerRemainingMsAtHandoff = java.util.concurrent.atomic.AtomicLong(-1L)
        try {
            assertTrue("fixture did not reach the first frame", waitUntil(instrumentation, 20_000L) {
                session.firstFrame && session.player.playbackState == Player.STATE_READY
            })

            assertTrue("the following episode was not added to the playlist", waitUntil(instrumentation, 20_000L) {
                session.epIndex == 0 && session.hasPreparedNextEpisode
            })
            session.addPlaybackObserver(listener)
            queued.set(true)
            instrumentation.runOnMainSync { session.player.setPlaybackSpeed(4f) }

            assertTrue("the session did not advance its episode index", waitUntil(instrumentation, 30_000L) {
                val advanced = session.epIndex == 1 && session.episode?.vid == "fixture-2"
                if (advanced && session.player !== initialPlayer && oldPlayerRemainingMsAtHandoff.get() < 0L) {
                    oldPlayerStateAtHandoff.set(initialPlayer.playbackState)
                    val durationMs = initialPlayer.duration
                    if (durationMs > 0L) oldPlayerRemainingMsAtHandoff.set(durationMs - initialPlayer.currentPosition)
                }
                advanced
            })
            assertEquals("the previous episode was switched away before it ended", Player.STATE_ENDED, oldPlayerStateAtHandoff.get())
            assertTrue(
                "the previous episode ended ${oldPlayerRemainingMsAtHandoff.get()}ms before its reported duration",
                oldPlayerRemainingMsAtHandoff.get() in -250L..250L,
            )
            assertTrue("the session did not switch to the pre-rolled player", session.player !== initialPlayer)
            instrumentation.runOnMainSync {
                assertTrue("the hidden promoted player was not pre-playing", session.player.isPlaying)
                assertEquals("the hidden promoted player became audible before the surface swap", 0f, session.player.volume)
                assertTrue("the old surface was retired before the promoted slot attached", session.isRetiredVideoSurface(initialPlayer))
                assertTrue("the previous surface was not kept visible during promotion", session.isVideoSurfaceVisible(initialPlayer))
                assertFalse("the promoted sidecar became visible before its frame handoff", session.isVideoSurfaceVisible(session.player))
                val previousView = android.view.View(context)
                val nextView = android.view.View(context).apply { alpha = 0f }
                session.onPlaybackSurfaceCreated(initialPlayer, previousView)
                session.onPlaybackSurfaceCreated(session.player, nextView)
                session.onPlaybackSurfaceAttached(session.player, visible = false)
                assertTrue("the promoted player did not remain in playback after attachment", session.player.isPlaying)
                assertEquals("the promoted player became audible before its frame was presented", 0f, session.player.volume)
                session.onPlaybackSurfaceFramePresented(session.player)
                assertEquals("the old layer still covers the new picture", 0f, previousView.alpha)
                assertEquals("the promoted layer is transparent", 1f, nextView.alpha)
                session.onPlaybackSurfaceReleased(initialPlayer)
                session.onPlaybackSurfaceReleased(session.player)
                assertFalse("the previous surface stayed visible after promotion", session.isVideoSurfaceVisible(initialPlayer))
                assertTrue("the promoted sidecar did not become visible after its frame handoff", session.isVideoSurfaceVisible(session.player))
                assertTrue("the promoted player audio was not restored after its frame was presented", session.player.volume > 0f)
            }
            assertFalse("the player entered buffering after the next item was queued", bufferingAfterQueue.isNotEmpty())
        } finally {
            instrumentation.runOnMainSync {
                session.removePlaybackObserver(listener)
                session.release()
            }
            scope.cancel()
            app.library.clearHistory()
            PlayerPrefs.setAutoNext(context, oldAutoNext)
            app.settings.prefetchEnabled = oldPrefetch
        }
    }

    @Test
    fun disabledPrefetchStartsNextEpisodeImmediatelyAtEnd() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val settings = IdjApp.instance.settings
        TvFixture.install()
        val oldAutoNext = PlayerPrefs.getAutoNext(context)
        val oldPrefetch = settings.prefetchEnabled
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        lateinit var session: PlayerSession
        try {
            PlayerPrefs.setAutoNext(context, true)
            settings.prefetchEnabled = false
            instrumentation.runOnMainSync {
                session = PlayerSession(context, PlayerFixture.COLOR_BARS, 0, null, scope)
                session.start()
            }
            assertTrue(waitUntil(instrumentation, 15_000L) { session.player.isPlaying && session.player.duration > 0 })
            instrumentation.runOnMainSync { session.player.seekTo(session.player.duration) }
            assertTrue("waited for a disabled prefetch", waitUntil(instrumentation, 3_000L) { session.epIndex == 1 })
        } finally {
            instrumentation.runOnMainSync { session.release() }
            scope.cancel()
            PlayerPrefs.setAutoNext(context, oldAutoNext)
            settings.prefetchEnabled = oldPrefetch
        }
    }

    @Test
    fun timerExpiringDuringAutoAdvanceStaysPausedUntilManualResume() {
        verifyPauseDuringAutoAdvance { session ->
            // Put the one-minute deadline at the current instant without changing the device clock.
            session.setSleepAt(1, System.currentTimeMillis() - 60_000L)
        }
    }

    @Test
    fun backgroundPauseDuringAutoAdvanceStaysPausedUntilManualResume() {
        verifyPauseDuringAutoAdvance { session ->
            // PlayerScreen's ON_STOP path with background playback and PiP disabled.
            session.inForeground = { false }
            session.player.playWhenReady = false
            session.player.pause()
        }
    }

    @Test
    fun manualPauseDuringAutoAdvanceStaysPausedUntilManualResume() {
        verifyPauseDuringAutoAdvance { session -> session.togglePlay() }
    }

    private fun verifyPauseDuringAutoAdvance(pause: (PlayerSession) -> Unit) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val settings = IdjApp.instance.settings
        TvFixture.install()
        val oldAutoNext = PlayerPrefs.getAutoNext(context)
        val oldPrefetch = settings.prefetchEnabled
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        lateinit var session: PlayerSession
        try {
            PlayerPrefs.setAutoNext(context, true)
            settings.prefetchEnabled = true
            instrumentation.runOnMainSync {
                session = PlayerSession(context, PlayerFixture.COLOR_BARS, 0, null, scope)
                session.start()
            }
            assertTrue("fixture did not prepare both players", waitUntil(instrumentation, 15_000L) {
                session.player.isPlaying && session.player.duration > 0 && session.hasPreparedNextEpisode
            })
            val current = session.player
            lateinit var successor: androidx.media3.exoplayer.ExoPlayer
            instrumentation.runOnMainSync {
                // Keep the successor's media item, but withhold READY until the pause takes effect.
                successor = session.videoSurfacePlayers.single { it !== current }
                successor.stop()
                current.seekTo(current.duration)
            }
            assertTrue("session did not wait at the episode boundary", waitUntil(instrumentation, 5_000L) {
                current.playbackState == Player.STATE_ENDED && current.playWhenReady &&
                    session.epIndex == 0 && session.centerSuppressed
            })
            instrumentation.runOnMainSync { pause(session) }
            assertTrue("pause was not applied while waiting", waitUntil(instrumentation, 3_000L) {
                !current.playWhenReady && session.sleepMode == 0 && session.sleepEndMs == 0L
            })
            instrumentation.runOnMainSync { successor.prepare() }
            assertTrue("successor never became ready", waitUntil(instrumentation, 10_000L) {
                successor.playbackState == Player.STATE_READY
            })
            // Allow a pending transition poll to observe the READY state before resuming.
            assertFalse("late preparation overrode the pause", waitUntil(instrumentation, 250L) {
                session.epIndex != 0 || current.playWhenReady || successor.playWhenReady
            })
            instrumentation.runOnMainSync {
                session.inForeground = { true }
                session.syncPlayingState()
                session.togglePlay()
                session.onPlaybackSurfaceAttached(session.player)
                session.onPlaybackSurfaceFramePresented(session.player)
            }
            assertTrue("manual play did not resume on the prepared episode", waitUntil(instrumentation, 5_000L) {
                session.epIndex == 1 && session.player === successor && successor.isPlaying
            })
        } finally {
            instrumentation.runOnMainSync {
                session.onPlaybackSurfaceReleased(session.player)
                session.release()
            }
            scope.cancel()
            PlayerPrefs.setAutoNext(context, oldAutoNext)
            settings.prefetchEnabled = oldPrefetch
        }
    }

    @Test
    fun changingLinesDiscardsThePreviousLinesWarmPlayer() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val app = IdjApp.instance
        TvFixture.install()
        val series = TvFixture.seriesId(4)
        val oldLine = app.library.preferredLine(series)
        val oldPrefetch = app.settings.prefetchEnabled
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        lateinit var session: PlayerSession
        try {
            app.settings.prefetchEnabled = true
            instrumentation.runOnMainSync {
                session = PlayerSession(context, series, 1, null, scope)
                session.start()
            }
            assertTrue("main line did not warm its next episode", waitUntil(instrumentation, 15_000L) {
                session.hasPreparedNextEpisode
            })
            instrumentation.runOnMainSync {
                // The new line uses a single-player pipeline, then both surfaces become available.
                session.canUsePreparedNextPlayer = { false }
                session.selectLine(1)
            }
            assertTrue("backup line did not queue episode 49", waitUntil(instrumentation, 10_000L) {
                session.player.isPlaying && session.player.hasNextMediaItem()
            })
            instrumentation.runOnMainSync {
                session.canUsePreparedNextPlayer = { true }
                session.next()
                assertEquals("fixture-backup-49", session.episode?.vid)
                assertEquals("ep:1:1:fixture-backup-49", session.player.currentMediaItem?.mediaId)
            }
        } finally {
            instrumentation.runOnMainSync { session.release() }
            scope.cancel()
            app.library.setPreferredLine(series, oldLine)
            app.settings.prefetchEnabled = oldPrefetch
        }
    }

    @Test
    fun sleepAfterEpisodePausesOnlyOnceWithAQueuedSuccessor() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val app = IdjApp.instance
        TvFixture.install()
        val oldAutoNext = PlayerPrefs.getAutoNext(context)
        val oldPrefetch = app.settings.prefetchEnabled
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        lateinit var session: PlayerSession
        try {
            PlayerPrefs.setAutoNext(context, true)
            app.settings.prefetchEnabled = true
            instrumentation.runOnMainSync {
                session = PlayerSession(context, PlayerFixture.COLOR_BARS, 0, null, scope)
                session.canUsePreparedNextPlayer = { false }
                session.start()
            }
            val player = session.player
            assertTrue(waitUntil(instrumentation, 15_000L) {
                player.isPlaying && player.duration > 2_000L && player.hasNextMediaItem()
            })
            instrumentation.runOnMainSync {
                session.setSleep(-1)
                player.seekTo(player.duration - 1_500L)
            }
            assertTrue("the sleep timer did not pause", waitUntil(instrumentation, 8_000L) { !player.playWhenReady })
            instrumentation.runOnMainSync {
                assertEquals(0, session.epIndex)
                assertEquals("the one-shot timer stayed active", 0, session.sleepMode)
                session.next()
            }
            assertTrue("automatic prefetch did not resume", waitUntil(instrumentation, 8_000L) {
                session.epIndex == 1 && player.isPlaying && !player.pauseAtEndOfMediaItems && player.hasNextMediaItem()
            })
        } finally {
            instrumentation.runOnMainSync { session.release() }
            scope.cancel()
            PlayerPrefs.setAutoNext(context, oldAutoNext)
            app.settings.prefetchEnabled = oldPrefetch
        }
    }

    @Test
    fun seekingAfterAutomaticPlaylistTransitionKeepsKnownVideoAspect() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val app = IdjApp.instance
        TvFixture.install()
        val oldAutoNext = PlayerPrefs.getAutoNext(context)
        val oldPrefetch = app.settings.prefetchEnabled
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        lateinit var session: PlayerSession
        try {
            PlayerPrefs.setAutoNext(context, true)
            app.settings.prefetchEnabled = true
            instrumentation.runOnMainSync {
                session = PlayerSession(context, PlayerFixture.COLOR_BARS, 0, null, scope)
                session.canUsePreparedNextPlayer = { false }
                session.start()
            }
            compose.setContent {
                AndroidView(
                    factory = { viewContext -> PlayerView(viewContext).apply { useController = false; player = session.player } },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            val player = session.player
            assertTrue("fixture did not render the first episode", waitUntil(instrumentation, 15_000L) {
                session.firstFrame && player.isPlaying && session.currentVideoAspect > 1f && player.mediaItemCount == 2
            })
            instrumentation.runOnMainSync { player.setPlaybackSpeed(4f) }

            assertTrue("automatic playlist transition did not reach episode two", waitUntil(instrumentation, 20_000L) {
                session.epIndex == 1 && session.episode?.vid == "fixture-2" && player.isPlaying
            })
            instrumentation.runOnMainSync {
                session.seekTo(15_000L)
                assertTrue(
                    "seek after episode transition discarded the unchanged landscape video size " +
                        "(aspect=${session.currentVideoAspect}, rawAspect=${session.videoAspect}, playerSize=${player.videoSize})",
                    session.currentVideoAspect > 1f,
                )
                val mediaLandscape = detectedVideoLandscape(session.currentVideoAspect, portraitFallback = true)
                assertEquals(
                    "short-drama fallback overrode the current landscape episode after seeking",
                    ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
                    resolvePlayerOrientation(
                        locked = false,
                        manual = null,
                        lockPortraitAutoRotate = false,
                        followVideoOrientation = true,
                        mediaLandscape = mediaLandscape,
                    ),
                )
            }
        } finally {
            instrumentation.runOnMainSync { session.release() }
            scope.cancel()
            PlayerPrefs.setAutoNext(context, oldAutoNext)
            app.settings.prefetchEnabled = oldPrefetch
        }
    }

    @Test
    fun manualQueuedSelectionKeepsLandscapeAndClearsHandoff() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val settings = IdjApp.instance.settings
        TvFixture.install()
        val oldAutoNext = PlayerPrefs.getAutoNext(context)
        val oldPrefetch = settings.prefetchEnabled
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        lateinit var session: PlayerSession
        try {
            PlayerPrefs.setAutoNext(context, false)
            settings.prefetchEnabled = true
            instrumentation.runOnMainSync {
                session = PlayerSession(context, PlayerFixture.COLOR_BARS, 0, null, scope)
                // Enhancement uses this same-player route rather than promoting a sidecar.
                // No GPU effect is installed: this tests the handoff contract, not GPU support.
                session.canUsePreparedNextPlayer = { false }
                session.start()
            }
            compose.setContent {
                AndroidView(
                    factory = { viewContext -> PlayerView(viewContext).apply { useController = false; player = session.player } },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            val player = session.player
            assertTrue("fixture did not render and queue its successor", waitUntil(instrumentation, 15_000L) {
                session.firstFrame && player.isPlaying && session.currentVideoAspect > 1f && player.mediaItemCount == 2
            })
            val asset = java.io.File(context.cacheDir, PlayerFixture.videoAsset)
            EpisodeCache.cacheFirstFrame("fixture-2", asset.absolutePath, TvFixture.PRIMARY_LINE_ID)
            instrumentation.runOnMainSync {
                assertTrue("missing cached handoff frame", session.cachedFirstFrame(1) != null)
                session.select(1)
                assertEquals("manual selection did not reach the queued episode", 1, session.epIndex)
                assertTrue("selection unexpectedly replaced the active player", session.player === player)
                assertTrue("the unchanged video size lost its media binding", session.currentVideoAspect > 1f)
            }
            assertTrue("manual playlist selection left the handoff covering playback", waitUntil(instrumentation, 8_000L) {
                session.firstFrame && !session.episodeSwitching && session.handoff == null && player.isPlaying
            })
            var initialFrames = 0
            instrumentation.runOnMainSync {
                assertTrue("manual selection lost landscape after the first frame", session.currentVideoAspect > 1f)
                initialFrames = player.videoDecoderCounters?.apply { ensureUpdated() }?.renderedOutputBufferCount ?: 0
            }
            assertTrue("the next episode stopped rendering frames", waitUntil(instrumentation, 5_000L) {
                (player.videoDecoderCounters?.apply { ensureUpdated() }?.renderedOutputBufferCount ?: 0) > initialFrames + 3
            })
        } finally {
            instrumentation.runOnMainSync { session.release() }
            scope.cancel()
            PlayerPrefs.setAutoNext(context, oldAutoNext)
            settings.prefetchEnabled = oldPrefetch
        }
    }

    @Test
    fun manualEpisodeSelectionKeepsLandscapeUntilTheNewAspectIsKnown() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val app = IdjApp.instance
        TvFixture.install()
        val oldAutoNext = PlayerPrefs.getAutoNext(context)
        val oldPrefetch = app.settings.prefetchEnabled
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        lateinit var session: PlayerSession
        try {
            PlayerPrefs.setAutoNext(context, true)
            app.settings.prefetchEnabled = true
            instrumentation.runOnMainSync {
                session = PlayerSession(context, PlayerFixture.COLOR_BARS, 0, null, scope)
                session.canUsePreparedNextPlayer = { false }
                session.start()
            }
            compose.setContent {
                AndroidView(
                    factory = { viewContext -> PlayerView(viewContext).apply { useController = false; player = session.player } },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            val player = session.player
            assertTrue("fixture did not render the first episode", waitUntil(instrumentation, 15_000L) {
                session.firstFrame && player.isPlaying && session.currentVideoAspect > 1f
            })

            instrumentation.runOnMainSync {
                session.select(9)
                assertTrue("manual episode switch lost its loading state", session.episodeSwitching)
                assertTrue(
                    "automatic orientation was not deferred while the new video size was unknown",
                    shouldDeferOrientationForMediaSwitch(
                        followVideoOrientation = true,
                        switchingEpisode = session.episodeSwitching,
                        videoAspect = session.currentVideoAspect,
                    ),
                )
            }
            assertTrue("episode ten did not render after manual selection", waitUntil(instrumentation, 15_000L) {
                session.epIndex == 9 && session.firstFrame && session.currentVideoAspect > 1f
            })
        } finally {
            instrumentation.runOnMainSync { session.release() }
            scope.cancel()
            PlayerPrefs.setAutoNext(context, oldAutoNext)
            app.settings.prefetchEnabled = oldPrefetch
        }
    }

    @Test
    fun singlePlayerAutoNextKeepsQueueAndEpisodeInSync() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val app = IdjApp.instance
        TvFixture.install()
        val oldAutoNext = PlayerPrefs.getAutoNext(context)
        val oldPrefetch = app.settings.prefetchEnabled
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        lateinit var session: PlayerSession
        var continuousTransitions = 0
        var durationAtTransition = 0L
        try {
            PlayerPrefs.setAutoNext(context, true)
            app.settings.prefetchEnabled = true
            instrumentation.runOnMainSync {
                session = PlayerSession(context, PlayerFixture.COLOR_BARS, 0, null, scope)
                session.canUsePreparedNextPlayer = { false }
                session.start()
                // Observe the UI state in the transition callback, before polling can restore it.
                session.player.addListener(object : Player.Listener {
                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                        if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) return
                        durationAtTransition = session.clock.dur
                        if (session.firstFrame && !session.episodeSwitching && session.handoff == null && !session.shade) {
                            continuousTransitions++
                        }
                    }
                })
            }
            val player = session.player
            for (index in 1..2) {
                assertTrue("episode $index never queued its successor", waitUntil(instrumentation, 15_000L) {
                    session.firstFrame && player.isPlaying && player.duration > 2_000L && player.mediaItemCount == 2
                })
                val expectedVid = "fixture-${index + 1}"
                val asset = java.io.File(context.cacheDir, PlayerFixture.videoAsset)
                EpisodeCache.cacheFirstFrame(expectedVid, asset.absolutePath, TvFixture.PRIMARY_LINE_ID)
                instrumentation.runOnMainSync {
                    assertTrue("missing cached preview", session.cachedFirstFrame(index) != null)
                    // Seek within the current item and let Media3 cross the boundary itself.
                    player.seekTo(player.duration - 1_500L)
                }
                assertTrue("player never reached $expectedVid", waitUntil(instrumentation, 10_000L) {
                    player.currentMediaItem?.mediaId == "ep:0:$index:$expectedVid" && player.isPlaying
                })
                instrumentation.runOnMainSync {
                    assertTrue(session.player === player)
                    assertEquals(index, session.epIndex)
                    assertEquals(expectedVid, session.episode?.vid)
                    assertTrue(session.lastTransitionSeamless)
                    assertEquals(0, player.currentMediaItemIndex)
                    assertEquals("the duration reset at the boundary", player.duration, durationAtTransition)
                    assertEquals("the playing surface was covered or marked as loading", index, continuousTransitions)
                }
            }
        } finally {
            instrumentation.runOnMainSync { session.release() }
            scope.cancel()
            PlayerPrefs.setAutoNext(context, oldAutoNext)
            app.settings.prefetchEnabled = oldPrefetch
        }
    }

    @Test
    fun manualNextUsesThePreparedMediaItem() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val app = IdjApp.instance
        TvFixture.install()

        val oldAutoNext = PlayerPrefs.getAutoNext(context)
        val oldPrefetch = app.settings.prefetchEnabled
        PlayerPrefs.setAutoNext(context, false)
        app.settings.prefetchEnabled = true
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val sessionRef = AtomicReference<PlayerSession?>()
        val manualJumpStarted = AtomicBoolean(false)
        val manualBufferStartedAt = java.util.concurrent.atomic.AtomicLong(0L)
        val longestManualBufferMs = java.util.concurrent.atomic.AtomicLong(0L)
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (!manualJumpStarted.get()) return
                if (state == Player.STATE_BUFFERING) {
                    manualBufferStartedAt.compareAndSet(0L, SystemClock.elapsedRealtime())
                } else {
                    val startedAt = manualBufferStartedAt.getAndSet(0L)
                    if (startedAt > 0L) longestManualBufferMs.accumulateAndGet(SystemClock.elapsedRealtime() - startedAt, ::maxOf)
                }
            }

        }

        instrumentation.runOnMainSync {
            PlayerPrefs.setAutoNext(context, false)
            val session = PlayerSession(
                ctx = context,
                seriesId = TvFixture.seriesId(0),
                startEp = 1,
                queue = null,
                scope = scope,
                tvPlayback = true,
            )
            sessionRef.set(session)
            session.addPlaybackObserver(listener)
            session.start()
        }

        val session = sessionRef.get()!!
        try {
            assertTrue("fixture did not reach the first frame", waitUntil(instrumentation, 20_000L) {
                session.firstFrame && session.player.playbackState == Player.STATE_READY
            })
            instrumentation.runOnMainSync { session.player.setPlaybackSpeed(0.25f) }
            assertTrue("the following episode was not added to the playlist", waitUntil(instrumentation, 20_000L) {
                session.epIndex == 0 && session.hasPreparedNextEpisode
            })
            session.addPlaybackObserver(listener)
            instrumentation.runOnMainSync { manualJumpStarted.set(true); session.next() }
            assertTrue("manual next did not update the session", waitUntil(instrumentation, 5_000L) {
                session.onPlaybackSurfaceAttached(session.player)
                session.onPlaybackSurfaceFramePresented(session.player)
                session.epIndex == 1 && session.episode?.vid == "fixture-2" && session.player.isPlaying
            })
            val bufferStartedAt = manualBufferStartedAt.getAndSet(0L)
            if (bufferStartedAt > 0L) longestManualBufferMs.accumulateAndGet(SystemClock.elapsedRealtime() - bufferStartedAt, ::maxOf)
            assertTrue("manual next buffered for ${longestManualBufferMs.get()}ms", longestManualBufferMs.get() < 280L)
        } finally {
            instrumentation.runOnMainSync {
                session.removePlaybackObserver(listener)
                session.release()
            }
            scope.cancel()
            PlayerPrefs.setAutoNext(context, oldAutoNext)
            app.settings.prefetchEnabled = oldPrefetch
        }
    }

    @Test
    fun disablingAutoNextPausesAtThePreparedItemBoundary() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val app = IdjApp.instance
        TvFixture.install()

        val oldAutoNext = PlayerPrefs.getAutoNext(context)
        val oldPrefetch = app.settings.prefetchEnabled
        PlayerPrefs.setAutoNext(context, false)
        app.settings.prefetchEnabled = true
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val sessionRef = AtomicReference<PlayerSession?>()

        instrumentation.runOnMainSync {
            PlayerPrefs.setAutoNext(context, false)
            val session = PlayerSession(
                ctx = context,
                seriesId = TvFixture.seriesId(0),
                startEp = 1,
                queue = null,
                scope = scope,
                tvPlayback = true,
            )
            sessionRef.set(session)
            session.start()
        }

        val session = sessionRef.get()!!
        try {
            assertTrue("fixture did not reach the first frame", waitUntil(instrumentation, 20_000L) {
                session.firstFrame && session.player.playbackState == Player.STATE_READY
            })
            instrumentation.runOnMainSync { session.player.setPlaybackSpeed(0.25f) }
            assertTrue("the following episode was not added to the playlist", waitUntil(instrumentation, 20_000L) {
                session.epIndex == 0 && session.hasPreparedNextEpisode
            })
            assertTrue("pause-at-end was not enabled when auto next is off", waitUntil(instrumentation, 2_000L) {
                session.player.pauseAtEndOfMediaItems
            })
            instrumentation.runOnMainSync {
                session.player.setPlaybackSpeed(1f)
                session.player.seekTo(session.player.duration - 1_000L)
            }
            assertTrue("the current episode never paused", waitUntil(instrumentation, 8_000L) {
                !session.player.playWhenReady || session.player.playbackState == Player.STATE_ENDED
            })
            assertEquals("the player auto-started the next episode with auto next disabled", 0, session.epIndex)
            instrumentation.runOnMainSync { session.next() }
            assertTrue("the manually selected episode did not start", waitUntil(instrumentation, 5_000L) {
                session.onPlaybackSurfaceAttached(session.player)
                session.onPlaybackSurfaceFramePresented(session.player)
                session.epIndex == 1 && session.episode?.vid == "fixture-2" && session.player.isPlaying
            })
            instrumentation.runOnMainSync {
                session.canUsePreparedNextPlayer = { false }
                session.onPlaybackPipelineChanged()
            }
            assertTrue("episode 3 was not queued", waitUntil(instrumentation, 8_000L) {
                session.player.hasNextMediaItem() && session.player.duration > 1_000L
            })
            instrumentation.runOnMainSync { session.player.seekTo(session.player.duration - 1_000L) }
            assertTrue("manual advance lost the pause setting", waitUntil(instrumentation, 8_000L) {
                !session.player.playWhenReady || session.epIndex != 1
            })
            assertEquals("the promoted player ignored auto next being disabled", 1, session.epIndex)
        } finally {
            instrumentation.runOnMainSync {
                session.release()
            }
            scope.cancel()
            PlayerPrefs.setAutoNext(context, oldAutoNext)
            app.settings.prefetchEnabled = oldPrefetch
        }
    }

    private fun waitUntil(
        instrumentation: android.app.Instrumentation,
        timeoutMs: Long,
        predicate: () -> Boolean,
    ): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            var satisfied = false
            instrumentation.runOnMainSync { satisfied = predicate() }
            if (satisfied) return true
            SystemClock.sleep(50L)
        }
        return false
    }
}
