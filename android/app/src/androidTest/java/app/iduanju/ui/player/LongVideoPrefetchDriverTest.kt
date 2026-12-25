@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.iduanju.ui.player

import android.os.Looper
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.lang.reflect.Proxy
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LongVideoPrefetchDriverTest {
    private val reads = Channel<String>(Channel.UNLIMITED)
    private val player = Proxy.newProxyInstance(
        ExoPlayer::class.java.classLoader, arrayOf(ExoPlayer::class.java),
    ) { _, method, _ ->
        check(Looper.myLooper() == Looper.getMainLooper()) { "${method.name} called off main" }
        reads.trySend(method.name)
        when (method.name) {
            "getDuration" -> 60_000L
            "getCurrentPosition" -> 30_000L
            else -> error("Unexpected player call ${method.name}")
        }
    } as ExoPlayer

    @Test
    fun mp4ReadsDurationAndPositionOnMainAtStartAndOnPoll() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 0-0/4194304"))
            val media = Playable(server.url("/video.mp4").toString(), null, "", false, kind = MediaKind.Progressive)
            // Disable downloads so this test also runs on devices below the free-space floor.
            val driver = LongVideoPrefetchDriver(player, media, budgetBytes = 0)
            withTimeout(5_000) {
                driver.start(this)
                try {
                    repeat(2) {
                        assertEquals("getDuration", reads.receive())
                        assertEquals("getCurrentPosition", reads.receive())
                    }
                } finally {
                    driver.stop()
                }
            }
        }
    }

    @Test
    fun stopCancelsPendingPlaylistBeforePlayerAccess() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val media = Playable(server.url("/video.m3u8").toString(), null, "", false, hls = true)
            val driver = LongVideoPrefetchDriver(player, media, budgetBytes = 1_048_576)
            // This scope must finish with all children before the 15-second playlist timeout.
            withTimeout(5_000) {
                driver.start(this)
                try {
                    assertEquals("/video.m3u8", server.takeRequest(3, TimeUnit.SECONDS)?.path)
                } finally {
                    driver.stop()
                }
            }
            assertTrue(reads.tryReceive().isFailure)
        }
    }
}
