@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.iduanju.ui.player

import android.graphics.SurfaceTexture
import android.os.SystemClock
import android.view.Surface
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.filters.LargeTest
import androidx.media3.ui.PlayerView
import app.iduanju.R
import org.junit.Rule
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * A deterministic, local-network reproduction of the episode handoff race.
 *
 * The server deliberately throttles progressive MP4 responses.  This keeps the test independent of
 * internet availability while still exercising Media3's HTTP loader, extractor, decoder and video
 * surface.  The two MP4 assets are different quality/profile variants.  They are used as separate
 * episode URLs here because the production resolver supplies the already-selected URL to each
 * player.  An HLS/DASH test needs fragmented segment fixtures and remains a separate follow-up.
 *
 * The first test mirrors the current sidecar implementation: the next player is prepared without a
 * video surface, then its surface is attached at the handoff.  It proves that `STATE_READY` does not
 * imply a rendered video frame.  The second test attaches a hidden surface before preparation, which
 * is the control that removes the first-frame work from the visible handoff.
 */
@RunWith(AndroidJUnit4::class)
class PlayerNetworkTransitionHarnessTest {
    @get:Rule val compose = createComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun unboundSidecarCanBeReadyBeforeItRendersAnyVideoFrame() {
        withServer { server, lowQuality, highQuality ->
            val active = newPlayer()
            val sidecar = newPlayer()
            val activeSurface = newSurface()
            val sidecarSurface = newSurface()
            val readyAt = AtomicLong(0L)
            val activeFirstFrameAt = AtomicLong(0L)
            val firstFrameAt = AtomicLong(0L)
            val attachedAt = AtomicLong(0L)
            val videoSize = AtomicReference<Pair<Int, Int>?>(null)

            sidecar.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_READY) readyAt.compareAndSet(0L, SystemClock.elapsedRealtime())
                }

                override fun onRenderedFirstFrame() {
                    firstFrameAt.compareAndSet(0L, SystemClock.elapsedRealtime())
                }

