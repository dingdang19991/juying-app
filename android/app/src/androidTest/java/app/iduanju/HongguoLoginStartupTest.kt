package app.iduanju

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.iduanju.ui.components.DSNavBar
import app.iduanju.ui.profile.QrLoginCard
import app.iduanju.ui.profile.HongguoLoginWebViewHost
import app.iduanju.ui.theme.IdjTheme
import app.iduanju.ui.tv.focus.LocalTvFocusScope
import app.iduanju.ui.tv.focus.LocalTvRegistry
import app.iduanju.ui.tv.focus.TvFocusRegistry
import app.iduanju.ui.tv.focus.TvFocusScope
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HongguoLoginStartupTest {
    @get:Rule
    val ui = createComposeRule()

    @Test
    fun tvLoginCardShowsWithoutCreatingAWebView() {
        val registry = TvFocusRegistry()
        val scope = TvFocusScope()

        ui.setContent {
            CompositionLocalProvider(
                LocalTvRegistry provides registry,
                LocalTvFocusScope provides scope,
            ) {
                IdjTheme(dark = true) {
                    Column {
                        DSNavBar("登录红果账号")
                        QrLoginCard(
                            qrBitmap = null,
                            qrStatus = "loading",
                            savingQr = false,
                            verifyingNow = false,
                            saveNotice = null,
                            saveError = false,
                            tvMode = true,
                            onRefresh = {},
                            onSave = {},
                            onCheckNow = {},
                        )
                        HongguoLoginWebViewHost(tvMode = true) {
                            Box(Modifier.size(1.dp).testTag("hongguo:webview-test"))
                        }
                    }
                }
            }
        }

        ui.onNodeWithText("登录红果账号").assertIsDisplayed()
        ui.onNodeWithText("使用红果短剧 App 扫码登录").assertIsDisplayed()
        ui.onNodeWithTag("hongguo:refresh").assertIsEnabled()
        ui.onNodeWithTag("hongguo:save").assertIsNotEnabled()
        assertEquals(0, ui.onAllNodesWithTag("hongguo:webview-test").fetchSemanticsNodes().size)

    }

    @Test
    fun nonTvLoginMountsWebViewImmediately() {
        ui.setContent {
            IdjTheme(dark = true) {
                HongguoLoginWebViewHost(tvMode = false) {
                    Box(Modifier.size(1.dp).testTag("hongguo:webview-test"))
                }
            }
        }

        ui.onNodeWithTag("hongguo:webview-test").assertExists()
    }
}
