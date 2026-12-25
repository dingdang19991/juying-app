@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.iduanju.ui.player

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.iduanju.IdjApp
import app.iduanju.core.hls.HLSAdFilter
import app.iduanju.core.hongguo.HGStream
import app.iduanju.core.hongguo.HGStreamKind
import app.iduanju.ui.player.EpisodeCache.ClearResult
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlaybackCacheTest {
    @Test
    fun localPlaylistUsesPeakRateAndKeepsRemoteMasterForSeparateAudio() = runBlocking<Unit> {
        val variants = "#EXT-X-STREAM-INF:AVERAGE-BANDWIDTH=1200,BANDWIDTH=5000\nhigh/index.m3u8\n" +
            "#EXT-X-STREAM-INF:AVERAGE-BANDWIDTH=2000,BANDWIDTH=3000\nlow/index.m3u8"
        val media = "#EXTM3U\n#EXTINF:5,\npart.ts\n#EXT-X-ENDLIST"
        val audio = """#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="main",NAME="main",URI="audio.m3u8""""
        val enabled = HLSAdFilter.enabled
        try {
            HLSAdFilter.enabled = true
            MockWebServer().use { server ->
                server.enqueue(MockResponse().setBody("#EXTM3U\n$variants"))
                server.enqueue(MockResponse().setBody(media))
                val stream = HGStream("qa", null, server.url("/master.m3u8").toString(), kind = HGStreamKind.hls)
                val local = EpisodeCache.open("peak-${System.nanoTime()}", stream)
                assertTrue(local.uri.startsWith("/"))
                val playlist = File(local.uri)
                try {
                    assertTrue(playlist.readText().contains(server.url("/high/part.ts").toString()))
                } finally {
                    playlist.delete()
                }
                server.enqueue(MockResponse().setBody("#EXTM3U\n$audio\n" + variants.replace("INF:", "INF:AUDIO=\"main\",")))
                server.enqueue(MockResponse().setBody(media))
                val remote = EpisodeCache.open("audio-${System.nanoTime()}", stream)
                assertEquals(stream.url, remote.uri)
            }
        } finally {
            HLSAdFilter.enabled = enabled
        }
    }

    @Test
    fun longVideoWriterPreventsClearUntilReleasedAndCacheReopens() = runBlocking<Unit> {
        val app = IdjApp.instance
        assumeTrue(app.packageName.startsWith("app.juying.android.legadoport"))
        val episode = File.createTempFile("keep", ".m3u8", File(app.cacheDir, "hg-play").apply { mkdirs() })
        try {
            episode.writeText("keep")
            LongVideoCache.withWriter { cache ->
                cache.checkInitialization()
                assertEquals(ClearResult.InUse, LongVideoCache.clear())
                cache.checkInitialization()
            }
            assertEquals(ClearResult.Cleared, LongVideoCache.clear())
            assertFalse(File(app.cacheDir, "long-prefetch").exists())
            assertEquals("keep", episode.readText())
            checkNotNull(LongVideoCache.get()).checkInitialization()
            assertEquals(0L, LongVideoCache.totalBytes())
        } finally {
            episode.delete()
        }
    }

    @Test
    fun thumbnailsUseBufferedBytesWithoutFetchingTheRestOfTheEpisode() = runBlocking {
        assumeTrue(android.os.Build.VERSION.SDK_INT >= 23)
        val app = IdjApp.instance
        val video = app.assets.open("player_landscape_baseline.mp4").use { it.readBytes() }
        val target = File(app.cacheDir, "preview-${System.nanoTime()}.mp4")
        val extractor = SeekPreviewExtractor()
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(okio.Buffer().write(video)))
            val file = CencFile("preview", listOf(server.url("/video.mp4").toString()), emptyMap(), "0".repeat(32), target) {}
            try {
                file.prefetch(video.size / 2L)
                assertEquals(video.size.toLong(), file.length())
                kotlinx.coroutines.withTimeout(10_000L) {
                    while (!file.canClear) kotlinx.coroutines.delay(50)
                }
                assertFalse(file.complete)
                extractor.setPartialSource(file)
                assertNotNull(extractor.frameAt(1_000L))
                assertNotNull(extractor.cached(1_000L))
                assertEquals(-1, file.readCached(video.size - 1L, ByteArray(1), 0, 1))
                assertEquals(1, server.requestCount)
                assertFalse(target.exists())
                extractor.setSource(null)
                assertNull(extractor.cached(1_000L))
            } finally {
                extractor.release()
                file.shutdown()
                target.delete()
            }
        }
    }

    @Test
    fun clearWhileWarmingThenRetryPreservesLongVideoCache() = runBlocking {
        val app = IdjApp.instance
        assumeTrue(app.packageName.startsWith("app.juying.android.legadoport"))
        val episode = File.createTempFile("episode", ".m3u8", File(app.cacheDir, "hg-play").apply { mkdirs() })
        val longVideo = File.createTempFile("keep", ".tmp", File(app.cacheDir, "long-prefetch").apply { mkdirs() })
        val heads = checkNotNull(MediaHeadCache.get())
        heads.checkInitialization()
        val orphan = File.createTempFile("unindexed", ".v3.exo", File(app.cacheDir, "media-head"))
        try {
            episode.writeText("#EXTM3U")
            longVideo.writeText("keep")
            orphan.writeText("span")
            val playable = Playable(episode.absolutePath, null, "", false, hls = true)
            EpisodeCache.remember(episode.name, playable)

            MockWebServer().use { server ->
                val release = CountDownLatch(1)
                server.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        release.await(10, TimeUnit.SECONDS)
                        return MockResponse().setBody("head")
                    }
                }
                val url = server.url("/head.mp4").toString()
                val writer = launch(Dispatchers.IO) { MediaHeadCache.warm(app, url, emptyMap(), 4L) }
                try {
                    assertEquals("/head.mp4", server.takeRequest(5, TimeUnit.SECONDS)?.path)
                    assertEquals(ClearResult.InUse, EpisodeCache.clearPlaybackCache())
                    assertEquals(playable, EpisodeCache.peek(episode.name))
                    assertTrue(episode.exists())
                } finally {
                    release.countDown()
                    writer.join()
                }
                assertTrue(heads.isCached(url, 0L, 4L))
            }

            assertEquals(ClearResult.Cleared, EpisodeCache.clearPlaybackCache())
            assertEquals(0L, heads.cacheSpace)
            assertFalse(orphan.exists())
            assertFalse(episode.exists())
            assertNull(EpisodeCache.peek(episode.name))
            assertEquals("keep", longVideo.readText())
            assertEquals(ClearResult.Cleared, EpisodeCache.clearPlaybackCache())
        } finally {
            episode.delete()
            longVideo.delete()
            orphan.delete()
        }
    }
}
