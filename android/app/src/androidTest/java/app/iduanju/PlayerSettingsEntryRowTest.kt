package app.iduanju.ui.player

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.iduanju.ui.theme.IdjTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlayerSettingsEntryRowTest {
    @get:Rule
    val ui = createComposeRule()

    @Test
    fun audioSubtitleEntryShowsSummaryAndRespondsToClick() {
        var clicked = false
        ui.setContent {
            IdjTheme(dark = true) {
                PlayerSettingsEntryRow(
                    title = "音轨字幕",
                    summary = "默认音轨 · 字幕关闭",
                    icon = Icons.Filled.ClosedCaption,
                ) { clicked = true }
            }
        }

        ui.onNodeWithContentDescription("音轨字幕").assertIsDisplayed().performClick()
        ui.onNodeWithText("默认音轨 · 字幕关闭").assertIsDisplayed()
        assertTrue(clicked)
    }
}
