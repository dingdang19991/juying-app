package app.iduanju.ui.player

import app.iduanju.IdjApp
import app.iduanju.core.hongguo.HGEpisode
import app.iduanju.core.hongguo.HGResolvedVideo
import app.iduanju.core.hongguo.HGStream
import app.iduanju.core.hongguo.HGStreamKind
import app.iduanju.core.hongguo.HGSubtitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * A ready-to-open episode: a decrypted local file, a decrypting stream (`idjcenc://`), a local playlist or a direct
 * address. [kind] null = let the player infer it.
 */
data class Playable(
    val uri: String, val quality: String?, val codec: String, val encrypted: Boolean, val hls: Boolean = false,
    val headers: Map<String, String> = emptyMap(), val note: String? = null,
    val kind: MediaKind? = null, val subtitles: List<HGSubtitle> = emptyList(), val live: Boolean = false,
    /** [kind] came from the response, not from the address. */
    val sniffed: Boolean = false,
    /** May lead into the local network. */
    val lan: Boolean = true,
)

/**
 * Resolving, opening and warming up episodes.
 *
 * - [resolve] keeps the provider's answer for a few minutes (signed addresses expire), so 画质 / 线路 switches and the
 *   next episode start without another round trip;
 * - [open] turns one stream into a [Playable]: ad-stripped local playlist for VOD HLS, decrypt-while-downloading for
 *   CENC, the address itself otherwise;
 * - [warm] prepares the next episode (resolve + first bytes), [preload] downloads an encrypted one completely.
 */
object EpisodeCache {
    private const val RESOLVE_TTL_MS = 3 * 60_000L
    private const val WARM_BYTES = 1_500_000L
    private const val CENC_WARM_BYTES = 2_000_000L
    private const val FIRST_FRAME_CACHE_KB = 12 * 1024

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val firstFrameLock = Mutex()
    private class Stamped<T>(val value: T, val at: Long = System.currentTimeMillis()) {
        fun fresh(ttl: Long) = System.currentTimeMillis() - at < ttl
    }
    private val resolved = ConcurrentHashMap<String, Stamped<HGResolvedVideo>>()
    private class Resolving(val cacheId: String, val task: Deferred<HGResolvedVideo>)
    private val resolving = ConcurrentHashMap<String, Resolving>()
    private val inflight = ConcurrentHashMap<String, Deferred<Playable>>()
    private val ready = ConcurrentHashMap<String, Stamped<Playable>>()
    /** Decrypted episodes on disk by vid, so a re-watch needs no network at all. */
    private val disk = ConcurrentHashMap<String, File>()
    @Volatile private var indexed = false
    @Volatile private var clearing = false
    private val firstFrames = object : android.util.LruCache<String, android.graphics.Bitmap>(FIRST_FRAME_CACHE_KB) {
        override fun sizeOf(key: String, value: android.graphics.Bitmap): Int =
            maxOf(1, value.allocationByteCount / 1024)
    }
    private val done = MutableSharedFlow<String>(extraBufferCapacity = 8)

    /** vids whose encrypted file is now complete on disk (seek thumbnails can be read from it). */
    val completed: SharedFlow<String> get() = done

    /** Where the app's own playlists and decrypted episodes live. */
    val folder: String by lazy { dir().canonicalPath + File.separator }
    private val directory get() = File(IdjApp.instance.cacheDir, "hg-play")
    private fun dir(): File = directory.apply { mkdirs() }
    private val unsafeFileChar = Regex("[^A-Za-z0-9_-]")

    /** Long ids keep a readable head and a hash, so cache filenames stay short and distinct. */
    private fun safeName(vid: String) = vid.replace(unsafeFileChar, "_").let { if (it.length <= 80) it else it.take(47) + "-" + md5(vid) }
    private fun safePart(s: String?) = s.orEmpty().replace(unsafeFileChar, "").take(24).ifEmpty { "q" }
    internal fun md5(s: String): String = java.security.MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    internal fun cacheId(vid: String, scope: String = ""): String =
        if (scope.isBlank()) vid else "$vid-${md5(scope).take(12)}"

