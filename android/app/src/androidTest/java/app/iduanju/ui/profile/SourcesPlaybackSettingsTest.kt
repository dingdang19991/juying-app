package app.iduanju.ui.profile

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.iduanju.ui.player.PlayerPrefs
import app.iduanju.ui.theme.IdjTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SourcesPlaybackSettingsTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val preferences get() = context.getSharedPreferences("idj_player_prefs", Context.MODE_PRIVATE)
    private val key = "follow_video_orientation"
    private val followSwitch = hasText("跟随视频横竖屏") and hasClickAction()
    private var hadValue = false
    private var originalValue = true

    @get:Rule(order = 0)
    val savedPreference = object : ExternalResource() {
        override fun before() {
            hadValue = preferences.contains(key)
            originalValue = preferences.getBoolean(key, true)
            check(preferences.edit().remove(key).commit())
        }

        override fun after() {
            val editor = preferences.edit()
            if (hadValue) editor.putBoolean(key, originalValue) else editor.remove(key)
            check(editor.commit())
        }
    }

    @get:Rule(order = 1)
    val ui = createComposeRule()

    @Test
    fun followVideoOrientationDefaultsOnPersistsAndAppearsInPlaybackExperience() {
        assumeTrue("This setting is phone-only", context.resources.configuration.smallestScreenWidthDp < 600)
        assertTrue(PlayerPrefs.getFollowVideoOrientation(context))
        ui.setContent { IdjTheme(dark = true) { SourcesScreen(onBack = {}) } }

        ui.onNode(followSwitch).performScrollTo().assertIsDisplayed().assertIsOn()
        ui.onNode(followSwitch).performClick().assertIsOff()
        ui.runOnIdle { assertFalse(PlayerPrefs.getFollowVideoOrientation(context)) }
        ui.onNode(followSwitch).performClick().assertIsOn()
        ui.runOnIdle { assertTrue(PlayerPrefs.getFollowVideoOrientation(context)) }
    }

    @Test
    fun playbackGroupsAppearInRecommendedOrder() {
        ui.setContent { IdjTheme(dark = true) { SourcesScreen(onBack = {}) } }
        val isPhone = context.resources.configuration.smallestScreenWidthDp < 600
        if (isPhone) ui.onNode(followSwitch).performScrollTo()
        else ui.onNodeWithText("播放体验").performScrollTo()

        // Read every bound after the same scroll; scrolling the switch changes all root coordinates.
        val experience = ui.onNodeWithText("播放体验").assertIsDisplayed().getUnclippedBoundsInRoot()
        val controls = ui.onNodeWithText("播放控制").getUnclippedBoundsInRoot()
        val cache = ui.onNodeWithText("缓存与预加载").getUnclippedBoundsInRoot()

        assertTrue("Playback experience must come before controls", experience.top < controls.top)
        assertTrue("Playback controls must come before cache settings", controls.top < cache.top)

        if (isPhone) {
            val follow = ui.onNode(followSwitch).getUnclippedBoundsInRoot()
            assertTrue("Follow-video orientation belongs in the first group", experience.top <= follow.top && follow.bottom <= controls.top)
        }
    }
}
