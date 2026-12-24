package app.iduanju.ui.player

import android.os.SystemClock
import android.util.Log
import androidx.media3.common.Player
import app.iduanju.BuildConfig
import java.util.concurrent.atomic.AtomicLong

/**
 * Debug-only timing trace for episode handoffs.
 *
 * The trace is intentionally isolated from playback state. Release builds return before doing
 * any formatting, and the event calls therefore do not alter the transition ordering.
 */
internal object TransitionTrace {
    private const val TAG = "IDJ-TRANSITION"
    private val sequence = AtomicLong()

    fun log(
        event: String,
        player: Player? = null,
        details: String = "",
    ) {
        if (!BuildConfig.DEBUG) return
        val playerId = player?.let { it.javaClass.simpleName + "@" + Integer.toHexString(System.identityHashCode(it)) } ?: "none"
        val state = player?.playbackState?.toString() ?: "-"
        val playing = player?.isPlaying?.toString() ?: "-"
        val position = player?.currentPosition?.toString() ?: "-"
        val buffered = player?.bufferedPosition?.toString() ?: "-"
        val suffix = details.takeIf { it.isNotBlank() }?.let { " " + it }.orEmpty()
        Log.d(
            TAG,
            "#" + sequence.incrementAndGet() + " t=" + SystemClock.elapsedRealtimeNanos() +
                " event=" + event + " player=" + playerId + " state=" + state +
                " playing=" + playing + " pos=" + position + " buffered=" + buffered + suffix,
        )
    }
}