    private fun key(ep: HGEpisode, scope: String = "") = cacheId(ep.vid, scope) + "|" + (ep.media?.hashCode() ?: 0)

    // ── lookup ──────────────────────────────────────────────────────────────────────────────────────────

    internal enum class ClearResult { Cleared, InUse, Incomplete }

    /** Run on IO. New lookups skip old paths while the directory is being cleared. */
    @Synchronized internal fun clearPlaybackCache(): ClearResult = synchronized(MediaHeadCache) {
        clearing = true
        try {
            // Keep new head writers out until both caches have been checked and cleared.
            if (PlayerSession.hasActiveSession || inflight.isNotEmpty() || resolving.isNotEmpty() ||
                MediaHeadCache.hasWriters || !CencStore.clearIfIdle()
            ) return@synchronized ClearResult.InUse
            PlayerNextDrama.clearPreparedStreams()
            ready.clear()
            resolved.clear()
            disk.clear()
            indexed = false
            val episodesCleared = runCatching { directory.deleteRecursively() }
                .onFailure { android.util.Log.w("IDJ", "episode cache cleanup failed", it) }.getOrDefault(false)
            synchronized(firstFrames) { firstFrames.evictAll() }
            val headsCleared = runCatching { MediaHeadCache.clear() }
                .onFailure { android.util.Log.w("IDJ", "media head cleanup failed", it) }.getOrDefault(false)
            if (episodesCleared && headsCleared) ClearResult.Cleared else ClearResult.Incomplete
        } finally {
            clearing = false
        }
    }

    /** Off the main thread, once: what earlier sessions left on disk. */
    @Synchronized fun index() {
        if (indexed) return
        indexed = true
        val now = System.currentTimeMillis()
        dir().listFiles()?.forEach { f ->
            when {
                f.name.endsWith(".part") && now - f.lastModified() > 10 * 60_000L -> f.delete()
                f.name.endsWith(".mp4") && f.length() > 0 -> disk[f.name.substringBefore('.')] = f
                f.name.endsWith(".m3u8") && now - f.lastModified() > 24 * 3600_000L -> f.delete()
            }
        }
    }

    /** Zero-latency lookup: a complete local file, or something opened a moment ago. */
    fun peek(vid: String, cacheScope: String = ""): Playable? {
        if (clearing) return null
        val id = cacheId(vid, cacheScope)
        ready[id]?.let { hit ->
            val p = hit.value
            if (p.uri.startsWith("/")) {
                if ((!p.hls || hit.fresh(RESOLVE_TTL_MS)) && File(p.uri).length() > 0) return p
                ready.remove(id, hit)
            } else if (p.uri.startsWith("$CENC_SCHEME://")) {
                val cencId = p.uri.removePrefix("$CENC_SCHEME://")
                val cf = CencStore.get(cencId)
                when {
                    cf == null || cf.isClosed -> ready.remove(id)
                    cf.complete && cf.target.length() > 0 -> {
                        val local = Playable(cf.target.absolutePath, p.quality, p.codec, true, subtitles = p.subtitles)
                        ready[id] = Stamped(local)
                        return local
                    }
                    cf.isFailed || !hit.fresh(RESOLVE_TTL_MS) -> {
                        ready.remove(id)
                        CencStore.remove(cencId)
                    }
                    else -> return p
                }
            } else if (hit.fresh(RESOLVE_TTL_MS)) return p else ready.remove(id)
        }
        val fileKey = safeName(id)
        val f = disk[fileKey] ?: return null
        if (f.length() <= 0) { disk.remove(fileKey); return null }
        val parts = f.name.removeSuffix(".mp4").split('.')
        return Playable(f.absolutePath, parts.getOrNull(1)?.takeIf { it != "q" }, parts.getOrNull(2).orEmpty(), true)
    }

