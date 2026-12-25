@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.iduanju.ui.player

import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.exoplayer.ExoPlayer
import app.iduanju.core.playback.HlsMedia
import app.iduanju.core.playback.LongVideoPrefetcher
import app.iduanju.core.playback.Mp4Chunks
import app.iduanju.core.playback.PrefetchSettings
import app.iduanju.core.playback.PrefetchUnit
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Request
import okhttp3.Response

/**
 * U17: drives the long-video byte-budget prefetcher for one playing item.
 *
 * Units come from the media playlist (HLS) or from 2 MB chunks of a progressive MP4; the core
 * [LongVideoPrefetcher] decides which units to fetch so the bytes ahead of the playhead reach the
 * budget. Each unit is written into [LongVideoCache] with `CacheWriter`, so the player — which reads
 * long videos through that same cache — serves prefetched segments from disk instead of the network.
 *
 * Deliberately not a loopback proxy (iOS `LocalHLSProxy`): Android has no proxy in the playback
 * path, and ExoPlayer's `CacheDataSource` already reads through a `SimpleCache`. The iOS
 * `SegmentFeed` (streaming a partially-downloaded segment) is likewise omitted: a unit is only
 * served complete, and a partially cached span is continued from upstream by the player.
 */
internal class LongVideoPrefetchDriver(
    private val player: ExoPlayer,
    private val playable: Playable,
    private val budgetBytes: Long,
) {
    private data class LoadedUnits(val units: List<PrefetchUnit>, val totalBytes: Long? = null)
    private var prefetchJob: Job? = null

    @Synchronized
    fun start(scope: CoroutineScope) {
        stop()
        prefetchJob = scope.launch(Dispatchers.IO) {
            val media = try {
                loadUnits()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return@launch
            } ?: return@launch
            ensureActive()
            if (media.units.isEmpty()) return@launch
            val engine = LongVideoPrefetcher(
                budgetBytes = budgetBytes,
                headers = PlayerHttp.safe(playable.headers),
                scope = this,
                fetch = { unit, headers -> fetchUnit(unit, headers) },
                isLowStorage = { usableSpace() < PrefetchSettings.LOW_STORAGE_BYTES },
                onLowStorage = { android.util.Log.i("IDJ", "long-video prefetch paused: low storage") },
            )
            try {
                // setUnits starts downloads immediately. Position the first batch at the resume point.
                engine.setPaused(true)
                engine.setUnits(media.units)
                engine.setPosition(currentAxisPosition(media.totalBytes))
                engine.setPaused(false)
                while (isActive) {
                    delay(1_000)
                    engine.setPosition(currentAxisPosition(media.totalBytes))
                }
            } finally {
                engine.stop()
            }
        }
    }

    @Synchronized
    fun stop() {
        prefetchJob?.cancel()
        prefetchJob = null
    }

    /** Current playhead on the units' axis: seconds for HLS, bytes for MP4 chunks. */
    private suspend fun currentAxisPosition(totalBytes: Long?): Double =
        withContext(Dispatchers.Main.immediate) {
            if (totalBytes == null) return@withContext player.currentPosition / 1000.0
            val duration = player.duration
            if (duration <= 0) return@withContext 0.0
            player.currentPosition.toDouble() / duration * totalBytes
        }

    private fun usableSpace(): Long =
        runCatching { android.os.Environment.getDataDirectory().usableSpace }.getOrDefault(Long.MAX_VALUE)

    /** HLS: media-playlist units. MP4: 2 MB chunks over the whole file. Null when not prefetchable. */
    private suspend fun loadUnits(): LoadedUnits? {
        if (playable.hls) return loadHlsUnits()?.let { LoadedUnits(it) }
        if (playable.kind != MediaKind.Progressive) return null
        val total = contentLength() ?: return null
        return LoadedUnits(Mp4Chunks.units(playable.uri, total), total)
    }

    private suspend fun loadHlsUnits(): List<PrefetchUnit>? {
        val text: String
        val base: String
        if (playable.uri.startsWith("/")) {
            // Ad-stripped local playlist (EpisodeCache.localPlaylist): HLSLocal already absolutized
            // every segment URL, so the base only matters for a stray relative line.
            val f = File(playable.uri)
            if (!f.isFile || f.length() > 2_000_000L) return null
            text = f.readText()
            base = "https://localhost/"
        } else {
            val client = PlayerHttp.quick(playable.lan, 15_000, playable.uri)
            val req = Request.Builder().url(playable.uri)
                .apply { PlayerHttp.safe(playable.headers).forEach { (k, v) -> header(k, v) } }.build()
            text = client.newCall(req).readResponse { resp ->
                if (resp.isSuccessful) PlayerHttp.playlist(resp) else null
            } ?: return null
            base = playable.uri
        }
        // Sliding-window live playlists change under us; prefetching them is pointless.
        if ("#EXT-X-ENDLIST" !in text && "#EXT-X-PLAYLIST-TYPE:VOD" !in text) return null
        return HlsMedia.parse(text, base)
    }

    /** Run on the driver's IO worker and close the socket if the player switches items mid-read. */
    private suspend fun <T> Call.readResponse(read: (Response) -> T): T =
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { cancel() }
            continuation.resumeWith(runCatching { execute().use(read) })
        }

    /** Total bytes of the MP4: `Range: bytes=0-0` first, then a HEAD `Content-Length`. */
    private suspend fun contentLength(): Long? {
        val headers = PlayerHttp.safe(playable.headers)
        val client = PlayerHttp.quick(playable.lan, 8_000, playable.uri)
        val total = try {
            val rangeReq = Request.Builder().url(playable.uri)
                .apply { headers.forEach { (k, v) -> header(k, v) } }
                .header("Range", "bytes=0-0").build()
            client.newCall(rangeReq).readResponse { resp ->
                resp.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull()?.takeIf { it > 0 }
            }
        } catch (_: IOException) {
            null
        }
        if (total != null) return total
        val headReq = Request.Builder().url(playable.uri)
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .head().build()
        return client.newCall(headReq).readResponse { resp ->
            resp.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0 }
        }
    }

    /** Downloads one unit into the long-video cache; returns the bytes now held for it. */
    private suspend fun fetchUnit(unit: PrefetchUnit, headers: Map<String, String>): Int {
        val cache = LongVideoCache.get() ?: throw IOException("prefetch cache unavailable")
        val spec = DataSpec.Builder().setUri(unit.url)
            .setPosition(unit.range?.first ?: 0L)
            .setLength(unit.range?.let { it.last - it.first + 1 } ?: C.LENGTH_UNSET.toLong())
            .build()
        val upstream = PlayerSources.http(headers, playable.lan, unit.url)
        val source = CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(upstream).createDataSource()
        var bytes = 0L
        val listener = object : CacheWriter.ProgressListener {
            override fun onProgress(requestLength: Long, bytesCached: Long, newBytesCached: Long) {
                bytes = bytesCached
            }
        }
        runInterruptible { CacheWriter(source, spec, null, listener).cache() }
        return bytes.toInt()
    }
}
