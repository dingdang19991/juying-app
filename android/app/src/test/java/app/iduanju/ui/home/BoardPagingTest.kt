package app.iduanju.ui.home

import app.iduanju.core.hongguo.HGPage
import app.iduanju.core.hongguo.HGSeries
import org.junit.Assert.assertFalse
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BoardPagingTest {
    @Test
    fun viewportRetriesLoadAfterHasMoreChangesWithoutScrolling() {
        val beforePageFinished = BoardViewportState(9, 13, hasMore = false, loading = false, failed = false)
        val afterPageFinished = beforePageFinished.copy(hasMore = true)

        assertFalse(beforePageFinished.shouldLoadMore(4))
        assertTrue(afterPageFinished.shouldLoadMore(4))
        assertFalse(afterPageFinished.copy(loading = true).shouldLoadMore(4))
        assertFalse(afterPageFinished.copy(failed = true).shouldLoadMore(4))
    }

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
    fun falseHasMoreDoesNotStopWhileNonEmptyPagesAdvance() = runBlocking {
        val requestedOffsets = mutableListOf<Int>()
        val result = collectUniqueBoardPages(emptyList(), requiredNewItems = HOME_BOARD_ITEM_LIMIT) { cursor, _ ->
            requestedOffsets += cursor.offset
            when (cursor.page) {
                1 -> HGPage((0 until 11).map(::show), false, nextOffset = 11)
                2 -> HGPage(listOf(show(11)), false, nextOffset = 12)
                else -> HGPage(emptyList(), false, nextOffset = cursor.offset)
            }
        }

        assertEquals(listOf(0, 11), requestedOffsets)
        assertEquals((0 until HOME_BOARD_ITEM_LIMIT).map { "show-$it" }, result.items.map { it.seriesId })
        assertEquals(12, result.cursor.offset)
        assertTrue(result.hasMore)
        val lastPage = collectUniqueBoardPages(result.items, result.cursor, HOME_BOARD_ITEM_LIMIT) { cursor: BoardPageCursor, _: List<String> ->
            HGPage(emptyList(), false, nextOffset = cursor.offset)
        }
        assertTrue(lastPage.items.isEmpty())
        assertFalse(lastPage.hasMore)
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

    @Test
    fun discoverBoardStopsAtThirtyUniqueItemsEvenWhenFinalPageOverflows() = runBlocking {
        val requestedOffsets = mutableListOf<Int>()
        val result = collectUniqueBoardPages(
            existingItems = emptyList(),
            requiredNewItems = DISCOVER_BOARD_ITEM_LIMIT,
            maxTotalItems = DISCOVER_BOARD_ITEM_LIMIT,
        ) { cursor, _ ->
            requestedOffsets += cursor.offset
            val start = cursor.offset
            HGPage((start until start + 12).map(::show), true, nextOffset = start + 12)
        }

        assertEquals(listOf(0, 12, 24), requestedOffsets)
        assertEquals(DISCOVER_BOARD_ITEM_LIMIT, result.items.size)
        assertEquals((0 until DISCOVER_BOARD_ITEM_LIMIT).map { "show-$it" }, result.items.map { it.seriesId })
        assertFalse(result.hasMore)
    }

    @Test
    fun discoverBoardContinuesAcrossShortPagesAndIgnoresFalseHasMoreUntilLimit() = runBlocking {
        val requestedOffsets = mutableListOf<Int>()
        val result = collectUniqueBoardPages(
            existingItems = emptyList(),
            requiredNewItems = DISCOVER_BOARD_ITEM_LIMIT,
            maxTotalItems = DISCOVER_BOARD_ITEM_LIMIT,
        ) { cursor, _ ->
            requestedOffsets += cursor.offset
            val start = cursor.offset
            HGPage((start until start + 10).map(::show), false, nextOffset = start + 10)
        }

        assertEquals(listOf(0, 10, 20), requestedOffsets)
        assertEquals(DISCOVER_BOARD_ITEM_LIMIT, result.items.size)
        assertFalse(result.hasMore)
    }

    private fun show(id: Int) = HGSeries(seriesId = "show-$id", title = "Show $id")
}
