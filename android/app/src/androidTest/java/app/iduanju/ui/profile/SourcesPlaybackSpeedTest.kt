package app.iduanju.ui.profile

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.iduanju.ui.player.PlayerPrefs
import app.iduanju.ui.theme.IdjTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SourcesPlaybackSpeedTest {
    @get:Rule
    val ui = createComposeRule()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private var originalSpeed = 1f

    @Before
    fun savePreference() {
        originalSpeed = PlayerPrefs.getSpeed(context)
        PlayerPrefs.setSpeed(context, 1f)
    }

    @After
    fun restorePreference() {
        PlayerPrefs.setSpeed(context, originalSpeed)
    }

    @Test
    fun everySpeedCanBeSelectedWithoutCrashing() {
        ui.setContent {
            IdjTheme(dark = true) { SourcesScreen(onBack = {}) }
        }

        val options = listOf(
            "0.75×" to 0.75f,
            "1.0×" to 1.0f,
            "1.25×" to 1.25f,
            "1.5×" to 1.5f,
            "2.0×" to 2.0f,
            "3.0×" to 3.0f,
        )
        options.forEach { (label, speed) ->
            ui.onNode(hasText(label) and hasClickAction()).performScrollTo().performClick()
            ui.runOnIdle { assertEquals(speed, PlayerPrefs.getSpeed(context), 0f) }
        }
    }

    @Test
    fun threeTimesPersistsWhenSourceSettingsReopenAndCanBeChangedBack() {
        var showSources by mutableStateOf(true)
        ui.setContent {
            IdjTheme(dark = true) {
                if (showSources) SourcesScreen(onBack = {}) else Text("已离开片源管理")
            }
        }

        val threeTimes = hasText("3.0×") and hasClickAction()
        ui.onNode(threeTimes).performScrollTo().performClick()
        ui.runOnIdle {
            assertEquals(3f, PlayerPrefs.getSpeed(context), 0f)
            showSources = false
        }
        ui.onAllNodesWithText("3.0×").assertCountEquals(0)
        ui.runOnIdle { showSources = true }

        ui.onNode(threeTimes).performScrollTo().assertIsDisplayed()
        // Both the selected option and the preference summary must show the saved speed.
        ui.onAllNodesWithText("3.0×").assertCountEquals(2)
        ui.onNode(hasText("1.0×") and hasClickAction()).performClick()
        ui.runOnIdle { assertEquals(1f, PlayerPrefs.getSpeed(context), 0f) }
    }
}