    /** The streams of an episode that was already resolved and is still valid. */
    fun peekResolved(ep: HGEpisode, cacheScope: String = ""): HGResolvedVideo? =
        resolved[key(ep, cacheScope)]?.takeIf { it.fresh(RESOLVE_TTL_MS) }?.value

    /** Decoded first video frame, for instant swipe-back and next-episode previews. */
    fun peekFirstFrame(vid: String, cacheScope: String = ""): android.graphics.Bitmap? =
        synchronized(firstFrames) { firstFrames.get(cacheId(vid, cacheScope)) }

    private fun warmFirstFrame(id: String, file: File) {
        scope.launch {
            // Do not accumulate speculative work behind a paused player or a series of quick skips.
            withTimeoutOrNull(12_000L) {
                firstFrameLock.withLock {
                    withContext(Dispatchers.Main.immediate) {
                        while (!PlayerSession.canWarmEpisodeFrame()) delay(250L)
                    }
                    if (file.isFile) cacheFirstFrame(id, file.absolutePath)
                }
            }
        }
    }

    /** Extract and cache frame 0 from a local video file off the main thread. */
    fun cacheFirstFrame(vid: String, localPath: String, cacheScope: String = "") {
        val id = cacheId(vid, cacheScope)
        if (!localPath.startsWith("/")) return
        synchronized(firstFrames) { if (firstFrames.get(id) != null) return }
        val r = android.media.MediaMetadataRetriever()
        try {
            r.setDataSource(localPath)
            val bmp = if (android.os.Build.VERSION.SDK_INT >= 27) {
                r.getScaledFrameAtTime(0L, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 720, 1280)
            } else {
                r.getFrameAtTime(0L, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { frame ->
                    val scale = minOf(1f, 720f / frame.width, 1280f / frame.height)
                    if (scale >= 1f) frame else {
                        android.graphics.Bitmap.createScaledBitmap(
                            frame,
                            (frame.width * scale).toInt().coerceAtLeast(1),
                            (frame.height * scale).toInt().coerceAtLeast(1),
                            true,
                        ).also { if (it !== frame) frame.recycle() }
                    }
                }
            }
            if (bmp != null) synchronized(firstFrames) {
                if (!clearing && File(localPath).isFile) firstFrames.put(id, bmp)
            }
        } catch (_: Throwable) {
        } finally {
            runCatching { r.release() }
        }
    }

    // ── resolve / open ──────────────────────────────────────────────────────────────────────────────────

    fun resolve(ep: HGEpisode, force: Boolean = false, cacheScope: String = ""): Deferred<HGResolvedVideo> = synchronized(resolving) {
        val k = key(ep, cacheScope)
        if (force) {
            resolved.remove(k)
            resolving.remove(k)?.task?.cancel()
        } else {
            peekResolved(ep, cacheScope)?.let { return@synchronized CompletableDeferred(it) }
        }
        resolving[k]?.task?.takeIf { it.isActive } ?: scope.async(start = CoroutineStart.LAZY) {
            val r = app.iduanju.data.Catalog.resolve(ep, force)
            r.also { if (it.streams.isNotEmpty()) resolved[k] = Stamped(it) }
        }.also { task ->
            val entry = Resolving(cacheId(ep.vid, cacheScope), task)
            resolving[k] = entry
            task.invokeOnCompletion { resolving.remove(k, entry) }
            task.start()
        }
    }

    /** Cancel superseded in-flight episode resolutions when switching away. */
    fun abandon(keepCacheId: String?) {
        resolving.values.filter { it.cacheId != keepCacheId }.forEach { it.task.cancel() }
    }

    /** [live] streams are always played from their own address: a rewritten playlist would be a snapshot. */
    suspend fun open(vid: String, s: HGStream, live: Boolean = false, forceSniff: Boolean = false, onStatus: (String) -> Unit = {}, cacheScope: String = ""): Playable = withContext(Dispatchers.IO) {
        val id = cacheId(vid, cacheScope)
        if (s.key.isNotEmpty() && s.kind == HGStreamKind.mp4Cenc) return@withContext openCenc(id, s)
        var kind = if (forceSniff) null else MediaKinds.guess(s.url, s.format, s.kind)
        val sniffed = kind == null
        if (kind == null) kind = try { runInterruptible { MediaKinds.sniff(s.url, s.headers, s.lan, if (live) 3_000 else 4_000) } } catch (e: CancellationException) { throw e } catch (e: Exception) {
            android.util.Log.i("IDJ", "sniff failed: ${e.javaClass.simpleName}"); MediaKind.Progressive
        }
        if (kind == MediaKind.Hls && !live) {
            onStatus("解析播放列表…")
            localPlaylist(id, s)?.let { return@withContext it.copy(sniffed = sniffed) }
        }
        Playable(s.url, s.quality, s.codec, false, hls = kind == MediaKind.Hls, headers = s.headers, kind = kind, subtitles = s.subtitles, live = live, sniffed = sniffed, lan = s.lan)
    }

    private fun hexToBytes(hex: String): ByteArray? {
        val clean = hex.trim()
        if (clean.length % 2 != 0 || clean.isEmpty()) return null
        return runCatching {
            ByteArray(clean.length / 2) { i -> clean.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
        }.getOrNull()
    }

    /**
     * iOS serves the ad-stripped playlist from its loopback proxy; here it is written to a local file. Null when there
     * is nothing to strip or the playlist must stay as it is (live, separate audio renditions): play the address itself.
     */
    private fun localPlaylist(cacheId: String, s: HGStream): Playable? {
        val hasInline = !s.hlsManifest.isNullOrBlank()
        val hasHlsKey = s.key.isNotEmpty() && s.kind == HGStreamKind.hls
        if (!hasInline && !hasHlsKey && !app.iduanju.core.hls.HLSAdFilter.enabled) return null
        val headers = PlayerHttp.safe(s.headers)
        var renditions = false
        val prep = try {
            app.iduanju.core.hls.HLSLocal.prepare(s.url) { u ->
                if (hasInline && u == s.url) {
                    s.hlsManifest!!
                } else {
                    PlayerHttp.quick(s.lan, 5_000).newCall(Request.Builder().url(u).apply { headers.forEach { (k, v) -> header(k, v) } }.build()).execute().use { resp ->
                        if (!resp.isSuccessful) throw java.io.IOException("播放列表 HTTP ${resp.code}")
                        PlayerHttp.playlist(resp).also { if (Regex("#EXT-X-MEDIA:[^\\n]*TYPE=AUDIO[^\\n]*URI=").containsMatchIn(it)) renditions = true }
                    }
                }
            }
        } catch (e: Exception) { android.util.Log.i("IDJ", "playlist prepare failed: ${e.message}"); return null }
        var text = prep.text
        if (renditions || !text.trimStart('\uFEFF').startsWith("#EXTM3U")) return null
        if (!hasInline && "#EXT-X-ENDLIST" !in text && "#EXT-X-PLAYLIST-TYPE:VOD" !in text) return null
        val keyBytes = if (hasHlsKey) hexToBytes(s.key)?.takeIf { it.size == 16 } else null
        val name = safeName(cacheId) + "-" + md5(s.url).take(8)
        val kf = File(directory, "$name.key")
        if (keyBytes != null) {
            val keyUri = android.net.Uri.fromFile(kf).toString()
            text = text.lines().joinToString("\n") { line ->
                if (line.trim().uppercase().startsWith("#EXT-X-KEY:")) {
                    line.replace(Regex("""URI\s*=\s*"[^"]+"""", RegexOption.IGNORE_CASE), """URI="$keyUri"""")
                } else line
            }
        }
        val f = synchronized(this) {
            val playlist = File(dir(), "$name.m3u8")
            if (keyBytes != null) kf.writeBytes(keyBytes)
            playlist.writeText(text)
            playlist
        }
        val note = if (prep.removed > 0) "已去广告 ${prep.removed} 段 · ${prep.removedSeconds.toInt()}s" else null
        return Playable(f.absolutePath, s.quality, s.codec, false, hls = true, headers = s.headers, note = note, kind = MediaKind.Hls, subtitles = s.subtitles, lan = s.lan)
    }

    @Synchronized private fun openCenc(cacheId: String, s: HGStream): Playable {
        val f = File(dir(), "${safeName(cacheId)}.${safePart(s.quality)}.${safePart(s.codec)}.mp4")
        if (f.length() > 0) return Playable(f.absolutePath, s.quality, s.codec, true, subtitles = s.subtitles)
        val id = md5(f.name)
        val urls = listOfNotNull(s.url, s.backupURL?.takeIf { it.isNotBlank() && it != s.url })
        CencStore.open(id, urls) {
            CencFile(id, urls, mapOf("User-Agent" to "com.phoenix.read/73932"), s.key, f) { file ->
                disk[safeName(cacheId)] = file
                ready[cacheId] = Stamped(Playable(file.absolutePath, s.quality, s.codec, true, subtitles = s.subtitles))
                trim(file)
                done.tryEmit(cacheId)
                warmFirstFrame(cacheId, file)
            }
        }
        return Playable("$CENC_SCHEME://$id", s.quality, s.codec, true, kind = MediaKind.Progressive, subtitles = s.subtitles)
    }

    /** Remembers what the player opened, so coming back to the episode is instant. */
    fun remember(vid: String, p: Playable, cacheScope: String = "") {
        if (!p.live) ready[cacheId(vid, cacheScope)] = Stamped(p)
    }
    fun forget(ep: HGEpisode, cacheScope: String = "") {
        val id = cacheId(ep.vid, cacheScope)
        val prev = ready.remove(id)?.value
        if (prev != null && prev.uri.startsWith("$CENC_SCHEME://")) {
            CencStore.remove(prev.uri.removePrefix("$CENC_SCHEME://"))
        }
        resolved.remove(key(ep, cacheScope))
        synchronized(inflight) {
            val stale = inflight.keys.filter { it.startsWith("$id|") }
            stale.forEach { key -> inflight.remove(key)?.cancel() }
        }
        synchronized(resolving) { resolving.remove(key(ep, cacheScope))?.task?.cancel() }
    }

    /** A cached file that does not play: download it again next time. */
    fun discard(ep: HGEpisode, path: String, cacheScope: String = "") {
        val id = cacheId(ep.vid, cacheScope)
        forget(ep, cacheScope)
        disk.remove(safeName(id))
        scope.launch { runCatching { File(path).takeIf { it.parentFile == dir() }?.delete() } }
    }

    // ── warm-up ─────────────────────────────────────────────────────────────────────────────────────────

    /** Resolve + best stream + open, shared by everyone asking for the same episode. */
    fun get(ep: HGEpisode, prefer: String? = null, cacheScope: String = ""): Deferred<Playable> =
        get(ep, prefer, cacheScope, deferCencHead = false)

    private fun get(ep: HGEpisode, prefer: String?, cacheScope: String, deferCencHead: Boolean): Deferred<Playable> = synchronized(inflight) {
        val id = cacheId(ep.vid, cacheScope)
        val requestId = "$id|${prefer.orEmpty()}"
        peek(ep.vid, cacheScope)?.takeIf { prefer == null || it.quality == prefer }?.let { return@synchronized CompletableDeferred(it) }
        inflight[requestId]?.takeIf { it.isActive } ?: scope.async(start = CoroutineStart.LAZY) {
            val r = resolve(ep, cacheScope = cacheScope).await()
            val s = DecoderCaps.pick(r.streams, prefer) ?: throw Exception(r.err ?: "无可用流")
            open(ep.vid, s, cacheScope = cacheScope).also { p ->
                remember(ep.vid, p, cacheScope)
                if (p.uri.startsWith("$CENC_SCHEME://")) {
                    if (!deferCencHead) warmCencHead(p)
                } else if (p.uri.startsWith("/") && !p.hls) warmFirstFrame(id, File(p.uri))
            }
        }.also { task ->
            inflight[requestId] = task
            task.invokeOnCompletion { inflight.remove(requestId, task) }
            task.start()
        }
    }

    internal fun warmCencHead(p: Playable) {
        CencStore.get(p.uri.removePrefix("$CENC_SCHEME://"))?.prefetch(CENC_WARM_BYTES)
    }

    /** A queued stream can resolve immediately and start its speculative download separately. */
    suspend fun warm(ep: HGEpisode, prefer: String? = null, cacheScope: String = "", deferCencHead: Boolean = false) {
        val p = try { get(ep, prefer, cacheScope, deferCencHead).await() } catch (e: CancellationException) { throw e } catch (e: Exception) { return }
        val ctx = IdjApp.instance
        when {
            p.live || p.uri.startsWith("$CENC_SCHEME://") -> Unit
            p.hls && p.uri.startsWith("/") -> firstSegments(p.uri).forEach { MediaHeadCache.warm(ctx, it, p.headers, 0L) }
            p.kind == MediaKind.Progressive -> MediaHeadCache.warm(ctx, p.uri, p.headers, WARM_BYTES)
        }
    }

    /** [warm], then the whole file for encrypted episodes (short dramas are small; the swipe preview needs a frame). */
    suspend fun preload(ep: HGEpisode, prefer: String? = null, cacheScope: String = "") {
        warm(ep, prefer, cacheScope)
        val p = peek(ep.vid, cacheScope) ?: return
        when {
            p.uri.startsWith("$CENC_SCHEME://") -> CencStore.get(p.uri.removePrefix("$CENC_SCHEME://"))?.prefetch(Long.MAX_VALUE)
            p.hls && p.uri.startsWith("/") -> allSegments(p.uri).forEach { MediaHeadCache.warm(IdjApp.instance, it, p.headers, 0L) }
            p.kind == MediaKind.Progressive && !p.hls && p.uri.startsWith("http", true) ->
                MediaHeadCache.warm(IdjApp.instance, p.uri, p.headers, 0L)
        }
    }

    /** init segment + the first media segment of a local playlist. */
    private fun firstSegments(path: String): List<String> = runCatching {
        val out = ArrayList<String>(3)
        File(path).useLines { lines ->
            for (l in lines) {
                val t = l.trim()
                if (t.startsWith("#EXT-X-MAP:") || t.startsWith("#EXT-X-KEY:")) Regex("URI=\"([^\"]+)\"").find(t)?.let { out.add(it.groupValues[1]) }
                else if (t.startsWith("#EXT-X-BYTERANGE")) return@useLines
                else if (t.isNotEmpty() && !t.startsWith("#")) { out.add(t); return@useLines }
            }
        }
        out.filter { it.startsWith("http", true) }
    }.getOrDefault(emptyList())

    private fun allSegments(path: String): List<String> = runCatching {
        val out = LinkedHashSet<String>()
        File(path).useLines { lines ->
            for (line in lines) {
                val value = line.trim()
                when {
                    value.startsWith("#EXT-X-MAP:") || value.startsWith("#EXT-X-KEY:") ->
                        Regex("URI=\"([^\"]+)\"").find(value)?.groupValues?.get(1)?.let(out::add)
                    value.startsWith("#") || value.isEmpty() || value.startsWith("#EXT-X-STREAM-INF:") -> Unit
                    else -> out.add(value)
                }
            }
        }
        out.filter { it.startsWith("http", true) }
    }.getOrDefault(emptyList())

    /** Preserve the file returned to the player even when it alone exceeds the budget. */
    private fun trim(keep: File) {
        val files = dir().listFiles()?.filter { it != keep && !it.name.endsWith(".part") }?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() } + keep.length()
        val budget = IdjApp.instance.settings.playbackCacheMB.toLong() shl 20
        for (f in files) {
            if (total < budget) break
            total -= f.length()
            if (f.delete()) disk.remove(f.name.substringBefore('.'), f)
        }
    }
}
