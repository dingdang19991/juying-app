package app.iduanju.ui.search

import app.iduanju.core.hongguo.HGPage
import app.iduanju.core.hongguo.HGSeries
import app.iduanju.core.plugin.PluginException
import app.iduanju.core.util.VerificationRequiredException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SearchResultsTest {
    private val all = SearchPlan("新剧", "__all__", listOf("a", "b"))

    @Test fun suggestionsStopAtTheirLimitAndPreserveOrderAndDuplicates() {
        val input = listOf("a", "b", "a", "c", "b", "d")
        var visits = 0
        assertEquals(listOf("a", "a"), input.firstMatches(2) { visits++; it == "a" })
        assertEquals(3, visits)
        assertTrue(input.firstMatches(0) { error("empty limit") }.isEmpty())
        for (limit in listOf(5, 6, 10)) {
            val many = List(80) { input[it % input.size] }
            assertEquals(many.filter { it != "a" }.take(limit), many.firstMatches(limit) { it != "a" })
            assertEquals(listOf("b", "b"), input.firstMatches(limit) { it == "b" })
            assertTrue(many.firstMatches(limit) { false }.isEmpty())
        }
    }

    @Test fun failureIsDistinctFromAnEmptySuccessfulSearch() = runBlocking {
        val failed = SearchResults(all).load { _, _, _ -> error("offline") }
        assertNotNull(failed.error)
        assertTrue(failed.items.isEmpty())
        val retried = mutableListOf<String>()
        val empty = failed.load(retry = true) { id, page, cursor ->
            retried.add(id)
            assertEquals(1, page)
            assertNull(cursor)
            HGPage(emptyList(), false)
        }
        assertEquals(listOf("a", "b"), retried)
        assertNull(empty.error)
        assertTrue(empty.items.isEmpty())
        assertFalse(empty.hasMore)
    }

    @Test fun healthySourceCanContinueWhileFailedSourceRetainsItsOwnCursor() = runBlocking {
        val plan = all.copy(source = "folder:f", pinned = setOf("b"))
        val first = SearchResults(plan).load { id, _, _ ->
            HGPage(listOf(HGSeries(seriesId = id, title = "新剧")), true, nextCursor = "next-$id")
        }
        assertEquals("b", first.groups.single().primary.seriesId)
        val verification = VerificationRequiredException("https://example.org", "example.org")
        val second = first.load { id, page, cursor ->
            assertEquals(2, page)
            assertEquals("next-$id", cursor)
            if (id == "b") throw verification
            HGPage(listOf(HGSeries(seriesId = "a2")), true, nextCursor = "a3")
        }
        assertSame(verification, second.verify)
        assertNotNull(second.error)
        assertTrue(second.hasMore)
        val third = second.load { id, page, cursor ->
            assertEquals("a", id)
            assertEquals(3, page)
            assertEquals("a3", cursor)
            HGPage(listOf(HGSeries(seriesId = "a3")), false)
        }
        assertSame(verification, third.verify)
        val recovered = third.load(retry = true) { id, page, cursor ->
            assertEquals("b", id)
            assertEquals(2, page)
            assertEquals("next-b", cursor)
            HGPage(listOf(HGSeries(seriesId = "a"), HGSeries(seriesId = "b2")), false)
        }
        assertEquals(listOf("a", "b", "a2", "a3", "b2"), recovered.items.map { it.seriesId })
        assertEquals("a", recovered.itemSources["a"])
        assertNull(recovered.verify)
        assertNull(recovered.error)
        assertFalse(recovered.hasMore)
    }

    @Test fun retrySkipsHealthySourceAndPreservesItsNextPage() = runBlocking {
        val partial = SearchResults(all).load { id, _, _ ->
            if (id == "b") error("offline")
            HGPage(listOf(HGSeries(seriesId = "a1")), true)
        }
        val recovered = partial.load(retry = true) { id, page, cursor ->
            assertEquals("b", id)
            assertEquals(1, page)
            assertNull(cursor)
            HGPage(emptyList(), false)
        }
        assertNull(recovered.error)
        assertTrue(recovered.hasMore)
        val done = recovered.load { id, page, cursor ->
            assertEquals("a", id)
            assertEquals(2, page)
            assertNull(cursor)
            HGPage(emptyList(), false)
        }
        assertFalse(done.hasMore)
    }

    @Test fun singleSourcePreservesMessageFirstPageRankingAndStopsOnRepeatedCursor() = runBlocking {
        val problem = PluginException("E_TIMEOUT", "test")
        val failed = SearchResults(SearchPlan("新剧", "a", listOf("a"))).load { _, _, _ -> throw problem }
        assertEquals(problem.friendly, failed.error)
        val first = failed.load(retry = true) { _, _, _ ->
            HGPage(listOf(HGSeries(seriesId = "a"), HGSeries(seriesId = "b", title = "新剧")), true, nextCursor = "next")
        }
        val last = first.load { _, page, cursor ->
            assertEquals(2, page)
            assertEquals("next", cursor)
            HGPage(listOf(HGSeries(seriesId = "c"), HGSeries(seriesId = "d", title = "新剧")), true, nextCursor = cursor)
        }
        assertEquals(listOf("b", "a", "c", "d"), last.items.map { it.seriesId })
        assertFalse(last.hasMore)
    }

    @Test(expected = CancellationException::class)
    fun cancellationIsPropagated() {
        runBlocking { SearchResults(all).load { _, _, _ -> throw CancellationException() } }
    }
}
