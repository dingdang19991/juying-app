package app.iduanju.tv

import android.view.KeyEvent as NativeKeyEvent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.iduanju.debug.TvFixture
import app.iduanju.ui.player.PlayerFixture
import app.iduanju.ui.player.PlayerSession
import app.iduanju.ui.tv.components.LocalTvOverlayHost
import app.iduanju.ui.tv.components.TvListRow
import app.iduanju.ui.tv.components.TvMenuOption
import app.iduanju.ui.tv.components.TvOverlayHost
import app.iduanju.ui.tv.components.TvOverlayLayer
import app.iduanju.ui.tv.components.TvOverlaySpec
import app.iduanju.ui.tv.focus.LocalTvRegistry
import app.iduanju.ui.tv.focus.TvFocusRegistry
import app.iduanju.ui.tv.focus.TvKeyDispatcher
import app.iduanju.ui.tv.focus.TvKeyHooks
import app.iduanju.ui.tv.player.QUALITY_MENU_FOCUS_KEY
import app.iduanju.ui.tv.player.TvPlayerMenu
import app.iduanju.ui.tv.player.TvPlayerPanels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TvPlayerMenuTest {
    @get:Rule val ui = createComposeRule()
    private val registry = TvFocusRegistry()
    private val host = TvOverlayHost(registry)
    private val dispatcher = TvKeyDispatcher(registry, TvKeyHooks(), { host.top?.onKey }, { false })

    @Test
    fun remoteUsesLoadedOptionsAndRetainsMovedKeyAcrossReorder() {
        var selected = ""
        val options = mutableStateOf(listOf(TvMenuOption("quality:none", "自动") { selected = "placeholder" }))
        show(TvOverlaySpec("画质", autofocusKey = QUALITY_MENU_FOCUS_KEY, animateTransitions = false) {
            TvPlayerMenu(QUALITY_MENU_FOCUS_KEY, options.value)
        })
        ui.onNodeWithTag(QUALITY_MENU_FOCUS_KEY).assertIsFocused()
        val hd = TvMenuOption("quality:hd", "高清", isSelected = true) { selected = "hd" }
        val sd = TvMenuOption("quality:sd", "标清") { selected = "sd" }
        ui.runOnIdle { options.value = listOf(sd, hd) }
        press(NativeKeyEvent.KEYCODE_DPAD_UP)
        ui.runOnIdle { options.value = listOf(hd, sd.copy(onSelect = { selected = "updated" })) }
        press(NativeKeyEvent.KEYCODE_DPAD_CENTER)
        ui.runOnIdle { assertEquals("updated", selected) }
    }

    @Test
    fun backAndOkReturnToTheRowThatOpenedTheSubmenu() {
        val pageZones = registry.zoneMemory
        var selections = 0
        show(TvOverlaySpec("弹幕设置", autofocusKey = "tv-dm:font", animateTransitions = false) {
            TvListRow("tv-dm:font", "字号", {})
            TvListRow("tv-dm:speed", "速度", {
                host.menu("弹幕速度", null, listOf(TvMenuOption("speed", "正常", isSelected = true) { selections++ }))
            })
        })
        ui.onNodeWithTag("tv-dm:font").assertIsFocused()
        press(NativeKeyEvent.KEYCODE_DPAD_DOWN)
        for (key in listOf(NativeKeyEvent.KEYCODE_BACK, NativeKeyEvent.KEYCODE_DPAD_CENTER)) {
            ui.onNodeWithTag("tv-dm:speed").assertIsFocused()
            press(NativeKeyEvent.KEYCODE_DPAD_CENTER)
            ui.onNodeWithTag("menu:speed").assertIsFocused()
            press(key)
            ui.onNodeWithTag("tv-dm:speed").assertIsFocused()
        }
        press(NativeKeyEvent.KEYCODE_BACK)
        ui.runOnIdle {
            assertEquals(1, selections)
            assertSame(pageZones, registry.zoneMemory)
        }
    }

    @Test
    fun openEpisodePanelUpdatesPlayingMarkerWithoutMovingRemoteFocus() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val session = ui.runOnUiThread {
            PlayerSession(
                ctx = context,
                seriesId = PlayerFixture.COLOR_BARS,
                startEp = 0,
                queue = null,
                scope = scope,
                startLineId = TvFixture.PRIMARY_LINE_ID,
                tvPlayback = true,
            )
        }
        try {
            ui.runOnUiThread {
                session.start()
                session.player.pause()
                TvPlayerPanels(host, session).episodes()
            }
            show()
            val first = ui.onNodeWithTag("player-ep:ep:1")
            val second = ui.onNodeWithTag("player-ep:ep:2")
            first.assertIsFocused().assertIsSelected()
            second.assertIsNotSelected()
            ui.runOnIdle { session.next() }
            first.assertIsFocused().assertIsNotSelected()
            second.assertIsSelected()
        } finally {
            ui.runOnUiThread { session.release() }
            scope.cancel()
        }
    }

    private fun show(spec: TvOverlaySpec? = null) {
        if (spec != null) host.open(spec)
        ui.setContent {
            CompositionLocalProvider(LocalTvRegistry provides registry, LocalTvOverlayHost provides host) {
                TvOverlayLayer(host)
            }
        }
    }

    private fun press(code: Int) = ui.runOnIdle {
        for (action in listOf(NativeKeyEvent.ACTION_DOWN, NativeKeyEvent.ACTION_UP)) {
            val event = KeyEvent(NativeKeyEvent(action, code))
            assertTrue(dispatcher.preview(event) { host.closeTop() })
        }
    }
}
