package app.iduanju.ui.home

import app.iduanju.core.hongguo.HGPage
import app.iduanju.core.hongguo.HGSeries
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BoardPagingTest {
    @Test
    fun tenItemsPerPageStillAdvancesAndCollectsTopTwelve() = runBlocking {
        val requested = mutableListOf<Pair<Int, Int>>()
        val result = collectUniqueBoardPages(emptyList(), requiredNewItems = HOME_BOARD_ITEM_LIMIT) { cursor, _ ->
            requested += cursor.page to cursor.offset
            val start = cursor.offset
            HGPage((start until start + 10).map(::show), true, nextOffset = start + 10)
        }

        assertEquals(listOf(1 to 0, 2 to 10), requested)
        assertEquals((0 until HOME_BOARD_ITEM_LIMIT).map { "show-$it" }, result.items.take(HOME_BOARD_ITEM_LIMIT).map { it.seriesId })
        assertEquals(3, result.cursor.page)
        assertEquals(20, result.cursor.offset)
        assertTrue(result.hasMore)
    }

    @Test
    fun overlappingPageIsSkippedBeforeAddingNewRankedItems() = runBlocking {
        val requests = mutableListOf<Pair<Int, List<String>>>()
        val firstPage = (0 until 10).map(::show)
        val thirdPage = (10 until 20).map(::show)
        val result = collectUniqueBoardPages(emptyList(), requiredNewItems = HOME_BOARD_ITEM_LIMIT) { cursor, seenIds ->
            requests += cursor.page to seenIds
            when (cursor.page) {
                1 -> HGPage(firstPage, true, nextOffset = 10)
                2 -> HGPage(firstPage, true, nextOffset = 20)
                else -> HGPage(thirdPage, true, nextOffset = 30)
            }
        }

        assertEquals(listOf(1, 2, 3), requests.map { it.first })
        assertEquals((0 until HOME_BOARD_ITEM_LIMIT).map { "show-$it" }, result.items.take(HOME_BOARD_ITEM_LIMIT).map { it.seriesId })
        assertEquals(firstPage.map { it.seriesId }, requests.last().second)
    }

    private fun show(id: Int) = HGSeries(seriesId = "show-$id", title = "Show $id")
}
