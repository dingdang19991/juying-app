package app.iduanju.ui.profile

import android.content.Context
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.iduanju.ui.player.PlayerPrefs
import app.iduanju.ui.theme.IdjTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SourcesPictureInPictureTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val preferences get() = context.getSharedPreferences("idj_player_prefs", Context.MODE_PRIVATE)
    private val key = "picture_in_picture"
    private var hadPreference = false
    private var originalPreference = false
    private val pipSwitch = hasText("画中画模式") and hasClickAction()

    @get:Rule(order = 0)
    val preference = object : ExternalResource() {
        override fun before() {
            hadPreference = preferences.contains(key)
            originalPreference = preferences.getBoolean(key, false)
            check(preferences.edit().remove(key).commit())
        }

        override fun after() {
            val editor = preferences.edit()
            if (hadPreference) editor.putBoolean(key, originalPreference) else editor.remove(key)
            check(editor.commit())
        }
    }

    @get:Rule(order = 1)
    val ui = createComposeRule()

    @Test
    fun freshPreferenceIsOffInPlaybackExperience() {
        assertFalse(PlayerPrefs.getPictureInPicture(context))
        ui.setContent { IdjTheme(dark = true) { SourcesScreen(onBack = {}) } }

        ui.onNode(pipSwitch).performScrollTo().assertIsDisplayed().assertIsOff()
        val experience = ui.onNodeWithText("播放体验").getUnclippedBoundsInRoot()
        val pip = ui.onNode(pipSwitch).getUnclippedBoundsInRoot()
        val controls = ui.onNodeWithText("播放控制").getUnclippedBoundsInRoot()
        assertTrue("PiP must remain in the playback-experience group", experience.top <= pip.top && pip.bottom <= controls.top)
    }

    @Test
    fun switchPersistsOptInAndOptOutWhenSettingsReopen() {
        var showSources by mutableStateOf(true)
        ui.setContent {
            IdjTheme(dark = true) {
                if (showSources) SourcesScreen(onBack = {}) else Text("片源管理已关闭")
            }
        }

        ui.onNode(pipSwitch).performScrollTo().assertIsOff().performClick().assertIsOn()
        ui.runOnIdle {
            assertTrue(PlayerPrefs.getPictureInPicture(context))
            showSources = false
        }
        ui.onNodeWithText("片源管理已关闭").assertIsDisplayed()
        ui.runOnIdle { showSources = true }
        ui.onNode(pipSwitch).performScrollTo().assertIsOn().performClick().assertIsOff()
        ui.runOnIdle {
            assertFalse(PlayerPrefs.getPictureInPicture(context))
            showSources = false
        }
        ui.onNodeWithText("片源管理已关闭").assertIsDisplayed()
        ui.runOnIdle { showSources = true }
        ui.onNode(pipSwitch).performScrollTo().assertIsOff()
    }
}
