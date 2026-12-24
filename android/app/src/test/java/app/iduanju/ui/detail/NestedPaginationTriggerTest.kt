package app.iduanju.ui.detail

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NestedPaginationTriggerTest {

    @Test
    fun loadsWhenNearEndAndMoreItemsAreAvailable() {
        assertTrue(trigger(nearEnd = true, hasMore = true).shouldLoadMore)
    }

    @Test
    fun doesNotLoadOutsideThresholdOrWhenAnotherPageIsLoading() {
        assertFalse(trigger(nearEnd = false, hasMore = true).shouldLoadMore)
        assertFalse(trigger(nearEnd = true, hasMore = true, loading = true).shouldLoadMore)
    }

    @Test
    fun failedPageWaitsForManualRetry() {
        assertFalse(trigger(nearEnd = true, hasMore = true, failed = true).shouldLoadMore)
    }

    @Test
    fun nextPageChangeCreatesNewTriggerWhileStillNearEnd() {
        val completedPage = trigger(nearEnd = true, hasMore = true, nextPage = 2)
        val nextPage = trigger(nearEnd = true, hasMore = true, nextPage = 3)

        assertNotEquals(completedPage, nextPage)
        assertTrue(nextPage.shouldLoadMore)
    }

    private fun trigger(
        nearEnd: Boolean,
        hasMore: Boolean,
        loading: Boolean = false,
        failed: Boolean = false,
        nextPage: Int = 2,
    ) = NestedPaginationTrigger(
        seriesId = "plugin:test:series",
        nextPage = nextPage,
        nearEnd = nearEnd,
        hasMore = hasMore,
        loading = loading,
        failed = failed,
    )
}
