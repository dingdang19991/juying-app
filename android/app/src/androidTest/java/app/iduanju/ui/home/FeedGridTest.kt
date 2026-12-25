package app.iduanju.ui.home

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.iduanju.core.hongguo.HGPage
import app.iduanju.core.hongguo.HGSeries
import app.iduanju.ui.theme.IdjTheme
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class FeedGridTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun retryRefreshThenRetryPaginationKeepsTheCorrectPage() {
        val requests = CopyOnWriteArrayList<Int>()
        val key = "feed-test-${System.nanoTime()}"
        ui.setContent {
            IdjTheme {
                FeedGrid(key, listOf("" to "推荐"), load = { _, page ->
                    requests.add(page)
                    when (requests.size) {
                        1 -> HGPage(listOf(HGSeries(seriesId = "old", title = "旧内容")), false)
                        2 -> error("刷新失败")
                        // Same item count, but this time the refreshed feed has a second page.
                        3 -> HGPage(listOf(HGSeries(seriesId = "new", title = "新内容")), true)
                        4 -> error("分页失败")
                        else -> HGPage(listOf(HGSeries(seriesId = "more", title = "第二页")), false)
                    }
                }, onOpen = {})
            }
        }
        awaitText("旧内容")
        ui.onNodeWithContentDescription("刷新列表").performClick()
        awaitText("刷新失败")
        ui.onNodeWithText("重试").assertIsDisplayed().performClick()
        awaitText("分页失败 · 点击重试")
        ui.onNodeWithText("分页失败 · 点击重试").performClick()
        awaitText("第二页")
        ui.onNodeWithText("新内容").assertIsDisplayed()
        ui.onNodeWithText("旧内容").assertDoesNotExist()
        assertEquals(listOf(1, 1, 1, 2, 2), requests)
    }

    private fun awaitText(text: String) {
        ui.waitUntil(10_000) { ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }
}