                override fun onVideoSizeChanged(size: androidx.media3.common.VideoSize) {
                    if (size.width > 0 && size.height > 0) videoSize.set(size.width to size.height)
                }
            })
            active.addListener(object : Player.Listener {
                override fun onRenderedFirstFrame() {
                    activeFirstFrameAt.compareAndSet(0L, SystemClock.elapsedRealtime())
                }
            })

            try {
                instrumentation.runOnMainSync {
                    active.setVideoSurface(activeSurface.second)
                    active.setMediaItem(MediaItem.fromUri(server.url("/episode-1-low.mp4").toString()))
                    active.playWhenReady = true
                    active.prepare()

                    // Deliberately do not bind sidecarSurface yet.  This is the production race.
                    sidecar.setMediaItem(MediaItem.fromUri(server.url("/episode-2-high.mp4").toString()))
                    sidecar.playWhenReady = true
                    sidecar.prepare()
                }

                assertTrue("active player did not render its first frame", waitUntil(30_000L) { activeFirstFrameAt.get() != 0L })
                assertTrue("sidecar did not reach READY over delayed local HTTP", waitUntil(30_000L) {
                    readyAt.get() != 0L
                })
                assertEquals(
                    "STATE_READY must not be counted as a rendered sidecar frame",
                    0L,
                    firstFrameAt.get(),
                )

                val handoff = SystemClock.elapsedRealtime()
                attachedAt.set(handoff)
                instrumentation.runOnMainSync {
                    sidecar.setVideoSurface(sidecarSurface.second)
                    sidecar.playWhenReady = true
                    sidecar.play()
                }
                assertTrue("sidecar did not render after its surface was attached", waitUntil(15_000L) {
                    firstFrameAt.get() != 0L
                })

                val readyToAttach = attachedAt.get() - readyAt.get()
                val attachToFirstFrame = firstFrameAt.get() - attachedAt.get()
                android.util.Log.i(
                    "IDJ-NET-HARNESS",
                    "unbound sidecar readyToAttach=${readyToAttach}ms attachToFirstFrame=${attachToFirstFrame}ms size=${videoSize.get()} requests=${server.requestCount}",
                )
                assertTrue("first frame timestamp must be after surface attachment", firstFrameAt.get() >= attachedAt.get())
            } finally {
                release(active, sidecar, activeSurface, sidecarSurface)
            }
        }
    }

    @Test
    fun hiddenSurfaceSidecarRendersBeforeTheHandoff() {
        withServer { server, lowQuality, highQuality ->
            val active = newPlayer()
            val sidecar = newPlayer()
            val activeSurface = newSurface()
            val sidecarSurface = newSurface()
            val sidecarReadyAt = AtomicLong(0L)
            val sidecarFirstFrameAt = AtomicLong(0L)
            val activeFirstFrameAt = AtomicLong(0L)
            val videoSize = AtomicReference<Pair<Int, Int>?>(null)
            val handoffStarted = java.util.concurrent.atomic.AtomicBoolean(false)
            val bufferingAfterHandoff = AtomicInteger(0)

            sidecar.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_READY) sidecarReadyAt.compareAndSet(0L, SystemClock.elapsedRealtime())
                    if (handoffStarted.get() && state == Player.STATE_BUFFERING) bufferingAfterHandoff.incrementAndGet()
                }

                override fun onRenderedFirstFrame() {
                    sidecarFirstFrameAt.compareAndSet(0L, SystemClock.elapsedRealtime())
                    sidecar.pause()
                }

                override fun onVideoSizeChanged(size: androidx.media3.common.VideoSize) {
                    if (size.width > 0 && size.height > 0) videoSize.set(size.width to size.height)
                }

            })
            active.addListener(object : Player.Listener {
                override fun onRenderedFirstFrame() {
                    activeFirstFrameAt.compareAndSet(0L, SystemClock.elapsedRealtime())
                }
            })

            try {
                instrumentation.runOnMainSync {
                    active.setVideoSurface(activeSurface.second)
                    active.setMediaItem(MediaItem.fromUri(server.url("/episode-1-low.mp4").toString()))
                    active.playWhenReady = true
                    active.prepare()

                    // Control path: decode the next frame into a hidden surface while the current
                    // episode remains visible.  At handoff no first-frame decoder work is pending.
                    sidecar.setVideoSurface(sidecarSurface.second)
                    sidecar.setMediaItem(MediaItem.fromUri(server.url("/episode-2-high.mp4").toString()))
                    sidecar.setPlaybackSpeed(0.1f)
                    sidecar.playWhenReady = true
                    sidecar.prepare()
                }

                assertTrue("active player did not render its first frame", waitUntil(30_000L) { activeFirstFrameAt.get() != 0L })
                assertTrue("hidden sidecar did not render its first frame", waitUntil(30_000L) {
                    sidecarFirstFrameAt.get() != 0L
                })
                assertTrue("hidden sidecar should have reached READY before first frame", sidecarReadyAt.get() != 0L)
                val expectedWarmBufferMs = instrumentation.runOnMainSyncValue {
                    val durationMs = sidecar.duration.takeIf { it > 0L } ?: 3_000L
                    minOf(3_000L, (durationMs - 500L).coerceAtLeast(500L))
                }
                assertTrue("hidden sidecar did not build a useful buffer", waitUntil(12_000L) {
                    instrumentation.runOnMainSyncValue { sidecar.bufferedPosition - sidecar.currentPosition >= expectedWarmBufferMs }
                })
                val warmBufferMs = instrumentation.runOnMainSyncValue {
                    sidecar.bufferedPosition - sidecar.currentPosition
                }

                val handoff = SystemClock.elapsedRealtime()
                handoffStarted.set(true)
                // A production surface swap would happen here.  The frame already exists.
                instrumentation.runOnMainSync {
                    sidecar.playWhenReady = true
                    sidecar.play()
                }
                SystemClock.sleep(1_000L)
                val readyToFrame = sidecarFirstFrameAt.get() - sidecarReadyAt.get()
                val frameAgeAtHandoff = handoff - sidecarFirstFrameAt.get()
                android.util.Log.i(
                    "IDJ-NET-HARNESS",
                    "hidden sidecar readyToFrame=${readyToFrame}ms frameAgeAtHandoff=${frameAgeAtHandoff}ms warmBuffer=${warmBufferMs}ms size=${videoSize.get()} requests=${server.requestCount}",
                )
                assertTrue("hidden sidecar frame must exist before handoff", sidecarFirstFrameAt.get() <= handoff)
                assertEquals("the prebuffered sidecar entered BUFFERING at handoff", 0, bufferingAfterHandoff.get())
            } finally {
                release(active, sidecar, activeSurface, sidecarSurface)
            }
        }
    }

    @Test
    @LargeTest
    fun hiddenPlayerViewSidecarPromotesWithoutRebindingOrBuffering() {
        withServer { server, _, _ ->
            val active = newPlayer()
            val sidecar = newPlayer()
            val host = AtomicReference<FrameLayout?>()
            val activeView = AtomicReference<PlayerView?>()
            val sidecarView = AtomicReference<PlayerView?>()
            val activeFrameAt = AtomicLong(0L)
            val sidecarFrameAt = AtomicLong(0L)
            val handoffStarted = java.util.concurrent.atomic.AtomicBoolean(false)
            val bufferingAtHandoff = AtomicInteger(0)
            val sidecarSurfaceIdentity = AtomicReference<android.view.View?>()

            active.addListener(object : Player.Listener {
                override fun onRenderedFirstFrame() {
                    activeFrameAt.compareAndSet(0L, SystemClock.elapsedRealtime())
                }
            })
            sidecar.addListener(object : Player.Listener {
                override fun onRenderedFirstFrame() {
                    sidecarFrameAt.compareAndSet(0L, SystemClock.elapsedRealtime())
                    sidecar.pause()
                }

                override fun onPlaybackStateChanged(state: Int) {
                    if (handoffStarted.get() && state == Player.STATE_BUFFERING) bufferingAtHandoff.incrementAndGet()
                }
            })

            try {
                compose.setContent {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { context ->
                            FrameLayout(context).apply {
                                val inflater = android.view.LayoutInflater.from(context)
                                val current = inflater.inflate(R.layout.player_texture_view, null) as PlayerView
                                val next = inflater.inflate(R.layout.player_texture_view, null) as PlayerView
                                current.useController = false
                                next.useController = false
                                current.player = active
                                next.player = sidecar
                                sidecar.volume = 0f
                                next.alpha = 0f
                                addView(current, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                                addView(next, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                                host.set(this)
                                activeView.set(current)
                                sidecarView.set(next)
                                sidecarSurfaceIdentity.set(next.videoSurfaceView)
                            }
                        },
                    )
                }
                compose.waitForIdle()

                instrumentation.runOnMainSync {
                    active.setMediaItem(MediaItem.fromUri(server.url("/episode-1-low.mp4").toString()))
                    sidecar.setMediaItem(MediaItem.fromUri(server.url("/episode-2-high.mp4").toString()))
                    active.playWhenReady = true
                    sidecar.playWhenReady = true
                    active.prepare()
                    sidecar.prepare()
                }
                assertTrue("visible PlayerView did not render", waitUntil(30_000L) { activeFrameAt.get() != 0L })
                assertTrue("hidden PlayerView did not render its sidecar", waitUntil(30_000L) { sidecarFrameAt.get() != 0L })
                assertTrue("sidecar surface changed before promotion", sidecarSurfaceIdentity.get() === sidecarView.get()?.videoSurfaceView)

                val targetBufferMs = 3_000L
                assertTrue("hidden PlayerView sidecar did not build its buffer", waitUntil(12_000L) {
                    instrumentation.runOnMainSyncValue { sidecar.bufferedPosition - sidecar.currentPosition >= targetBufferMs }
                })
                val handoffAt = SystemClock.elapsedRealtime()
                handoffStarted.set(true)
                instrumentation.runOnMainSync {
                    activeView.get()!!.alpha = 0f
                    sidecarView.get()!!.alpha = 1f
                    sidecar.playWhenReady = true
                    sidecar.play()
                }
                SystemClock.sleep(1_000L)

                assertTrue("promoted sidecar was not playing", instrumentation.runOnMainSyncValue { sidecar.isPlaying })
                assertTrue("promoted sidecar Surface was rebound", sidecarSurfaceIdentity.get() === sidecarView.get()?.videoSurfaceView)
                assertEquals("promotion triggered a buffering transition", 0, bufferingAtHandoff.get())
                android.util.Log.i(
                    "IDJ-NET-HARNESS",
                    "playerView promotion frameAge=${handoffAt - sidecarFrameAt.get()}ms buffer=${instrumentation.runOnMainSyncValue { sidecar.bufferedPosition - sidecar.currentPosition }}ms requests=${server.requestCount}",
                )
            } finally {
                instrumentation.runOnMainSync {
                    activeView.get()?.player = null
                    sidecarView.get()?.player = null
                    active.release()
                    sidecar.release()
                }
                compose.waitForIdle()
            }
        }
    }

    private fun newPlayer(): ExoPlayer = ExoPlayer.Builder(context).build()

    private fun newSurface(): Pair<SurfaceTexture, Surface> {
        val texture = SurfaceTexture(0)
        texture.setDefaultBufferSize(640, 360)
        return texture to Surface(texture)
    }

    private fun release(
        active: ExoPlayer,
        sidecar: ExoPlayer,
        activeSurface: Pair<SurfaceTexture, Surface>,
        sidecarSurface: Pair<SurfaceTexture, Surface>,
    ) {
        instrumentation.runOnMainSync {
            active.release()
            sidecar.release()
        }
        activeSurface.second.release()
        activeSurface.first.release()
        sidecarSurface.second.release()
        sidecarSurface.first.release()
    }

    private fun waitUntil(timeoutMs: Long, predicate: () -> Boolean): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (predicate()) return true
            SystemClock.sleep(25L)
        }
        return predicate()
    }

    private fun <T> android.app.Instrumentation.runOnMainSyncValue(
        block: () -> T,
    ): T {
        var result: T? = null
        runOnMainSync { result = block() }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    private fun <T> withServer(block: (MockWebServer, ByteArray, ByteArray) -> T): T {
        val lowQuality = context.assets.open("player_tail_moov.mp4").use { it.readBytes() }
        val highQuality = context.assets.open("player_landscape_baseline.mp4").use { it.readBytes() }
        val server = MockWebServer()
        val requests = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests.incrementAndGet()
                val path = request.path?.substringBefore('?').orEmpty()
                val body = when (path) {
                    "/episode-1-low.mp4" -> lowQuality
                    "/episode-2-high.mp4" -> highQuality
                    else -> return MockResponse().setResponseCode(404)
                }
                return MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "video/mp4")
                    .setHeadersDelay(120L, TimeUnit.MILLISECONDS)
                    .setBodyDelay(80L, TimeUnit.MILLISECONDS)
                    .setBody(Buffer().write(body))
                    // Keep the extractor/decoder on a real HTTP stream for the handoff race.
                    .throttleBody(128 * 1024L, 100L, TimeUnit.MILLISECONDS)
            }
        }
        server.start()
        return try {
            block(server, lowQuality, highQuality)
        } finally {
            server.shutdown()
        }
    }
}
