package app.iduanju.ui.profile

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.junit4.createComposeRule
import app.iduanju.ui.theme.IdjTheme
import org.junit.Rule
import org.junit.Test

class SourcesPluginEntryTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun sourceManagementDoesNotDuplicateThePluginManagementEntry() {
        compose.setContent {
            IdjTheme(dark = true) { SourcesScreen(onBack = {}) }
        }

        compose.onAllNodesWithText("插件管理").assertCountEquals(0)
    }

    @Test
    fun settingsHomeKeepsPluginManagementEntryWithRenamedLabel() {
        compose.setContent {
            IdjTheme(dark = true) { ProfileScreen() }
        }

        compose.onNodeWithTag("profile.settings").performScrollToNode(hasText("插件管理"))
        compose.onNodeWithText("插件管理").assertIsDisplayed()
        compose.onAllNodesWithText("插件管理").assertCountEquals(1)
    }
}
