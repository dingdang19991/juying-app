package app.iduanju.ui.home

import app.iduanju.core.hongguo.HGPage
import app.iduanju.core.hongguo.HGSeries

internal const val HOME_BOARD_ITEM_LIMIT = 12
internal const val DISCOVER_BOARD_ITEM_LIMIT = 30
private const val MAX_BOARD_PAGE_REQUESTS = 16
private const val MAX_EMPTY_PAGES = 4

internal data class BoardPageCursor(
    val page: Int = 1,
    val offset: Int = 0,
    val sessionId: String? = null,
) {
    fun after(result: HGPage): BoardPageCursor {
        val nextOffset = result.nextOffset?.takeIf { it > offset } ?: offset + result.items.size
        return copy(page = page + 1, offset = nextOffset, sessionId = result.sessionId ?: sessionId)
    }
}

internal data class BoardPageBatch(
    val items: List<HGSeries>,
    val cursor: BoardPageCursor,
    val hasMore: Boolean,
)

internal data class BoardViewportState(
    val lastVisibleIndex: Int,
    val totalItems: Int,
    val hasMore: Boolean,
    val loading: Boolean,
    val failed: Boolean,
) {
    fun shouldLoadMore(threshold: Int): Boolean =
        hasMore && !loading && !failed && lastVisibleIndex >= totalItems - threshold
}

/** Skips overlapping pages while collecting the requested number of distinct videos. */
internal suspend fun collectUniqueBoardPages(
    existingItems: List<HGSeries>,
    cursor: BoardPageCursor = BoardPageCursor(),
    requiredNewItems: Int = 1,
    maxTotalItems: Int? = null,
    fetch: suspend (BoardPageCursor, List<String>) -> HGPage,
): BoardPageBatch {
    val remainingCapacity = maxTotalItems?.let { (it - existingItems.size).coerceAtLeast(0) }
    if (remainingCapacity == 0) return BoardPageBatch(emptyList(), cursor, hasMore = false)
    val required = minOf(requiredNewItems.coerceAtLeast(1), remainingCapacity ?: Int.MAX_VALUE)
    val seenIds = existingItems.mapTo(HashSet()) { it.seriesId }
    val added = ArrayList<HGSeries>(required)
    var next = cursor
    var hasMore = true
    var emptyPages = 0
    var requests = 0

    while (added.size < required && hasMore && requests < MAX_BOARD_PAGE_REQUESTS) {
        val response = fetch(next, existingItems.map { it.seriesId } + added.map { it.seriesId })
        val freshItems = response.items.filter { it.seriesId.isNotBlank() && seenIds.add(it.seriesId) }
        val remaining = remainingCapacity?.minus(added.size)
        val fresh = if (remaining == null) freshItems else freshItems.take(remaining.coerceAtLeast(0))
        added.addAll(fresh)
        val advanced = next.after(response)
        val reachedLimit = remainingCapacity != null && added.size >= remainingCapacity
        hasMore = !reachedLimit && (response.hasMore || response.items.isNotEmpty()) && advanced.offset > next.offset
        next = advanced
        emptyPages = if (fresh.isEmpty()) emptyPages + 1 else 0
        if (emptyPages >= MAX_EMPTY_PAGES) hasMore = false
        requests++
    }

    if (requests >= MAX_BOARD_PAGE_REQUESTS && added.size < required) hasMore = false
    return BoardPageBatch(added, next, hasMore)
}
