package app.iduanju.ui.player

import android.content.Context
import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.iduanju.IdjApp
import app.iduanju.debug.TvFixture
import app.iduanju.ui.components.LocalLayoutMetrics
import app.iduanju.ui.theme.IdjTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class PlayerEnhancementRemovalTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val preferences get() = context.getSharedPreferences("idj_player_prefs", Context.MODE_PRIVATE)
    private var savedValues: Map<String, Any?> = emptyMap()
    private var oldPrefetch = false

    @get:Rule(order = 0)
    val savedPreferences = object : ExternalResource() {
        override fun before() {
            savedValues = preferences.all.filterKeys { it == "enhance_level" || it == "sdr_to_hdr" }
            oldPrefetch = IdjApp.instance.settings.prefetchEnabled
            IdjApp.instance.settings.prefetchEnabled = false
            check(preferences.edit().putInt("enhance_level", 2).putBoolean("sdr_to_hdr", false).commit())
            TvFixture.install()
        }

        override fun after() {
            val editor = preferences.edit().remove("enhance_level").remove("sdr_to_hdr")
            savedValues.forEach { (key, value) ->
                when (value) {
                    is Int -> editor.putInt(key, value)
                    is Boolean -> editor.putBoolean(key, value)
                }
            }
            check(editor.commit())
            IdjApp.instance.settings.prefetchEnabled = oldPrefetch
        }
    }

    @get:Rule(order = 1)
    val compose = createComposeRule()

    @Test
    fun playerSettingsAndBadgesOmitSuperResolutionButKeepHdrControl() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        lateinit var session: PlayerSession
        lateinit var ui: PlayerUi
        lateinit var enhance: EnhanceState
        lateinit var nextDrama: NextDramaController
        instrumentation.runOnMainSync {
            session = PlayerSession(context, PlayerFixture.COLOR_BARS, 0, null, scope)
            ui = PlayerUi(context).apply { panel = PlayerPanel.More }
            enhance = EnhanceState(context, session)
            nextDrama = NextDramaController(context, session)
        }
        try {
            compose.setContent {
                IdjTheme(dark = true) {
                    val dims = PlayerDimens(LocalLayoutMetrics.current)
                    Box(Modifier.fillMaxSize()) {
                        TopBar(session, ui, enhance, dims, "", true, false, { 1f }, {}, {})
                        PanelHost(session, ui, enhance, nextDrama, dims, false, null, {}, {})
                    }
                }
            }
            compose.onNodeWithText("SDR 转 HDR (逆色调映射)").performScrollTo().assertIsDisplayed()
            compose.onAllNodesWithText("AI 超分", substring = true).assertCountEquals(0)
            compose.runOnIdle { assertFalse("AI removal changed the separate SDR→HDR preference", PlayerPrefs.getSdrToHdr(context)) }
        } finally {
            instrumentation.runOnMainSync { session.release() }
            scope.cancel()
        }
    }

    @Test
    fun legacySuperResolutionSettingDoesNotActivateGpuProcessing() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val playbackError = AtomicReference<PlaybackException?>()
        lateinit var session: PlayerSession
        lateinit var enhance: EnhanceState
        instrumentation.runOnMainSync {
            session = PlayerSession(context, PlayerFixture.COLOR_BARS, 0, null, scope)
            enhance = EnhanceState(context, session)
            session.beforePrepare = { enhance.install() }
            session.player.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) { playbackError.set(error) }
            })
        }
        try {
            compose.setContent {
                AndroidView(
                    factory = { viewContext -> PlayerView(viewContext).apply { useController = false; player = session.player } },
                    onRelease = { it.player = null },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            instrumentation.runOnMainSync { session.start() }
            assertTrue("legacy preference prevented direct playback from starting", waitUntil(15_000L) {
                playbackError.get() != null || (session.firstFrame && session.player.isPlaying)
            })
            instrumentation.runOnMainSync {
                assertNull("a removed super-resolution setting still activated the GPU pipeline", playbackError.get())
                assertTrue("the fixture did not render through the direct playback path", session.firstFrame)
                assertEquals("a removed super-resolution setting still processed frames", 0L, enhance.effect.framesProcessed)
            }
        } finally {
            instrumentation.runOnMainSync { session.release() }
            scope.cancel()
        }
    }

    private fun waitUntil(timeoutMs: Long, predicate: () -> Boolean): Boolean {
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
