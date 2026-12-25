package app.iduanju.ui.search

import app.iduanju.core.hongguo.HGPage
import app.iduanju.core.hongguo.HGSeries
import app.iduanju.core.plugin.PluginException
import app.iduanju.core.util.SearchResultGrouper
import app.iduanju.core.util.VerificationRequiredException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** Only the visible suggestions need matching. Keep duplicates and source order. */
internal inline fun <T> List<T>.firstMatches(limit: Int, matches: (T) -> Boolean): List<T> {
    if (limit <= 0 || isEmpty()) return emptyList()
    val hits = ArrayList<T>(minOf(size, limit))
    for (item in this) {
        if (!matches(item)) continue
        hits.add(item)
        if (hits.size == limit) break
    }
    return hits
}

internal data class SearchPlan(
    val keyword: String,
    val source: String,
    val targets: List<String>,
    val pinned: Set<String> = emptySet(),
) {
    val multiSource get() = source == "__all__" || source.startsWith("folder:")
}

private data class PageRequest(val source: String, val page: Int = 1, val cursor: String? = null)

/** Immutable snapshot. Each source advances only after its own page succeeds. */
internal class SearchResults private constructor(
    val plan: SearchPlan,
    private val pending: List<PageRequest>,
    private val failures: Map<String, Throwable>,
    val items: List<HGSeries>,
    val itemSources: Map<String, String>,
    val groups: List<SearchResultGrouper.Group>,
) {
    constructor(plan: SearchPlan) : this(
        plan, plan.targets.map { PageRequest(it) }, emptyMap(), emptyList(), emptyMap(), emptyList(),
    )

    val hasMore get() = pending.size > failures.size
    val verify = failures.values.filterIsInstance<VerificationRequiredException>().firstOrNull()
    val error = when {
        failures.isEmpty() -> null
        !plan.multiSource -> when (val cause = failures.values.first()) {
            is PluginException -> cause.friendly
            else -> cause.message ?: "搜索失败"
        }
        failures.size == plan.targets.size -> "片源请求失败，请重试"
        else -> "${failures.size} 个片源请求失败"
    }

    suspend fun load(
        retry: Boolean = false,
        search: suspend (source: String, page: Int, cursor: String?) -> HGPage,
    ): SearchResults {
        val requests = pending.filter { (it.source in failures) == retry }
        if (requests.isEmpty()) return this
        val pages = coroutineScope {
            requests.map { request ->
                async {
                    request to try {
                        Result.success(search(request.source, request.page, request.cursor))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Result.failure<HGPage>(e)
                    }
                }
            }.awaitAll().toMap()
        }

        val errors = failures.toMutableMap()
        val sources = itemSources.toMutableMap()
        val additions = ArrayList<HGSeries>()
        val next = pending.mapNotNull { request ->
            val response = pages[request] ?: return@mapNotNull request
            val page = response.getOrElse {
                errors[request.source] = it
                return@mapNotNull request
            }
            errors.remove(request.source)
            for (item in page.items) {
                if (item.seriesId in sources) continue
                sources[item.seriesId] = request.source
                additions.add(item)
            }
            val cursor = page.nextCursor?.takeIf { it.isNotBlank() }
            val advances = if (cursor != null) cursor != request.cursor else page.items.isNotEmpty()
            if (page.hasMore && advances) request.copy(page = request.page + 1, cursor = cursor) else null
        }
        val ranked = if (plan.multiSource || requests.first().page == 1) {
            SearchResultGrouper.rankByQuery(additions, plan.keyword)
        } else additions
        val merged = if (ranked.isEmpty()) items else items + ranked
        val grouped = if (plan.multiSource && ranked.isNotEmpty()) {
            SearchResultGrouper.group(merged, { sources.getValue(it.seriesId) }, plan.pinned, plan.keyword)
        } else groups
        return SearchResults(plan, next, errors, merged, sources, grouped)
    }
}
